package com.clayarena.client;

import com.clayarena.ClayArena;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.world.entity.EntityAttachment;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.event.RenderLivingEvent;
import org.joml.Matrix4f;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** TikTok chat in a bubble over the viewer's own soldier. When it ends (or a new message comes), it floats up and fades out.
 * Emotes that went through as a command do the opposite: they drop from under the health bar to the ground. */
public final class ChatBubbles {
    private static final class Bubble {
        final String text;
        final long start;
        long end;
        final boolean falls;
        /** A command's emote: at the soldier's outer edge, on side (+1 the viewer's right, -1 left; 0 not chosen yet). */
        final boolean edge;
        int side;
        /** Where it was said, in the world (set the first time it is drawn); it rises from there, not with the soldier. */
        Vec3 anchor;

        Bubble(String text, long start, long end, boolean falls, boolean edge) {
            this.falls = falls;
            this.edge = edge;
            this.text = text;
            this.start = start;
            this.end = end;
        }
    }

    /** Ticks a bubble spends floating up and fading out at its end. */
    private static final int RISE = 30;
    /** Ticks a command's emotes take to the ground; the first HANG of them they hang under the health bar. */
    private static final int HANG = 3;

    /** How long the drop and the fade on the ground take (emoteDropSeconds, emoteFadeSeconds), in ticks. */
    private static int dropTicks() { var c = ClayArena.config(); return (int) Math.max(4, Math.round((c == null ? 0.6 : c.emoteDropSeconds) * 20)); }
    private static int fadeTicks() { var c = ClayArena.config(); return (int) Math.max(1, Math.round((c == null ? 0.3 : c.emoteFadeSeconds) * 20)); }
    /** Where they start, in name tag units down from the name: under the bar and the power line, or (in the stands) under the name. */
    private static final float UNDER_BAR = 23, UNDER_NAME = 11;
    private static final Map<Integer, java.util.List<Bubble>> BUBBLES = new HashMap<>();

    private ChatBubbles() {}

    public static void add(int entity, String text, int ticks, boolean falls) { add(entity, text, ticks, falls, falls); }

    public static void add(int entity, String text, int ticks, boolean falls, boolean edge) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || text == null || text.isBlank()) return;
        long now = mc.level.getGameTime();
        EmotePics.said(text);
        var list = BUBBLES.computeIfAbsent(entity, k -> new java.util.ArrayList<>());
        if (!falls && !edge) for (Bubble old : list) if (!old.falls && !old.edge) old.end = Math.min(old.end, now + RISE); // the old message floats away
        list.add(new Bubble(text, now, falls ? now + HANG + dropTicks() + fadeTicks() : edge ? now + RISE + 10 : now + Math.max(20, ticks) + RISE, falls, edge));
        if (list.stream().filter(b -> b.falls == falls).count() > 4) // four of each kind at most: the oldest goes
            for (int i = 0; i < list.size(); i++) if (list.get(i).falls == falls) {
                list.remove(i);
                break;
            }
    }

    /** Is there something over this soldier's head? */
    static boolean speaks(int entity) {
        Minecraft mc = Minecraft.getInstance();
        var list = BUBBLES.get(entity);
        if (list == null || mc.level == null) return false;
        long now = mc.level.getGameTime();
        list.removeIf(b -> now > b.end);
        if (list.isEmpty()) BUBBLES.remove(entity);
        return !list.isEmpty();
    }

    public static void onRender(RenderLivingEvent.Post<?, ?> e) {
        if (BUBBLES.isEmpty()) return;
        LivingEntity ent = e.getEntity();
        var list = BUBBLES.get(ent.getId());
        if (list == null || !ClayArenaClient.isSoldier(ent)) return;
        float pt = e.getPartialTick();
        double now = ent.level().getGameTime() + pt;
        list.removeIf(b -> now > b.end);
        if (list.isEmpty() || !ent.isAlive()) {
            BUBBLES.remove(ent.getId());
            return;
        }
        for (Bubble b : list) draw(e, ent, b, now, pt);
    }

    private static void draw(RenderLivingEvent.Post<?, ?> e, LivingEntity ent, Bubble b, double now, float pt) {
        // the last RISE ticks: floats up while it fades out
        double left = b.end - now;
        double rise = left < RISE ? 1 - left / RISE : 0;
        double alpha = b.falls ? Math.min(1, Math.min((now - b.start) / 2.0, left / Math.max(1, fadeTicks()))) : Math.min(1, Math.min((now - b.start) / 3.0, left < RISE ? left / RISE : 1));
        if (alpha <= 0.05) return;

        var cfg = ClayArena.config();
        double tag = cfg == null ? 0.7 : Math.max(0.1, Math.min(2, cfg.nameTagScale));
        int width = cfg == null ? 110 : Math.max(40, cfg.chatBubbleWidth);
        double s = 0.025 * tag * (ClayArenaClient.isAudience(ent) ? 1 : com.clayarena.Soldiers.pace());
        Minecraft mc = Minecraft.getInstance();
        Font font = mc.font;
        List<EmotePics.Piece> pieces = EmotePics.cut(b.text);
        List<Row> rows = pieces == null ? null : rows(font, pieces, width);
        List<FormattedCharSequence> lines = rows != null ? List.of() : font.split(Component.literal(b.text), width);
        if (rows == null && lines.isEmpty()) return;

        Vec3 att = ent.getAttachments().getNullable(EntityAttachment.NAME_TAG, 0, ent.getViewYRot(pt));
        if (att == null) att = new Vec3(0, ent.getBbHeight(), 0);
        // above the name tag (and above a fighter's power line and health bar)
        boolean audience = ClayArenaClient.isAudience(ent);
        double lift = audience || cfg == null ? 0 : above(cfg) - HealthBarsClient.lower(ent.getId()) * s;
        double bottom = att.y + 0.5 + lift + (audience ? 0.04 : 0.06); // just above the name

        // a command's emote: beside the body on the side away from the nearest soldier, so it's clear whose it is
        Vec3 aside = Vec3.ZERO;
        if (b.edge) {
            float wide = 0;
            if (rows != null) for (Row r : rows) wide = Math.max(wide, r.wide);
            else for (FormattedCharSequence l : lines) wide = Math.max(wide, font.width(l));
            org.joml.Vector3f lv = mc.gameRenderer.getMainCamera().getLeftVector();
            Vec3 lft = new Vec3(lv.x(), 0, lv.z());
            if (lft.lengthSqr() > 1e-6) {
                lft = lft.normalize();
                if (b.side == 0) b.side = side(ent, lft, pt);
                aside = lft.scale(-b.side * (ent.getBbWidth() * 0.5 + wide * 0.5 * s + 0.02));
            }
        }

        PoseStack ps = e.getPoseStack();
        ps.pushPose();
        // rises from the moment it appears (spam stacks upward), faster as it fades; 5% quicker
        double drift = (now - b.start) * 0.4725 + rise * rise * 29.4;
        Vec3 here = ent.getPosition(pt);
        if (b.falls) {
            float high = lines.size() * 10;
            if (rows != null) for (Row r : rows) high += r.high;
            double from = att.y + 0.5 + (audience || cfg == null ? 0 : above(cfg)) - ((audience ? UNDER_NAME : UNDER_BAR) + high) * s;
            double u = Math.max(0, Math.min(1, (now - b.start - HANG) / dropTicks())), deep = Math.max(0.15, from - 0.03);
            u = u * u * u; // heavy: slow off the bar, then it plummets; it lies on the ground while it fades
            // it stays with its soldier, a little in front of it, so the body doesn't cover it on the way down
            Vec3 cam = mc.gameRenderer.getMainCamera().getPosition().subtract(here).multiply(1, 0, 1);
            Vec3 front = cam.lengthSqr() < 1e-4 ? Vec3.ZERO : cam.normalize().scale(Math.min(cam.length() * 0.5, ent.getBbWidth() * 0.5 + 0.2));
            ps.translate(att.x + front.x + aside.x, from - deep * u, att.z + front.z + aside.z);
        } else {
            // world space: it stays where it was said and the soldier walks out from under it
            if (b.anchor == null) b.anchor = b.edge ? here.add(att.x + aside.x, att.y + 0.5 + (audience || cfg == null ? 0 : above(cfg)) - (audience ? UNDER_NAME : UNDER_BAR) * s, att.z + aside.z) // a refused move: from under the bar
                    : here.add(att.x, bottom, att.z);
            Vec3 rel = b.anchor.subtract(here);
            ps.translate(rel.x, rel.y + drift * s, rel.z);
        }
        ps.mulPose(mc.getEntityRenderDispatcher().cameraOrientation());
        ps.scale((float) s, (float) -s, (float) s);
        Matrix4f mat = ArenaText.own(ps.last().pose(), ent.getId());
        if (rows != null) {
            pictures(font, rows, mat, e.getMultiBufferSource(), alpha);
            ps.popPose();
            return;
        }
        int lh = 10;
        float top = -lines.size() * lh;
        int fg = (Math.max(0x10, (int) (alpha * 255)) << 24) | 0xFFFFFF;
        // a faint copy that shows through walls, then the outlined text; no dark box, so bubbles never darken each other
        int faint = (Math.max(0x10, (int) (alpha * 0x20)) << 24) | 0xFFFFFF;
        for (int i = 0; i < lines.size(); i++) {
            FormattedCharSequence l = lines.get(i);
            float x = -font.width(l) / 2f;
            font.drawInBatch(l, x, top + i * lh, faint, false, mat, e.getMultiBufferSource(), Font.DisplayMode.SEE_THROUGH, 0, 0xF000F0);
        }
        Glow.Source glow = Glow.wrap(e.getMultiBufferSource()); // a little emission, so shaders don't dull the text
        for (int i = 0; i < lines.size(); i++) {
            FormattedCharSequence l = lines.get(i);
            float x = -font.width(l) / 2f;
            ArenaText.world(font, l, x, top + i * lh, mat, e.getMultiBufferSource(), glow, fg);
        }
        glow.finish();
        ps.popPose();
    }

    /** The viewer's right (+1) or left (-1): away from the nearest other soldier on the field; nobody near, always the right. */
    private static int side(LivingEntity ent, Vec3 left, float pt) {
        Vec3 here = ent.getPosition(pt);
        LivingEntity near = null;
        double best = 9;
        for (LivingEntity o : ent.level().getEntitiesOfClass(LivingEntity.class, ent.getBoundingBox().inflate(3))) {
            if (o == ent || !ClayArenaClient.isSoldier(o) || ClayArenaClient.isAudience(o)) continue;
            double d = o.position().distanceToSqr(here);
            if (d < best) { best = d; near = o; }
        }
        if (near == null) return 1;
        return near.getPosition(pt).subtract(here).dot(left) > 0 ? 1 : -1; // it stands on the left: ours goes right
    }

    // ---- chats with pictures in them ---------------------------------------------------------------------------

    /** One line: what is in it, where each part starts, how wide and high it is. */
    private static final class Row {
        final List<EmotePics.Piece> parts = new java.util.ArrayList<>();
        final List<Float> at = new java.util.ArrayList<>();
        float wide, high = 10;
    }

    private static float wide(Font font, EmotePics.Piece p, float size) {
        return p.pic() != null ? p.pic().wide() * size : p.glyph() != null ? font.width(p.glyph()) * size / 9 : font.width(p.text());
    }

    private static float size(List<EmotePics.Piece> pieces) {
        for (var p : pieces) if (!p.picture()) return 8; // among words: as high as the letters
        return pieces.size() <= 3 ? 12 : 10;
    }

    private static List<Row> rows(Font font, List<EmotePics.Piece> pieces, int width) {
        float size = size(pieces);
        List<Row> out = new java.util.ArrayList<>();
        Row r = new Row();
        for (var p : pieces) {
            float w = wide(font, p, size), gap = r.parts.isEmpty() ? 0 : p.space() ? 4 : 1;
            if (!r.parts.isEmpty() && r.wide + gap + w > width) {
                out.add(r);
                r = new Row();
                gap = 0;
            }
            r.parts.add(p);
            r.at.add(r.wide + gap);
            r.wide += gap + w;
            if (p.picture()) r.high = size + 2;
        }
        out.add(r);
        return out;
    }

    private static void pictures(Font font, List<Row> rows, Matrix4f mat, net.minecraft.client.renderer.MultiBufferSource buf, double alpha) {
        int a = Math.max(0x10, (int) (alpha * 255)), fg = a << 24 | 0xFFFFFF, faint = Math.max(0x10, (int) (alpha * 0x20)) << 24 | 0xFFFFFF;
        float y = 0;
        for (Row r : rows) y -= r.high;
        long ms = System.currentTimeMillis();
        for (Row r : rows) {
            for (int i = 0; i < r.parts.size(); i++) {
                var p = r.parts.get(i);
                float x = r.at.get(i) - r.wide / 2, size = r.high - 2, mid = y + (r.high - 9) / 2;
                if (p.pic() != null) {
                    quad(buf.getBuffer(p.pic().through()), mat, p.pic(), x, y, size, faint, ms);
                    Glow.Source glow = Glow.wrap(buf, 0.4f); // a little emission, so shaders don't dull it
                    quad(glow.getBuffer(p.pic().seen()), mat, p.pic(), x, y, size, fg, ms);
                    glow.finish();
                } else if (p.glyph() != null) { // drawn by Streamotes, as high as a line of text: made bigger here
                    Matrix4f big = new Matrix4f(mat).translate(x, y, 0).scale(size / 9, size / 9, 1);
                    font.drawInBatch(p.glyph(), 0, 0, fg, false, big, buf, Font.DisplayMode.NORMAL, 0, 0xF000F0);
                } else {
                    font.drawInBatch(p.text(), x, mid, faint, false, mat, buf, Font.DisplayMode.SEE_THROUGH, 0, 0xF000F0);
                    Glow.Source glow = Glow.wrap(buf);
                    ArenaText.world(font, Component.literal(p.text()).getVisualOrderText(), x, mid, mat, buf, glow, fg);
                    glow.finish();
                }
            }
            y += r.high;
        }
    }

    static void quad(com.mojang.blaze3d.vertex.VertexConsumer v, Matrix4f m, EmotePics.Pic p, float x, float y, float h, int argb, long ms) {
        float w = p.wide() * h, v0 = p.frame(ms) * p.step() + p.tall(), v1 = v0 + p.step() - 2 * p.tall(), u0 = p.right(), u1 = 1 - u0;
        v.addVertex(m, x, y, 0).setColor(argb).setUv(u0, v0).setLight(0xF000F0);
        v.addVertex(m, x, y + h, 0).setColor(argb).setUv(u0, v1).setLight(0xF000F0);
        v.addVertex(m, x + w, y + h, 0).setColor(argb).setUv(u1, v1).setLight(0xF000F0);
        v.addVertex(m, x + w, y, 0).setColor(argb).setUv(u1, v0).setLight(0xF000F0);
    }

    /** How much higher than in the stands a fighter's name is (less for small soldiers, as its bar). */
    private static double above(com.clayarena.ArenaConfig cfg) { return (0.5 + cfg.nameTagLift) * com.clayarena.Soldiers.pace() - 0.5; }
}
