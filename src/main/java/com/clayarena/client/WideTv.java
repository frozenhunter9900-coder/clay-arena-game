package com.clayarena.client;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.gui.Font;
import net.minecraft.client.renderer.MultiBufferSource;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * The overlays on a long line of TVs: a title at the left, the clock at the right, and everything else runs along
 * in between in one to six lines, as high as the line of TVs allows. What fits stands still.
 */
final class WideTv {
    private WideTv() {}

    /** From this shape on (width : height). */
    static final double FROM = 2.6;
    /** Font pixels a second, between two things, and between the pieces of one (a fight, a name and its wins). */
    private static final double SPEED = 42;
    private static final float GAP = 18, NEAR = 6;

    /** with: belongs to the piece before it, so they stay on one line. */
    private record Seg(String text, int color, boolean with) {
        Seg(String text, int color) { this(text, color, false); }
    }

    /** From the start of a line to each piece's start, and at the end the length of it all. */
    private static double[] places(Font font, List<Seg> segs) {
        double[] at = new double[segs.size() + 1];
        for (int i = 0; i < segs.size(); i++) at[i + 1] = at[i] + ArenaTvClient.wide(font, segs.get(i).text) + (i + 1 < segs.size() ? segs.get(i + 1).with ? NEAR : GAP : 0);
        return at;
    }

    private static final int WHITE = 0xFFFFFFFF, GOLD = 0xFFFFE27A, RED = 0xFFFF7A7A, BLUE = 0xFF7AC0FF, GREEN = 0xFF6CFF8C, DIM = 0xFFB0B0C8;

    /** What goes on a TV that isn't about square: its title, the pieces in their order, the two colors, and whether the clock belongs to it. */
    private record Words(String title, List<Seg> run, int left, int right, boolean clock) {}

    private static Words words(long now, int jobs) {
        List<Seg> run = new ArrayList<>();
        boolean party = PartyTv.on(now), battle = ArenaTvClient.battle();
        String title = null;
        if (party) {
            title = "DROP PARTY";
            for (String s : PartyTv.words(now)) run.add(new Seg(s, run.isEmpty() ? GOLD : WHITE));
        }
        int left = 0xFF4A00, right = 0xC000FF;
        if ((jobs & ArenaTvClient.CARD) != 0) {
            if (battle) teams(run);
            else card(run, now);
            if (title == null) title = battle ? ArenaTvClient.mode : "FIGHT CARD";
        }
        if ((jobs & ArenaTvClient.CLOCK) != 0) {
            clock(run, battle, (jobs & ArenaTvClient.CARD) == 0);
            if (title == null) title = ArenaTvClient.mode.isEmpty() ? "CLAY SOLDIERS" : ArenaTvClient.mode;
        }
        if ((jobs & ArenaTvClient.BOARD) != 0) {
            board(run, battle);
            if (title == null) title = battle ? "MOST KNOCKOUTS" : "TOP 10 WINS";
            left = 0xFF6A00;
            right = 0xFF0080;
        }
        if ((jobs & (ArenaTvClient.ADS | ArenaTvClient.HOWTO)) != 0 && !party) {
            List<TvAds.Page> pages = TvAds.pages((jobs & ArenaTvClient.ADS) != 0, (jobs & ArenaTvClient.HOWTO) != 0, now, ArenaTvClient.onlyPage);
            for (TvAds.Page p : pages) {
                run.add(new Seg("\u2605 " + p.title() + " \u2605", GOLD));
                for (TvAds.Line l : p.lines()) {
                    if (!l.cmd().isEmpty()) run.add(new Seg(l.cmd(), 0xFF9FE8E8));
                    run.add(new Seg(l.text(), WHITE, !l.cmd().isEmpty()));
                }
            }
            title = (jobs & ArenaTvClient.ADS) != 0 ? "NEWS" : "HOW TO PLAY";
            left = 0x5865F2;
        }
        boolean clock = (jobs & (ArenaTvClient.CLOCK | ArenaTvClient.CARD | ArenaTvClient.BOARD)) != 0;
        return title == null ? null : new Words(title, run, left, right, clock);
    }

    /** alone: no camera behind it. With one, the words keep to a strip along the bottom, unless the TV is so long that there is no picture to see anyway. */
    static void draw(PoseStack ps, MultiBufferSource buf, Font font, double w, double h, long now, int jobs, boolean alone) {
        if (w <= 0.05 || h <= 0.05) return;
        Words it = words(now, jobs);
        if (it == null) return;
        if ((jobs & ArenaTvClient.CLOCK) != 0) ArenaTvClient.drops(ps, buf, font, w, h, now);
        double strip = alone || w / h > BARE ? h : h * 0.22;
        ps.pushPose();
        ps.translate(0, (strip - h) / 2, 0);
        line(ps, buf, font, w, strip, now, it);
        ps.popPose();
    }

    /** From this shape on the words take all of it, camera or not. */
    private static final double BARE = 8;

    private static void line(PoseStack ps, MultiBufferSource buf, Font font, double w, double h, long now, Words it) {
        List<Seg> run = it.run;
        String title = it.title;
        int left = it.left, right = it.right;
        boolean clock = it.clock;
        double shape = w / h;
        int rows = (int) Math.max(1, Math.min(6, Math.round(20 / shape))); // so many that about 160 font pixels fit into each
        double line = h / rows, size = line * 0.62, big = h * Math.min(0.62, 0.8 / Math.sqrt(rows));
        double head = Math.min(w * 0.24, font.width(title) * big / 9 * 1.15), tail = clock ? Math.min(w * 0.16, font.width(ArenaTvClient.clockText(now)) * big / 9 * 1.3) : 0;
        ArenaTvClient.fade(ps, buf, -w / 2, -w / 2 + head, 0, h, 0xC0 << 24 | left, 0xC0 << 24 | right);
        ArenaTvClient.rainbow(ps, buf, font, title.toUpperCase(Locale.ROOT), -w / 2 + head / 2, 0, big, head * 0.92, now, 0.10f, 0.10f);
        ArenaTvClient.fade(ps, buf, -w / 2 + head, w / 2 - tail, 0, h, 0x70 << 24 | mid(left), 0x70 << 24 | mid(right));
        if (clock) {
            ArenaTvClient.fade(ps, buf, w / 2 - tail, w / 2, 0, h, 0xC0 << 24 | right, 0xC0 << 24 | left);
            ArenaTvClient.text(ps, buf, font, ArenaTvClient.clockText(now), w / 2 - tail / 2, 0, big, tail * 0.92, 0, WHITE);
        }
        double x0 = -w / 2 + head + line * 0.15, x1 = w / 2 - tail - line * 0.15;
        // the pieces go one after the other into the lines, so each line is about as long as the next
        List<List<Seg>> lines = new ArrayList<>();
        for (int i = 0; i < rows; i++) lines.add(new ArrayList<>());
        double[] at = places(font, run);
        int to = 0;
        for (int i = 0; i < run.size(); i++) {
            if (!run.get(i).with) to = Math.min(rows - 1, (int) (at[i] / Math.max(1, at[run.size()]) * rows));
            lines.get(to).add(run.get(i));
        }
        lines.removeIf(List::isEmpty); // few and long pieces: the lines stand around the middle
        for (int i = 0; i < lines.size(); i++) run(ps, buf, font, lines.get(i), x0, x1, line * ((lines.size() - 1) / 2.0 - i), size, now);
    }

    // ---- a TV that is much higher than wide: the pieces under each other

    /** From this shape on (height : width). */
    static final double TALL = 1.7;

    static void tall(PoseStack ps, MultiBufferSource buf, Font font, double w, double h, long now, int jobs, boolean alone) {
        if (w <= 0.05 || h <= 0.05) return;
        Words it = words(now, jobs);
        if (it == null) return;
        double all = alone ? h : h * 0.45, top = -h / 2 + all, head = w * 0.24, foot = it.clock ? w * 0.3 : 0, row = w * 0.17, size = row * 0.66, room = all - head - foot;
        ArenaTvClient.fade(ps, buf, -w / 2, w / 2, top - head / 2, head, 0xC0 << 24 | it.left, 0xC0 << 24 | it.right);
        ArenaTvClient.rainbow(ps, buf, font, it.title.toUpperCase(Locale.ROOT), 0, top - head / 2, head * 0.62, w * 0.92, now, 0.10f, 0.10f);
        if (it.clock) {
            ArenaTvClient.fade(ps, buf, -w / 2, w / 2, -h / 2 + foot / 2, foot, 0xC0 << 24 | it.right, 0xC0 << 24 | it.left);
            ArenaTvClient.text(ps, buf, font, ArenaTvClient.clockText(now), 0, -h / 2 + foot / 2, foot * 0.68, w * 0.92, 0, WHITE);
        }
        ArenaTvClient.fade(ps, buf, -w / 2, w / 2, top - head - room / 2, room, 0x70 << 24 | mid(it.left), 0x70 << 24 | mid(it.right));
        // what belongs together stays in one row if it fits without getting small
        List<List<Seg>> rows = new ArrayList<>();
        for (int i = 0; i < it.run.size(); ) {
            int to = i + 1;
            while (to < it.run.size() && it.run.get(to).with) to++;
            List<Seg> one = it.run.subList(i, to);
            if (places(font, one)[one.size()] * size / 9 * 0.7 <= w * 0.94) rows.add(one);
            else for (Seg s : one) rows.add(List.of(s));
            i = to;
        }
        if (rows.isEmpty() || room < row) return;
        double long_ = rows.size() * row, y0 = top - head;
        boolean still = long_ <= room;
        if (!still) long_ += row; // a gap between the end and the start
        double up = still ? 0 : now / 1000.0 * w * 0.16 % long_;
        for (int i = 0; i < rows.size(); i++) {
            double y = i * row - up;
            if (y < 0 && !still) y += long_;
            if (y < 0 || y + row > room + 1e-6) continue;
            List<Seg> one = rows.get(i);
            double[] at = places(font, one);
            double k = Math.min(size / 9, w * 0.94 / Math.max(1, at[one.size()]));
            for (int j = 0; j < one.size(); j++) ArenaTvClient.text(ps, buf, font, one.get(j).text, (at[j] - at[one.size()] / 2) * k, y0 - y - row / 2, k * 9, 1e6, -1, one.get(j).color);
        }
    }

    private static int mid(int c) { return ArenaTvClient.mix(c, 0x000000, 0.6); }

    private static void clock(List<Seg> run, boolean battle, boolean names) {
        if (battle) {
            run.add(new Seg(ArenaTvClient.red, RED));
            run.add(new Seg(ArenaTvClient.blue, BLUE));
            if (!ArenaTvClient.winner.isEmpty()) run.add(new Seg(ArenaTvClient.winner, GOLD));
        } else if (ArenaTvClient.phase == 3 && ArenaTvClient.winner.length() > 1) {
            run.add(new Seg("\u2605 WINNER: " + ArenaTvClient.winner.substring(1) + " \u2605", ArenaTvClient.winner.charAt(0) == '0' ? RED : BLUE));
        } else if (names && !(ArenaTvClient.red.isEmpty() && ArenaTvClient.blue.isEmpty())) {
            run.add(new Seg(ArenaTvClient.red, RED));
            run.add(new Seg("VS", GOLD, true));
            run.add(new Seg(ArenaTvClient.blue, BLUE, true));
        }
        for (String g : ArenaTvClient.givers()) run.add(new Seg("\u2666 " + g, 0xFFFF8AD8));
    }

    private static void teams(List<Seg> run) {
        for (int i = 0; i < ArenaTvClient.card.size() && i < 20; i++) {
            String n = ArenaTvClient.card.get(i);
            if (!n.isEmpty() && i % 10 < 5) run.add(new Seg(n, i < 10 ? RED : BLUE));
        }
    }

    private static void card(List<Seg> run, long now) {
        int fights = ArenaTvClient.card.size() / 2, at = ArenaTvClient.won.indexOf('-');
        if (at < 0) at = fights;
        if (fights == 0) run.add(new Seg("WAITING FOR FIGHTERS", GOLD));
        for (int i = at; i < fights; i++) { // what is over is over: there is more room for what comes
            if (i == fights - 1 && !ArenaTvClient.event.isEmpty() && !ArenaTvClient.event.startsWith("=")) run.add(new Seg("\u2605 " + ArenaTvClient.event.toUpperCase(Locale.ROOT) + " \u2605", 0xFFFF9AE8));
            run.add(new Seg(i == at ? ArenaTvClient.live ? "NOW" : "NEXT" : String.valueOf(i + 1), GOLD));
            run.add(new Seg(ArenaTvClient.card.get(i * 2).replace("\n", ", "), RED, true));
            run.add(new Seg("vs", WHITE, true));
            run.add(new Seg(ArenaTvClient.card.get(i * 2 + 1).replace("\n", ", "), BLUE, true));
        }
        if (ArenaTvClient.pool.isEmpty()) return;
        run.add(new Seg("THE POOL", 0xFFC8A0FF));
        for (int i = 0; i < Math.min(16, ArenaTvClient.pool.size()); i++) run.add(new Seg((i + 1) + " " + ArenaTvClient.pool.get(i), i < 8 ? GOLD : WHITE, i == 0));
    }

    private static void board(List<Seg> run, boolean battle) {
        List<String> b = ArenaTvClient.boardWins, s = ArenaTvClient.boardStats;
        if (b.size() < 3) run.add(new Seg(battle ? "nobody yet" : "no wins yet", DIM));
        for (int i = 0; i * 3 + 2 < b.size() && i < 10; i++) {
            String n = b.get(i * 3 + 1);
            run.add(new Seg((i + 1) + "  " + b.get(i * 3), i == 0 ? GOLD : i == 1 ? 0xFFE8F4FF : i == 2 ? 0xFFFFB27A : WHITE));
            run.add(new Seg(n + (battle ? " KO" : n.equals("1") ? " win" : " wins"), GREEN, true));
        }
        for (int i = 0; i * 3 + 2 < s.size() && i < 8; i++) {
            if (s.get(i * 3 + 1).isEmpty()) continue;
            run.add(new Seg("\u2605 " + s.get(i * 3), 0xFFFF9AE8));
            run.add(new Seg(s.get(i * 3 + 1) + "  " + s.get(i * 3 + 2), WHITE, true));
        }
    }

    /** One line: it stands in the middle if it fits, else it runs from right to left without an end. */
    private static void run(PoseStack ps, MultiBufferSource buf, Font font, List<Seg> segs, double x0, double x1, double y, double size, long now) {
        if (segs.isEmpty()) return;
        double k = size / 9, room = (x1 - x0) / k;
        double[] place = places(font, segs);
        double all = place[segs.size()];
        if (room < 10) return;
        if (all <= room) {
            for (int i = 0; i < segs.size(); i++) ArenaTvClient.text(ps, buf, font, segs.get(i).text, x0 + ((room - all) / 2 + place[i]) * k, y, size, 1e6, -1, segs.get(i).color);
            return;
        }
        all += 2 * GAP; // a little more between the end and the start
        for (double from = -(now / 1000.0 * SPEED % all); from < room; from += all) strip(ps, buf, font, segs, place, from, room, x0, y, size);
    }

    /** The pieces from there on (font pixels), as far as they are inside 0 to room. */
    private static void strip(PoseStack ps, MultiBufferSource buf, Font font, List<Seg> segs, double[] place, double from, double room, double x0, double y, double size) {
        double k = size / 9;
        for (int i = 0; i < segs.size(); i++) {
            Seg s = segs.get(i);
            double x = from + place[i], wide = ArenaTvClient.wide(font, s.text);
            if (x >= room) break;
            if (x + wide <= 0) continue;
            if (x >= 0 && x + wide <= room) {
                ArenaTvClient.text(ps, buf, font, s.text, x0 + x * k, y, size, 1e6, -1, s.color);
                continue;
            }
            for (String one : EmotePics.clusters(s.text)) { // at an edge letter by letter: the same few letters again and again, not a new text in every picture
                float cw = ArenaTvClient.wide(font, one);
                if (x >= 0 && x + cw <= room && !one.isBlank()) ArenaTvClient.text(ps, buf, font, one, x0 + x * k, y, size, 1e6, -1, s.color);
                x += cw;
            }
        }
    }

    // ---- news and commands on a normal TV without a camera: one page at a time, big; what is too long runs through

    /** A long line stands still this long before it runs, and after it (ms). */
    private static final long STILL = 1500, REST = 2000;
    private static final int LIT = 0xFFFFE27A;

    static void pages(PoseStack ps, MultiBufferSource buf, Font font, double w, double h, long now, List<TvAds.Page> pages) {
        if (w <= 0.05 || h <= 0.05 || pages.isEmpty()) return;
        long[] times = new long[pages.size()];
        long all = 0;
        for (int i = 0; i < times.length; i++) all += times[i] = time(font, w, h, pages.get(i));
        long age = now % all;
        int at = 0;
        while (age >= times[at]) age -= times[at++];
        TvAds.Page page = pages.get(at);
        int[] c = ArenaTvClient.AD_COLORS[at % ArenaTvClient.AD_COLORS.length];
        double head = h * 0.18, y = h / 2 - head / 2;
        ArenaTvClient.fade(ps, buf, -w / 2, w / 2, y, head, 0xD0 << 24 | c[0], 0xD0 << 24 | c[1]);
        ArenaTvClient.rainbow(ps, buf, font, page.title(), 0, y, head * 0.66, w * 0.94, now, ArenaTvClient.AD_HUES[at % ArenaTvClient.AD_HUES.length], 0.12f);
        int n = page.lines().size();
        double line = line(h, n), y0 = -h * 0.18 / 2 + line * (n - 1) / 2, size = line * 0.62;
        for (int i = 0; i < n; i++) {
            List<Seg> segs = segs(page.lines().get(i));
            double[] place = places(font, segs);
            double k = size / 9, room = w * 0.94 / k, over = place[segs.size()] - room, ly = y0 - line * i;
            if (i % 2 == 0) ArenaTvClient.fade(ps, buf, -w / 2, w / 2, ly, line * 0.92, 0x60 << 24 | c[0], 0x30 << 24 | c[1]);
            double from = over <= 0 ? -over / 2 : -Math.max(0, Math.min(over, (age - STILL) / 1000.0 * SPEED));
            strip(ps, buf, font, segs, place, from, room + 0.01, -w * 0.47, ly, size);
        }
        // how far this page is, along the bottom
        double done = -w / 2 + w * age / times[at];
        ArenaTvClient.fade(ps, buf, -w / 2, done, -h / 2 + h * 0.012, h * 0.024, 0xFF << 24 | c[0], 0xFF << 24 | c[1]);
    }

    private static double line(double h, int n) { return Math.min(h * 0.77 / n, h * 0.2); }

    private static List<Seg> segs(TvAds.Line l) {
        return l.cmd().isEmpty() ? List.of(new Seg(l.text(), WHITE)) : List.of(new Seg(l.cmd(), LIT), new Seg(l.text(), WHITE, true));
    }

    /** Long enough that its longest line has run through once. */
    private static long time(Font font, double w, double h, TvAds.Page p) {
        double room = w * 0.94 / (line(h, p.lines().size()) * 0.62 / 9), over = 0;
        for (TvAds.Line l : p.lines()) {
            List<Seg> s = segs(l);
            over = Math.max(over, places(font, s)[s.size()] - room);
        }
        return Math.max(ArenaTvClient.AD_MS, over <= 0 ? 0 : (long) (STILL + over / SPEED * 1000 + REST));
    }
}
