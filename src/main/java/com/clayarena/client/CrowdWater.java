package com.clayarena.client;

/**
 * The crowd moves like water: large groups rise and sink together at the bottom of the stands, single people
 * bob up near the top. A real sheet of water lies over the arena: hits in the fight and people who talk push it, and the
 * waves run outwards. Only numbers here, a few thousand a tick however many people sit there; nobody's place changes.
 */
final class CrowdWater {
    private static final int N = 64;
    /** Blocks between two points of the sheet. */
    private static final double CELL = 2;
    /** The highest anybody is lifted by it, in blocks. */
    static final double MOST = 0.3;

    private double[] h = new double[N * N], next = new double[N * N];
    private final double[] v = new double[N * N];
    private double x0, z0, time;
    private boolean still = true;

    /** The middle of the arena; the sheet starts flat when it moves far. */
    void around(double x, double z) {
        double nx = Math.floor(x / 16) * 16 - N * CELL / 2 + 8, nz = Math.floor(z / 16) * 16 - N * CELL / 2 + 8;
        if (Math.abs(nx - x0) < 24 && Math.abs(nz - z0) < 24) return;
        x0 = nx;
        z0 = nz;
        java.util.Arrays.fill(h, 0);
        java.util.Arrays.fill(v, 0);
        still = true;
    }

    /** Something pushes the water up here. */
    void push(double x, double z, double force, double radius) {
        if (!Double.isFinite(x + z + force) || radius <= 0) return;
        for (int i = 1; i < N - 1; i++) for (int j = 1; j < N - 1; j++) {
            double dx = x0 + i * CELL - x, dz = z0 + j * CELL - z, d = (dx * dx + dz * dz) / (radius * radius);
            if (d < 4) v[i * N + j] = Math.max(-0.12, Math.min(0.12, v[i * N + j] + force * Math.exp(-2 * d)));
        }
        still = false;
    }

    void tick() {
        time++;
        if (still) return;
        double most = 0;
        for (int i = 1; i < N - 1; i++) for (int j = 1; j < N - 1; j++) {
            int k = i * N + j;
            v[k] = (v[k] + ((h[k - 1] + h[k + 1] + h[k - N] + h[k + N]) / 4 - h[k]) * 0.4) * 0.975;
            next[k] = (h[k] + v[k]) * 0.995;
            most = Math.max(most, Math.abs(next[k]) + Math.abs(v[k]));
        }
        double[] o = h;
        h = next;
        next = o;
        if (most > 1e-4) return;
        java.util.Arrays.fill(h, 0);
        java.util.Arrays.fill(v, 0);
        still = true;
    }

    private double sheet(double x, double z) {
        if (still) return 0;
        double a = (x - x0) / CELL, b = (z - z0) / CELL;
        int i = (int) Math.floor(a), j = (int) Math.floor(b);
        if (i < 0 || j < 0 || i >= N - 1 || j >= N - 1) return 0;
        a -= i;
        b -= j;
        int k = i * N + j;
        return (h[k] * (1 - b) + h[k + 1] * b) * (1 - a) + (h[k + N] * (1 - b) + h[k + N + 1] * b) * a;
    }

    /** How high somebody at this place is lifted now. up: 0 = lowest row, 1 = highest; layer: which of the loose groups up there. Never below 0. */
    double lift(double x, double z, double up, int layer, float pt, double spray) {
        double t = time + pt;
        double swell = 0.09 * (1 - 0.75 * up) * (1 + 0.65 * Math.sin(x * 0.21 + z * 0.13 - t * 0.055) + 0.35 * Math.sin(z * 0.27 - x * 0.09 - t * 0.041)) / 2;
        double wave = sheet(x, z);
        wave = wave <= 0 ? 0 : 0.18 * (1 - Math.exp(-wave / 0.18)) * (0.5 + 0.5 * up); // (soft at the top, however many hits)
        double alone = 0;
        if (up > 0 && spray > 0) { // the spray: short, everybody at another time, and more of it where a wave arrives
            double turn = t * (0.021 + 0.004 * layer) + layer * 2.4 + Math.floor(x / 4) * 1.7 + Math.floor(z / 4) * 2.9;
            double awake = Math.max(0, Math.sin(turn) - 0.55) / 0.45;
            alone = spray * up * (0.05 * awake + Math.min(0.08, wave * 0.5)) * Math.abs(Math.sin(t * (0.23 + 0.03 * layer) + layer * 1.9));
        }
        return Math.min(MOST, swell + wave + alone);
    }
}
