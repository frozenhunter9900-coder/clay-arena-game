package com.clayarena.client;

import com.clayarena.ClayArena;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.resources.ResourceLocation;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A little emission for the arena's text, pictures and health bars (they look dull under shaders).
 * Everything drawn through a {@link Source} is drawn as usual, and on {@link Source#finish()} once more in the
 * beacon-beam render type, which shader packs render as emissive (gbuffers_beaconbeam) and vanilla draws full-bright:
 * a translucent copy at {@link #STRENGTH} of the original's opacity on top. The copies are written after the originals
 * (never at the same time), because the immediate buffer source can only fill one non-fixed render type at once.
 */
public final class Glow {
    /** How much of each pixel glows (0..1). */
    public static final float STRENGTH = 1.0f;
    private static final ResourceLocation WHITE = ResourceLocation.fromNamespaceAndPath(ClayArena.MODID, "textures/misc/white.png");
    private static final Pattern TEXTURE = Pattern.compile("texture\\[Optional\\[([a-z0-9_.\\-]+:[a-z0-9_./\\-]+)\\]");
    private static final Map<RenderType, RenderType> GLOW = new HashMap<>();

    private Glow() {}

    public static Source wrap(MultiBufferSource src) {
        return new Source(src, STRENGTH);
    }

    /** Same, with its own glow strength (0..1), e.g. 0.5 for the fighters' name tags and health bars. */
    public static Source wrap(MultiBufferSource src, float strength) {
        return new Source(src, strength);
    }

    private static RenderType glowType(RenderType rt) {
        return GLOW.computeIfAbsent(rt, r -> {
            String s = r.toString();
            if (s.contains("beacon_beam")) return null;
            Matcher m = TEXTURE.matcher(s);
            ResourceLocation tex = WHITE; // plain colour quads (bars, backgrounds): a white texture
            if (m.find()) {
                ResourceLocation t = ResourceLocation.tryParse(m.group(1));
                if (t != null) tex = t;
            }
            return RenderType.beaconBeam(tex, true);
        });
    }

    /** A buffer source that draws as usual and remembers a glowing copy of every vertex. */
    public static final class Source implements MultiBufferSource {
        private final MultiBufferSource src;
        private final Map<RenderType, List<float[]>> pending = new LinkedHashMap<>();

        private final float strength;

        Source(MultiBufferSource src, float strength) {
            this.src = src;
            this.strength = strength;
        }

        @Override
        public VertexConsumer getBuffer(RenderType rt) {
            VertexConsumer main = src.getBuffer(rt);
            RenderType g = glowType(rt);
            return g == null ? main : new Tee(main, pending.computeIfAbsent(g, k -> new ArrayList<>()));
        }

        /** Only the glowing copy of what is drawn into this, not the thing itself. */
        VertexConsumer only(RenderType rt) {
            RenderType g = glowType(rt);
            return new Tee(NOTHING, g == null ? new ArrayList<>() : pending.computeIfAbsent(g, k -> new ArrayList<>()));
        }

        /** Writes the glow copies (call once everything has been drawn through this source). */
        public void finish() {
            for (var e : pending.entrySet()) {
                if (e.getValue().isEmpty()) continue;
                VertexConsumer vc = src.getBuffer(e.getKey());
                List<float[]> vs = e.getValue();
                for (int q = 0; q + 3 < vs.size(); q += 4) {
                    // whole quads only; nearly invisible ones (the faint see-through name pass) get no glow
                    boolean skip = true;
                    for (int i = q; i < q + 4; i++) if (vs.get(i)[8] >= 40) skip = false;
                    if (skip) continue;
                    for (int i = q; i < q + 4; i++) {
                        float[] p = vs.get(i);
                        int light = Float.floatToRawIntBits(p[9]);
                        boolean dark = p[5] + p[6] + p[7] < 90;
                        // a little toward the camera (it sits at the origin here) so the glow draws in front of the original
                        double len = Math.sqrt(p[0] * p[0] + p[1] * p[1] + p[2] * p[2]);
                        double f = len < 1e-3 ? 1 : Math.max(0, 1 - (0.015 + 0.004 * len) / len);
                        vc.addVertex((float) (p[0] * f), (float) (p[1] * f), (float) (p[2] * f))
                                .setColor((int) p[5], (int) p[6], (int) p[7], dark ? (int) p[8] : Math.round(p[8] * strength))
                                .setUv(p[3], p[4]).setUv2(light & 0xFFFF, light >> 16 & 0xFFFF).setNormal(0, 0, 1);
                    }
                }
            }
            pending.clear();
        }
    }

    private static final VertexConsumer NOTHING = new VertexConsumer() {
        @Override public VertexConsumer addVertex(float x, float y, float z) { return this; }
        @Override public VertexConsumer setColor(int r, int g, int b, int a) { return this; }
        @Override public VertexConsumer setUv(float u, float v) { return this; }
        @Override public VertexConsumer setUv1(int u, int v) { return this; }
        @Override public VertexConsumer setUv2(int u, int v) { return this; }
        @Override public VertexConsumer setNormal(float x, float y, float z) { return this; }
    };

    /** Passes every vertex on unchanged and records its copy. */
    private static final class Tee implements VertexConsumer {
        private final VertexConsumer main;
        private final List<float[]> out;
        private float[] cur;

        Tee(VertexConsumer main, List<float[]> out) {
            this.main = main;
            this.out = out;
        }

        @Override
        public VertexConsumer addVertex(float x, float y, float z) {
            main.addVertex(x, y, z);
            cur = new float[]{x, y, z, 0, 0, 255, 255, 255, 255, Float.intBitsToFloat(0xF000F0)};
            if (out.size() < 200_000) out.add(cur);
            return this;
        }

        @Override
        public VertexConsumer setColor(int r, int g, int b, int a) {
            main.setColor(r, g, b, a);
            if (cur != null) {
                cur[5] = r;
                cur[6] = g;
                cur[7] = b;
                cur[8] = a;
            }
            return this;
        }

        @Override
        public VertexConsumer setUv(float u, float v) {
            main.setUv(u, v);
            if (cur != null) {
                cur[3] = u;
                cur[4] = v;
            }
            return this;
        }

        @Override
        public VertexConsumer setUv1(int u, int v) {
            main.setUv1(u, v);
            return this;
        }

        @Override
        public VertexConsumer setUv2(int u, int v) {
            main.setUv2(u, v);
            if (cur != null) cur[9] = Float.intBitsToFloat((u & 0xFFFF) | (v << 16));
            return this;
        }

        @Override
        public VertexConsumer setNormal(float x, float y, float z) {
            main.setNormal(x, y, z);
            return this;
        }
    }
}
