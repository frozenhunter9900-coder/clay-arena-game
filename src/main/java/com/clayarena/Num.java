package com.clayarena;

/** Numbers without a cap: kept finite, and written short enough for a name tag. */
public final class Num {
    private Num() {}

    /** Far past anything a stream can build up, and small enough that two of them multiplied still are a number. */
    static final double MOST = 1e100;
    private static final String[] UNITS = {"", "K", "M", "B", "T", "Qa", "Qi", "Sx", "Sp", "Oc", "No", "Dc"};

    /** Never infinite, never NaN (that one becomes otherwise). */
    static double ok(double x, double otherwise) { return Double.isNaN(x) ? otherwise : Math.max(-MOST, Math.min(MOST, x)); }

    /** 0 to 9,999 as they are, then 12.3K, 4.56M, 789B, 1.20T, Qa, Qi, Sx, Sp, Oc, No, Dc, and 1.23e40 after that: written the same way as in the Discord bot (discord/numbers.mjs). */
    public static String big(double x) {
        x = ok(x, 0);
        if (x < 0) return "-" + big(-x);
        if (Math.round(x) < 10_000) return String.format(java.util.Locale.ROOT, "%,d", Math.round(x));
        x = Math.max(x, 10_000);
        int e = (int) Math.floor(Math.log10(x) + 1e-12), unit = e / 3;
        if (unit >= UNITS.length) return cut(x / Math.pow(10, e), 2) + "e" + e;
        return cut(x / Math.pow(1000, unit), 2 - e % 3) + UNITS[unit];
    }

    /** Never rounded up: 999,999 is 999K. */
    private static String cut(double x, int decimals) {
        double f = Math.pow(10, decimals), r = Math.floor(x * f * (1 + 1e-12)) / f;
        return String.format(java.util.Locale.ROOT, "%." + decimals + "f", r);
    }

    /** For JSON: a whole number, also past what a long can hold. */
    static Number whole(double x) {
        x = ok(x, 0);
        if (Math.abs(x) < 9e15) return Math.round(x);
        return Math.rint(x);
    }
}
