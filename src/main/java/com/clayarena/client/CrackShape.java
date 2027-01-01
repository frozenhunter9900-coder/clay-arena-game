package com.clayarena.client;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * One break in the ground or a wall (one block gets the base crack, the blocks around it only the lines that run
 * on from it). The lines walk over the surface itself, pixel by pixel: over a block's edge they enter the next block at the
 * same spot, also up a wall, over a step and around a corner. No game code in here, so that tools/CrackPic.java draws the same.
 *
 * The surface is made of half blocks (slabs and stairs), 8 x 8 pixels a side. A pixel is one number: see {@link #pack}.
 */
public final class CrackShape {
    /** Is this half block solid, for cracks? (x, y, z in half blocks) */
    public interface Solid { boolean at(int x, int y, int z); }
    /** Is there a line of another crack in this pixel already? */
    public interface Taken { boolean at(long pixel); }

    /** Pixels, when each breaks open (0 = at once, 1 = last) and how deep it is (1 = a hairline, 4 = the middle). */
    public final long[] pixels;
    public final float[] when;
    public final byte[] depth;

    /** Longest side of the numbers: x and z +-2 million half blocks, y -1024 to 1023. */
    public static long pack(int x, int y, int z, int side, int u, int v) {
        return (long) (x & 0x3FFFFF) << 42 | (long) (z & 0x3FFFFF) << 20 | (long) (y & 0x7FF) << 9 | (long) side << 6 | u << 3 | v;
    }
    public static int x(long p) { return (int) (p >> 42); }
    public static int z(long p) { return (int) (p << 22 >> 42); }
    public static int y(long p) { return (int) (p << 44 >> 53); }
    /** Axis * 2, + 1 when it looks the positive way. */
    public static int side(long p) { return (int) (p >> 6) & 7; }
    /** Pixel along the axis after the side's own (x, y, z, x, ...), and along the one after that. */
    public static int u(long p) { return (int) (p >> 3) & 7; }
    public static int v(long p) { return (int) p & 7; }

    /** A point on the surface that can be moved over its edges. */
    static final class Spot {
        final int[] cell = new int[3];
        final double[] at = new double[3], way = new double[3], main = new double[3];
        int axis, sign;

        Spot copy() {
            Spot s = new Spot();
            for (int i = 0; i < 3; i++) {
                s.cell[i] = cell[i];
                s.at[i] = at[i];
                s.way[i] = way[i];
                s.main[i] = main[i];
            }
            s.axis = axis;
            s.sign = sign;
            return s;
        }

        long pixel() {
            int u = (axis + 1) % 3, v = (axis + 2) % 3;
            return pack(cell[0], cell[1], cell[2], axis * 2 + (sign > 0 ? 1 : 0), px(at[u]), px(at[v]));
        }

        private static int px(double d) { return Math.max(0, Math.min(7, (int) Math.floor(d))); }

        /** Heads this many radians away from the main way, within the surface. */
        void turn(double angle) {
            int u = (axis + 1) % 3, v = (axis + 2) % 3;
            double c = Math.cos(angle), s = Math.sin(angle);
            way[u] = main[u] * c - main[v] * s;
            way[v] = main[u] * s + main[v] * c;
            way[axis] = 0;
        }

        /** One pixel on. */
        void step(Solid solid) {
            int u = (axis + 1) % 3, v = (axis + 2) % 3;
            double most = Math.max(Math.abs(way[u]), Math.abs(way[v]));
            if (most < 1e-9) return;
            at[u] += way[u] / most;
            at[v] += way[v] / most;
            fold(solid);
        }

        /** Beyond the edge of this side: on to the block next to it, up the one that stands there, or down around the corner. */
        void fold(Solid solid) {
            for (int tries = 0; tries < 4; tries++) {
                int e = -1;
                for (int i = 1; i < 3; i++) if (at[(axis + i) % 3] < 0 || at[(axis + i) % 3] >= 8) e = (axis + i) % 3;
                if (e < 0) return;
                int es = at[e] < 0 ? -1 : 1, a = axis, n = sign;
                double over = Math.max(0, es < 0 ? -at[e] : at[e] - 8);
                if (over < 1.01) over = Math.min(0.9999, over); // one step never skips a pixel
                cell[e] += es;
                cell[a] += n;
                boolean front = solid.at(cell[0], cell[1], cell[2]);
                cell[a] -= n;
                if (front) { // up along the block that stands there
                    cell[a] += n;
                    axis = e;
                    sign = -es;
                    at[a] = n > 0 ? over : 7.9999 - over;
                    bend(way, e, a, es * n);
                    bend(main, e, a, es * n);
                } else if (solid.at(cell[0], cell[1], cell[2])) at[e] = es > 0 ? over : 7.9999 - over;
                else { // around the corner
                    cell[e] -= es;
                    axis = e;
                    sign = es;
                    at[a] = n > 0 ? 7.9999 - over : over;
                    bend(way, e, a, -es * n);
                    bend(main, e, a, -es * n);
                }
            }
        }

        private static void bend(double[] d, int from, int to, int sign) {
            d[to] = d[from] * sign;
            d[from] = 0;
        }
    }

    private final Solid solid;
    private final Taken taken;
    private final Random r;
    private final int most;
    private final java.util.LinkedHashMap<Long, float[]> own = new java.util.LinkedHashMap<>();
    private double longest = 1;
    /** Lines that were there before this many pixels: only meeting those counts. */
    private int older = Integer.MAX_VALUE;

    /**
     * A break at this place of the surface (half block, side, pixel).
     *
     * @param hard  0 to 1: how many lines, how wide, how far
     * @param reach how far the longest lines run, in blocks
     * @param dx    the way the blow went, any length; what of it runs along the surface pulls the lines that way
     * @param most  pixels at most
     */
    public CrackShape(Solid solid, Taken taken, int x, int y, int z, int side, double u, double v, double hard, double reach, double dx, double dy, double dz, long seed, int most) {
        this.solid = solid;
        this.taken = taken;
        this.most = most;
        r = new Random(seed);
        Spot mid = new Spot();
        mid.cell[0] = x;
        mid.cell[1] = y;
        mid.cell[2] = z;
        mid.axis = side / 2;
        mid.sign = (side & 1) == 1 ? 1 : -1;
        int a = (mid.axis + 1) % 3, b = (mid.axis + 2) % 3;
        mid.at[a] = u;
        mid.at[b] = v;
        mid.fold(solid);
        double[] d = {dx, dy, dz};
        double all = Math.sqrt(dx * dx + dy * dy + dz * dz), lean = all < 1e-6 ? 0 : Math.hypot(d[a], d[b]) / all, to = Math.atan2(d[b], d[a]);
        double far = reach * 16;
        paint(mid, 0, 4);
        // the long lines, spread around but never evenly
        int n = 4 + (int) Math.round(3 * hard + r.nextDouble());
        double from = r.nextDouble() * Math.PI * 2;
        List<double[]> lines = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            double angle = from + (i + (r.nextDouble() - 0.5) * 0.7) * Math.PI * 2 / n;
            double len = far * (0.45 + 0.55 * r.nextDouble()) * (1 + 0.6 * lean * Math.cos(angle - to));
            lines.add(new double[]{angle, Math.max(9, len)});
        }
        lines.sort((p, q) -> Double.compare(q[1], p[1]));
        lines.get(0)[1] = Math.max(lines.get(0)[1], far);
        for (double[] l : lines) longest = Math.max(longest, l[1]);
        for (double[] l : lines) line(start(mid, l[0]), 0, l[1], 1, hard, 11, 0);
        // the hit block itself: short cracks between them, and bits that join them up like a web
        int small = 6 + (int) Math.round(6 * hard);
        for (int i = 0; i < small; i++) line(start(mid, r.nextDouble() * Math.PI * 2), 0, 5 + 5 * r.nextDouble(), 0.8, hard, 3, 2);
        int web = 8 + (int) Math.round(8 * hard);
        for (int i = 0; i < web; i++) {
            double angle = r.nextDouble() * Math.PI * 2, out = 2.5 + 5 * r.nextDouble();
            Spot s = start(mid, angle);
            for (int k = 0; k < out; k++) s.step(solid);
            Spot t = s.copy();
            double side1 = Math.PI / 2 + (r.nextDouble() - 0.5) * 0.7;
            spin(s, side1);
            spin(t, side1 + Math.PI);
            int before = older = own.size();
            boolean joins = own.containsKey(s.pixel());
            paint(s, out, 2);
            joins |= line(s, out, 5, 0.7, hard, 1, 2);
            joins |= line(t, out, 5, 0.7, hard, 1, 2);
            if (!joins) while (own.size() > before) own.pollLastEntry(); // a bit on its own belongs to no break
        }
        pixels = new long[own.size()];
        when = new float[own.size()];
        depth = new byte[own.size()];
        int i = 0;
        for (var e : own.entrySet()) {
            pixels[i] = e.getKey();
            when[i] = (float) Math.min(1, e.getValue()[0] / longest);
            depth[i++] = (byte) e.getValue()[1];
        }
    }

    private static Spot start(Spot mid, double angle) {
        Spot s = mid.copy();
        s.main[(s.axis + 1) % 3] = Math.cos(angle);
        s.main[(s.axis + 2) % 3] = Math.sin(angle);
        s.main[s.axis] = 0;
        s.turn(0);
        return s;
    }

    /** Its main way is another one from here on. */
    private static void spin(Spot s, double angle) {
        s.turn(angle);
        System.arraycopy(s.way, 0, s.main, 0, 3);
    }

    /** One line with its branches; true if it met another one. weight: 1 = from the middle, less for a branch; free: so many pixels it may run over others. */
    private boolean line(Spot s, double gone, double len, double weight, double hard, int free, int generation) {
        double off = (r.nextDouble() - 0.5) * 0.7;
        int kink = 3 + r.nextInt(5), next = 7 + r.nextInt(9);
        s.turn(off);
        boolean met = false;
        for (int i = 1; i <= len && own.size() < most; i++) {
            long before = s.pixel();
            s.step(solid);
            long p = s.pixel();
            boolean there = own.containsKey(p) || taken.at(p);
            met |= there && (!own.containsKey(p) || own.get(p)[2] < older);
            if (i > free && there) return true; // two lines meet and are one from here
            double left = weight * (1 - i / (len + 1));
            int deep = left > 0.72 ? 4 : left > 0.48 ? 3 : left > 0.24 ? 2 : 1;
            paint(s, gone + i, deep);
            // a slanting line would only touch at the corners: fill them in, a shade lighter
            if (deep > 1 && before >> 6 == p >> 6 && u(before) != u(p) && v(before) != v(p)) paint(before & ~7L | v(p), gone + i, deep - 1);
            if (deep == 4 && hard > 0.3 && generation == 0 && i < 5 + 14 * hard) { // wide near the middle
                Spot w = s.copy();
                spin(w, Math.PI / 2);
                w.step(solid);
                paint(w, gone + i, 3);
            }
            if (--kink <= 0) { // breaks go straight for a bit, then jump aside, and always come back to their way
                kink = 3 + r.nextInt(6);
                off = -off * 0.35 + (r.nextDouble() - 0.5) * 1.5;
                s.turn(off);
            }
            if (generation < 2 && --next <= 0 && len - i > 5) {
                next = 9 + r.nextInt(12) + 6 * generation;
                Spot b = s.copy();
                spin(b, (r.nextBoolean() ? 1 : -1) * (0.55 + 0.6 * r.nextDouble()));
                line(b, gone + i, (len - i) * (0.35 + 0.4 * r.nextDouble()), left * 0.75, hard, 2, generation + 1);
            }
        }
        return met;
    }

    private void paint(Spot s, double at, int deep) { paint(s.pixel(), at, deep); }

    private void paint(long p, double at, int deep) {
        float[] f = own.get(p);
        if (f == null) own.put(p, new float[]{(float) at, deep, own.size()});
        else {
            f[0] = Math.min(f[0], (float) at);
            f[1] = Math.max(f[1], deep);
        }
    }

    /** The pixel next to this one, over an edge too; axis and sign say which way within its own side. */
    public static long beside(Solid solid, long p, int axis, int sign) {
        Spot s = new Spot();
        s.cell[0] = x(p);
        s.cell[1] = y(p);
        s.cell[2] = z(p);
        s.axis = side(p) / 2;
        s.sign = (side(p) & 1) == 1 ? 1 : -1;
        s.at[(s.axis + 1) % 3] = u(p) + 0.5;
        s.at[(s.axis + 2) % 3] = v(p) + 0.5;
        s.at[axis] += sign;
        s.fold(solid);
        return s.pixel();
    }

    /** On blocks darker than this a dark line would not show: the line itself is light there. */
    public static final float BLACK = 0.19f;

    /** How strong a line of this depth is, 0 to 1. */
    public static float line(int depth) { return depth >= 4 ? 0.9f : depth == 3 ? 0.76f : depth == 2 ? 0.56f : 0.36f; }

    /** How bright the line is on a block this light (0 black to 1 white, below 0: glass, which cracks white). */
    public static float tone(float floor) { return floor < 0 ? 0.95f : floor < BLACK ? 0.42f : 0.03f; }

    /** How bright the broken edge beside it shines on a block this light. */
    public static float lip(int depth, float floor) { return floor < BLACK || depth < 2 ? 0 : (depth >= 3 ? 1 : 0.7f) * (floor < 0.35f ? 0.34f : 0.24f); }
}
