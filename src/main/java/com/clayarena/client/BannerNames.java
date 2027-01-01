package com.clayarena.client;

import com.clayarena.Banners;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
import it.unimi.dsi.fastutil.floats.FloatArrayList;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.util.Mth;
import net.minecraft.world.level.block.BannerBlock;
import net.minecraft.world.level.block.WallBannerBlock;
import net.minecraft.world.level.block.entity.BannerBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.RotationSegment;
import net.minecraft.world.phys.BlockHitResult;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import org.joml.Matrix4f;

/** Writes the name on an arena banner's cloth (it sways with it), and shows it in full while you look at one. */
public final class BannerNames {
    private BannerNames() {}

    /** The cloth is 20 x 40 banner pixels, the border 1 to 2 of them. */
    private static final float ROOM = 17f, PIXEL = 1 / 16f;

    /**
     * The letters of one kind on a banner, as the game laid them out: x, y, u, v of every corner. They lie at this height of the
     * cloth, and this many depth steps in front of it.
     */
    private record Layer(RenderType type, float y, int steps, int color, float[] at) {}

    /** What is written on a banner. Laying out the letters is the slow part, and a name on a banner never changes: once is enough. */
    private record Face(Component name, int cloth, List<Layer> layers) {}

    private static final Map<BannerBlockEntity, Face> FACES = new WeakHashMap<>();

    /** New resources can bring another font. */
    static void clear() { FACES.clear(); }

    public static void draw(BannerBlockEntity b, float partial, PoseStack ps, MultiBufferSource buf, int light) {
        if (b.getLevel() == null) return;
        Component name = b.getCustomName();
        if (name == null) return;
        Face face = FACES.get(b);
        int cloth = b.getBaseColor().getTextureDiffuseColor();
        if (face == null || face.name != name || face.cloth != cloth) FACES.put(b, face = new Face(name, cloth, write(name, cloth)));
        if (face.layers.isEmpty()) return;
        BlockState s = b.getBlockState();
        ps.pushPose();
        // the same moves as vanilla's BannerRenderer
        if (s.getBlock() instanceof BannerBlock) {
            ps.translate(0.5f, 0.5f, 0.5f);
            ps.mulPose(Axis.YP.rotationDegrees(-RotationSegment.convertToDegrees(s.getValue(BannerBlock.ROTATION))));
        } else {
            ps.translate(0.5f, -1 / 6f, 0.5f);
            ps.mulPose(Axis.YP.rotationDegrees(-s.getValue(WallBannerBlock.FACING).toYRot()));
            ps.translate(0, -0.3125f, -0.4375f);
        }
        ps.scale(2 / 3f, -2 / 3f, -2 / 3f);
        BlockPos p = b.getBlockPos();
        float k = ((float) Math.floorMod(p.getX() * 7 + p.getY() * 9 + p.getZ() * 13 + b.getLevel().getGameTime(), 100L) + partial) / 100f;
        ps.translate(0, -2, 0);
        ps.mulPose(Axis.XP.rotation((-0.0125f + 0.01f * Mth.cos((float) (Math.PI * 2) * k)) * (float) Math.PI));
        ps.translate(0, 0, -2 * PIXEL - 0.004f);
        ps.scale(PIXEL, PIXEL, -PIXEL);
        Matrix4f m = ps.last().pose();
        // from behind there is nothing to see: the letters have no back
        if (m.m20() * m.m30() + m.m21() * m.m31() + m.m22() * m.m32() < 0) for (Layer l : face.layers) {
            Matrix4f at = new Matrix4f(m).translate(0, l.y, 0);
            at.translate(0, 0, l.steps * step(at)); // each layer really in front of the one behind it, so none of them flickers through
            VertexConsumer vc = buf.getBuffer(l.type);
            float[] c = l.at;
            for (int i = 0; i < c.length; i += 4) vc.addVertex(at, c[i], c[i + 1], 0).setColor(l.color).setUv(c[i + 2], c[i + 3]).setLight(light);
        }
        ps.popPose();
    }

    private static List<Layer> write(Component name, int cloth) {
        List<Layer> out = new ArrayList<>();
        if (Banners.mark(name) == null) return out;
        List<Component> parts = name.getSiblings(); // ": ", who, " (", value, ")"
        if (parts.size() < 2) return out;
        String[] mark = Banners.mark(name).split(":");
        if (mark.length == 3 && (mark[0].equals("win") || mark[0].equals("fun"))) numeral(roman(mark[1]), cloth, out);
        line(plain(name).equals("UNDERDOG") ? List.of("UNDER", "DOG") : wrap(plain(name)), 8, 1f, 0xFFFFD83D, out);
        line(wrap(parts.get(1).getString().replaceAll("[\\uFE00-\\uFE0F\\u200D]", "")), 20, 1.15f, 0xFFFFFFFF, out);
        if (parts.size() > 3) line(List.of(parts.get(3).getString()), 32, 0.7f, 0xFFFFD83D, out);
        return out;
    }

    /** Has the game lay out letters here and keeps where they go. */
    private static final class Pen implements MultiBufferSource {
        private final Map<RenderType, FloatArrayList> got = new LinkedHashMap<>();

        @Override
        public VertexConsumer getBuffer(RenderType type) {
            FloatArrayList l = got.computeIfAbsent(type, t -> new FloatArrayList());
            return new VertexConsumer() {
                @Override public VertexConsumer addVertex(float x, float y, float z) { l.add(x); l.add(y); return this; }
                @Override public VertexConsumer setColor(int r, int g, int b, int a) { return this; } // one color for the whole layer
                @Override public VertexConsumer setUv(float u, float v) { l.add(u); l.add(v); return this; }
                @Override public VertexConsumer setUv1(int u, int v) { return this; }
                @Override public VertexConsumer setUv2(int u, int v) { return this; }
                @Override public VertexConsumer setNormal(float x, float y, float z) { return this; }
            };
        }

        void done(float y, int steps, int color, List<Layer> out) {
            got.forEach((t, l) -> { if (!l.isEmpty()) out.add(new Layer(t, y, steps, color, l.toFloatArray())); });
        }
    }

    /** How far apart (in this matrix's units) two layers must be at this distance for the depth buffer to tell them apart. */
    private static float step(Matrix4f m) {
        double d2 = m.m30() * m.m30() + m.m31() * m.m31() + m.m32() * m.m32();
        double unit = Math.sqrt(m.m20() * m.m20() + m.m21() * m.m21() + m.m22() * m.m22());
        return (float) (Math.max(0.0015, 2.4e-6 * d2) / Math.max(1e-6, unit));
    }

    /** The stream's number, as tall as the cloth, in a darker shade of it behind the words. */
    private static void numeral(String s, int cloth, List<Layer> out) {
        Font f = Minecraft.getInstance().font;
        float w = f.width(s) - 1; // without the gap after the last letter
        Pen pen = new Pen();
        f.drawInBatch(s, -w / 2, -3.5f, -1, false, new Matrix4f().scale(Math.min(4.2f, 15 / w), 32 / 7f, 1), pen, Font.DisplayMode.NORMAL, 0, 0);
        pen.done(20, 1, 0xFF000000 | (cloth >> 1 & 0x7F7F7F), out);
    }

    private static String roman(String number) {
        int n = Integer.parseInt(number);
        int[] v = {100, 90, 50, 40, 10, 9, 5, 4, 1};
        String[] r = {"C", "XC", "L", "XL", "X", "IX", "V", "IV", "I"};
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < v.length; i++) for (; n >= v[i]; n -= v[i]) b.append(r[i]);
        return b.toString();
    }

    private static String plain(Component c) {
        return c.plainCopy().getString();
    }

    /** On two lines when that makes it bigger. */
    private static List<String> wrap(String s) {
        Font f = Minecraft.getInstance().font;
        List<String> best = List.of(s);
        int w = f.width(s);
        for (int i = s.indexOf(' '); i > 0; i = s.indexOf(' ', i + 1)) {
            List<String> two = new ArrayList<>(List.of(s.substring(0, i), s.substring(i + 1)));
            int tw = Math.max(f.width(two.get(0)), f.width(two.get(1)));
            if (tw < w && w > 16) {
                best = two;
                w = tw;
            }
        }
        return best;
    }

    /** Lines centred on this height of the cloth, as big as fits across it (at most max). */
    private static void line(List<String> lines, float y, float max, int color, List<Layer> out) {
        Font f = Minecraft.getInstance().font;
        int w = 1;
        for (String l : lines) w = Math.max(w, f.width(l));
        float scale = Math.min(max, ROOM / w);
        Matrix4f m = new Matrix4f().scale(scale, scale, 1);
        Pen back = new Pen(), front = new Pen();
        for (int i = 0; i < lines.size(); i++) {
            FormattedCharSequence t = Component.literal(lines.get(i)).getVisualOrderText();
            float x = -f.width(t) / 2f, top = (i - lines.size() / 2f) * 9 + 0.5f;
            for (int dx = -1; dx <= 1; dx++)
                for (int dy = -1; dy <= 1; dy++) if (dx != 0 || dy != 0) f.drawInBatch(t, x + dx, top + dy, -1, false, m, back, Font.DisplayMode.NORMAL, 0, 0);
            f.drawInBatch(t, x, top, -1, false, m, front, Font.DisplayMode.NORMAL, 0, 0);
        }
        back.done(y, 2, 0xFF101010, out);
        front.done(y, 3, color, out);
    }

    /** Looking at an arena banner: its whole name above the hotbar. */
    static void look(Minecraft mc) {
        if (mc.level == null || !(mc.hitResult instanceof BlockHitResult h) || !(mc.level.getBlockEntity(h.getBlockPos()) instanceof BannerBlockEntity b)) return;
        if (Banners.mark(b.getCustomName()) != null) mc.gui.setOverlayMessage(b.getCustomName(), false);
    }
}
