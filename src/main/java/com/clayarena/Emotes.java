package com.clayarena;

import net.neoforged.fml.loading.FMLPaths;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Emotes as commands: config/clayarena-emotes.txt says which emote stands for which chat command, and a message of
 * nothing but such emotes is played like those commands, one after another: a fight combo. The moves are the commands' own
 * (Match.obey), nothing here hits anybody. An emote is an emoji, a name (BetterTTV and Twitch emotes arrive as their name), or a
 * platform's own number for it ("tiktok:123", from the bridge). Server thread only.
 */
final class Emotes {
    /** So many moves of one viewer at once; then a rest of REST ticks for each of them. */
    static final int MOST = 5, REST = 20;
    /** A combo ends when one of its moves takes this long (there is nobody to hit); a blow to block or dodge is waited for this long; a dance in mid-combo lasts this long. */
    private static final int LONGEST = 300, WAIT = 50, TAUNT = 30, AGAIN = 40;
    /** After a refused move, a beat before the next one (ticks), so each emote floats up on its own. */
    private static final int REFUSE = 10;
    private static final String FILE = "clayarena-emotes.txt";

    static final String DEFAULT = """
            # EMOTES AS COMMANDS. Save this file and it counts within a few seconds. No restart needed.
            #
            # One line for each emote:      emote = command
            # A whole combo on one emote:   emote = command, command, command
            #
            # The emote is an emoji, or the name of a Twitch / BetterTTV emote exactly as it is typed in chat,
            # or a TikTok emote's number. When somebody sends a TikTok emote that is not in here, the game log
            # says which number it has ("emote tiktok:123 is not assigned").
            #
            # A message counts only if there is nothing in it but emotes from this list, so normal chat with an
            # emoji in it stays normal chat. Several in a row play in order, 5 at most.
            # The commands are the chat commands.
            # Extraction: put !join on an emote to go in through a gate, and !extract on one to get out.
            # Lines that start with # are not read.

            # fighting: first the move, then its sides, as many as you like: 👊👈👈👉 = attack left, left, right
            👊 = !attack
            💥 = !attack heavy
            🪶 = !attack light
            🛡️ = !block
            💨 = !dodge

            # the sides, for the move before them (attack and block: left, right, up; dodge: left, right, back). Without a move they attack.
            👈 = left
            👉 = right
            👆 = up
            🔙 = back

            # move and side in one
            🤛 = !attack left
            🤜 = !attack right
            ✊ = !attack top

            🦘 = !jump
            🫳 = !grab
            💰 = !grab
            🧘 = !hold
            ⚔️ = !fight

            # moving
            🏃 = !run
            🥷 = !hide
            👣 = !follow
            📍 = !come
            🪑 = !sit

            # in the stands
            🚶 = !walk
            🧍 = !stand

            # in and out. These, the team and the gift only count when nothing else is in the message.
            🚪 = !join
            🚁 = !extract
            🛌 = !afk
            🛋️ = !sitout

            # team
            🔄 = !switch
            🔄🔴 = !switch red
            🔄🔵 = !switch blue

            # giving gear away needs a word after the emote: "🎁 item" drops one thing, "🎁 all" everything. The emote alone does nothing.
            🎁 = !give

            # showing off
            👋 = !wave
            👏 = !clap
            🙌 = !cheer
            🍞 = !bread
            💃 = !dance
            🕺 = !dance
            🪩 = !dance disco
            🤖 = !dance robot
            🌪️ = !dance twist
            🦵 = !dance kicks
            🎸 = !dance rock
            🌀 = !dance spin
            🌙 = !dance moonwalk
            🍜 = !dance noodle
            🎊 = !dance party
            🤸 = !dance flip

            # BetterTTV
            SourPls = !dance
            catJAM = !dance
            monkaS = !dodge back
            """;

    /** One viewer's emotes being played. */
    private static final class Run {
        final Duel.Fighter x;
        final List<String> todo = new ArrayList<>();
        int used;
        /** There is a fight move in it: no dancing in front of a blade, see show(). */
        boolean combo;
        String now;
        long since, said;
        int swings, incoming, left;
        long roomBy;
        /** Resolve: the emote behind each move still to come ("" = same emote as the move before), what was said, moves refused, next move not before. */
        final List<String> words = new ArrayList<>();
        String text;
        boolean whole;
        int refused;
        long nextAt;
        /** The move's emote falls only once it happens: the swing starts, the dodge comes. */
        boolean fallPending;

        Run(Duel.Fighter x, long t) { this.x = x; since = t; }
    }

    private final Match match;
    private final Path file = FMLPaths.CONFIGDIR.get().resolve(FILE);
    /** By first letter, the longest first: emote, commands. */
    private Map<Character, List<Map.Entry<String, List<String>>>> table = Map.of();
    private long stamp = -1;
    private final Map<Viewers.Viewer, Run> runs = new HashMap<>();
    private final Map<Viewers.Viewer, Long> rest = new HashMap<>();
    private final Set<String> strangers = new HashSet<>();

    Emotes(Match match) {
        this.match = match;
        load();
    }

    private long now() { return match.level().getServer().getTickCount(); }

    // ---- the file ---------------------------------------------------------------------------------------

    private void load() {
        try {
            if (!Files.exists(file)) Files.writeString(file, DEFAULT);
            long s = Files.getLastModifiedTime(file).toMillis();
            if (s == stamp) return;
            stamp = s;
            table = parse(new String(Files.readAllBytes(file), StandardCharsets.UTF_8));
            ClayArena.LOGGER.info("Clay Arena emotes: {} assigned", table.values().stream().mapToInt(List::size).sum());
        } catch (Exception e) {
            ClayArena.LOGGER.warn("Clay Arena emotes: can't read {}: {}", file, e.toString());
        }
    }

    private Map<Character, List<Map.Entry<String, List<String>>>> parse(String text) {
        Map<String, List<String>> all = new HashMap<>();
        List<String[]> one = new ArrayList<>();
        Map<String, String> sides = new HashMap<>();
        for (String raw : text.split("\\R")) {
            String l = raw.replace("\uFEFF", "").strip();
            if (l.isEmpty() || l.startsWith("#")) continue;
            int at = l.lastIndexOf('=');
            String emote = at < 0 ? "" : plain(l.substring(0, at)).strip();
            List<String> todo = new ArrayList<>();
            boolean ok = emote.codePoints().anyMatch(c -> Character.isLetterOrDigit(c) || c >= 0x2000 && c != 0xFFFD) && emote.chars().noneMatch(Character::isWhitespace);
            String side = SIDES.get(l.substring(at + 1).strip().toLowerCase(Locale.ROOT));
            if (ok && side != null) { // "👈 = left": a side for the move before it
                all.put(emote, List.of(side));
                sides.putIfAbsent(side, l.substring(0, at).strip());
                continue;
            }
            if (ok) for (String c : l.substring(at + 1).split(",")) {
                String w = c.strip();
                if (w.isEmpty()) continue;
                if (!w.startsWith("!")) w = "!" + w;
                ok &= match.playable(w) || match.personal(w) && !l.substring(at + 1).contains(",");
                List<String> several = match.moves(w); // "!attack left left right" on one emote
                if (several.size() > 1) todo.addAll(several);
                else todo.add(w);
            }
            if (!ok || todo.isEmpty()) ClayArena.LOGGER.warn("Clay Arena emotes: this line does nothing: {}", l);
            else {
                all.put(emote, List.copyOf(todo));
                String written = l.substring(0, at).strip();
                if (todo.size() == 1 && !written.matches("[A-Za-z]+:\\d+")) one.add(new String[]{todo.get(0), written}); // TikTok's own (name:id) can't be drawn
            }
        }
        Map<Character, List<Map.Entry<String, List<String>>>> t = new HashMap<>();
        for (var e : all.entrySet()) t.computeIfAbsent(e.getKey().charAt(0), k -> new ArrayList<>()).add(e);
        for (var l : t.values()) l.sort((a, b) -> b.getKey().length() - a.getKey().length());
        single = List.copyOf(one);
        sideEmotes = Map.copyOf(sides);
        return t;
    }

    /** What a side may be called in the file. */
    private static final Map<String, String> SIDES = Map.of("left", "left", "right", "right", "up", "top", "top", "top", "back", "back");
    /** Side, the emote for it as written. */
    private Map<String, String> sideEmotes = Map.of();

    /** Which sides a move has. */
    private static boolean has(MoveCall.Call c, String side) { return side.equals("left") || side.equals("right") || side.equals(c.stance() == Duel.Stance.DODGE ? "back" : "top"); }

    /** The same move without its side, as a command. */
    private static MoveCall.Call open(MoveCall.Call c) { return new MoveCall.Call(c.stance(), null, null, c.kind()); }

    /** Where each letter of plain(s) stood in s, and s's length at the end: so what is shown is what was written, skin colour and all. */
    private static int[] places(String s) {
        int[] c = s.codePoints().toArray(), out = new int[s.length() + 1];
        int n = 0, at = 0;
        List<int[]> kept = new ArrayList<>();
        for (int k : c) {
            if (k != 0xFE0E && k != 0xFE0F && (k < 0x1F3FB || k > 0x1F3FF)) kept.add(new int[]{k, at});
            at += Character.charCount(k);
        }
        for (int i = 0; i < kept.size(); i++) {
            int k = kept.get(i)[0], next = i + 1 < kept.size() ? kept.get(i + 1)[0] : 0;
            if (k == 0x200D && (next == 0x2640 || next == 0x2642 || next == 0x27A1)) { i++; continue; }
            for (int j = Character.charCount(Character.toLowerCase(k)); j > 0 && n < s.length(); j--) out[n++] = kept.get(i)[1];
        }
        out[n] = s.length();
        return out;
    }

    /** Small letters, and an emoji without its skin colour, its "in colour" mark, and man / woman / facing right. */
    static String plain(String s) {
        StringBuilder b = new StringBuilder(s.length());
        int[] c = s.codePoints().filter(k -> k != 0xFE0E && k != 0xFE0F && (k < 0x1F3FB || k > 0x1F3FF)).toArray();
        for (int i = 0; i < c.length; i++) {
            if (c[i] == 0x200D && i + 1 < c.length && (c[i + 1] == 0x2640 || c[i + 1] == 0x2642 || c[i + 1] == 0x27A1)) i++;
            else b.appendCodePoint(Character.toLowerCase(c[i]));
        }
        return b.toString();
    }

    /**
     * The commands in a message of nothing but assigned emotes; empty for every other message. As in a typed line an
     * emote for a move is followed by its sides, until the next move: 👊👈👈👉💨🔙 = attack left, left, right, dodge back. A side with
     * nothing before it is an attack; one the move doesn't have is left out.
     */
    private List<String> read(String text) {
        keys.clear();
        if (text == null || text.isBlank() || table.isEmpty()) return List.of();
        String s = plain(text);
        int[] from = places(text);
        List<String> out = new ArrayList<>();
        String move = null, shown = null; // the move the next side belongs to, and its emote
        boolean open = false; // it stands last in the list and has no side yet
        for (int i = 0; i < s.length(); ) {
            if (Character.isWhitespace(s.charAt(i))) { i++; continue; }
            List<String> hit = null;
            String key = null;
            for (var e : table.getOrDefault(s.charAt(i), List.of())) {
                String k = e.getKey();
                int end = i + k.length();
                if (!s.startsWith(k, i) || end < s.length() && (s.charAt(end) == 0x200D || word(k.charAt(k.length() - 1)) && word(s.charAt(end)))
                        || i > 0 && word(k.charAt(0)) && word(s.charAt(i - 1))) continue;
                hit = e.getValue();
                key = text.substring(from[i], from[end]).strip();
                i = end;
                break;
            }
            if (hit == null) return List.of();
            String one = hit.size() == 1 ? hit.get(0) : null;
            if (one != null && !one.startsWith("!")) { // a side
                if (move == null) {
                    move = "!attack";
                    shown = emoteFor(move);
                    if (shown == null) shown = "";
                    if (!has(MoveCall.parse(move, ClayArena.config()), one)) return List.of(); // "🔙" alone is only chat
                } else if (!has(MoveCall.parse(move, ClayArena.config()), one)) continue;
                if (open) out.remove(out.size() - 1);
                if (open) keys.remove(keys.size() - 1);
                open = false;
                if (out.size() < MOST) {
                    out.add(move + " " + one);
                    keys.add(shown + key);
                }
                continue;
            }
            boolean room = out.size() < MOST;
            if (room) {
                out.addAll(hit);
                for (int j = 0; j < hit.size(); j++) keys.add(j == 0 ? key : "");
            }
            MoveCall.Call c = one == null ? null : MoveCall.parse(one, ClayArena.config());
            move = null;
            open = false;
            if (c != null && c.equals(open(c))) { // a move without a side
                move = one;
                shown = key;
                open = room;
            } else if (c != null) { // "🤛": move and side in one; further sides go on with that move
                move = "!" + open(c).describe();
                shown = emoteFor(move);
                if (shown == null) shown = "";
            }
        }
        return out;
    }

    /** Emotes that stand for one command, in the file's order: command, the emote as written. */
    private List<String[]> single = List.of();

    /**
     * The emote for a typed command: the first one in the file that stands for that same move alone
     * (".attack left" = the emote for "!attack left"; a dance = the emote for that dance), or null.
     */
    String emoteFor(String typed) {
        MoveCall.Call c = MoveCall.parse(typed, ClayArena.config());
        String kind = c == null ? match.kindOf(typed) : null; // jump, grab, hold, fight
        if (kind != null) {
            for (String[] e : single) if (kind.equals(match.kindOf(e[0]))) return e[1];
            return switch (kind) { case "jump" -> "🦘"; case "grab" -> "🫳"; case "hold" -> "🧘"; default -> "⚔️"; }; // nothing in the file: the usual one
        }
        Rvb.Order o = c == null ? Rvb.order(typed) : null;
        String w = o == Rvb.Order.DANCE ? Rvb.word(typed) : null;
        if (c == null && o == null) return null;
        if (c != null && !c.equals(open(c))) { // an emoji of its own ("🤛"), else the move's emote and the side's ("🛡️👈")
            for (String[] e : single) if (e[1].codePointAt(0) > 0x2000 && c.equals(MoveCall.parse(e[0], ClayArena.config()))) return e[1];
            String side = sideEmotes.get(c.side() != null ? c.side().name().toLowerCase(Locale.ROOT) : c.evade().name().toLowerCase(Locale.ROOT));
            String base = side == null ? null : emoteFor("!" + open(c).describe());
            if (base != null) return base + side;
        }
        for (String[] e : single) {
            if (c != null) { if (c.equals(MoveCall.parse(e[0], ClayArena.config()))) return e[1]; }
            else if (Rvb.order(e[0]) == o && (w == null || w.equals(Rvb.word(e[0])))) return e[1];
        }
        // none of its own: the general one for that move ("!block left" = the "!block" emote, "light attack" = the "!attack" one)
        if (c != null) for (String[] e : single) {
            MoveCall.Call g = MoveCall.parse(e[0], ClayArena.config());
            if (g != null && g.stance() == c.stance() && g.side() == null && g.evade() == null && g.kind() == null) return e[1];
        }
        else if (o == Rvb.Order.DANCE) for (String[] e : single) if (Rvb.order(e[0]) == o) return e[1];
        return null;
    }

    /** What is shown for each command of the last read(), as it was written ("" = the same emote as the one before). */
    private final List<String> keys = new ArrayList<>();

    private static boolean word(char c) { return Character.isLetterOrDigit(c) || c == '_'; }

    // ---- the chat ---------------------------------------------------------------------------------------

    /** What became of a message: ordinary chat, emotes for commands that can't be done right now, or that went through. */
    enum Heard { CHAT, REFUSED, DONE, QUEUED }

    Heard chat(Viewers.Viewer v, ViewerEvent e) {
        String text = e.emotes() != null ? e.emotes() : e.text();
        List<String> todo = read(text);
        String mine = personal(e.text() != null && todo.isEmpty() ? e.text() : text, todo);
        if (mine != null) {
            ClayArena.LOGGER.info("Clay Arena emotes: {} sends {} for {}", v.name, e.text(), mine);
            return match.personalOrder(v, mine) ? Heard.DONE : Heard.REFUSED;
        }
        if (todo.stream().anyMatch(match::alone)) { // in, out, the team: among other emotes it is only chat
            if (todo.stream().distinct().count() > 1 || match.personal(todo.get(0))) return Heard.CHAT;
            todo = List.of(todo.get(0)); // "🚪🚪🚪" is one
        }
        if (todo.isEmpty()) {
            if (e.emotes() != null) stranger(e.emotes());
            Run old = runs.get(v);
            if (old != null && match.playable(e.text()) && !fight(e.text()) && !show(e.text())) { // "!hold" and the like: that one now, the rest floats up
                if (old.fallPending) shown(v, old, false);
                while (!old.words.isEmpty()) shown(v, old, false);
                runs.remove(v);
            }
            return Heard.CHAT;
        }
        long t = now();
        int i = match.canStrike() ? match.fighting(v) : -1;
        if (i < 0) { // in the stands: what can be done there, the fighting is shadow boxing
            int was = match.standOrders;
            match.obey(v, todo.get(0));
            return match.standOrders > was ? Heard.DONE : Heard.REFUSED;
        }
        Run r = runs.get(v);
        if (r != null && r.x != match.duel.f[i]) r = null;
        if (r == null) {
            // still resting from the last combo, or worn out from blocking and dodging
            if (t < rest.getOrDefault(v, 0L) || fight(todo.get(0)) && t < match.duel.f[i].stanceRest) return Heard.REFUSED;
            runs.put(v, r = new Run(match.duel.f[i], t));
        }
        int n = 0;
        if (r.text == null) r.text = e.text();
        for (int k = 0; k < todo.size(); k++) if (r.todo.size() < MOST) { // the next five actions at most; a later message fills free places
            String c = todo.get(k), key = k < keys.size() ? keys.get(k) : "";
            String w = key.isEmpty() || e.emotes() == null ? key : null; // TikTok's own emotes can't be drawn by their number: the message as it came
            r.words.add(w);
            r.todo.add(c);
            r.combo |= fight(c);
            r.used++;
            n++;
        }
        if (n > 0) ClayArena.LOGGER.info("Clay Arena emotes: {} plays {}", v.name, r.todo);
        return n > 0 ? Heard.QUEUED : Heard.REFUSED;
    }

    /**
     * A typed fight or dance move of a fighter joins the same queue as emotes: one of its next five actions,
     * its emote (pic, may be null) falling when it happens. False when the viewer isn't fighting: the caller carries it out as before.
     */
    boolean typed(Viewers.Viewer v, String text, String pic) {
        int i = match.canStrike() ? match.fighting(v) : -1;
        if (i < 0) return false;
        long t = now();
        Run r = runs.get(v);
        if (r != null && r.x != match.duel.f[i]) r = null;
        boolean full = r != null && r.todo.size() >= MOST;
        if (r == null && fight(text) && t < match.duel.f[i].stanceRest) full = true; // worn out from blocking and dodging
        if (full) {
            if (pic != null) match.moveBubble(v, pic, false);
            ClayArena.LOGGER.info("Clay Arena emotes: {} typed {}, not now ({})", v.name, text, r == null ? "needs a breather" : "five moves are waiting");
            return true;
        }
        if (r == null) runs.put(v, r = new Run(match.duel.f[i], t));
        r.todo.add(text);
        r.words.add(pic == null ? "" : pic);
        r.combo |= fight(text);
        r.used++;
        ClayArena.LOGGER.info("Clay Arena emotes: {} typed {}, waiting: {}", v.name, text, r.todo);
        return true;
    }

    /**
     * Emotes for what concerns only the viewer and can't be taken back in passing: out, in the back row, another team, giving gear
     * away (every command has an emote). They count only when nothing else is in the message, and giving needs a
     * word: "🎁 item" or "🎁 all". Null: not such a message.
     */
    private String personal(String text, List<String> todo) {
        if (!todo.isEmpty()) return match.personal(todo.get(0)) && !match.gives(todo.get(0)) && todo.stream().allMatch(todo.get(0)::equals) ? todo.get(0) : null;
        String s = text == null ? "" : plain(text).strip();
        if (s.isEmpty()) return null;
        for (var e : table.getOrDefault(s.charAt(0), List.of())) {
            if (!s.startsWith(e.getKey()) || !match.gives(e.getValue().get(0))) continue;
            String what = s.substring(e.getKey().length()).strip();
            if (what.matches("(one )?(item|items|thing)")) return "!give";
            if (what.matches("all|everything|all items")) return "!give all";
        }
        return null;
    }

    /**
     * Several moves in one typed line: "!attack left right dodge back block" waits in the queue like four typed moves,
     * each with its own emote. As many as there is room for. False: one move or none, or the viewer isn't fighting.
     */
    boolean line(Viewers.Viewer v, String text) {
        List<String> moves = match.moves(text);
        if (moves.size() < 2 || !match.canStrike() || match.fighting(v) < 0) return false;
        for (int k = 0; k < moves.size(); k++) {
            Run r = runs.get(v);
            if (k > 0 && (r == null || r.todo.size() >= MOST)) break; // no room, or worn out: one emote floating up says so
            typed(v, moves.get(k), emoteFor(moves.get(k)));
        }
        return true;
    }

    private void stranger(String text) {
        for (String w : text.split("\\s+"))
            if (w.matches("[a-z]+:\\d+") && !read(w).isEmpty()) continue;
            else if (w.matches("[a-z]+:\\d+") && strangers.size() < 300 && strangers.add(w)) ClayArena.LOGGER.info("Clay Arena emotes: emote {} is not assigned", w);
    }

    private boolean fight(String c) { return match.moveOf(c) != null || jump(c); }

    /** A jump that is a fight move. */
    private boolean jump(String c) { return ClayArena.config() != null && ClayArena.config().jumpCombat && match.isJump(c); }

    /** Moves that are only for show. */
    static boolean show(String c) {
        Rvb.Order o = Rvb.order(c);
        return o != null && o.show();
    }

    /** An enemy could reach it, or nearly. */
    private boolean near(Duel.Fighter x) {
        for (Duel.Fighter y : match.duel.f) {
            if (y == x || y.down || !match.duel.foes(y, x)) continue;
            double h = y.mob.getBbHeight();
            if (y.mob.position().subtract(x.mob.position()).horizontalDistance() < (y.reachH + 0.5) * h + x.mob.getBbWidth() / 2) return true;
        }
        return false;
    }

    private boolean attack(String c) { return match.moveOf(c) == Duel.Stance.ATTACK; }

    private boolean defend(String c) { return fight(c) && !attack(c); }

    // ---- playing them -----------------------------------------------------------------------------------

    void tick() {
        long t = now();
        if (t % 60 == 0) load();
        if (t % 1200 == 0) rest.values().removeIf(at -> at < t);
        if (runs.isEmpty()) return;
        for (var it = runs.entrySet().iterator(); it.hasNext(); ) {
            var e = it.next();
            Viewers.Viewer v = e.getKey();
            Run r = e.getValue();
            int i = match.canStrike() ? match.fighting(v) : -1;
            // knocked out, the fight is over, or its blow was parried: so is the combo
            boolean over = i < 0 || match.duel.f[i] != r.x || t - r.since >= LONGEST || r.x.state == Duel.State.STAGGER;
            if (!over && r.now != null) {
                if (r.fallPending && happening(r)) { shown(v, r, true); r.fallPending = false; } // the emote falls the moment the move happens
                if (!done(v, r, t)) continue;
                if (r.fallPending) { shown(v, r, !grab(r.now)); r.fallPending = false; } // ready the whole time (a dodge no blow came for); a grab with nothing to grab floats up
            }
            if (over && r.fallPending) { shown(v, r, false); r.fallPending = false; } // never happened: floats up
            if (!over && !r.todo.isEmpty()) {
                if (swinging(r.x) || t < r.nextAt) continue; // the blow it is in the middle of comes first
                if (r.combo && show(r.todo.get(0)) && !jump(r.todo.get(0)) && near(r.x)) { // a dancer can't block or parry: it waits a moment for room, else it is left out
                    if (r.roomBy == 0) r.roomBy = t + WAIT;
                    r.now = null;
                    r.since = t;
                    if (t < r.roomBy) continue;
                    r.todo.remove(0);
                    shown(v, r, false);
                    r.roomBy = 0;
                    r.left++;
                    continue;
                }
                r.roomBy = 0;
                String c = r.todo.remove(0);
                if ((fight(c) || show(c) || grab(c)) && !match.duel.listens(r.x)) { // resolve: the soldier won't do this one, it floats up
                    shown(v, r, false);
                    ClayArena.LOGGER.info("Clay Arena emotes: {} won't listen to {} (resolve {})", v.name, c, String.format("%.2f", r.x.resolve));
                    r.refused++;
                    r.left++;
                    r.now = null;
                    r.since = t;
                    r.nextAt = t + REFUSE;
                    continue;
                }
                if (attack(c) || dodge(c) || grab(c)) r.fallPending = true; // falls when the swing starts or the dodge comes
                else shown(v, r, true); // a block or a dance: it happens now
                r.now = c;
                r.since = r.said = t;
                r.swings = r.x.swings;
                r.incoming = r.x.incoming;
                match.obey(v, r.now);
                continue;
            }
            for (int k = r.todo.size(); k > 0; k--) shown(v, r, false); // never played: they float up
            ClayArena.LOGGER.info("Clay Arena emotes: {} is through, {} of {} moves ({} refused){}", v.name, r.used - r.todo.size() - r.left, r.used, r.refused,
                    r.todo.isEmpty() ? "" : i < 0 || match.duel.f[i] != r.x ? ", out of the fight" : t - r.since >= LONGEST ? ", took too long" : ", staggered");
            rest.put(v, t + (long) REST * r.used);
            it.remove();
        }
    }

    /** The emote of the move just taken off the list: falls (done) or floats up (refused, left out). */
    private void shown(Viewers.Viewer v, Run r, boolean done) {
        if (r.words.isEmpty()) return;
        String w = r.words.remove(0);
        if (w == null) { // not found as written (TikTok's own emotes): the whole message, once
            if (r.whole) return;
            r.whole = true;
            w = r.text;
        }
        if (w != null && !w.isEmpty()) {
            match.moveBubble(v, w, done);
            ClayArena.LOGGER.info("Clay Arena emotes: {}'s {} {}", v.name, w, done ? "falls" : "floats up");
        }
    }

    /** "!grab" / ".grab" as a move. */
    private boolean grab(String c) { return match.isGrab(c); }

    private static final int GRAB_SOME = 100;

    private boolean dodge(String c) { return match.moveOf(c) == Duel.Stance.DODGE; }

    /** The attack's swing has started, or the dodge is under way. */
    private boolean happening(Run r) {
        if (attack(r.now)) return r.x.swings > r.swings;
        if (grab(r.now)) return r.x.goingFor != null; // it runs for an item
        return r.x.state == Duel.State.DODGE && r.x.stateUntil != r.x.spellDodge; // a side step from a spell is not the called one
    }

    private static boolean swinging(Duel.Fighter x) { return x.state == Duel.State.WINDUP || x.state == Duel.State.ACTIVE; }

    /** Has the soldier done what the last emote told it? */
    private boolean done(Viewers.Viewer v, Run r, long t) {
        if (attack(r.now)) {
            if (r.x.swings > r.swings) {
                if (swinging(r.x)) return false;
                if (r.x.stance == Duel.Stance.ATTACK) r.x.stance = null; // one emote, one blow: not a second one because the order still ran
                return true;
            }
            if (t - r.said >= AGAIN && !swinging(r.x)) { // still on its way there
                r.said = t;
                match.obey(v, r.now);
            }
            return false;
        }
        if (grab(r.now)) { // until nothing is left to grab; with more moves waiting, a few seconds of it
            if (r.x.order != Rvb.Order.GRAB) return true;
            if (!r.todo.isEmpty() && t - r.since >= GRAB_SOME) { r.x.order = null; return true; }
            return false;
        }
        if (jump(r.now)) return t - r.since >= 14; // landed: the next move, an attack makes it a jump attack
        if (defend(r.now)) {
            if (r.x.incoming > r.incoming) { // a blow came: until that one is over
                Duel.Fighter foe = r.x.target >= 0 && r.x.target < match.duel.f.length ? match.duel.f[r.x.target] : null;
                return foe == null || !swinging(foe) && r.x.state != Duel.State.DODGE;
            }
            return t - r.since >= WAIT;
        }
        if (r.combo && show(r.now)) {
            if (near(r.x)) { // somebody comes: back to the fight
                r.x.order = null;
                return true;
            }
            if (r.todo.isEmpty()) return r.x.order == null;
        }
        return r.todo.isEmpty() || t - r.since >= TAUNT;
    }
}
