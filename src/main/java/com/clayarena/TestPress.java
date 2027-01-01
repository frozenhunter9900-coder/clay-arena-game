package com.clayarena;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;

/**
 * The test buttons for what the arena can do now (they have to keep up with every version). Everything goes in
 * as if it came from TikTok. They only use test soldiers; the
 * God Wand button may pick real viewers too, and its spells cost nobody their gear.
 */
final class TestPress {
    private final Match m;
    private final Random random = new Random();
    /** Orders that come a little later: the tick, and what is sent then. */
    private final List<Object[]> soon = new ArrayList<>();

    TestPress(Match m) { this.m = m; }

    private static final String NOBODY = "No test soldiers are fighting on both sides yet. Press \"Add 5 viewers\" and wait for the fight.";
    private static final String[] EMOTES = {"\uD83D\uDE02", "\u2764\uFE0F\uD83D\uDD25", "[smile]", "[cry]", "Kappa", "LUL", "HeyGuys", "\uD83D\uDC4F\uD83D\uDC4F\uD83D\uDC4F", "that was clean \uD83D\uDE0E", "[wow]", "GG \uD83C\uDF89", "PogChamp"};
    static final String[] ORDERS = {"!attack left", "!attack right", "!attack top", "!block left", "!block right", "!attack heavy", "!attack light", "!dodge back", "!attack left left right", "!attack left right dodge back block", "!fight", "!walk", "!get up", "!stand", "!clap", "!cheer", "👏👏👏", "🙌",
            "\uD83D\uDC4A\uD83D\uDC48\uD83D\uDCA5", "\uD83D\uDEE1\uFE0F\uD83D\uDC4A\uD83D\uDCA8", "\uD83D\uDC4A\uD83D\uDC4A\uD83D\uDCA5\uD83D\uDC83", "\uD83D\uDC4A\uD83D\uDC48\uD83D\uDC48\uD83D\uDC49", "\uD83D\uDC4A\uD83D\uDC48\uD83D\uDC49\uD83D\uDCA8\uD83D\uDD19\uD83D\uDEE1\uFE0F", "\uD83E\uDD1B\uD83E\uDD1C\u270A", "\uD83E\uDEB6\uD83D\uDC49\uD83E\uDEF3", "\uD83D\uDEB6"};

    static String emote(Random r) { return EMOTES[r.nextInt(EMOTES.length)]; }

    void tick(long t) {
        for (int i = 0; i < soon.size(); i++) if ((long) soon.get(i)[0] <= t) ClayArena.ingest().offer((ViewerEvent) soon.remove(i--)[1]);
    }

    void clear() { soon.clear(); }

    /** A gift by its name, with the value the gift list gives it whatever is sent along. */
    static ViewerEvent named(String[] v, String gift, int says, int count) {
        GiftTable.Fixed f = GiftTable.game().known(gift);
        return f == null ? Station.gift(v, gift, says, count) : Station.gift(v, f.name(), f.coins(), count);
    }

    private Viewers.Viewer fighter(int team) {
        List<Viewers.Viewer> l = new ArrayList<>();
        if (m.canStrike()) for (Duel.Fighter x : m.duel.f) if (!x.down && (m.ex.on() || x.team == team) && x.viewer.id.startsWith("test:")) l.add(x.viewer);
        return l.isEmpty() ? null : l.get(random.nextInt(l.size()));
    }

    /** The test soldier of another team that stands closest to this one. */
    private Viewers.Viewer nearest(Viewers.Viewer v) {
        Duel.Fighter me = null, best = null;
        for (Duel.Fighter x : m.duel.f) if (x.viewer == v) me = x;
        for (Duel.Fighter x : m.duel.f)
            if (me != null && !x.down && x.team != me.team && x.viewer.id.startsWith("test:") && (best == null || x.mob.distanceToSqr(me.mob) < best.mob.distanceToSqr(me.mob))) best = x;
        return best == null ? null : best.viewer;
    }

    private void say(Viewers.Viewer v, String text, int in) {
        soon.add(new Object[]{m.level().getServer().getTickCount() + (long) in, Station.chat(who(v), text)});
    }

    private static String[] who(Viewers.Viewer v) { return new String[]{v.id, v.name}; }

    private boolean dodgeTurn;

    /** What this button did, or null when it is none of these. */
    String press(String id) {
        var in = ClayArena.ingest();
        Viewers.Viewer a = fighter(0), b = m.ex.on() && a != null ? nearest(a) : fighter(1);
        switch (id) {
            case "tap_both", "orders", "heavy_light", "emote_combo", "magic_block" -> {
                if (a == null || b == null) return NOBODY;
            }
            case "galaxy", "universe", "god_spells" -> {
                if (a == null) a = b;
            }
            case "emotes", "cracks", "flags", "supply" -> { }
            case "add5" -> {
                if (!m.ex.on()) return null;
                for (int i = 0; i < 5; i++) { // here a seat is not enough: they go in too
                    String[] v = Station.fake(random);
                    in.offer(Station.join(v));
                    soon.add(new Object[]{m.level().getServer().getTickCount() + 40L, Station.chat(v, "!join")});
                }
                return "Add 5 viewers, they run onto the field";
            }
            default -> {
                return null;
            }
        }
        switch (id) {
            case "tap_both" -> {
                in.offer(Station.like(who(a), 40));
                in.offer(Station.like(who(b), 40));
                return "40 taps each for " + a.name + " and " + b.name;
            }
            case "flags" -> {
                List<Flags.Flag> f = m.flags.here();
                if (f.isEmpty()) return "Flags are in Red vs Blue and Extraction";
                int n = 0;
                if (m.canStrike()) for (Duel.Fighter x : m.duel.f) if (!x.down && x.viewer.id.startsWith("test:")) say(x.viewer, (n % 2 == 0 ? "" : "!run ") + f.get(n % f.size()).name().toLowerCase(java.util.Locale.ROOT), n++ * 2);
                return n == 0 ? NOBODY : n + " test soldiers go to the flags";
            }
            case "supply" -> {
                if (!m.ex.on()) return "Supply drops are in Extraction";
                String said = m.ex.supply(null);
                return said == null ? "Enough lies on the field already" : said;
            }
            case "orders" -> {
                String[] side = {"left", "right", "top"};
                for (int i = 0; i < 3; i++) {
                    say(b, "!block " + side[i], i * 50);
                    say(a, "!attack " + side[i], i * 50 + 4);
                }
                return a.name + " attacks left, right and top, " + b.name + " blocks those sides";
            }
            case "heavy_light" -> {
                say(a, "!attack heavy", 0);
                say(b, "!dodge back", 12);
                say(b, "!attack light", 50);
                return a.name + " heavy, " + b.name + " dodges and hits back light";
            }
            case "emote_combo" -> {
                say(a, "\uD83D\uDC4A\uD83D\uDC48\uD83D\uDC49\uD83D\uDC46\uD83D\uDCA8\uD83D\uDEE1\uFE0F", 0); // 5 moves: first the move, then its sides
                say(b, "!block left attack left right dodge back block", 0); // 5 in one typed line
                return a.name + " plays 5 moves with emotes, " + b.name + " 5 in one typed line";
            }
            case "magic_block" -> {
                Viewers.Viewer near = nearest(a);
                if (near != null) b = near; // the one the spell goes for
                dodgeTurn = !dodgeTurn;
                if (!dodgeTurn) { // every second press: a spell that is dodged; nobody's gear changes
                    m.magic.dodgeNext = true;
                    return a.name + ": " + m.magic.test(a.name, "firebolt", 5) + ". " + b.name + " dodges it";
                }
                if (b.shield.isEmpty()) b.shield = new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.SHIELD); // the book goes on a shield
                if (MagicGuard.level(b, m.config()) < MagicGuard.MAX) m.giveBook(b.id, MagicGuard.MAX);
                String one = m.magic.test(a.name, "lightning_bolt", 5), two = m.magic.test(a.name, "fireball", 5); // a fireball alone often misses
                return a.name + ": " + one + ", " + two + ". " + b.name + " has Magic Resistance " + MagicGuard.level(b, m.config());
            }
            case "galaxy" -> {
                String[] v = a == null ? Station.fake(random) : who(a);
                in.offer(named(v, "Galaxy", 3, 1)); // a wrong price on purpose: the name decides
                return "Galaxy from " + v[1] + ", sent as 3 coins";
            }
            case "universe" -> {
                if (!m.hills()) return "Universe changes the biome in Red vs Blue, Extraction and the new versus arena. Start one of them first.";
                String[] v = a == null ? Station.fake(random) : who(a);
                in.offer(named(v, "TikTok Universe", 3, 1));
                return "Universe from " + v[1] + ", sent as 3 coins";
            }
            case "god_spells" -> {
                if (!GodWand.present()) return "God Wand is not installed";
                List<Viewers.Viewer> l = new ArrayList<>(); // anybody who is fighting, real viewers too; they lose nothing by it
                if (m.canStrike()) for (Duel.Fighter x : m.duel.f) if (!x.down && m.duel.hasFoe(m.duel.indexOf(x))) l.add(x.viewer);
                if (l.isEmpty()) return "Nobody is fighting yet. Wait for the fight.";
                a = l.get(random.nextInt(l.size()));
                int level = m.god.next();
                String said = m.god.test(a.name, level);
                return said.contains("casts") ? a.name + " casts " + GodWand.tier(level).name + " (" + level + " of " + GodMore.LAST + ")" : said;
            }
            case "cracks" -> {
                Duel d = m.duel;
                int[] c = m.config().center;
                if (d == null && c == null) return "No arena";
                return Cracks.show(m.level(), d != null ? d.center : new net.minecraft.world.phys.Vec3(c[0] + 0.5, c[1], c[2] + 0.5));
            }
            default -> { // emotes
                List<Viewers.Viewer> l = new ArrayList<>();
                for (Viewers.Viewer v : m.viewers.all()) if (v.id.startsWith("test:")) l.add(v);
                Collections.shuffle(l, random);
                if (l.isEmpty()) return "No test viewers yet. Press \"Add 5 viewers\" first.";
                for (int i = 0; i < EMOTES.length; i++) say(l.get(i % l.size()), EMOTES[i], i * 8);
                return "The crowd sends " + EMOTES.length + " emotes";
            }
        }
    }
}
