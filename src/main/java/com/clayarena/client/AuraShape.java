package com.clayarena.client;

/**
 * The shape of the aura around a soldier (the stored power should look like the aura in Hunter x Hunter, and rise
 * higher the more there is): one smooth envelope that hugs the body, swells run up along it, and above the head it ends in
 * flames. Only numbers in here, no game: x is sideways and y up from the feet, seen from the front.
 */
public final class AuraShape {
    /** From the body outwards: inside, the glow, the bright edge, and where it fades to nothing. */
    public static final int RINGS = 4;
    private static final float[] ALPHA = {0.08f, 0.36f, 0.85f, 0}, WHITE = {0, 0, 0.45f, 0};

    public final int points;
    /** [ring][point], from the right foot over the head to the left foot. White: how far the colour goes to white. */
    public final float[][] x, y, alpha;

    public AuraShape(int points) {
        this.points = points;
        x = new float[RINGS][points];
        y = new float[RINGS][points];
        alpha = new float[RINGS][points];
    }

    public static float white(int ring) { return WHITE[ring]; }

    /** Each level's whole aura is this many times as high as the one below (it must look like a multiple of it). */
    private static final double TIMES = 1.65, FIRST = 1.3;
    /** The levels' colours: 100, 1,000, 10,000, 100,000, a million, and far beyond. No red or blue, those are the teams. */
    private static final int[] COLORS = {0xFFFFFF, 0x6CF08A, 0xFFD23C, 0xFF7A28, 0xA850FF, 0xFF58D8};

    /** 1 at 100 power, 2 at 1,000 ... 5 at a million, with everything between, and one more for every ten times as much: no end. */
    public static double level(double power) {
        if (!(power >= 1)) return 0;
        double l = Math.log10(power);
        return l <= 2 ? l / 2 : l - 1;
    }

    /** How far it rises above the head, in body heights: 0.3, 1.1, 2.5, 4.8 and 8.6 on the levels 1 to 5, then 2.2 more with every level, without an end. */
    public static double rise(double level) { return Math.max(0.06, FIRST * Math.pow(TIMES, Math.min(5, level) - 1) - 1 + 2.2 * Math.max(0, level - 5)); }

    /** How far it stands off the body, in body heights: skin-tight with few likes, pushed away with more, but only to an extent. */
    public static double off(double level) { return 0.025 + 0.15 * (1 - Math.exp(-0.32 * Math.max(0, level))); }

    /** How strong it is: hardly there with little power. */
    public static double strength(double level) { return Math.min(1, 0.16 + 0.17 * Math.max(0, level)); }

    /** So high it may be at most without covering the picture (room, in body heights): it gets there slower and slower, more is still higher. */
    public static double fit(double rise, double room) { return rise / Math.sqrt(1 + rise * rise / (room * room)); }

    /** The colour of this much power: never a jump, it runs from one level's colour into the next. */
    public static int color(double level) {
        double l = Math.min(COLORS.length - 1.001, Math.max(0, level - 1));
        return mix(COLORS[(int) l], COLORS[(int) l + 1], l - (int) l);
    }

    /** How much of the level's colour there is at this height (in body heights) over a viewer's own colour: none at the body, all in the flames. */
    public static double tip(double y) {
        double k = Math.min(1, Math.max(0, (y - 0.6) / 0.7));
        return k * k * (3 - 2 * k);
    }

    /** Somebody with a colour of their own keeps it around the body, and the flames above run into the level's; everybody else has the level's all over. */
    public static int paint(int own, int level, double y, int ring) {
        return mix((own & 0xFFFFFF) == 0xFFFFFF ? level : mix(own, level, tip(y)), 0xFFFFFF, WHITE[ring]);
    }

    public static int mix(int a, int b, double t) {
        int o = 0;
        for (int s = 0; s <= 16; s += 8) o |= (int) ((a >> s & 255) + ((b >> s & 255) - (a >> s & 255)) * t) << s;
        return o;
    }

    /** Where the hips of a seated soldier are, in body heights over its (hidden) feet: its aura starts there. */
    public static final double SEAT = 0.375;

    /**
     * The calm aura and the flare are one shape in two states: flare 0 is the calm one, up to 1 it turns into the
     * roaring flame of somebody powering up in Dragon Ball: sharp tongues that shoot up the sides, higher, wider and quicker.
     * h: the drawn body's height; rise and off: see above, in body heights; low: 0 standing, SEAT sitting; time in seconds;
     * seed: no two soldiers flicker alike.
     */
    public void fill(double h, double rise, double off, double flare, double low, double time, double seed) {
        double t = time + seed * 17.3, f = Math.min(1, Math.max(0, flare));
        double up = rise + f * (0.75 + 0.45 * rise) * (1 + 0.1 * Math.sin(t * 23) + 0.06 * Math.sin(t * 37 + seed));
        for (int i = 0; i < points; i++) {
            // up the right side, over the head, down the left side; u: 1 at the right, -1 at the left
            double k = i / (double) (points - 1), arc = Math.PI * Math.min(1, Math.max(0, (k - 0.27) / 0.46));
            double u = Math.cos(arc), round = Math.sin(arc), foot = Math.min(1, Math.min(k, 1 - k) / 0.27), body = 0.84 * foot + 0.16 * round, by = low + (1 - low) * body;
            // swells that start at the feet and run up both sides
            double run = -by * 7 + t * 5 + (u > 0 ? 0 : 1.7), swell = 0.5 + 0.32 * Math.sin(run) + 0.18 * Math.sin(run * 1.9 + seed);
            // the flare's tongues: each grows slowly outwards and up, then ends in a sharp tip
            double saw = by * 1.9 - t * 2.6 + (u > 0 ? 0 : 0.45) + seed;
            saw -= Math.floor(saw);
            double spike = f * Math.pow(saw < 0.6 ? saw / 0.6 : (1 - saw) / 0.4, 1.3);
            // flames above the head: tongues of different heights that wander, the middle ones highest
            double wave = 0.76 + 0.17 * Math.sin(u * 6.5 + t * (2.6 + 5 * f) + seed) + 0.08 * Math.sin(u * 10 - t * (4.7 + 8 * f) + seed * 2);
            double teeth = Math.abs(Math.sin(u * 5.2 + 0.5 * Math.sin(t * 7 + seed) + seed));
            double tongue = Math.pow(round, 1.5 / (1 + 0.2 * Math.min(4, up))) * (wave * (1 - f) + f * (0.45 + 0.6 * Math.pow(teeth, 1.4)) * (0.85 + 0.15 * wave));
            double hug = off * (0.55 + 0.6 * swell * (1 - f) + 0.5 * f) * (0.45 + 0.55 * Math.min(1, foot * 1.6)) + f * 0.07 * Math.sin(Math.PI * Math.min(1, 0.12 + 0.6 * foot)) + spike * (0.05 + 0.4 * off) * (0.4 + 0.6 * foot);
            double lean = 0.07 * Math.sin(t * 2.1 + seed + tongue * 2) * Math.min(2, up) * tongue * (1 - 0.6 * f); // the tips sway
            // hardly there on the lower legs, more from the hips on
            double legs = low > 0 ? 0.3 + 0.7 * Math.min(1, body * 2.5) : 0.1 + 0.9 * smooth(by / 0.5);
            legs += (1 - legs) * 0.45 * f;
            double soft = Math.min(1, 0.05 + off * 0.6); // the glow outside of the edge
            for (int r = 0; r < RINGS; r++) {
                double out = r == 0 ? 0 : r == 1 ? 0.6 : r == 2 ? 1 : 1, high = r == 0 ? 0 : r == 1 ? 0.62 : r == 2 ? 0.92 : 1.08, more = r == 3 ? soft * 0.6 : 0;
                double top = up * tongue * high;
                x[r][i] = (float) (h * (u * (0.2 + hug * out + more) * (1 - 0.35 * Math.min(1, top)) + lean * high));
                y[r][i] = (float) (h * (by + round * (hug * out + more) + top + spike * 0.13 * Math.min(1, foot * 3) * out + (r == 0 ? 0.01 : 0)));
                alpha[r][i] = (float) (ALPHA[r] * (1 + 0.5 * f * (r < 2 ? 1 : 0)) * (1 - 0.55 * Math.min(1, top / 4)) * legs * (0.8 + 0.2 * swell));
            }
        }
    }

    private static double smooth(double k) {
        k = Math.min(1, Math.max(0, k));
        return k * k * (3 - 2 * k);
    }

    /**
     * From far away nobody can see an outline: a tall, soft column instead, for the few with very much power (to be
     * seen in the crowd from far away). Same rings, but it stands on the ground: the bright line is its middle.
     */
    public void column(double wide, double high, double time, double seed) {
        double t = time + seed * 17.3;
        for (int i = 0; i < points; i++) {
            double k = i / (double) (points - 1), w = wide * (0.35 + 0.65 * Math.sin(Math.PI * Math.min(1, 0.25 + 0.75 * k))) * (1 - 0.75 * k * k) * (1 + 0.16 * Math.sin(k * 11 - t * 5 + seed));
            double mid = wide * 0.25 * k * Math.sin(k * 5 - t * 2.6 + seed), a = (1 - k) * Math.min(1, 0.6 + 4 * k);
            double[] at = {1, 0.4, -0.4, -1};
            for (int r = 0; r < RINGS; r++) {
                x[r][i] = (float) (mid + w * at[r]);
                y[r][i] = (float) (high * k);
                alpha[r][i] = (float) (r == 0 || r == 3 ? 0 : Math.min(1, 1.15 * a));
            }
        }
    }
}
