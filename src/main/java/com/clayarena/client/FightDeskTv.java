package com.clayarena.client;

import com.clayarena.Num;
import com.clayarena.FightDesk;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.event.InputEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import org.joml.Matrix4f;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Draws the touch screen fight card and turns clicks on the TV into presses of its buttons ({@link FightDesk}). Everything is laid
 * out on a square of 720 x 720, x to the right and y down, as large as it fits on the TV.
 */
public final class FightDeskTv {
    private static final int SIDE = 720;
    /** From here on it can be read and pressed. */
    private static final double NEAR = 16;
    private static final int TEXT = 0xFFF0F0F0, DIM = 0xFF9A9AAE, GOLD = 0xFFFFE27A, BOX = 0xFF1C1C2A, KEY = 0xFF3C3C5A, READY = 0xFF185C3C, PICK = 0xFF40D080, RED = 0xFF781E28, BLUE = 0xFF1E3C82, HOT = 0xFFCD2832;

    private record Button(double x, double y, double w, double h, String what, String arg, int seen) {}

    /** One TV as it was drawn last: where it is, and its buttons. */
    private static final class Desk {
        JsonObject state;
        long asked, drawn;
        Vec3 middle;
        Direction facing;
        double w, h;
        List<Button> buttons = new ArrayList<>();
    }

    private static final Map<BlockPos, Desk> DESKS = new HashMap<>();
    private static long pressedAt;

    private FightDeskTv() {}

    public static void state(BlockPos vcr, String json) {
        try {
            Desk d = DESKS.get(vcr);
            if (d != null) d.state = JsonParser.parseString(json).getAsJsonObject();
        } catch (RuntimeException ignored) { }
    }

    static void clear() { DESKS.clear(); }

    // ---- the finger

    /** Where the crosshair is on this TV, in its own 720 x 720, or null. */
    private static double[] finger(Desk d) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || d.middle == null) return null;
        Vec3 eye = mc.player.getEyePosition(), look = mc.player.getViewVector(1), n = Vec3.atLowerCornerOf(d.facing.getNormal());
        double towards = look.dot(n);
        if (towards > -0.05) return null;
        double t = d.middle.subtract(eye).dot(n) / towards;
        if (t < 0 || t > NEAR) return null;
        Vec3 at = eye.add(look.scale(t)), off = at.subtract(d.middle);
        Vec3 right = Vec3.atLowerCornerOf(d.facing.getCounterClockWise().getNormal());
        double k = Math.min(d.w, d.h) / SIDE, x = off.dot(right) / k + SIDE / 2.0, y = SIDE / 2.0 - off.y / k;
        if (x < 0 || y < 0 || x > SIDE || y > SIDE) return null;
        HitResult hit = mc.level.clip(new ClipContext(eye, at.subtract(look.scale(0.3)), ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, mc.player));
        return hit.getType() == HitResult.Type.BLOCK && hit.getLocation().distanceTo(at) > 0.4 ? null : new double[]{x, y};
    }

    private static Button under(Desk d, double[] f) {
        if (f != null) for (int i = d.buttons.size() - 1; i >= 0; i--) {
            Button b = d.buttons.get(i);
            if (f[0] >= b.x && f[0] < b.x + b.w && f[1] >= b.y && f[1] < b.y + b.h) return b;
        }
        return null;
    }

    /** Left or right click on the TV presses it, and nothing else (Vista would pause or eject). */
    static void onClick(InputEvent.InteractionKeyMappingTriggered e) {
        if (DESKS.isEmpty() || e.isPickBlock()) return;
        long now = System.currentTimeMillis();
        for (var en : DESKS.entrySet()) {
            Desk d = en.getValue();
            double[] f = now - d.drawn > 500 ? null : finger(d);
            if (f == null) continue;
            e.setCanceled(true);
            e.setSwingHand(false);
            if (now - pressedAt < 180) return; // a held button counts once
            pressedAt = now;
            Button b = under(d, f);
            if (b == null) return;
            PacketDistributor.sendToServer(new FightDesk.Tap(en.getKey(), b.what, b.arg, b.seen));
            d.asked = now;
            Minecraft.getInstance().player.playSound(SoundEvents.UI_BUTTON_CLICK.value(), 0.4f, 1.2f);
            return;
        }
    }

    // ---- drawing

    /** vcr null: only a picture of it, in the control panel. */
    static void draw(PoseStack ps, MultiBufferSource buf, Font font, double w, double h, long now, BlockPos vcr, Vec3 middle, Direction facing) {
        Desk d;
        if (vcr == null) {
            d = new Desk();
            for (Desk x : DESKS.values()) d.state = x.state;
        } else {
            d = DESKS.computeIfAbsent(vcr.immutable(), k -> new Desk());
            d.middle = middle;
            d.facing = facing;
            d.w = w;
            d.h = h;
            d.drawn = now;
            d.buttons = new ArrayList<>();
            var me = Minecraft.getInstance().player;
            if (me != null && now - d.asked > 500 && me.position().distanceToSqr(middle) < 24 * 24) {
                d.asked = now;
                PacketDistributor.sendToServer(new FightDesk.Tap(vcr, "", "", 0));
            }
            if (DESKS.size() > 32) DESKS.values().removeIf(x -> now - x.drawn > 60_000);
        }
        double k = Math.min(w, h) / SIDE;
        ps.pushPose();
        ps.scale((float) k, (float) k, (float) k);
        ps.translate(-SIDE / 2.0, SIDE / 2.0, 0);
        double[] f = vcr == null ? null : finger(d);
        Pen p = new Pen(ps, buf, font, d, f, vcr != null);
        double more = Math.max(0, w / k - SIDE) / 2, over = Math.max(0, h / k - SIDE) / 2;
        p.box(-more, -over, SIDE + 2 * more, SIDE + 2 * over, 0xFF0C0C14, 0);
        p.strip(0, 0, SIDE, 42, 0xFFFF5A00, 0xFFBE00FF);
        p.text("FIGHT CARD", 14, 21, 24, 220, -1, GOLD);
        p.text("TOUCH SCREEN  -  BACKSTAGE ONLY", 390, 21, 11, 250, 0, TEXT);
        p.text(ArenaTvClient.clockText(now), 706, 21, 22, 180, 1, TEXT);
        if (d.state == null || d.state.has("no")) p.text(d.state == null ? vcr == null ? "The players show when you stand near the screen" : "..." : "Only the crew can use this screen", 360, 360, 24, 680, 0, DIM);
        else page(p, d.state);
        if (f != null) p.box(f[0] - 3, f[1] - 3, 6, 6, 0xFFFFFFFF, 9);
        ps.popPose();
    }

    /** Draws in the layout's units and remembers the buttons. */
    private record Pen(PoseStack ps, MultiBufferSource buf, Font font, Desk d, double[] finger, boolean live) {
        void quad(double x, double y, double w, double h, int left, int right, int layer) {
            VertexConsumer vc = buf.getBuffer(RenderType.textBackground());
            Matrix4f m = ArenaText.pulled(ps.last().pose(), 4 + layer);
            float x0 = (float) x, x1 = (float) (x + w), y0 = (float) -(y + h), y1 = (float) -y;
            vc.addVertex(m, x0, y0, 0).setColor(left).setLight(0xF000F0);
            vc.addVertex(m, x1, y0, 0).setColor(right).setLight(0xF000F0);
            vc.addVertex(m, x1, y1, 0).setColor(right).setLight(0xF000F0);
            vc.addVertex(m, x0, y1, 0).setColor(left).setLight(0xF000F0);
        }

        void box(double x, double y, double w, double h, int color, int layer) { quad(x, y, w, h, color, color, layer); }

        void strip(double x, double y, double w, double h, int left, int right) { quad(x, y, w, h, left, right, 2); }

        void text(String s, double x, double middle, double size, double room, int align, int color) { ArenaTvClient.text(ps, buf, font, s, x, -middle, size, room, align, color); }

        void key(double x, double y, double w, double h, int color, String what, String arg, int seen) {
            boolean over = finger != null && finger[0] >= x && finger[0] < x + w && finger[1] >= y && finger[1] < y + h;
            box(x, y, w, h, color, 4);
            if (over) box(x, y, w, h, 0x38FFFFFF, 6);
            if (live) d.buttons.add(new Button(x, y, w, h, what, arg, seen));
        }

        void key(double x, double y, double w, double h, int color, String label, double size, String what, String arg, int seen) {
            key(x, y, w, h, color, what, arg, seen);
            text(label, x + w / 2, y + h / 2, size, w - 8, 0, TEXT);
        }

        void health(double x, double y, double w, double part) {
            box(x, y, w, 6, 0xFF32323C, 5);
            if (part > 0) box(x, y, w * Math.min(1, part), 6, part > 0.35 ? 0xFF46D26E : 0xFFF05A46, 6);
        }
    }

    private static String str(JsonObject o, String k) {
        JsonElement e = o.get(k);
        return e == null ? "" : e.getAsString();
    }

    private static int num(JsonObject o, String k) { return o.has(k) ? o.get(k).getAsInt() : 0; }

    private static String time(int s) { return String.format(java.util.Locale.ROOT, "%d:%02d", s / 60, s % 60); }

    private static String big(JsonObject o, String k) { return o.has(k) ? Num.big(o.get(k).getAsDouble()) : "0"; }

    private static void page(Pen p, JsonObject s) {
        String who = str(s, "who"), foe = str(s, "foe"), slot = str(s, "slot"), slotFight = str(s, "fight"), sure = str(s, "sure");
        // the fight that is on
        p.box(10, 50, 700, 44, 0xFF1E1E2C, 3);
        JsonArray floor = s.getAsJsonArray("floor");
        p.text("ON NOW", 18, 62, 11, 60, -1, 0xFFFF6060);
        p.text("locked", 18, 80, 10, 60, -1, DIM);
        if (s.has("title")) p.text(str(s, "title"), 390, 72, 20, 580, 0, TEXT);
        else if (floor.isEmpty()) p.text("no fight right now", 390, 72, 16, 580, 0, DIM);
        else for (int i = 0; i < floor.size(); i++) {
            JsonObject x = floor.get(i).getAsJsonObject();
            double at = 90 + i * 305;
            p.text(str(x, "n"), at, 64, 17, 250, -1, i == 0 ? 0xFFFF8C8C : 0xFF82C3FF);
            p.health(at, 79, 225, x.get("h").getAsDouble() / Math.max(1, x.get("m").getAsDouble()));
            p.text(big(x, "h"), at + 233, 82, 10, 62, -1, DIM);
        }
        if (floor.size() == 2 && !s.has("title")) p.text("vs", 370, 64, 14, 40, 0, TEXT);
        // the coming ones
        int fights = num(s, "fights"), at = num(s, "fightsPage");
        p.text("NEXT FIGHTS", 12, 110, 13, 110, -1, DIM);
        if (fights > FightDesk.FIGHTS) {
            p.key(232, 101, 37, 18, KEY, "<", 12, "fights", "-", 0);
            p.key(273, 101, 37, 18, KEY, ">", 12, "fights", "+", 0);
        } else p.text("tap a name", 308, 110, 10, 100, 1, DIM);
        JsonArray card = s.getAsJsonArray("card");
        for (int i = 0; i < card.size(); i++) {
            JsonObject b = card.get(i).getAsJsonObject();
            double y = 122 + i * 62;
            String id = str(b, "id");
            int seen = num(b, "seen");
            p.box(10, y, 300, 56, BOX, 3);
            p.text(str(b, "at"), 24, y + 16, 19, 26, 0, GOLD);
            if (b.getAsJsonArray("b").isEmpty()) p.text(str(b, "k"), 138, y + 40, 11, 190, 0, DIM);
            else p.text(str(b, "k"), 24, y + 42, 10, 26, 0, DIM);
            int pause = num(b, "pause"); // an intermission before this one
            p.key(242, y + 5, 63, 19, pause > 0 ? 0xFFB06A00 : 0xFF28283C, pause > 0 ? time(pause) + " BREAK" : "+ BREAK", 10, "pause", id, seen);
            side(p, b.getAsJsonArray("r"), 40, y + 6, RED, id, slotFight, slot);
            side(p, b.getAsJsonArray("b"), 40, y + 30, BLUE, id, slotFight, slot);
            p.key(242, y + 27, 19, 22, KEY, "^", 14, "up", id, seen);
            p.key(264, y + 27, 19, 22, KEY, "v", 14, "down", id, seen);
            boolean ask = sure.equals("remove" + id);
            p.key(286, y + 27, 19, 22, ask ? HOT : RED, ask ? "?" : "x", 14, "remove", id, seen);
        }
        if (card.isEmpty()) p.text("the next card is drawn by itself", 160, 200, 14, 290, 0, DIM);
        // the intermission
        int left = num(s, "pause"), soon = num(s, "soon");
        p.box(10, 370, 300, 58, left > 0 ? 0xFF4A2E08 : BOX, 3);
        p.text("INTERMISSION", 18, 384, 12, 130, -1, left > 0 ? GOLD : DIM);
        if (left > 0) {
            p.text(time(left) + " left", 302, 384, 15, 130, 1, GOLD);
            p.key(18, 400, 80, 22, KEY, "- 1 MIN", 11, "more", "-60", 0);
            p.key(102, 400, 80, 22, KEY, "+ 1 MIN", 11, "more", "60", 0);
            p.key(186, 400, 116, 22, HOT, "END IT NOW", 12, "resume", "", 0);
        } else {
            p.key(170, 375, 24, 20, KEY, "-", 14, "long", "-", 0);
            p.text(time(num(s, "long")), 235, 385, 15, 76, 0, TEXT);
            p.key(278, 375, 24, 20, KEY, "+", 14, "long", "+", 0);
            if (soon > 0) p.key(18, 400, 284, 22, 0xFFB06A00, time(soon) + " after this fight  (tap: cancel)", 11, "resume", "", 0);
            else p.key(18, 400, 284, 22, READY, floor.isEmpty() ? "START IT NOW" : "START IT AFTER THIS FIGHT", 12, "pause", "", 0);
        }
        p.key(10, 434, 98, 28, READY, "+ NEW FIGHT", 13, "new", "", 0);
        p.key(112, 434, 96, 28, KEY, str(s, "kind"), 12, "kind", "", 0);
        boolean ask = sure.equals("redraw");
        p.key(212, 434, 98, 28, ask ? HOT : KEY, ask ? "SURE?" : "NEW CARD", 13, "redraw", "", 0);
        // whoever is picked
        p.box(10, 472, 300, 238, 0xFF14221E, 3);
        if (s.has("said")) p.text(str(s, "said"), 160, 482, 11, 286, 0, GOLD);
        else p.text("PICKED", 18, 482, 12, 200, -1, PICK);
        if (s.has("picked")) {
            JsonObject x = s.getAsJsonObject("picked");
            p.text(str(x, "n"), 18, 504, 21, 284, -1, TEXT);
            p.text("Health " + big(x, "h") + "    Power " + big(x, "p") + " (x" + str(x, "x") + ")    Wins " + num(x, "w"), 18, 526, 11, 284, -1, TEXT);
            p.text("MENTIONS MOST", 18, 544, 11, 284, -1, DIM);
            JsonArray l = x.getAsJsonArray("says");
            for (int i = 0; i < l.size(); i++) {
                JsonObject o = l.get(i).getAsJsonObject();
                double y = 556 + i * 21;
                boolean on = str(o, "id").equals(foe);
                // (somebody picked on the card only: their mention goes into the list's place)
                p.key(18, y, 284, 18, on ? PICK : 0xFF28283C, who.isEmpty() ? "who" : "foe", str(o, "id"), 0);
                p.text(i + 1 + "  " + str(o, "n"), 24, y + 9, 11, 200, -1, TEXT);
                p.text(String.valueOf(num(o, "c")), 296, y + 9, 10, 70, 1, GOLD);
            }
            if (l.isEmpty()) p.text("nobody yet", 160, 600, 13, 280, 0, DIM);
        } else p.text("Tap a player", 160, 590, 16, 280, 0, DIM);
        boolean swap = !who.isEmpty() && !slot.isEmpty() && !who.equals(slot), fight = !who.isEmpty() && !foe.isEmpty();
        boolean moved = !who.isEmpty() && s.has("picked") && s.getAsJsonObject("picked").has("up");
        p.key(18, 668, 92, 32, swap ? HOT : 0xFF30202A, "SWAP IN", 13, swap ? "swap" : "", "", 0);
        p.key(114, 668, 92, 32, fight ? HOT : 0xFF30202A, "FIGHT THEM", 13, fight ? "fight" : "", "", 0);
        p.key(210, 668, 92, 32, who.isEmpty() ? 0xFF20202E : moved ? KEY : READY, moved ? "PUT BACK" : "TOP OF POOL", 12, who.isEmpty() ? "" : moved ? "free" : "top", "", 0);
        // everybody
        boolean line = str(s, "sort").equals("line");
        p.text(line ? "THE POOL: " + num(s, "pool") : num(s, "all") + " PLAYERS", 324, 110, 13, 140, -1, DIM);
        String[][] sorts = {{"line", "POOL"}, {"power", "POWER"}, {"health", "HEALTH"}};
        for (int i = 0; i < 3; i++) p.key(472 + i * 80, 100, 76, 18, str(s, "sort").equals(sorts[i][0]) ? 0xFF6A2BC8 : 0xFF28283C, sorts[i][1], 11, "sort", sorts[i][0], 0);
        JsonArray people = s.getAsJsonArray("people");
        for (int i = 0; i < people.size(); i++) {
            JsonObject x = people.get(i).getAsJsonObject();
            double y = 124 + i * 50;
            String id = str(x, "id");
            p.key(322, y, 388, 46, id.equals(who) ? READY : BOX, "who", id, 0);
            // the place in the pool: with somebody picked, a tap puts them there; the arrow moves this one up by one
            int place = num(x, "at"), from = place > 0 ? 366 : 330;
            if (place > 0) {
                boolean put = !who.isEmpty() && !id.equals(who);
                p.key(322, y, 36, 46, x.has("up") ? 0xFF6A2BC8 : KEY, String.valueOf(place), 14, put ? "push" : "who", put ? who + " " + place : id, 0);
                if (place > 1) p.key(682, y + 24, 26, 20, KEY, "^", 14, "push", id + " " + (place - 1), 0);
            }
            p.text(str(x, "n"), from, y + 14, 15, 484 - from, -1, x.has("out") ? DIM : TEXT);
            p.text(big(x, "p"), 548, y + 14, 14, 60, 1, GOLD);
            p.health(556, y + 11, 90, x.get("f").getAsDouble());
            p.text(big(x, "h"), 704, y + 14, 11, 52, 1, TEXT);
            StringBuilder l = new StringBuilder();
            for (JsonElement e : x.getAsJsonArray("says")) l.append(l.isEmpty() ? "@ " : "   ").append(str(e.getAsJsonObject(), "n")).append(' ').append(num(e.getAsJsonObject(), "c"));
            p.text(x.has("out") ? "sitting out" : l.isEmpty() ? "mentions nobody yet" : l.toString(), from, y + 34, 10, (x.has("now") ? 630 : 676) - from, -1, l.isEmpty() ? 0xFF6E6E82 : 0xFFC8BEE6);
            if (x.has("now")) p.text("fighting", 676, y + 34, 10, 60, 1, 0xFFFF6060);
        }
        int page = num(s, "page"), pages = num(s, "pages");
        p.key(322, 678, 150, 32, page > 0 ? KEY : 0xFF20202E, "UP", 14, "page", "-", 0);
        p.text(page + 1 + " / " + Math.max(1, pages), 516, 694, 13, 76, 0, DIM);
        p.key(560, 678, 150, 32, page + 1 < pages ? KEY : 0xFF20202E, "DOWN", 14, "page", "+", 0);
    }

    /** One side of a fight: a button for everybody in it. */
    private static void side(Pen p, JsonArray l, double x, double y, int color, String fight, String slotFight, String slot) {
        if (l.isEmpty()) {
            if (color == RED) p.text("EVERYBODY", x + 98, y + 9.5, 11, 190, 0, DIM);
            return;
        }
        double w = 196.0 / l.size();
        for (int i = 0; i < l.size(); i++) {
            JsonObject o = l.get(i).getAsJsonObject();
            boolean on = fight.equals(slotFight) && str(o, "id").equals(slot);
            p.key(x + i * w, y, w - (i + 1 < l.size() ? 2 : 0), 19, on ? PICK : color, str(o, "n"), 11, "slot", fight + " " + str(o, "id"), 0);
        }
    }
}
