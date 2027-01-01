package com.clayarena;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.IntPredicate;

/**
 * Where everybody without a soldier of their own sits: the stands are cut into groups of places, and a quiet
 * viewer belongs to a random group, but always the same one, so a lurker can be found again in the next stream. It comes from
 * their id alone: nothing is saved. Who talks enough goes a step closer, from the front to a soldier of their own; who is
 * quiet again goes back step by step to the place they came from. More people open more groups further back, and then only
 * those who belong into the new ones move. Knows nothing about Minecraft (tools/HomesTest).
 */
final class Homes {
    /** Times in milliseconds. */
    static final class Rules {
        /** About this many places in a group. */
        int group = 32;
        /** Steps from the own place to the front; one more is a soldier of their own. */
        int steps = 3;
        /** This much talk (one ordinary chat is about 1) is a step; half of it is forgotten after a while. */
        double step = 3;
        long forget = 240_000;
        /** Quiet this long: a step back. */
        long quiet = 360_000;
        /** So many seats for real soldiers are open for each viewer (as in Rvb.pick), so that the places are the same with few and with very many. */
        double loose = 2.5;
        /** Always open: this many seats. */
        int least = 150;
        /** Those of one group sit close together around its middle, not spread over all its places. */
        boolean clump = true;
    }

    static final class Group {
        /** The first so many of them are seats for real soldiers too. */
        final int[] spots;
        int real;
        /** The same places, from its middle outwards. */
        int[] clump;
        /** Its middle, and how far back it is. */
        final double x, z, depth;

        private Group(int[] spots, double x, double z, double depth) {
            this.spots = spots;
            this.x = x;
            this.z = z;
            this.depth = depth;
        }
    }

    static final class Member {
        final Object who;
        private final long key;
        private int at;
        /** Where they sat down after a walk: that is their place for the rest of the stream. -1 = none. */
        private int chosen = -1;
        /** Steps closer than the own place; rules.steps + 1 = earned a soldier. */
        int up;
        private double talk;
        private long talkAt, heardAt;
        boolean hides;

        private Member(Object who, long key) {
            this.who = who;
            this.key = key;
        }
    }

    enum Heard { NOTHING, CLOSER, OWN }

    final Rules rules;
    /** The closest first. */
    final List<Group> groups = new ArrayList<>();
    private final int[] of;
    /** How many seats for real soldiers the first so many groups have; and which seats are the back row. */
    private final int[] room;
    private final int[] back;
    private final IntPredicate free;
    private final Map<Object, Member> members = new HashMap<>();
    private final List<Member> list = new ArrayList<>();
    private int open, scan, tight = 4;
    /** Places to stand are the last ones in the list: from this number on. */
    private final int sits;
    private final java.util.function.BooleanSupplier full;
    /** How many of the places to stand may be used now. */
    int standing;

    /**
     * spots: x, z and how far back each place is; the first real of them are seats for real soldiers too. back: the back row.
     * free: may somebody sit there now?
     */
    Homes(double[][] spots, int real, int[] back, Rules rules, IntPredicate free) { this(spots, real, 0, back, rules, free, () -> false); }

    /** stand: so many of the places, the last ones, are only to stand, the best first. full: is every seat taken? (Looked up often, so it must be quick.) */
    Homes(double[][] spots, int real, int stand, int[] back, Rules rules, IntPredicate free, java.util.function.BooleanSupplier full) {
        sits = spots.length - stand;
        this.full = full;
        standing = stand;
        this.back = back;
        this.rules = rules;
        this.free = free;
        of = new int[spots.length];
        java.util.Arrays.fill(of, -1);
        Integer[] all = new Integer[sits];
        for (int i = 0; i < all.length; i++) all[i] = i;
        cut(spots, all, 0, all.length);
        groups.sort((a, b) -> Double.compare(a.depth, b.depth));
        room = new int[groups.size() + 1];
        for (int g = 0; g < groups.size(); g++) {
            Group o = groups.get(g);
            int[] first = Arrays.stream(o.spots).filter(s -> s < real).toArray(), then = Arrays.stream(o.spots).filter(s -> s >= real).toArray();
            o.real = first.length;
            System.arraycopy(first, 0, o.spots, 0, first.length);
            System.arraycopy(then, 0, o.spots, first.length, then.length);
            for (int s : o.spots) of[s] = g;
            o.clump = clump(spots, o);
            room[g + 1] = room[g] + o.real;
        }
        grow();
    }

    /** Around the place nearest to its middle; a row further up counts double, so that a clump is wide rather than deep. */
    private static int[] clump(double[][] spots, Group g) {
        int mid = g.spots[0];
        double least = Double.MAX_VALUE;
        for (int s : g.spots) {
            double d = Math.hypot(spots[s][0] - g.x, spots[s][1] - g.z) + Math.abs(spots[s][2] - g.depth);
            if (d >= least) continue;
            least = d;
            mid = s;
        }
        double[] m = spots[mid];
        return Arrays.stream(g.spots).boxed().sorted(java.util.Comparator
                .comparingDouble((Integer s) -> Math.hypot(spots[s][0] - m[0], spots[s][1] - m[1]) + Math.abs(spots[s][2] - m[2]))
                .thenComparingInt(s -> s)).mapToInt(s -> s).toArray();
    }

    /** In two halves across the longer side, until a piece is small enough. */
    private void cut(double[][] spots, Integer[] all, int from, int to) {
        if (from >= to) return;
        double[] low = {1e9, 1e9, 1e9}, high = {-1e9, -1e9, -1e9}, sum = new double[3];
        for (int i = from; i < to; i++) for (int k = 0; k < 3; k++) {
            double v = spots[all[i]][k];
            low[k] = Math.min(low[k], v);
            high[k] = Math.max(high[k], v);
            sum[k] += v;
        }
        int n = to - from;
        if (n <= rules.group) {
            int[] s = new int[n];
            for (int i = 0; i < n; i++) s[i] = all[from + i];
            groups.add(new Group(s, sum[0] / n, sum[1] / n, sum[2] / n));
            return;
        }
        int k = high[0] - low[0] >= high[1] - low[1] ? 0 : 1;
        Arrays.sort(all, from, to, (a, b) -> {
            int c = Double.compare(spots[a][k], spots[b][k]);
            return c != 0 ? c : Integer.compare(a, b);
        });
        int mid = (from + to) / 2;
        cut(spots, all, from, mid);
        cut(spots, all, mid, to);
    }

    int size() { return list.size(); }

    int open() { return open; }

    /** The seats for real soldiers in the open groups. */
    int seats() { return room[open]; }

    int group(int spot) { return of[spot]; }

    Member get(Object who) { return members.get(who); }

    // ---- coming and going ---------------------------------------------------------------------------------------

    /** id: whatever stays the same from stream to stream. */
    Member join(Object who, String id, long now) {
        Member m = members.get(who);
        if (m != null) return m;
        m = new Member(who, key(id));
        m.talkAt = m.heardAt = now;
        m.at = list.size();
        list.add(m);
        members.put(who, m);
        grow();
        return m;
    }

    void leave(Object who) {
        Member m = members.remove(who);
        if (m == null) return;
        Member last = list.remove(list.size() - 1);
        if (last != m) {
            list.set(m.at, last);
            last.at = m.at;
        }
    }

    /** Never fewer again: nobody changes places because others left. */
    private void grow() {
        int want = Math.max(rules.least, (int) Math.ceil(list.size() * rules.loose));
        while (open < groups.size() && room[open] < want) open++;
        // the back groups get twice the average (own); it never shrinks, so that nobody moves because others left
        if (open > 0) tight = Math.max(tight, (int) Math.ceil(list.size() * 2.2 / open) + 1);
    }

    // ---- talking --------------------------------------------------------------------------------------------------

    /** They said something that counts this much. */
    Heard talked(Object who, double weight, long now) {
        Member m = members.get(who);
        if (m == null) return Heard.NOTHING;
        m.talk = m.talk * Math.pow(0.5, Math.max(0, now - m.talkAt) / (double) Math.max(1, rules.forget)) + Math.max(0, weight);
        m.talkAt = m.heardAt = now;
        if (m.hides || m.talk < rules.step || m.up > rules.steps) return Heard.NOTHING;
        m.talk = 0;
        int here = group(m);
        do m.up++; while (m.up <= rules.steps && group(m) == here);
        return m.up > rules.steps ? Heard.OWN : Heard.CLOSER;
    }

    /** Liked or gifted: not quiet, but no reason to move. */
    void heard(Object who, long now) {
        Member m = members.get(who);
        if (m != null) m.heardAt = now;
    }

    /** "!lurk", "!afk": rather far back. */
    void hide(Object who, boolean hides) {
        Member m = members.get(who);
        if (m == null || m.hides == hides) return;
        m.hides = hides;
        if (hides) m.up = 0;
        m.talk = 0;
    }

    boolean earned(Object who) {
        Member m = members.get(who);
        return m != null && m.up > rules.steps;
    }

    // ---- where -----------------------------------------------------------------------------------------------------

    private int home(Member m) {
        if (m.hides) {
            int s = back(m, null);
            if (s >= 0) return of[s];
        }
        return m.chosen >= 0 ? of[m.chosen] : own(m);
    }

    /** The further of two draws: most quiet ones sit further back, a few at the front (the streamer looks for lurkers in the back). */
    private int own(Member m) { return Math.max(jump(m.key, open), jump(mix(m.key + 1), open)); }

    /** Quiet for long on a place they walked to that is closer than their own: back to their own. */
    void forget(Object who, long now) {
        Member m = members.get(who);
        if (m != null && m.chosen >= 0 && now - m.heardAt >= rules.quiet && of[m.chosen] < own(m)) m.chosen = -1;
    }

    /** The seat this one always comes back to, whoever sits there now; -1 = not here. */
    int seat(Object who) {
        Member m = members.get(who);
        if (m == null || open == 0) return -1;
        if (m.hides) return back(m, null);
        if (m.chosen >= 0) return m.chosen;
        Group g = groups.get(home(m));
        return g.real == 0 ? -1 : g.spots[first(m, g.real)];
    }

    /** "!walk": from now on this is their place, until the mode ends. */
    void settle(Object who, int seat) {
        Member m = members.get(who);
        if (m != null) m.chosen = seat;
    }

    /** One seat of the back row, always the same as long as it is free. */
    private int back(Member m, IntPredicate free) {
        int best = -1;
        long most = 0;
        for (int s : back) {
            if (free != null && !free.test(s)) continue;
            long k = mix(m.key + s * 0x9E3779B97F4A7C15L);
            if (best < 0 || k > most) {
                most = k;
                best = s;
            }
        }
        return best;
    }

    /** The group this one belongs to now. */
    int group(Member m) {
        int home = home(m);
        if (m.up <= 0 || m.hides) return home;
        Group h = groups.get(home);
        double front = groups.get(0).depth, want = front + (h.depth - front) * Math.max(0, 1 - m.up / (double) Math.max(1, rules.steps));
        int best = home;
        double least = Double.MAX_VALUE;
        for (int g = 0; g <= home; g++) {
            Group o = groups.get(g);
            double d = Math.abs(o.depth - want) * 2 + Math.hypot(o.x - h.x, o.z - h.z);
            if (d < least) {
                least = d;
                best = g;
            }
        }
        return best;
    }

    /** A free place for this one, in its group or the nearest one with room; -1 = every place is taken. real: only a real soldier's seat. */
    int place(Object who, boolean real) {
        Member m = members.get(who);
        if (m == null || open == 0) return -1;
        if (full.getAsBoolean()) return real ? -1 : stand(m);
        int s = m.hides ? back(m, free) : -1;
        if (s >= 0) return s;
        int g = group(m);
        s = in(g, m, real);
        if (s >= 0) return s;
        Group h = groups.get(g);
        double least = Double.MAX_VALUE;
        for (int o = 0; o < groups.size(); o++) {
            double d = far(h, groups.get(o)) + (o < open ? 0 : 1e6); // the closed ones only when all others are full
            if (o == g || d >= least) continue;
            int k = in(o, m, real);
            if (k < 0) continue;
            least = d;
            s = k;
        }
        return s >= 0 || real ? s : stand(m);
    }

    /** No seat left: a place to stand. They bunch up, the best places first, and only as many are open as there are people for them. */
    private int stand(Member m) {
        int most = Math.min(standing, of.length - sits), n = Math.min(most, Math.max(8, list.size() - sits + 40));
        if (n <= 0) return -1;
        int from = (int) Long.remainderUnsigned(mix(m.key ^ 0x9E3779B97F4A7C15L), n);
        for (int i = 0; i < most; i++) {
            int k = sits + (i < n ? (from + i) % n : i);
            if (free.test(k)) return k;
        }
        return -1;
    }

    private static double far(Group a, Group b) { return Math.hypot(a.x - b.x, a.z - b.z) + Math.abs(a.depth - b.depth); }

    /** The free place in this group that this one always tries first. */
    private int in(int g, Member m, boolean only) {
        Group o = groups.get(g);
        if (m.chosen >= 0 && of[m.chosen] == g && free.test(m.chosen)) return m.chosen;
        if (rules.clump && !only) { // always the same place in the clump first; when the clump grows only a few get another one
            int n = Math.min(tight, o.clump.length), from = jump(mix(m.key ^ 0x5bd1e995L), n);
            for (int i = 0; i < o.clump.length; i++) {
                int k = o.clump[i < n ? (from + i) % n : i];
                if (free.test(k)) return k;
            }
            return -1;
        }
        int from = first(m, o.real), more = o.spots.length - o.real;
        for (int i = 0; i < o.real; i++) {
            int k = o.spots[(from + i) % o.real];
            if (free.test(k)) return k;
        }
        from = only ? 0 : first(m, more);
        for (int i = 0; i < more && !only; i++) { // no seat left: in between
            int k = o.spots[o.real + (from + i) % more];
            if (free.test(k)) return k;
        }
        return -1;
    }

    private static int first(Member m, int n) { return n == 0 ? 0 : (int) Long.remainderUnsigned(mix(m.key ^ 0x5bd1e995L), n); }

    /** The next one, looked at one after the other: if it has been quiet, a step back. Null = nobody is there. */
    Member next(long now) {
        if (list.isEmpty()) return null;
        Member m = list.get(scan = (scan + 1) % list.size());
        forget(m.who, now); // (before the step back: that counts as heard)
        if (m.up > 0 && now - m.heardAt >= rules.quiet) {
            m.heardAt = now; // the next step takes as long again
            int here = group(m);
            do m.up--; while (m.up > 0 && group(m) == here);
        }
        return m;
    }

    /** Somebody who sits here: a place that suits them better, or -1. */
    int better(Object who, int spot) {
        Member m = members.get(who);
        if (m == null) return -1;
        if (spot >= sits) { // stands: any seat is better
            int s = full.getAsBoolean() ? -1 : place(who, false);
            return s < sits ? s : -1;
        }
        int g = group(m);
        if (of[spot] == g) return -1;
        if (m.hides) for (int b : back) if (b == spot) return -1; // the back row is the back row
        int s = place(who, false);
        if (s < 0 || s >= sits) return -1;
        Group h = groups.get(g);
        return of[s] == g || far(h, groups.get(of[s])) + 1 < far(h, groups.get(of[spot])) ? s : -1;
    }

    // ---- the same every time -----------------------------------------------------------------------------------------

    private static long key(String id) {
        long h = 0xcbf29ce484222325L;
        for (int i = 0; i < id.length(); i++) h = (h ^ id.charAt(i)) * 0x100000001b3L;
        return mix(h);
    }

    private static long mix(long h) {
        h = (h ^ h >>> 30) * 0xbf58476d1ce4e5b9L;
        h = (h ^ h >>> 27) * 0x94d049bb133111ebL;
        return h ^ h >>> 31;
    }

    /** Jump consistent hash (Lamping and Veach 2014): one of n, and when n grows only those change who go to a new one. */
    private static int jump(long key, int n) {
        long b = -1, j = 0;
        while (j < n) {
            b = j;
            key = key * 2862933555777941757L + 1;
            j = (long) ((b + 1) * ((double) (1L << 31) / ((key >>> 33) + 1)));
        }
        return (int) b;
    }
}
