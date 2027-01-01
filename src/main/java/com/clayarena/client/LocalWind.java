package com.clayarena.client;

import java.util.ArrayList;
import java.util.List;

/**
 * Small winds in one place, which Living Wind does not have: an updraft under each soldier with an aura, and the blast of
 * an impact. ParticleWindMixin pushes every particle with it, LivingWindMixin adds the blast to Living Wind's own wind.
 * Read from Particle Core's worker threads, so the field is swapped whole and never changed in place.
 */
public final class LocalWind {
    private LocalWind() {}

    /** A column of rising air: speed in blocks per tick at its middle. */
    record Updraft(double x, double y, double z, double radius, double height, double speed) {}

    /** A blast blowing along (dx, dz) from a point; it reaches further than it is wide. */
    private record Gust(double x, double y, double z, double dx, double dz, double speed, double reach) {}

    private record Field(Updraft[] up, Gust gust) {}

    private static final Field CALM = new Field(new Updraft[0], null);
    private static volatile Field field = CALM;

    private static Gust blast;
    private static int blastAge, blastTicks;

    static void blow(double x, double y, double z, double dx, double dz, double speed, double reach, int ticks) {
        blast = new Gust(x, y, z, dx, dz, speed, reach);
        blastAge = 0;
        blastTicks = ticks;
    }

    static void calmBlast() {
        blast = null;
        field = new Field(field.up, null);
    }

    static void clear() {
        blast = null;
        field = CALM;
    }

    /** Once a client tick: the new updrafts; the blast dies down. */
    static void tick(List<Updraft> up) {
        Gust g = null;
        if (blast != null) {
            double k = 1 - blastAge++ / (double) blastTicks;
            if (k <= 0) blast = null;
            else g = new Gust(blast.x, blast.y, blast.z, blast.dx, blast.dz, blast.speed * k * k, blast.reach);
        }
        field = up.isEmpty() && g == null ? CALM : new Field(new ArrayList<>(up).toArray(new Updraft[0]), g);
    }

    public static boolean calm() { return field == CALM; }

    /** How fast air rises here (blocks per tick). */
    public static double rise(double x, double y, double z) {
        double best = 0;
        for (Updraft u : field.up) {
            double dx = x - u.x, dz = z - u.z, dy = y - u.y, d2 = dx * dx + dz * dz;
            if (d2 > u.radius * u.radius || dy < -0.1 || dy > u.height) continue;
            best = Math.max(best, u.speed * (1 - 0.6 * Math.sqrt(d2) / u.radius) * (1 - 0.7 * Math.max(0, dy) / u.height));
        }
        return best;
    }

    /** The blast's speed here (blocks per tick) along x (axis 0) or z (axis 1). */
    public static double gust(double x, double y, double z, int axis) {
        Gust g = field.gust;
        if (g == null || Math.abs(y - g.y) > g.reach) return 0;
        double rx = x - g.x, rz = z - g.z, d = Math.sqrt(rx * rx + rz * rz);
        if (d > g.reach) return 0;
        double along = d < 0.3 ? 1 : (rx * g.dx + rz * g.dz) / d; // full force ahead, a third to the sides, none behind
        double k = g.speed * (1 - d / g.reach) * Math.max(0, (along + 0.5) / 1.5);
        if (d < 0.3) return k * (axis == 0 ? g.dx : g.dz);
        double fx = g.dx * 0.7 + rx / d * 0.3, fz = g.dz * 0.7 + rz / d * 0.3; // spreads a little like a cone
        return k * (axis == 0 ? fx : fz);
    }
}
