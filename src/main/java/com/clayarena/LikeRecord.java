package com.clayarena;

import com.google.gson.Gson;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * The like tracker: how far the marathon is on its way to the like goal. It goes by TikTok's own total of each LIVE
 * (the bridge sends it along with every like), which starts at 0 with every LIVE, so the LIVEs are kept apart and added up. A total
 * only ever says how many there are by now: likes missed while the game was closed are in the next one, and none counts twice.
 * Kept in config/clayarena-likes.json.
 */
final class LikeRecord {
    private static final Gson GSON = new Gson();

    /** One LIVE: TikTok's total by now, what it already had when the marathon began, and when it was last heard of. */
    static final class Live {
        long likes, before, last;
    }

    /** What survives a restart: every LIVE by TikTok's number, and likes added by hand. */
    static final class Saved {
        Map<String, Live> lives = new LinkedHashMap<>();
        String now = "";
        long extra;
    }

    private static Saved s = new Saved();
    private static boolean loaded, dirty;
    private static long saved;

    private LikeRecord() {}

    // ---- counting ---------------------------------------------------------------------------------------------------

    /** TikTok's own total for a LIVE, out of the bridge's message (any thread). */
    static synchronized void heard(String room, long likes) {
        ArenaConfig cfg = ClayArena.config();
        if (cfg == null) return;
        load();
        if (heard(s, room, likes, System.currentTimeMillis(), from(cfg))) dirty = true;
    }

    static boolean heard(Saved s, String room, long likes, long ms, long from) {
        if (room == null || !room.matches("\\d{1,19}") || likes <= 0) return false;
        Live l = s.lives.computeIfAbsent(room, k -> new Live());
        if (likes <= l.likes) return false; // late or repeated
        l.likes = likes;
        l.last = ms;
        if (ms < from) l.before = likes; // the marathon has not begun
        if (s.now.isEmpty() || newer(room, s.now)) s.now = room;
        return true;
    }

    /** TikTok numbers its LIVEs upwards. */
    private static boolean newer(String a, String b) { return a.length() != b.length() ? a.length() > b.length() : a.compareTo(b) > 0; }

    static long live(Saved s) {
        Live l = s.lives.get(s.now);
        return l == null ? 0 : l.likes;
    }

    /** What counts towards the goal: the whole marathon, or only this LIVE (also until the marathon begins, so there is something to see). */
    static long total(Saved s, boolean marathon, long ms, long from) {
        if (!marathon || ms < from) return live(s);
        long sum = s.extra;
        for (Live l : s.lives.values()) sum += l.likes - l.before;
        return Math.max(0, sum);
    }

    /** The marathon's first midnight on this PC's clock; without a date that can be read, everything counts. */
    private static long from(ArenaConfig cfg) {
        try {
            return LocalDate.parse(cfg.likeGoalFrom).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli();
        } catch (RuntimeException e) {
            return 0;
        }
    }

    // ---- the game ---------------------------------------------------------------------------------------------------

    /** Every second: tells the TVs, and writes it down when something is new. */
    static synchronized void tick(ArenaConfig cfg, DropParty party) {
        load();
        long ms = System.currentTimeMillis(), from = from(cfg);
        long[] meter = party.meter();
        GuardNet.tvLikes(total(s, cfg.likeGoalWholeMarathon, ms, from), Math.max(1, cfg.likeGoal), cfg.likeGoalAbout, meter[0], meter[1]);
        if (dirty && ms - saved >= 5000) save();
    }

    static synchronized void close() { if (dirty) save(); }

    /** By hand, for a LIVE the game never heard of (or too much of it: a negative number). */
    static synchronized String add(long likes) {
        load();
        s.extra += likes;
        save();
        return status(ClayArena.config());
    }

    static synchronized String status(ArenaConfig cfg) {
        load();
        long ms = System.currentTimeMillis(), from = from(cfg);
        return String.format(Locale.US, "Likes: %,d of %,d (%s) | this LIVE %,d | %d LIVEs known, %,d added by hand", total(s, cfg.likeGoalWholeMarathon, ms, from), cfg.likeGoal,
                !cfg.likeGoalWholeMarathon ? "this LIVE only" : ms < from ? "this LIVE only until " + cfg.likeGoalFrom : "all LIVEs since " + cfg.likeGoalFrom, live(s), s.lives.size(), s.extra);
    }

    // ---- the file ---------------------------------------------------------------------------------------------------

    private static Path file() { return ConfigIO.path().resolveSibling("clayarena-likes.json"); }

    private static void load() {
        if (loaded) return;
        loaded = true;
        Path f = file();
        if (!Files.exists(f)) return;
        try {
            Saved r = GSON.fromJson(Files.readString(f), Saved.class);
            if (r == null || r.lives == null || r.now == null || r.lives.containsValue(null)) throw new IOException("not complete");
            s = r;
        } catch (IOException | RuntimeException e) { // kept aside, so nothing is written over it
            ClayArena.LOGGER.warn("Clay Arena likes: could not read {}, the count starts over: {}", f, e.toString());
            try {
                Files.move(f, f.resolveSibling(f.getFileName() + ".unreadable-" + System.currentTimeMillis()));
            } catch (IOException ignored) { }
        }
    }

    private static void save() {
        saved = System.currentTimeMillis();
        try {
            Path f = file(), tmp = f.resolveSibling(f.getFileName() + ".tmp");
            Files.writeString(tmp, GSON.toJson(s));
            Files.move(tmp, f, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            dirty = false;
        } catch (IOException e) {
            ClayArena.LOGGER.warn("Clay Arena likes: could not write {}: {}", file(), e.toString());
        }
    }
}
