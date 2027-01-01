package com.clayarena;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Fight orders from chat: ".attack left", "!hit top", ".block right", "!dodge back", "!heavy attack left",
 * ".light hit", and several moves in one line: "!attack left right dodge back block". Both "!" and "." work, and the usual typos (config lists). A side the viewer leaves out is the soldier's own pick.
 */
public final class MoveCall {
    private MoveCall() { }

    /** One order: stance always set; side (attack, block), evade (dodge) and kind (attack) may be null = the soldier chooses. */
    public record Call(Duel.Stance stance, Duel.Dir side, Duel.Evade evade, Duel.Kind kind) {
        public String describe() {
            StringBuilder s = new StringBuilder();
            if (kind != null) s.append(kind.name().toLowerCase(Locale.ROOT)).append(' ');
            s.append(stance.name().toLowerCase(Locale.ROOT));
            if (side != null) s.append(' ').append(side.name().toLowerCase(Locale.ROOT));
            if (evade != null) s.append(' ').append(evade.name().toLowerCase(Locale.ROOT));
            return s.toString();
        }
    }

    private static final Pattern START = Pattern.compile("(?<![^\\s])[!.]\\s?([a-z]+)");
    private static final Pattern WORD = Pattern.compile("[a-z]+");

    /** So many moves count in one line. */
    public static final int MOST = 5;

    /** The first fight order in this chat, or null. */
    public static Call parse(String text, ArenaConfig cfg) {
        for (Line l : lines(text, cfg)) for (Move m : l.moves) if (m.call != null) return m.call;
        return null;
    }

    /** The chat without its fight orders (for the bubble over the soldier: an order is done, not said). */
    public static String strip(String text, ArenaConfig cfg) {
        List<Line> l = lines(text, cfg);
        if (l.isEmpty()) return text;
        StringBuilder s = new StringBuilder();
        int at = 0;
        for (Line x : l) {
            s.append(text, at, x.from).append(' ');
            at = x.to;
        }
        return s.append(text.substring(at)).toString().replaceAll("\\s+", " ").strip();
    }

    /**
     * Every move of a chat in order, each as a command of its own: "!attack left right dodge back block" =
     * "!attack left", "!attack right", "!dodge back", "!block". Only the first word needs the "!" or ".", a second one in the same
     * chat goes on with the combo. A jump may stand among them ("!attack left jump attack"). other: commands besides the fight orders that may stand between ("!jump", "!dance"). MOST at most.
     */
    static List<String> moves(String text, ArenaConfig cfg, java.util.function.Predicate<String> other) {
        List<String> out = new ArrayList<>();
        List<Line> l = lines(text, cfg);
        if (l.isEmpty()) return out;
        String s = text.toLowerCase(Locale.ROOT);
        List<Integer> starts = new ArrayList<>();
        Matcher m = START.matcher(s);
        while (m.find()) starts.add(m.start());
        for (int k = 0; k < starts.size() && out.size() < MOST; k++) {
            int from = starts.get(k);
            Line fight = null;
            for (Line x : l) if (x.from == from) fight = x;
            if (fight != null) for (Move x : fight.moves) out.add(x.text);
            else {
                String c = s.substring(from, k + 1 < starts.size() ? starts.get(k + 1) : s.length()).strip();
                if (other.test(c)) out.add(c);
            }
        }
        return out.size() > MOST ? new ArrayList<>(out.subList(0, MOST)) : out;
    }

    /** A jump among the moves of a line, with the usual typos (as in Match). */
    private static final java.util.Set<String> JUMP = java.util.Set.of("jump", "jumps", "jumpp", "jummp", "jum", "jmp", "jupm", "jumo", "junp", "hop");

    /** One move, and the command that asks for just this one. call null: a jump. */
    private record Move(Call call, String text) { }

    /** A "!" or "." with the moves after it, and where it stands in the chat. */
    private record Line(List<Move> moves, int from, int to) { }

    /** What may stand between two words of a combo ("left, left, right"). */
    private static final Pattern GAP = Pattern.compile("[\\s,+>/&-]*");

    private static List<Line> lines(String text, ArenaConfig cfg) {
        if (text == null || text.isBlank()) return List.of();
        String s = text.toLowerCase(Locale.ROOT);
        if (s.length() != text.length()) return List.of(); // odd letters change length when lowered: leave it alone
        List<Line> out = new ArrayList<>();
        Matcher m = START.matcher(s);
        while (m.find()) {
            Reader r = new Reader(cfg);
            if (!r.begin(m.group(1))) continue;
            List<String> words = new ArrayList<>();
            List<Integer> ends = new ArrayList<>();
            Matcher n = WORD.matcher(s);
            n.region(m.end(), s.length());
            for (int end = m.end(); n.find() && GAP.matcher(s.substring(end, n.start())).matches(); end = n.end()) { // only words right after it
                words.add(n.group());
                ends.add(n.end());
            }
            int k = 0;
            while (k < words.size() && r.next(words.get(k), k + 1 < words.size() ? words.get(k + 1) : null)) k++; // any other word ends the combo
            r.flush();
            if (r.moves.stream().allMatch(x -> x.call == null)) continue; // only a jump: no fight order, as before
            out.add(new Line(r.moves, m.start(), k == 0 ? m.end() : ends.get(k - 1)));
        }
        return out;
    }

    /** Goes through the words of one line. */
    private static final class Reader {
        final ArenaConfig cfg;
        final List<Move> moves = new ArrayList<>();
        Duel.Stance st;
        /** The word for the move, and the one for its weight (null: the soldier chooses); a weight counts until the next word for a move. */
        String word, weight;
        /** This move has no side yet; there is only a weight so far, "attack" may still follow. */
        boolean open, bare;

        Reader(ArenaConfig cfg) { this.cfg = cfg; }

        Duel.Kind kind(String w) { return w == null ? null : in(w, cfg.heavyWords) ? Duel.Kind.HEAVY : in(w, cfg.lightWords) ? Duel.Kind.LIGHT : null; }

        Duel.Stance stance(String w) {
            return w == null ? null : in(w, cfg.attackWords) || in(w, cfg.hitWords) || in(w, cfg.attackTypos) ? Duel.Stance.ATTACK
                    : in(w, cfg.blockWords) || in(w, cfg.blockTypos) ? Duel.Stance.BLOCK
                    : in(w, cfg.dodgeWords) || in(w, cfg.dodgeTypos) ? Duel.Stance.DODGE : null;
        }

        /** LEFT, RIGHT, TOP or BACK as far as this move has it, else null. */
        String side(String w, Duel.Stance of) {
            return w == null ? null : in(w, cfg.leftWords) ? "LEFT" : in(w, cfg.rightWords) ? "RIGHT"
                    : of != Duel.Stance.DODGE && in(w, cfg.topWords) ? "TOP" : of == Duel.Stance.DODGE && in(w, cfg.backWords) ? "BACK" : null;
        }

        /** A word that starts a move. */
        boolean begin(String w) {
            if (cfg.jumpCombat && JUMP.contains(w)) {
                flush();
                st = null;
                word = weight = null;
                moves.add(new Move(null, "!jump"));
                return true;
            }
            boolean k = kind(w) != null;
            Duel.Stance of = k ? Duel.Stance.ATTACK : stance(w);
            if (of == null) return false;
            flush();
            st = of;
            word = k ? null : w;
            weight = k ? w : null;
            open = true;
            bare = k;
            return true;
        }

        boolean next(String w, String after) {
            String side = st == null ? null : side(w, st); // a jump has none
            if (kind(w) != null) {
                if (st != Duel.Stance.ATTACK || open && weight != null) return begin(w); // "block heavy", "heavy light"
                if (open) { // "attack heavy"
                    weight = w;
                    bare = true;
                    return true;
                }
                Move last = moves.get(moves.size() - 1);
                if (last.call.kind() != null || side(after, st) != null || stance(after) == Duel.Stance.ATTACK) return begin(w); // "left heavy right"
                moves.remove(moves.size() - 1); // "attack left heavy": that one
                weight = w;
                add(last.call.side() == null ? null : last.call.side().name(), last.text.substring(last.text.lastIndexOf(' ') + 1));
                return true;
            }
            if (side != null) {
                add(side, w);
                open = bare = false;
                return true;
            }
            if (open && bare && stance(w) == Duel.Stance.ATTACK) { // "heavy attack"
                bare = false;
                return true;
            }
            return begin(w);
        }

        /** A move without a side: the soldier's own pick. */
        void flush() {
            if (open) add(null, null);
            open = bare = false;
        }

        private void add(String side, String w) {
            Duel.Dir dir = side == null || st == Duel.Stance.DODGE ? null : Duel.Dir.valueOf(side);
            Duel.Evade evade = side == null || st != Duel.Stance.DODGE ? null : Duel.Evade.valueOf(side);
            moves.add(new Move(new Call(st, dir, evade, kind(weight)), "!" + (weight != null ? weight : word) + (w == null ? "" : " " + w)));
        }
    }

    private static boolean in(String w, List<String> words) {
        if (words == null) return false;
        for (String x : words) if (x != null && x.equalsIgnoreCase(w)) return true;
        return false;
    }

    /** Every word the orders know, for tests and the command list. */
    static List<String> all(ArenaConfig cfg) {
        List<String> l = new ArrayList<>();
        for (List<String> ws : List.of(cfg.attackWords, cfg.hitWords, cfg.attackTypos, cfg.blockWords, cfg.blockTypos, cfg.dodgeWords, cfg.dodgeTypos, cfg.lightWords, cfg.heavyWords)) l.addAll(ws);
        return l;
    }
}
