package com.clayarena;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The crew's side of the arena: what the fight card and the events are now, and changes to them. The page and
 * its sign-ins are a program of their own (clay-arena/backstage); it asks here, on this machine only, with the key in
 * config/clayarena-backstage.key. Everything runs on the server thread, one change after the other. Every change says what its
 * sender saw ("seen"): if that is not what is there any more, nothing happens and they are told. Nothing here takes anything
 * from a viewer: no reset, no gifts, no items.
 */
final class Backstage {
    /** Why a change was not made. changed: somebody (or the show itself) was quicker, look again. */
    static final class No extends RuntimeException {
        final boolean changed;

        No(String why) { this(why, false); }

        No(String why, boolean changed) {
            super(why, null, false, false);
            this.changed = changed;
        }
    }

    /** Most fights on a card, finished ones too: more don't fit on the arena's TVs. */
    static final int MOST = 12;
    /** Every kind of fight: "" = 1v1. */
    static final List<String> KINDS = List.of("", "mode_1v2", "mode_2v2", "mode_3v3", "mode_4v4", "mode_5v5", "mode_all", "king", "ffa_5", "ffa_15", "ffa_gates");

    /** A number of clayarena.json the crew may change. */
    private record Dial(String field, String group, String label, String unit, double min, double max) { }

    private static final List<Dial> DIALS = List.of(
            new Dial("matchSeconds", "Fights", "Longest fight", "seconds", 30, 900),
            new Dial("intermissionSeconds", "Fights", "Break between fights", "seconds", 0, 600),
            new Dial("cardFights", "Fights", "Fights on a new card", "", 1, 10),
            new Dial("allVsOneMax", "Everyone vs 1", "Most soldiers against the one", "", 2, 60),
            new Dial("kingWaveSeconds", "King of the Castle", "New challengers every", "seconds", 10, 300),
            new Dial("kingMaxFoes", "King of the Castle", "Most challengers at once", "", 1, 60),
            new Dial("ffaShortMinutes", "Free for all", "The short one", "minutes", 1, 30),
            new Dial("ffaLongMinutes", "Free for all", "The long one", "minutes", 1, 60),
            new Dial("ffaGateSeconds", "Free for all", "Last one standing: gates open every", "seconds", 10, 300),
            new Dial("ffaMaxFighters", "Free for all", "Most fighters at once", "", 4, 60),
            new Dial("rvbRoundSeconds", "Red vs Blue", "A match", "seconds", 60, 1800),
            new Dial("rvbBreakSeconds", "Red vs Blue", "Break between matches", "seconds", 20, 600),
            new Dial("rvbWaveSeconds", "Red vs Blue", "New wave every", "seconds", 10, 600),
            new Dial("extractionFighters", "Extraction", "Most soldiers inside at once", "", 2, 100),
            new Dial("extractionDropSeconds", "Extraction", "A supply drop falls every", "seconds", 5, 600));

    private static volatile String key;
    private static volatile String state;
    private static volatile long askedAt;

    private Backstage() { }

    // ---- the door

    /** Makes the key once; without one nobody gets in. */
    static void start() {
        state = null;
        Path f = net.neoforged.fml.loading.FMLPaths.CONFIGDIR.get().resolve("clayarena-backstage.key");
        try {
            if (!Files.exists(f)) {
                byte[] b = new byte[24];
                new java.security.SecureRandom().nextBytes(b);
                Files.writeString(f, java.util.HexFormat.of().formatHex(b));
            }
            String k = Files.readString(f).strip();
            key = k.length() >= 32 ? k : null;
        } catch (IOException e) {
            key = null;
        }
        if (key == null) ClayArena.LOGGER.warn("Clay Arena: no usable key in {}, so backstage is closed", f);
    }

    static boolean allowed(String origin, String given) {
        String k = key;
        return origin == null && k != null && given != null && java.security.MessageDigest.isEqual(k.getBytes(StandardCharsets.UTF_8), given.getBytes(StandardCharsets.UTF_8));
    }

    static String state() {
        askedAt = System.currentTimeMillis();
        String s = state;
        return s == null ? "{\"starting\":true}" : s;
    }

    /** Server thread, twice a second; only while somebody is looking. */
    static void tick(Match m) {
        if (System.currentTimeMillis() - askedAt < 10_000) state = show(m).toString();
    }

    /** {ok, said, before, after} or {ok: false, changed, said}. Server thread. */
    static JsonObject change(Match m, JsonObject o) {
        JsonObject a = new JsonObject();
        String before = words(m);
        try {
            String said = act(m, o);
            a.addProperty("ok", true);
            a.addProperty("said", said);
            a.addProperty("before", before);
            a.addProperty("after", words(m));
            ClayArena.LOGGER.info("Clay Arena backstage: {} {}: {}", str(o, "who"), str(o, "action"), said);
        } catch (No no) {
            a.addProperty("ok", false);
            a.addProperty("changed", no.changed);
            a.addProperty("said", no.getMessage());
        }
        state = show(m).toString();
        return a;
    }

    private static String act(Match m, JsonObject o) {
        String action = str(o, "action");
        if (action == null) throw new No("No action");
        return switch (action) {
            case "set" -> set(m, o);
            case "add" -> add(m, o);
            case "trade" -> trade(m, o);
            case "remove" -> remove(m, o);
            case "order" -> order(m, o);
            case "push" -> push(m, o);
            case "pause" -> pause(m, o);
            case "pauseMove" -> {
                if (m.pauseLeft() <= 0) throw new No("No intermission is on", true);
                int by = (int) num(o, "by");
                if (by == 0 || Math.abs(by) > 3600) throw new No("By how much?");
                m.movePause(by);
                yield "The intermission has " + clock((int) m.pauseLeft()) + " left";
            }
            case "pauseEnd" -> {
                if (m.pauseLeft() <= 0 && m.pauseWanted() <= 0) throw new No("No intermission is on", true);
                m.wantPause(0);
                m.movePause(-100_000);
                yield "The intermission is over";
            }
            case "redraw" -> redraw(m, o);
            case "skip" -> skip(m, o);
            case "end" -> {
                sameFloor(m, o);
                String said = m.endNow();
                if (!said.equals("Match ended")) throw new No(said);
                yield "Ended the fight now: the winner is decided on health";
            }
            case "mode" -> mode(m, need(o, "id"));
            case "king" -> king(m, bool(o, "on"));
            case "rvb" -> rvb(m, bool(o, "on"));
            case "extraction" -> extraction(m, bool(o, "on"));
            case "biome" -> biome(m, need(o, "name"));
            case "dial" -> dial(m, need(o, "name"), o);
            case "odds" -> odds(m, need(o, "id"), o);
            default -> throw new No("Unknown action");
        };
    }

    // ---- the card

    static int firstOpen(Match m) { return m.onFloorIsCard ? m.cardAt + 1 : m.cardAt; }

    static List<Long> open(Match m) {
        List<Long> l = new ArrayList<>();
        for (int i = firstOpen(m); i < m.card.size(); i++) l.add(m.card.get(i).id());
        return l;
    }

    /** What a fight looks like, to see whether somebody changed it. */
    static String sig(Match.Bout b) {
        StringBuilder s = new StringBuilder(b.mode());
        for (Viewers.Viewer v : b.red()) s.append('|').append(v.id);
        s.append("||");
        for (Viewers.Viewer v : b.blue()) s.append('|').append(v.id);
        return s.toString();
    }

    /** The place of a fight that can still be changed. */
    private static int find(Match m, JsonObject o) {
        long id = num(o, "fight");
        for (int i = 0; i < m.card.size(); i++) {
            if (m.card.get(i).id() != id) continue;
            if (i < m.cardAt) throw new No("That fight is over already", true);
            if (i < firstOpen(m)) throw new No("That fight is on the floor already", true);
            if (!sig(m.card.get(i)).equals(str(o, "seen"))) throw new No("Somebody changed that fight just now. Look at it again, then make your change", true);
            return i;
        }
        throw new No("That fight is not on the card any more", true);
    }

    /** The two (or more) who are on their way down for this fight go back to their seats first; they are called again after the change. */
    private static void recall(Match m, int i) { if (m.nextIsCard && i <= m.cardAt) m.sendBack(); }

    private static int teams(String kind, int side) { return kind.isEmpty() ? 1 : kind.matches("mode_\\dv\\d") ? kind.charAt(side == 0 ? 5 : 7) - '0' : 0; }

    private static List<Viewers.Viewer> people(Match m, JsonObject o, String side) {
        List<Viewers.Viewer> l = new ArrayList<>();
        JsonElement e = o.get(side);
        if (e == null || !e.isJsonArray()) return l;
        for (JsonElement x : e.getAsJsonArray()) {
            Viewers.Viewer v = m.viewers.get(x.getAsString());
            if (v == null) throw new No("Somebody you picked is not here any more", true);
            l.add(v);
        }
        return l;
    }

    /** A checked fight. at: its place now, -1 = a new one. Nobody picked: the arena picks from the top of the pool. */
    private static Match.Bout bout(Match m, long id, int at, JsonObject o) {
        String kind = str(o, "kind");
        if (kind == null || !KINDS.contains(kind)) throw new No("Unknown kind of fight");
        List<Viewers.Viewer> red = people(m, o, "red"), blue = people(m, o, "blue");
        if (kind.startsWith("ffa")) return new Match.Bout(id, kind, List.of(), List.of(), false);
        boolean crowd = kind.equals("king") || kind.equals("mode_all");
        int r = crowd ? 1 : teams(kind, 0), b = crowd ? 0 : teams(kind, 1);
        if (red.isEmpty() && blue.isEmpty()) {
            List<Viewers.Viewer> q = m.poolNow();
            if (q.size() < r + b) throw new No("Not enough people in the pool for that: it needs " + (r + b) + ", there " + (q.size() == 1 ? "is 1" : "are " + q.size()));
            red = new ArrayList<>(q.subList(0, r));
            blue = new ArrayList<>(q.subList(r, r + b));
        }
        if (red.size() != r || blue.size() != b) throw new No(crowd ? "Pick exactly one: the one everybody fights" : "That needs " + r + " on red and " + b + " on blue");
        Set<Viewers.Viewer> all = new HashSet<>();
        List<Viewers.Viewer> both = new ArrayList<>(red);
        both.addAll(blue);
        for (Viewers.Viewer v : both) {
            if (!all.add(v)) throw new No(v.name + " is in there twice");
            here(v);
            for (int i = m.cardAt; i < m.card.size(); i++) {
                if (i != at && i >= firstOpen(m) && m.card.get(i).all().contains(v)) throw new No(v.name + " is in fight " + (i + 1) + " already. Trade places instead");
            }
        }
        return new Match.Bout(id, kind, List.copyOf(red), List.copyOf(blue), false);
    }

    private static void here(Viewers.Viewer v) {
        if (v.away) throw new No(v.name + " has left");
        if (v.sitOut) throw new No(v.name + " is sitting out (they typed !sitout)");
    }

    private static String set(Match m, JsonObject o) {
        int i = find(m, o);
        Match.Bout old = m.card.get(i), b = bout(m, old.id(), i, o);
        if (sig(old).equals(sig(b))) throw new No("Nothing to change");
        recall(m, i);
        m.card.set(i, b);
        return "Fight " + (i + 1) + ": " + title(m, old) + " is now " + title(m, b);
    }

    private static String add(Match m, JsonObject o) {
        if (m.card.size() >= MOST) throw new No("The card is full (" + MOST + " fights). Remove one first");
        Match.Bout b = bout(m, Match.Bout.newId(), -1, o);
        int at = m.card.size();
        if (o.has("after")) {
            long after = num(o, "after");
            at = after == 0 ? firstOpen(m) : -1;
            for (int i = 0; i < m.card.size() && after != 0; i++) if (m.card.get(i).id() == after) at = Math.max(i + 1, firstOpen(m));
            if (at < 0) throw new No("The fight it should come after is not on the card any more", true);
        }
        recall(m, at);
        m.card.add(at, b);
        while (m.cardWon.length() < at) m.cardWon.append('-');
        m.cardWon.insert(at, '-');
        return "Added fight " + (at + 1) + ": " + title(m, b);
    }

    private static String trade(Match m, JsonObject o) {
        JsonObject a = o.getAsJsonObject("a"), b = o.getAsJsonObject("b");
        if (a == null || b == null) throw new No("Trade who?");
        int i = find(m, a), j = find(m, b);
        if (i == j) throw new No("They are in the same fight");
        Viewers.Viewer x = m.viewers.get(need(a, "viewer")), y = m.viewers.get(need(b, "viewer"));
        if (x == null || y == null || !m.card.get(i).all().contains(x) || !m.card.get(j).all().contains(y)) throw new No("One of them is not in that fight any more", true);
        if (m.card.get(i).all().contains(y) || m.card.get(j).all().contains(x)) throw new No("One of them is in both fights");
        here(x);
        here(y);
        recall(m, Math.min(i, j));
        m.card.set(i, m.card.get(i).with(x, y));
        m.card.set(j, m.card.get(j).with(y, x));
        return x.name + " (fight " + (i + 1) + ") and " + y.name + " (fight " + (j + 1) + ") trade places";
    }

    private static String remove(Match m, JsonObject o) {
        int i = find(m, o);
        Match.Bout b = m.card.get(i);
        recall(m, i);
        drop(m, i);
        return "Removed fight " + (i + 1) + ": " + title(m, b);
    }

    private static void drop(Match m, int i) {
        m.card.remove(i);
        if (i < m.cardWon.length()) m.cardWon.deleteCharAt(i);
    }

    private static String clock(int s) { return String.format(java.util.Locale.ROOT, "%d:%02d", s / 60, s % 60); }

    /** An intermission of so many seconds: before a fight of the card (seconds 0 takes it away), or without one as soon as the floor is empty. */
    private static String pause(Match m, JsonObject o) {
        int s = (int) num(o, "seconds");
        if (s != 0 && (s < 10 || s > 7200)) throw new No("An intermission can be 10 seconds to 2 hours");
        if (o.has("fight")) {
            int i = find(m, o);
            m.pauseBefore(m.card.get(i).id(), s);
            return s == 0 ? "No intermission before fight " + (i + 1) : "Intermission of " + clock(s) + " before fight " + (i + 1);
        }
        if (m.big()) throw new No("Red vs Blue or Extraction is on: go back to the arena first");
        if (s == 0) throw new No("How long?");
        if (m.pauseLeft() > 0) throw new No("An intermission is on already: add time to it", true);
        m.wantPause(s);
        return m.phase == Match.Phase.IDLE ? "Intermission of " + clock(s) + " starts now" : "Intermission of " + clock(s) + " after this fight";
    }

    /** Somebody goes to a place of the pool (1 = the top), or with place 0 back to where they belong. Only up: nobody can be put down. */
    private static String push(Match m, JsonObject o) {
        Viewers.Viewer v = m.viewers.get(need(o, "viewer"));
        if (v == null) throw new No("They are not here any more", true);
        int to = (int) num(o, "place");
        if (to <= 0) {
            if (v.pushed < 0) throw new No("Nobody moved " + v.name);
            m.unpush(v);
            return v.name + " is back at their own place in the pool";
        }
        here(v);
        for (Match.Bout b : m.card.subList(Math.min(m.cardAt, m.card.size()), m.card.size())) if (b.all().contains(v)) throw new No(v.name + " is on the card already");
        if (m.fighting(v) >= 0) throw new No(v.name + " is fighting right now");
        int now = m.poolNow().indexOf(v) + 1;
        if (now > 0 && to >= now) throw new No(to == now ? v.name + " is there already" : "People can only be moved up");
        m.push(v, to - 1);
        return v.name + " moves up in the pool: " + (now > 0 ? now : "not in it") + " is now " + (m.poolNow().indexOf(v) + 1);
    }

    private static List<Long> ids(JsonObject o, String k) {
        List<Long> l = new ArrayList<>();
        if (o.get(k) instanceof JsonArray a) for (JsonElement e : a) l.add(e.getAsLong());
        return l;
    }

    private static void sameCard(Match m, JsonObject o) {
        if (!open(m).equals(ids(o, "seen"))) throw new No("The card changed just now. Look at it again, then make your change", true);
    }

    private static String order(Match m, JsonObject o) {
        sameCard(m, o);
        List<Long> now = open(m), want = ids(o, "order");
        if (want.equals(now)) throw new No("Nothing to change");
        if (want.size() != now.size() || !new HashSet<>(want).equals(new HashSet<>(now))) throw new No("That order has other fights in it than the card", true);
        int from = firstOpen(m);
        if (!want.get(0).equals(now.get(0))) recall(m, from);
        Map<Long, Match.Bout> by = new LinkedHashMap<>();
        for (int i = from; i < m.card.size(); i++) by.put(m.card.get(i).id(), m.card.get(i));
        StringBuilder b = new StringBuilder("New order: ");
        for (int k = 0; k < want.size(); k++) {
            m.card.set(from + k, by.get(want.get(k)));
            b.append(k == 0 ? "" : ", then ").append(title(m, by.get(want.get(k))));
        }
        return b.toString();
    }

    private static String redraw(Match m, JsonObject o) {
        sameCard(m, o);
        int from = firstOpen(m);
        if (from >= m.card.size()) throw new No("There are no fights left on this card: the next card is drawn by itself");
        recall(m, from);
        while (m.card.size() > from) drop(m, m.card.size() - 1);
        return "Threw away what was left of the card: a new one is drawn " + (m.duel == null ? "now" : "after this fight");
    }

    // ---- the fight on the floor

    /** The fight that is on now, so a late click never hits the next one. */
    private static String floorKey(Match m) {
        if (m.duel == null || m.big() || (m.phase != Match.Phase.INTRO && m.phase != Match.Phase.FIGHT)) return "";
        return "f" + m.finished + "|" + m.duel.f[0].viewer.id + "|" + System.identityHashCode(m.duel);
    }

    private static void sameFloor(Match m, JsonObject o) {
        String k = floorKey(m);
        if (k.isEmpty()) throw new No("No fight is on right now", true);
        if (!k.equals(str(o, "seen"))) throw new No("That fight is over already", true);
    }

    private static String skip(Match m, JsonObject o) {
        sameFloor(m, o);
        String who = m.floorTitle();
        boolean ofCard = m.onFloorIsCard;
        m.callOff();
        if (ofCard && m.cardAt < m.card.size()) drop(m, m.cardAt);
        return "Called off " + who + ": nobody wins, everybody keeps their gear";
    }

    // ---- events

    private static String mode(Match m, String id) {
        ArenaConfig cfg = m.config();
        if (m.rvb.on() || m.rvb.building()) throw new No("Red vs Blue is on: go back to the arena first");
        if (m.ex.on() || m.ex.building()) throw new No("Extraction is on: go back to the arena first");
        String now = cfg.onlyOneVsOne ? "1v1" : cfg.cardMode.isEmpty() ? "mixed" : cfg.cardMode;
        if (id.equals(now)) throw new No("It is that already", true);
        if (id.equals("1v1")) return m.onlyOneVsOne();
        if (!id.equals("mixed") && !(KINDS.contains(id) && !id.isEmpty())) throw new No("Unknown mode");
        String said = m.wantMode(id.equals("mixed") ? "" : id);
        if (said.startsWith("Game modes need")) throw new No(said);
        return id.equals("mixed") ? "Mixed fight cards again: 1v1s and a special event" : "Every fight is " + m.modeName(id) + " from now on";
    }

    private static String king(Match m, boolean on) {
        if (on == m.kingWanted) throw new No(on ? "King of the Castle is coming up already" : "King of the Castle is not coming up", true);
        String said = m.wantKing();
        if (on != m.kingWanted) throw new No(said);
        return said;
    }

    private static String rvb(Match m, boolean on) {
        boolean is = m.rvb.on() ? !m.rvb.leaving() : m.rvb.coming() || m.rvb.building();
        if (on == is) throw new No(on ? "Red vs Blue is on or coming up already" : "Red vs Blue is off or ending already", true);
        if (on && (m.ex.on() || m.ex.coming() || m.ex.building())) throw new No("Extraction is on or coming up: end that first");
        if (on && m.config().rvbArenaBuilt <= 0) throw new No("The Red vs Blue stadium is not built yet: press its button in the game the first time");
        return m.rvb.on() && m.rvb.leaving() ? m.rvb.stay() : m.rvb.button("rvb");
    }

    private static String extraction(Match m, boolean on) {
        if (m.ex.leaving()) throw new No("Everybody is on their way out, a few seconds", true);
        if (on == (m.ex.on() || m.ex.coming() || m.ex.building())) throw new No(on ? "Extraction is on or coming up already" : "Extraction is off already", true);
        if (on && (m.rvb.on() || m.rvb.coming() || m.rvb.building())) throw new No("Red vs Blue is on or coming up: end that first");
        if (on && m.config().extractionArenaBuilt <= 0) throw new No("The extraction arena is not built yet: press its button in the game the first time");
        return m.ex.button(Extraction.ID);
    }

    private static String biome(Match m, String name) {
        if (!m.big()) throw new No("Neither Red vs Blue nor Extraction is on");
        RvbLand land = m.ex.on() ? m.ex.land : m.rvb.land;
        if (!RvbLand.names().contains(name)) throw new No("Unknown battlefield");
        if (land.queued()) throw new No("A viewer's gift changes the battlefield next: that goes first");
        String said = land.set(name);
        if (!said.startsWith("The field turns")) throw new No(said);
        return said;
    }

    private static String dial(Match m, String name, JsonObject o) {
        for (Dial d : DIALS) {
            if (!d.field.equals(name)) continue;
            double now = get(m.config(), d.field), want = dbl(o, "value");
            if (Math.abs(now - dbl(o, "seen")) > 1e-6) throw new No("Somebody changed that just now: it is " + plain(now), true);
            if (!(want >= d.min && want <= d.max)) throw new No(d.label + " can be " + plain(d.min) + " to " + plain(d.max));
            try {
                Field f = ArenaConfig.class.getField(d.field);
                if (f.getType() == int.class) f.setInt(m.config(), (int) Math.round(want));
                else f.setDouble(m.config(), want);
            } catch (ReflectiveOperationException e) {
                throw new No("This arena build has no " + d.label);
            }
            ConfigIO.save(m.config());
            return d.group + ", " + d.label.toLowerCase(java.util.Locale.ROOT) + ": " + plain(now) + " is now " + plain(get(m.config(), d.field)) + (d.unit.isEmpty() ? "" : " " + d.unit);
        }
        throw new No("Unknown setting");
    }

    /** How often an event comes up on mixed cards. */
    private static String odds(Match m, String id, JsonObject o) {
        if (!KINDS.contains(id) || id.isEmpty()) throw new No("Unknown event");
        double now = m.config().modeOdds.getOrDefault(id, 0.0), want = dbl(o, "value");
        if (Math.abs(now - dbl(o, "seen")) > 1e-6) throw new No("Somebody changed that just now: it is " + plain(now), true);
        if (!(want >= 0 && want <= 100)) throw new No("Pick 0 (never) to 100");
        m.config().modeOdds = new LinkedHashMap<>(m.config().modeOdds);
        m.config().modeOdds.put(id, want);
        ConfigIO.save(m.config());
        return "How often " + m.modeName(id) + " comes up: " + plain(now) + " is now " + plain(want);
    }

    private static double get(ArenaConfig c, String field) {
        try {
            return ((Number) ArenaConfig.class.getField(field).get(c)).doubleValue();
        } catch (ReflectiveOperationException e) {
            return 0;
        }
    }

    // ---- what the crew sees

    private static String kindName(Match m, String kind) { return kind.isEmpty() ? "1v1" : m.modeName(kind); }

    static String title(Match m, Match.Bout b) {
        return b.mode().startsWith("ffa") ? kindName(m, b.mode()) : (b.mode().isEmpty() ? "" : kindName(m, b.mode()) + ": ") + b.text();
    }

    /** The open fights in words, for the log. */
    private static String words(Match m) {
        StringBuilder s = new StringBuilder();
        for (int i = firstOpen(m); i < m.card.size(); i++) s.append(s.isEmpty() ? "" : " | ").append(i + 1).append(". ").append(title(m, m.card.get(i)));
        return s.isEmpty() ? "no fights left on the card" : s.toString();
    }

    private static JsonArray side(List<Viewers.Viewer> l) {
        JsonArray a = new JsonArray();
        for (Viewers.Viewer v : l) {
            JsonObject o = new JsonObject();
            o.addProperty("id", v.id);
            o.addProperty("name", v.name);
            a.add(o);
        }
        return a;
    }

    private static JsonObject show(Match m) {
        ArenaConfig cfg = m.config();
        JsonObject o = new JsonObject();
        o.addProperty("phase", m.phase.name());
        o.addProperty("walkingIn", m.walkingIn());
        o.addProperty("secondsLeft", m.secondsLeft());
        o.addProperty("breakLeft", m.breakLeft());
        o.addProperty("match", m.finished + 1);
        // the floor
        JsonObject f = new JsonObject();
        f.addProperty("key", floorKey(m));
        if (m.duel != null && !m.big() && m.duel.f.length > 0) {
            f.addProperty("title", m.floorTitle());
            f.addProperty("ofCard", m.onFloorIsCard);
            JsonArray who = new JsonArray();
            for (Duel.Fighter x : m.duel.f) {
                JsonObject j = new JsonObject();
                j.addProperty("name", x.viewer.name);
                j.addProperty("team", x.team);
                j.addProperty("health", Math.max(0, Math.round(x.health)));
                j.addProperty("max", Math.round(x.maxHealth));
                j.addProperty("down", x.down);
                who.add(j);
            }
            f.add("fighters", who);
        }
        o.add("floor", f);
        // the card
        JsonArray card = new JsonArray();
        Map<Viewers.Viewer, Long> in = new java.util.HashMap<>();
        for (int i = 0; i < m.card.size(); i++) {
            Match.Bout b = m.card.get(i);
            JsonObject j = new JsonObject();
            j.addProperty("id", b.id());
            j.addProperty("kind", b.mode());
            j.addProperty("name", kindName(m, b.mode()));
            j.addProperty("sig", sig(b));
            j.addProperty("state", i < m.cardAt ? "done" : i < firstOpen(m) ? "floor" : i == m.cardAt && m.nextIsCard ? "down" : "open");
            j.addProperty("won", i < m.cardWon.length() ? String.valueOf(m.cardWon.charAt(i)) : "-");
            j.addProperty("grudge", b.grudge());
            j.addProperty("redSays", b.side(0));
            j.addProperty("blueSays", b.side(1));
            j.add("red", side(b.red()));
            j.add("blue", side(b.blue()));
            card.add(j);
            if (i >= firstOpen(m)) for (Viewers.Viewer v : b.all()) in.putIfAbsent(v, b.id());
        }
        o.add("card", card);
        o.addProperty("most", MOST);
        // everybody here: the pool in its order, then the rest
        Set<Viewers.Viewer> all = new java.util.LinkedHashSet<>(m.poolNow());
        int pool = all.size();
        all.addAll(m.viewers.all());
        JsonArray people = new JsonArray();
        int n = 0;
        for (Viewers.Viewer v : all) {
            n++;
            if (v.away) continue;
            JsonObject j = new JsonObject();
            j.addProperty("id", v.id);
            j.addProperty("name", v.name);
            if (n <= pool) j.addProperty("place", n);
            j.addProperty("power", Math.round(v.strength));
            j.addProperty("wins", v.wins);
            if (v.sitOut) j.addProperty("out", true);
            if (m.fighting(v) >= 0) j.addProperty("fighting", true);
            if (in.containsKey(v)) j.addProperty("fight", in.get(v));
            people.add(j);
        }
        o.add("people", people);
        // events
        JsonObject e = new JsonObject();
        e.addProperty("mode", cfg.onlyOneVsOne ? "1v1" : cfg.cardMode.isEmpty() ? "mixed" : cfg.cardMode);
        e.addProperty("king", m.kingWanted);
        e.addProperty("kingOn", m.kingFight());
        e.addProperty("rvbOn", m.rvb.on());
        e.addProperty("rvbComing", m.rvb.coming() || m.rvb.building());
        e.addProperty("rvbLeaving", m.rvb.leaving());
        e.addProperty("rvbBuilt", cfg.rvbArenaBuilt > 0);
        if (m.rvb.on()) {
            e.addProperty("rvbStatus", m.rvb.status());
            e.addProperty("biome", String.valueOf(m.rvb.land.now()));
        }
        e.addProperty("exOn", m.ex.on());
        e.addProperty("exComing", m.ex.coming() || m.ex.building());
        e.addProperty("exLeaving", m.ex.leaving());
        e.addProperty("exBuilt", cfg.extractionArenaBuilt > 0);
        if (m.ex.on()) {
            e.addProperty("exStatus", m.ex.line());
            e.addProperty("biome", String.valueOf(m.ex.land.now()));
        }
        JsonArray biomes = new JsonArray();
        for (String s : RvbLand.names()) biomes.add(s);
        e.add("biomes", biomes);
        JsonArray kinds = new JsonArray();
        for (String k : KINDS) {
            JsonObject j = new JsonObject();
            j.addProperty("id", k);
            j.addProperty("name", kindName(m, k));
            boolean crowd = k.equals("king") || k.equals("mode_all");
            j.addProperty("red", crowd ? 1 : teams(k, 0));
            j.addProperty("blue", crowd ? 0 : teams(k, 1));
            if (!k.isEmpty()) j.addProperty("odds", cfg.modeOdds.getOrDefault(k, 0.0));
            kinds.add(j);
        }
        e.add("kinds", kinds);
        JsonArray dials = new JsonArray();
        for (Dial d : DIALS) {
            JsonObject j = new JsonObject();
            j.addProperty("name", d.field);
            j.addProperty("group", d.group);
            j.addProperty("label", d.label);
            j.addProperty("unit", d.unit);
            j.addProperty("min", d.min);
            j.addProperty("max", d.max);
            j.addProperty("value", get(cfg, d.field));
            dials.add(j);
        }
        e.add("dials", dials);
        o.add("events", e);
        return o;
    }

    // ---- reading what was asked

    private static String str(JsonObject o, String k) {
        JsonElement e = o.get(k);
        return e == null || !e.isJsonPrimitive() ? null : e.getAsString();
    }

    private static String need(JsonObject o, String k) {
        String s = str(o, k);
        if (s == null) throw new No("Something is missing: " + k);
        return s;
    }

    private static boolean bool(JsonObject o, String k) { return Boolean.parseBoolean(need(o, k)); }

    private static double dbl(JsonObject o, String k) {
        try {
            return Double.parseDouble(need(o, k));
        } catch (NumberFormatException e) {
            throw new No("That is not a number");
        }
    }

    private static long num(JsonObject o, String k) { return (long) dbl(o, k); }

    private static String plain(double d) { return d == Math.rint(d) ? String.valueOf((long) d) : String.valueOf(d); }
}
