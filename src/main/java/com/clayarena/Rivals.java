package com.clayarena;

import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Who has something going with whom in the chat (reworked 12-31): counts how often every viewer @'s every other
 * one. Somebody's grudge is the one they mentioned most; whoever they mention later only takes over by being mentioned more often,
 * and a single mention pulls nobody into a fight. Once two have met their count starts over and they rest from each other for a
 * while (the same two kept challenging each other and got every card). No Minecraft classes, so it can be tried
 * outside the game.
 */
public final class Rivals {
    /** An @ back within this time is an answer; "fight me" without a name goes to whoever they were at it with this recently. */
    private static final long TALK_MS = 5 * 60_000L;
    /** The same one @'ing the same one again counts at most this often, a repeated challenge this often. */
    private static final long SPAM_MS = 5_000L, CHALLENGE_MS = 30_000L;

    /** Everything by who said it: 0 = the lower id. */
    private static final class Pair {
        final int[] mentions = new int[2], dares = new int[2];
        final long[] first = new long[2], said = new long[2], dared = new long[2];
        /** Until then these two get no fight: they are about to meet or just did. */
        long restUntil;

        /** How much that side is after the other. */
        int rank(int side) { return mentions[side] + dares[side]; }

        /** Enough for a fight: mentioned more than once, or a challenge and an answer. */
        boolean serious(int side, int least) {
            return mentions[side] >= least || mentions[side] > 0 && mentions[1 - side] > 0 && dares[0] + dares[1] > 0;
        }

        void over() {
            for (int i = 0; i < 2; i++) mentions[i] = dares[i] = 0;
        }
    }

    private final Map<String, Pair> pairs = new HashMap<>();

    static String key(String a, String b) { return a.compareTo(b) < 0 ? a + "\n" + b : b + "\n" + a; }

    private Pair pair(String a, String b) { return pairs.computeIfAbsent(key(a, b), k -> new Pair()); }

    /** How often one mentioned the other since they last met (a challenge counts twice). */
    public int mentions(String from, String to) {
        Pair p = pairs.get(key(from, to));
        return p == null ? 0 : p.rank(from.compareTo(to) < 0 ? 0 : 1);
    }

    public record Count(String who, int times) {}

    /** Whom each of these mentions most since they last met, the most first, at most this many each. */
    public Map<String, List<Count>> most(Set<String> of, java.util.function.Predicate<String> here, int many) {
        Map<String, List<Count>> out = new HashMap<>();
        for (var e : pairs.entrySet()) {
            int cut = e.getKey().indexOf('\n');
            String a = e.getKey().substring(0, cut), b = e.getKey().substring(cut + 1);
            for (int i = 0; i < 2; i++) {
                String from = i == 0 ? a : b, to = i == 0 ? b : a;
                int n = e.getValue().rank(i);
                if (n > 0 && of.contains(from) && here.test(to)) out.computeIfAbsent(from, k -> new java.util.ArrayList<>()).add(new Count(to, n));
            }
        }
        out.replaceAll((k, l) -> {
            l.sort((x, y) -> x.times != y.times ? y.times - x.times : x.who.compareTo(y.who));
            return List.copyOf(l.subList(0, Math.min(many, l.size())));
        });
        return out;
    }

    /** They are put on a card, or their fight is over: the count starts over, and no fight between them for cfg.rivalRestMinutes. */
    public void settle(String a, String b, ArenaConfig cfg, long ms) {
        Pair p = pair(a, b);
        p.over();
        p.restUntil = ms + (long) (Math.max(0, cfg.rivalRestMinutes) * 60_000);
    }

    /** They met a short while ago (or are about to). */
    public boolean resting(String a, String b, long ms) {
        Pair p = pairs.get(key(a, b));
        return p != null && ms < p.restUntil;
    }

    private record Target(String who, int rank, long first) {}

    /**
     * The grudges between those who are here, by {@link #key}: about 1 = each is the one the other mentioned most, 0.7 = one is after
     * somebody who has no grudge of their own, 0.5 = that one is after somebody else (comes last). A little more for many mentions.
     */
    public Map<String, Double> grudges(Set<String> here, ArenaConfig cfg, long ms) {
        Map<String, Target> most = new HashMap<>();
        for (var e : pairs.entrySet()) {
            Pair p = e.getValue();
            if (ms < p.restUntil || p.mentions[0] + p.mentions[1] == 0) continue;
            String[] ids = e.getKey().split("\n", 2);
            if (!here.contains(ids[0]) || !here.contains(ids[1])) continue;
            for (int i = 0; i < 2; i++) {
                if (!p.serious(i, Math.max(1, cfg.rivalLeastMentions))) continue;
                Target t = most.get(ids[i]);
                // as often as somebody else: whoever was first stays
                if (t == null || p.rank(i) > t.rank || p.rank(i) == t.rank && p.first[i] < t.first) most.put(ids[i], new Target(ids[1 - i], p.rank(i), p.first[i]));
            }
        }
        Map<String, Double> out = new HashMap<>();
        most.forEach((id, t) -> {
            Target back = most.get(t.who);
            double level = back == null ? 0.7 : back.who.equals(id) ? 1 : 0.5;
            out.merge(key(id, t.who), level + 0.1 * Math.min(1, t.rank / 20.0), Math::max);
        });
        return out;
    }

    /** A chat with the viewers it @'s. Returns who was challenged to a fight by it, null if nobody. */
    public String chat(String from, Collection<String> to, String text, ArenaConfig cfg, long ms) {
        boolean dare = challenge(text, cfg.challengeWords);
        if (to.isEmpty()) {
            if (!dare) return null;
            String other = lastTalk(from, ms);
            if (other == null || !dare(from, other, ms)) return null;
            mention(from, other, ms);
            return other;
        }
        String dared = null;
        for (String o : to) {
            if (o.equals(from)) continue;
            mention(from, o, ms);
            if (dare && to.size() == 1 && dare(from, o, ms)) dared = o;
        }
        return dared;
    }

    private void mention(String from, String to, long ms) {
        Pair p = pair(from, to);
        int me = from.compareTo(to) < 0 ? 0 : 1;
        if (p.said[me] == 0 || ms - p.said[me] >= SPAM_MS) {
            if (p.mentions[me]++ == 0) p.first[me] = ms;
        }
        p.said[me] = ms;
    }

    private boolean dare(String from, String to, long ms) {
        Pair p = pair(from, to);
        int me = from.compareTo(to) < 0 ? 0 : 1;
        if (p.dared[me] != 0 && ms - p.dared[me] < CHALLENGE_MS) return false;
        p.dared[me] = ms;
        p.dares[me]++;
        return true;
    }

    /** Whoever they @'d or were @'d by last, if that is recent. */
    private String lastTalk(String who, long ms) {
        String best = null;
        long at = ms - TALK_MS;
        for (var e : pairs.entrySet()) {
            String[] ids = e.getKey().split("\n", 2);
            int me = ids[0].equals(who) ? 0 : ids[1].equals(who) ? 1 : -1;
            if (me < 0) continue;
            long last = Math.max(e.getValue().said[0], e.getValue().said[1]);
            if (last > at) {
                at = last;
                best = ids[1 - me];
            }
        }
        return best;
    }

    /** Lower case, letters and digits only, without the @names, "vs"/"versus" as "v", one space around every word. */
    private static final java.util.Map<String, String> PHRASES = new java.util.concurrent.ConcurrentHashMap<>();

    private static String words(String text) {
        if (text == null) return " ";
        String s = text.toLowerCase(Locale.ROOT).replaceAll("@\\S+", " @ ").replaceAll("['\u2019`]", "").replaceAll("[^\\p{L}\\p{N}@]+", " ");
        s = (" " + s + " ").replaceAll("\\b(\\d) ?(?:vs?|versus|on) ?(\\d)\\b", "$1v$2").replaceAll(" (?:vs|versus) ", " v ")
                .replaceAll(" (?:u|ya|yall) ", " you ").replaceAll(" ur ", " your ").replaceAll("(\\p{L})\\1{2,}", "$1");
        return s.replaceAll("\\s+", " ");
    }

    /** Is it a challenge ("1v1 me", "1 vs 1", "fight me", "ill smoke u")? */
    public static boolean challenge(String text, List<String> phrases) {
        String s = words(text), bare = s.replace("@ ", "");
        for (String p : phrases) {
            String w = PHRASES.computeIfAbsent(p, Rivals::words);
            if (w.length() > 2 && (s.contains(w) || bare.contains(w))) return true;
        }
        return false;
    }

    /** Forgets what nobody said a word about for cfg.rivalForgetMinutes. */
    void tidy(ArenaConfig cfg, long ms) {
        pairs.values().removeIf(p -> ms >= p.restUntil && ms - Math.max(p.said[0], p.said[1]) > Math.max(TALK_MS, (long) (cfg.rivalForgetMinutes * 60_000)));
    }
}
