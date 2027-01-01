package com.clayarena;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

/**
 * The chat's personality: how and when each viewer chats decides where their soldier wants to sit.
 *  - talkers push up to the front: the entrance under the TV with the diamond block (see {@link Venue#front})
 *  - lurkers now and then slip further back, a step at a time; they never leave because of it
 *  - viewers who keep @'ing each other sit together
 * No Minecraft in here: seats are plain numbers, so it can be tested on its own.
 */
public final class CrowdMood {
    /** What the arena remembers about one viewer's chatting. Lives as long as the viewer does. */
    public static final class Mood {
        double heat;             // attention: goes up with every chat, halves every crowdHeatHalfMinutes
        long heatAt;
        double burst;            // chats in the last half minute or so (spam counts less and less)
        long burstAt;
        String lastText = "";
        long lastChat;           // 0 = has not said anything yet
        long firstSeen;
        double drift;            // steps back into the crowd while lurking
        long nextDrift;
        long movedAt;
        /** Their own taste, 0 = front to 1 = back: the part of the choice that is not about talking. Below 0: not drawn yet. */
        double luck = -1, own;
        /** Where luck and own come from (the same in every stream; 0 = chance), and the number of the seat they always come back to (-1 = none). */
        long seed;
        int home = -1;
        boolean afk;             // "!afk": the very back row, whatever they chat
        /** viewer id -> how often they @'d them lately {amount, when}. */
        final Map<String, double[]> mentions = new HashMap<>();
    }

    /** One viewer in the stands as the seating sees them. seat = index into the seats; fixed = not to be moved now. */
    public record Sitter(String id, Mood mood, int seat, boolean fixed) {}

    /** A soldier gets up and goes to another seat. Two moves that trade seats always come as a pair. */
    public record Move(String id, int seat) {}

    private static final double BURST_MS = 20_000;
    private final Random random;

    public CrowdMood(Random random) { this.random = random; }

    private static double fade(double v, long since, long now, double halfMs) {
        return v <= 0 ? 0 : v * Math.pow(0.5, Math.max(0, now - since) / halfMs);
    }

    public static double heat(Mood m, ArenaConfig cfg, long now) {
        return fade(m.heat, m.heatAt, now, Math.max(0.1, cfg.crowdHeatHalfMinutes) * 60_000);
    }

    private static void warm(Mood m, double by, ArenaConfig cfg, long now) {
        m.heat = Math.min(cfg.crowdMaxHeat, heat(m, cfg, now) + by);
        m.heatAt = now;
    }

    /** How much one chat says "look at me". */
    static double weight(Mood m, String text, ArenaConfig cfg, long now) {
        String t = text == null ? "" : text.strip().toLowerCase(java.util.Locale.ROOT);
        double w = 1;
        if (t.indexOf('?') >= 0) w += 0.5;                      // asking something
        if (t.split("\\s+").length >= 4) w += 0.3;              // a real sentence
        if (cfg.hostNames != null) for (String h : cfg.hostNames) {
            if (h != null && !h.isBlank() && t.contains(h.toLowerCase(java.util.Locale.ROOT))) { w += 1; break; } // talking to the streamer
        }
        if (!t.isEmpty() && t.equals(m.lastText)) w *= 0.25;    // the same line again
        return w / (1 + fade(m.burst, m.burstAt, now, BURST_MS)); // steady talking beats a burst of spam
    }

    public void chat(Mood m, String text, ArenaConfig cfg, long now) {
        warm(m, weight(m, text, cfg, now), cfg, now);
        m.burst = fade(m.burst, m.burstAt, now, BURST_MS) + 1;
        m.burstAt = now;
        m.lastText = text == null ? "" : text.strip().toLowerCase(java.util.Locale.ROOT);
        m.lastChat = now;
        m.drift = 0; // spoke up: no longer hiding at the back
        m.nextDrift = 0;
    }

    public void gift(Mood m, ArenaConfig cfg, long now) {
        warm(m, 1, cfg, now);
        m.lastChat = now;
        m.drift = 0;
        m.nextDrift = 0;
    }

    public void mention(Mood from, String to, ArenaConfig cfg, long now) {
        double[] d = from.mentions.computeIfAbsent(to, k -> new double[]{0, now});
        d[0] = Math.min(6, fade(d[0], (long) d[1], now, cfg.crowdFriendHalfMinutes * 60_000) + 1);
        d[1] = now;
    }

    /** 0..1: how much two viewers belong together. They must keep @'ing each other; one-sided @s hardly count. */
    static double bond(Mood a, String aId, Mood b, String bId, ArenaConfig cfg, long now) {
        double x = mentions(a, bId, cfg, now), y = mentions(b, aId, cfg, now);
        double s = Math.min(x, y) + 0.2 * Math.max(x, y);
        return s < 1.5 ? 0 : Math.min(1, s / 4);
    }

    private static double mentions(Mood m, String id, ArenaConfig cfg, long now) {
        double[] d = m.mentions.get(id);
        return d == null ? 0 : fade(d[0], (long) d[1], now, Math.max(0.1, cfg.crowdFriendHalfMinutes) * 60_000);
    }

    /** The heat that counts as "front row" right now: that of the last talker who fits there, so a quiet chat has a front too. */
    static double frontHeat(java.util.Collection<Mood> all, ArenaConfig cfg, long now) {
        double[] h = all.stream().mapToDouble(m -> -heat(m, cfg, now)).sorted().toArray();
        double nth = h.length == 0 ? 0 : -h[Math.min(h.length, Math.max(1, cfg.crowdFrontRow)) - 1];
        return Math.max(1.5, nth);
    }

    /** Lurkers now and then decide to sit further back. */
    void drift(Mood m, ArenaConfig cfg, long now) {
        if (m.firstSeen == 0) m.firstSeen = now;
        long quiet = now - Math.max(m.lastChat, m.firstSeen);
        if (quiet < cfg.crowdLurkMinutes * 60_000) return;
        if (m.nextDrift == 0) m.nextDrift = now + (long) (random.nextDouble() * cfg.crowdDriftSeconds * 1000);
        if (now < m.nextDrift) return;
        m.drift = Math.min(12, m.drift + 1);
        m.nextDrift = now + (long) ((0.5 + random.nextDouble()) * cfg.crowdDriftSeconds * 1000);
    }

    /** How far from the front a viewer wants to sit: 0 = the front itself, far = the furthest seat there is. */
    static double want(Mood m, double frontHeat, double far, ArenaConfig cfg, long now) {
        if (m.afk) return far;
        double h = Math.min(1, heat(m, cfg, now) / frontHeat);
        return far * place(m, Math.min(0.85, 0.35 * (1 - h) + m.drift * 0.1), cfg);
    }

    /** The same for somebody who has a seat of their own: the quieter they are, the more it is as far back as that. */
    private static double want(Mood m, double frontHeat, double far, double[][] seats, ArenaConfig cfg, long now) {
        double w = want(m, frontHeat, far, cfg, now), h = homesick(m, frontHeat, seats, cfg, now);
        return h <= 0 ? w : (1 - h) * w + h * seats[m.home][3];
    }

    /** 0 to 1: how much their own seat counts, less the more they talk. */
    private static double homesick(Mood m, double frontHeat, double[][] seats, ArenaConfig cfg, long now) {
        if (m.home < 0 || m.home >= seats.length) return 0;
        return m.afk ? 1 : 1 - Math.min(1, heat(m, cfg, now) / frontHeat);
    }

    /** How far it is from a seat to their own one. */
    private static double away(Mood m, int seat, double homesick, double[][] seats, ArenaConfig cfg) {
        if (homesick <= 0) return 0;
        double[] a = seats[seat], b = seats[m.home];
        double d = Math.sqrt((a[0] - b[0]) * (a[0] - b[0]) + (a[1] - b[1]) * (a[1] - b[1]) + (a[2] - b[2]) * (a[2] - b[2]));
        return cfg.crowdHomePull * homesick * d / (d + 2);
    }

    /** From 0 (front) to 1: where talking puts them, mixed with their own taste. A few go only by taste: a talker far back, a quiet one up front. */
    private static double place(Mood m, double talk, ArenaConfig cfg) {
        double w = Math.max(0, Math.min(1, cfg.crowdTalkWeight));
        return m.own < (1 - w) * 0.5 ? m.luck : w * talk + (1 - w) * Math.max(0, m.luck);
    }

    private int[][] near;
    private double[][] nearOf;

    /** The seats right next to each seat. */
    private int[][] near(double[][] seats) {
        if (nearOf != seats) {
            near = near(seats, 0.7);
            nearOf = seats;
        }
        return near;
    }

    static int[][] near(double[][] seats, double reach) {
        int[][] out = new int[seats.length][];
        int[] b = new int[seats.length];
        for (int i = 0; i < seats.length; i++) {
            int n = 0;
            for (int j = 0; j < seats.length; j++) {
                double x = seats[i][0] - seats[j][0], y = seats[i][1] - seats[j][1], z = seats[i][2] - seats[j][2];
                if (i != j && x * x + y * y + z * z < reach * reach) b[n++] = j;
            }
            out[i] = java.util.Arrays.copyOf(b, n);
        }
        return out;
    }

    /** How cramped a seat is: the strangers right next to it. */
    private double cramped(int seat, String me, String[] on, double[][] seats, List<Pull> pulls, ArenaConfig cfg) {
        int n = 0;
        next:
        for (int j : near(seats)[seat]) {
            if (on[j] == null || on[j].equals(me)) continue;
            for (Pull f : pulls) if (f.id.equals(on[j])) continue next;
            n++;
        }
        return n * cfg.crowdGapWeight;
    }

    private void taste(Mood m) {
        if (m.luck >= 0) return;
        Random r = m.seed == 0 ? random : new Random(m.seed);
        m.luck = r.nextDouble();
        m.own = r.nextDouble();
    }

    private void newTaste(Mood m) {
        m.luck = random.nextDouble();
        m.own = random.nextDouble();
    }

    /** Where to sit down after a walk: any free seat, more likely close to the front the more they chat. -1 = none free. */
    public int wander(String id, Mood m, List<Sitter> all, double[][] seats, ArenaConfig cfg, long now) {
        newTaste(m);
        m.home = -1; // this time anywhere
        List<Mood> moods = new ArrayList<>(List.of(m));
        Map<String, Integer> at = new HashMap<>();
        String[] on = new String[seats.length];
        for (Sitter s : all) {
            moods.add(s.mood);
            at.put(s.id, s.seat);
            on[s.seat] = s.id;
        }
        double far = far(seats), w = want(m, frontHeat(moods, cfg, now), far, cfg, now), h = heat(m, cfg, now), bp = Double.MAX_VALUE;
        List<Pull> pulls = pulls(id, m, all, cfg, now);
        Sitter me = new Sitter(id, m, -1, false);
        int best = -1;
        for (int i = 0; i < seats.length; i++) {
            if (on[i] != null) continue;
            double p = pain(me, w, h, i, seats, pulls, at) + cramped(i, id, on, seats, pulls, cfg) + random.nextDouble() * far * 0.15;
            if (p < bp) {
                bp = p;
                best = i;
            }
        }
        m.movedAt = now;
        return best;
    }

    /** The same choice for a list of seats sorted from the best to the worst: how far down the list, 0 to 1. */
    double share(Mood m, double frontHeat, boolean again, ArenaConfig cfg, long now) {
        if (again) newTaste(m);
        else taste(m);
        return place(m, 1 - Math.min(1, heat(m, cfg, now) / frontHeat), cfg);
    }

    /** How unhappy a viewer is in a seat. */
    private static double pain(Sitter s, double want, double heat, int seat, double[][] seats, List<Pull> pulls, Map<String, Integer> at) {
        // the louder, the more the place matters, so the loudest end up closest
        double p = Math.abs(seats[seat][3] - want) * (0.6 + Math.min(1.4, heat * 0.12));
        if (s.mood.afk) return 4 * Math.abs(seats[seat][3] - want); // only the back row will do, friends or not
        for (Pull f : pulls) {
            Integer o = at.get(f.id);
            if (o == null) continue;
            double[] a = seats[seat], b = seats[o];
            double d = Math.sqrt((a[0] - b[0]) * (a[0] - b[0]) + (a[1] - b[1]) * (a[1] - b[1]) + (a[2] - b[2]) * (a[2] - b[2]));
            p += 10 * f.bond * (d / (d + 1)); // steep close by: right next to each other is clearly better than near
        }
        return p;
    }

    private record Pull(String id, double bond) {}

    private static List<Pull> pulls(String id, Mood m, List<Sitter> all, ArenaConfig cfg, long now) {
        if (m.mentions.isEmpty()) return List.of();
        List<Pull> out = new ArrayList<>();
        for (Sitter o : all) {
            if (o.id.equals(id) || !m.mentions.containsKey(o.id)) continue;
            double b = bond(m, id, o.mood, o.id, cfg, now);
            if (b > 0) out.add(new Pull(o.id, b));
        }
        return out;
    }

    /** The free seat for someone coming in (or back from a fight). seats: x, y, z, distance from the front. -1 = none. */
    public int pick(String id, Mood m, List<Sitter> all, double[][] seats, ArenaConfig cfg, long now) {
        if (m.firstSeen == 0) m.firstSeen = now;
        taste(m);
        List<Mood> moods = new ArrayList<>(List.of(m));
        Map<String, Integer> at = new HashMap<>();
        String[] taken = new String[seats.length];
        for (Sitter s : all) {
            moods.add(s.mood);
            at.put(s.id, s.seat);
            taken[s.seat] = s.id;
        }
        double front = frontHeat(moods, cfg, now), w = want(m, front, far(seats), seats, cfg, now), h = heat(m, cfg, now), sick = homesick(m, front, seats, cfg, now);
        Sitter me = new Sitter(id, m, -1, false);
        List<Pull> pulls = pulls(id, m, all, cfg, now);
        int best = -1;
        double bp = Double.MAX_VALUE;
        for (int i = 0; i < seats.length; i++) {
            if (taken[i] != null) continue;
            double p = pain(me, w, h, i, seats, pulls, at) + away(m, i, sick, seats, cfg) + cramped(i, id, taken, seats, pulls, cfg);
            if (p < bp) {
                bp = p;
                best = i;
            }
        }
        m.movedAt = now;
        return best;
    }

    private static double far(double[][] seats) {
        double f = 0;
        for (double[] s : seats) f = Math.max(f, s[3]);
        return f;
    }

    /**
     * A few soldiers change seats, the loudest first: into a free seat, or trading places with someone who minds less
     * (pushing through the crowd). Nobody moves for a small gain or twice within crowdMoveCooldownSeconds.
     */
    public List<Move> step(List<Sitter> all, double[][] seats, ArenaConfig cfg, long now) {
        List<Move> out = new ArrayList<>();
        if (all.isEmpty() || seats.length == 0) return out;
        double far = far(seats);
        List<Mood> moods = new ArrayList<>();
        Map<String, Integer> at = new HashMap<>();
        Sitter[] on = new Sitter[seats.length];
        String[] ids = new String[seats.length];
        for (Sitter s : all) {
            taste(s.mood);
            ids[s.seat] = s.id;
            drift(s.mood, cfg, now);
            moods.add(s.mood);
            at.put(s.id, s.seat);
            on[s.seat] = s;
        }
        double front = frontHeat(moods, cfg, now);
        Map<String, Double> heats = new HashMap<>(), wants = new HashMap<>();
        Map<String, List<Pull>> pulls = new HashMap<>();
        for (Sitter s : all) {
            heats.put(s.id, heat(s.mood, cfg, now));
            wants.put(s.id, want(s.mood, front, far, seats, cfg, now));
            pulls.put(s.id, pulls(s.id, s.mood, all, cfg, now));
        }
        List<Sitter> order = new ArrayList<>(all);
        java.util.Collections.shuffle(order, random); // ties (the lurkers) take turns
        order.sort(Comparator.comparingDouble(s -> s.mood.afk ? -1e9 : -heats.get(s.id)));
        java.util.Set<String> moved = new java.util.HashSet<>();
        long cool = (long) (cfg.crowdMoveCooldownSeconds * 1000);
        for (Sitter s : order) {
            if (out.size() >= cfg.crowdMovesPerStep) break;
            if (s.fixed || moved.contains(s.id) || now - s.mood.movedAt < cool) continue;
            int from = at.get(s.id);
            double w = wants.get(s.id), h = heats.get(s.id);
            double sick = homesick(s.mood, front, seats, cfg, now), here = pain(s, w, h, from, seats, pulls.get(s.id), at) + away(s.mood, from, sick, seats, cfg), tight = cramped(from, s.id, ids, seats, pulls.get(s.id), cfg);
            int best = -1;
            double gain = cfg.crowdMoveMinGain;
            for (int i = 0; i < seats.length; i++) {
                if (i == from) continue;
                Sitter o = on[i];
                double there = away(s.mood, i, sick, seats, cfg), g = here - pain(s, w, h, i, seats, pulls.get(s.id), at) - there;
                if (o == null && g + tight > gain) g += tight - cramped(i, s.id, ids, seats, pulls.get(s.id), cfg);
                if (g <= gain) continue;
                if (o != null) {
                    if (o.fixed || moved.contains(o.id)) continue;
                    // trading places: only when it is a gain for the two together
                    double ow = wants.get(o.id), oh = heats.get(o.id), os = homesick(o.mood, front, seats, cfg, now);
                    at.put(s.id, i);
                    at.put(o.id, from);
                    g = here - there - pain(s, w, h, i, seats, pulls.get(s.id), at) - pain(o, ow, oh, from, seats, pulls.get(o.id), at) - away(o.mood, from, os, seats, cfg);
                    at.put(s.id, from);
                    at.put(o.id, i);
                    g += pain(o, ow, oh, i, seats, pulls.get(o.id), at) + away(o.mood, i, os, seats, cfg) - 0.5; // a free seat is a little better
                    if (g <= gain) continue;
                }
                gain = g;
                best = i;
            }
            if (best < 0) continue;
            Sitter o = on[best];
            out.add(new Move(s.id, best));
            on[best] = s;
            on[from] = o;
            ids[best] = s.id;
            ids[from] = o == null ? null : o.id;
            at.put(s.id, best);
            moved.add(s.id);
            s.mood.movedAt = now;
            if (o != null) {
                out.add(new Move(o.id, from));
                at.put(o.id, from);
                moved.add(o.id);
                o.mood.movedAt = now;
            }
        }
        return out;
    }
}
