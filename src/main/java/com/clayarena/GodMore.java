package com.clayarena;

import net.minecraft.util.Mth;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;

/**
 * The God Wand spells after the first three. As with those the mod only draws and sounds
 * them, 20% of its size; who is hit, what breaks and how the shield takes it is decided here. No gift casts them yet: only
 * the test button and /arena god do.
 */
final class GodMore {
    private GodMore() {}

    static final int SWORDS = 4, GATE = 5, NOVA = 6, ICE = 7, LAST = 7;

    private static final String[] NAMES = {"HOLLOW PURPLE", "FUGA", "I AM ATOMIC", "SWORD RAIN", "SILENT GATE", "SUPERNOVA", "ICE LANCE"};
    /** Which of the first three each one hits as hard as (godDamage, and the shield). */
    private static final int[] POWER = {1, 2, 3, 2, 2, 3, 1};

    static String name(int level) { return NAMES[Mth.clamp(level, 1, LAST) - 1]; }

    static int power(int level) { return POWER[Mth.clamp(level, 1, LAST) - 1]; }

    /** Magic that is on its way to a spot: it hits whoever is there when it comes. */
    record Later(int at, Vec3 spot, double dmg) {}

    /** A sword on its way down, in the arena: its point where it lands, its other end, half its width. */
    record Fall(Vec3 tip, Vec3 end, double half) {}

    /** A beam of light: from the circle to the ground, since this tick of the spell. */
    record Beam(Vec3 from, Vec3 to, int since, boolean heavy, java.util.Set<Duel.Fighter> met) {}

    /** The mod's own timelines, in ticks. */
    private static final int LEAP = 36, COMMAND = 190, FINALE = 411, SWORDS_END = 640;
    private static final int EARLY = 60, OPEN = 420, BARRAGE = 200, CIRCLES = 90, GATE_END = 12 + BARRAGE + 240;
    private static final int BORN = 10, BANG = BORN + 348, NOVA_END = BORN + 628;
    private static final int[] LANCES = {10, 75, 140};
    private static final int LANCE_HIT = 52, SLASH = 215, ICE_END = SLASH + 138;

    static void start(GodWand g, GodWand.Cast c) {
        Vec3 mid = c.duel.center, own = c.f.mob.position();
        double room = GodWand.wall(c.duel);
        c.from = own;
        c.spot = g.crowd(c);
        c.seed = g.m.level().random.nextLong();
        if (c.level == SWORDS || c.level == GATE) { // the caster takes the free side of the field: what comes down is in front of it
            Vec3 away = mid.subtract(c.spot).multiply(1, 0, 1);
            if (away.length() < 1) away = own.subtract(c.spot).multiply(1, 0, 1);
            c.stand = g.ground(c, mid.add(GodWand.flat(away).scale(room * 0.55)));
        } else c.stand = c.level == NOVA ? g.ground(c, mid) : own;
        Vec3 to = GodWand.flat(c.spot.subtract(c.level == NOVA ? own : c.stand));
        c.yaw = (float) Math.toDegrees(Math.atan2(-to.x, to.z));
        c.pivot = c.stand;
        if (c.level == SWORDS || c.level == GATE) c.f.mob.setNoGravity(true);
        g.send(GodWand.FIXED, c.f.mob.getId(), c.pivot, (float) c.k, c.level);
        if (c.level == SWORDS) swords(g, c, 0, c.began, List.of());
        if (c.level == GATE) gate(g, c, 0, c.began - EARLY, List.of(), List.of());
    }

    /** Called off, or over: the mod stops drawing it. */
    static void cancel(GodWand g, GodWand.Cast c) {
        long now = g.m.level().getGameTime();
        if (c.level == SWORDS) swords(g, c, 4, now, List.of());
        if (c.level == GATE) gate(g, c, 4, now, List.of(), List.of());
    }

    static void tick(GodWand g, GodWand.Cast c, boolean on) {
        for (var it = c.later.iterator(); it.hasNext(); ) {
            Later l = it.next();
            if (l.at > c.age) continue;
            it.remove();
            if (on) g.touch(c, Touch.blade(l.spot, l.spot.add(0, 6.5 * c.k, 0), 0.81 * c.k), c.stand, l.dmg, false, 0.25);
            on = on && g.on(c);
        }
        if (c.casting) stand(g, c);
        switch (c.level) {
            case SWORDS -> swords(g, c, on);
            case GATE -> gate(g, c, on);
            case NOVA -> nova(g, c, on);
            default -> ice(g, c, on);
        }
    }

    /** Where they will be in this many ticks if they just walk on: magic that takes its time is aimed there, and a dodge gets away. */
    private static Vec3 lead(Duel.Fighter x, int ticks) {
        Vec3 v = new Vec3(x.mob.getX() - x.mob.xo, 0, x.mob.getZ() - x.mob.zo).scale(ticks);
        return x.mob.position().add(v.length() > 2 ? v.normalize().scale(2) : v);
    }

    /** A shock wave on the ground hits half as hard as what made it. */
    private static final double WAVE = 0.5;

    private static java.util.Map<Integer, List<Fall>> falls(GodWand.Cast c, List<GodWandImpl.Sword> swords, double len) {
        java.util.Map<Integer, List<Fall>> out = new java.util.HashMap<>();
        for (GodWandImpl.Sword s : swords) {
            Vec3 tip = GodWand.real(c, s.tip());
            if (Touch.nearest(new net.minecraft.world.phys.AABB(c.duel.center, c.duel.center), tip) > GodWand.wall(c.duel) + 1) continue; // outside the shield
            out.computeIfAbsent(s.tick(), k -> new ArrayList<>()).add(new Fall(tip, tip.subtract(s.dir().scale(len * c.k)), len / 8 * c.k));
        }
        return out;
    }

    private static double smooth(double x) {
        x = Mth.clamp(x, 0, 1);
        return x * x * (3 - 2 * x);
    }

    /** Over to its place in one leap; the sword caster then floats up as the mod's own does. */
    private static void stand(GodWand g, GodWand.Cast c) {
        Mob mob = c.f.mob;
        mob.setYRot(c.yaw);
        mob.setYHeadRot(c.yaw);
        mob.setXRot(0);
        if (c.level != SWORDS && c.level != GATE) return;
        double s = Math.min(1, c.age / (double) LEAP);
        Vec3 at = c.from.lerp(c.stand, smooth(s)).add(0, Math.sin(s * Math.PI) * 2.5, 0);
        if (c.level == SWORDS) {
            double up = smooth((c.age - LEAP) / 14.0) * (1 - smooth((c.age - COMMAND - 400) / 36.0));
            at = at.add(0, 20 * c.k * up, 0);
        }
        mob.setDeltaMovement(Vec3.ZERO);
        mob.teleportTo(at.x, at.y, at.z);
    }

    /** Somebody of the other team, null = nobody is left. */
    private static Duel.Fighter foe(GodWand g, GodWand.Cast c) {
        List<Duel.Fighter> all = new ArrayList<>();
        for (Duel.Fighter x : c.duel.f) if (!x.down && c.duel.foes(x, c.f)) all.add(x);
        return all.isEmpty() ? null : all.get(g.m.level().random.nextInt(all.size()));
    }

    /** Anywhere on the field. */
    private static Vec3 anywhere(GodWand g, GodWand.Cast c) {
        var r = g.m.level().random;
        double a = r.nextDouble() * Math.PI * 2, far = Math.sqrt(r.nextDouble()) * (GodWand.wall(c.duel) - 1.5);
        return g.ground(c, c.duel.center.add(Math.cos(a) * far, 0, Math.sin(a) * far));
    }

    private static Vec3 inside(GodWand.Cast c, Vec3 at, double room) {
        Vec3 out = at.subtract(c.duel.center).multiply(1, 0, 1);
        return out.length() <= room ? at : c.duel.center.add(out.normalize().scale(room));
    }

    // ---- Sword Rain: a wall of swords behind the caster, a rain of them, three giant ones, and the whole sky last ----------

    private static void swords(GodWand g, GodWand.Cast c, int phase, long at, List<Vec3> hits) {
        GodWandImpl.swords(g.m.level(), c.f.mob.getId(), c.began, at, phase, c.pivot, c.yaw, c.seed, GodWand.full(c, c.spot), hits);
    }

    private static void swords(GodWand g, GodWand.Cast c, boolean on) {
        double room = GodWand.wall(c.duel), dmg = g.level(c);
        long now = g.m.level().getGameTime();
        if (c.age < COMMAND) return;
        int t = c.age - COMMAND;
        if (t == 0) {
            c.fired = true;
            c.lands = c.age;
            c.command = now;
            c.spot = g.crowd(c, 5);
            c.falls = falls(c, GodWandImpl.rain(c.pivot, c.yaw, c.seed, GodWand.full(c, c.spot)), 6.5);
            swords(g, c, 2, now, List.of());
        }
        if (t == 244 && on) { // the rain is over and the giant one not to be seen yet: it goes where they stand now
            c.spot = g.crowd(c, 2.4);
            c.falls = falls(c, GodWandImpl.sky(GodWand.full(c, c.spot)), 11.05);
            swords(g, c, 2, c.command, List.of());
        }
        for (Fall f : c.falls.getOrDefault(t, List.of())) {
            if (!on) break;
            g.touch(c, Touch.blade(f.tip, f.end, f.half), f.end, t < 244 ? dmg * 0.1 : dmg * 0.5, t > 244, t < 244 ? 0.25 : 1.1);
            on = g.on(c);
        }
        if (on && t >= 8 && t < 215 && t % 5 == 0) {
            Duel.Fighter x = t % 10 == 0 ? foe(g, c) : null;
            int falls = GodWandImpl.swordFalls(34);
            Vec3 at = x == null ? anywhere(g, c) : inside(c, lead(x, falls), room - 0.3);
            swords(g, c, 2, c.command, List.of(GodWand.full(c, at)));
            c.later.add(new Later(c.age + falls, at, dmg * 0.1));
            if (x == null && t >= 60) g.dig(c, at, 0.9, 1, 3);
        }
        int[] giant = {330, 355, 380};
        for (int i = 0; i < giant.length; i++) {
            if (t != giant[i]) continue;
            Vec3 at = i == 0 ? c.spot : inside(c, GodWand.real(c, GodWandImpl.swordBlade(c.pivot, GodWand.full(c, c.spot), i)), room * 0.8);
            if (i == 0) g.send(GodWand.BLAST, 0, at, (float) (room * 0.3), 60);
            if (!on) continue;
            double r = room * (i == 0 ? 0.42 : 0.3);
            g.dig(c, g.ground(c, at), r * 0.55, i == 0 ? 4 : 3, 4);
            g.ripple(c, at, r, i == 0 ? 0.75 : 0.5);
            Vec3 foot = i == 0 ? at : g.ground(c, at);
            g.touch(c, Touch.pillar(foot, (i == 0 ? 12 : 6.9) * c.k), foot, dmg * (i == 0 ? 1 : 0.6), true, 1.1); // the blade itself
            on = g.on(c);
        }
        for (int i = 0; i < giant.length; i++) { // and the ring of light it sends over the ground
            int s = t - giant[i];
            if (!on || s < 1 || s > 16) continue;
            Vec3 at = i == 0 ? c.spot : inside(c, GodWand.real(c, GodWandImpl.swordBlade(c.pivot, GodWand.full(c, c.spot), i)), room * 0.8);
            double wide = (i == 0 ? 120 : 75) * c.k;
            g.touch(c, Touch.wave(g.ground(c, at), wide * (1 - Math.exp(-(s - 1) / 7.0)), wide * (1 - Math.exp(-s / 7.0)), 2 * c.k), at, dmg * WAVE * (i == 0 ? 1 : 0.6), true, 0.8);
            on = g.on(c);
        }
        if (on && t >= FINALE && t <= FINALE + 18) { // the rest of the sky comes down, from the middle outwards
            if (t % 3 == 0) g.dig(c, anywhere(g, c), 1.2, 1, 3);
            if (t == FINALE + 18 && g.on(c)) g.ripple(c, c.duel.center, room, 0.75);
        }
        if (t == 440) g.free(c);
        if (t == 495) swords(g, c, 3, now, List.of());
        if (t >= SWORDS_END) g.over(c);
    }

    // ---- Silent Gate: a gate in the sky opens and light comes down out of circles over the field -----------------------------

    private static void gate(GodWand g, GodWand.Cast c, int phase, long at, List<Integer> shots, List<Vec3> hits) {
        GodWandImpl.gate(g.m.level(), c.f.mob.getId(), c.began - EARLY, at, phase, c.pivot, c.yaw, c.seed, CIRCLES, BARRAGE, shots, hits);
    }

    private static void gate(GodWand g, GodWand.Cast c, boolean on) {
        double room = GodWand.wall(c.duel), dmg = g.level(c);
        long now = g.m.level().getGameTime();
        if (c.age < OPEN) return;
        int t = c.age - OPEN, u = t - 12, kill = GodWandImpl.gateKill(BARRAGE);
        if (t == 0) {
            c.fired = true;
            c.lands = c.age;
            c.command = now;
            gate(g, c, 2, now, List.of(), List.of());
        }
        if (on && u >= 0 && u < BARRAGE) {
            List<Integer> shots = new ArrayList<>();
            List<Vec3> hits = new ArrayList<>();
            if (u == kill - 16) { // the heavy one, where the most of them stand
                c.spot = g.crowd(c, 1.5);
                int from = GodWandImpl.gateCircle(c.pivot, c.yaw, c.seed, CIRCLES, GodWand.full(c, c.spot), i -> true);
                if (from >= 0) {
                    shots.add(4096 + from);
                    hits.add(GodWand.full(c, c.spot));
                    beam(c, from, c.spot, 16, true);
                    c.busy.put(from, c.age + 32);
                }
            }
            if (u % 3 == 0) {
                Duel.Fighter x = u % 9 == 0 ? foe(g, c) : null;
                Vec3 at = x == null ? anywhere(g, c) : inside(c, lead(x, 3), room - 0.3), big = GodWand.full(c, at);
                int from = GodWandImpl.gateCircle(c.pivot, c.yaw, c.seed, CIRCLES, big, i -> c.busy.getOrDefault(i, 0) <= c.age);
                if (from >= 0) {
                    shots.add(from);
                    hits.add(big);
                    c.busy.put(from, c.age + 16);
                    beam(c, from, at, 0, false);
                    if (x == null && u % 2 == 0) g.dig(c, at, 1, 1, 3);
                }
            }
            if (!shots.isEmpty()) gate(g, c, 2, c.command, shots, hits);
            if (u == kill) {
                double r = room * 0.45;
                g.send(GodWand.BLAST, 0, c.spot, (float) (room * 0.3), 60);
                g.dig(c, c.spot, r * 0.6, 4, 4);
                g.ripple(c, c.spot, r, 0.75);
            }
        }
        beams(g, c, dmg);
        if (t == 60) g.free(c);
        if (t == 12 + BARRAGE) gate(g, c, 3, now, List.of(), List.of());
        if (t >= GATE_END) g.over(c);
    }

    private static void beam(GodWand.Cast c, int circle, Vec3 to, int wait, boolean heavy) {
        Vec3 from = GodWand.real(c, GodWandImpl.gateSky(c.pivot, c.yaw, c.seed, circle, CIRCLES));
        c.beams.add(new Beam(from, to, c.age + wait, heavy, new java.util.HashSet<>()));
    }

    /** A beam stands for half a second: whoever is in it is hit, and whoever walks into it, once each. */
    private static void beams(GodWand g, GodWand.Cast c, double dmg) {
        for (var it = c.beams.iterator(); it.hasNext(); ) {
            Beam b = it.next();
            int life = c.age - b.since;
            if (life > 12) it.remove();
            if (life < 3 || life > 12 || !g.on(c)) continue;
            Touch light = Touch.blade(b.from, b.to, (b.heavy ? 7.6 : 1.2) * c.k);
            if (!b.heavy) {
                g.touch(c, light, c.stand, dmg * 0.12, b.met, 0.25);
                continue;
            }
            g.touch(c, light, b.to, dmg, true, 1.1);
            if (g.on(c)) g.touch(c, Touch.wave(b.to, (8 + 120 * smooth((life - 3.5) / 10)) * c.k, (8 + 120 * smooth((life - 2.5) / 10)) * c.k, 2 * c.k), b.to, dmg * WAVE, true, 0.8);
        }
    }

    // ---- Supernova: a black hole over the middle eats the light, then bursts -------------------------------------------------

    /** Where its core hangs, in the arena. */
    static Vec3 core(GodWand.Cast c) { return c.pivot.add(0, 20 * c.k, 0); }

    private static void nova(GodWand g, GodWand.Cast c, boolean on) {
        double full = 98 * c.h;
        Vec3 core = GodWand.full(c, core(c));
        if (c.age == BORN) GodWandImpl.nova(g.m.level(), core, 4, 344, 1);
        if (c.age == BANG - 20) c.fired = true;
        int t = c.age - BANG;
        if (t == 0) {
            c.lands = c.age;
            GodWandImpl.nova(g.m.level(), core, 3, 280, 3.5f);
            g.send(GodWand.BLAST, 0, c.pivot, (float) (98 * c.k), 96);
        }
        if (t >= 0 && t <= 96 && on) {
            double r = full * GodWandImpl.novaWide(t / 240f) / 98;
            if (t % 6 == 0) g.dig(c, c.pivot, r * 0.95, 1 + t / 40, 3);
            if (t == 24) g.ripple(c, c.pivot, full, 1);
        }
        if (t >= 0 && t < 200 && on) g.touch(c, Touch.ball(core(c), GodWandImpl.novaWide(t / 240f) * c.k), c.pivot, g.level(c), true, 1.1); // the ball of light, just as big as it is seen; then it has faded
        if (t == 60) g.free(c);
        if (c.age >= NOVA_END) g.over(c);
    }

    // ---- Ice Lance: the moves of the mod's Ice Domain without its dome: three spears of ice, then one cut across the field ----

    private static void ice(GodWand g, GodWand.Cast c, boolean on) {
        double room = GodWand.wall(c.duel), dmg = g.level(c), r = room * 0.32;
        int id = c.f.mob.getId();
        for (int at : LANCES) {
            if (c.age == at && on) {
                Duel.Fighter x = at == LANCES[0] ? null : foe(g, c);
                c.spot = x == null ? g.crowd(c, 2) : g.ground(c, inside(c, x.mob.position(), room - 1.5));
                c.fired = true;
                face(c);
                Vec3 big = GodWand.full(c, c.spot), away = GodWand.flat(c.spot.subtract(c.stand));
                GodWandImpl.lance(g.m.level(), id, big, big.subtract(away.scale(14)).add(0, 130, 0));
            }
            if (c.age == at + LANCE_HIT && on && c.fired) {
                g.send(GodWand.BLAST, 0, c.spot, (float) (room * 0.2), 60);
                c.hit.clear(); // every spear hits on its own
                g.dig(c, c.spot, r * 0.6, 3, 4);
                g.ripple(c, c.spot, r, 0.5);
                g.touch(c, Touch.pillar(c.spot, 10 * c.k), c.spot, dmg, true, 1.1); // the spear itself
                on = g.on(c);
            }
            int s = c.age - at - LANCE_HIT;
            if (s >= 0 && s <= 7 && on && c.fired) { // and the dome of frost that bursts out of it
                g.touch(c, Touch.wave(c.spot, s == 0 ? 0 : frost(s - 1) * c.k, frost(s) * c.k, frost(s) * c.k), c.spot, dmg * WAVE, true, 0.8);
                on = g.on(c);
            }
        }
        if (c.age == SLASH && on) {
            c.from = c.f.mob.position();
            c.spot = near(c);
            if (c.spot == null) c.spot = g.crowd(c);
            face(c);
            c.hit.clear();
            GodWandImpl.slash(g.m.level(), id, GodWand.full(c, c.from), Vec3.directionFromRotation(0, c.yaw));
        }
        int t = c.age - SLASH;
        if (on && t >= 20 && t <= 32) {
            double far = GodWandImpl.slashFront(t) * c.k, before = t == 20 ? 0 : GodWandImpl.slashFront(t - 1) * c.k;
            Vec3 dir = Vec3.directionFromRotation(0, c.yaw);
            double cos = Math.cos(Math.toRadians(75));
            Vec3 from = c.from;
            g.touch(c, b -> { // the front of the cut, as high as it is seen there: further out it goes over small heads
                Vec3 d = b.getCenter().subtract(from).multiply(1, 0, 1);
                if (Touch.nearest(b, from) > far || Touch.furthest(b, from) < before || d.length() > 0.3 && d.normalize().dot(dir) < cos) return false;
                double[] high = GodWandImpl.slashHigh(d.length() / c.k);
                return b.minY <= from.y + high[1] * c.k && b.maxY >= from.y + high[0] * c.k - (high[0] == 0 ? 3 : 0);
            }, from, dmg, true, 0.7);
            if (!g.on(c)) return;
            Vec3 cut = c.from.add(dir.scale(far));
            if (t % 2 == 0 && cut.subtract(c.duel.center).horizontalDistance() < room - 1) g.dig(c, g.ground(c, cut), 1.3, 2, 3);
            if (t == 30) g.ripple(c, inside(c, cut, room), 1, 0.5);
        }
        if (t == 46) g.free(c);
        if (c.age >= ICE_END) g.over(c);
    }

    /** How far the frost has burst out this long after the spear came down, full size. */
    private static double frost(int s) {
        double x = 1 - Math.min(1, s / 9.0);
        return 6 + 46 * (1 - x * x * x);
    }

    /** The enemy to cut towards so that most of them are in the cut while it still runs along the ground, null = nobody is that close. */
    private static Vec3 near(GodWand.Cast c) {
        Vec3 best = null;
        int most = 0;
        for (Duel.Fighter x : c.duel.f) {
            Vec3 d = x.mob.position().subtract(c.from).multiply(1, 0, 1);
            if (x.down || !c.duel.foes(x, c.f) || d.length() > 32 * c.k || d.length() < 1e-3) continue;
            int n = 0;
            for (Duel.Fighter y : c.duel.f) {
                Vec3 e = y.mob.position().subtract(c.from).multiply(1, 0, 1);
                if (!y.down && c.duel.foes(y, c.f) && e.length() <= 32 * c.k && e.length() > 1e-3 && e.normalize().dot(d.normalize()) > 0.3) n++;
            }
            if (n > most) {
                most = n;
                best = x.mob.position();
            }
        }
        return best;
    }

    private static void face(GodWand.Cast c) {
        Vec3 to = GodWand.flat(c.spot.subtract(c.f.mob.position()));
        c.yaw = (float) Math.toDegrees(Math.atan2(-to.x, to.z));
    }

    // ---- what the TVs show ---------------------------------------------------------------------------------------------------

    static GodCam.Shot shot(GodCam.Scene s, GodWand.Cast c) {
        Vec3 dir = Vec3.directionFromRotation(0, c.yaw), side = dir.cross(new Vec3(0, 1, 0));
        double w = s.wall();
        int a = c.age;
        Vec3 rim = s.mid().add(side.scale(w * 0.85)).add(0, Math.min(7, w * 0.45), 0);
        switch (c.level) {
            case SWORDS -> {
                int t = a - COMMAND;
                if (t < -120) return GodCam.face(s, a / 70.0, 0);
                if (t < 8) return new GodCam.Shot(c.stand.add(dir.scale(w * 0.9)).add(0, 1.4, 0), c.stand.add(0, 30 * c.k, 0), 85, 1); // the wall of swords fills the sky
                if (t < 160) return new GodCam.Shot(rim, c.spot.add(0, 2, 0), 85, 2);
                if (t < 318) return new GodCam.Shot(c.spot.add(side.scale(w * 0.7)).add(0, 1.6, 0), c.spot.add(0, 40 * c.k, 0), 85, 3);
                if (t < FINALE - 4) return new GodCam.Shot(c.stand.subtract(dir.scale(w * 0.3)).add(0, 6, 0), c.spot.add(0, 1, 0), 85, 4);
                return t < 560 ? GodCam.outside(s, 5) : GodCam.face(s, (t - 560) / 80.0, 6);
            }
            case GATE -> {
                int t = a - OPEN;
                Vec3 gate = c.pivot.add(dir.scale(256 * c.k)).add(0, 200 * c.k, 0);
                if (t < -340) return GodCam.face(s, a / 80.0, 0);
                if (t < 0) return new GodCam.Shot(c.stand.subtract(dir.scale(w * 0.3)).add(side.scale(1.5)).add(0, 1.6, 0), gate, 70, 1);
                if (t < 110) return new GodCam.Shot(rim, c.spot.add(0, 3, 0), 85, 2);
                if (t < 170) return new GodCam.Shot(c.stand.subtract(dir.scale(w * 0.3)).add(0, 6, 0), c.spot.add(0, 1, 0), 80, 3);
                if (t < 270) return GodCam.outside(s, 4);
                return t < 400 ? new GodCam.Shot(c.stand.add(side.scale(1.5)).add(0, 1.6, 0), gate, 70, 5) : GodCam.face(s, (t - 400) / 50.0, 6);
            }
            case NOVA -> {
                int t = a - BANG;
                if (t < -290) return GodCam.face(s, a / 70.0, 0);
                if (t < -120) return new GodCam.Shot(s.mid().add(side.scale(w * 0.8)).add(0, 1.6, 0), core(c), 80, 1);
                if (t < 70) return new GodCam.Shot(s.mid().subtract(dir.scale(w * 0.95)).add(0, Math.min(7, w * 0.45), 0), core(c), 85, 2);
                return t < 210 ? GodCam.outside(s, 3) : GodCam.face(s, (t - 210) / 70.0, 4);
            }
            default -> {
                if (a < LANCES[0] + 20) return GodCam.face(s, a / 30.0, 0);
                if (a < SLASH - 8) return new GodCam.Shot(rim, c.spot.add(0, 3, 0), 80, 1); // one angle for all three: no cutting back and forth
                if (a < SLASH + 70) return new GodCam.Shot(c.from.subtract(dir.scale(3)).add(side.scale(1.2)).add(0, 2.4, 0), c.from.add(dir.scale(8)), 80, 2);
                return GodCam.outside(s, 3);
            }
        }
    }
}
