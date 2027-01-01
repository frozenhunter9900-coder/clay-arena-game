package com.clayarena;

import java.util.Locale;

/**
 * The dances of "!dance". All of them made for the arena, from everyday moves (disco, robot, twist, squat
 * kicks...), big enough to be read on a very small soldier; nothing comes from another mod or game. Plain Java, without
 * Minecraft, so they can be tried outside the game. Lengths in model pixels (a soldier is 32 high), angles in radians.
 */
public final class DanceMoves {
    private DanceMoves() {}

    /** In the order of their numbers: "!dance 1" is the first. */
    public static final String[] NAMES = {"disco", "robot", "twist", "kicks", "rock", "spin", "moonwalk", "noodle", "party", "flip"};

    /** Ticks in a beat (120 beats a minute). */
    public static final double BEAT = 10;

    /** Ticks it takes to go into a dance, and out of it again. */
    public static final double BLEND = 5;

    /** No dances: only the arms and the head move, so they go on a seat as well ("!clap", "!cheer"). */
    public static final int CLAP = 50, CHEER = 51;

    /** No dances either: shadow boxing for the figures in the stands. A bit of everything, then a blow from the left, the top, the right, the guard, a dodge to the left, the right, backwards. */
    public static final int SHADOW = 52;
    /** Ticks from one blow to the next: the guard is up at 0, the blow is struck in the middle. */
    public static final int SHADOW_BEAT = 18;
    private static final int[] MIX = {1, 4, 3, 5};

    /** (Model space: +x is the soldier's left, -z is ahead.) */
    private static void shadow(Pose p, int move, double t) {
        int beat = (int) (long) (t / SHADOW_BEAT);
        if (move == 0) move = MIX[beat % MIX.length];
        double at = t / SHADOW_BEAT - beat, out = smooth(clamp(1.5 * Math.sin(Math.PI * at), 0, 1));
        p.rArmFwd = p.lArmFwd = 1.2; // the guard
        p.rArmYaw = p.lArmYaw = 0.3;
        p.bend = 0.08;
        p.rLegFwd = -0.25;
        p.lLegFwd = 0.25;
        switch (move) {
            case 1, 3 -> { // one arm strikes across: from the left, as the other one would see it, is the right arm (Duel.Dir)
                boolean right = move == 1;
                double fwd = mix(1.2, 1.55, out), yaw = mix(0.3, 0, out), wide = 0.9 * Math.sin(2 * Math.PI * Math.min(0.5, at)) * (1 - out);
                if (right) { p.rArmFwd = fwd; p.rArmYaw = yaw; p.rArmOut = wide; }
                else { p.lArmFwd = fwd; p.lArmYaw = yaw; p.lArmOut = wide; }
                p.twist = (right ? -0.55 : 0.55) * out;
                p.headYaw = -0.6 * p.twist;
                p.bend = 0.08 + 0.17 * out;
                p.z = -2 * out;
            }
            case 2 -> { // over the head and down
                double up = at < 0.35 ? smooth(at / 0.35) : 1 - smooth(Math.min(1, (at - 0.35) / 0.2));
                p.rArmFwd = p.lArmFwd = 1.2 + 1.7 * up;
                p.bend = 0.08 - 0.2 * up + (at > 0.35 ? 0.35 * Math.sin(Math.PI * (at - 0.35) / 0.65) : 0);
            }
            case 4 -> { // both arms in front of the face, low
                p.rArmFwd = p.lArmFwd = mix(1.2, 2.05, out);
                p.rArmYaw = p.lArmYaw = mix(0.3, 0.6, out);
                p.bend = 0.08 + 0.15 * out;
                p.rLegOut = p.lLegOut = 0.35 * out;
                p.headPitch = 0.2 * out;
            }
            case 5, 6 -> { // the whole body leans out of the way
                int left = move == 5 ? 1 : -1;
                p.x = left * 2 * out;
                p.y = 1.5 * out;
                p.hips = left * 1.5 * out;
                p.lean = left * 0.5 * out;
            }
            default -> {
                p.z = 2.5 * out;
                p.y = 1.5 * out;
                p.bend = 0.08 - 0.4 * out;
            }
        }
    }

    static String name(int dance) { return dance == CLAP ? "clap" : dance == CHEER ? "cheer" : NAMES[Math.floorMod(dance, STEPS)]; }

    /** Hands together in front of the chest, two and a half times a second. */
    private static void clap(Pose p, double t) {
        double shut = 0.5 - 0.5 * Math.cos(2 * Math.PI * t / 8);
        p.rArmFwd = p.lArmFwd = 1.35;
        p.rArmYaw = p.lArmYaw = mix(-0.15, 0.55, shut);
        p.headPitch = 0.06 * shut;
    }

    /** Both arms up in the air, pumping. */
    private static void cheer(Pose p, double t) {
        double w = Math.sin(2 * Math.PI * t / 10);
        p.rArmOut = p.lArmOut = 2.65 + 0.25 * w;
        p.rArmFwd = p.lArmFwd = 0.2 * w;
        p.headPitch = -0.3;
    }

    /** Where everything is at one moment. Arms and legs: fwd = forwards and up, out = away from the body to its own side. */
    public static final class Pose {
        /** The whole soldier: steps, height over the ground, turn (after the step), flip and tilt round a point "pivot" above the ground. */
        public double x, y, z, yaw, pitch, roll, pivot;
        /** The hips slide this far sideways while the feet stay; the upper body bends at the hips. */
        public double hips, bend, lean, twist;
        public double headPitch, headYaw, headRoll;
        public double rArmFwd, rArmOut, rArmYaw, lArmFwd, lArmOut, lArmYaw;
        public double rLegFwd, rLegOut, lLegFwd, lLegOut;
        /** The lower foot is kept on the ground, whatever the legs do. */
        public boolean grounded = true;
        /** Nothing but the arms and the head: the rest stays as it is, sitting or standing. */
        public boolean arms;

        /** How far the soldier sinks so its lower foot touches the ground. */
        public double sink() {
            if (!grounded) return 0;
            double t = Math.asin(clamp(hips / 12, -0.9, 0.9));
            return 12 - 12 * Math.max(Math.cos(rLegFwd) * Math.cos(rLegOut + t), Math.cos(lLegFwd) * Math.cos(lLegOut - t));
        }
    }

    /** The number behind a command ("dance 3", "dance robot"), counted from 0; -1: any. */
    public static int pick(String word) {
        String w = word == null ? "" : word.toLowerCase(Locale.ROOT).replaceFirst("^dance", "").strip();
        for (int i = 0; i < NAMES.length; i++) if (w.equals(NAMES[i]) || w.equals(String.valueOf(i + 1))) return i;
        return -1;
    }

    /** What may follow "!dance", for the pattern that finds commands in a chat. */
    static String pattern() {
        StringBuilder s = new StringBuilder("dance(?:\\s?(?:");
        for (int i = NAMES.length; i > 0; i--) s.append(i).append('|');
        return s.append(String.join("|", NAMES)).append("))?").toString();
    }

    public static Pose at(int dance, double ticks) {
        Pose p = new Pose();
        if (dance == CLAP || dance == CHEER) {
            p.arms = true;
            if (dance == CLAP) clap(p, Math.max(0, ticks));
            else cheer(p, Math.max(0, ticks));
            return p;
        }
        if (dance >= SHADOW && dance < SHADOW + 8) {
            shadow(p, dance - SHADOW, Math.max(0, ticks));
            return p;
        }
        double b = Math.max(0, ticks) / BEAT;
        switch (Math.floorMod(dance, NAMES.length)) {
            case 0 -> disco(p, b);
            case 1 -> robot(p, b);
            case 2 -> twist(p, b);
            case 3 -> kicks(p, b);
            case 4 -> rock(p, b);
            case 5 -> spin(p, b);
            case 6 -> moonwalk(p, b);
            case 7 -> noodle(p, b);
            case 8 -> party(p, b);
            default -> flip(p, b);
        }
        if (dance >= STEPS) steps(p, b, STEP[Math.floorMod(dance, NAMES.length)]);
        return p;
    }

    /** Added to a dance's number: it steps about as well. Only for those who fight; in the stands there is no room for it. */
    static final int STEPS = 100;
    /** How far each dance steps about (pixels). A blow is struck at the end of its reach, so a step away at the right moment is a near miss. */
    private static final double[] STEP = {9, 9, 9, 9, 9, 8, 9, 9, 9, 9};
    /** Where the steps go: right, forwards. */
    private static final double[][] BOX = {{0, 1}, {1, 0}, {0, -1}, {-1, 0}};

    /** Every beat a quick little hop to the next corner of a box round its own spot, then it holds there. */
    private static void steps(Pose p, double b, double far) {
        int k = (int) (long) b;
        double f = Math.min(1, (b - k) / 0.4), go = smooth(f), in = Math.min(1, b);
        double[] was = BOX[Math.floorMod(k - 1, 4)], to = BOX[k % 4];
        p.x += far * in * mix(was[0], to[0], go);
        p.z -= far * in * mix(was[1], to[1], go);
        if (p.grounded) p.y += 2 * in * Math.sin(Math.PI * f);
    }

    /** One arm shoots up to the side, then down across the body; the hips go the other way. Four beats a side. */
    private static void disco(Pose p, double b) {
        double up = (alt(b, 0.4) + 1) / 2;
        boolean left = (long) (b / 4) % 2 == 1;
        double fwd = mix(0.7, 0, up), out = mix(-0.75, 2.45, up), side = left ? -1 : 1;
        if (left) {
            p.lArmFwd = fwd; p.lArmOut = out;
            p.rArmFwd = -0.3; p.rArmOut = 0.45;
        } else {
            p.rArmFwd = fwd; p.rArmOut = out;
            p.lArmFwd = -0.3; p.lArmOut = 0.45;
        }
        p.hips = side * mix(-2.5, 3.5, up);
        p.lean = side * mix(-0.15, 0.2, up);
        p.twist = side * mix(-0.45, 0.35, up);
        p.headPitch = mix(0.35, -0.4, up);
        p.rLegOut = p.lLegOut = 0.24;
    }

    private static final double H = Math.PI / 2;
    /** right arm fwd, out; left arm fwd, out; turn; head turn; bend. */
    private static final double[][] ROBOT = {
            {H, 0, 0, 0.1, 0.5, -0.6, 0}, {0, 0.1, H, 0, -0.5, 0.6, 0}, {0, H, 0, H, 0, 0, 0}, {0, Math.PI, 0, 0.1, 0, 0.8, 0},
            {0, 0.1, 0, Math.PI, 0, -0.8, 0}, {H, 0, H, 0, 0, 0, 0}, {H, 0, H, 0, 0.9, 0, 0.6}, {H, 0, H, 0, -0.9, 0, 0.6}};

    /** Stiff poses, one a beat, with a jerk at every stop. */
    private static void robot(Pose p, double b) {
        int k = (int) (long) b;
        double[] was = ROBOT[Math.floorMod(k - 1, ROBOT.length)], to = ROBOT[k % ROBOT.length];
        double f = b - k, e = Math.min(1, f / 0.22), jerk = f > 0.22 && f < 0.6 ? 0.07 * Math.sin((f - 0.22) * 45) * (0.6 - f) / 0.38 : 0;
        double[] v = new double[7];
        for (int i = 0; i < 7; i++) v[i] = mix(was[i], to[i], e);
        p.rArmFwd = v[0] + jerk; p.rArmOut = v[1];
        p.lArmFwd = v[2] + jerk; p.lArmOut = v[3];
        p.yaw = v[4] + jerk; p.headYaw = v[5]; p.bend = v[6];
        p.rLegOut = p.lLegOut = 0.08;
    }

    /** Hips one way, shoulders the other, going down low and up again. */
    private static void twist(Pose p, double b) {
        double w = Math.sin(Math.PI * b * 1.5), low = 0.5 - 0.5 * Math.cos(Math.PI * b / 4);
        p.yaw = 0.75 * w;
        p.twist = -1.35 * w;
        p.headYaw = 0.6 * w; // the face stays in front
        p.rArmFwd = 1.15 + 0.45 * w; p.lArmFwd = 1.15 - 0.45 * w;
        p.rArmOut = p.lArmOut = 0.45;
        p.bend = 0.12 + 0.3 * low;
        p.rLegOut = p.lLegOut = 0.15 + 0.75 * low;
    }

    /** Arms folded, down low, one leg after the other thrown forwards. */
    private static void kicks(Pose p, double b) {
        double a = alt(b, 0.55), f = b - Math.floor(b);
        p.rLegFwd = mix(-0.95, 1.5, (a + 1) / 2);
        p.lLegFwd = mix(-0.95, 1.5, (1 - a) / 2);
        p.rLegOut = 0.15 + 0.6 * (a + 1) / 2;
        p.lLegOut = 0.15 + 0.6 * (1 - a) / 2;
        p.yaw = -0.55 * a; // each kick goes past the one who watches
        p.y = f < 0.55 ? 5 * Math.sin(Math.PI * f / 0.55) : 0;
        p.rArmFwd = p.lArmFwd = 1.4;
        p.rArmYaw = p.lArmYaw = 0.75;
        p.bend = -0.12;
        p.headRoll = 0.16 * a;
    }

    /** Air guitar with the head going, and a windmill with the playing arm every eight beats. */
    private static void rock(Pose p, double b) {
        double bang = 0.5 - 0.5 * Math.cos(2 * Math.PI * b), in8 = b % 8;
        p.lArmOut = 1.05; p.lArmFwd = 0.75;
        p.rArmOut = -0.35; p.rArmFwd = 0.75 + 0.4 * Math.sin(4 * Math.PI * b);
        if (in8 >= 6) {
            double u = (in8 - 6) / 2;
            p.rArmFwd = 0.75 + 4 * Math.PI * u;
            p.rArmOut = -0.35 + 0.6 * Math.sin(Math.PI * u);
            bang *= 0.3;
        }
        p.bend = -0.1 + 0.6 * bang;
        p.headPitch = -0.15 + 0.75 * bang;
        p.twist = 0.3;
        p.rLegOut = p.lLegOut = 0.42;
        p.rLegFwd = 0.2; p.lLegFwd = -0.2;
    }

    /** On the head, hands on the ground, legs open and round. */
    private static void spin(Pose p, double b) {
        p.grounded = false;
        p.pivot = 16;
        p.pitch = Math.PI;
        p.yaw = 2 * Math.PI * b * 0.55;
        p.rArmOut = p.lArmOut = 2.35;
        double open = 0.75 + 0.35 * Math.sin(Math.PI * b / 2);
        p.rLegOut = p.lLegOut = open;
        p.rLegFwd = 0.45 * Math.sin(Math.PI * b); p.lLegFwd = -p.rLegFwd;
    }

    /** Side on, one hand at the hat, sliding backwards; then round and back again. */
    private static void moonwalk(Pose p, double b) {
        double leg = b % 8, way = leg < 4 ? 1 : -1, u = leg % 4;
        double go = u < 0.5 ? 0 : (u - 0.5) / 3.5;
        p.x = way * mix(-7, 7, go);
        double turn = smooth(Math.min(1, u / 0.5));
        p.yaw = way * (b < 0.5 ? H : mix(-H, H, turn)); // it looks where it came from
        double s = Math.sin(Math.PI * b);
        p.rLegFwd = 0.6 * s; p.lLegFwd = -0.6 * s;
        p.rArmFwd = 2.3; p.rArmOut = -0.35;
        p.lArmFwd = 0.5 * s; p.lArmOut = 0.25;
        p.bend = 0.2;
        p.headPitch = 0.25;
    }

    /** Arms up, a wave running through all of it. */
    private static void noodle(Pose p, double b) {
        double w = Math.PI * b;
        p.hips = 4.5 * Math.sin(w);
        p.lean = 0.42 * Math.sin(w - 0.7);
        p.headRoll = 0.35 * Math.sin(w - 1.4);
        p.rArmOut = 2.75 - 0.55 * Math.sin(w - 1.9);
        p.lArmOut = 2.75 + 0.55 * Math.sin(w - 1.9);
        p.rLegOut = p.lLegOut = 0.12;
    }

    /** Star jumps, with a quarter turn every other one. */
    private static void party(Pose p, double b) {
        double f = b - Math.floor(b), open = Math.sin(Math.PI * f);
        p.y = 8 * open;
        p.rArmOut = p.lArmOut = 0.35 + 2.2 * open;
        p.rLegOut = p.lLegOut = 0.05 + 0.65 * open;
        p.headPitch = -0.35 * open;
        double k = Math.floor(b / 2);
        p.yaw = H * (k + smooth(clamp((b / 2 - k - 0.5) * 2, 0, 1)));
    }

    /** Two claps over the head, a dip, and over backwards; it lands with its arms up. */
    private static void flip(Pose p, double b) {
        double u = b % 4;
        p.pivot = 14;
        if (u < 2) {
            double clap = 0.5 - 0.5 * Math.cos(2 * Math.PI * u);
            p.rArmOut = p.lArmOut = 3.05 - 0.75 * clap;
            p.y = 2.5 * clap;
            p.rLegOut = p.lLegOut = 0.12;
        } else if (u < 2.5) {
            double dip = smooth((u - 2) / 0.5);
            p.rArmOut = p.lArmOut = mix(3.05, 0.4, dip);
            p.rArmFwd = p.lArmFwd = -0.8 * dip;
            p.bend = 0.55 * dip;
            p.rLegOut = p.lLegOut = 0.12 + 0.5 * dip;
        } else if (u < 3.5) {
            double v = u - 2.5, tuck = Math.sin(Math.PI * v), e = 1 - smooth(Math.min(1, v * 4)), up = smooth(Math.min(1, v * 3));
            p.pitch = -2 * Math.PI * smooth(v);
            p.y = 26 * 4 * v * (1 - v) * 0.8;
            p.rLegFwd = p.lLegFwd = 1.3 * tuck;
            p.rLegOut = p.lLegOut = 0.12 + 0.5 * e;
            p.bend = 0.55 * e + 0.4 * tuck;
            p.rArmOut = p.lArmOut = mix(0.4, 2.6, up);
            p.rArmFwd = p.lArmFwd = -0.8 * e;
        } else {
            double land = Math.sin(Math.PI * (u - 3.5) / 0.5);
            p.rArmOut = p.lArmOut = mix(2.6, 3.05, (u - 3.5) / 0.5);
            p.rLegOut = p.lLegOut = 0.12 + 0.4 * land;
        }
    }

    /** +1 on even beats, -1 on odd ones, going over in the first part of the beat and holding then. */
    private static double alt(double b, double over) {
        long k = (long) b;
        double to = k % 2 == 0 ? 1 : -1;
        return mix(-to, to, smooth(Math.min(1, (b - k) / over)));
    }

    static double smooth(double u) { return u * u * (3 - 2 * u); }

    static double mix(double a, double b, double t) { return a + (b - a) * t; }

    static double clamp(double v, double lo, double hi) { return Math.max(lo, Math.min(hi, v)); }
}
