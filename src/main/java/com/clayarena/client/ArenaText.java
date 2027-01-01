package com.clayarena.client;

import com.clayarena.Hud;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.TextColor;
import net.minecraft.util.FormattedCharSequence;
import net.neoforged.neoforge.client.event.CustomizeGuiOverlayEvent;
import org.joml.Matrix4f;

/**
 * The arena's one text style: bright letters with a 70% black outline (one flat picture, BakedText), never a flat
 * dark box. The TVs, name tags, chat bubbles, titles and the bar at the top of the screen use it;
 * the banners don't (moving colors there are distracting).
 */
public final class ArenaText {
    private ArenaText() {}

    /** How black the outline is (80% was too much). It reaches half a font pixel past the letters. */
    static final double OUTLINE = 0.7;

    /** Fighters' red and blue, gold and yellow, as bright as on the fight card. */
    private static int bright(int rgb) {
        return switch (rgb) {
            case 0xFF5555 -> 0xFF7A7A;
            case 0x5555FF -> 0x7AC0FF;
            case 0xFFAA00 -> 0xFFC928;
            case 0xFFFF55 -> 0xFFE860;
            case 0x55FF55 -> 0x5CFF90;
            default -> rgb;
        };
    }

    static FormattedCharSequence vivid(FormattedCharSequence s) {
        return sink -> s.accept((n, style, cp) -> {
            TextColor c = style.getColor();
            return sink.accept(n, c == null ? style : style.withColor(bright(c.getValue())), cp);
        });
    }

    /** Words whose letters run through the colors around a hue (0..1), moving. */
    static MutableComponent rainbow(String s, long now, float hue, float reach) {
        MutableComponent words = Component.empty();
        int[] cps = s.codePoints().toArray();
        for (int i = 0; i < cps.length; i++) {
            double wave = Math.sin(now / 350.0 - i * 0.45);
            int rgb = java.awt.Color.HSBtoRGB((float) (hue + reach * wave + 1), (float) (0.55 - 0.3 * Math.max(0, wave)), 1f) & 0xFFFFFF;
            words.append(Component.literal(Character.toString(cps[i])).withColor(rgb));
        }
        return words;
    }

    /**
     * A pose pulled this many steps straight towards the eye: whatever is drawn with it stays in exactly the same place on the
     * screen from every side, it only wins from what lies on the same spot. (The eye is at 0, 0, 0 while the world is drawn.)
     */
    static Matrix4f pulled(Matrix4f m, double steps) {
        return new Matrix4f(m).scaleLocal((float) (1 - 4e-4 * steps));
    }

    /** Names at exactly the same distance (a row of seats seen from the front) would fight over the same spot: each gets its own hair. */
    static Matrix4f own(Matrix4f m, int entity) {
        return pulled(m, (entity * 7 & 15) * 0.25);
    }

    /** One line of text in the world, letters and outline on one flat surface. glow: the source for the letters' glow, or null. */
    static void world(Font font, FormattedCharSequence s, float x, float y, Matrix4f m, MultiBufferSource buf, Glow.Source glow, int argb) {
        BakedText.draw(font, vivid(s), x, y, m, buf, glow, argb);
    }

    // ---- on the screen itself: titles, the line above the hotbar, the bar at the top --------------------------

    /** True for words the arena sent (their style carries the mark). */
    static boolean ours(Component c) {
        return c != null && Hud.MARK.equals(c.getStyle().getInsertion());
    }

    /** An arena title or feed line. Without colors of its own it gets the moving gold. False = not from the arena. */
    public static boolean title(GuiGraphics g, Font font, Component c, float x, float y, int argb) {
        if (!ours(c)) return false;
        boolean plain = c.getSiblings().isEmpty() && c.getStyle().getColor() == null;
        FormattedCharSequence s = plain ? rainbow(c.getString(), System.currentTimeMillis(), 0.11f, 0.08f).getVisualOrderText() : c.getVisualOrderText();
        letters(g, font, s, x, y, argb);
        return true;
    }

    private static void letters(GuiGraphics g, Font font, FormattedCharSequence s, float x, float y, int argb) {
        g.flush();
        BakedText.draw(font, vivid(s), x, y, new Matrix4f(g.pose().last().pose()).translate(0, 0, 10), g.bufferSource(), null, argb);
        g.flush();
    }

    /** The arena's boss bar: a see-through colored strip whose lit part is the time left, the first words in moving gold. */
    static void bossBar(CustomizeGuiOverlayEvent.BossEventProgress e) {
        Component name = e.getBossEvent().getName();
        if (!ours(name)) return;
        e.setCanceled(true);
        Font font = Minecraft.getInstance().font;
        GuiGraphics g = e.getGuiGraphics();
        String all = name.getString();
        int cut = all.indexOf("  |  ");
        MutableComponent words = rainbow(cut < 0 ? all : all.substring(0, cut), System.currentTimeMillis(), 0.11f, 0.07f);
        if (cut >= 0) {
            String[] rest = all.substring(cut + 5).split("  \\|  ");
            for (String r : rest) words.append(Component.literal("  \u2726  ").withColor(0xFF5CC8)).append(Component.literal(r).withColor(0xFFFFFF));
        }
        float w = font.width(words) + 20;
        // the camcorder films the middle square: stay inside it when that doesn't make the words too small
        float k = Math.max(0.6f, Math.min(1, Math.min(g.guiWidth(), g.guiHeight()) * 0.96f / w));
        g.pose().pushPose();
        g.pose().translate(g.guiWidth() / 2f, e.getY() - 9, 0);
        g.pose().scale(k, k, 1);
        float on = -w / 2 + w * Math.max(0, Math.min(1, e.getBossEvent().getProgress()));
        strip(g, -w / 2, w / 2, 0, 13, 0x70FF4A00, 0x70C000FF);
        strip(g, -w / 2, on, 11, 13, 0xFFFFC928, 0xFFFF5CC8);
        letters(g, font, words.getVisualOrderText(), -font.width(words) / 2f, 2, 0xFFFFFFFF);
        g.pose().popPose();
        e.setIncrement(Math.max(e.getIncrement(), 19));
    }

    private static void strip(GuiGraphics g, float x0, float x1, float y0, float y1, int left, int right) {
        VertexConsumer vc = g.bufferSource().getBuffer(RenderType.gui());
        Matrix4f m = g.pose().last().pose();
        vc.addVertex(m, x0, y0, 0).setColor(left);
        vc.addVertex(m, x0, y1, 0).setColor(left);
        vc.addVertex(m, x1, y1, 0).setColor(right);
        vc.addVertex(m, x1, y0, 0).setColor(right);
    }
}
