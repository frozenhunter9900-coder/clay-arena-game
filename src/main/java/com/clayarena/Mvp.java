package com.clayarena;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import net.neoforged.fml.loading.FMLPaths;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Stream records for the arena banners, kept in config/clayarena-mvp.json so a restart in the middle of
 * a stream loses nothing. A record is the best anyone did in one stream; it stays up until somebody beats it.
 * Only what TikTok reports is counted: likes are never estimated. Watch time is: TikTok sends no "left" event, so it is
 * the time a viewer's soldier was in the arena. Server thread only.
 */
public final class Mvp {
    public enum Cat {
        LIKES("MOST LIKES", "likes"), WINS("MOST WINS", "wins"), STREAK("BEST STREAK", "wins in a row"),
        PARRIES("PARRY KING", "parries"), HEADSHOTS("HEADSHOTS", "headshots"), GIFTS("TOP GIFTER", "gifts"),
        WATCH("LONGEST WATCH", ""), CHATS("MOST CHATS", "chats");
        public final String title, unit;
        Cat(String title, String unit) { this.title = title; this.unit = unit; }
    }

    /**
     * What every day has its numbered winner banners for, all of a day's streams added up: the first three
     * hang side by side, the underdog gets one a day too, and the fun ones after it are a single set that shows the latest day.
     */
    public enum Win {
        LIKES("MOST LIKES", "likes"), KILLS("MOST KILLS", "kills"), COINS("TOP GIFTER", "coins"), UNDERDOG("UNDERDOG", "wins"),
        HIT("HARDEST HIT", "damage"), FIRE("ON FIRE", "in a row"), TALKER("BIG TALKER", "chats"), WALL("BRICK WALL", "parries"),
        HUNTER("HEAD HUNTER", "headshots"), QUITS("NEVER QUITS", "fights");
        static final int MAIN = 3;
        public final String title, unit;
        Win(String title, String unit) { this.title = title; this.unit = unit; }

        /** One set that always shows the latest day, instead of a banner for every day. */
        boolean latest() { return ordinal() > UNDERDOG.ordinal(); }

        long of(Tally t) {
            return switch (this) {
                case LIKES -> t.get(Cat.LIKES);
                case KILLS -> t.kills;
                case COINS -> t.coins;
                // did well and took part without power: TikTok hardly let any like through, and no gifts either
                case UNDERDOG -> t.get(Cat.LIKES) <= 100 && t.coins == 0 && t.get(Cat.CHATS) >= 10 && t.get(Cat.WINS) >= 3 ? t.get(Cat.WINS) : 0;
                case HIT -> t.hardest;
                case FIRE -> t.get(Cat.STREAK) >= 3 ? t.get(Cat.STREAK) : 0;
                case TALKER -> t.get(Cat.CHATS);
                case WALL -> t.get(Cat.PARRIES);
                case HUNTER -> t.get(Cat.HEADSHOTS);
                case QUITS -> t.get(Cat.WINS) + t.losses;
            };
        }
    }

    /** Who leads (and in the end won) one day; "stream" is the day's number. */
    public static final class Winner {
        public int stream;
        public Win kind;
        public String id, name;
        public long value;
        /** Its banner went up once; from then on it is only moved by hand. */
        boolean hung;
        /** Picked by the streamer: nobody takes it over. */
        boolean picked;
    }

    public static final class Record {
        public String id, name;
        public long value;
    }

    static final class Tally {
        String name;
        long lastSeen, run;
        Map<Cat, Long> n = new LinkedHashMap<>();
        /** Gift coins this stream (picks the king of the castle, also after a restart of the game). */
        long coins;
        /** This stream's lost matches and hardest single hit (leaderboard TV). */
        long losses, hardest;
        /** Soldiers this viewer's soldier knocked out this stream. */
        long kills;

        long get(Cat c) { return n.getOrDefault(c, 0L); }

        /** Another stream of the same day on top. */
        void add(Tally o) {
            if (o.name != null) name = o.name;
            lastSeen = Math.max(lastSeen, o.lastSeen);
            o.n.forEach((c, v) -> n.merge(c, v, c == Cat.STREAK ? Math::max : Long::sum));
            coins += o.coins;
            losses += o.losses;
            hardest = Math.max(hardest, o.hardest);
            kills += o.kills;
        }
    }

    static final class Data {
        /** The banners were hung once; from then on they are only moved by hand. */
        boolean hung;
        /** Names on the OG banners, in order. */
        List<String> ogs = new ArrayList<>();
        /** Viewer ids that never take a record (the host). */
        List<String> skip = new ArrayList<>();
        Map<Cat, Record> records = new LinkedHashMap<>();
        long lastEvent;
        /** Number of the latest day that counted, and whether the numbers below are that day's. */
        int streams;
        boolean counts;
        /** When the numbers below started. */
        long start;
        List<Winner> winners = new ArrayList<>();
        /** The day the numbers below belong to (a stream past midnight stays with the day it started), and that day's earlier streams. */
        String day;
        Map<String, Tally> earlier = new LinkedHashMap<>();
        /** The fun banners that went up once. */
        List<Win> fun = new ArrayList<>();
        /** The plain white banners were taken down; where they hung (x, y, z, facing), three spots per stream. */
        boolean cleared;
        List<int[]> spots = new ArrayList<>();
        Map<String, Tally> stream = new LinkedHashMap<>();
    }

    /** This long without any event and the next one starts a new stream. */
    private static final long NEW_STREAM_MS = 3 * 3_600_000L;
    /** A viewer quiet for this long is no longer counted as watching. */
    private static final long IDLE_MS = 15 * 60_000L;
    private static final int WATCH_STEP_MS = 5000;
    /** A stream gets its number once it ran this long with this many viewers, so a quick test never takes one. */
    private static final long COUNTS_AFTER_MS = 30 * 60_000L;
    private static final int COUNTS_VIEWERS = 20;

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();
    private static final Path FILE = FMLPaths.CONFIGDIR.get().resolve("clayarena-mvp.json");

    Data data = new Data();
    /** Test viewers (the stress test): shown on the leaderboard TV while no real viewer is around, never saved, never a record. */
    private final Map<String, Tally> trial = new LinkedHashMap<>();
    /** Tests don't count until this long after the last real event, so a test button can't take the board over during a stream. */
    private static final long TRIAL_AFTER_MS = 5 * 60_000L;
    private boolean dirty, broken;
    private long lastWatch;

    Mvp() { load(); }

    void load() {
        broken = false;
        data = new Data();
        if (!Files.exists(FILE)) return;
        try {
            Data d = GSON.fromJson(Files.readString(FILE, StandardCharsets.UTF_8), Data.class);
            if (d != null) data = d;
            if (data.ogs == null) data.ogs = new ArrayList<>();
            if (data.skip == null) data.skip = new ArrayList<>();
            if (data.records == null) data.records = new LinkedHashMap<>();
            if (data.stream == null) data.stream = new LinkedHashMap<>();
            data.records.values().removeIf(r -> r == null || r.name == null);
            data.records.remove(null);
            if (data.winners == null) data.winners = new ArrayList<>();
            if (data.spots == null) data.spots = new ArrayList<>();
            if (data.earlier == null) data.earlier = new LinkedHashMap<>();
            if (data.fun == null) data.fun = new ArrayList<>();
            data.earlier.values().removeIf(t -> t == null || t.n == null);
            if (data.day == null && data.start > 0) data.day = day(data.start);
            data.winners.removeIf(w -> w == null || w.kind == null || w.name == null);
            data.spots.removeIf(s -> s == null || s.length != 4);
            data.stream.values().removeIf(t -> t == null || t.n == null);
        } catch (IOException | RuntimeException e) {
            broken = true; // never write over a file that could not be read (a typo while editing it by hand)
            data = new Data();
            ClayArena.LOGGER.warn("Clay Arena: could not read {} ({}): records are not saved until it is fixed", FILE, e.toString());
        }
    }

    void save() {
        if (broken || !dirty) return;
        try {
            Path tmp = FILE.resolveSibling(FILE.getFileName() + ".tmp");
            Files.writeString(tmp, GSON.toJson(data), StandardCharsets.UTF_8);
            Files.move(tmp, FILE, StandardCopyOption.REPLACE_EXISTING);
            dirty = false;
        } catch (IOException e) {
            ClayArena.LOGGER.warn("Clay Arena: could not save {}: {}", FILE, e.toString());
        }
    }

    void changed() { dirty = true; }

    /** The date on the streamer's clock. */
    private static String day(long ms) {
        return java.time.Instant.ofEpochMilli(ms).atZone(java.time.ZoneId.systemDefault()).toLocalDate().toString();
    }

    private void streamOver() {
        data.stream.forEach((id, t) -> data.earlier.computeIfAbsent(id, k -> new Tally()).add(t));
        data.stream.clear();
    }

    /** Everybody's numbers of the whole day. */
    private Map<String, Tally> today() {
        if (data.earlier.isEmpty()) return data.stream;
        Map<String, Tally> all = new LinkedHashMap<>();
        for (var m : List.of(data.earlier, data.stream)) m.forEach((id, t) -> all.computeIfAbsent(id, k -> new Tally()).add(t));
        return all;
    }

    private static boolean test(String id) { return id.startsWith("test:"); }

    private Tally tally(Viewers.Viewer v) {
        Tally t = (test(v.id) ? trial : data.stream).computeIfAbsent(v.id, k -> new Tally());
        t.name = v.name;
        return t;
    }

    /** A test viewer while real ones are around: not counted at all. */
    private boolean ignored(String id) { return TestCrowd.is(id) || test(id) && System.currentTimeMillis() - data.lastEvent < TRIAL_AFTER_MS; }

    void event(Viewers.Viewer v, String type, int count) {
        if (ignored(v.id)) return;
        long now = System.currentTimeMillis();
        if (!test(v.id)) {
            if (now - data.lastEvent > NEW_STREAM_MS) {
                if (day(now).equals(data.day)) {
                    streamOver(); // the same day goes on
                } else {
                    data.stream.clear();
                    data.earlier.clear();
                    data.counts = false;
                    data.day = day(now);
                }
                data.start = now;
            }
            if (data.day == null) data.day = day(now);
            if (data.start == 0) data.start = now;
            data.lastEvent = now;
            trial.clear();
        }
        tally(v).lastSeen = now;
        dirty = true;
        switch (type) {
            case "like" -> add(v, Cat.LIKES, Math.max(0, count));
            case "gift" -> add(v, Cat.GIFTS, Math.max(1, count));
            case "chat" -> add(v, Cat.CHATS, 1);
            default -> { }
        }
    }

    void coins(Viewers.Viewer v, long n) {
        if (n <= 0 || ignored(v.id)) return;
        tally(v).coins += n;
        dirty = true;
    }

    void kill(Viewers.Viewer v) {
        if (ClayArena.match().testCrowd.on()) return; // beating a made-up chatter counts for nobody
        if (ignored(v.id)) return;
        tally(v).kills++;
        dirty = true;
    }

    Winner winner(int stream, Win kind) {
        for (Winner w : data.winners) if (w.stream == stream && w.kind == kind) return w;
        return null;
    }

    /** Gives a day with a real stream its number and keeps its leaders; they stay as they are once the next day's stream starts. */
    private void lead() {
        if (!data.counts) {
            if (data.start == 0 || data.lastEvent - data.start < COUNTS_AFTER_MS || data.stream.size() < COUNTS_VIEWERS) return;
            data.counts = true;
            data.streams++;
            dirty = true;
            ClayArena.LOGGER.info("Clay Arena: this is day {} ({})", data.streams, data.day);
        }
        Map<String, Tally> today = today();
        java.util.Set<String> has = new java.util.HashSet<>(); // the fun ones each go to somebody else, so more people get one
        for (Win k : Win.values()) {
            boolean main = k.ordinal() < Win.MAIN;
            Winner w = winner(data.streams, k);
            String id = null;
            long most = 0;
            if (w != null && w.picked) {
                has.add(w.id);
                Tally t = today.get(w.id);
                long v = t == null ? 0 : k == Win.UNDERDOG ? t.get(Cat.WINS) : k.of(t);
                if (v > w.value) {
                    w.value = v;
                    dirty = true;
                }
                continue;
            }
            for (var e : today.entrySet()) {
                if (e.getValue().name == null || data.skip.contains(e.getKey()) || Bans.hidden(e.getKey()) || !main && has.contains(e.getKey()) || k.of(e.getValue()) <= most) continue;
                id = e.getKey();
                most = k.of(e.getValue());
            }
            if (id == null) {
                if (w != null && !main && has.contains(w.id)) { // moved on to another banner, and nobody else is left for this one
                    data.winners.remove(w);
                    dirty = true;
                }
                continue;
            }
            if (!main) has.add(id);
            if (w != null && (main ? most <= w.value : most == w.value && id.equals(w.id))) continue;
            if (w == null) {
                data.winners.add(w = new Winner());
                w.stream = data.streams;
                w.kind = k;
            }
            w.id = id;
            w.name = today.get(id).name;
            w.value = most;
            dirty = true;
        }
    }

    /** /arena underdog: the streamer's own pick for the latest day (the name as it shows in the arena, or the @name). */
    String underdog(String who) {
        if (data.streams == 0) return "No stream has counted yet";
        for (var e : today().entrySet()) {
            Tally t = e.getValue();
            if (t.name == null || !t.name.equalsIgnoreCase(who.strip()) && !e.getKey().equalsIgnoreCase(who.strip().replaceFirst("^@", ""))) continue;
            Winner w = winner(data.streams, Win.UNDERDOG);
            if (w == null) {
                data.winners.add(w = new Winner());
                w.stream = data.streams;
                w.kind = Win.UNDERDOG;
            }
            w.id = e.getKey();
            w.name = t.name;
            w.value = t.get(Cat.WINS);
            w.picked = true;
            dirty = true;
            save();
            return t.name + " is the underdog of day " + data.streams;
        }
        return "Nobody called " + who + " fought or chatted that day (names must match)";
    }

    /** Everything this viewer gifted this stream, in coins. */
    long coins(Viewers.Viewer v) {
        Tally t = data.stream.get(v.id);
        return Math.max(v.diamonds, t == null ? 0 : t.coins);
    }

    private void add(Viewers.Viewer v, Cat c, long n) {
        if (n > 0 && !ignored(v.id)) beat(v, c, tally(v).n.merge(c, n, Long::sum));
    }

    private void beat(Viewers.Viewer v, Cat c, long value) {
        if (test(v.id)) return;
        dirty = true;
        if (data.skip.contains(v.id)) return;
        Record r = data.records.get(c);
        if (r != null && value <= r.value) return;
        if (r == null) data.records.put(c, r = new Record());
        r.id = v.id;
        r.name = v.name;
        r.value = value;
    }

    /** Once per match, when it is decided. */
    private void result(Viewers.Viewer v, Tally t, boolean won) {
        if (won) {
            add(v, Cat.WINS, 1);
            t.run++;
            if (t.run > t.n.getOrDefault(Cat.STREAK, 0L)) {
                t.n.put(Cat.STREAK, t.run);
                beat(v, Cat.STREAK, t.run);
            }
        } else {
            t.run = 0;
            t.losses++;
        }
    }

    /** Red vs Blue: a match is over for somebody who fought in it. */
    void battleDone(Viewers.Viewer v, boolean won) {
        if (ClayArena.match().testCrowd.on()) return; // beating a made-up chatter counts for nobody
        if (ignored(v.id)) return;
        result(v, tally(v), won);
        dirty = true;
    }

    /** Red vs Blue: what a soldier did in one life. */
    void life(Viewers.Viewer v, int parries, int headHits, double hardest) {
        if (ClayArena.match().testCrowd.on()) return;
        if (ignored(v.id)) return;
        add(v, Cat.PARRIES, parries);
        add(v, Cat.HEADSHOTS, headHits);
        Tally t = tally(v);
        t.hardest = Math.max(t.hardest, Math.round(hardest));
        dirty = true;
    }

    void matchDone(Duel duel, int win) {
        if (ClayArena.match().testCrowd.on()) return;
        java.util.Set<String> won = new java.util.HashSet<>();
        java.util.Set<String> lost = new java.util.HashSet<>();
        for (Duel.Fighter x : duel.f) {
            Viewers.Viewer v = x.viewer;
            if (ignored(v.id)) continue;
            add(v, Cat.PARRIES, x.parries);
            add(v, Cat.HEADSHOTS, x.headHits);
            Tally t = tally(v);
            t.hardest = Math.max(t.hardest, Math.round(x.hardest));
            if (duel.ffa && x.team != win && (won.contains(v.id) || !lost.add(v.id))) continue; // one win or loss each, however often they fell
            if (duel.ffa && x.team == win) won.add(v.id);
            if (duel.castle && x.team == 1) { // a challenger may have been in more than once: the win is for those still standing
                if (x.down) {
                    if (!won.contains(v.id)) {
                        t.run = 0;
                        t.losses++;
                    }
                    continue;
                }
                if (x.team == win && !won.add(v.id)) continue;
            }
            result(v, t, x.team == win);
        }
        dirty = true;
    }

    // ---- the leaderboard TV (gold block): this stream only ----

    /** Everyone who counts this stream (not the host); nobody once the stream has been over for a while. */
    private List<Tally> streamers() {
        List<Tally> l = new ArrayList<>();
        if (!trial.isEmpty()) {
            for (var e : trial.entrySet()) if (e.getValue().name != null && !Bans.hidden(e.getKey())) l.add(e.getValue());
            return l;
        }
        if (System.currentTimeMillis() - data.lastEvent > NEW_STREAM_MS) return l;
        for (var e : data.stream.entrySet()) if (e.getValue().name != null && !data.skip.contains(e.getKey()) && !Bans.hidden(e.getKey())) l.add(e.getValue());
        return l;
    }

    /** The most wins this stream, best first, three texts each: name, wins, losses. Same wins: fewer losses first, then the longer streak. */
    List<String> topWins(int most) {
        List<Tally> l = streamers();
        l.removeIf(t -> t.n.getOrDefault(Cat.WINS, 0L) <= 0);
        l.sort(java.util.Comparator.comparingLong((Tally t) -> -t.n.get(Cat.WINS)).thenComparingLong(t -> t.losses)
                .thenComparingLong(t -> -t.n.getOrDefault(Cat.STREAK, 0L)));
        List<String> out = new ArrayList<>();
        for (Tally t : l.subList(0, Math.min(most, l.size()))) out.addAll(List.of(t.name, String.valueOf(t.n.get(Cat.WINS)), String.valueOf(t.losses)));
        return out;
    }

    /** The fun stats this stream, three texts each: title, who leads ("" = nobody yet), how much. */
    List<String> funStats() {
        List<Tally> l = streamers();
        List<String> out = new ArrayList<>();
        best(out, l, "MOST LIKES", t -> t.n.getOrDefault(Cat.LIKES, 0L), "");
        best(out, l, "HIGHEST GIFTED", t -> t.coins, " coins");
        best(out, l, "HARDEST HIT", t -> t.hardest, " damage");
        best(out, l, "BEST WIN STREAK", t -> t.n.getOrDefault(Cat.STREAK, 0L), " in a row");
        best(out, l, "MOST HEADSHOTS", t -> t.n.getOrDefault(Cat.HEADSHOTS, 0L), "");
        best(out, l, "PARRY KING", t -> t.n.getOrDefault(Cat.PARRIES, 0L), " parries");
        best(out, l, "MOST CHATS", t -> t.n.getOrDefault(Cat.CHATS, 0L), "");
        best(out, l, "LONGEST WATCH", t -> t.n.getOrDefault(Cat.WATCH, 0L) / 60_000, null);
        return out;
    }

    /** unit null = minutes, shown as hours and minutes. */
    private static void best(List<String> out, List<Tally> l, String title, java.util.function.ToLongFunction<Tally> of, String unit) {
        Tally top = null;
        for (Tally t : l) if (of.applyAsLong(t) > 0 && (top == null || of.applyAsLong(t) > of.applyAsLong(top))) top = t;
        long v = top == null ? 0 : of.applyAsLong(top);
        out.addAll(List.of(title, top == null ? "" : top.name, top == null ? "" : unit == null ? value(Cat.WATCH, v * 60_000) : (v < 1_000_000 ? String.format(java.util.Locale.ROOT, "%,d", v) : Num.big(v)) + unit));
    }

    /** /arena leaderboard reset: the stream's numbers start over (the banners' records stay, and the day's banners keep counting). */
    void newStream() {
        streamOver();
        trial.clear();
        dirty = true;
        save();
    }

    /**
     * The RESET button: the leaderboard TV starts empty. Records, winners and the stream's number stay: pressed in
     * the middle of a stream, it is still the same stream.
     */
    void clearBoard() {
        data.stream.clear();
        trial.clear();
        dirty = true;
        save();
    }

    void tick(Viewers viewers) {
        long now = System.currentTimeMillis();
        if (now - lastWatch < WATCH_STEP_MS) return;
        long step = Math.min(now - lastWatch, 2 * WATCH_STEP_MS);
        lastWatch = now;
        for (Viewers.Viewer v : viewers.all()) {
            if (!v.away && v.lastSeen > 0 && now - v.lastSeen < IDLE_MS) add(v, Cat.WATCH, step);
        }
        lead();
    }

    static String value(Cat c, long v) {
        if (c == Cat.WATCH) return v / 3_600_000 + "h " + v / 60_000 % 60 + "m";
        return (v < 1_000_000 ? String.format(java.util.Locale.ROOT, "%,d", v) : Num.big(v)) + " " + c.unit;
    }
}
