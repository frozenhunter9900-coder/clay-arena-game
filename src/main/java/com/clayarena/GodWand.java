package com.clayarena;

import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * God Wand spells for the really big gifts: the installed God Wand mod draws and sounds its own spell, shrunk
 * to a soldier's size, and only the arena decides what it does. The mod's own damage, pulling and digging never run: the
 * server only sends the mod's "show this" messages. A shield around the field keeps the stands safe; spells bounce off it.
 * One spell at a time, the others wait in line.
 */
public final class GodWand {
    private static final boolean PRESENT = net.neoforged.fml.ModList.get().isLoaded("godwand");
    /** Ticks the mod's Purple charges, how far it flies a tick and how far in front of the caster it starts (its own, full size). */
    private static final int CHARGE = 50;
    private static final double STEP = 2, AHEAD = 3.8, ORB = 2.6;

    final Match m;
    private final ArrayDeque<Cast> line = new ArrayDeque<>();
    /** A viewer's running combo: coins so far, the level already paid out, when the last gift came. */
    private final Map<String, long[]> combos = new HashMap<>();
    private Cast now;

    static final class Cast {
        final Viewers.Viewer by;
        final int level;
        /** Saved from before the gates closed: it leaves everybody a quarter of a fresh soldier's health. */
        final boolean saved;
        final Set<Duel.Fighter> hit = new HashSet<>();
        /** Whose magic resistance was asked, and who it keeps safe from all of this spell. */
        private final Set<Duel.Fighter> asked = new HashSet<>(), safe = new HashSet<>();
        /** For GodMore: Sword Rain's swords by the tick they land in, Silent Gate's beams. */
        Map<Integer, List<GodMore.Fall>> falls = Map.of();
        final List<GodMore.Beam> beams = new ArrayList<>();
        /** For GodMore: where the caster stands, when the mod was told to let go, blows on their way, sky circles that are firing. */
        Vec3 stand;
        long command, seed;
        final List<GodMore.Later> later = new ArrayList<>();
        final Map<Integer, Integer> busy = new HashMap<>();
        Duel duel;
        Duel.Fighter f;
        int age, bounces, rest = -1, broken;
        final java.util.Set<Duel.Fighter> struck = new java.util.HashSet<>();
        /** Where it has left its mark on the shield. */
        final List<Vec3> marks = new ArrayList<>();
        /** Levels 2 and 3: the caster can't be touched; the shot is off (it can't be called back); the tick it lands; level time it began. */
        boolean casting, fired, noGravity;
        int lands = -1;
        long began;
        float yaw;
        Vec3 from, spot;
        /** Its size against the mod's: as it is drawn, and as it hits and digs. */
        double k, h;
        Vec3 pivot, pos, dir;
        /** From the test button or /arena god: not paid for, so it is never saved up, and it costs no real viewer their things. */
        boolean test;
        /** Saved for the next fight already. */
        boolean kept;

        Cast(Viewers.Viewer by, int level, boolean saved) {
            this.by = by;
            this.level = level;
            this.saved = saved;
        }
    }

    GodWand(Match m) { this.m = m; }

    public static boolean present() { return PRESENT; }

    /** The level (1 = the cheapest) these coins newly reach, 0 = none. A combo counts as one gift: its taps come in one by one. */
    int gift(Viewers.Viewer v, String gift, long coins, long tick) {
        ArenaConfig cfg = m.config();
        if (!PRESENT || !cfg.godWand || cfg.godDollars.isEmpty()) return 0;
        long[] c = combos.computeIfAbsent(v.id + "|" + gift, x -> new long[3]);
        if (tick - c[2] > cfg.godComboSeconds * 20) c[0] = c[1] = 0;
        c[0] += coins;
        c[2] = tick;
        if (combos.size() > 500) combos.values().removeIf(x -> tick - x[2] > cfg.godComboSeconds * 20);
        int level = 0;
        for (int i = 0; i < cfg.godDollars.size(); i++) if (c[0] >= cfg.godDollars.get(i) * cfg.godCoinsPerDollar) level = i + 1;
        if (level <= c[1]) return 0;
        c[1] = level;
        if (level == cfg.godDollars.size()) c[0] = c[1] = 0; // the next one starts over
        ClayArena.LOGGER.info("Clay Arena: God Wand level {} for {} ({})", level, v.name, gift);
        return level;
    }

    static ArenaConfig.Tier tier(int level) {
        String name = GodMore.name(level);
        return new ArenaConfig.Tier(0, name, "casts " + name + "!", new ArenaConfig.Effect("god", level, 0));
    }

    void cast(int side, int level, boolean saved) { line.add(new Cast(m.duel.f[side].viewer, level, saved)); }

    /** Spells begun in the match that is on. */
    private final java.util.List<Cast> begun = new java.util.ArrayList<>();

    /** This match is cancelled (null: the server stops in the middle of a battle): its spells are saved, also those still waiting. */
    void giveBack(Duel d) {
        for (Cast c : line) keep(c);
        line.clear();
        for (Cast c : begun) if (!c.test && (d != null && c.duel == d || !(c.level > 1 ? c.fired : c.pos != null))) keep(c);
        begun.clear();
    }

    boolean busy() { return now != null || !line.isEmpty(); }

    /** The next spell for the test button. It moves on only when one is really seen, so none is skipped or comes twice. */
    private int next = 1;

    int next() { return next; }

    /** A test spell knocks real soldiers out, but they keep their gear and power (viewers may be in the tests). */
    private void spare(Cast c, Duel.Fighter x) {
        if ((c.test || c.by.id.startsWith("test:")) && !x.viewer.id.startsWith("test:")) x.spared = true;
    }

    /** For /arena god: this viewer's soldier casts it, as if the gift had come. */
    String test(String user, int level) {
        if (!PRESENT) return "God Wand is not installed";
        for (int i = 0; m.duel != null && i < m.duel.f.length; i++)
            if (m.duel.f[i].viewer.name.equalsIgnoreCase(user)) {
                if (!m.canStrike()) return "No fight is on";
                if (busy()) return "A God Wand spell is still going, press again when it is over";
                cast(i, level, false);
                line.peekLast().test = true;
                return user + " casts level " + level;
            }
        return user + " is not on the field";
    }

    void tick() {
        if (now == null) {
            Cast c = null; // the most expensive first (each comes from its own gift)
            for (Cast x : line) if (c == null || GodMore.power(x.level) > GodMore.power(c.level)) c = x;
            line.remove(c);
            if (c != null) start(c);
            return;
        }
        Cast c = now;
        c.age++;
        if (c.rest >= 0) { // the barrier and the last glow fade
            if (--c.rest <= 0) {
                send(OFF, 0, Vec3.ZERO, 0, 0);
                now = null;
            }
            return;
        }
        if (c.level > 1) {
            big(c);
            return;
        }
        if (m.duel != c.duel || !m.canStrike()) { // the match is over
            if (c.pos == null) GodWandImpl.purple(m.level(), 12, c.f.mob.getId(), c.pivot, Vec3.ZERO, 1);
            else GodWandImpl.purple(m.level(), 12, c.f.mob.getId(), full(c, c.pos), Vec3.ZERO, 0);
            if (c.pos == null) keep(c);
            c.rest = 25;
            return;
        }
        if (c.pos == null) charge(c);
        else fly(c);
    }

    private void start(Cast c) {
        int side = m.canStrike() ? m.fighting(c.by) : -1;
        if (side < 0 || m.duel.f[side].down || !m.duel.hasFoe(side)) {
            keep(c);
            return;
        }
        c.duel = m.duel;
        c.f = m.duel.f[side];
        Mob mob = c.f.mob;
        double h = m.config().godSpellScale;
        c.k = Math.max(0.05, Math.min(1, m.config().godSize));
        if (m.config().godShield && m.config().godStrain) { // no blow, only: this is the shield that has to hold it
            Vec3 mid = c.duel.center;
            PacketDistributor.sendToPlayersNear(m.level(), null, mid.x, mid.y, mid.z, 256, new Shield((float) wall(c.duel), 0, 0, mid.x, mid.y, mid.z, mid.x, mid.y, mid.z, m.config().shieldBlend));
        }
        c.h = Math.max(0.05, Math.min(1, h > 0 ? h : mob.getBbHeight() / 1.8));
        now = c;
        begun.removeIf(x -> x.duel != c.duel);
        begun.add(c);
        if (c.test) next = c.level % GodMore.LAST + 1;
        c.yaw = mob.getYRot();
        if (c.level > 1) {
            double room = wall(c.duel); // what it breaks stays small, however big it looks; who is hit goes by its looks alone
            c.h = Math.min(Math.min(c.h, c.k), GodMore.power(c.level) < 3 ? room * 0.55 / FUGA : room * 0.85 / ATOMIC);
            c.pivot = c.from = mob.position();
            c.began = m.level().getGameTime();
            c.casting = true;
            c.noGravity = mob.isNoGravity();
            c.duel.casting(c.f, true);
            if (c.level > 3) {
                GodMore.start(this, c);
                ClayArena.LOGGER.info("Clay Arena: {} casts God Wand level {} ({}), drawn at {}", c.by.name, c.level, GodMore.name(c.level), String.format("%.2f", c.k));
                return;
            }
            if (c.level > 2) mob.setNoGravity(true);
            c.spot = ground(c, c.duel.center);
            send(CHARGING, mob.getId(), c.pivot, (float) c.k, c.level);
            tell(c, 0, c.pivot, c.pivot, -1);
            ClayArena.LOGGER.info("Clay Arena: {} casts God Wand level {}, drawn at {}, hits at {}", c.by.name, c.level, String.format("%.2f", c.k), String.format("%.2f", c.h));
            return;
        }
        c.pivot = mob.getEyePosition();
        send(CHARGING, mob.getId(), c.pivot, (float) c.k, 0);
        GodWandImpl.purple(m.level(), 10, mob.getId(), c.pivot, Vec3.ZERO, 0);
        ClayArena.LOGGER.info("Clay Arena: {} casts God Wand level {}, drawn at {}, hits at {}", c.by.name, c.level, String.format("%.2f", c.k), String.format("%.2f", c.h));
    }

    /** The caster can't cast now: the spell is kept for their next fight, a paid one is never lost. */
    private void keep(Cast c) {
        if (c.kept) return;
        c.kept = true;
        if (c.test) next = c.level; // nobody saw it: this one again
        else c.by.bankedTiers.add(tier(c.level));
    }

    private void charge(Cast c) {
        Mob mob = c.f.mob;
        if (c.f.down || !mob.isAlive()) {
            GodWandImpl.purple(m.level(), 12, mob.getId(), c.pivot, Vec3.ZERO, 1);
            keep(c);
            c.rest = 25;
            return;
        }
        Vec3 to = aim(c, mob.position(), null);
        if (to != null) {
            mob.setYRot((float) Math.toDegrees(Math.atan2(-to.x, to.z)));
            mob.setYHeadRot(mob.getYRot());
            mob.setXRot(0);
        }
        if (c.age < CHARGE) return;
        c.dir = to != null ? to : flat(mob.getLookAngle());
        c.pivot = mob.getEyePosition();
        c.pos = c.pivot.add(c.dir.scale(AHEAD * c.k));
        send(FIXED, mob.getId(), c.pivot, (float) c.k, 0);
        GodWandImpl.purple(m.level(), 11, mob.getId(), full(c, c.pos), c.dir, 0);
    }

    private void fly(Cast c) {
        Vec3 mid = c.duel.center, from = c.pos, to = from.add(c.dir.scale(STEP * c.k));
        double orb = ORB * c.k, edge = wall(c.duel) - orb * 0.6;
        Touch a = Touch.ball(from, orb), b = Touch.ball(from.add(to).scale(0.5), orb), z = Touch.ball(to, orb);
        touch(c, x -> a.on(x) || b.on(x) || z.on(x), null, level(c), true, 0.9);
        c.pos = to;
        if (c.age % 2 == 0) dig(c, to, 0.9 + 0.35 * c.level, c.level, 3);
        Vec3 out = to.subtract(mid).multiply(1, 0, 1);
        if (out.length() < edge || out.dot(c.dir) <= 0) {
            if (c.age > 600) end(c);
            return;
        }
        // at the barrier: it bounces back in, bent towards an enemy it has not met yet
        Vec3 n = out.normalize();
        c.pos = new Vec3(mid.x + n.x * edge, to.y, mid.z + n.z * edge);
        shield(m.level(), c.duel, c.pos, HARD[Math.min(HARD.length, c.level) - 1], STEP * c.k);
        mark(m.level(), c.duel, c.pos, MARK_GOD + 1, 1, c.dir);
        dig(c, c.pos.subtract(n.scale(0.8)), 1.8 + 0.7 * c.level, 1 + c.level, 7);
        int id = c.f.mob.getId();
        GodWandImpl.purple(m.level(), 12, id, full(c, c.pos), Vec3.ZERO, 0);
        if (c.bounces++ >= m.config().godBounces) {
            end(c);
            return;
        }
        Vec3 back = c.dir.subtract(n.scale(2 * c.dir.dot(n))), want = aim(c, c.pos, c.hit);
        if (want != null && want.dot(n) < -0.2) back = back.add(want.scale(1.5));
        if (back.dot(n) > -0.2) back = back.subtract(n.scale(0.4));
        c.dir = flat(back);
        GodWandImpl.purple(m.level(), 11, id, full(c, c.pos), c.dir, 0);
    }

    // ---- level 2, Fuga: a fire arrow into the thickest crowd; level 3, I am Atomic: from the middle of the field --------

    /** The mod's own timeline: full-size blast radius and ticks. */
    private static final double FUGA = 48, ATOMIC = 98;
    private static final int DRAW = 200, BURST = 80, FUGA_END = 305, LEAP = 40, RELEASE = 409, DETONATE = 417, SPREAD = 120, FADE = 577, ATOMIC_END = 837;

    private void big(Cast c) {
        boolean on = m.duel == c.duel && m.canStrike();
        Mob mob = c.f.mob;
        if (!c.fired && (!on || c.f.down || !mob.isAlive())) {
            tell(c, 3, c.pivot, c.pivot, -1);
            free(c);
            keep(c);
            c.rest = 10;
            return;
        }
        if (c.casting && !on) free(c);
        if (c.level == 2) fuga(c, on);
        else if (c.level == 3) atomic(c, on);
        else GodMore.tick(this, c, on);
    }

    private void fuga(Cast c, boolean on) {
        Mob mob = c.f.mob;
        long time = m.level().getGameTime();
        if (!c.fired) {
            c.pivot = mob.position();
            if (c.age % 10 == 1 || c.age == DRAW) c.spot = crowd(c);
            Vec3 to = flat(c.spot.subtract(c.pivot));
            mob.setYRot((float) Math.toDegrees(Math.atan2(-to.x, to.z)));
            mob.setYHeadRot(mob.getYRot());
            mob.setXRot(0);
            if (c.age < DRAW) return;
            c.fired = true;
            c.pivot = mob.position();
            Vec3 bow = c.pivot.add(0, 1.62 * c.k, 0);
            c.lands = c.age + GodWandImpl.fugaTicks(c.spot.distanceTo(bow) / c.k);
            send(FIXED, mob.getId(), c.pivot, (float) c.k, c.level);
            tell(c, 1, bow, c.spot, time);
            return;
        }
        int t = c.age - c.lands;
        if (t == 0) tell(c, 2, c.spot, c.spot.add(flat(c.spot.subtract(c.pivot))), time);
        if (t == 10) free(c);
        double r = FUGA * c.h;
        if (t == 0) send(BLAST, 0, c.spot, (float) (FUGA * c.k), 20);
        if (t == BURST && on) ripple(c, c.spot, r, HARD[1]);
        if (t >= BURST && t < FUGA_END && on) { // the pillar of fire, just as wide as it is seen: whoever is in it, or runs into it
            Touch fire = Touch.pillar(c.spot, GodWandImpl.fugaWide(t) * c.k);
            if (t > BURST && t < 225 && t % 20 == 0) touch(c, x -> fire.on(x), c.spot, level(c) * 0.05, false, 0); // it burns on
            if (on(c)) touch(c, fire, c.spot, level(c), true, 1.1);
        }
        if (t >= BURST && t <= BURST + 24 && t % 4 == 0 && on) dig(c, c.spot, r * (0.25 + 0.6 * (t - BURST) / 24), 1 + (t - BURST) / 10, 3); // torn open from the middle outwards, like the $10 trail (the streamer likes that)
        if (t >= FUGA_END) over(c);
    }

    private void atomic(Cast c, boolean on) {
        Mob mob = c.f.mob;
        if (c.casting) { // up onto the stage in the middle, and there it stands
            double s = Math.min(1, c.age / (double) LEAP), e = s * s * (3 - 2 * s);
            Vec3 at = c.from.lerp(c.spot, e).add(0, Math.sin(s * Math.PI) * 2.5, 0);
            mob.setDeltaMovement(Vec3.ZERO);
            mob.teleportTo(at.x, at.y, at.z);
            mob.setXRot(0);
            if (!c.fired) c.pivot = at;
        }
        if (c.age == 380) {
            c.fired = true;
            c.pivot = c.spot;
            send(FIXED, mob.getId(), c.pivot, (float) c.k, c.level);
            tell(c, 1, c.spot, c.spot, c.began + RELEASE);
        }
        if (c.age == RELEASE) tell(c, 4, c.spot, c.spot, c.began + RELEASE);
        if (c.age == DETONATE) tell(c, 2, c.spot, c.spot, c.began + RELEASE);
        double full = ATOMIC * c.h;
        if (c.age == DETONATE) send(BLAST, 0, c.spot, (float) (ATOMIC * c.k), SPREAD);
        int t = c.age - DETONATE;
        if (t >= 0 && t <= SPREAD && on) {
            double s = t / (double) SPREAD, r = full * s * s * (3 - 2 * s);
            if (t % 6 == 0 && t > 0) dig(c, c.spot, r * 0.95, 1 + t / 48, 3);
            if (t == SPREAD) ripple(c, c.spot, full, HARD[2]);
        }
        if (t >= 0 && on) touch(c, Touch.pillar(c.spot, GodWandImpl.atomicWide(c.age - 3) * c.k), c.spot, level(c), true, 1.1); // the pillar of light, for as long and as wide as it is seen
        if (c.age == FADE) free(c);
        if (c.age >= ATOMIC_END) over(c);
    }

    void over(Cast c) {
        free(c);
        tell(c, c.level == 2 ? 4 : 3, c.spot, c.spot, c.level == 2 ? m.level().getGameTime() : c.began + RELEASE);
        c.rest = 10;
        ClayArena.LOGGER.info("Clay Arena: {}'s God Wand spell is over, {} soldiers hit, {} blocks broken", c.by.name, c.struck.size(), c.broken);
    }

    void free(Cast c) {
        if (!c.casting) return;
        c.casting = false;
        c.f.mob.setNoGravity(c.noGravity);
        c.duel.casting(c.f, false);
    }

    /** The mod's own messages for this spell; spots are in the arena, a time below 0 = when it began (Fuga) or not yet (Atomic). */
    private void tell(Cast c, int phase, Vec3 at, Vec3 to, long time) {
        Vec3 a = full(c, at), b = full(c, to);
        if (c.level > 3) GodMore.cancel(this, c);
        else if (c.level == 2) GodWandImpl.fuga(m.level(), c.f.mob.getId(), c.began, a, b, phase, time < 0 ? c.began : time);
        else GodWandImpl.atomic(m.level(), c.f.mob.getId(), c.began, a, phase, time);
    }

    double level(Cast c) {
        List<Double> d = m.config().godDamage;
        return d.isEmpty() ? 80 : d.get(Math.min(d.size(), GodMore.power(c.level)) - 1);
    }

    /** The fight this spell belongs to still goes on. */
    boolean on(Cast c) { return m.duel == c.duel && m.canStrike(); }

    /** Magic resistance 10 keeps this one safe from all of the spell; it is asked, and said, once. */
    private boolean stopped(Cast c, Duel.Fighter x) {
        if (c.asked.add(x) && m.magic.stopsGod(x, c.f)) c.safe.add(x);
        return c.safe.contains(x);
    }

    /**
     * Every enemy whose hitbox this magic touches right now is hit, and nobody else; once = only the first time in
     * this spell. They are thrown away from the spot, null = along the way the spell flies. push 0 = not thrown.
     */
    void touch(Cast c, Touch magic, Vec3 from, double dmg, boolean once, double push) { touch(c, magic, from, dmg, once ? c.hit : null, push); }

    /** met = who this has already hit, null = it hits every time. */
    void touch(Cast c, Touch magic, Vec3 from, double dmg, Set<Duel.Fighter> met, double push) {
        for (int i = 0; i < c.duel.f.length; i++) {
            Duel.Fighter x = c.duel.f[i];
            if (x.down || !c.duel.foes(x, c.f) || met != null && met.contains(x) || !magic.on(x.mob.getBoundingBox())) continue;
            if (met != null) met.add(x);
            c.struck.add(x);
            if (stopped(c, x)) continue;
            if (push > 0) c.duel.fling(i, from == null ? c.dir : flat(x.mob.position().subtract(from)), push);
            x.lastFoe = c.f;
            spare(c, x);
            m.godStrike(i, dmg, c.saved);
            if (m.duel != c.duel || !m.canStrike()) return;
        }
    }

    /** The blast wave reaches the shield: nearest spot hardest, softer all around where it is further away. */
    void ripple(Cast c, Vec3 at, double r, double hard) {
        Vec3 mid = c.duel.center;
        double w = wall(c.duel), first = Math.atan2(at.z - mid.z, at.x - mid.x);
        for (int i = 0; i < 4; i++) {
            double a = first + i * Math.PI / 2;
            Vec3 p = new Vec3(mid.x + Math.cos(a) * w, mid.y + 2, mid.z + Math.sin(a) * w);
            double far = Math.max(0, p.subtract(at).horizontalDistance() - r);
            if (far >= w) continue;
            shield(m.level(), c.duel, p, hard * (1 - 0.7 * far / w), 1.5);
            if (i > 0 && far > w * 0.4) continue; // its mark only where it really gets to
            boolean ground = c.level == 2 || c.level == 3;
            Vec3 to = p.add(0, (ground ? -2 : 6.5) * markScale(c.duel) * m.config().shieldMarkSize + (ground ? 0 : -1), 0);
            if (c.marks.stream().anyMatch(x -> x.distanceTo(to) < w * 0.35)) continue; // one of each spell to a place
            c.marks.add(to);
            mark(m.level(), c.duel, to, MARK_GOD + c.level, Math.min(1, 0.35 + hard * (1 - 0.7 * far / w) * 0.8), Vec3.ZERO);
        }
    }

    /** Where an arrow of fire gets the most enemies, its whole crater inside the shield. */
    Vec3 crowd(Cast c) { return crowd(c, FUGA * c.h); }

    /** Where magic this wide touches the most enemies. */
    Vec3 crowd(Cast c, double r) {
        double room = Math.max(0, wall(c.duel) - r);
        Vec3 best = c.duel.center;
        int most = -1;
        for (Duel.Fighter x : c.duel.f) {
            if (x.down || !c.duel.foes(x, c.f)) continue;
            Vec3 out = x.mob.position().subtract(c.duel.center).multiply(1, 0, 1);
            Vec3 p = c.duel.center.add(out.length() > room ? out.normalize().scale(room) : out);
            int n = 0;
            for (Duel.Fighter y : c.duel.f)
                if (!y.down && c.duel.foes(y, c.f) && y.mob.position().subtract(p).horizontalDistance() < r) n++;
            if (n > most) {
                most = n;
                best = p;
            }
        }
        return ground(c, best);
    }

    /** The top of the field here (the rocks and the stage count, treetops don't). */
    Vec3 ground(Cast c, Vec3 at) {
        ServerLevel level = m.level();
        int y = (int) Math.floor(c.duel.center.y) + 3;
        for (int i = 0; i < 9; i++, y--) {
            BlockPos p = BlockPos.containing(at.x, y, at.z);
            var shape = level.getBlockState(p).getCollisionShape(level, p);
            if (!shape.isEmpty()) return new Vec3(at.x, y + shape.max(net.minecraft.core.Direction.Axis.Y), at.z);
        }
        return new Vec3(at.x, c.duel.center.y, at.z);
    }

    private void end(Cast c) {
        GodWandImpl.purple(m.level(), 12, c.f.mob.getId(), full(c, c.pos), Vec3.ZERO, 0);
        c.rest = 30;
        dig(c, c.pos.subtract(c.dir.scale(0.8)), 2.2 + 1.3 * c.level, 1 + c.level, 10);
        ClayArena.LOGGER.info("Clay Arena: {}'s God Wand spell is over, {} soldiers hit, {} bounces, {} blocks broken", c.by.name, c.struck.size(), Math.min(c.bounces, m.config().godBounces), c.broken);
    }

    /** Tears up the battlefield below this spot; the pieces fly outwards. The old arena's floor is left alone. */
    void dig(Cast c, Vec3 at, double radius, int deep, double force) {
        if (!m.config().godCraters) return;
        List<BlockState> states = new ArrayList<>();
        List<BlockPos> gone = m.dig(at, radius, deep, states);
        c.broken += gone.size();
        if (!gone.isEmpty()) blocks(m.level(), c.duel.center, BREAK, at, (float) force, gone, states);
        // the ground cracks around a spell's hole: at every big blow, now and then while it only ploughs on
        // (in the versus arena the floor stays whole: there the crack is all that is left of a blow on the ground)
        boolean whole = gone.isEmpty() && m.config().wholeFloor(at.x, at.y, at.z) && at.y < m.config().ring()[1] + Math.max(1, radius);
        if ((!gone.isEmpty() || whole) && m.config().crackSpells && (force >= 4 || m.level().getGameTime() % 8 == 0)) Cracks.hit(m.level(), at, Vec3.ZERO, force >= 4 ? 0.3 + radius * 0.12 : 0.25, false);
    }

    /** The flat direction to the nearest enemy (not one of these), null = none. */
    private Vec3 aim(Cast c, Vec3 from, Set<Duel.Fighter> not) {
        Vec3 best = null;
        for (Duel.Fighter x : c.duel.f) {
            if (x.down || !c.duel.foes(x, c.f) || not != null && not.contains(x)) continue;
            Vec3 d = x.mob.position().subtract(from).multiply(1, 0, 1);
            if (d.lengthSqr() > 1e-4 && (best == null || d.lengthSqr() < best.lengthSqr())) best = d;
        }
        return best == null ? null : best.normalize();
    }

    static Vec3 flat(Vec3 v) {
        Vec3 d = v.multiply(1, 0, 1);
        return d.lengthSqr() < 1e-6 ? new Vec3(1, 0, 0) : d.normalize();
    }

    /** Where a spot is in the mod's full-size world, which the clients draw shrunk around the caster. */
    static Vec3 full(Cast c, Vec3 real) { return c.pivot.add(real.subtract(c.pivot).scale(1 / c.k)); }

    /** And back. */
    static Vec3 real(Cast c, Vec3 full) { return c.pivot.add(full.subtract(c.pivot).scale(c.k)); }

    /** What the TVs show of the spell right now, null = none is on. */
    GodCam.Shot shot() {
        Cast c = now;
        if (c == null || c.f == null || c.duel == null || c.f.mob.isRemoved()) return null;
        GodCam.Scene s = new GodCam.Scene(m.level(), c.f.mob, c.k, c.duel.center, wall(c.duel));
        GodCam.Shot v;
        if (c.level == 1) v = GodCam.purple(s, c.age, CHARGE, c.pos, c.dir, c.bounces, c.rest >= 0);
        else if (c.level == 2) {
            int landed = c.fired && c.age >= c.lands ? c.age - c.lands : -1;
            int flight = c.lands - DRAW;
            v = c.spot == null ? null : GodCam.fuga(s, c.age, DRAW, c.pivot.add(0, 1.62 * c.k, 0), c.spot, c.fired ? c.age - DRAW : -1, flight, landed);
        } else if (c.level > 3) v = GodMore.shot(s, c);
        else v = GodCam.atomic(s, c.age >= RELEASE ? 406 + c.age - RELEASE : Math.min(406, c.age), c.yaw, c.pivot);
        return v == null ? null : GodCam.clear(s, v);
    }

    /** Whose spell is on. */
    String caster() { return now == null ? null : now.by.id; }

    void clear() {
        line.clear();
        if (now != null) free(now);
        if (now != null) send(OFF, 0, Vec3.ZERO, 0, 0);
        now = null;
    }

    // ---- what the clients are told -----------------------------------------------------------------------------

    /** How hard a spell of each level hits the shield, 0 to 1. */
    private static final double[] HARD = {0.5, 0.75, 1};

    /** How far from the middle the shield stands: just in front of the wall. */
    static double wall(Duel d) { return d.radius + (d.battle ? -0.25 : -0.55); }

    /** Something hits the shield in front of the stands here, 0 = barely, 1 = as hard as a spell can, 1.5 and more = all around the arena, this fast (blocks a tick). It is only seen now. */
    static void shield(ServerLevel level, Duel d, Vec3 at, double hard, double speed) {
        if (d.center != null && ClayArena.config().godShield) shield(level, d.center, wall(d), at, hard, speed);
    }

    private static void shield(ServerLevel level, Vec3 mid, double radius, Vec3 at, double hard, double speed) {
        float h = (float) Math.max(0.05, Math.min(2, hard));
        PacketDistributor.sendToPlayersNear(level, null, mid.x, mid.y, mid.z, 256, new Shield((float) radius, h, (float) speed, mid.x, mid.y, mid.z, at.x, at.y, at.z, ClayArena.config().shieldBlend));
        var by = net.minecraft.sounds.SoundSource.BLOCKS;
        level.playSound(null, at.x, at.y, at.z, net.minecraft.sounds.SoundEvents.AMETHYST_BLOCK_CHIME, by, Math.min(2, 0.2f + 3 * h), 1.6f - 0.9f * Math.min(1, h));
        if (h >= 0.4) level.playSound(null, at.x, at.y, at.z, net.minecraft.sounds.SoundEvents.AMETHYST_BLOCK_RESONATE, by, 1.5f + h, 1.3f - 0.7f * Math.min(1, h));
        if (h >= 0.7) level.playSound(null, at.x, at.y, at.z, net.minecraft.sounds.SoundEvents.BELL_RESONATE, by, 2f, 0.8f);
    }

    /** What a mark on the shield was made by (client/MarkShape has the shapes); a God Wand spell of level n is MARK_GOD + n. */
    static final int MARK_BLOW = 0, MARK_BODY = 1, MARK_CUT = 2, MARK_FIRE = 3, MARK_WATER = 4, MARK_FROST = 5, MARK_SPARK = 6, MARK_GOD = 10;
    private static long markAt, markSeed = 1;
    private static int markMany;

    /** The big ones are made for the Red vs Blue field; the first arena is a quarter of it. */
    private static double markScale(Duel d) { return Math.max(0.35, Math.min(1, wall(d) / 28.75)); }

    /** A stain on the shield where this hit it, flying this way; it is only seen. */
    static void mark(ServerLevel level, Duel d, Vec3 at, int kind, double hard, Vec3 dir) {
        ArenaConfig cfg = ClayArena.config();
        if (d.center == null || !cfg.godShield || !cfg.shieldMarks || cfg.shieldMarkSize <= 0 || cfg.shieldMarkSeconds <= 0) return;
        if (kind < MARK_GOD) {
            if (hard < cfg.shieldMarkFrom) return;
            long t = level.getGameTime(); // a crowd: a few in half a second are enough
            if (t >= markAt + 10 || t < markAt) {
                markAt = t;
                markMany = 0;
            }
            if (++markMany > 4) return;
        }
        double size = cfg.shieldMarkSize * (kind > MARK_GOD ? markScale(d) : 1);
        ClayArena.LOGGER.info("Clay Arena: a mark on the shield, kind {}, strength {}", kind, String.format("%.2f", hard));
        PacketDistributor.sendToPlayersNear(level, null, d.center.x, d.center.y, d.center.z, 256, new Mark(kind, (float) wall(d), (float) Math.min(1, hard), (float) Math.min(4, size),
                (float) Math.min(120, cfg.shieldMarkSeconds), (float) Math.max(0, Math.min(3, cfg.shieldMarkVague)), ++markSeed * 7919, d.center.x, d.center.y, d.center.z, at.x, at.y, at.z, (float) dir.x, (float) dir.y, (float) dir.z, cfg.shieldBlend));
    }

    /** For /arena mark: this kind, this hard (1 to 100), opposite the streamer. */
    String testMark(int kind, int percent) {
        Duel d = m.duel;
        if (d == null || d.center == null) return "No fight is on";
        double r = wall(d);
        boolean ground = kind == MARK_GOD + 2 || kind == MARK_GOD + 3;
        double a = m.level().random.nextDouble() * 2 - 1 - Math.PI / 2;
        mark(m.level(), d, d.center.add(Math.cos(a) * r, ground ? 0 : kind > MARK_GOD ? 7.5 * markScale(d) : 2 + r * 0.1, Math.sin(a) * r), kind, percent / 100.0,
                new Vec3(m.level().random.nextGaussian(), m.level().random.nextGaussian() * 0.5, -0.5));
        return "Mark " + kind + " at " + percent + "%" + (m.config().shieldMarks ? "" : " (shieldMarks is off)");
    }

    /** What is left on the shield, a pillar of this radius around the middle, where something hit it going dx, dy, dz. */
    public record Mark(int kind, float radius, float hard, float size, float seconds, float vague, long seed, double mx, double my, double mz, double x, double y, double z, float dx, float dy, float dz, boolean blend) implements CustomPacketPayload {
        public static final Type<Mark> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(ClayArena.MODID, "shield_mark"));
        public static final StreamCodec<ByteBuf, Mark> CODEC = StreamCodec.of((b, p) -> {
            b.writeByte(p.kind);
            for (float v : new float[]{p.radius, p.hard, p.size, p.seconds, p.vague}) b.writeFloat(v);
            b.writeLong(p.seed);
            for (double v : new double[]{p.mx, p.my, p.mz, p.x, p.y, p.z}) b.writeDouble(v);
            for (float v : new float[]{p.dx, p.dy, p.dz}) b.writeFloat(v);
            b.writeBoolean(p.blend);
        }, b -> new Mark(b.readByte(), b.readFloat(), b.readFloat(), b.readFloat(), b.readFloat(), b.readFloat(), b.readLong(), b.readDouble(), b.readDouble(), b.readDouble(), b.readDouble(), b.readDouble(), b.readDouble(),
                b.readFloat(), b.readFloat(), b.readFloat(), b.readBoolean()));

        @Override
        public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    /** For /arena shield: a hit this hard (1 to 100) opposite the streamer. */
    String testShield(int percent) {
        Duel d = m.duel;
        int[] c = m.config().ring();
        Vec3 mid = d != null ? d.center : c == null ? null : new Vec3(c[0] + 0.5, c[1], c[2] + 0.5);
        if (mid == null) return "No arena";
        double r = d != null ? wall(d) : m.config().ringRadius() - 0.55;
        shield(m.level(), mid, r, mid.add(0, 1.5 + r * 0.12, -r), percent / 100.0, 0.05 + percent / 70.0);
        return "Shield hit at " + percent + "%";
    }

    /** The shield, a pillar of this radius around the middle, is hit here. */
    public record Shield(float radius, float hard, float speed, double mx, double my, double mz, double x, double y, double z, boolean blend) implements CustomPacketPayload {
        public static final Type<Shield> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(ClayArena.MODID, "god_shield"));
        public static final StreamCodec<ByteBuf, Shield> CODEC = StreamCodec.of((b, p) -> {
            b.writeFloat(p.radius);
            b.writeFloat(p.hard);
            b.writeFloat(p.speed);
            for (double v : new double[]{p.mx, p.my, p.mz, p.x, p.y, p.z}) b.writeDouble(v);
            b.writeBoolean(p.blend);
        }, b -> new Shield(b.readFloat(), b.readFloat(), b.readFloat(), b.readDouble(), b.readDouble(), b.readDouble(), b.readDouble(), b.readDouble(), b.readDouble(), b.readBoolean()));

        @Override
        public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    public static final int OFF = 0, CHARGING = 1, FIXED = 2, BLAST = 3;

    /** CHARGING: spells shrink around this soldier's eyes (b = the spell's number from 2 up: around its feet, one of the big spells); FIXED: around x, y, z (a = scale). BLAST: a wide one goes off at x, y, z: a = blocks, b = ticks until it is that wide. */
    public record Show(int kind, int entity, double x, double y, double z, float a, float b) implements CustomPacketPayload {
        public static final Type<Show> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(ClayArena.MODID, "god_wand"));
        public static final StreamCodec<ByteBuf, Show> CODEC = StreamCodec.of((b, p) -> {
            b.writeByte(p.kind);
            ByteBufCodecs.VAR_INT.encode(b, p.entity);
            b.writeDouble(p.x);
            b.writeDouble(p.y);
            b.writeDouble(p.z);
            b.writeFloat(p.a);
            b.writeFloat(p.b);
        }, b -> new Show(b.readByte(), ByteBufCodecs.VAR_INT.decode(b), b.readDouble(), b.readDouble(), b.readDouble(), b.readFloat(), b.readFloat()));

        @Override
        public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    public static final int BREAK = 0, HEAL = 1, HEALED = 2;

    /** Blocks of the field that break (away from x, y, z, with this force), fly back in, or are all back. */
    public record Rubble(int kind, double x, double y, double z, float force, long[] at, int[] states) implements CustomPacketPayload {
        public static final Type<Rubble> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(ClayArena.MODID, "god_rubble"));
        public static final StreamCodec<ByteBuf, Rubble> CODEC = StreamCodec.of((b, p) -> {
            b.writeByte(p.kind);
            b.writeDouble(p.x);
            b.writeDouble(p.y);
            b.writeDouble(p.z);
            b.writeFloat(p.force);
            ByteBufCodecs.VAR_INT.encode(b, p.at.length);
            for (int i = 0; i < p.at.length; i++) {
                b.writeLong(p.at[i]);
                ByteBufCodecs.VAR_INT.encode(b, p.states[i]);
            }
        }, b -> {
            int kind = b.readByte();
            double x = b.readDouble(), y = b.readDouble(), z = b.readDouble();
            float force = b.readFloat();
            int n = Math.min(4096, ByteBufCodecs.VAR_INT.decode(b));
            long[] at = new long[n];
            int[] states = new int[n];
            for (int i = 0; i < n; i++) {
                at[i] = b.readLong();
                states[i] = ByteBufCodecs.VAR_INT.decode(b);
            }
            return new Rubble(kind, x, y, z, force, at, states);
        });

        @Override
        public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    static void blocks(ServerLevel level, Vec3 mid, int kind, Vec3 from, float force, List<BlockPos> at, List<BlockState> states) {
        PacketDistributor.sendToPlayersNear(level, null, mid.x, mid.y, mid.z, 256, new Rubble(kind, from.x, from.y, from.z, force,
                at.stream().mapToLong(BlockPos::asLong).toArray(), states.stream().mapToInt(Block::getId).toArray()));
    }

    public static void register(RegisterPayloadHandlersEvent e) {
        e.registrar("1").optional().playToClient(Rubble.TYPE, Rubble.CODEC, (p, ctx) -> ctx.enqueueWork(() -> com.clayarena.client.GodRubble.show(p)));
        e.registrar("1").optional().playToClient(Shield.TYPE, Shield.CODEC, (p, ctx) -> ctx.enqueueWork(() -> com.clayarena.client.GodBarrier.hit(p)));
        e.registrar("1").optional().playToClient(Mark.TYPE, Mark.CODEC, (p, ctx) -> ctx.enqueueWork(() -> com.clayarena.client.GodBarrier.mark(p)));
        e.registrar("1").optional().playToClient(Show.TYPE, Show.CODEC, (p, ctx) -> ctx.enqueueWork(() -> com.clayarena.client.GodWandFx.show(p)));
    }

    void send(int kind, int entity, Vec3 at, float a, float b) {
        PacketDistributor.sendToPlayersNear(m.level(), null, m.duel == null ? at.x : m.duel.center.x, m.duel == null ? at.y : m.duel.center.y,
                m.duel == null ? at.z : m.duel.center.z, 256, new Show(kind, entity, at.x, at.y, at.z, a, b));
    }
}
