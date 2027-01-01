package com.clayarena.client;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.stream.IntStream;

/**
 * A stain on the shield: evidence of what hit it, how hard and from which side. A shape is thick lines that flow into each other, pushed about by slow
 * noise. Only numbers in here, no game, so it can be painted beside the game and looked at without it. In blocks, x along
 * the wall, y up, 0 = where it was hit.
 */
final class MarkShape {
    static final int BLOW = 0, BODY = 1, CUT = 2, FIRE = 3, WATER = 4, FROST = 5, SPARK = 6;
    /** A God Wand spell of level 1 and up is this and its level. */
    static final int GOD = 10;
    /** How many pictures it takes to crumble away. */
    static final int STAGES = 8;

    private interface More { double at(double x, double y); }

    private final List<double[]> lines = new ArrayList<>();
    private final Random r;
    private final double hard;
    private double soft = 0.35, warp = 0.3, gaps = 0.3, size = 1.6;
    private More more;
    /** Pixels to a block: the wide ones are coarser. */
    private int fine = 16;

    /** The picture: pixels, bottom row first, and where its lower left corner is. */
    int wide, high;
    double left, low, step;
    private float[] deep;
    private float most;
    int[] pixels;

    /** dir = which way it went along the wall (0 = right, a quarter turn = up), lean = 0 straight into it, 1 along it; vague = 1 as drawn. */
    MarkShape(int kind, double hardness, double dir, double lean, long seed, double scale, double vague, double widest) {
        r = new Random(seed);
        hard = Math.max(0.12, Math.min(1, hardness));
        switch (kind) {
            case BODY -> body(dir, lean);
            case CUT -> cut(dir);
            case FIRE -> fire(Math.cos(dir) * lean * 0.5);
            case WATER -> water(lean > 0.3 ? dir : Math.PI / 2);
            case FROST -> frost(1, 0.35 + 0.6 * hard);
            case SPARK -> spark();
            case GOD + 1 -> ball();
            case GOD + 2 -> firestorm();
            case GOD + 3 -> shock();
            case GOD + 4 -> scratches();
            case GOD + 5 -> burns();
            case GOD + 6 -> halo();
            case GOD + 7 -> { fine = 10; frost(3, 1.5); line(-8.5, -3.6, 0.03, 0, -2.8, 0.55); line(0, -2.8, 0.55, 8.5, -1, 0.03); }
            default -> blow();
        }
        paint(scale, Math.max(0, vague), widest);
    }

    // ---- what did it -------------------------------------------------------------------------------------------

    private void line(double x, double y, double a, double x2, double y2, double b) { lines.add(new double[]{x, y, a, x2, y2, b}); }

    private void dot(double x, double y, double a) { line(x, y, a, x + 0.001, y, a); }

    private double rnd(double a, double b) { return a + (b - a) * r.nextDouble(); }

    private void vague(double warp, double gaps, double size, double soft) {
        this.warp = warp;
        this.gaps = gaps;
        this.size = size;
        this.soft = soft;
    }

    /** Drops thrown out this way: thin necks that end in a drop, loose ones further on. */
    private void spray(double x, double y, double dir, double spread, int n, double from, double far, double fat) {
        for (int i = 0; i < n; i++) {
            double q = n == 1 ? 0 : (i + rnd(-0.35, 0.35)) / (n - 1) * 2 - 1, a = dir + q * spread;
            double len = far * rnd(0.45, 1) * (1 - 0.45 * Math.abs(q) * (spread < 2 ? 1 : 0)), c = Math.cos(a), s = Math.sin(a), f = fat * rnd(0.6, 1.2);
            line(x + c * from * 0.6, y + s * from * 0.6, f * 1.3, x + c * (from + len * 0.7), y + s * (from + len * 0.7), f * 0.28);
            dot(x + c * (from + len * 0.72), y + s * (from + len * 0.72), f * 0.55);
            if (r.nextDouble() < 0.75) {
                double g = from + len * rnd(0.95, 1.25);
                line(x + c * g, y + s * g, f * 0.5, x + c * (g + f * 1.2), y + s * (g + f * 1.2), f * 0.2);
            }
            if (r.nextDouble() < 0.5) {
                double g = from + len * rnd(1.35, 1.6);
                dot(x + c * g, y + s * g, f * 0.24);
            }
        }
    }

    /** Something blunt, or the blast of a blow. */
    private void blow() {
        double s = 0.5 + 2.4 * hard;
        dot(0, 0, s * 0.62);
        for (int i = 0; i < 5; i++) dot(rnd(-0.35, 0.35) * s, rnd(-0.35, 0.35) * s, s * 0.4);
        spray(0, 0, r.nextDouble() * 6, Math.PI * 0.95, (int) (9 + 9 * hard), s * 0.7, s * 0.95, 0.1 * s);
        vague(0.13 * s, 0.15 * s, 0.6 * s + 0.2, 0.2 * s);
    }

    /** A soldier: that a body hit, not which; streaks the way it flew. */
    private void body(double dir, double lean) {
        double s = 0.35 + 1.75 * hard, c = Math.cos(dir), n = Math.sin(dir), t = (c > 0 ? -0.3 : 0.3) + rnd(-0.35, 0.35), co = Math.cos(t), si = Math.sin(t);
        double[][] limbs = {{0, -0.55, 0.62, 0, 0.6, 0.72}, {0, 1.35, 0.36, 0.05, 1.45, 0.3}, {-0.45, 0.7, 0.3, -1.1, rnd(0.1, 1.4), 0.07}, {0.4, 0.7, 0.3, 1, rnd(0.1, 1.4), 0.06},
                {-0.3, -0.8, 0.36, rnd(-0.9, -0.3), -1.75, 0.08}, {0.3, -0.8, 0.36, rnd(0.2, 0.9), -1.6, 0.05}};
        for (double[] q : limbs) {
            double x = s * (q[0] * co - q[1] * si), y = s * (q[0] * si + q[1] * co), d = s * rnd(0.5, 1.5) * (0.4 + hard) * lean;
            line(x, y, s * q[2], s * (q[3] * co - q[4] * si), s * (q[3] * si + q[4] * co), s * q[5]);
            line(x, y, s * q[2] * 0.75, x + c * d, y + n * d, s * 0.05);
        }
        spray(0, 0.2 * s, dir, 0.62 + 2.4 * (1 - lean), 8, s * 1.1, s * (0.6 + 0.7 * lean + 2.2 * hard * (0.4 + 0.6 * lean)), s * 0.24);
        vague(0.36, 0.42, s, 0.38 * s);
    }

    private void cut(double a) {
        double len = 1 + 6.5 * hard, f = 0.08 + 0.36 * hard, px = 0, py = 0, pf = 0;
        for (int i = 0; i <= 14; i++) {
            double q = i / 7.0 - 1, x = q * len * 0.75, y = -0.13 * len * q * q, x2 = x * Math.cos(a) - y * Math.sin(a), y2 = x * Math.sin(a) + y * Math.cos(a), w = f * Math.pow(1 - q * q, 0.6) * (1 + 0.25 * q) + 0.02;
            if (i > 0) line(px, py, pf, x2, y2, w);
            px = x2;
            py = y2;
            pf = w;
        }
        spray(px, py, a - 0.25, 0.16, 3, 0, len * 0.32, f * 0.45);
        for (int i = 0; i < 7; i++) {
            double q = rnd(-0.7, 0.8), x = q * len * 0.75, y = -0.13 * len * q * q;
            spray(x * Math.cos(a) - y * Math.sin(a), x * Math.sin(a) + y * Math.cos(a), a + (i % 2 == 0 ? 1 : -1) * rnd(0.5, 1.1), 0, 1, f * 0.6, len * 0.13, f * 0.28);
        }
        vague(0.16, 0.5 * f / 0.35, 1.6, 0.12);
    }

    private void fire(double lean) {
        double s = 0.5 + 2.3 * hard;
        for (int i = 0; i < 4; i++) dot(s * (i - 1.5) * 0.42, -0.1 * s * Math.abs(i - 1.5), s * 0.5);
        for (int i = 0; i < 8; i++) {
            double q = (i + 0.5) / 4 - 1, x = q * s * 0.95, y = 0.1 * s, len = s * (2.5 - 1.3 * q * q) * rnd(0.55, 1.05), f = s * 0.27, w = rnd(-0.12, 0.12), px = x, py = y, pf = f;
            for (int k = 1; k <= 7; k++) {
                double t = k / 7.0, x2 = x + lean * len * t * t + Math.sin(t * 5 + i * 2) * 0.13 * s * t + w * len * t, y2 = y + len * t, w2 = f * Math.pow(1 - t, 0.8) + 0.015;
                line(px, py, pf, x2, y2, w2);
                px = x2;
                py = y2;
                pf = w2;
            }
            if (i % 2 == 0) dot(px + lean * 0.3 * s, py + 0.35 * s, 0.07 * s);
        }
        vague(0.16 * s, 0.22 * s, 0.75 * s, 0.22 * s);
    }

    private void water(double dir) {
        double s = 0.5 + 2.2 * hard;
        for (int i = 0; i < 7; i++) dot(rnd(-0.6, 0.6) * s, rnd(-0.3, 0.4) * s, s * rnd(0.45, 0.62));
        for (int i = 0; i < 11; i++) {
            double a = dir + (i / 10.0 - 0.5) * 4.2, l = s * rnd(1.35, 2.1) * (1 - 0.1 * Math.abs(i - 5)), f = s * rnd(0.1, 0.2), c = Math.cos(a), n = Math.sin(a);
            line(c * s * 0.6, n * s * 0.6, f * 1.1, c * l * 0.72, n * l * 0.72, f * 0.35);
            dot(c * l * 0.82, n * l * 0.82, f);
            if (i % 2 == 0) dot(c * l * 1.22, n * l * 1.22, f * 0.6);
        }
        for (int i = 0; i < 6; i++) { // and it runs down
            double x = ((i + rnd(0.2, 0.8)) / 3 - 1) * s * 0.85, k = s * 1.9 * rnd(0.35, 1), f = s * 0.12;
            line(x, -0.3 * s, f * 1.3, x, -0.3 * s - k, f * 0.6);
            dot(x, -0.3 * s - k, f * 0.95);
        }
        vague(0.15 * s, 0.15 * s, 0.7 * s, 0.32 * s);
    }

    /** Frost creeps out in splinters, from so many spots. */
    private void frost(int spots, double s) {
        for (int c = 0; c < spots; c++) {
            double x0 = (c - (spots - 1) / 2.0) * 4.4 + (spots > 1 ? rnd(-0.6, 0.6) : 0), y0 = spots > 1 ? rnd(-1, 2.6) : 0;
            for (int i = 0; i < 12; i++) {
                double a = rnd(0, Math.PI * 2), l = rnd(0.8, 2.7) * s, x = x0 + Math.cos(a) * l * 0.6, y = y0 + Math.sin(a) * l * 0.6;
                line(x0, y0, 0.28 * s, x, y, 0.09 * s);
                line(x, y, 0.09 * s, x + Math.cos(a + 0.5) * l * 0.45, y + Math.sin(a + 0.5) * l * 0.45, 0.02);
                line(x, y, 0.08 * s, x + Math.cos(a - 0.6) * l * 0.35, y + Math.sin(a - 0.6) * l * 0.35, 0.02);
            }
        }
        vague(0.1, 0.3, 1.6, 0.17 * s);
    }

    /** Any other magic: a burnt spot that jumps off in crooked little branches. */
    private void spark() {
        double s = 0.4 + 1.6 * hard;
        dot(0, 0, s * 0.5);
        for (int i = 0; i < 9; i++) {
            double a = i * Math.PI * 2 / 9 + rnd(-0.25, 0.25), x = 0, y = 0, f = s * 0.2;
            for (int k = 0; k < 4; k++) {
                double l = s * rnd(0.35, 0.75), x2 = x + Math.cos(a) * l, y2 = y + Math.sin(a) * l;
                line(x, y, f, x2, y2, f * 0.6);
                x = x2;
                y = y2;
                f *= 0.6;
                a += rnd(-0.9, 0.9);
            }
        }
        vague(0.12, 0.25, 0.8 * s, 0.15 * s);
    }

    // ---- the God Wand spells, each from how it meets the wall ----------------------------------------------------

    /** Hollow Purple: the ball of death itself, everything around it pulled in. */
    private void ball() {
        fine = 8;
        double rim = 7.6;
        for (int i = 0; i < 34; i++) {
            double a = rnd(0, Math.PI * 2), q = rim + rnd(0.9, 3.4), t = rnd(0.12, 0.4);
            line(Math.cos(a) * q, Math.sin(a) * q, 0.05, Math.cos(a + t) * (q - 1.2), Math.sin(a + t) * (q - 1.2), rnd(0.12, 0.34));
        }
        more = (x, y) -> Math.min(rim - Math.hypot(x, y) + 0.25 * noise2(x * 0.8, y * 0.8), rim * 0.95);
        vague(0.05, 0, 2, 0.3);
    }

    /** Fuga: a wall of fire rolls up against it from the ground (y = 0). */
    private void firestorm() {
        fine = 8;
        for (int i = 0; i < 15; i++) {
            double x = (i - 7) * 1.6 + rnd(-0.5, 0.5), k = 1 - Math.pow(Math.abs(i - 7) / 8.5, 2), len = 13 * k * rnd(0.45, 1.05), px = x, py = 0, pf = 1.7 * k + 0.3;
            for (int j = 1; j <= 6; j++) {
                double t = j / 6.0, x2 = x + Math.sin(t * 4 + i) * 0.7 + 0.8 * t * t, y2 = len * t, w = (1.7 * k + 0.3) * Math.pow(1 - t, 0.75) + 0.04;
                line(px, py, pf, x2, y2, w);
                px = x2;
                py = y2;
                pf = w;
            }
            if (i % 2 == 0) dot(px + rnd(-0.6, 0.6), py + rnd(0.8, 2.2), rnd(0.12, 0.3));
        }
        vague(0.45, 0.5, 2.6, 1.6);
    }

    /** I am Atomic: the shock wave presses along the ground, the light behind it tears it upwards. */
    private void shock() {
        fine = 8;
        line(-13, 1, 1.1, 0, 1.8, 3);
        line(0, 1.8, 3, 13, 1, 1.1);
        for (int i = 0; i < 27; i++) {
            double x = (i - 13) * 0.95 + rnd(-0.3, 0.3), k = 1 - Math.pow(Math.abs(x) / 13.5, 2);
            line(x * 0.8, 2, 0.75 * k + 0.1, x * 1.12, 3 + 15 * k * rnd(0.35, 1), 0.03);
        }
        vague(0.22, 0.45, 2.2, 0.9);
    }

    /** Sword Rain: scratches, all the same way, most where most fell. */
    private void scratches() {
        fine = 8;
        for (int i = 0; i < 46; i++) {
            double x = r.nextGaussian() * 4.2, y = rnd(-6, 8), l = rnd(2, 7.5) * Math.exp(-x * x / 70), f = rnd(0.1, 0.38);
            line(x, y, f * 0.4, x + 0.1 * l, y - l * 0.35, f);
            line(x + 0.1 * l, y - l * 0.35, f, x + 0.28 * l, y - l, 0.02);
        }
        vague(0.12, 0.5, 1.8, 0.22);
    }

    /** Silent Gate: light from high up on one side, burnt spots drawn out away from it. */
    private void burns() {
        fine = 8;
        for (int i = 0; i < 15; i++) {
            double x = rnd(-9, 9), y = rnd(-8, 6), s = rnd(0.45, 1.15);
            dot(x, y, s);
            line(x, y, s * 0.8, x - s * 2.4, y - s * 3.2, 0.03);
        }
        dot(1, 0.5, 2.6);
        line(1, 0.5, 2.1, -4, -7, 0.05);
        vague(0.22, 0.35, 1.7, 1.1);
    }

    /** Supernova: an empty eye and a ragged ring of fire around it. */
    private void halo() {
        fine = 8;
        for (int i = 0; i < 44; i++) {
            double a = i * 2 * Math.PI / 44 + rnd(-0.07, 0.07), l = rnd(8, 12.2);
            line(Math.cos(a) * 6.4, Math.sin(a) * 6.4, 0.5, Math.cos(a) * l, Math.sin(a) * l, 0.02);
        }
        more = (x, y) -> {
            double d = Math.hypot(x, y);
            return 2.5 - Math.abs(d - 5.6) * (d < 5.6 ? 0.75 : 1.1);
        };
        vague(0.25, 0.35, 2.2, 0.7);
    }

    // ---- the picture -------------------------------------------------------------------------------------------

    private double field(double x, double y) {
        double best = -9;
        for (double[] q : lines) {
            double dx = q[3] - q[0], dy = q[4] - q[1], t = Math.max(0, Math.min(1, ((x - q[0]) * dx + (y - q[1]) * dy) / Math.max(1e-9, dx * dx + dy * dy)));
            double ax = x - q[0] - dx * t, ay = y - q[1] - dy * t, v = q[2] + (q[5] - q[2]) * t - Math.sqrt(ax * ax + ay * ay), near = soft - Math.abs(v - best);
            best = Math.max(best, v) + (near > 0 ? near * near / (4 * soft) : 0);
        }
        return more == null ? best : Math.max(best, more.at(x, y));
    }

    private void paint(double scale, double vague, double widest) {
        double a = 0, b = 0, c = 0, d = 0;
        for (double[] q : lines) for (int i = 0; i < 6; i += 3) {
            a = Math.min(a, q[i] - q[i + 2]);
            b = Math.max(b, q[i] + q[i + 2]);
            c = Math.min(c, q[i + 1] - q[i + 2]);
            d = Math.max(d, q[i + 1] + q[i + 2]);
        }
        double extra = warp * vague * size + soft * 0.3 + 0.2;
        a -= extra;
        b += extra;
        c -= extra;
        d += extra;
        scale = Math.min(scale, Math.min(widest / (b - a), 30 / (d - c)));
        double px = fine * scale; // pixels to a block of the drawing: a larger mark has more of them, not bigger ones
        px = Math.min(px, 420 / Math.max(b - a, d - c));
        wide = (int) Math.ceil((b - a) * px);
        high = (int) Math.ceil((d - c) * px);
        left = a * scale;
        low = c * scale;
        step = scale / px;
        deep = new float[wide * high];
        double x0 = a, y0 = c, by = px, sway = warp * vague * size, holes = gaps * vague * size * 0.3, q = 1 / size;
        int ox = r.nextInt(500), oy = r.nextInt(500);
        IntStream.range(0, high).parallel().forEach(j -> {
            for (int i = 0; i < wide; i++) {
                double x = x0 + (i + 0.5) / by, y = y0 + (j + 0.5) / by;
                double v = field(x + sway * noise2(x * q + ox + 31, y * q + oy + 5), y + sway * noise2(x * q + ox + 3, y * q + oy + 47));
                deep[j * wide + i] = (float) ((v - holes * Math.max(0, noise2(x * q * 1.7 + ox + 70, y * q * 1.7 + oy + 20) + 0.15)) * by);
            }
        });
        most = 0.5f;
        for (float v : deep) most = Math.max(most, v);
        stage(0);
    }

    /** The picture after it has crumbled this far, 0 = fresh, STAGES = gone. It thins out, runs down a little and loses its depth. */
    void stage(int n) {
        float age = n / (float) STAGES;
        int[] out = new int[wide * high];
        float per = 1 / most;
        for (int x = 0; x < wide; x++) {
            int run = (int) (age * (0.35 + 1.3 * Math.pow(luck(x / 5, 77), 2)) * 14);
            for (int y = 0; y < high; y++) {
                float in = deep[y * wide + x] - age * 0.12f * most;
                for (int k = 1; k <= run && y + k < high; k++) in = Math.max(in, deep[(y + k) * wide + x] * (1 - 0.85f * k / (run + 1)) - age * 0.2f * most);
                if (in < 0 || luck(x, y) > Math.min(1, 0.45f + in * 0.56f) * Math.min(1, (1 - age) * 1.5f)) continue;
                float t = Math.min(1, in * per), depth = (float) (hard * (0.16 + 0.84 * Math.pow(t, 0.55)) * (1 - 0.45 * age)), at = depth * (ShieldWaves.LAYERS.length - 1);
                int i = Math.min(ShieldWaves.LAYERS.length - 2, (int) at), one = ShieldWaves.LAYERS[i], two = ShieldWaves.LAYERS[i + 1];
                at -= i;
                float edge = in < 1.5f ? 0.45f : 0, alpha = Math.min(0.9f, (0.45f + 0.38f * Math.min(1, t * 2.5f)) * (1 - 0.35f * age) + (edge > 0 ? 0.25f : 0));
                int c = (int) (alpha * 255) << 24;
                for (int s = 0; s <= 16; s += 8) {
                    float v = (one >> s & 255) * (1 - at) + (two >> s & 255) * at;
                    c |= (int) (v + (255 - v) * edge) << 16 - s; // red and blue swapped, as the game wants them
                }
                out[y * wide + x] = c;
            }
        }
        pixels = out;
    }

    /** How deep it is here, in blocks from where it was hit: 0 = outside, 1 = the worst. */
    float at(double x, double y) {
        double a = (x - left) / step - 0.5, b = (y - low) / step - 0.5;
        int i = (int) Math.floor(a), j = (int) Math.floor(b);
        a -= i;
        b -= j;
        double v = (raw(i, j) * (1 - a) + raw(i + 1, j) * a) * (1 - b) + (raw(i, j + 1) * (1 - a) + raw(i + 1, j + 1) * a) * b;
        return v <= 0 ? 0 : (float) (hard * (0.24 * Math.min(1, v * 8) + 0.76 * Math.pow(Math.min(1, v), 0.55)));
    }

    private double raw(int i, int j) { return i < 0 || j < 0 || i >= wide || j >= high ? 0 : Math.max(0, deep[j * wide + i] / most); }

    /** For the ripple that sets off from it ({@link ShieldWaves.Hit#form}): below 0 where the shape reaches further out than on average. */
    float[] form() {
        double[] far = new double[64];
        double all = 0;
        for (int k = 0; k < 64; k++) {
            double t = k / 16.0, u = t < 1 ? 1 - t : t < 2 ? 1 - t : t < 3 ? t - 3 : t - 3, v = t < 1 ? t : t < 2 ? 2 - t : t < 3 ? 2 - t : t - 4, n = Math.hypot(u, v);
            double end = Math.max(wide, high) * step;
            for (double d = step; d < end; d += step * 2) if (at(u / n * d, v / n * d) > 0) far[k] += step * 2;
            all += far[k] / 64;
        }
        float[] out = new float[64];
        for (int k = 0; k < 64; k++) {
            double s = 0, w = 0;
            for (int j = -7; j <= 7; j++) {
                double g = Math.exp(-j * j / 12.0);
                s += far[k + j & 63] * g;
                w += g;
            }
            out[k] = (float) Math.max(-0.45, Math.min(0.45, -0.6 * (s / w / Math.max(0.05, all) - 1)));
        }
        return out;
    }

    private static double cell(double x, double y) {
        int i = (int) Math.floor(x), j = (int) Math.floor(y);
        double u = x - i, v = y - j;
        u = u * u * (3 - 2 * u);
        v = v * v * (3 - 2 * v);
        return (luck(i, j) * (1 - u) + luck(i + 1, j) * u) * (1 - v) + (luck(i, j + 1) * (1 - u) + luck(i + 1, j + 1) * u) * v;
    }

    private static double noise2(double x, double y) { return (cell(x, y) * 0.55 + cell(x * 2.1 + 9, y * 2.1 + 4) * 0.3 + cell(x * 4.3 + 3, y * 4.3 + 7) * 0.15) * 2 - 1; }

    private static float luck(int x, int y) {
        int n = x * 374761393 + y * 668265263;
        n = (n ^ n >>> 13) * 1274126177;
        return ((n ^ n >>> 16) & 0xffff) / 65536f;
    }
}
