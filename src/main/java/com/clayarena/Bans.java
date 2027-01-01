package com.clayarena;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.fml.loading.FMLPaths;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Who is out, in a file of its own: config/clayarena-bans.json. The saved viewers are not touched, so an unban
 * gives everything back. By the platform's permanent id, never by @name. While somebody is out, their chats and likes do
 * nothing; their gifts wait here and are given when they may come back, because those cost money. Every kick, ban and unban is a line in
 * config/clayarena-bans.log. Twitch, YouTube and Discord are done by a program of its own (clay-arena/hammer) that asks here for its jobs. Server thread only.
 */
final class Bans {
    static final class Entry {
        /** platform:permanent id (ViewerEvent.saveKey), null for test viewers; and the name the arena knows them by while it runs. */
        String key, id;
        String handle, name;
        boolean ban, all;
        String by;
        long at, until;
        List<ViewerEvent> gifts = new ArrayList<>();
        Map<String, String> accounts = new LinkedHashMap<>();

        boolean test() { return key == null; }
    }

    /** Something to do on the platforms. */
    static final class Job {
        String id, name, by, what;
        int minutes;
        long at;
        /** twitch, youtube, discord -> their permanent id there. */
        Map<String, String> accounts = new LinkedHashMap<>();
    }

    private static final class Data {
        List<Entry> out = new ArrayList<>();
        List<Job> jobs = new ArrayList<>();
    }

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();
    private static final long JOB_MS = 10 * 60_000L;
    private static final int GIFTS_MOST = 5000;

    /** For the leaderboards and banners: arena ids and names of who is banned. */
    private static volatile Set<String> hiddenIds = Set.of(), hiddenNames = Set.of();

    static boolean hidden(String id) { return id != null && hiddenIds.contains(id); }

    static boolean hiddenName(String name) { return name != null && hiddenNames.contains(name.toLowerCase(Locale.ROOT)); }

    private final Match match;
    private final Path file, log;
    private Data data = new Data();
    private boolean broken, dirty;
    private long helperAt, lastJob;

    Bans(Match match) { this(match, FMLPaths.CONFIGDIR.get()); }

    Bans(Match match, Path dir) {
        this.match = match;
        file = dir.resolve("clayarena-bans.json");
        log = dir.resolve("clayarena-bans.log");
        if (Files.exists(file)) try {
            Data d = GSON.fromJson(Files.readString(file, StandardCharsets.UTF_8), Data.class);
            if (d == null || d.out == null || d.jobs == null) throw new IOException("empty");
            d.out.removeIf(java.util.Objects::isNull);
            d.jobs.removeIf(java.util.Objects::isNull);
            for (Entry e : d.out) {
                if (e.gifts == null) e.gifts = new ArrayList<>();
                if (e.accounts == null) e.accounts = new LinkedHashMap<>();
            }
            data = d;
        } catch (IOException | RuntimeException e) {
            broken = true; // never write over it
            ClayArena.LOGGER.error("Clay Arena: could not read {}: nobody is banned until it is fixed, and nothing is saved in it", file, e);
        }
        hide();
    }

    private void hide() {
        Set<String> ids = new HashSet<>(), names = new HashSet<>();
        for (Entry e : data.out) if (e.ban) {
            if (e.id != null) ids.add(e.id);
            if (e.name != null) names.add(e.name.toLowerCase(Locale.ROOT));
            if (e.handle != null) names.add(e.handle.toLowerCase(Locale.ROOT));
        }
        hiddenIds = Set.copyOf(ids);
        hiddenNames = Set.copyOf(names);
    }

    private void save() {
        dirty = false;
        if (broken) return;
        Data d = new Data();
        for (Entry e : data.out) if (!e.test()) d.out.add(e);
        d.jobs.addAll(data.jobs);
        try {
            Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
            Files.writeString(tmp, GSON.toJson(d), StandardCharsets.UTF_8);
            Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            dirty = true; // again in a second
            ClayArena.LOGGER.warn("Clay Arena: could not save {}: {}", file, e.toString());
        }
    }

    private void note(String line) {
        ClayArena.LOGGER.info("Clay Arena hammer: {}", line);
        try {
            Files.writeString(log, java.time.LocalDateTime.now().withNano(0) + "  " + line.replaceAll("[\\r\\n]+", " ") + System.lineSeparator(), StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException e) {
            ClayArena.LOGGER.warn("Clay Arena: could not write {}: {}", log, e.toString());
        }
    }

    // ---- who is out

    private Entry find(String key, String id) {
        for (Entry e : data.out) if (key != null && e.key != null ? key.equals(e.key) : e.key == null && key == null && e.id != null && e.id.equals(id)) return e;
        if (key != null) for (Entry e : data.out) if (e.accounts.entrySet().stream().anyMatch(a -> key.equals(a.getKey() + ":" + a.getValue()))) return e; // from another platform they had linked
        return null;
    }

    /** Something this viewer did in the LIVE. True: they are out, it does nothing. A gift waits. */
    boolean stops(ViewerEvent e) {
        if (data.out.isEmpty()) return false;
        Entry x = find(e.saveKey(), e.userId());
        if (x == null) return false;
        if (x.until > 0 && System.currentTimeMillis() >= x.until) {
            end(x, "the time is up");
            return false;
        }
        if ("gift".equalsIgnoreCase(e.type())) {
            if (x.gifts.size() < GIFTS_MOST) x.gifts.add(e);
            dirty = true;
            note(x.name + " (" + x.key + ") is out and sent " + Math.max(1, e.count()) + " x " + e.giftName() + ": it waits until they may come back");
        }
        return true;
    }

    private void end(Entry x, String why) {
        data.out.remove(x);
        hide();
        save();
        for (ViewerEvent g : x.gifts) ClayArena.ingest().offer(g);
        note(x.name + " (" + x.key + ") may come back: " + why + (x.gifts.isEmpty() ? "" : ", " + x.gifts.size() + " gifts are given now"));
    }

    private Map<String, String> accounts(Viewers.Viewer v) {
        Map<String, String> m = new LinkedHashMap<>();
        if (v.saveKey == null) return m;
        m.putAll(ClayArena.viewerStore().accounts(v.saveKey));
        return m;
    }

    private static String label(String platform) {
        return switch (platform) {
            case "tiktok" -> "TikTok";
            case "youtube" -> "YouTube";
            case "twitch" -> "Twitch";
            case "discord" -> "Discord";
            default -> platform;
        };
    }

    /** What this hammer would reach, in words. */
    String places(Viewers.Viewer v, Hammers.Kind k) {
        String arena = "the arena" + (k.ban ? "" : " (" + minutes() + " minutes)");
        if (!k.all) return arena + " only";
        Map<String, String> a = accounts(v);
        StringBuilder s = new StringBuilder(arena);
        for (String p : a.keySet()) if (!p.equals("tiktok")) s.append(", ").append(label(p));
        if (a.containsKey("tiktok")) s.append(". TikTok you have to do yourself");
        for (String p : new String[]{"twitch", "youtube", "discord"}) if (!a.containsKey(p)) s.append(". No linked ").append(label(p));
        return s.toString();
    }

    private static int minutes() { return Math.max(1, Math.min(1440, ClayArena.config().kickMinutes)); }

    /** The second hit. Returns what happened, for whoever swung it. */
    String strike(ServerPlayer p, Viewers.Viewer v, Hammers.Kind k) {
        if (broken) return "The ban list can't be read (config/clayarena-bans.json): nothing happened";
        String by = p.getGameProfile().getName();
        Map<String, String> a = accounts(v);
        Entry x = find(v.saveKey, v.id);
        if (x == null) {
            x = new Entry();
            data.out.add(x);
        }
        x.key = v.saveKey;
        x.id = v.id;
        x.handle = v.handle();
        x.name = v.name;
        x.ban = k.ban;
        x.all = k.all;
        x.by = by;
        x.at = System.currentTimeMillis();
        x.until = k.ban ? 0 : x.at + minutes() * 60_000L;
        x.accounts = new LinkedHashMap<>(a);
        match.expel(v);
        hide();
        save();
        note(by + " " + (k.ban ? "BANS " : "kicks ") + v.name + " (@" + x.handle + ", " + x.key + ") from " + places(v, k) + (k.ban ? "" : ", back from " + java.time.LocalDateTime.now().plusMinutes(minutes()).withNano(0)));
        match.feed.add(v.name + (k.ban ? " was BANNED" : " was kicked out"), Feed.GOLD);
        String said = v.name + (k.ban ? " is banned from the arena. /arena unban " + x.handle + " lets them back in" : " is out of the arena for " + minutes() + " minutes") + ". They lose nothing.";
        if (!k.all) return said;
        return said + ask(k.ban ? "ban" : "kick", x, by) + (a.containsKey("tiktok")
                ? " TikTok has no way for a program to do this: tap @" + x.handle + " in the LIVE, then Manage, then " + (k.ban ? "Block." : "Mute.") : "");
    }

    /** A job for the platforms. Returns a sentence about it, or "". */
    private String ask(String what, Entry x, String by) {
        Job j = new Job();
        x.accounts.forEach((p, id) -> { if (!p.equals("tiktok")) j.accounts.put(p, id); });
        if (j.accounts.isEmpty()) return " No other platform is linked to them.";
        j.at = System.currentTimeMillis();
        lastJob = Math.max(lastJob + 1, j.at);
        j.id = "j" + lastJob;
        j.name = x.name;
        j.by = by;
        j.what = what;
        j.minutes = minutes();
        data.jobs.add(j);
        save();
        String where = String.join(", ", j.accounts.keySet().stream().map(Bans::label).toList());
        return j.at - helperAt < 15_000 ? " Asking " + where + "..." : " The platform program is not running: start it within 10 minutes or do " + where + " yourself.";
    }

    String unban(String who, String by) {
        String w = who.strip().replaceFirst("^@", "");
        List<Entry> l = new ArrayList<>();
        for (Entry e : data.out) if (w.equalsIgnoreCase(e.key)) l.add(e);
        if (l.isEmpty()) for (Entry e : data.out) if (w.equalsIgnoreCase(e.handle)) l.add(e);
        if (l.isEmpty()) for (Entry e : data.out) if (w.equalsIgnoreCase(e.name) || w.equalsIgnoreCase(e.id)) l.add(e);
        if (l.isEmpty()) return "Nobody called " + who + " is out. /arena bans shows everybody";
        if (l.size() > 1) return "More than one: " + String.join(", ", l.stream().map(e -> e.name + " = /arena unban " + e.key).toList());
        Entry x = l.get(0);
        String more = x.all ? ask(x.ban ? "unban" : "unkick", x, by) + (x.ban && x.accounts.containsKey("tiktok") ? " If you blocked them on TikTok, unblock them there yourself." : "") : "";
        end(x, by + " let them back in");
        return x.name + " may come back, with everything they had." + more;
    }

    String list() {
        if (data.out.isEmpty()) return "Nobody is kicked or banned";
        StringBuilder s = new StringBuilder();
        for (Entry e : data.out) {
            s.append(s.isEmpty() ? "" : "\n").append(e.name).append(" (@").append(e.handle).append("): ").append(e.ban ? "banned" : "kicked, " + Math.max(1, (e.until - System.currentTimeMillis() + 59_999) / 60_000) + " min left")
                    .append(e.all ? ", all platforms" : ", arena").append(", by ").append(e.by).append(" on ").append(java.time.Instant.ofEpochMilli(e.at).atZone(java.time.ZoneId.systemDefault()).toLocalDate());
            if (!e.gifts.isEmpty()) s.append(", ").append(e.gifts.size()).append(" gifts wait");
        }
        return s.toString();
    }

    java.util.stream.Stream<String> handles() { return data.out.stream().map(e -> e.handle == null ? e.name : e.handle); }

    void tick(long t) {
        if (t % 20 != 9) return;
        long now = System.currentTimeMillis();
        for (Entry e : new ArrayList<>(data.out)) if (e.until > 0 && now >= e.until) end(e, "the time is up");
        for (Job j : new ArrayList<>(data.jobs)) if (now - j.at > JOB_MS) {
            data.jobs.remove(j);
            dirty = true;
            tell(j, "NOT done (" + j.what + " " + j.name + "): " + String.join(", ", j.accounts.keySet().stream().map(Bans::label).toList()) + ". The platform program never answered, do it yourself", false);
        }
        if (dirty) save();
    }

    private void tell(Job j, String text, boolean good) {
        note(text);
        ServerPlayer p = match.level().getServer().getPlayerList().getPlayerByName(j.by);
        if (p != null) p.sendSystemMessage(Component.literal(text).withStyle(good ? ChatFormatting.GREEN : ChatFormatting.RED));
    }

    /** The platform program: {action: "next"} gives the open jobs, {action: "done", id, platform, ok, said} ends one part of a job. */
    JsonObject request(JsonObject o) {
        helperAt = System.currentTimeMillis();
        String action = o.has("action") ? o.get("action").getAsString() : "";
        JsonObject a = new JsonObject();
        if (action.equals("next")) {
            JsonArray l = new JsonArray();
            for (Job j : data.jobs) if (helperAt - j.at <= JOB_MS) l.add(GSON.toJsonTree(j));
            a.add("jobs", l);
            return a;
        }
        if (!action.equals("done")) return null;
        String platform = o.get("platform").getAsString();
        for (Job j : new ArrayList<>(data.jobs)) {
            if (!j.id.equals(o.get("id").getAsString()) || j.accounts.remove(platform) == null) continue;
            if (j.accounts.isEmpty()) data.jobs.remove(j);
            save();
            boolean ok = o.get("ok").getAsBoolean();
            tell(j, label(platform) + ": " + j.name + ", " + j.what + (ok ? " done" : " NOT done") + (o.has("said") ? ". " + o.get("said").getAsString() : ""), ok);
        }
        a.addProperty("ok", true);
        return a;
    }
}
