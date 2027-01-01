package com.clayarena.client.voice;

import java.util.Random;

/**
 * One soldier's mumble, made sample by sample (second version, 12-30: the first one buzzed and hurt). A soft, rounded throat sound with
 * breath in it goes through a mouth that glides from sound to sound; the pitch wanders like a person's, every syllable swells and fades,
 * the sharp top is cut off, and nothing is ever driven into distortion. Yelling is mostly a higher and brighter voice, hardly a louder one.
 * Two groups of sounds: SHORT ones for how a syllable begins or ends (b, k, s, m ...), soft and quick, and VOWELS, which carry
 * the melody, the length and the yelling. Each has a mouth of its own and the two overlap, so one melts into the other.
 * No recordings of anybody. The same seed (from the viewer's permanent id) always gives the same voice.
 */
public final class Throat {
    /**
     * The voices; a viewer picks one in Discord, everybody else always has the same random one. WARM: a small person
     * mumbling. CUTE: higher and rounder, nearly a hum. PLUSH: soft and a little breathy, like a stuffed animal. GRUMBLY: deep and slow.
     * SQUEAKY: high and fast.
     * Five women (see lady()): all around the height the streamer picked, about 350 Hz: HONEY smooth and slow, AIRY soft and breathy,
     * BUBBLY quick and bouncy, SASSY bright with big swings, SWEET light and gentle.
     * New ones go in before CROWD; their names are saved with the viewers, so never rename one.
     */
    public enum Style {
        //   pitch  range  mouth  bright breath wide  top    quick  loud (so that all sound equally loud)
        WARM(135, 1.9f, 1.00f, 11f, 0.30f, 1.0f, 4600, 1, 1), CUTE(250, 1.6f, 1.16f, 6f, 0.16f, 1.25f, 4200, 1, 0.86f), PLUSH(170, 1.7f, 1.06f, 5f, 0.45f, 1.35f, 3800, 0.95f, 1),
        GRUMBLY(78, 1.35f, 0.86f, 15f, 0.35f, 1.0f, 3600, 0.8f, 1.42f), SQUEAKY(330, 1.35f, 1.30f, 5f, 0.10f, 1.2f, 4600, 1.38f, 0.84f),
        HONEY(328, 1.12f, 1.12f, 8f, 0.40f, 1.15f, 4600, 0.86f, 0.84f), AIRY(312, 1.12f, 1.15f, 4.6f, 1.0f, 1.45f, 4600, 0.84f, 0.88f), BUBBLY(352, 1.12f, 1.18f, 7f, 0.2f, 1.05f, 5200, 1.28f, 0.82f),
        SASSY(300, 1.12f, 1.14f, 13f, 0.25f, 0.95f, 5200, 1.0f, 0.88f), SWEET(368, 1.12f, 1.17f, 4.4f, 0.45f, 1.25f, 4600, 0.95f, 0.8f),
        /** Only for the crowd's recordings: deep to high, hardly any breath. */
        CROWD(118, 2.5f, 1.02f, 8f, 0.04f, 1.1f, 2600, 1, 1);
        final float pitch, range, mouth, bright, breath, wide, top, quick, loud;
        /** A grown woman (the first try sounded like little boys): a rounder, softer swing of the throat, clear vowels, everything glides more slowly, yelling is gentle. */
        boolean lady() { return this == HONEY || this == AIRY || this == BUBBLY || this == SASSY || this == SWEET; }
        Style(float pitch, float range, float mouth, float bright, float breath, float wide, float top, float quick, float loud) {
            this.pitch = pitch; this.range = range; this.mouth = mouth; this.bright = bright; this.breath = breath; this.wide = wide; this.top = top; this.quick = quick; this.loud = loud;
        }
        /** The one a viewer picked, by name; nothing or something unknown: one of the five by their number, always the same one. */
        public static Style of(String picked, int seed) {
            for (Style s : values()) if (s != CROWD && s.name().equalsIgnoreCase(picked)) return s;
            return values()[Math.floorMod((seed * 0x9E3779B9) >>> 8, CROWD.ordinal())]; // ten since the feminine ones: half the people keep the one they had
        }
    }

    public static final int RATE = 24000;
    /** Settings are worked out once per this many samples (2 ms). */
    private static final int STEP = 48;

    /** One of the short sounds: when, how long, its mouth, how much throat, breath and hiss, where the hiss sits. */
    private record Short(int at, int len, float[] mouth, float voice, float breath, float hiss, float hissAt, float hissWide) {}
    /** One of the vowels: when, how long, its mouth (sliding from one to another in "ay", "ow"), how strong, and its own bit of melody. */
    private record Vowel(int at, int len, float[] from, float[] to, float strong, Tone tone) {}
    /** The pitch within one syllable, in semitones from the soldier's own: from start over mid (reached at the share "when") to end. */
    private record Tone(float start, float mid, float when, float end) {
        float at(float x) {
            boolean first = x < when;
            float t = first ? x / when : Math.min(1, (x - when) / (1 - when));
            t = t * t * (3 - 2 * t);
            return first ? start + (mid - start) * t : mid + (end - mid) * t;
        }
    }
    /** One syllable of the line, before it gets its melody. */
    private static final class Syllable {
        boolean strong, breakAfter;
        int phrase;
        float longer = 1, loud = 1;
        Tone tone;
    }

    /** Glides to where it should be without a corner at either end. */
    private static final class Glide {
        float x, v;
        final float k;
        Glide(float x, float ms) { this.x = x; k = 2 / ms * 1.7f; }
        float to(float want) {
            v += k * (k * (want - x) - 2 * v);
            return x += v;
        }
    }

    private final java.util.ArrayList<Short> shorts = new java.util.ArrayList<>();
    private final java.util.ArrayList<Vowel> vowels = new java.util.ArrayList<>();
    private final Random rnd;
    private final Style style;
    private final float mouth, air, level, bright;
    private final boolean lady;
    private final float opens, shuts;
    private final int total;
    private int s, v, end;
    private final Glide f1 = new Glide(500, 24), f2 = new Glide(1450, 26), f3 = new Glide(2500, 26), voice, tune,
            s1 = new Glide(300, 14), s2 = new Glide(1450, 14), s3 = new Glide(2500, 14), voiceS = new Glide(0, 11), breathS = new Glide(0, 10), hiss = new Glide(0, 8);
    private float base, pitch, wander, wander2, shimmer = 1, jitter, l1, l2, n1, top1, top2, hp, hpIn, even = 0.3f, evenNow = 0.3f, env = 0.0036f, cut, topCut;
    private double phase, wob;
    private final Reso r1 = new Reso(), r2 = new Reso(), r3 = new Reso(), rh = new Reso(), q1 = new Reso(), q2 = new Reso(), q3 = new Reso();
    private int done;
    /** How much of the breath and the hush sounds is there: 1 alone, 0 in a crowd, where thousands of them add up to static. */
    private float noise = 1, noiseTo = 1;
    public void noise(float n) { if (done == 0) noise = n; noiseTo = n; }
    /** Samples until it goes quiet early; -1 = says it all. */
    private int fade = -1;
    private static final int FADE = 1200;

    private static final class Reso {
        float a, b, c, y1, y2;
        void set(double f, double bw) {
            f = Math.min(f, RATE * 0.46);
            double r = Math.exp(-Math.PI * bw / RATE);
            c = (float) (-r * r);
            b = (float) (2 * r * Math.cos(2 * Math.PI * f / RATE));
            a = 1 - b - c;
        }
        float run(float x) {
            float y = a * x + b * y1 + c * y2 + 1e-18f;
            y2 = y1;
            y1 = y;
            return y;
        }
    }

    /** most: seconds it may last; what is longer is said faster, up to 1.5 times, and then breaks off. */
    public Throat(Speech.Said said, int seed, float most, Style style) { this(said, seed, most, style, System.nanoTime()); }

    /** take: another number, another way to say it: the same line never sounds the same twice. */
    public Throat(Speech.Said said, int seed, float most, Style style, long take) {
        this.style = style;
        lady = style.lady();
        opens = lady ? 0.46f : 0.42f;
        shuts = lady ? style == Style.SASSY ? 0.62f : style == Style.HONEY ? 0.68f : 0.72f : 0.6f;
        voice = new Glide(0, lady ? 24 : 16);
        tune = new Glide(0, lady ? style == Style.BUBBLY ? 34 : 46 : 26);
        Random own = new Random(seed * 0x9E3779B97F4A7C15L ^ 0x5DEECE66DL);
        for (int i = 0; i < 4; i++) own.nextInt();
        double high = own.nextDouble(), size = own.nextDouble();
        base = (float) (style.pitch * Math.pow(style.range, high));
        mouth = (float) (style.mouth * (1 + 0.1 * high + 0.08 * size));
        air = (float) (style.breath * (0.7 + 0.6 * own.nextDouble()));
        double light = own.nextDouble();
        float quick = (float) ((0.82 + 0.18 * own.nextDouble()) * style.quick), sing = (float) (1.4 + 0.4 * own.nextDouble()) * switch (style) { case SQUEAKY -> 0.85f; case CROWD -> 0.25f; case BUBBLY -> 1.1f; case SASSY -> 1.25f; case AIRY -> 0.62f; case HONEY -> 0.85f; case SWEET -> 0.72f; default -> 1; };
        rnd = new Random((seed * 31L + said.sounds().hashCode()) * 0x9E3779B97F4A7C15L + take);
        level = said.level();
        float yell = Math.min(1, level) * (lady ? 0.45f : 1), scream = Math.max(0, level - 1) * (lady ? 0.4f : 1);
        bright = (float) (style.bright * (0.85 + 0.3 * light) * (1 + 0.35 * yell + 0.15 * scream));
        topCut = 1 - (float) Math.exp(-2 * Math.PI * (style.top + 500 * yell) / RATE);
        base = Math.min(base * (1 + 0.36f * yell + 0.24f * scream), 640);
        long again = rnd.nextLong();
        build(said, quick, sing, yell, scream, new Random(again));
        float over = end / (most * RATE);
        if (over > 1) {
            shorts.clear();
            vowels.clear();
            build(said, quick * Math.min(1.5f, over), sing, yell, scream, new Random(again));
        }
        total = Math.min(end, (int) (most * RATE));
        if (end > total) fade = total;
        pitch = base;
    }

    /** Seconds it lasts. */
    public float seconds() { return total / (float) RATE; }
    public boolean over() { return done >= total; }
    /** Seconds it has been talking. */
    public float spoken() { return done / (float) RATE; }
    /** Stops within 30 ms, without a click. */
    public void hush() { if (fade < 0 || fade > done + FADE) fade = done + FADE; }

    private static float[] vowel(char c) {
        return switch (c) {
            case 'A' -> new float[]{760, 1180, 2550};
            case 'a' -> new float[]{700, 1720, 2500};
            case 'e' -> new float[]{560, 1850, 2550};
            case 'i' -> new float[]{410, 2050, 2650};
            case 'E' -> new float[]{290, 2350, 3050};
            case 'O', 'o' -> new float[]{490, 880, 2500};
            case 'c' -> new float[]{620, 960, 2500};
            case 'U' -> new float[]{320, 880, 2300};
            case 'R' -> new float[]{480, 1330, 1750};
            case 'u' -> new float[]{630, 1270, 2500};
            default -> null;
        };
    }

    /** How far neighbours reach into each other. */
    private static final int OVER = RATE * 26 / 1000;

    /** The little words nobody stresses, as Speech writes them. */
    private static final java.util.Set<String> SMALL = java.util.Set.of("Tu", "u", "uv", "iz", "Ar", "wuz", "and", "an", "tU", "yU", "yR", "yOr", "yur", "mE", "hE", "SE", "wE", "TY", "mI", "it", "in", "at", "on", "An", "frum", "for", "duz", "dU", "kud", "wud", "kan", "hav", "bE", "wiT", "Tis", "Tat", "if", "but", "sO", "I");

    /**
     * The melody of the whole line. A line falls into phrases (commas; a long one takes a
     * breath of its own); each starts high and sinks. Stressed syllables are higher, longer and stronger and swing up and down in
     * themselves, small words duck away below. The last stressed one swings most, then a statement drops, a question climbs, and before
     * a comma it hangs in the air. Yelling makes every swing wider.
     */
    private static Syllable[] melody(String t, boolean asks, float sing, float level, Random rnd) {
        java.util.List<Syllable> all = new java.util.ArrayList<>();
        int phrase = 0, inPhrase = 0, left = 0;
        for (char c : t.toCharArray()) if (Speech.VOWELS.indexOf(c) >= 0) left++;
        for (int i = 0; i < t.length(); ) {
            char c = t.charAt(i);
            if (c == ' ') { i++; continue; }
            if (c == ',') {
                if (inPhrase > 0) { phrase++; inPhrase = 0; }
                i++;
                continue;
            }
            int j = i, first = all.size(), best = -1, bestAt = -1;
            while (j < t.length() && t.charAt(j) != ' ' && t.charAt(j) != ',') j++;
            boolean small = SMALL.contains(t.substring(i, j));
            for (int k = i; k < j; k++) if (Speech.VOWELS.indexOf(t.charAt(k)) >= 0) {
                boolean held = k + 1 < j && t.charAt(k + 1) == ':';
                int w = held ? 9 : "uR".indexOf(t.charAt(k)) >= 0 ? 1 : k > i && t.charAt(k) == 'E' && k == j - 1 ? 1 : 3; // the first full vowel; a held one before all
                if (w > best) { best = w; bestAt = all.size(); }
                Syllable y = new Syllable();
                y.phrase = phrase;
                all.add(y);
                inPhrase++;
                left--;
            }
            if (bestAt >= 0) {
                all.get(bestAt).strong = !small;
                for (int k = bestAt + 2; k < all.size(); k += 2) all.get(k).strong = true; // long words, "hahaha"
                if (inPhrase >= 8 && left >= 4 && !small) { all.get(all.size() - 1).breakAfter = true; phrase++; inPhrase = 0; }
            }
            i = j;
        }
        int n = all.size();
        float wide = sing * (1 + 0.35f * Math.min(1, level * 1.2f)), full = n < 3 ? 1.1f : 1;
        for (int a = 0; a < n; ) {
            int b = a, core = -1;
            while (b < n && all.get(b).phrase == all.get(a).phrase) { if (all.get(b).strong) core = b; b++; }
            if (core < 0) all.get(core = b - 1).strong = true;
            boolean end = b == n;
            int shape = rnd.nextInt(3); // sinks steadily; stays up and drops late; dips in the middle
            float top = (a == 0 ? 2.4f : 1.2f + 1.4f * rnd.nextFloat()) + (float) rnd.nextGaussian() * 0.5f;
            boolean big = rnd.nextBoolean();
            for (int k = a; k < b; k++) {
                Syllable y = all.get(k);
                float x = b - a < 2 ? 0.4f : (k - a) / (float) (b - a - 1), bit = (float) rnd.nextGaussian() * 0.6f;
                float line = top + bit - switch (shape) { case 0 -> 4.2f * x; case 1 -> x < 0.6f ? 1.2f * x : 0.7f + 8 * (x - 0.6f); default -> 4.2f * x + 1.6f * (float) Math.sin(Math.PI * x); };
                if (asks && end) line -= 1.5f; // from below, there is a climb to come
                float s0, mid, when, to;
                if (y.strong) {
                    float up = (big ? 4.6f : 2.9f) + 1.4f * rnd.nextFloat();
                    big = !big;
                    if (k == core) up += 1.2f;
                    s0 = line - 1.2f;
                    mid = line + up;
                    when = 0.3f + 0.2f * rnd.nextFloat();
                    to = line + 0.15f * up;
                    y.longer = k == core ? 1.4f : 1.18f;
                    y.loud = k == core ? 1.06f : 1;
                } else {
                    s0 = line - 0.6f;
                    mid = line - 1.3f;
                    when = 0.5f;
                    to = line - 2;
                    y.longer = 0.8f;
                    y.loud = 0.8f;
                }
                if (k >= core) {
                    float share = (k - core) / (float) (b - core), next = (k + 1 - core) / (float) (b - core); // the tail behind the last stress
                    if (end && asks) {
                        s0 = -2.5f + 9.5f * share * share;
                        to = -2.5f + 9.5f * next * next;
                        mid = k == core ? -3.2f : (s0 + to) / 2 - 0.4f;
                        when = k == core ? 0.35f : 0.5f;
                    } else if (end) {
                        float floor = -5.2f + 1.6f * Math.min(1, level);
                        if (k > core) { s0 = line * (1 - share) + floor * share; mid = s0 * 0.5f + floor * 0.5f; }
                        to = line * (1 - next) + floor * next;
                    } else if (k == b - 1) to = Math.max(to, line) + 2 + 1.5f * rnd.nextFloat(); // more is coming
                }
                if (k == b - 1) y.longer *= end ? 1.4f : 1.25f;
                y.tone = new Tone(keep(s0 * wide * full), keep(mid * wide * full), when, keep(to * wide * full));
            }
            a = b;
        }
        return all.toArray(new Syllable[0]);
    }

    /** Swings beyond this get squeezed softly: nobody's voice cracks. */
    private static float keep(float semis) { return semis > 0 ? 11 * (float) Math.tanh(semis / 11) : 9 * (float) Math.tanh(semis / 9); }

    private void build(Speech.Said said, float quick, float sing, float yell, float scream, Random rnd) {
        String t = said.sounds();
        Syllable[] line = melody(t, said.asks(), sing, said.level(), rnd);
        int n = 0, at = 0, row = 0;
        float slow = (1 + 0.26f * yell + 0.2f * scream) / quick, blur = lady ? 0.08f : 0.22f - 0.1f * yell;
        for (int i = 0; i < t.length(); i++) {
            char c = t.charAt(i);
            int hold = 0;
            while (i + 1 < t.length() && t.charAt(i + 1) == ':') { hold++; i++; }
            if (c == ' ') { at += ms((n > 0 && line[n - 1].breakAfter ? 90 : 18) / quick); row = 0; continue; }
            if (c == ',') { at += ms(150 / quick); row = 0; continue; }
            if (Speech.VOWELS.indexOf(c) >= 0) {
                row = 0;
                Syllable y = line[n++];
                boolean last = n == line.length;
                int len = OVER + ms(98 * y.longer * slow * (float) (0.88 + 0.24 * rnd.nextDouble()) + hold * 85 + (last ? 80 * yell + 130 * scream : 0));
                char from = c, to = c;
                switch (c) { case 'I' -> { from = 'A'; to = 'i'; } case 'Y' -> { from = 'e'; to = 'E'; } case 'W' -> { from = 'a'; to = 'U'; } case 'X' -> { from = 'O'; to = 'i'; } default -> { } }
                if (from != to) len = (int) (len * 1.2f);
                vowels.add(new Vowel(at, len, blur(vowel(from), blur), blur(vowel(to), blur), y.loud, y.tone));
                at += len - OVER;
                continue;
            }
            Short o = sound(c, at, (0.75f + 0.25f / quick) * (row > 0 ? 0.75f : 1) + hold * 1.3f, next(t, i), 1 - 0.25f * yell);
            if (o == null || ++row > 3) continue;
            shorts.add(o);
            at += Math.max(ms(18), o.len - OVER);
        }
        end = at + ms(170); // everything has faded by then
    }

    /** The mouth of the vowel that follows, which k, h and s lean towards. */
    private static float[] next(String t, int i) {
        for (int j = i + 1; j < t.length() && j < i + 4; j++) {
            float[] v = first(t.charAt(j));
            if (v != null) return v;
        }
        return vowel('u');
    }

    /** The library of short sounds. k: how long, h: how much hiss. The hush sounds (sh, s, f, h) are short, soft and round, with a bit of throat in them. */
    private static Short sound(char c, int at, float k, float[] next, float h) {
        return switch (c) {
            case 'm' -> new Short(at, ms(78 * k), at(250, 1000, 2250), 0.55f, 0, 0, 0, 0);
            case 'n' -> new Short(at, ms(70 * k), at(260, 1550, 2550), 0.55f, 0, 0, 0, 0);
            case 'N' -> new Short(at, ms(76 * k), at(270, 2100, 2650), 0.5f, 0, 0, 0, 0);
            case 'w' -> new Short(at, ms(72 * k), at(310, 660, 2250), 0.6f, 0, 0, 0, 0);
            case 'y' -> new Short(at, ms(66 * k), at(290, 2200, 2900), 0.55f, 0, 0, 0, 0);
            case 'r' -> new Short(at, ms(70 * k), at(350, 1120, 1550), 0.6f, 0, 0, 0, 0);
            case 'l' -> new Short(at, ms(70 * k), at(360, 1080, 2650), 0.6f, 0, 0, 0, 0);
            case 'b' -> new Short(at, ms(54 * k), at(260, 820, 2250), 0.42f, 0, 0.1f * h, 800, 900);
            case 'd' -> new Short(at, ms(50 * k), at(260, 1750, 2650), 0.4f, 0, 0.07f * h, 2400, 1500);
            case 'g' -> new Short(at, ms(52 * k), at(260, (next[1] + 2000) / 2, 2300), 0.4f, 0, 0.12f * h, 1800, 1400);
            case 'p' -> new Short(at, ms(44 * k), next, 0, 0.3f, 0.14f * h, 900, 900);
            case 't' -> new Short(at, ms(40 * k), next, 0, 0.2f, 0.14f * h, 2600, 1500);
            case 'k' -> new Short(at, ms(44 * k), next, 0, 0.25f, 0.16f * h, 1600, 1100);
            case 'C' -> new Short(at, ms(50 * k), at(280, 1750, 2400), 0.18f, 0.08f, 0.12f * h, 1700, 900);
            case 'J' -> new Short(at, ms(66 * k), at(280, 1700, 2500), 0.4f, 0, 0.08f * h, 1700, 900);
            case 's' -> new Short(at, ms(54 * k), at(280, 1700, 2500), 0.12f, 0, 0.1f * h, 3000, 1500);
            case 'z' -> new Short(at, ms(74 * k), at(280, 1500, 2500), 0.42f, 0, 0.05f * h, 2900, 1500);
            case 'S' -> new Short(at, ms(56 * k), at(290, 1900, 2450), 0.2f, 0, 0.1f * h, 1600, 800);
            case 'Z' -> new Short(at, ms(74 * k), at(280, 1600, 2400), 0.42f, 0, 0.06f * h, 1600, 800);
            case 'f' -> new Short(at, ms(50 * k), at(280, 1100, 2350), 0.12f, 0.08f, 0.08f * h, 1500, 1800);
            case 'v' -> new Short(at, ms(62 * k), at(270, 1150, 2350), 0.48f, 0, 0.02f, 1500, 1800);
            case 'T' -> new Short(at, ms(60 * k), at(290, 1450, 2550), 0.42f, 0.05f, 0.04f, 2200, 2000);
            case 'h' -> new Short(at, ms(52 * k), next, 0.12f, 0.35f, 0, 0, 0);
            default -> null;
        };
    }

    private static float[] first(char c) { return vowel(switch (c) { case 'I' -> 'A'; case 'Y' -> 'e'; case 'W' -> 'a'; case 'X' -> 'O'; default -> c; }); }
    private static float[] at(float a, float b, float c) { return new float[]{a, b, c}; }
    private static int ms(float t) { return (int) (t * RATE / 1000); }
    private static float[] blur(float[] v, float by) { return at(v[0] + (540 - v[0]) * by, v[1] + (1450 - v[1]) * by, v[2] + (2500 - v[2]) * by); }

    /** Writes the next n samples (softly: a talking voice is around 0.2 at its loudest); quiet after its end. */
    public void render(float[] out, int n) {
        for (int i = 0; i < n; i++) {
            if (done >= total || fade >= 0 && done >= fade) {
                done = total;
                java.util.Arrays.fill(out, i, n, 0);
                return;
            }
            if (done % STEP == 0) control();
            phase += pitch * (1 + jitter) / RATE;
            if (phase >= 1) { // no two swings of the throat are quite the same
                phase -= 1;
                jitter = (float) (rnd.nextGaussian() * 0.006);
                shimmer += 0.5f * ((float) (1 + rnd.nextGaussian() * 0.06) - shimmer);
            }
            // opens and closes in soft curves, closing a bit quicker, then rests
            double u = phase;
            float g = u < opens ? (float) (0.5 - 0.5 * Math.cos(Math.PI * u / opens)) : u >= shuts ? 0 : lady ? (float) (0.5 + 0.5 * Math.cos(Math.PI * (u - opens) / (shuts - opens))) : (float) Math.cos(Math.PI / 2 * (u - opens) / (shuts - opens));
            float open = g;
            g = (g - 0.34f) * shimmer;
            l1 += cut * (g - l1);
            float before = l2;
            l2 += cut * (l1 - l2);
            float edge = (l2 - before) * (RATE / (2 * (float) Math.PI * 420)); // what carries the vowels
            noise += 0.001f * (noiseTo - noise);
            float white = (rnd.nextFloat() * 2 - 1) * noise;
            n1 += 0.5f * (white - n1);
            float throat = lady ? l2 * 0.1f + edge * 1.25f : l2 * 0.5f + edge * 0.9f, blow = n1 * (0.25f + 0.75f * open) * 0.42f;
            // two mouths side by side: the vowel's and the short sound's
            float y = r3.run(r2.run(r1.run((throat + blow * air * 0.5f) * voice.x)))
                    + 1.35f * q3.run(q2.run(q1.run(throat * voiceS.x + blow * (breathS.x * (0.4f + 0.6f * air) + 0.3f * air * voiceS.x)))) + rh.run(white) * hiss.x * 0.23f;
            // the rumble below and the sharp top above go
            hp += 0.03f * (y - hp);
            y -= hp;
            top1 += topCut * (y - top1);
            top2 += topCut * (top1 - top2);
            y = top2;
            // "oo" and "ah" about equally loud, evened out slowly
            env += (y * y > env ? 0.006f : 0.0002f) * (y * y - env); // hears a loud start at once
            evenNow += (even < evenNow ? 0.02f : 0.0008f) * (even - evenNow);
            y *= evenNow * style.loud;
            if (done < 240) y *= done / 240f;
            int end = fade >= 0 ? Math.min(fade, total) : total;
            if (end - done < FADE) { float e = (end - done) / (float) FADE; y *= e * e * (3 - 2 * e); }
            out[i] = y;
            done++;
        }
    }

    private void control() {
        float yell = Math.min(2, level);
        while (v < vowels.size() && done >= vowels.get(v).at + vowels.get(v).len) v++;
        while (s < shorts.size() && done >= shorts.get(s).at + shorts.get(s).len) s++;
        Vowel a = v < vowels.size() ? vowels.get(v) : null;
        // the vowel: swells and sinks; its mouth is on the way there before it is heard
        float want = 0;
        if (a != null) {
            float x = Math.max(0, (done - a.at) / (float) a.len);
            if (done >= a.at) want = a.strong * (0.8f + 0.2f * (float) Math.sin(Math.PI * Math.min(1, x + 0.2f))) * Math.min(1, (a.at + a.len - done) / (float) OVER + 0.1f);
            float slide = Math.max(0, Math.min(1, (x - 0.3f) / 0.5f));
            // while a short sound is on, the vowel leans towards it: it comes out of it and goes into the next
            float[] by = s < shorts.size() && shorts.get(s).at <= done ? shorts.get(s).mouth : null;
            float lean = by == null ? 0 : 0.45f;
            for (int i = 0; i < 3; i++) {
                float to = a.from[i] + (a.to[i] - a.from[i]) * slide;
                if (by != null) to += (by[i] - to) * lean;
                (i == 0 ? f1 : i == 1 ? f2 : f3).to(to);
            }
            tune.to(a.tone.at(Math.min(1, x)) * (0.55f + 0.45f * noiseTo)); // many voices sliding about at once smear into a blur: in a crowd they swing about half as far
        }
        voice.to(want);
        // the short sounds: several can overlap, the louder one leads
        float vs = 0, bs = 0, hs = 0;
        for (int i = s; i < shorts.size() && shorts.get(i).at <= done; i++) {
            Short o = shorts.get(i);
            float bell = (float) Math.sin(Math.PI * Math.min(1, Math.max(0, (done - o.at) / (float) o.len)));
            if (bell <= 0 || done >= o.at + o.len) continue;
            bell = (float) Math.sqrt(bell);
            vs = Math.max(vs, o.voice * bell);
            bs = Math.max(bs, o.breath * bell);
            if (o.hiss * bell > hs) { hs = o.hiss * bell; rh.set(o.hissAt, Math.max(600, o.hissWide)); }
            s1.to(o.mouth[0]);
            s2.to(o.mouth[1]);
            s3.to(o.mouth[2]);
        }
        voiceS.to(vs);
        breathS.to(bs);
        hiss.to(hs);
        // the pitch wanders: a slow drift, a quicker tremble, and only a hint of vibrato
        wander += 0.004f * ((float) rnd.nextGaussian() * 0.35f - wander);
        wander2 += 0.03f * ((float) rnd.nextGaussian() * 0.09f - wander2);
        wob += 2 * Math.PI * (4.6 + 8 * wander) * STEP / RATE;
        pitch = Math.min(820, base * (float) Math.pow(2, tune.x / 12)) * (1 + wander + wander2 + (lady ? 0.011f : 0.006f) * (float) Math.sin(wob));
        cut = 1 - (float) Math.exp(-2 * Math.PI * Math.min(5000, pitch * bright) / RATE);
        // a mouth is never still
        float open = f1.x * mouth * (1 + 0.07f * yell + 1.5f * wander2);
        if (lady) open = Math.max(open, pitch * 1.06f); // sung high, the mouth opens with the pitch: without it "ee" and "oo" turn thin and sharp
        r1.set(open, (lady ? 150 : 110 + 25 * yell) * style.wide);
        r2.set(f2.x * mouth * (1 + wander), 150 * style.wide);
        r3.set(f3.x * mouth, 260 * style.wide);
        q1.set(s1.x * mouth, 120 * style.wide);
        q2.set(s2.x * mouth, 170 * style.wide);
        q3.set(s3.x * mouth, 260 * style.wide);
        float rms = (float) Math.sqrt(env);
        even = 0.09f / (float) Math.pow(Math.max(rms, 0.012f), 0.75) * 0.6f;
    }
}
