package com.clayarena;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import net.neoforged.fml.loading.FMLPaths;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.SecureRandom;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * What the arena remembers about viewers between restarts (config/clayarena-viewers.json; the stream records are a
 * separate file, see Mvp). The arena is the only writer: the Discord app asks for changes over Ingest's /viewer paths.
 * A viewer's key is platform + ":" + the platform's own permanent id, because @names can be changed.
 * Only viewers with something to remember get an entry. Used by the server thread and the HTTP thread, so all of it is locked.
 */
public final class ViewerStore {
    public static final int WHITE = 0xFFFFFF;

    static final class Saved {
        /** Their @name and display name when last seen, for people reading the file. */
        String handle, name;
        /** RRGGBB. */
        int auraColor = WHITE;
        /** Names from Look; null = not chosen. */
        String auraShape, nameFont, material;
        /** RRGGBB, null = the default colors. */
        Integer nameColor;
        /** "red", "blue", null = random. */
        String team;
        /** One of Look.VOICES in small letters, null = random. */
        String voice;
        /** Stays in the stands for every match. */
        boolean sitOut, afk;
        /** Discord user id, null = not linked. */
        String discord;
        /** What their soldier has (Goods.write), null = nothing; and its last seen numbers and items, for linked viewers. */
        JsonObject gear, profile;
        /** Gear that could not be given back, as it was, newest last. The arena never uses or removes it: it is there to be put back by hand. */
        java.util.List<JsonObject> kept;

        /** As it is now, for the saving thread. The JSON inside is only ever replaced, never changed. */
        private Saved copy() {
            Saved s = new Saved();
            s.handle = handle;
            s.name = name;
            s.auraColor = auraColor;
            s.auraShape = auraShape;
            s.nameFont = nameFont;
            s.material = material;
            s.nameColor = nameColor;
            s.team = team;
            s.voice = voice;
            s.sitOut = sitOut;
            s.afk = afk;
            s.discord = discord;
            s.gear = gear;
            s.profile = profile;
            s.kept = kept == null ? null : new java.util.ArrayList<>(kept);
            return s;
        }

        /** Nothing left worth remembering. */
        private boolean blank() {
            return discord == null && gear == null && kept == null && auraColor == WHITE && auraShape == null && nameFont == null && material == null && nameColor == null && team == null && voice == null && !sitOut;
        }
    }

    private static final class Data {
        Map<String, Saved> viewers = new LinkedHashMap<>();
    }

    private record Code(String discord, long until) { }

    private static final long CODE_MS = 10 * 60_000L;
    private static final String LETTERS = "ABCDEFGHJKMNPQRSTUVWXYZ23456789"; // no 0 O 1 I L
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();

    private final Path file;
    private final SecureRandom random = new SecureRandom();
    private final Map<String, Code> codes = new HashMap<>();
    /** Every code given out since the game started, also the used and expired ones. */
    private final java.util.Set<String> issued = new java.util.HashSet<>();
    private Data data = new Data();
    /** Who changed since the last save, and who is linked: Discord user id -> key. */
    private final java.util.Set<String> changed = new java.util.LinkedHashSet<>();
    private final Map<String, String> byDiscord = new HashMap<>();
    private final ViewerFile<Saved> disk;
    /** full: the bot reads the links from the file, so a new one has to be in there soon. */
    private boolean broken, failing, full;
    /** Goes up with every colour change, so the match knows when to look again. */
    private volatile int version;

    ViewerStore() { this(FMLPaths.CONFIGDIR.get().resolve("clayarena-viewers.json")); }

    ViewerStore(Path file) {
        this.file = file;
        copies = file.resolveSibling("clayarena-viewers-copies");
        disk = new ViewerFile<>(file, Saved.class, GSON, s -> ClayArena.LOGGER.warn("Clay Arena viewers: {}", s));
        if (!Files.exists(file)) {
            Path last = lastCopy();
            if (last != null) problem = "The saved viewers file is missing: everybody starts with nothing. Close the game and put back " + last;
        }
        try {
            disk.load(s -> problem = s, stamp()).forEach((k, s) -> {
                data.viewers.put(k, s.copy()); // the saving thread keeps its own
                if (s.discord != null) byDiscord.putIfAbsent(s.discord, k);
            });
            if (Files.exists(file)) copy();
        } catch (IOException | RuntimeException e) {
            broken = true; // never write over a file that could not be read
            Path aside = file.resolveSibling("clayarena-viewers.unreadable-" + stamp() + ".json"), last = lastCopy();
            try { Files.copy(file, aside, StandardCopyOption.REPLACE_EXISTING); } catch (IOException x) { ClayArena.LOGGER.warn("Clay Arena: could not copy {}: {}", file, x.toString()); }
            problem = "The saved viewers cannot be read: nobody has their gear, and NOTHING is saved right now. The file is untouched. "
                    + (last == null ? "Close the game and have it repaired: " + file : "Close the game and put back the last good copy: " + last);
            ClayArena.LOGGER.warn("Clay Arena: could not read {} ({}): viewers are not saved until it is fixed", file, e.toString());
        }
    }

    int version() { return version; }

    // ---- copies, and what the streamer has to know --------------------------------------------------------------------

    private static final int COPIES = 20, DAYS = 30;
    private static final java.time.format.DateTimeFormatter STAMP = java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm-ss");
    private final Path copies;
    private volatile String problem;

    /** What is wrong with saving, for the streamer's screen; null = all is well. */
    String problem() { return problem; }

    private static String stamp() { return java.time.LocalDateTime.now().format(STAMP); }

    private java.util.List<Path> allCopies() throws IOException {
        if (!Files.isDirectory(copies)) return java.util.List.of();
        try (var s = Files.list(copies)) { return s.filter(p -> p.getFileName().toString().matches("clayarena-viewers-\\d{4}-\\d\\d-\\d\\d_\\d\\d-\\d\\d-\\d\\d\\.json")).sorted().toList(); }
    }

    private Path lastCopy() {
        try { var l = allCopies(); return l.isEmpty() ? null : l.get(l.size() - 1); } catch (IOException | RuntimeException e) { return null; }
    }

    /** A dated copy at every start, once the file was read well. Kept: the last 20, and the last one of each of the last 30 days it ran. */
    private void copy() {
        try {
            Files.createDirectories(copies);
            Path last = lastCopy();
            if (last == null || Files.mismatch(last, file) >= 0) Files.copy(file, copies.resolve("clayarena-viewers-" + stamp() + ".json"), StandardCopyOption.REPLACE_EXISTING);
            var l = allCopies();
            java.util.TreeMap<String, Path> days = new java.util.TreeMap<>(); // the last of each day wins
            for (Path p : l) days.put(p.getFileName().toString().substring(18, 28), p);
            java.util.Set<Path> keep = new java.util.HashSet<>(l.subList(Math.max(0, l.size() - COPIES), l.size()));
            keep.addAll(days.descendingMap().values().stream().limit(DAYS).toList());
            for (Path p : l) if (!keep.contains(p)) Files.delete(p);
        } catch (IOException | RuntimeException e) { // never a reason not to start
            ClayArena.LOGGER.warn("Clay Arena: could not copy the saved viewers: {}", e.toString());
            if (problem == null) problem = "No backup of the saved viewers could be made at this start. Saving itself still works.";
        }
    }

    /** This gear could not be given back: it stays in the file beside whatever they get from now on. */
    synchronized void keep(String key, JsonObject gear) {
        Saved s = data.viewers.get(key);
        if (s == null || gear == null) return;
        if (s.kept == null) s.kept = new java.util.ArrayList<>();
        if (s.kept.contains(gear)) return;
        s.kept.add(gear.deepCopy());
        changed.add(key);
    }

    /** Every block material a soldier can be made of. */
    private volatile java.util.List<String> materials = java.util.List.of();

    void materials(java.util.List<String> l) { materials = java.util.List.copyOf(l); }

    private volatile JsonObject shop;

    void shop(JsonObject o) { shop = o; }

    synchronized boolean linked(String key) {
        Saved s = data.viewers.get(key);
        return s != null && s.discord != null;
    }

    /** The saved viewer of a Discord user, null = not linked. */
    /** The accounts of one viewer: platform -> permanent id. */
    synchronized Map<String, String> accounts(String key) {
        Map<String, String> m = new LinkedHashMap<>();
        java.util.function.Consumer<String> add = k -> { int i = k.indexOf(':'); if (i > 0) m.put(k.substring(0, i), k.substring(i + 1)); };
        add.accept(key);
        Saved s = data.viewers.get(key);
        if (s == null) return m;
        if (s.discord != null) m.put("discord", s.discord);
        return m;
    }

    synchronized String keyOf(String discord) {
        return byDiscord.get(discord);
    }

    synchronized JsonObject gear(String key) {
        Saved s = data.viewers.get(key);
        return s == null ? null : s.gear;
    }

    /** What their soldier has now; null = nothing. */
    synchronized void gear(String key, String handle, String name, JsonObject gear) {
        Saved s = data.viewers.get(key);
        if (s == null) {
            if (gear == null) return;
            data.viewers.put(key, s = new Saved());
            s.handle = handle;
            s.name = name;
        }
        if (java.util.Objects.equals(s.gear, gear)) return;
        s.gear = gear;
        if (s.blank()) data.viewers.remove(key);
        changed.add(key);
    }

    synchronized void profile(String key, JsonObject profile) {
        Saved s = data.viewers.get(key);
        if (s == null || profile.equals(s.profile)) return;
        s.profile = profile;
        changed.add(key);
    }

    /** Puts what is saved about this viewer on them. True if their name tag or material is not what it was. */
    synchronized boolean fill(Viewers.Viewer v) {
        Saved s = v.saveKey == null ? null : data.viewers.get(v.saveKey);
        if (s == null) return false;
        v.auraColor = s.auraColor & WHITE;
        v.team = s.team == null ? "" : s.team;
        v.voice = s.voice == null ? "" : s.voice;
        v.sitOut = s.sitOut;
        v.afk = v.mood.afk = s.sitOut && s.afk;
        v.ownMaterial = s.material != null && materials.contains(s.material);
        v.auraShape = s.auraShape == null ? 0 : Math.max(0, Look.SHAPES.indexOf(s.auraShape)); // indexOf(null) throws on a List.of
        String material = s.material != null && materials.contains(s.material) ? s.material : v.material;
        if (material.equals(v.material) && java.util.Objects.equals(s.nameColor, v.nameColor) && java.util.Objects.equals(s.nameFont, v.nameFont)) return false;
        v.material = material;
        v.nameColor = s.nameColor;
        v.nameFont = s.nameFont;
        return true;
    }

    /** A side picked in the chat: "Red", "Blue" or "Random". Saved for everyone, linked or not; the Discord app shows it too. */
    synchronized boolean team(Viewers.Viewer v, String handle, String team) {
        if (v.saveKey == null || !Look.TEAMS.contains(team)) return false;
        Saved s = data.viewers.computeIfAbsent(v.saveKey, k -> new Saved());
        if (s.handle == null) s.handle = handle;
        if (s.name == null) s.name = v.name;
        set(s, "team", team);
        changed.add(v.saveKey);
        v.team = s.team == null ? "" : s.team;
        if (s.blank()) data.viewers.remove(v.saveKey);
        return true;
    }

    /** "!afk": always together with sitting out, so call that first. */
    synchronized void afk(Viewers.Viewer v, boolean afk) {
        v.afk = v.mood.afk = afk;
        Saved s = v.saveKey == null ? null : data.viewers.get(v.saveKey);
        if (s == null) return;
        s.afk = afk;
        changed.add(v.saveKey);
    }

    /** "!sitout" and "!join": saved for everyone, linked or not. */
    synchronized void sitOut(Viewers.Viewer v, boolean out) {
        v.sitOut = out;
        if (v.saveKey == null) return;
        Saved s = data.viewers.computeIfAbsent(v.saveKey, k -> new Saved());
        if (s.handle == null) s.handle = v.handle();
        if (s.name == null) s.name = v.name;
        s.sitOut = out;
        if (s.blank()) data.viewers.remove(v.saveKey);
        changed.add(v.saveKey);
    }

    /** One choice, by its name in Look. False = no such choice. */
    private boolean set(Saved s, String field, String value) {
        switch (field) {
            case "auraColor" -> {
                if (!Look.AURA_COLORS.containsKey(value)) return false;
                s.auraColor = Look.AURA_COLORS.get(value);
            }
            case "auraShape" -> {
                if (!Look.SHAPES.contains(value)) return false;
                s.auraShape = value;
            }
            case "nameColor" -> {
                if (!Look.DEFAULT.equals(value) && !Look.NAME_COLORS.containsKey(value)) return false;
                s.nameColor = Look.NAME_COLORS.get(value);
            }
            case "nameFont" -> {
                if (!Look.FONTS.contains(value)) return false;
                s.nameFont = value;
            }
            case "team" -> {
                if (!Look.TEAMS.contains(value)) return false;
                s.team = value.equals(Look.TEAMS.get(0)) ? null : value.toLowerCase(Locale.ROOT);
            }
            case "voice" -> {
                if (!Look.VOICES.contains(value)) return false;
                s.voice = value.equals(Look.VOICES.get(0)) ? null : value.toLowerCase(Locale.ROOT);
            }
            case "material" -> {
                if (!materials.contains(value)) return false;
                s.material = value;
            }
            default -> { return false; }
        }
        version++;
        return true;
    }

    private static String named(Map<String, Integer> m, Integer rgb, String none) {
        for (var e : m.entrySet()) if (e.getValue().equals(rgb)) return e.getKey();
        return none;
    }

    private JsonObject options() {
        JsonObject o = new JsonObject();
        java.util.List<String> names = new java.util.ArrayList<>(Look.NAME_COLORS.keySet());
        names.add(0, Look.DEFAULT);
        o.add("auraColor", GSON.toJsonTree(Look.AURA_COLORS.keySet()));
        o.add("auraShape", GSON.toJsonTree(Look.SHAPES));
        o.add("nameColor", GSON.toJsonTree(names));
        o.add("nameFont", GSON.toJsonTree(Look.FONTS));
        o.add("material", GSON.toJsonTree(materials));
        o.add("team", GSON.toJsonTree(Look.TEAMS));
        o.add("voice", GSON.toJsonTree(Look.VOICES));
        if (shop != null) o.add("shop", shop);
        return o;
    }

    synchronized int auraColor(String key) {
        Saved s = key == null ? null : data.viewers.get(key);
        return s == null ? WHITE : s.auraColor & WHITE;
    }

    /** Keeps the names of a remembered viewer up to date. */
    synchronized void seen(String key, String handle, String name) {
        Saved s = data.viewers.get(key);
        if (s == null || java.util.Objects.equals(s.handle, handle) && java.util.Objects.equals(s.name, name)) return;
        s.handle = handle;
        s.name = name;
        changed.add(key);
    }

    private static final java.util.regex.Pattern LINK = java.util.regex.Pattern.compile("^\\s*[/!]\\s*(?:link|code)\\b[\\s:]*", java.util.regex.Pattern.CASE_INSENSITIVE);

    /** The message as a code would be written: without "/link" in front, spaces, quotes and the like, in capitals. */
    private static String bare(String chat) { return LINK.matcher(chat).replaceFirst("").replaceAll("[^\\p{L}\\p{N}]", "").toUpperCase(Locale.ROOT); }

    /** Letters and digits mixed, as every code is; words and numbers are not, nor "1v1" or "gg2". */
    private static boolean mixed(String s) {
        return s.matches("[A-Z0-9]{6}") && s.matches(".*[A-Z].*") && s.matches(".*[0-9].*");
    }

    /** Is this chat a link code, or somebody trying to type one? Right, used, expired and mistyped codes, in any spelling. */
    synchronized boolean codeLike(String chat) {
        if (chat == null) return false;
        if (LINK.matcher(chat).find()) return true;
        String all = bare(chat);
        if (near(all) || mixed(all) && all.equalsIgnoreCase(chat.trim())) return true;
        for (String w : chat.split("[^\\p{L}\\p{N}]+")) { // "my code is K7XM2Q"
            String u = w.toUpperCase(Locale.ROOT);
            if (issued.contains(u) || w.equals(u) && mixed(u)) return true;
        }
        return false;
    }

    /** One or two characters off a code that was given out. */
    private boolean near(String s) {
        if (s.length() < 5 || s.length() > 7 || s.chars().noneMatch(Character::isDigit)) return issued.contains(s);
        for (String c : issued) {
            int[] row = new int[s.length() + 1];
            for (int j = 0; j < row.length; j++) row[j] = j;
            for (int i = 1; i <= c.length(); i++) {
                int diag = row[0];
                row[0] = i;
                for (int j = 1; j < row.length; j++) {
                    int up = row[j];
                    row[j] = Math.min(Math.min(row[j - 1], up) + 1, diag + (c.charAt(i - 1) == s.charAt(j - 1) ? 0 : 1));
                    diag = up;
                }
            }
            if (row[s.length()] <= 2) return true;
        }
        return false;
    }

    /** A chat message that is a waiting link code links its sender to the Discord user who asked for it. */
    synchronized boolean link(String key, String handle, String name, String chat) {
        if (chat == null || codes.isEmpty()) return false;
        String said = bare(chat);
        Code c = codes.remove(said);
        if (c == null || c.until < System.currentTimeMillis()) return false;
        unlink(c.discord); // one soldier per Discord user; a new link replaces the old one
        Saved s = data.viewers.computeIfAbsent(key, k -> new Saved());
        s.handle = handle;
        s.name = name;
        if (s.discord != null) byDiscord.remove(s.discord); // it was somebody else's
        s.discord = c.discord;
        byDiscord.put(c.discord, key);
        changed.add(key);
        full = true;
        return true;
    }

    private Saved byDiscord(String discord) {
        String key = byDiscord.get(discord);
        return key == null ? null : data.viewers.get(key);
    }

    private boolean unlink(String discord) {
        Saved s = byDiscord(discord);
        if (s == null) return false;
        s.discord = null;
        changed.add(byDiscord.remove(discord));
        return full = true;
    }

    /**
     * One request from the Discord app: {action, discord, field, value}. "options" gives every choice, "code" a link code,
     * "get" the linked soldier, "set" changes one thing about it, "unlink" removes the link (the looks stay).
     * Null = not a valid request.
     */
    synchronized JsonObject request(String action, String discord, String field, String value) {
        if ("options".equals(action)) return options();
        if (action == null || discord == null || !discord.matches("\\d{5,25}")) return null;
        JsonObject o = new JsonObject();
        switch (action) {
            case "code" -> {
                long now = System.currentTimeMillis();
                codes.values().removeIf(c -> c.until < now || c.discord.equals(discord));
                StringBuilder b = new StringBuilder();
                do {
                    b.setLength(0);
                    for (int i = 0; i < 6; i++) b.append(LETTERS.charAt(random.nextInt(LETTERS.length())));
                } while (issued.contains(b.toString()) || b.chars().filter(Character::isDigit).count() < 2 || b.chars().filter(Character::isLetter).count() < 2); // never a word
                issued.add(b.toString());
                codes.put(b.toString(), new Code(discord, now + CODE_MS));
                o.addProperty("code", b.toString());
                o.addProperty("minutes", CODE_MS / 60_000);
                return o;
            }
            case "set" -> {
                Saved s = byDiscord(discord);
                if (field == null || value == null || !set(s == null ? new Saved() : s, field, value)) return null;
                if (s != null) changed.add(byDiscord.get(discord));
            }
            case "unlink" -> {
                o.addProperty("unlinked", unlink(discord));
                return o;
            }
            case "get" -> { }
            default -> { return null; }
        }
        Saved s = byDiscord(discord);
        o.addProperty("linked", s != null);
        o.addProperty("waiting", codes.values().stream().anyMatch(c -> c.discord.equals(discord)));
        o.addProperty("saving", !broken);
        if (s != null) {
            o.addProperty("handle", s.handle);
            o.addProperty("name", s.name);
            o.addProperty("auraColor", named(Look.AURA_COLORS, s.auraColor & WHITE, "White"));
            o.addProperty("auraShape", s.auraShape == null ? Look.SHAPES.get(0) : s.auraShape);
            o.addProperty("nameColor", named(Look.NAME_COLORS, s.nameColor, Look.DEFAULT));
            o.addProperty("nameFont", s.nameFont == null ? Look.FONTS.get(0) : s.nameFont);
            o.addProperty("material", s.material);
            o.addProperty("sitOut", s.sitOut);
            o.addProperty("voice", Look.VOICES.stream().filter(n -> n.equalsIgnoreCase(s.voice)).findFirst().orElse(Look.VOICES.get(0)));
            o.addProperty("team", "red".equals(s.team) ? "Red" : "blue".equals(s.team) ? "Blue" : Look.TEAMS.get(0));
            if (s.profile != null) for (var e : s.profile.entrySet()) o.add(e.getKey(), e.getValue());
        }
        return o;
    }

    /** Every two seconds: hands over what changed. The writing itself happens on another thread (ViewerFile). */
    synchronized void save() {
        if (broken) return;
        Map<String, Saved> now = new LinkedHashMap<>();
        for (String k : changed) {
            Saved s = data.viewers.get(k);
            now.put(k, s == null ? null : s.copy());
        }
        changed.clear();
        disk.save(now, full);
        full = false;
        if (disk.problem() != null) {
            if (problem == null) { failing = true; problem = "The viewers' gear could not be saved just now. It is tried again every 2 seconds. Is the disk full?"; }
        } else if (failing) {
            failing = false;
            problem = null;
        }
    }

    /** The game closes: comes back once everything is in the file. */
    void close() {
        if (broken) return;
        save();
        long t = System.currentTimeMillis();
        if (disk.finish(60_000)) ClayArena.LOGGER.info("Clay Arena: all viewers saved in {} ms", System.currentTimeMillis() - t);
        else ClayArena.LOGGER.error("Clay Arena: the viewers file could not be finished, the last changes are in the journal next to it: {}", disk.problem());
    }

    String stats() { return data.viewers.size() + " saved viewers, " + disk.stats(); }
}
