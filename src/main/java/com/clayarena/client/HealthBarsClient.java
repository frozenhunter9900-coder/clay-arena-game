package com.clayarena.client;

import com.clayarena.ClayArena;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.locale.Language;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.FormattedText;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityAttachment;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.event.RenderLivingEvent;
import org.joml.Matrix4f;

import java.util.HashMap;
import java.util.Map;

/**
 * Fighter health bars, with the fighter's name above and the power line below. The fighter on the left of the
 * screen has its bar (and its name) grow out to the left; the one on the right is its mirror image, so the two never
 * cover each other when the fighters stand close. Damage leaves a white chunk that hangs a moment and then drains;
 * healing fills up smoothly. A small body figure at the bar's outer end lights the limb that was just hit
 * (gold for a critical hit).
 */
public final class HealthBarsClient {
    private static final class Bar {
        float target, shown, trail;
        int foe;
        float alpha;
        long seen;
        double holdUntil, last = -1;
        int hitPart = -1;
        boolean hitCrit;
        int side;
        double hitAt = -1e9;
        /** Red vs Blue: 0 the name rests just above the head, 1 it made room for the bar; going: the bar is on its way out. */
        float open = 1;
        boolean going;
    }

    private static final Map<Integer, Bar> BARS = new HashMap<>();

    private HealthBarsClient() {}

    /** The widest a name beside a foe may be (the bar is 44 wide), and how much smaller it gets before its end is cut. */
    private static final float NAME_ROOM = 52, NAME_SMALLEST = 0.55f;

    /** True while this fighter has a bar: its name tag is drawn here instead of by vanilla. */
    public static boolean drawsName(int id) {
        return BARS.containsKey(id);
    }

    /** How far down (in name tag units) a name rests when neither bar nor power line are under it: where the power line would end. */
    static final float REST = 13.5f + 1.8f - (10.5f - 1.8f) + 9 * 0.7f;

    /** How much lower than usual this fighter's name is right now, in name tag units (0 outside Red vs Blue). */
    static float lower(int id) {
        Bar b = BARS.get(id);
        return !TeamRings.on() ? 0 : b == null ? REST : REST * (1 - smooth(b.open));
    }

    private static float smooth(float x) { return x * x * (3 - 2 * x); }

    public static void set(int id, float ratio, int foe, float alpha) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null) return;
        if (ratio < 0) {
            Bar b = BARS.get(id);
            if (b != null && TeamRings.on()) b.going = true;
            else BARS.remove(id);
            return;
        }
        long now = mc.level.getGameTime();
        Bar b = BARS.get(id);
        if (b == null) {
            b = new Bar();
            b.shown = b.trail = ratio;
            if (TeamRings.on()) b.open = 0;
            BARS.put(id, b);
        } else if (ratio < b.target - 1e-4) {
            // damage: the part just lost turns white and hangs there a moment before it drains
            b.trail = Math.max(b.trail, Math.max(b.shown, b.target));
            b.holdUntil = now + 10;
        }
        b.target = ratio;
        b.going = false;
        b.foe = foe;
        b.alpha = alpha;
        b.seen = now;
    }

    /** The body part (Duel.Part ordinal) hit in the last few ticks, -1 if none: only that limb flashes red. */
    public static int flashPart(Entity e) {
        Bar b = BARS.get(e.getId());
        if (b == null || e.level() == null || b.hitPart < 0) return -1;
        return e.level().getGameTime() - b.hitAt <= 9 ? b.hitPart : -1;
    }

    /** A fighter with a bar that was hit on a limb lately: the whole-body red flash is replaced by the limb's. */
    public static boolean partFlashOnly(Entity e) {
        Bar b = BARS.get(e.getId());
        return b != null && b.hitPart >= 0 && e.level() != null && e.level().getGameTime() - b.hitAt <= 12;
    }

    public static void hit(int id, int part, int crit) {
        Minecraft mc = Minecraft.getInstance();
        Bar b = BARS.get(id);
        if (b == null || mc.level == null) return;
        b.hitPart = part;
        b.hitCrit = crit != 0;
        b.hitAt = mc.level.getGameTime();
    }

    public static void onRender(RenderLivingEvent.Post<?, ?> e) {
        if (BARS.isEmpty()) return;
        LivingEntity ent = e.getEntity();
        Bar b = BARS.get(ent.getId());
        if (b == null) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || mc.level.getGameTime() - b.seen > 60 || !ent.isAlive()) {
            BARS.remove(ent.getId());
            return;
        }
        var cfg = ClayArena.config();
        double tag = cfg == null ? 0.7 : Math.max(0.1, Math.min(2, cfg.nameTagScale)) * com.clayarena.Soldiers.pace();
        double nameScale = cfg == null ? 0.49 : Math.max(0.05, Math.min(2, cfg.fighterNameScale)) * com.clayarena.Soldiers.pace();
        double lift = cfg == null ? 0.27 : cfg.nameTagLift;
        float pt = e.getPartialTick();
        double clock = mc.level.getGameTime() + pt;
        double dt = b.last < 0 ? 0 : Math.max(0, Math.min(5, clock - b.last));
        b.open = (float) Math.max(0, Math.min(1, b.open + (b.going ? -dt : dt) / 5));
        if (b.going && b.open <= 0) { // from here on it is a plain name again, at the same spot
            BARS.remove(ent.getId());
            return;
        }
        float open = smooth(b.open);
        animate(b, clock);
        Vec3 att = ent.getAttachments().getNullable(EntityAttachment.NAME_TAG, 0, ent.getViewYRot(pt));
        if (att == null) att = new Vec3(0, ent.getBbHeight(), 0);

        // which side of the screen this fighter is on, seen against its foe
        int side = 0;
        Entity foe = mc.level.getEntity(b.foe);
        if (foe != null) {
            org.joml.Vector3f left = mc.gameRenderer.getMainCamera().getLeftVector();
            Vec3 d = ent.getPosition(pt).subtract(foe.getPosition(pt));
            double dot = d.x * left.x() + d.y * left.y() + d.z * left.z();
            if (b.side == 0 || Math.abs(dot) > 0.12) b.side = dot > 0 ? -1 : 1; // not to and fro while one stands right in front of the other
            side = b.side;
        }

        PoseStack ps = e.getPoseStack();
        ps.pushPose();
        ps.translate(att.x, att.y + (0.5 + lift) * com.clayarena.Soldiers.pace(), att.z);
        ps.mulPose(mc.getEntityRenderDispatcher().cameraOrientation());
        float s = (float) (0.025 * tag);
        ps.scale(s, -s, s); // like a name tag: +y runs down
        ps.last().pose().set(ArenaText.own(ps.last().pose(), ent.getId()));
        Matrix4f mat = ps.last().pose();
        float len = 44, inner = 8, y0 = 10.5f, y1 = 13.5f;
        float x0, x1;
        if (side < 0) {
            x0 = inner - len;
            x1 = inner;
        } else if (side > 0) {
            x0 = -inner;
            x1 = -inner + len;
        } else {
            x0 = -len / 2;
            x1 = len / 2;
        }
        int a = Math.max(16, Math.round(b.alpha * open * 255)) << 24;
        // the layer is the one the shown value is in (overheal: each colour worth double the one under it)
        int layer = layerOf(b.shown);
        int col, empty;
        if (layer == 0) {
            float r = Math.max(0, b.shown);
            col = a | (r > 0.5f ? 0x3BE060 : r > 0.25f ? 0xF2D13B : 0xE0413B);
            empty = a | 0x3A3A3A;
        } else {
            col = a | LAYERS[layer % LAYERS.length];
            empty = a | LAYERS[(layer - 1) % LAYERS.length];
        }
        float fS = fill(b.shown, layer), fT = fill(b.trail, layer), fG = fill(b.target, layer);
        Glow.Source glow = Glow.wrap(e.getMultiBufferSource(), 0.5f); // half emission (name tags too bright), so shaders don't dull them
        edge(e.getMultiBufferSource().getBuffer(RenderType.textBackground()), mat, x0, y0, x1, y1, (int) (ArenaText.OUTLINE * (a >>> 24)) << 24);
        VertexConsumer vc = glow.getBuffer(RenderType.textBackground());
        float end = fS;
        seg(vc, mat, side, x0, x1, len, y0, y1, 0, fS, col);
        if (b.trail > b.shown + 1e-4 && fT > fS) {
            seg(vc, mat, side, x0, x1, len, y0, y1, fS, fT, a | 0xFF2020); // the chunk just lost: red
            end = fT;
        } else if (b.target > b.shown + 1e-4 && fG > fS) {
            seg(vc, mat, side, x0, x1, len, y0, y1, fS, fG, a | 0xFFFFFF); // filling up: white
            end = fG;
        }
        seg(vc, mat, side, x0, x1, len, y0, y1, end, 1, empty);

        // the name above the bar and the power / guard line below it, both anchored like the bar
        MutableComponent[] lines = split(ent);
        if (lines != null) {
            lines[0] = NamePics.name(lines[0]);
            if (lines[1] != null) lines[1] = NamePics.numbers(lines[1]);
            float k = (float) (nameScale / tag);
            // anchored at the bar's outer end: the left fighter's name starts at the left end, the right one's ends at the right end
            float anchor = side < 0 ? x0 : side > 0 ? x1 : 0;
            int align = side < 0 ? 1 : side > 0 ? -1 : 0;
            Font font = mc.font;
            {
                // opening: from the middle above the head out to its place at the bar's end
                // beside a foe a long name stays over its own bar: smaller first, then cut, so it covers neither the foe's name nor the edge of a split screen
                float full = font.width(lines[0]) * k, small = side == 0 || full <= NAME_ROOM ? 1 : Math.max(NAME_SMALLEST, NAME_ROOM / full);
                FormattedCharSequence name = lines[0].getVisualOrderText();
                if (side != 0 && open > 0.5f && full * small > NAME_ROOM + 0.01f)
                    name = Language.getInstance().getVisualOrder(FormattedText.composite(font.substrByWidth(lines[0], (int) (NAME_ROOM / (k * small)) - font.width("...")), FormattedText.of("...")));
                float nk = k * (1 + (small - 1) * open), w = font.width(name) * nk, x = (align < 0 ? Math.max(anchor - w, -inner) : align > 0 ? Math.min(anchor, inner - w) : anchor - w / 2) * open - w / 2 * (1 - open);
                text(ps, e.getMultiBufferSource(), glow, font, name, x, y0 - 1.8f - 9 * nk + REST * (1 - open), nk, 1, NameFade.of(ent, pt));
            }
            if (lines[1] != null && open > 0.6f) text(ps, e.getMultiBufferSource(), glow, font, lines[1].getVisualOrderText(), anchor, y1 + 1.8f, k, align, NameFade.of(ent, pt));
        }
        glow.finish();
        ps.popPose();
    }

    private static void animate(Bar b, double clock) {
        double dt = b.last < 0 ? 0 : Math.max(0, Math.min(5, clock - b.last));
        b.last = clock;
        if (b.target < b.shown) {
            b.shown += (float) ((b.target - b.shown) * (1 - Math.pow(0.55, dt))); // drops fast
        } else if (b.target > b.shown) {
            b.shown += (float) ((b.target - b.shown) * (1 - Math.pow(0.86, dt))); // rises smoothly
        }
        float near = Math.max(0.002f, b.target * 1e-5f); // at millions of health a step is smaller than the number can hold
        if (Math.abs(b.target - b.shown) < near) b.shown = b.target;
        if (clock > b.holdUntil && b.trail > b.shown) {
            b.trail += (float) ((b.shown - b.trail) * (1 - Math.pow(0.82, dt))); // the white chunk drains
            if (b.trail - b.shown < near) b.trail = b.shown;
        }
        if (b.trail < b.shown) b.trail = b.shown;
    }

    private static int layerOf(float ratio) {
        if (ratio <= 1f) return 0;
        return Math.min(120, (int) Math.floor(Math.log(ratio) / Math.log(2)) + 1);
    }

    /** Share of the bar filled by this ratio, in the given layer (0 = normal health). */
    private static float fill(float ratio, int layer) {
        if (layer == 0) return Math.max(0, Math.min(1, ratio));
        double lo = Math.pow(2, layer - 1), hi = lo * 2;
        return (float) Math.max(0, Math.min(1, (ratio - lo) / (hi - lo)));
    }

    private static int lighten(int rgb) {
        int r = (rgb >> 16) & 0xFF, g = (rgb >> 8) & 0xFF, bl = rgb & 0xFF;
        r = (r + 255) / 2;
        g = (g + 255) / 2;
        bl = (bl + 255) / 2;
        return (r << 16) | (g << 8) | bl;
    }

    /** The color a see-through bar has over the black behind it, as one color: nothing has to lie behind it. */
    private static int overBlack(int argb) {
        double a = (argb >>> 24) / 255.0, all = a + ArenaText.OUTLINE * a * (1 - a), k = all <= 0 ? 0 : a / all;
        return (int) Math.round(255 * all) << 24 | (int) ((argb >> 16 & 255) * k) << 16 | (int) ((argb >> 8 & 255) * k) << 8 | (int) ((argb & 255) * k);
    }

    /** The same black edge as around the letters: four strips around the bar, so nothing lies on top of anything else. */
    private static void edge(VertexConsumer vc, Matrix4f m, float x0, float y0, float x1, float y1, int argb) {
        float w = 0.6f;
        quad(vc, m, x0 - w, y0 - w, x1 + w, y0, argb);
        quad(vc, m, x0 - w, y1, x1 + w, y1 + w, argb);
        quad(vc, m, x0 - w, y0, x0, y1, argb);
        quad(vc, m, x1, y0, x1 + w, y1, argb);
    }

    /** A piece of the bar from share a to share b (the right-hand bar is mirrored: full from its right end). */
    private static void seg(VertexConsumer vc, Matrix4f m, int side, float x0, float x1, float len, float y0, float y1, float from, float to, int argb) {
        if (to - from < 0.001f) return;
        argb = overBlack(argb);
        if (side > 0) quad(vc, m, x1 - len * to, y0, x1 - len * from, y1, argb);
        else quad(vc, m, x0 + len * from, y0, x0 + len * to, y1, argb);
    }

    /** Body figure (seen from the front: the fighter's right arm and leg on the left), the hit limb lit up. */
    private static void figure(VertexConsumer vc, Matrix4f m, float x, float y, float w, float h, int a, Bar b, double clock) {
        float u = w / 8f, v = h / 16f;
        // Duel.Part order: HEAD, TORSO, LEFT_ARM, RIGHT_ARM, LEFT_LEG, RIGHT_LEG
        float[][] r = {
                {2, 0, 6, 4}, // head
                {2, 4, 6, 10}, // torso
                {6, 4, 8, 10}, // left arm (screen right)
                {0, 4, 2, 10}, // right arm (screen left)
                {4, 10, 6, 16}, // left leg
                {2, 10, 4, 16}, // right leg
        };
        double age = clock - b.hitAt;
        float flash = age < 0 ? 0 : age < 6 ? 1 : (float) Math.max(0, 1 - (age - 6) / 24.0);
        int hitCol = b.hitCrit ? 0xFFD23B : 0xFF3030;
        for (int i = 0; i < r.length; i++) {
            int base = 0x4A4A4A;
            int c = (i == b.hitPart && flash > 0) ? mix(base, hitCol, flash) : base;
            float g = 0.18f;
            quad(vc, m, x + r[i][0] * u + g, y + r[i][1] * v + g, x + r[i][2] * u - g, y + r[i][3] * v - g, a | c);
        }
    }

    private static int mix(int c0, int c1, float t) {
        int r = (int) (((c0 >> 16) & 0xFF) * (1 - t) + ((c1 >> 16) & 0xFF) * t);
        int g = (int) (((c0 >> 8) & 0xFF) * (1 - t) + ((c1 >> 8) & 0xFF) * t);
        int bl = (int) ((c0 & 0xFF) * (1 - t) + (c1 & 0xFF) * t);
        return (r << 16) | (g << 8) | bl;
    }

    /** The fighter's custom name split as the server writes it: the name, then " +power arrow ..." for the line below. */
    private static MutableComponent[] split(LivingEntity ent) {
        Component content = ent.getCustomName();
        if (content == null) return null;
        MutableComponent top = content.plainCopy().setStyle(content.getStyle());
        if (content.getSiblings().isEmpty()) return new MutableComponent[]{top, null};
        MutableComponent bottom = Component.empty();
        boolean first = true;
        for (Component c : content.getSiblings()) {
            if (com.clayarena.Look.NAME.equals(c.getStyle().getInsertion())) {
                top.append(c);
                continue;
            }
            String str = c.getString();
            if (first && str.startsWith(" ")) bottom.append(Component.literal(str.substring(1)).setStyle(c.getStyle()));
            else bottom.append(c);
            first = false;
        }
        return new MutableComponent[]{top, first ? null : bottom};
    }

    /** Outlined text (and a faint copy that shows through walls), anchored left, right or centre. */
    private static void text(PoseStack ps, MultiBufferSource raw, Glow.Source glow, Font font, FormattedCharSequence c, float x, float y, float k, int align, float shown) {
        ps.pushPose();
        ps.translate(x, y, 0);
        ps.scale(k, k, 1);
        float w = font.width(c);
        float sx = align < 0 ? -w : align > 0 ? 0 : -w / 2f;
        Matrix4f m = ps.last().pose();
        if (shown > 0.9f) font.drawInBatch(c, sx, 0, 0x20FFFFFF, false, m, raw, Font.DisplayMode.SEE_THROUGH, 0, 0xF000F0);
        ArenaText.world(font, c, sx, 0, m, raw, glow, Math.round(255 * shown) << 24 | 0xFFFFFF);
        ps.popPose();
    }

    /** Bar colours by overheal layer: green, cyan, blue, purple, magenta, orange, gold, white. */
    private static final int[] LAYERS = {0x3BE060, 0x3BE0D8, 0x3B7BFF, 0x9B4BFF, 0xFF4BD8, 0xFF8C1A, 0xFFD23B, 0xF4F4F4};

    private static void quad(VertexConsumer vc, Matrix4f m, float x0, float y0, float x1, float y1, int argb) {
        if (x1 - x0 < 0.01f) return;
        // both windings: whichever way the camera faces, one of them is drawn
        vc.addVertex(m, x0, y0, 0).setColor(argb).setLight(0xF000F0);
        vc.addVertex(m, x0, y1, 0).setColor(argb).setLight(0xF000F0);
        vc.addVertex(m, x1, y1, 0).setColor(argb).setLight(0xF000F0);
        vc.addVertex(m, x1, y0, 0).setColor(argb).setLight(0xF000F0);
        vc.addVertex(m, x0, y0, 0).setColor(argb).setLight(0xF000F0);
        vc.addVertex(m, x1, y0, 0).setColor(argb).setLight(0xF000F0);
        vc.addVertex(m, x1, y1, 0).setColor(argb).setLight(0xF000F0);
        vc.addVertex(m, x0, y1, 0).setColor(argb).setLight(0xF000F0);
    }
}
