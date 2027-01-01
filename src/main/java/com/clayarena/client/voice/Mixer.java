package com.clayarena.client.voice;

import java.util.ArrayList;
import java.util.List;

/**
 * All the voices in one stereo sound. Who is heard goes by distance, as in other games: close by a few
 * speak clearly, further away one now and then, softer, and beyond that nobody has a voice of their own. When too many want to speak
 * the most important (fighters, whoever is on the screens) and the closest win, the others stay silent instead of piling up.
 * Everybody who chats counts for the crowd: two endless recordings, a murmur and a warm roar, hardly there with a hundred people,
 * which slowly rise and sink with how many speak. The end of the chain holds the total far below what hurts.
 */
public final class Mixer {
    /** Where somebody is: close by, in the middle, far away. */
    public static final int NEAR = 0, MIDDLE = 1, FAR = 2;
    /** From the settings (client.Voices): how many are heard at once close by and in the middle, the seconds of quiet between two in the middle, and how loud the crowd's murmur is (1 = normal). */
    public volatile int nearMost = 2, middleMost = 1;
    public volatile float middleGap = 0.8f, murmur = 1;
    /** Seconds without any voice until somebody far away is heard after all: it is never dead silent while people chat. And the least between two that start. */
    private static final float ALONE = 2.5f, APART = 0.35f;
    /** What time it is, in seconds. */
    public java.util.function.DoubleSupplier clock = () -> System.nanoTime() / 1e9;
    private double lastStart = -99, lastMiddle = -99, lastHeard = -99;
    /** When somebody on the screens spoke last: their line is not said twice when the picture comes a moment later. */
    private final java.util.HashMap<Integer, Voice> spoke = new java.util.HashMap<>();
    /** Never louder than this (1 = the loudest a sound can be): -12 dB. Turned down smoothly, nothing is cut off. */
    public static final float CEILING = 0.25f;
    /** The top of the slider: volume 3 = three times as loud to the ear as volume 1, about 16 dB (they drowned under the explosions). */
    public static final float MOST_VOLUME = 3;
    /** Never louder than this even then: -3 dB, which leaves room for the game's other sounds. */
    private static final float LOUDEST = 0.7f;
    /** Above volume 1: from this loudness on (a big crowd, never a few voices) a slow hand holds back, or a full stadium would only be squeezed and hurt. */
    private static final float FULL = 0.16f;
    private static final int RATE = Throat.RATE, AHEAD = 240;

    /** One voice and where it is: the caller moves it by setting near (0..1, how much of it arrives) and side (-1 left .. 1 right). */
    public static final class Voice {
        public final int who;
        public final float level;
        /** NEAR, MIDDLE or FAR when they began. */
        public final int range;
        /** A fighter or somebody on the screens: goes before everybody else. */
        public volatile boolean first;
        /** The chat itself, and when it began. */
        public String line = "";
        private double began;
        final Throat throat;
        public volatile float near, side;
        private float l, r, wet, low1, low2, there, leave;
        private boolean ends;

        public Voice(int who, Throat throat, float level, float near, float side, int range, boolean first) {
            this.who = who;
            this.throat = throat;
            this.level = level;
            this.near = near;
            this.side = side;
            this.range = range;
            this.first = first;
        }

        float weight() { return loud(level) * near; }
        public boolean over() { return throat.over(); }
    }

    /** How loud talking (0), yelling (1) and screaming (2) are next to each other: little apart, a yell is mostly another tone. */
    static float loud(float level) { return 1.15f + 0.2f * Math.min(1, level) + 0.15f * Math.max(0, Math.min(1, level - 1)); }

    private final List<Voice> voices = new ArrayList<>();
    private final float[] one = new float[4096], echo = new float[4096];
    private final float[] talk, yell;
    private final Echo hall = new Echo();
    private double at;
    /** About how many people of the crowd talk and yell at this moment, and what of them is heard. */
    private float talking, yelling, bed, roar, lean;
    private final float[] delay = new float[AHEAD * 2];
    private int turn, quiet;
    private float peak, gain = 1, power, boost = 1;
    /** The most the fast limit had to turn down so far (1 = never): for the tests. */
    public float squeezed = 1, held = 1;

    /** talk, yell: the crowd's two endless recordings; null = no crowd. */
    public Mixer(float[] talk, float[] yell) {
        this.talk = talk;
        this.yell = yell;
    }

    /** Whose place somebody like that would get: 0 = nobody's, there is room; 1 = the one in taken; -1 = none. */
    private int place(int who, int range, boolean first, float weight, Voice[] taken) {
        int near = 0, middle = 0, all = 0;
        Voice weakest = null;
        for (Voice o : voices) {
            if (o.ends) continue;
            if (o.who == who) return 0; // their new chat takes over from the old one
            all++;
            if (o.first || o.range == NEAR) near++;
            else middle++;
            if (o.range == NEAR && o.throat.spoken() > 0.8f && !o.first && (weakest == null || o.weight() < weakest.weight())) weakest = o;
        }
        double now = clock.getAsDouble();
        if (first || range == NEAR) {
            if (near < nearMost) return first || now - lastStart >= APART ? 0 : -1;
            if (weakest == null || !first && weakest.weight() * 1.5f >= weight) return -1;
            taken[0] = weakest;
            return 1;
        }
        if (range == MIDDLE) return middle < middleMost && near < nearMost && now - Math.max(lastMiddle, lastStart) >= (middle == 0 ? middleGap : APART) ? 0 : -1;
        return all == 0 && nearMost + middleMost > 0 && now - lastHeard >= ALONE ? 0 : -1;
    }

    /** Would somebody like that be heard right now? Cheap, asked before the words are worked out. */
    public synchronized boolean room(int who, float level, float near, int range, boolean first) {
        return voices.size() < 12 && place(who, range, first, loud(level) * near, new Voice[1]) >= 0;
    }

    /** Somebody speaks up. False = the others go first, they stay silent. */
    public synchronized boolean say(Voice v) {
        Voice[] taken = new Voice[1];
        if (place(v.who, v.range, v.first, v.weight(), taken) < 0) return false;
        if (taken[0] != null) end(taken[0], 0.4f);
        for (Voice o : voices) if (o.who == v.who) end(o, 0.25f);
        lastStart = lastHeard = clock.getAsDouble();
        if (spoke.size() > 300) spoke.values().removeIf(o -> lastStart - o.began > 8);
        v.began = lastStart;
        spoke.put(v.who, v);
        voices.add(v);
        return true;
    }

    /** They are on the screens now: their voice comes to the front if it is still there. True = this line was heard already. */
    public synchronized boolean front(int who, String line) {
        for (Voice o : voices) if (o.who == who && !o.ends) o.first = true;
        Voice o = spoke.get(who);
        return o != null && clock.getAsDouble() - o.began < 6 && o.line.startsWith(line.endsWith("...") ? line.substring(0, line.length() - 3) : line);
    }

    private static void end(Voice v, float seconds) {
        if (v.ends) return;
        v.leave = 1 / (seconds * RATE);
        v.ends = true;
    }

    /** Somebody in the crowd speaks for so many seconds. */
    public synchronized void crowd(float level, float seconds, float near, float side) {
        if (seconds <= 0 || near <= 0) return;
        float much = seconds * near / SWELL, up = Math.min(1, level);
        talking += much * (1 - up);
        yelling += much * up * (1 + 0.4f * Math.max(0, level - 1));
        lean += (side - lean) * Math.min(0.1f, much / (1 + talking + yelling));
    }
    /** Seconds the crowd takes to calm down, and to follow at all: it rises and sinks like a wave, never in jumps. */
    private static final float SWELL = 2.6f, RISE = 1.1f, SINK = 2.4f;

    public synchronized void clear() {
        for (Voice v : voices) end(v, 0.1f);
        talking = yelling = 0;
    }

    /** Switched off: nothing is left that could go on when it is switched on again. */
    public synchronized void off() {
        voices.clear();
        talking = yelling = bed = roar = 0;
    }

    /** This one stops talking now. */
    public synchronized void hush(Voice v) { end(v, 0.15f); }

    /** Is there anything to hear? */
    public synchronized boolean busy() { return !voices.isEmpty() || talking + yelling > 0.1f || quiet < RATE; }

    public synchronized List<Voice> voices() { return new ArrayList<>(voices); }

    /** The people in the crowd as a loudness: ten sound like more than one, a thousand like far more than ten, and then it levels off. */
    private static float swell(float people, float full) {
        double s = Math.sqrt(people / full);
        return (float) (s / Math.sqrt(1 + s * s));
    }

    /** The arena's echo: four long ways round that feed each other, duller with every round. It glues the voices together. */
    private static final class Echo {
        final float[][] line = {new float[1117], new float[1361], new float[1597], new float[1823]};
        final float[][] smear = {new float[337], new float[211]};
        final int[] p = new int[4], q = new int[2];
        final float[] low = new float[4], got = new float[4];
        float left, right;

        void run(float x) {
            for (int i = 0; i < 2; i++) { // smears every sound a little first
                float[] a = smear[i];
                float d = a[q[i]], in = x + 0.6f * d;
                a[q[i]] = in;
                x = d - 0.6f * in;
                if (++q[i] == a.length) q[i] = 0;
            }
            float sum = 0;
            for (int i = 0; i < 4; i++) {
                low[i] += 0.4f * (line[i][p[i]] - low[i]);
                got[i] = low[i] * 0.6f;
                sum += got[i];
            }
            for (int i = 0; i < 4; i++) {
                line[i][p[i]] = x + got[i] - sum * 0.5f + 1e-18f;
                if (++p[i] == line[i].length) p[i] = 0;
            }
            left = got[0] + got[2];
            right = got[1] + got[3];
        }
    }

    private static float tap(float[] loop, double p) {
        p %= loop.length;
        int i = (int) p;
        float f = (float) (p - i), a = loop[i], b = loop[i + 1 == loop.length ? 0 : i + 1];
        return a + (b - a) * f;
    }

    /**
     * The next n samples (4096 at most), left and right by turns, times volume: 0 to 1 as it always was; from 1 to 3 the finished sound
     * is turned up as a whole, a few voices all the way, a huge crowd a bit less.
     */
    public synchronized void render(float[] out, int n, float volume) {
        float boost0 = boost;
        boost = (float) Math.pow(10, 0.5 * Math.log(Math.max(1, Math.min(MOST_VOLUME, volume))) / Math.log(2)); // 10 dB for every doubling
        volume = Math.min(1, volume);
        float top = Math.min(CEILING, LOUDEST / Math.max(boost, boost0));
        java.util.Arrays.fill(out, 0, n * 2, 0);
        java.util.Arrays.fill(echo, 0, n, 0);
        float full = Math.min(1, bed + roar), ease = 1 - (float) Math.exp(-1 / (0.09 * RATE)); // near and side follow softly too
        // breath and hush sounds only while few are talking: many of them at once are static
        float air = Math.max(0, 1 - Math.max(0, voices.size() - 1) / 4f) * Math.max(0, 1 - 6 * full);
        for (var it = voices.iterator(); it.hasNext(); ) {
            Voice v = it.next();
            v.throat.noise(air);
            v.throat.render(one, n);
            // in a big crowd single voices stand out less; far away they are duller and more echo than voice
            // close by clear and dry; further away duller, softer, with more of the arena's echo, but whoever has a voice can be heard. The recordings push single voices back a little
            boolean clear = v.first || v.range == NEAR;
            float away = (1 - Math.min(1, v.near)) * (clear ? 0.35f : 0.6f), g = loud(v.level) * Math.max(v.near, clear ? 0 : v.range == MIDDLE ? 0.33f : 0.2f) * (1 - 0.5f * full), p = Math.max(-0.85f, Math.min(0.85f, v.side));
            float l = g * (float) Math.sqrt((1 - p) / 2) * 1.41f, r = g * (float) Math.sqrt((1 + p) / 2) * 1.41f, w = g * (0.07f + 0.7f * away + 0.3f * full);
            float dull = 1 - (float) Math.exp(-2 * Math.PI * (900 + 4600 * Math.max(v.near * v.near, clear ? 0.55f : 0.2f) * (1 - 0.5f * full)) / RATE), dry = 1 - 0.45f * away;
            if (v.there == 0) { v.l = l; v.r = r; v.wet = w; }
            float in = 1 / ((0.05f + 0.25f * away + 0.2f * full) * RATE);
            for (int i = 0; i < n; i++) {
                v.there = v.ends ? Math.max(0, v.there - v.leave) : Math.min(1, v.there + in);
                float a = v.there * v.there * (3 - 2 * v.there);
                v.l += ease * (l - v.l);
                v.r += ease * (r - v.r);
                v.wet += ease * (w - v.wet);
                v.low1 += dull * (one[i] - v.low1);
                v.low2 += dull * (v.low1 - v.low2);
                float x = v.low2 * a;
                out[2 * i] += x * v.l * dry;
                out[2 * i + 1] += x * v.r * dry;
                echo[i] += x * v.wet;
            }
            if (v.throat.over() || v.ends && v.there <= 0) {
                it.remove();
                lastHeard = clock.getAsDouble();
                if (v.range != NEAR && !v.first) lastMiddle = lastHeard;
            }
        }
        float calm = (float) Math.exp(-n / (SWELL * RATE));
        talking *= calm;
        yelling *= calm;
        float many = murmur * Math.min(1, (talking + yelling) / 30); // the recordings are a dense crowd: hardly there while few speak
        float bedTo = 0.36f * swell(talking, 90) * many, roarTo = 0.46f * swell(yelling, 200) * many, b0 = bed, r0 = roar;
        bed += (1 - (float) Math.exp(-n / ((bedTo > bed ? RISE : SINK) * RATE))) * (bedTo - bed);
        roar += (1 - (float) Math.exp(-n / ((roarTo > roar ? RISE : SINK) * RATE))) * (roarTo - roar);
        if (talk != null && bed + roar + b0 + r0 > 0.0005f) {
            float left = 1 - 0.3f * Math.max(0, lean), right = 1 + 0.3f * Math.min(0, lean);
            for (int i = 0; i < n; i++) {
                double p = at++, s = p / RATE * 2 * Math.PI;
                float t = i / (float) n, b = b0 + (bed - b0) * t, r = r0 + (roar - r0) * t;
                // waves going round the stands
                float w = (float) (1 + 0.16 * Math.sin(s * 0.13) + 0.1 * Math.sin(s * 0.31 + 1)), w2 = (float) (1 + 0.16 * Math.sin(s * 0.11 + 2) + 0.1 * Math.sin(s * 0.27)), L = 0, R = 0;
                // the same recording from several places at slightly different speeds: more people, and never twice the same
                if (b > 0.0003f) {
                    float m = tap(talk, p * 0.97 + 90000) * 0.6f;
                    L += b * w * (tap(talk, p) + m);
                    R += b * w2 * (tap(talk, p * 1.03 + 150000) + m);
                }
                if (r > 0.0003f) {
                    float m = tap(yell, p * 0.95 + 70000) * 0.6f;
                    L += r * w2 * (tap(yell, p) + m);
                    R += r * w * (tap(yell, p * 1.04 + 160000) + m);
                }
                out[2 * i] += L * left;
                out[2 * i + 1] += R * right;
            }
        } else at += n;
        // the limit: a slow hand that turns loud minutes down long before the fast one has to step in
        boolean heard = false;
        for (int i = 0; i < n; i++) {
            hall.run(echo[i]);
            float l = (out[2 * i] + hall.left) * volume, r = (out[2 * i + 1] + hall.right) * volume;
            power += 0.00003f * ((l * l + r * r) / 2 - power);
            float rms = (float) Math.sqrt(power), hold = rms > HEAVY ? (float) Math.pow(rms / HEAVY, -0.7) : 1;
            float all = rms * hold * boost;
            if (boost > 1 && all > FULL) hold *= (float) Math.pow(FULL / all, 0.8);
            held = Math.min(held, hold);
            l *= hold;
            r *= hold;
            float big = Math.max(Math.abs(l), Math.abs(r));
            peak = Math.max(big, peak * 0.9998f);
            float to = peak > top * 0.97f ? top * 0.97f / peak : 1;
            gain += (to < gain ? 0.025f : 0.0004f) * (to - gain);
            squeezed = Math.min(squeezed, gain);
            int k = turn * 2;
            float up = boost0 + (boost - boost0) * i / n; // no step while the slider moves
            out[2 * i] = clip(delay[k] * gain, top) * up;
            out[2 * i + 1] = clip(delay[k + 1] * gain, top) * up;
            delay[k] = l;
            delay[k + 1] = r;
            turn = (turn + 1) % AHEAD;
            heard |= big > 0.0001f;
        }
        quiet = heard ? 0 : Math.min(quiet + n, RATE * 2);
    }
    /** From this loudness on the slow hand turns down. */
    private static final float HEAVY = 0.05f;

    private static float clip(float x, float top) { return Math.max(-top, Math.min(top, x)); }

    // ---- the crowd's recordings --------------------------------------------------------------------------------------

    /** A line for the crowd: vowels and m, n, l, w, y only. Thousands of s, sh, h and f at once would be a hush like static. */
    private static String soft(String t) {
        StringBuilder b = new StringBuilder();
        for (char c : t.toCharArray()) switch (c) {
            case 'b', 'p' -> b.append('m');
            case 'd', 't', 'n', 'N', 'k', 'g' -> b.append('n');
            case 'f', 'v' -> b.append('w');
            case 's', 'z', 'T', 'r' -> b.append('l');
            case 'S', 'Z', 'C', 'J' -> b.append('y');
            case 'h' -> { }
            default -> b.append(c);
        }
        return b.toString();
    }

    /**
     * An endless recording of many voices at once, no noise in it at all: tools/crowd.py adds the stadium's echo, kept in the jar.
     * lines: chats, or with sung = true sounds as Speech writes them ("hA::::"); each comes in and goes out softly.
     */
    public static float[] many(String[] lines, boolean sung, int people, float seconds, float level, float pause, long seed) {
        java.util.Random rnd = new java.util.Random(seed);
        int len = (int) (seconds * RATE);
        float[] loop = new float[len], buf = new float[200];
        for (int p = 0; p < people; p++) {
            int who = rnd.nextInt(), at = rnd.nextInt(len), end = at + len;
            float g = 0.45f + 0.55f * rnd.nextFloat();
            while (at < end) {
                String line = lines[rnd.nextInt(lines.length)], sounds = soft(sung ? line : Speech.read(line, null).sounds());
                Throat t = new Throat(new Speech.Said(sounds, level * (0.6f + 0.6f * rnd.nextFloat()), false), who, 4, Throat.Style.CROWD, rnd.nextLong());
                t.noise(0);
                float all = t.seconds(), rise = Math.min(0.45f, all * 0.35f);
                if (at + all * RATE > end) break;
                while (!t.over()) {
                    float now = t.spoken(), x = Math.max(0, Math.min(1, Math.min(now / rise, (all - now) / rise)));
                    x = x * x * (3 - 2 * x);
                    t.render(buf, buf.length);
                    for (int i = 0; i < buf.length; i++) loop[(at + i) % len] += buf[i] * g * x;
                    at += buf.length;
                }
                at += (int) (rnd.nextFloat() * pause * RATE);
            }
        }
        double sum = 0;
        for (float x : loop) sum += x * x;
        float k = (float) (0.1 / Math.sqrt(sum / len));
        for (int i = 0; i < len; i++) loop[i] *= k;
        return loop;
    }
}
