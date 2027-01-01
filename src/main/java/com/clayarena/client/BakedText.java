package com.clayarena.client;

import com.clayarena.ClayArena;
import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.platform.TextureUtil;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.AbstractTexture;
import net.minecraft.network.chat.TextColor;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.util.FormattedCharSequence;
import org.joml.Matrix4f;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Text with its outline as one flat picture (layers stacked in the world flicker and shift when you get close or
 * look from the side). Every line of text is painted once into a sheet, letters and outline together, and then drawn as a
 * single surface like any name tag. A second sheet holds the letters alone, for the glow. The letters are white in the sheet,
 * so their color (one per letter if need be) comes from the surface; the outline is black and stays black.
 */
final class BakedText {
    private BakedText() {}

    private static final int SIZE = 2048, MIPS = 2, ALIGN = 1 << MIPS;
    /** Sheets kept at most; past that the oldest goes, and what is still in use is painted again. */
    private static final int MOST = 3;

    /** Where a line of text is in its sheet, and the box it covers around its own origin, in font pixels. */
    private record Baked(Sheet sheet, float u0, float v0, float u1, float v1, float x0, float y0, float x1, float y1, float[] ends) {}

    /** Like the game's own text, whose shader leaves out everything fainter than a tenth. */
    private static final class Faint extends RenderType {
        private Faint() { super("", null, null, 0, false, false, () -> { }, () -> { }); }

        static RenderType of(ResourceLocation at) {
            return create("clayarena_faint_text", com.mojang.blaze3d.vertex.DefaultVertexFormat.POSITION_TEX_COLOR, com.mojang.blaze3d.vertex.VertexFormat.Mode.QUADS, 786432, false, true,
                    CompositeState.builder().setShaderState(new net.minecraft.client.renderer.RenderStateShard.ShaderStateShard(net.minecraft.client.renderer.GameRenderer::getPositionTexColorShader))
                            .setTextureState(new net.minecraft.client.renderer.RenderStateShard.TextureStateShard(at, false, false))
                            .setTransparencyState(TRANSLUCENT_TRANSPARENCY).setWriteMaskState(COLOR_WRITE).createCompositeState(false));
        }
    }

    private static final class Sheet {
        final RenderType both, letters, faint;
        final ResourceLocation bothAt, lettersAt;
        final SheetTexture a = new SheetTexture(), b = new SheetTexture();
        final List<String> keys = new ArrayList<>();
        int x, y, row;

        Sheet(int n) {
            bothAt = ResourceLocation.fromNamespaceAndPath(ClayArena.MODID, "text/both" + n);
            lettersAt = ResourceLocation.fromNamespaceAndPath(ClayArena.MODID, "text/letters" + n);
            var tm = Minecraft.getInstance().getTextureManager();
            tm.register(bothAt, a);
            tm.register(lettersAt, b);
            both = RenderType.text(bothAt);
            faint = Faint.of(bothAt);
            letters = RenderType.text(lettersAt);
        }

        /** The top left corner for a picture this big, or null if the sheet is full. */
        int[] room(int w, int h) {
            if (x + w > SIZE) {
                x = 0;
                y += row;
                row = 0;
            }
            if (y + h > SIZE) return null;
            int[] at = {x, y};
            x += w;
            row = Math.max(row, h);
            return at;
        }

        void close() {
            var tm = Minecraft.getInstance().getTextureManager();
            tm.release(bothAt);
            tm.release(lettersAt);
        }
    }

    /** Sharp up close, smooth from afar. */
    private static final class SheetTexture extends AbstractTexture {
        SheetTexture() { TextureUtil.prepareImage(getId(), MIPS, SIZE, SIZE); }

        @Override
        public void load(ResourceManager rm) {}

        @Override
        public void setFilter(boolean blur, boolean mipmap) {
            bind();
            GlStateManager._texParameter(3553, 10241, 9987); // smaller than painted: blended between the small copies
            GlStateManager._texParameter(3553, 10240, 9728); // bigger: the sharp pixels
        }

        /** Puts a picture in, with its half and quarter size copies. */
        void put(int[] argb, int w, int h, int x, int y) {
            for (int level = 0; ; level++) {
                try (NativeImage img = new NativeImage(w, h, false)) {
                    for (int j = 0; j < h; j++) for (int i = 0; i < w; i++) {
                        int c = argb[j * w + i];
                        img.setPixelRGBA(i, j, c & 0xFF00FF00 | c >> 16 & 0xFF | (c & 0xFF) << 16);
                    }
                    bind();
                    img.upload(level, x >> level, y >> level, 0, 0, w, h, false, false);
                }
                if (level == MIPS) break;
                argb = half(argb, w, h);
                w /= 2;
                h /= 2;
            }
        }

        private static int[] half(int[] p, int w, int h) {
            int[] out = new int[w / 2 * (h / 2)];
            for (int j = 0; j < h / 2; j++) for (int i = 0; i < w / 2; i++) {
                int a = 0, r = 0, g = 0, b = 0;
                for (int k = 0; k < 4; k++) {
                    int c = p[(j * 2 + k / 2) * w + i * 2 + k % 2], ca = c >>> 24;
                    a += ca;
                    r += (c >> 16 & 255) * ca;
                    g += (c >> 8 & 255) * ca;
                    b += (c & 255) * ca;
                }
                out[j * (w / 2) + i] = a == 0 ? 0 : a / 4 << 24 | r / a << 16 | g / a << 8 | b / a;
            }
            return out;
        }
    }

    private static final Map<String, Baked> BAKED = new HashMap<>();
    private static final List<Sheet> SHEETS = new ArrayList<>();
    private static int made;

    /** Between frames: makes room. Never in the middle of one, when text waiting to be drawn still needs its sheet. */
    static void tick() {
        while (SHEETS.size() > MOST) {
            Sheet old = SHEETS.remove(0);
            for (String k : old.keys) BAKED.remove(k);
            old.close();
        }
    }

    /** New resources can bring another font. */
    static void clear() {
        for (Sheet s : SHEETS) s.close();
        SHEETS.clear();
        BAKED.clear();
        ATLASES.clear();
        SEEN.clear();
        PLAIN.clear();
        BannerNames.clear();
    }

    /** Words without colors of their own that are drawn again and again: what they are called in the sheets. */
    private static final Map<FormattedCharSequence, String> PLAIN = new java.util.IdentityHashMap<>();

    /** This very text comes back in every picture, and none of its letters has a color or a look of its own. */
    static void plain(FormattedCharSequence s, String shown) {
        PLAIN.put(s, shown);
    }

    static void forgetPlain() { PLAIN.clear(); }

    /** One line at (x, y), the color of letters that have none of their own is argb, whose opacity goes for everything. glow: the source for the letters' glow, or null. */
    static void draw(Font font, FormattedCharSequence s, float x, float y, Matrix4f m, MultiBufferSource buf, Glow.Source glow, int argb) {
        String known = PLAIN.get(s);
        Baked was = known == null ? null : BAKED.get(known);
        if (was != null) {
            boolean faint = argb >>> 24 < 150;
            surface(was, buf.getBuffer(faint ? was.sheet.faint : was.sheet.both), x, y, m, argb, List.of(argb & 0xFFFFFF), new float[]{was.x1});
            if (glow != null && !faint) surface(was, glow.only(was.sheet.letters), x, y, m, argb, List.of(argb & 0xFFFFFF), new float[]{was.x1});
            return;
        }
        StringBuilder key = new StringBuilder();
        List<Integer> colors = new ArrayList<>();
        s.accept((n, style, cp) -> {
            key.appendCodePoint(cp);
            int look = (style.isBold() ? 1 : 0) | (style.isItalic() ? 2 : 0) | (style.isUnderlined() ? 4 : 0) | (style.isStrikethrough() ? 8 : 0);
            if (look != 0) key.append((char) look);
            if (!style.getFont().equals(net.minecraft.network.chat.Style.DEFAULT_FONT)) key.append('\u0010').append(style.getFont()).append('\u0010');
            if (pic(style) != null) key.append('\u0011').append(pic(style)).append('\u0011');
            TextColor c = style.getColor();
            colors.add(c == null ? argb & 0xFFFFFF : c.getValue());
            return true;
        });
        if (colors.isEmpty()) return;
        String k = key.toString();
        Baked b = BAKED.get(k);
        if (b == null) {
            if (BAKED.containsKey(k)) return; // nothing to see: only spaces
            b = bake(font, s, k);
            BAKED.put(k, b);
            if (b == null) return;
        }
        boolean faint = argb >>> 24 < 150;
        surface(b, buf.getBuffer(faint ? b.sheet.faint : b.sheet.both), x, y, m, argb, colors);
        if (glow != null && !faint) surface(b, glow.only(b.sheet.letters), x, y, m, argb, colors);
    }

    /** The surface, cut between letters only where the color changes. */
    private static void surface(Baked b, VertexConsumer vc, float x, float y, Matrix4f m, int argb, List<Integer> colors) { surface(b, vc, x, y, m, argb, colors, b.ends); }

    private static void surface(Baked b, VertexConsumer vc, float x, float y, Matrix4f m, int argb, List<Integer> colors, float[] ends) {
        float from = b.x0;
        int n = Math.min(colors.size(), ends.length);
        for (int i = 0; i < n; i++) {
            if (i + 1 < n && colors.get(i + 1).equals(colors.get(i))) continue;
            float to = i + 1 == n ? b.x1 : Math.min(b.x1, Math.max(from, ends[i]));
            if (to <= from) continue;
            int c = argb & 0xFF000000 | colors.get(i);
            float u0 = b.u0 + (b.u1 - b.u0) * (from - b.x0) / (b.x1 - b.x0), u1 = b.u0 + (b.u1 - b.u0) * (to - b.x0) / (b.x1 - b.x0);
            vc.addVertex(m, x + from, y + b.y0, 0).setColor(c).setUv(u0, b.v0).setLight(0xF000F0);
            vc.addVertex(m, x + from, y + b.y1, 0).setColor(c).setUv(u0, b.v1).setLight(0xF000F0);
            vc.addVertex(m, x + to, y + b.y1, 0).setColor(c).setUv(u1, b.v1).setLight(0xF000F0);
            vc.addVertex(m, x + to, y + b.y0, 0).setColor(c).setUv(u1, b.v0).setLight(0xF000F0);
            from = to;
        }
    }

    // ---- painting -----------------------------------------------------------------------------------------

    private record Atlas(int[] argb, int w, int h) {}

    private static final Map<ResourceLocation, Atlas> ATLASES = new HashMap<>();
    /** Letters known to be in the copy of their atlas (the game adds letters to it as they are first used). */
    private static final Set<String> SEEN = new HashSet<>();
    private static final Pattern TEXTURE = Pattern.compile("texture\\[Optional\\[([a-z0-9_.\\-]+:[a-z0-9_./\\-]+)\\]");

    /** One letter as the game would draw it: four corners of x, y, u, v. */
    private static final class Glyph {
        ResourceLocation atlas;
        boolean red;
        final float[][] at = new float[4][4];
        int n;
    }

    /** The picture these two spaces stand for (NamePics), or null. */
    private static String pic(net.minecraft.network.chat.Style style) {
        String s = style.getInsertion();
        return s != null && s.startsWith(NamePics.PIC) ? s.substring(NamePics.PIC.length()) : null;
    }

    /** A picture among the letters: where it starts. */
    private record Spot(NamePics.Image img, float x) {}

    /** Puts a picture in, blended down to size. */
    private static void paint(Spot p, int[] out, int stride, int w, int h, float x0, float y0, int dots) {
        int n = Math.round(NamePics.SIZE * dots), left = Math.round((p.x - x0) * dots), top = Math.round((NamePics.TOP - y0) * dots);
        for (int j = 0; j < n; j++) for (int i = 0; i < n; i++) {
            if (left + i < 0 || left + i >= w || top + j < 0 || top + j >= h) continue;
            int a = 0, r = 0, g = 0, b = 0;
            for (int k = 0; k < 16; k++) {
                int u = (int) ((i + (k % 4 + 0.5f) / 4) * p.img.w() / n), v = (int) ((j + (k / 4 + 0.5f) / 4) * p.img.h() / n);
                int c = p.img.argb()[v * p.img.w() + u], ca = c >>> 24;
                a += ca;
                r += (c >> 16 & 255) * ca;
                g += (c >> 8 & 255) * ca;
                b += (c & 255) * ca;
            }
            if (a / 16 >= 26) out[(top + j) * stride + left + i] = a / 16 << 24 | r / a << 16 | g / a << 8 | b / a;
        }
    }

    /** A picture's soft rim over the outline. */
    private static int overOutline(int c) {
        int a = c >>> 24;
        if (a == 255) return c;
        double under = ArenaText.OUTLINE * (255 - a), all = a + under, k = a / all;
        return (int) Math.round(all) << 24 | (int) ((c >> 16 & 255) * k) << 16 | (int) ((c >> 8 & 255) * k) << 8 | (int) ((c & 255) * k);
    }

    private static Baked bake(Font font, FormattedCharSequence s, String key) {
        // the game draws the line, we only write down where each letter goes
        Map<RenderType, List<Glyph>> got = new java.util.LinkedHashMap<>();
        font.drawInBatch(s, 0, 0, 0xFFFFFFFF, false, new Matrix4f(), type -> new Notes(got.computeIfAbsent(type, t -> new ArrayList<>())), Font.DisplayMode.NORMAL, 0, 0xF000F0);
        List<Glyph> glyphs = new ArrayList<>();
        Set<ResourceLocation> fresh = new HashSet<>();
        for (var e : got.entrySet()) {
            String name = e.getKey().toString();
            Matcher t = TEXTURE.matcher(name);
            if (!t.find()) continue;
            ResourceLocation at = ResourceLocation.parse(t.group(1));
            for (Glyph g : e.getValue()) {
                if (g.n < 4) continue;
                g.atlas = at;
                g.red = name.contains("text_intensity");
                if (SEEN.add(at + " " + g.at[0][2] + " " + g.at[0][3]) && fresh.add(at)) ATLASES.put(at, read(at, g.red));
                glyphs.add(g);
            }
        }
        float x0 = 1e9f, y0 = 1e9f, x1 = -1e9f, y1 = -1e9f;
        for (Glyph g : glyphs) for (float[] c : g.at) {
            x0 = Math.min(x0, c[0]);
            x1 = Math.max(x1, c[0]);
            y0 = Math.min(y0, c[1]);
            y1 = Math.max(y1, c[1]);
        }
        List<Spot> pics = new ArrayList<>();
        float[] go = {0};
        boolean[] second = {false};
        s.accept((n, style, cp) -> {
            String id = pic(style);
            NamePics.Image img = id == null || second[0] ? null : NamePics.image(id);
            if (img != null) pics.add(new Spot(img, go[0]));
            second[0] = id != null && !second[0];
            go[0] += font.getSplitter().stringWidth(FormattedCharSequence.codepoint(cp, style));
            return true;
        });
        for (Spot p : pics) {
            x0 = Math.min(x0, p.x);
            x1 = Math.max(x1, p.x + NamePics.SIZE);
            y0 = Math.min(y0, NamePics.TOP);
            y1 = Math.max(y1, NamePics.TOP + NamePics.SIZE);
        }
        if (glyphs.isEmpty() && pics.isEmpty()) return null;
        x0 = (float) Math.floor(x0) - 1;
        y0 = (float) Math.floor(y0) - 1;
        x1 = (float) Math.ceil(x1) + 1;
        y1 = (float) Math.ceil(y1) + 1;
        // four dots per font pixel, two for a very long line; the outline is half a font pixel wide
        int dots = (x1 - x0) * 4 <= SIZE - ALIGN ? 4 : 2, reach = dots / 2;
        if ((x1 - x0) * dots > SIZE - ALIGN) x1 = x0 + (SIZE - ALIGN) / dots;
        int w = Math.round((x1 - x0) * dots), h = Math.round((y1 - y0) * dots);
        int pw = (w + 2 * ALIGN - 1) / ALIGN * ALIGN, ph = (h + 2 * ALIGN - 1) / ALIGN * ALIGN; // a gap to the next one
        int[] letters = new int[pw * ph], both = new int[pw * ph];
        for (Glyph g : glyphs) paint(g, letters, pw, w, h, x0, y0, dots);
        try {
            for (Spot p : pics) paint(p, letters, pw, w, h, x0, y0, dots);
        } catch (RuntimeException e) {
            NamePics.fail(e);
        }
        int black = (int) Math.round(255 * ArenaText.OUTLINE) << 24;
        boolean[] beside = new boolean[pw * h]; // a letter this near in the same row; then the rows this near
        for (int j = 0; j < h; j++) for (int i = 0; i < w; i++) {
            if (letters[j * pw + i] == 0) continue;
            for (int a = Math.max(0, i - reach); a <= Math.min(w - 1, i + reach); a++) beside[j * pw + a] = true;
        }
        for (int j = 0; j < h; j++) for (int i = 0; i < w; i++) {
            int c = letters[j * pw + i];
            if (c != 0) {
                both[j * pw + i] = overOutline(c);
                continue;
            }
            for (int b = Math.max(0, j - reach); b <= Math.min(h - 1, j + reach); b++) if (beside[b * pw + i]) {
                both[j * pw + i] = black;
                break;
            }
        }
        Sheet sheet = SHEETS.isEmpty() ? null : SHEETS.get(SHEETS.size() - 1);
        int[] at = sheet == null ? null : sheet.room(pw, ph);
        if (at == null) {
            SHEETS.add(sheet = new Sheet(made++));
            at = sheet.room(pw, ph);
        }
        sheet.a.put(both, pw, ph, at[0], at[1]);
        sheet.b.put(letters, pw, ph, at[0], at[1]);
        sheet.keys.add(key);
        // where each letter ends, for the colors
        List<Float> ends = new ArrayList<>();
        float[] pen = {0};
        s.accept((n, style, cp) -> {
            pen[0] += font.getSplitter().stringWidth(FormattedCharSequence.codepoint(cp, style));
            ends.add(pen[0]);
            return true;
        });
        float[] cuts = new float[ends.size()];
        for (int i = 0; i < cuts.length; i++) cuts[i] = ends.get(i) - 0.5f; // the letter's own right edge is a pixel before that
        float d = 1f / SIZE;
        return new Baked(sheet, at[0] * d, at[1] * d, (at[0] + w) * d, (at[1] + h) * d, x0, y0, x1, y1, cuts);
    }

    private static void paint(Glyph g, int[] out, int stride, int w, int h, float x0, float y0, int dots) {
        Atlas at = ATLASES.get(g.atlas);
        if (at == null) return;
        // corners: top left, bottom left, bottom right, top right (slanted when italic)
        float[] tl = g.at[0], bl = g.at[1], br = g.at[2], tr = g.at[3];
        if (bl[1] <= tl[1]) return;
        int j0 = Math.max(0, (int) Math.floor((tl[1] - y0) * dots)), j1 = Math.min(h - 1, (int) Math.ceil((bl[1] - y0) * dots));
        for (int j = j0; j <= j1; j++) {
            float t = ((j + 0.5f) / dots + y0 - tl[1]) / (bl[1] - tl[1]);
            if (t < 0 || t >= 1) continue;
            float left = tl[0] + (bl[0] - tl[0]) * t, right = tr[0] + (br[0] - tr[0]) * t;
            if (right <= left) continue;
            int i0 = Math.max(0, (int) Math.floor((left - x0) * dots)), i1 = Math.min(w - 1, (int) Math.ceil((right - x0) * dots));
            for (int i = i0; i <= i1; i++) {
                float q = ((i + 0.5f) / dots + x0 - left) / (right - left);
                if (q < 0 || q >= 1) continue;
                int u = (int) ((tl[2] + (tr[2] - tl[2]) * q) * at.w), v = (int) ((tl[3] + (bl[3] - tl[3]) * t) * at.h);
                if (u < 0 || v < 0 || u >= at.w || v >= at.h) continue;
                int c = at.argb[v * at.w + u];
                if (c >>> 24 >= 26) out[j * stride + i] = c | 0xFF000000;
            }
        }
    }

    /** A copy of a font atlas as it is right now. */
    private static Atlas read(ResourceLocation at, boolean red) {
        Minecraft.getInstance().getTextureManager().getTexture(at).bind();
        int w = GlStateManager._getTexLevelParameter(3553, 0, 4096), h = GlStateManager._getTexLevelParameter(3553, 0, 4097);
        if (w <= 0 || h <= 0) return null;
        int[] out = new int[w * h];
        try (NativeImage img = new NativeImage(w, h, false)) {
            img.downloadTexture(0, false);
            for (int j = 0; j < h; j++) for (int i = 0; i < w; i++) {
                int c = img.getPixelRGBA(i, j); // alpha, blue, green, red
                out[j * w + i] = red ? (c & 255) << 24 | 0xFFFFFF : c & 0xFF00FF00 | c >> 16 & 0xFF | (c & 0xFF) << 16;
            }
        }
        return new Atlas(out, w, h);
    }

    /** Writes down the letters' corners instead of drawing them. */
    private static final class Notes implements VertexConsumer {
        private final List<Glyph> out;
        private Glyph g;

        Notes(List<Glyph> out) { this.out = out; }

        @Override
        public VertexConsumer addVertex(float x, float y, float z) {
            if (g == null || g.n == 4) out.add(g = new Glyph());
            g.at[g.n][0] = x;
            g.at[g.n++][1] = y;
            return this;
        }

        @Override
        public VertexConsumer setUv(float u, float v) {
            g.at[g.n - 1][2] = u;
            g.at[g.n - 1][3] = v;
            return this;
        }

        @Override
        public VertexConsumer setColor(int r, int gr, int b, int a) { return this; }

        @Override
        public VertexConsumer setUv1(int u, int v) { return this; }

        @Override
        public VertexConsumer setUv2(int u, int v) { return this; }

        @Override
        public VertexConsumer setNormal(float x, float y, float z) { return this; }
    }
}
