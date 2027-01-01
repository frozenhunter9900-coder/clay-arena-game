package com.clayarena;

import net.godwand.network.AtomicFxPayload;
import net.godwand.network.BlueRedPayload;
import net.godwand.network.FugaFxPayload;
import net.godwand.network.IceDomainPayload;
import net.godwand.network.ImpactFxPayload;
import net.godwand.network.SilentGatePayload;
import net.godwand.network.SwordRainPayload;
import net.godwand.skill.IceDomainSequence;
import net.godwand.skill.SilentGateSequence;
import net.godwand.skill.SwordRainSequence;
import net.godwand.skill.FugaSequence;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.network.PacketDistributor;

/** Everything that touches the God Wand mod on the server. Only loaded when that mod is installed (see {@link GodWand}). */
final class GodWandImpl {
    private GodWandImpl() {}

    /** The mod's own message for its Purple: 10 = starts charging, 11 = fired from here this way, 12 = over (state 1: called off). */
    static void purple(ServerLevel level, int kind, int caster, Vec3 at, Vec3 dir, int state) {
        for (var p : level.players()) // by the caster, not by the spot: that one is in the full-size world
            PacketDistributor.sendToPlayer(p, new BlueRedPayload(kind, caster, -1, 0L, at.x, at.y, at.z, dir.x, dir.y, dir.z, state));
    }

    /** Fuga: 0 = the bow is drawn, 1 = shot, 2 = landed, 3 = called off, 4 = over. */
    static void fuga(ServerLevel level, int caster, long began, Vec3 at, Vec3 to, int phase, long since) {
        for (var p : level.players()) PacketDistributor.sendToPlayer(p, new FugaFxPayload(caster, began, at.x, at.y, at.z, to.x, to.y, to.z, phase, since));
    }

    /** I am Atomic: 0 = charging, 1 = ready, 4 = let go, 2 = the blast, 3 = over. */
    static void atomic(ServerLevel level, int caster, long began, Vec3 at, int phase, long letGo) {
        for (var p : level.players()) PacketDistributor.sendToPlayer(p, new AtomicFxPayload(caster, began, at.x, at.y, at.z, phase, letGo));
    }

    private static void all(ServerLevel level, net.minecraft.network.protocol.common.custom.CustomPacketPayload what) {
        for (var p : level.players()) PacketDistributor.sendToPlayer(p, what);
    }

    private static double[] flat(java.util.List<Vec3> at) { return at.stream().flatMapToDouble(v -> java.util.stream.DoubleStream.of(v.x, v.y, v.z)).toArray(); }

    /** Sword Rain: 0 = the swords gather, 2 = let go (hits = where single ones come down), 3 = over, 4 = called off. All spots full size. */
    static void swords(ServerLevel level, int caster, long began, long since, int phase, Vec3 at, float yaw, long seed, Vec3 spot, java.util.List<Vec3> hits) {
        int[] nobody = new int[hits.size()]; // it would hang the sword on the soldier, who is not where the full-size world is
        java.util.Arrays.fill(nobody, -1);
        all(level, new SwordRainPayload(caster, began, since, phase, at.x, at.y, at.z, yaw, seed, 500, 224, spot.x, spot.y, spot.z, -1, nobody, flat(hits)));
    }

    private static double hash(int i, int salt) {
        double h = Math.sin(i * 12.9898 + salt * 78.233) * 43758.5453;
        return h - Math.floor(h);
    }

    /** A sword that comes down: the tick of the attack, where its point lands, the way it flies. Full size. */
    record Sword(int tick, Vec3 tip, Vec3 dir) {}

    /**
     * Where the swords come down that everybody sees, as the mod's client works it out (its own arithmetic, MIT; it lives in its
     * client part): the four volleys of the wall, then the whole sky. The ground is taken as flat.
     */
    static java.util.List<Sword> rain(Vec3 at, float yaw, long seed, Vec3 spot) {
        java.util.List<Sword> out = new java.util.ArrayList<>();
        int n = 500, j = 0;
        double y = Math.toRadians(yaw);
        Vec3 fw = new Vec3(-Math.sin(y), 0, Math.cos(y)), r = new Vec3(-fw.z, 0, fw.x);
        for (int t = 0; t < 250 && j < n * 4; t++) {
            for (int k = SwordRainSequence.volley(t, n * 4); k > 0 && j < n * 4; k--, j++) {
                Vec3 home = SwordRainSequence.skySword(at, yaw, seed, SwordRainSequence.shooter(j, n), n, 224);
                Vec3 to = hash(j, 3) < 0.2 ? spot.add(r.scale((hash(j, 1) - 0.5) * 60)).add(fw.scale((hash(j, 2) - 0.5) * 50))
                        : home.add(r.scale(home.subtract(spot).dot(r) * 0.3 + (hash(j, 1) - 0.5) * 50)).add(fw.scale(38 + 190 * hash(j, 2)));
                Vec3 way = new Vec3(to.x - home.x, 0, to.z - home.z);
                double reach = Math.max(10, Math.max(4, home.y - spot.y) * 2.1);
                if (way.length() > reach) way = way.normalize().scale(reach);
                Vec3 d = way.add(0, spot.y - home.y, 0).normalize();
                if (d.y > -0.38) {
                    double flat = Math.max(1e-6, Math.hypot(d.x, d.z));
                    d = new Vec3(d.x * 0.925 / flat, -0.38, d.z * 0.925 / flat).normalize();
                }
                double path = (home.y - at.y) / -d.y;
                out.add(new Sword(t + SwordRainSequence.fallTicks(path), home.add(d.scale(path)), d));
            }
        }
        return out;
    }

    static java.util.List<Sword> sky(Vec3 spot) {
        java.util.List<Sword> out = new java.util.ArrayList<>();
        for (int j = 0; j < SwordRainSequence.FINALE_SWORDS; j++) {
            double th = hash(j, 221) * Math.PI * 2, r = 6 + 150 * Math.pow(hash(j, 222), 0.85), lean = 6 + 8 * hash(j, 223), la = hash(j, 224) * Math.PI * 2;
            Vec3 d = new Vec3(-Math.cos(la) * lean, -135, -Math.sin(la) * lean).normalize();
            out.add(new Sword((int) Math.ceil(402 + 16 * (r / 156) + 2 * hash(j, 225) + 9), spot.add(Math.cos(th) * r, 0, Math.sin(th) * r), d));
        }
        return out;
    }

    static int swordFalls(double high) { return SwordRainSequence.fallTicks(high); }

    static Vec3 swordBlade(Vec3 at, Vec3 spot, int i) { return SwordRainSequence.bladePoint(at, spot, i); }

    /** Silent Gate: 0 = the gate comes, 2 = it fires (circle numbers, + 4096 = the heavy one, and where each hits), 3 = it goes, 4 = called off. */
    static void gate(ServerLevel level, int caster, long began, long since, int phase, Vec3 at, float yaw, long seed, int circles, int ticks, java.util.List<Integer> shots, java.util.List<Vec3> hits) {
        all(level, new SilentGatePayload(caster, began, since, phase, at.x, at.y, at.z, yaw, seed, circles, ticks, shots.stream().mapToInt(i -> i).toArray(), flat(hits), -1));
    }

    static int gateKill(int ticks) { return SilentGateSequence.killBarrageAge(ticks); }

    static int gateCircle(Vec3 at, float yaw, long seed, int circles, Vec3 target, java.util.function.IntPredicate free) {
        return SilentGateSequence.nearestCircle(at, yaw, seed, circles, target, free);
    }

    /** Supernova: 4 = the black hole, 3 = it bursts. */
    static void nova(ServerLevel level, Vec3 at, int type, int ticks, float hard) { all(level, new ImpactFxPayload(at.x, at.y, at.z, type, ticks, hard)); }

    /** How wide the burst is at this part of its time (the mod's own curve; that one lives in its client part). */
    static double novaWide(float x) {
        double b = Math.min(1, x / 0.1), s = Math.max(0, Math.min(1, (x - 0.1) / 0.3)), r = 14 + (1 - (1 - b) * (1 - b)) * 54;
        return r + s * (2 - s) * (98 - r);
    }

    static void lance(ServerLevel level, int caster, Vec3 at, Vec3 from) {
        all(level, new IceDomainPayload(IceDomainPayload.DIVE, caster, level.getGameTime(), at.x, at.y, at.z,
                new int[]{(int) Math.floor(from.x), (int) Math.floor(from.y), (int) Math.floor(from.z), 0}));
    }

    static void slash(ServerLevel level, int caster, Vec3 at, Vec3 dir) {
        all(level, new IceDomainPayload(IceDomainPayload.SLASH, caster, level.getGameTime(), at.x, at.y, at.z,
                new int[]{(int) Math.round(dir.x * 10000), (int) Math.round(dir.z * 10000), 0}));
    }

    static double slashFront(double t) { return IceDomainSequence.slashFront(t); }

    /** How wide Fuga's pillar of fire and I am Atomic's pillar of light are drawn at this moment, full size. */
    static double fugaWide(double t) { return FugaSequence.columnRadius(t); }

    static double atomicWide(double t) { return net.godwand.skill.AtomicSequence.beamRadius(t); }

    /** Where one of Silent Gate's circles hangs. */
    static Vec3 gateSky(Vec3 at, float yaw, long seed, int i, int circles) { return SilentGateSequence.skyCircle(at, yaw, seed, i, circles); }

    /** Ice Lance's cut this far out, full size: from how low to how high it goes. Close to the caster it cuts along the ground. */
    static double[] slashHigh(double r) {
        double mid = IceDomainSequence.slashCentre(r), half = IceDomainSequence.slashThickness(r) / 2;
        return new double[]{r < 32 ? 0 : mid - half, mid + half};
    }

    /** How long the mod's arrow flies this far (its own, full-size blocks). */
    static int fugaTicks(double far) {
        int t = 1;
        while (t < 78 && FugaSequence.flightDistance(t) < far) t++;
        return t;
    }

    /** Where the mod's own camera stands at this moment of I am Atomic: offset, what it looks at (both from the caster, full size), lens. */
    static double[] atomicShot(double age, float yaw) {
        var s = net.godwand.skill.AtomicSequence.shot(age, yaw);
        return new double[]{s.offset().x, s.offset().y, s.offset().z, s.focus().x, s.focus().y, s.focus().z, s.fov()};
    }
}
