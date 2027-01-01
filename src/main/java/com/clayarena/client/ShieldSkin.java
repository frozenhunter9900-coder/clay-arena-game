package com.clayarena.client;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.stream.IntStream;

/**
 * The shield as one surface that remembers. Nothing lies on top of
 * anything else: ripples ({@link ShieldWaves}) and the shapes of what hit ({@link MarkShape}) all feed the same glow, and there is
 * one colour for it, by how deep it is there. The shape opens up behind the front of its own ripple, the ripple leaves a thin
 * film that draws back into the shape, the shape rises a little, softens and wears away from its edge. A new ripple washes along
 * what is still there. Only numbers in here, no game.
 */
final class ShieldSkin {
    /** Pixels of the picture to a cell of the glow. */
    static final int CELL = 2;
    private static final float PER = ShieldWaves.FINE / (float) CELL;
    /** A piece of the picture that is drawn or not: so many pixels wide and high. */
    static final int WIDE = ShieldWaves.FINE / 2, TALL = ShieldWaves.FINE * 2;

    final ShieldWaves waves;
    /** The picture, as the game wants it. */
    final int[] pixels;
    /** Its rows with something in them, and which pieces of it. */
    int low, top;
    final boolean[] piece;
    final int across;
    private final int w, h;
    private float[] glow, next;
    /** How strong the ripples are, for each cell. */
    private final float[] wash;
    private final boolean[] busy;
    /** So much of the glow wears away each tick. */
    private float wear = 1 / 140f;
    private final List<Stamp> stamps = new ArrayList<>();

    /** A shape that is opening up. */
    private static final class Stamp {
        MarkShape shape;
        double x, y;
        float speed;
        int age, x0, y0, wide, high;
        float[] goal;
    }

    ShieldSkin(double radius) {
        waves = new ShieldWaves(radius);
        waves.raw = true;
        pixels = new int[waves.pixels.length];
        w = waves.cols / CELL;
        h = waves.rows / CELL;
        glow = new float[w * h];
        next = new float[w * h];
        wash = new float[w * h];
        busy = new boolean[h];
        across = waves.cols / WIDE;
        piece = new boolean[across * (waves.rows / TALL)];
    }

    /** What hit it here (columns and rows of the picture) has this shape; it opens as fast as the ripple runs, in blocks a tick. */
    void stamp(MarkShape shape, int col, double up, double speed, double seconds) {
        Stamp s = new Stamp();
        s.shape = shape;
        s.x = col / (double) ShieldWaves.FINE;
        s.y = up + ShieldWaves.UNDER;
        s.speed = (float) Math.max(0.35, Math.min(3, speed));
        wear = (float) (1 / (20 * Math.max(0.5, seconds)));
        stamps.add(s);
    }

    /** Something is still to be seen, or about to be. */
    boolean alive() { return top > low || !stamps.isEmpty(); }

    private static float smooth(float k) {
        k = Math.max(0, Math.min(1, k));
        return k * k * (3 - 2 * k);
    }

    /** Two glows in one place: the deeper one, a little deeper still. However many come together, it never runs full. */
    private static float both(float a, float b) {
        float most = Math.max(a, b), least = Math.min(a, b);
        return most + 0.3f * least * (1 - most);
    }

    /** The next picture: these ripples at these ages, so many ticks after the last one. */
    void paint(ShieldWaves.Hit[] hits, int[] ages, int ticks) {
        waves.paint(hits, ages);
        IntStream.range(0, h).parallel().forEach(this::wash);
        for (int i = 0; i < ticks; i++) step(i == 0);
        int before = low, until = top;
        int a = waves.top > waves.low ? waves.low : waves.rows, b = waves.top > waves.low ? waves.top : 0;
        for (int y = 0; y < h; y++) if (busy[y]) {
            a = Math.min(a, Math.max(0, (y - 1) * CELL));
            b = Math.max(b, Math.min(waves.rows, (y + 2) * CELL));
        }
        low = Math.min(a, b);
        top = b;
        Arrays.fill(piece, false);
        int from = until > before ? Math.min(low, before) : low, to = Math.max(top, until);
        IntStream.range(from / TALL, (to + TALL - 1) / TALL).parallel().forEach(t -> {
            for (int y = t * TALL; y < Math.min(waves.rows, (t + 1) * TALL); y++) row(y, t * across);
        });
    }

    private void wash(int y) {
        int py = y * CELL, base = y * w, line = py * waves.cols;
        if (py + 1 < waves.low || py >= waves.top) {
            Arrays.fill(wash, base, base + w, 0);
            return;
        }
        for (int x = 0; x < w; x++) {
            int p = waves.pixels[line + x * CELL];
            wash[base + x] = p == 0 ? 0 : (p >>> 24) / 255f * Math.min(1, (p & 255) / 160f) * (0.4f + 0.6f * (p >> 16 & 255) / 255f);
        }
    }

    private void step(boolean first) {
        for (Stamp s : stamps) open(s);
        stamps.removeIf(s -> s.goal != null && s.age > 24);
        IntStream.range(0, h).parallel().forEach(y -> {
            boolean near = false;
            for (int k = Math.max(0, y - 3); k <= Math.min(h - 1, y + 3) && !near; k++) near = busy[k];
            int py = y * CELL, base = y * w;
            boolean wet = py + 1 >= waves.low && py < waves.top;
            if (!near && !wet) {
                Arrays.fill(next, base, base + w, 0);
                return;
            }
            int up = Math.min(h - 1, y + 1) * w, down = Math.max(0, y - 1) * w;
            for (int x = 0; x < w; x++) {
                int l = x == 0 ? w - 1 : x - 1, r = x == w - 1 ? 0 : x + 1;
                float was = glow[base + x], here = wash[base + x], v;
                float gx = wash[base + r] - wash[base + l], gy = wash[up + x] - wash[down + x];
                if (was == 0 && glow[base + l] == 0 && glow[base + r] == 0 && glow[up + x] == 0 && glow[down + x] == 0) {
                    if (here == 0) {
                        next[base + x] = 0;
                        continue;
                    }
                    v = 0;
                }
                else { // it is carried: a passing front washes it outwards, and what glows strongly rises
                    float sx = Math.max(-1.4f, Math.min(1.4f, gx * 9)), sy = Math.max(-1.4f, Math.min(1.4f, gy * 9)) - 0.28f * was * was;
                    v = at(x + sx, y + sy);
                    float soft = (glow[base + l] + glow[base + r] + glow[up + x] + glow[down + x]) * 0.25f;
                    v += (soft - v) * 0.018f;
                }
                v -= wear * (0.35f + 0.45f * Math.min(1, v * 1.5f));
                if (here > 0.02f) v = Math.max(v, Math.min(was + 0.05f, here * 0.42f)); // what the ripple leaves behind
                next[base + x] = v < 0.004f ? 0 : v;
            }
        });
        float[] t = glow;
        glow = next;
        next = t;
        IntStream.range(0, h).parallel().forEach(y -> {
            boolean any = false;
            for (int x = y * w; x < (y + 1) * w && !any; x++) any = glow[x] > 0;
            busy[y] = any;
        });
    }

    private float at(float x, float y) {
        int i = (int) Math.floor(x), j = (int) Math.floor(y);
        x -= i;
        y -= j;
        int k = i + 1;
        i = i < 0 ? i + w : i >= w ? i - w : i;
        k = k < 0 ? k + w : k >= w ? k - w : k;
        int a = Math.max(0, Math.min(h - 1, j)) * w, b = Math.max(0, Math.min(h - 1, j + 1)) * w;
        return (glow[a + i] * (1 - x) + glow[a + k] * x) * (1 - y) + (glow[b + i] * (1 - x) + glow[b + k] * x) * y;
    }

    /** The shape comes out from the middle, behind the front of the ripple, and joins what already glows there. */
    private void open(Stamp s) {
        if (s.goal == null) {
            MarkShape m = s.shape;
            s.x0 = (int) Math.floor((s.x + m.left) * PER) - 1;
            s.y0 = (int) Math.floor((s.y + m.low) * PER) - 1;
            s.wide = Math.min(w, (int) Math.ceil(m.wide * m.step * PER) + 3);
            s.high = (int) Math.ceil(m.high * m.step * PER) + 3;
            s.goal = new float[s.wide * s.high];
            for (int j = 0; j < s.high; j++) {
                int y = s.y0 + j;
                if (y < 0 || y >= h) continue;
                for (int i = 0; i < s.wide; i++) {
                    float v = m.at((s.x0 + i + 0.5) / PER - s.x, (y + 0.5) / PER - s.y);
                    if (v > 0) s.goal[j * s.wide + i] = both(v, glow[y * w + Math.floorMod(s.x0 + i, w)]);
                }
            }
            s.shape = null;
        }
        s.age++;
        float far = 0.5f + s.age * s.speed;
        for (int j = 0; j < s.high; j++) {
            int y = s.y0 + j;
            if (y < 0 || y >= h) continue;
            for (int i = 0; i < s.wide; i++) {
                float goal = s.goal[j * s.wide + i];
                if (goal == 0) continue;
                double dx = (s.x0 + i + 0.5) / PER - s.x, dy = (y + 0.5) / PER - s.y;
                float d = (float) Math.sqrt(dx * dx + dy * dy), since = (far - d) / s.speed;
                if (since <= 0 || since > 9) continue; // once it is there it is left to itself
                int k = y * w + Math.floorMod(s.x0 + i, w);
                if (goal > glow[k]) glow[k] += (goal - glow[k]) * 0.38f;
            }
            busy[y] = true;
        }
    }

    private void row(int y, int pieces) {
        int base = y * waves.cols;
        boolean wet = y >= waves.low && y < waves.top;
        float gy = (y + 0.5f) / CELL - 0.5f;
        int j = (int) Math.floor(gy), a = Math.max(0, Math.min(h - 1, j)) * w, b = Math.max(0, Math.min(h - 1, j + 1)) * w;
        gy -= j;
        boolean lit = busy[a / w] || busy[b / w];
        if (!wet && !lit) {
            Arrays.fill(pixels, base, base + waves.cols, 0);
            return;
        }
        for (int x = 0; x < waves.cols; x++) {
            int p = wet ? waves.pixels[base + x] : 0;
            float s = 0;
            if (lit) {
                int i = (x + 1 >> 1) - 1; // two pixels to a cell: a quarter or three quarters of the way to the next one
                float gx = (x & 1) == 0 ? 0.75f : 0.25f;
                int k = i + 1 >= w ? 0 : i + 1;
                if (i < 0) i = w - 1;
                float c0 = glow[a + i], c1 = glow[a + k], c2 = glow[b + i], c3 = glow[b + k];
                if (c0 + c1 + c2 + c3 > 0) s = (c0 * (1 - gx) + c1 * gx) * (1 - gy) + (c2 * (1 - gx) + c3 * gx) * gy;
            }
            if (p == 0 && s <= 0) {
                pixels[base + x] = 0;
                continue;
            }
            float alive = (p & 255) / 255f, thick = (p >>> 24) / 255f, deep = (p >> 16 & 255) / 255f, pale = (p >> 8 & 255) / 255f;
            float stays = Math.min(1, s * 9), own = luck(x, y);
            if (own > 1 - (1 - alive) * (1 - stays)) {
                pixels[base + x] = 0;
                continue;
            }
            float ripple = p == 0 ? 0 : thick * smooth(alive * 1.6f), stain = 0.62f * smooth(s * 2.6f) + 0.12f * s;
            float depth = both(deep * (0.35f + 0.65f * Math.min(1, alive * 1.5f)), s);
            float all = 1 - (1 - ripple) * (1 - stain * (1 - 0.35f * ripple));
            if (thick < 0.9f) all = Math.min(0.8f, all);
            // the pale lines of a ripple sink into what already glows there; the glow itself is pale only where it ends
            float edge = 0.4f * (1 - smooth(s * 5)), share = ripple / Math.max(1e-4f, ripple + stain);
            float white = pale * share * (1 - 0.6f * smooth(s * 2)) + edge * (1 - share);
            float at = Math.min(1, depth) * (ShieldWaves.LAYERS.length - 1);
            int i = Math.min(ShieldWaves.LAYERS.length - 2, (int) at), one = ShieldWaves.LAYERS[i], two = ShieldWaves.LAYERS[i + 1];
            at -= i;
            int c = (int) (all * 255) << 24;
            for (int k = 0; k <= 16; k += 8) {
                float v = (one >> k & 255) * (1 - at) + (two >> k & 255) * at;
                c |= (int) (v + (255 - v) * white) << 16 - k; // red and blue swapped
            }
            pixels[base + x] = c;
            piece[pieces + x / WIDE] = true;
        }
    }

    private static float luck(int x, int y) {
        int n = x * 374761393 + y * 668265263;
        n = (n ^ n >>> 13) * 1274126177;
        return ((n ^ n >>> 16) & 0xffff) / 65536f;
    }
}
