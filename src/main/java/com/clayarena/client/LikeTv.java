package com.clayarena.client;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.gui.Font;
import net.minecraft.client.renderer.MultiBufferSource;

import java.util.Locale;

/**
 * The like tracker, see-through over the live picture, for a screen of any shape: the likes at the top, the drop
 * party's meter and the way to the record at the bottom; on a long line of TVs the likes on the left, the two bars on the right.
 * It knows nothing about which block or tape asks for it.
 */
public final class LikeTv {
    private LikeTv() {}

    private static final int PINK = 0xFF2E93, VIOLET = 0x8A00FF, ORANGE = 0xFF7A00, GREEN = 0x00A878, GOLD = 0xFFFFE27A, WHITE = 0xFFFFFFFF, ROSE = 0xFFFFB3DA;
    private static long total, goal = 1, party, step;
    /** The record is only known rounded. */
    private static boolean about;
    /** The numbers on the screen run after the real ones. */
    private static double shown = -1, shownParty;
    private static long at;

    public static void set(long all, long record, boolean rounded, long sinceMark, long markToMark) {
        if (shown < 0 || all < shown) shown = all; // the first word from the server, or another count
        if (sinceMark < shownParty || step == 0) shownParty = step == 0 ? sinceMark : 0; // the mark was passed: from 0 again
        total = all;
        goal = Math.max(1, record);
        about = rounded;
        party = sinceMark;
        step = markToMark;
    }

    static void draw(PoseStack ps, MultiBufferSource buf, Font font, double w, double h, long now) {
        if (w <= 0.05 || h <= 0.05) return;
        double k = at == 0 ? 1 : 1 - Math.exp(-Math.min(1000, now - at) / 400.0); // (several of these TVs: the first one moves it)
        at = now;
        shown = total - shown < 1 ? total : shown + (total - shown) * k;
        shownParty = party - shownParty < 1 ? party : shownParty + (party - shownParty) * k;
        long count = Math.max(0, (long) shown), since = Math.max(0, (long) shownParty);
        boolean meter = step > 0;
        if (w > h * 2.6) {
            double left = w * 0.42, mid = -w / 2 + left / 2, bars = w - left, x = w / 2 - bars / 2;
            likes(ps, buf, font, count, mid, 0, left, h * 0.97, 0.6, now);
            if (meter) party(ps, buf, font, since, x, h * 0.245, bars, h * 0.46);
            record(ps, buf, font, count, x, meter ? -h * 0.245 : 0, bars, h * (meter ? 0.46 : 0.97));
            return;
        }
        likes(ps, buf, font, count, 0, h * 0.4, w, h * 0.2, 0.72, now);
        if (meter) party(ps, buf, font, since, 0, -h * 0.315, w, h * 0.11);
        record(ps, buf, font, count, 0, -h * 0.435, w, h * 0.11);
    }

    /** The number and right behind it, on the same line, what it counts. */
    private static void likes(PoseStack ps, MultiBufferSource buf, Font font, long n, double x, double y, double w, double tall, double part, long now) {
        ArenaTvClient.fade(ps, buf, x - w / 2, x + w / 2, y, tall, 0xA0 << 24 | PINK, 0xA0 << 24 | VIOLET);
        String word = n >= goal ? " \u2605" : " LIKES";
        double most = w * 0.94, high = tall * part, wide = width(font, full(n)), all = wide + font.width(word) * 0.6, k = Math.min(high / 9, most / all), x0 = x - all * k / 2;
        digits(ps, buf, font, n, x0 + wide * k / 2, y, k * 9, most, WHITE);
        // (smaller, but standing on the same line as the digits)
        ArenaTvClient.rainbow(ps, buf, font, word, x0 + wide * k + font.width(word) * 0.3 * k, y - k * 1.2, k * 5.4, most, now, 0.14f, 0.05f);
    }

    private static void party(PoseStack ps, MultiBufferSource buf, Font font, long since, double x, double y, double w, double tall) {
        bar(ps, buf, x, y, w, tall, (double) since / step, ORANGE, GREEN);
        ArenaTvClient.text(ps, buf, font, "DROP PARTY IN", x - w * 0.47, y, tall * 0.48, w * 0.4, -1, GOLD);
        digits(ps, buf, font, Math.max(0, step - since), x + w * 0.14, y, tall * 0.56, w * 0.32, WHITE);
        ArenaTvClient.text(ps, buf, font, "LIKES", x + w * 0.47, y, tall * 0.42, w * 0.14, 1, ROSE);
    }

    private static void record(PoseStack ps, MultiBufferSource buf, Font font, long n, double x, double y, double w, double tall) {
        double part = (double) n / goal, size = Math.min(tall, w * 0.12);
        bar(ps, buf, x, y, w, tall, part, VIOLET, PINK);
        ArenaTvClient.text(ps, buf, font, "CURRENT RECORD  " + (about ? round(goal) : full(goal)), x - w * 0.47, y, size * 0.48, w * 0.68, -1, GOLD);
        // (cut, not rounded: never 100% too early)
        String share = part >= 1 ? "BEATEN!" : String.format(Locale.US, part < 0.1 ? "%.2f%%" : "%.1f%%", part < 0.1 ? Math.floor(part * 10000) / 100 : Math.floor(part * 1000) / 10);
        ArenaTvClient.text(ps, buf, font, share, x + w * 0.47, y, size * 0.6, w * 0.22, 1, GOLD);
    }

    /** The done part and the rest side by side, never one over the other. */
    private static void bar(PoseStack ps, MultiBufferSource buf, double x, double y, double w, double tall, double part, int left, int right) {
        double x0 = x - w / 2, to = x0 + w * Math.max(0, Math.min(1, part));
        if (to > x0) ArenaTvClient.fade(ps, buf, x0, to, y, tall * 0.92, 0xD0 << 24 | left, 0xD0 << 24 | right);
        if (to < x + w / 2) ArenaTvClient.fade(ps, buf, to, x + w / 2, y, tall * 0.92, 0x70 << 24 | 0x1A0030, 0x70 << 24 | 0x1A0030);
    }

    private static String full(long n) { return String.format(Locale.US, "%,d", n); }

    /** A number only known rounded, as it was published: "1.3 BILLION", without digits nobody has counted. */
    private static String round(long n) {
        if (n < 1_000_000) return full(n);
        boolean billion = n >= 1_000_000_000;
        return new java.text.DecimalFormat("#,##0.##", java.text.DecimalFormatSymbols.getInstance(Locale.US)).format(n / (billion ? 1e9 : 1e6)) + (billion ? " BILLION" : " MILLION");
    }

    private static double width(Font font, String s) {
        double wide = 0;
        for (int i = 0; i < s.length(); i++) wide += font.width(s.substring(i, i + 1));
        return wide;
    }

    /** A number that keeps changing, centred, digit by digit: as one piece of text every new value would be painted into the text sheets again. */
    private static void digits(PoseStack ps, MultiBufferSource buf, Font font, long n, double x, double y, double height, double most, int argb) {
        String s = full(n);
        double wide = width(font, s), k = Math.min(height / 9, most / wide), left = x - wide * k / 2;
        for (int i = 0; i < s.length(); i++) {
            String c = s.substring(i, i + 1);
            ArenaTvClient.text(ps, buf, font, c, left, y, k * 9, 1000, -1, argb);
            left += font.width(c) * k;
        }
    }
}
