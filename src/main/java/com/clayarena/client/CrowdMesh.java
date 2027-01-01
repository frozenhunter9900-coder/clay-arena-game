package com.clayarena.client;

import com.clayarena.ClayArena;
import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.MeshData;
import com.mojang.blaze3d.vertex.VertexBuffer;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexFormat;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Everybody who just sits there, kept on the graphics card: building a thousand small bodies anew for every picture cost a
 * quarter of the frame rate (measured 12-26). The stands are cut into blocks, and each is one draw: little bodies near the
 * camera that looks, flat pictures of the same people in the same places far from it. A block is only built
 * again when somebody in it gets up, sits down or changes. All skins are copied into one texture.
 */
final class CrowdMesh<T> {
    /** Puts the people of a block into the vertices. view: -1 = bodies, else flat pictures for a camera in this direction (0-7). */
    interface Painter<T> { void paint(Block<T> b, CrowdMesh<T>.Sink sink, int view, long picture); }

    /** How high the place (x, z) of a block is lifted now. */
    interface Lift<T> { double at(Block<T> b, double x, double z); }

    private static final int SKIN = 64, ACROSS = 16, CELL = 4;
    static final int VIEWS = 8;
    /** How far up or down the camera may look at a flat picture (0.4 = about 22 degrees). */
    private static final double STEEP = 0.4;

    static final class Block<T> {
        final List<T> men = new ArrayList<>();
        /** Changes whenever one of them would look different. */
        long state;
        final double x, z;
        /** Which of the loose groups near the top this is; how far up the stands (0-1). */
        int layer;
        double up;
        /** Above 0: they move, and each picture is held for so many of 24 a second (Flipbook). phase: which quarter of them changes when. */
        int hold, phase;
        double half = CELL / 2.0;
        private double low = 1e9, high = -1e9;

        Block(double x, double z) {
            this.x = x;
            this.z = z;
        }

        void add(T man, double y, long looks) {
            men.add(man);
            state = state * 31 + looks + 1;
            low = Math.min(low, y);
            high = Math.max(high, y);
        }
    }

    private static final class Mesh {
        final VertexBuffer[] vb = new VertexBuffer[VIEWS + 1];
        final long[] was = new long[VIEWS + 1];
        final int[] men = new int[VIEWS + 1];
    }

    private final Map<Long, Mesh> meshes = new HashMap<>();
    private final Map<String, Integer> tiles = new HashMap<>();
    private final ResourceLocation sheet = ResourceLocation.fromNamespaceAndPath(ClayArena.MODID, "crowd_skins");
    private DynamicTexture texture;
    private ByteBufferBuilder bytes;
    private ShaderInstance shader;
    private Vec3 middle;
    /** For the test runs: what the last picture was made of. */
    int bodies, flat, blocks;

    static long key(double x, double z, int layer) { return (long) Math.floor(x / CELL) << 32 ^ (long) Math.floor(z / CELL) * 8 + layer & 0xffffffffL; }

    static <T> Block<T> block(double x, double z) { return new Block<>((Math.floor(x / CELL) + 0.5) * CELL, (Math.floor(z / CELL) + 0.5) * CELL); }

    static <T> Block<T> moving(double x, double z, int phase) {
        Block<T> b = new Block<>((Math.floor(x / 8) + 0.5) * 8, (Math.floor(z / 8) + 0.5) * 8);
        b.half = 4;
        b.phase = phase;
        return b;
    }

    static long movingKey(double x, double z, int phase) { return key(Math.floor(x / 8) * CELL, Math.floor(z / 8) * CELL, 4 + phase); }

    /** Whether somebody in this skin can be in it. */
    boolean takes(String material, ResourceLocation skin) {
        Integer n = tiles.get(material);
        if (n != null) return n >= 0;
        n = -1;
        if (texture == null) {
            texture = new DynamicTexture(SKIN * ACROSS, SKIN * ACROSS, true);
            Minecraft.getInstance().getTextureManager().register(sheet, texture);
        }
        int next = (int) tiles.values().stream().filter(k -> k >= 0).count();
        try (var in = Minecraft.getInstance().getResourceManager().open(skin); NativeImage img = NativeImage.read(in)) {
            if (img.getWidth() == SKIN && img.getHeight() == SKIN && next < ACROSS * ACROSS * 2 / 3) {
                img.copyRect(texture.getPixels(), 0, 0, next % ACROSS * SKIN, next / ACROSS * SKIN, SKIN, SKIN, false, false);
                picture(img, next);
                texture.upload();
                n = next;
            }
        } catch (java.io.IOException e) {
            ClayArena.LOGGER.warn("Clay Arena: no skin {} for the crowd", skin);
        }
        tiles.put(material, n);
        return n >= 0;
    }

    // ---- the flat pictures ------------------------------------------------------------------------------------------

    /** Size of one picture of somebody sitting, in the skin's own pixels; three of them side by side: front, back, right side. */
    static final int WIDE = 16, HIGH = 22;

    /** Their place counts from the end of the sheet, two people's to a tile. */
    private static int px(int n) { return (ACROSS * ACROSS - 1 - n / 2) % ACROSS * SKIN; }

    private static int py(int n) { return (ACROSS * ACROSS - 1 - n / 2) / ACROSS * SKIN + n % 2 * SKIN / 2; }

    /** Somebody sitting, put together from the parts of the skin. */
    private void picture(NativeImage s, int n) {
        NativeImage to = texture.getPixels();
        int x = px(n), y = py(n);
        for (int i = 0; i < 48; i++) for (int k = 0; k < SKIN / 2; k++) to.setPixelRGBA(x + i, y + k, 0);
        // front: arms, body, the soles of the feet towards us, head
        part(s, 44, 20, 4, 10, to, x, y + 8);
        part(s, 36, 52, 4, 10, to, x + 12, y + 8);
        part(s, 20, 20, 8, 12, to, x + 4, y + 8);
        part(s, 8, 16, 4, 4, to, x + 4, y + 18);
        part(s, 24, 48, 4, 4, to, x + 8, y + 18);
        part(s, 8, 8, 8, 8, to, x + 4, y);
        part(s, 40, 8, 8, 8, to, x + 4, y);
        // back
        part(s, 52, 20, 4, 10, to, x + WIDE + 12, y + 8);
        part(s, 44, 52, 4, 10, to, x + WIDE, y + 8);
        part(s, 32, 20, 8, 12, to, x + WIDE + 4, y + 8);
        part(s, 24, 8, 8, 8, to, x + WIDE + 4, y);
        part(s, 56, 8, 8, 8, to, x + WIDE + 4, y);
        // its right side, looking to the picture's right: the legs lie flat
        for (int i = 0; i < 12; i++) for (int k = 0; k < 4; k++) put(s, k, 20 + i, to, x + 2 * WIDE + 4 + i, y + 18 + k);
        part(s, 40, 20, 4, 12, to, x + 2 * WIDE + 2, y + 8);
        part(s, 0, 8, 8, 8, to, x + 2 * WIDE, y);
        part(s, 32, 8, 8, 8, to, x + 2 * WIDE, y);
    }

    private static void part(NativeImage s, int u, int v, int w, int h, NativeImage to, int x, int y) {
        for (int i = 0; i < w; i++) for (int k = 0; k < h; k++) put(s, u + i, v + k, to, x + i, y + k);
    }

    private static void put(NativeImage s, int u, int v, NativeImage to, int x, int y) {
        int c = s.getPixelRGBA(u, v);
        if ((c >>> 24) > 100) to.setPixelRGBA(x, y, c | 0xff000000);
    }

    // ---- drawing ------------------------------------------------------------------------------------------------------

    void draw(Map<Long, Block<T>> men, double flatFrom, Vec3 cam, Frustum view, Matrix4f turn, Matrix4f projection, Painter<T> painter, Lift<T> lift, double ticks) {
        bodies = flat = blocks = 0;
        if (texture == null || middle == null) return;
        RenderType type = RenderType.entityCutoutNoCull(sheet);
        type.setupRenderState();
        ShaderInstance now = RenderSystem.getShader();
        if (now != shader) { // a shader pack went on or off: it wants its own kind of vertices
            shader = now;
            for (Mesh m : meshes.values()) java.util.Arrays.fill(m.men, 0);
        }
        if (now != null) {
            Matrix4f at = new Matrix4f(turn).translate((float) (middle.x - cam.x), (float) (middle.y - cam.y), (float) (middle.z - cam.z));
            float fogFrom = RenderSystem.getShaderFogStart(), fogTo = RenderSystem.getShaderFogEnd();
            for (var e : men.entrySet()) {
                Block<T> b = e.getValue();
                if (!view.isVisible(new AABB(b.x - b.half * 1.2, b.low - 0.5, b.z - b.half * 1.2, b.x + b.half * 1.2, b.high + 1, b.z + b.half * 1.2))) continue;
                double dx = cam.x - b.x, dy = cam.y - (b.low + b.high) / 2, dz = cam.z - b.z;
                double fog = fogTo > fogFrom ? (fogDistance(dx, dy, dz) - fogFrom) / (fogTo - fogFrom) : 0;
                if (fog >= 1) continue; // nothing of it to be seen
                boolean far = b.hold == 0 && dx * dx + dy * dy + dz * dz > flatFrom * flatFrom && Math.abs(dy) < STEEP * Math.hypot(dx, dz); // (the pictures are drawn from straight ahead: from above they are crosses)
                int k = far ? Math.floorMod(Math.round((float) (Math.atan2(dz, dx) * VIEWS / (2 * Math.PI))), VIEWS) : VIEWS;
                Mesh m = meshes.computeIfAbsent(e.getKey(), i -> new Mesh());
                long picture = b.hold == 0 ? 0 : Flipbook.picture(ticks, b.hold, b.phase), state = b.state * 31 + picture;
                if (m.men[k] != b.men.size() || m.was[k] != state) build(m, k, b, painter, picture, state);
                if (m.men[k] == 0) continue;
                blocks++;
                if (far) flat += b.men.size(); else bodies += b.men.size();
                // the shader counts fog from the middle of the crowd, not from the camera: so each block gets its own amount of it
                RenderSystem.setShaderFogStart((float) (-Math.max(0, fog) * FOG));
                RenderSystem.setShaderFogEnd((float) ((1 - Math.max(0, fog)) * FOG));
                m.vb[k].bind();
                m.vb[k].drawWithShader(lift == null ? at : moved(at, b, lift), projection, now);
            }
            VertexBuffer.unbind();
            RenderSystem.setShaderFogStart(fogFrom);
            RenderSystem.setShaderFogEnd(fogTo);
        }
        type.clearRenderState();
    }

    private static final double FOG = 1e6; // so long that where in the block somebody sits makes no difference

    private static double fogDistance(double x, double y, double z) {
        double flat = Math.hypot(x, z);
        return RenderSystem.getShaderFogShape() == com.mojang.blaze3d.shaders.FogShape.CYLINDER ? Math.max(flat, Math.abs(y)) : Math.hypot(flat, y);
    }

    /** The block lies on the water: lifted and tilted as the wave is under it, so that blocks side by side stay together. */
    private Matrix4f moved(Matrix4f at, Block<T> b, Lift<T> lift) {
        double r = b.half, w = lift.at(b, b.x - r, b.z), e = lift.at(b, b.x + r, b.z), n = lift.at(b, b.x, b.z - r), s = lift.at(b, b.x, b.z + r);
        float gx = (float) ((e - w) / (2 * r)), gz = (float) ((s - n) / (2 * r));
        double high = Math.max((w + e + n + s) / 4, (Math.abs(gx) + Math.abs(gz)) * r); // (never into the seat)
        return new Matrix4f(at).mul(new Matrix4f().m01(gx).m21(gz).m31((float) (high - gx * (b.x - middle.x) - gz * (b.z - middle.z))));
    }

    private void build(Mesh m, int k, Block<T> b, Painter<T> painter, long picture, long state) {
        if (bytes == null) bytes = new ByteBufferBuilder(1 << 20);
        BufferBuilder to = new BufferBuilder(bytes, VertexFormat.Mode.QUADS, DefaultVertexFormat.NEW_ENTITY);
        painter.paint(b, new Sink(to), k == VIEWS ? -1 : k, picture);
        MeshData mesh = to.build();
        m.was[k] = state;
        m.men[k] = mesh == null ? 0 : b.men.size();
        if (mesh == null) return;
        if (m.vb[k] == null) m.vb[k] = new VertexBuffer(VertexBuffer.Usage.DYNAMIC);
        m.vb[k].bind();
        m.vb[k].upload(mesh);
        VertexBuffer.unbind();
    }

    /** Where the bodies are measured from: among the crowd, because fog is counted from here. Stays while the crowd is about there. */
    Vec3 middle(Vec3 want) {
        if (middle == null || middle.distanceToSqr(want) > 40 * 40) {
            middle = want;
            for (Mesh m : meshes.values()) java.util.Arrays.fill(m.men, 0);
        }
        return middle;
    }

    void clear() {
        for (Mesh m : meshes.values()) for (VertexBuffer vb : m.vb) if (vb != null) vb.close();
        meshes.clear();
        middle = null;
    }

    /** Puts the skin's place in the big texture into the vertices. */
    final class Sink implements VertexConsumer {
        private final VertexConsumer to;
        private float u, v;
        private int n;

        private Sink(VertexConsumer to) { this.to = to; }

        Sink skin(String material) {
            n = tiles.getOrDefault(material, 0);
            u = n % ACROSS;
            v = n / ACROSS;
            return this;
        }

        /** One flat picture. which: 0 front, 1 back, 2 the side; from (x0, y0, z0) its left lower corner to the right one, high blocks high. */
        void picture(int which, boolean mirrored, float x0, float z0, float x1, float z1, float y, float high, int overlay, int light, float nx, float nz) {
            float all = SKIN * ACROSS, a = (px(n) + which * WIDE + 0.02f) / all, b = (px(n) + (which + 1) * WIDE - 0.02f) / all, top = (py(n) + 0.02f) / all, low = (py(n) + HIGH - 0.02f) / all;
            if (mirrored) {
                float c = a;
                a = b;
                b = c;
            }
            to.addVertex(x0, y, z0).setColor(-1).setUv(a, low).setOverlay(overlay).setLight(light).setNormal(nx, 0, nz);
            to.addVertex(x1, y, z1).setColor(-1).setUv(b, low).setOverlay(overlay).setLight(light).setNormal(nx, 0, nz);
            to.addVertex(x1, y + high, z1).setColor(-1).setUv(b, top).setOverlay(overlay).setLight(light).setNormal(nx, 0, nz);
            to.addVertex(x0, y + high, z0).setColor(-1).setUv(a, top).setOverlay(overlay).setLight(light).setNormal(nx, 0, nz);
        }

        @Override public VertexConsumer addVertex(float x, float y, float z) { to.addVertex(x, y, z); return this; }
        @Override public VertexConsumer setColor(int r, int g, int b, int a) { to.setColor(r, g, b, a); return this; }
        @Override public VertexConsumer setUv(float a, float b) { to.setUv((u + a) / ACROSS, (v + b) / ACROSS); return this; }
        @Override public VertexConsumer setUv1(int a, int b) { to.setUv1(a, b); return this; }
        @Override public VertexConsumer setUv2(int a, int b) { to.setUv2(a, b); return this; }
        @Override public VertexConsumer setNormal(float x, float y, float z) { to.setNormal(x, y, z); return this; }
    }
}
