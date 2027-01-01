package com.clayarena.client;

import java.util.stream.IntStream;

/**
 * The shield's picture: one surface around the whole arena, unrolled. A hit alone looks as it always did. Where two come together they join as two drops of water do: every line follows the
 * common outline, so none runs through the other, the colours flow into each other, and a younger one inside an
 * older one only swells up softly. A really bad one (10,000 and more) runs around the whole arena and sends all its power
 * upwards until it is gone, and the very worst hide the stands for a moment. Only numbers in here, no game: it runs beside the game and can be looked at without it.
 */
final class ShieldWaves {
    /** Pixels to a block. */
    static final int FINE = 16;
    /** Blocks of the surface below and above the arena's floor. */
    static final int UNDER = 4, OVER = 36;
    /** From how far, in blocks, two drops pull at each other. */
    private static final float PULL = 2.4f;

    /**
     * How deep a blow goes into the thickness of the shield: white is its very top layer, then
     * it runs through the whole rainbow, and a dark, rich pink is just before it would break. It never does.
     */
    static final int[] LAYERS = {0xFFFFFF, 0xCFE9FF, 0x6CB4FF, 0x3FDDE8, 0x3CE08C, 0x9CEB48, 0xFFE84A, 0xFFB03A, 0xFF7038, 0xFF3F48, 0xFF3F96, 0xDB1478, 0x8A0048};

    private static float smooth(float k) {
        k = Math.max(0, Math.min(1, k));
        return k * k * (3 - 2 * k);
    }

    /** The larger one, but the two run into each other when they are close: this is what makes one drop of two. */
    private static float join(float a, float b) {
        float near = PULL - Math.abs(a - b), most = Math.max(a, b);
        return near <= 0 ? most : most + near * near / (4 * PULL);
    }

    /** One blow. */
    static final class Hit {
        final float hard, reach, slows, climb, cover, up, depth;
        /** A bad one: when, in ticks, it gets this many pixels around the arena. Null for all others. */
        final float[] arrives;
        final int col, row, life;
        int age;
        /** How much further than round it goes to each side, by 64ths of a turn from the right; null = it is round. */
        float[] form;

        /** At this height above the floor and this far around (0 to 1), this hard (above 1 = around the arena), this fast (blocks a tick). */
        Hit(double radius, int cols, double around, double height, double hardness, double speed) {
            hard = (float) Math.min(1, hardness);
            double wrap = Math.max(0, Math.min(1, (hardness - 1) * 2)); // an enormous blow runs all the way around
            double high = Math.min(0.3 + 12.6 * Math.pow(hard, 1.15), radius * (0.25 + 0.55 * hard)), far = high + (Math.PI * radius - high) * wrap;
            reach = (float) far;
            slows = (float) Math.max(2, Math.min(9 + 5 * wrap, far / Math.max(0.01, speed))); // off at the speed of the blow, two thirds of the way by then
            life = (int) Math.round(12 + slows * 3 + 22 * hard);
            row = (int) Math.floor((Math.min(height, OVER - 8) + UNDER) * FINE);
            up = row / (float) FINE - UNDER;
            double bad = Math.max(0, Math.min(1, (hardness - 1.5) * 2));
            climb = (float) (Math.min(OVER - 3, radius * 1.9) * (0.45 + 0.55 * bad));
            depth = (float) (0.8 * hard + 0.2 * bad); // the last, dark layers are for the very worst
            cover = (float) Math.min(1, bad * 1.25);
            arrives = wrap > 0 ? new float[cols / 2 + 1] : null;
            if (arrives != null) for (int i = 0; i < arrives.length; i++) arrives[i] = (float) (-slows * Math.log(1 - Math.min(0.96, (Math.sqrt(i * i / (double) (FINE * FINE) + 36) - 6) / (far * 1.06))));
            col = Math.floorMod((int) Math.floor(around * cols), cols);
        }
    }

    private static final int RINGS = 4;

    /** How far out this place is for a hit that is not round: close to it the ripple has the shape of what hit, further out it is a circle. */
    private static float formed(Hit h, float u, float v, float d) {
        float a = Math.abs(u) + Math.abs(v);
        if (a < 1e-4f) return d;
        float turn = v / a; // the quarter turns of a diamond: near enough to an angle, and cheap
        turn = u >= 0 ? (v >= 0 ? turn : 4 + turn) : 2 - turn;
        float at = turn * 16;
        int i = (int) at;
        at -= i;
        float f = h.form[i & 63] * (1 - at) + h.form[i + 1 & 63] * at;
        return d * (1 + f * (float) Math.exp(-d * d / (0.3f * h.reach * h.reach + 1)));
    }

    /** One hit in this picture: what is the same for all its pixels. */
    private static final class Now {
        Hit h;
        float left, power, light;
        /** How far the front and the ripples behind it have come, and how bright they are. */
        final float[] ring = new float[RINGS], bright = new float[RINGS];
        int rows, wide;
        /** A bad one: how high its front and its ripples stand by now, this many pixels around; and from where up it still is. */
        float[][] rise;
        float floor;
        /** The others: how far they are drawn out upwards by now. */
        float pull;

        /** This much is left at this height: the power goes up and leaves nothing below. */
        float above(float v) { return rise != null ? smooth((v + h.up - floor) / 7) : smooth((v - floor) / (1 + 0.4f * h.reach)); }

        /** How deep this place is inside its front (0) or one of its ripples. */
        float deep(int k, int dx, float v, float d) { return rise == null ? ring[k] - d : rise[k][Math.abs(dx)] - Math.max(0, v + h.up); }
    }

    /** One row's sums, for every pixel. */
    private static final class Sums {
        final float[] weight, tone, thick, light, alive, second, cover;
        /** How deep inside the common outline, and inside the common outline of each ripple. */
        final float[][] deep = new float[RINGS][], bright = new float[RINGS][];
        final byte[] many;

        Sums(int cols) {
            weight = new float[cols];
            tone = new float[cols];
            thick = new float[cols];
            light = new float[cols];
            alive = new float[cols];
            second = new float[cols];
            cover = new float[cols];
            many = new byte[cols];
            for (int k = 0; k < RINGS; k++) {
                deep[k] = new float[cols];
                bright[k] = new float[cols];
            }
        }

        void clear() {
            for (float[] f : new float[][]{weight, tone, thick, light, alive, second, cover}) java.util.Arrays.fill(f, 0);
            for (int k = 0; k < RINGS; k++) {
                java.util.Arrays.fill(deep[k], -1000);
                java.util.Arrays.fill(bright[k], 0);
            }
            java.util.Arrays.fill(many, (byte) 0);
        }
    }

    final int cols, rows;
    /** The pixels, bottom row first, as the game wants them (alpha, blue, green, red). */
    final int[] pixels;
    private final ThreadLocal<Sums> sums;
    /** Not colours but what they are made of goes into the pixels, for {@link ShieldSkin}: how much there is of it, how deep, how pale, how alive (a byte each). */
    boolean raw;
    /** What there is to see: rows, and columns by eights. */
    int low, top, first, last;

    ShieldWaves(double radius) {
        cols = (int) Math.round(Math.PI * 2 * radius * FINE / 8) * 8;
        rows = (UNDER + OVER) * FINE;
        pixels = new int[cols * rows];
        sums = ThreadLocal.withInitial(() -> new Sums(cols));
    }

    /** How far a ripple is that set off this many ticks ago: at full speed first, then slower and slower. */
    private static double front(Hit h, double t, double reach) { return t <= 0 ? 0 : reach * (1 - Math.exp(-t / h.slows)); }

    /** The surface with these hits, each at its age. Rows from low to top are new, everything outside is empty. */
    void paint(Hit[] hits, int[] ages) {
        int before = low, until = top;
        Now[] now = new Now[hits.length];
        int lo = rows, hi = 0, a = cols, b = 0;
        for (int i = 0; i < hits.length; i++) {
            Hit h = hits[i];
            Now n = now[i] = new Now();
            int t = ages[i] + 1, waves = Math.min(RINGS - 1, (int) Math.floor(h.hard * 3.5));
            double calm = h.slows * 1.5;
            n.h = h;
            n.left = (float) (1 - Math.max(0, Math.min(1, (t - calm) / (h.life - calm)))); // the blow is used up: quickly at first, then a last flicker
            n.power = n.left * n.left;
            n.light = Math.min(1, 0.4f + 2.5f * h.hard); // a light one stays light
            n.ring[0] = (float) front(h, t, h.reach);
            n.bright[0] = t < h.slows * 3 ? 1 : 0;
            for (int k = 1; k <= waves; k++) {
                n.ring[k] = (float) front(h, t - k * (2 + h.slows * 0.6), h.reach * (1 - 0.2 * k)); // each ripple gets less far
                n.bright[k] = n.ring[k] > 0 ? 1.25f - 0.25f * k : 0;
            }
            for (int k = 0; k < RINGS; k++) n.bright[k] = n.bright[k] * n.left > 0.15f ? n.bright[k] * (0.4f + 0.6f * n.left) * n.light : 0;
            float out = n.ring[0] + (hits.length > 1 ? PULL : 0);
            int wide = (int) Math.ceil(out * FINE) + 1;
            n.pull = 1.1f * h.hard * smooth(t / (0.7f * h.life));
            float leaves = (t - 0.4f * h.life) / (0.6f * h.life);
            n.floor = leaves <= 0 ? -1000 : h.reach * (-1.4f + (2.2f + n.pull) * leaves) - 1;
            n.rows = (int) (wide * (1 + n.pull)) + 1;
            if (h.arrives != null) {
                n.rise = new float[RINGS][h.arrives.length];
                for (int k = 0; k < RINGS; k++) for (int x = 0; x < h.arrives.length; x++) {
                    double since = t - k * (2 + h.slows * 0.6) - h.arrives[x];
                    float up = since <= 0 ? -1000 : (float) (h.climb * (1 - 0.2 * k) * (1 - Math.exp(-since / 11)));
                    float u = x / (float) FINE, first = Math.min(n.ring[k], h.up + 4), dome = first * first - u * u; // it starts as a drop where it was hit
                    n.rise[k][x] = k == 0 && dome > 0 ? join(up, h.up + (float) Math.sqrt(dome)) : up;
                    if (k == 0 && n.rise[k][x] > 0) n.wide = x;
                }
                java.util.Arrays.fill(n.bright, 0); // a rising glow without lines
                float gone = (t - 0.4f * h.life) / (0.6f * h.life);
                n.floor = gone <= 0 ? -100 : -3 + (h.climb + 3) * gone; // its power goes up and leaves nothing below
                n.rows = (int) Math.ceil((h.climb + PULL + UNDER) * FINE) + 1;
                wide = cols;
            }
            lo = Math.min(lo, Math.max(0, h.row - n.rows));
            hi = Math.max(hi, Math.min(rows, h.row + n.rows + 1));
            if (h.col - wide < 0 || h.col + wide >= cols) {
                a = 0;
                b = cols;
            } else {
                a = Math.min(a, h.col - wide);
                b = Math.max(b, h.col + wide + 1);
            }
        }
        low = lo = Math.min(lo, hi);
        top = hi;
        first = a / 8 * 8;
        last = Math.min(cols, (b + 7) / 8 * 8);
        int from = Math.min(lo, before == until ? lo : before), to = Math.max(hi, until);
        IntStream.range(from, to).parallel().forEach(y -> row(y, now));
    }

    private void row(int y, Now[] now) {
        int base = y * cols;
        java.util.Arrays.fill(pixels, base, base + cols, 0);
        Sums s = null;
        boolean alone = now.length == 1;
        for (Now n : now) {
            Hit h = n.h;
            int dy = y - h.row;
            if (Math.abs(dy) > n.rows) continue;
            if (s == null) (s = sums.get()).clear();
            float v = dy / (float) FINE, there = n.above(v);
            if (n.rise == null && v > 0) v /= 1 + n.pull;
            float v2 = v * v, out = n.ring[0] + (alone ? 0 : PULL), room = out * out - v2;
            if (room <= 0 && n.rise == null) continue;
            int wide = n.rise != null ? n.wide : Math.min((int) (Math.sqrt(room) * FINE), cols / 2);
            float per = 1 / h.reach, body = 0.45f + 0.35f * h.hard, fade = 0.6f + 0.4f * n.left, stays = 0.15f + 0.85f * n.left;
            for (int dx = Math.max(-wide, 1 - cols / 2); dx <= wide; dx++) { // the column right opposite once, not never (a gap one pixel wide)
                int x = h.col + dx;
                if (x < 0) x += cols;
                else if (x >= cols) x -= cols;
                float u = dx / (float) FINE, d = (float) Math.sqrt(u * u + v2);
                if (h.form != null) d = formed(h, u, v, d);
                float in = n.deep(0, dx, v, d), q;
                if (n.rise == null) q = Math.min(1.1f, d * per);
                else {
                    float high = Math.max(0, v + h.up) / h.climb, side = 0.45f * Math.abs(u) * per;
                    q = Math.min(1.1f, (float) Math.sqrt(high * high + side * side));
                    if (in < -PULL) continue;
                }
                for (int k = 0; k < RINGS; k++) if (k == 0 || n.ring[k] > 0) s.deep[k][x] = join(s.deep[k][x], n.deep(k, dx, v, d));
                float t = (1 - q * 0.75f) * body, w = t * stays * smooth((in + PULL) / (2 * PULL)); // its colours thin out past its own edge
                w *= there;
                w = w * w * w + 1e-7f;
                // the further in, the harder it was hit there and the deeper the layer: white outside, through the rainbow towards pink
                float run = (h.depth * Math.max(0, Math.min(1, 1.12f - q))) * fade;
                s.weight[x] += w;
                s.tone[x] += w * run;
                s.thick[x] += w * t;
                s.light[x] += w * n.light;
                for (int k = 0; k < RINGS; k++) s.bright[k][x] += w * n.bright[k];
                float alive = n.power * (1.75f - 0.75f * q) * Math.max(0, Math.min(1, 1 + in / 0.7f)) * there; // it fizzles out pixel by pixel, from below and the edge first
                if (n.rise != null) alive = Math.min(1, n.left * 1.6f) * there * Math.max(0, Math.min(1, 1 + in / 0.7f)) * 1.02f; // from below
                s.cover[x] = Math.max(s.cover[x], h.cover * smooth(in / 3) * Math.min(1, n.left * 1.5f));
                if (alive > s.alive[x]) {
                    s.second[x] = s.alive[x];
                    s.alive[x] = alive;
                } else s.second[x] = Math.max(s.second[x], alive);
                s.many[x]++;
            }
        }
        if (s == null) return;
        float[] swell = null, line = null;
        if (!alone) for (Now n : now) { // the front of one that is inside another
            Hit h = n.h;
            int dy = y - h.row;
            if (Math.abs(dy) > n.rows || n.bright[0] <= 0 || n.rise != null) continue;
            float v = dy / (float) FINE, there = n.above(v);
            if (v > 0) v /= 1 + n.pull;
            float v2 = v * v, out = n.ring[0], room = out * out - v2, inner = Math.max(0, out - 1.6f), hole2 = inner * inner - v2;
            if (room <= 0) continue;
            if (swell == null) {
                swell = new float[cols];
                line = new float[cols];
            }
            int wide = Math.min((int) (Math.sqrt(room) * FINE), cols / 2), hole = hole2 <= 0 ? 0 : (int) (Math.sqrt(hole2) * FINE);
            for (int dx = Math.max(-wide, 1 - cols / 2); dx <= wide; dx++) { // the column right opposite once, not never (a gap one pixel wide)
                if (dx == -hole + 1 && hole > 1) dx = hole;
                int x = h.col + dx;
                if (x < 0) x += cols;
                else if (x >= cols) x -= cols;
                if (s.many[x] < 2) continue;
                float u = dx / (float) FINE, d = (float) Math.sqrt(u * u + v2);
                if (h.form != null) d = formed(h, u, v, d);
                float in = out - d, q = d / h.reach;
                float mine = n.power * (1.75f - 0.75f * q) * Math.max(0, Math.min(1, 1 + in / 0.7f)) * there, other = Math.min(1, mine >= s.alive[x] ? s.second[x] : s.alive[x]);
                float within = Math.min(1, (s.deep[0][x] - in - 2) / 5);
                if (within <= 0) continue;
                float bump = smooth(1 - Math.abs(in - 0.8f) / 0.8f);
                swell[x] = Math.max(swell[x], bump * within * other * n.bright[0]);
                if (raw ? in < 1.6f : in < 0.3f) line[x] = Math.max(line[x], (1 - other) * (1 - other) * n.bright[0] * (raw ? crest(in - 0.5f, 1.1f) : 1)); // the older one is nearly gone there: its own edge again
            }
        }
        for (int x = 0; x < cols; x++) {
            float w = s.weight[x], in = s.deep[0][x];
            if (w <= 0 || in < 0) continue;
            float own = noise(x, y);
            if (own > s.alive[x] && !raw) continue;
            float t = s.thick[x] / w, high = in < 0.3f ? s.bright[0][x] / w : 0;
            for (int k = 1; k < RINGS; k++) if (Math.abs(s.deep[k][x]) < 0.14f) high = Math.max(high, s.bright[k][x] / w);
            if (raw) { // soft crests of a wave, no lines
                high = s.bright[0][x] / w * crest(in - 0.5f, 1.1f);
                for (int k = 1; k < RINGS; k++) high = Math.max(high, 0.8f * s.bright[k][x] / w * crest(s.deep[k][x], 0.9f));
            }
            float lift = swell == null ? 0 : swell[x];
            if (line != null) high = Math.max(high, line[x]);
            t *= 0.85f; // one soft glow, no bands and no lines across it
            int alpha = t < own * 0.3f ? 0 : 40 + (int) (35 * Math.min(3, t * 4.5f)); // thins out towards the edge
            float pale = 0.06f;
            if (alpha > 0) alpha = (int) Math.max(30, alpha * s.light[x] / w);
            if (high > 0.05f) {
                pale = raw ? pale + 0.36f * high : 0.5f;
                alpha = raw ? alpha + (int) (Math.max(0, 150 - alpha) * high) : Math.max(alpha, (int) (195 * high));
            }
            if (lift > 0.02f) {
                pale = Math.max(pale, pale + 0.3f * lift * (1 - pale));
                alpha = Math.max(alpha, (int) (alpha + 30 * lift));
            }
            if (s.cover[x] > 0) alpha = (int) (alpha + (255 - alpha) * s.cover[x]); // the worst: nothing to be seen through it
            if (alpha <= 0) continue;
            float depth = Math.max(0, Math.min(1, s.tone[x] / w));
            pale *= 1 - 0.65f * depth;
            if (raw) {
                pixels[base + x] = Math.min(255, alpha) << 24 | (int) (depth * 255) << 16 | (int) (Math.min(1, pale) * 255) << 8 | (int) (Math.max(0, Math.min(1, s.alive[x])) * 255);
                continue;
            }
            float at = depth * (LAYERS.length - 1);
            int i = Math.min(LAYERS.length - 2, (int) at), one = LAYERS[i], two = LAYERS[i + 1];
            at -= i;
            float r = (one >> 16 & 255) * (1 - at) + (two >> 16 & 255) * at, g = (one >> 8 & 255) * (1 - at) + (two >> 8 & 255) * at, l = (one & 255) * (1 - at) + (two & 255) * at;
            pixels[base + x] = Math.min(255, alpha) << 24 | (int) (l + (255 - l) * pale) << 16 | (int) (g + (255 - g) * pale) << 8 | (int) (r + (255 - r) * pale);
        }
    }

    private static float crest(float off, float wide) { return smooth(1 - Math.abs(off) / wide); }

    /** This pixel's own luck, 0 to 1. */
    private static float noise(int x, int y) {
        int n = x * 374761393 + y * 668265263;
        n = (n ^ n >>> 13) * 1274126177;
        return ((n ^ n >>> 16) & 0xffff) / 65536f;
    }
}
