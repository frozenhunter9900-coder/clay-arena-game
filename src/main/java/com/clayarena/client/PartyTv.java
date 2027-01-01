package com.clayarena.client;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.gui.Font;
import net.minecraft.client.renderer.MultiBufferSource;

/** The drop party on every TV, see-through over whatever it shows: a banner in the free part of the picture, or a page of its own on the page TVs. Nothing in it moves but the clock. */
public final class PartyTv {
    private PartyTv() {}

    private static final int WAITING = 1, COUNTDOWN = 2, OPEN = 3;
    private static final int LEFT = 0xFF7A00, RIGHT = 0x00A878, GOLD = 0xFFFFD75A, WHITE = 0xFFFFFFFF;
    private static int stage, seconds;
    private static String places = "";
    private static boolean named;
    private static long heard;

    public static void set(int s, int sec, String where, boolean byName) {
        stage = s;
        seconds = sec;
        places = where;
        named = byName;
        heard = System.currentTimeMillis();
    }

    /** (The server says it every second: silence means it is over, or another world.) */
    static boolean on(long now) { return stage != 0 && now - heard < 5000; }

    private static String head(long now) {
        long left = Math.max(0, seconds - (now - heard) / 1000);
        String clock = String.format("%d:%02d", left / 60, left % 60);
        return stage == OPEN ? "DROP PARTY  " + clock + " LEFT" : stage == COUNTDOWN ? "DROP PARTY IN " + clock : "DROP PARTY COMING UP";
    }

    private static String how() { return stage == WAITING ? "In Extraction after this match" : named ? "!join to go in, then say a place to run there" : "!join to go in"; }

    /** For a long line of TVs. */
    static java.util.List<String> words(long now) { return java.util.List.of(head(now), places.isEmpty() ? "Loot for everybody!" : places, how()); }

    /** page: the whole screen; else a banner. crowded: the clock and the gifts have less room on this TV. */
    static void draw(PoseStack ps, MultiBufferSource buf, Font font, double w, double h, long now, boolean page, boolean crowded) {
        if (!on(now) || w <= 0.05 || h <= 0.05) return;
        if (page) {
            page(ps, buf, font, w, h, now);
            return;
        }
        double y = h * (crowded ? -0.11 : -0.155), tall = h * (crowded ? 0.14 : 0.165), line = tall / 3;
        strip(ps, buf, w, y, tall);
        ArenaTvClient.text(ps, buf, font, head(now), 0, y + line * 0.93, line * 1.05, w * 0.94, 0, GOLD);
        ArenaTvClient.text(ps, buf, font, places.isEmpty() ? "Loot for everybody!" : places, 0, y - line * 0.08, line * 0.78, w * 0.94, 0, WHITE);
        ArenaTvClient.text(ps, buf, font, how(), 0, y - line * 0.98, line * 0.7, w * 0.94, 0, WHITE);
    }

    /** Orange into green, clear enough to see the picture through it, with a thin gold edge. */
    private static void strip(PoseStack ps, MultiBufferSource buf, double w, double y, double tall) {
        ArenaTvClient.fade(ps, buf, -w / 2, w / 2, y, tall, 0x90 << 24 | LEFT, 0x90 << 24 | RIGHT);
        for (int side = -1; side <= 1; side += 2) ArenaTvClient.fade(ps, buf, -w / 2, w / 2, y + side * tall / 2, tall * 0.035, 0xE0FFD75A, 0x60FFD75A);
    }

    private static void page(PoseStack ps, MultiBufferSource buf, Font font, double w, double h, long now) {
        double top = h * 0.17;
        strip(ps, buf, w, h / 2 - top / 2, top);
        ArenaTvClient.text(ps, buf, font, head(now), 0, h / 2 - top / 2, top * 0.6, w * 0.92, 0, GOLD);
        String[] where = places.isEmpty() ? new String[]{"Loot for everybody!", "Okay gear, and lots of it"} : places.split(", ");
        int n = where.length, rows = n > 6 ? (n + 1) / 2 : n; // many places: two columns
        double foot = h * 0.24, line = Math.min((h - top - foot) / rows, h * 0.14), y0 = h / 2 - top - ((h - top - foot) - line * rows) / 2;
        for (int i = 0; i < n; i++) {
            boolean two = rows < n;
            double y = y0 - line * (i % rows + 0.5), x = two ? (i < rows ? -w / 4 : w / 4) : 0;
            if (i < rows) ArenaTvClient.fade(ps, buf, -w / 2, w / 2, y, line * 0.86, 0x70 << 24 | LEFT, 0x40 << 24 | RIGHT);
            ArenaTvClient.text(ps, buf, font, where[i], x, y, line * 0.55, w * (two ? 0.44 : 0.9), 0, WHITE);
        }
        String[] below = stage == WAITING ? new String[]{"In Extraction", "after this match"} : named ? new String[]{"!join to go in", "Say a place to run there"} : new String[]{"!join to go in", "!extract to keep it"};
        for (int i = 0; i < 2; i++) ArenaTvClient.text(ps, buf, font, below[i], 0, -h / 2 + foot * (i == 0 ? 0.68 : 0.27), foot * 0.3, w * 0.92, 0, i == 0 ? GOLD : WHITE);
    }
}
