package com.clayarena.client;

import com.clayarena.ClayArena;
import com.clayarena.Cracks;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.MeshData;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexBuffer;
import com.mojang.blaze3d.vertex.VertexFormat;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.longs.Long2ByteOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import net.neoforged.neoforge.common.NeoForge;
import org.joml.Matrix4f;

import java.util.ArrayList;
import java.util.List;

/**
 * Draws the cracks ({@link CrackShape}). All of them together are one drawing on the surface: where two meet, the deeper one
 * counts, nothing lies on top of something else. Each part of the arena 8 blocks wide is one small mesh on the graphics card
 * that is only made again when a crack in it changes; a frame, also one of a TV camera, costs one draw call for each part in view.
 */
public final class CrackFx {
    private CrackFx() {}

    /** Pixels of all cracks together; past that the oldest close. */
    private static final int PIXELS = 20000;
    /** Ticks a crack takes to close. */
    private static final int CLOSE = 30;
    private static final int FAR = 96;

    private static final List<Crack> CRACKS = new ArrayList<>();
    private static final Long2ObjectOpenHashMap<Part> PARTS = new Long2ObjectOpenHashMap<>();
    private static ClientLevel world;
    private static int ticks;
    private static boolean broken;

    private static final class Crack {
        final CrackShape shape;
        final BlockPos at;
        final int life, grow;
        /** Its pixels by the part of the arena they are in. */
        final Long2ObjectOpenHashMap<IntArrayList> parts = new Long2ObjectOpenHashMap<>();
        int age, closing = -1, close = CLOSE;
        float front;

        Crack(CrackShape shape, BlockPos at, int life, int grow) {
            this.shape = shape;
            this.at = at;
            this.life = life;
            this.grow = grow;
            for (int i = 0; i < shape.pixels.length; i++) parts.computeIfAbsent(part(shape.pixels[i]), k -> new IntArrayList()).add(i);
        }

        void close(int ticks) {
            if (closing >= 0 && close - closing <= ticks) return;
            closing = 0;
            close = ticks;
        }

        /** Returns false when it is gone. */
        boolean tick() {
            age++;
            if (closing < 0 && age >= life) closing = 0;
            float was = front, g = Math.min(1, age / (float) grow);
            front = 1 - (1 - g) * (1 - g); // fast at first
            if (closing >= 0) {
                closing++;
                float back = 1 - closing / (float) close;
                front = closing % 2 == 0 || back <= 0 ? Math.min(front, back) : was; // the ends first, back to the middle
            }
            if (front != was) touch();
            return front > 0;
        }

        void touch() { for (long k : parts.keySet()) PARTS.computeIfAbsent(k, Part::new).dirty = true; }
    }

    /** 8 x 8 x 8 blocks. */
    private static final class Part {
        final int x, y, z;
        final Long2ByteOpenHashMap lines = new Long2ByteOpenHashMap();
        VertexBuffer mesh;
        boolean dirty = true, empty = true;
        /** What the surface below the lines looked like when the mesh was made. */
        long ground;

        Part(long key) {
            x = BlockPos.getX(key) * 8;
            y = BlockPos.getY(key) * 8;
            z = BlockPos.getZ(key) * 8;
        }

        void close() {
            if (mesh != null) mesh.close();
            mesh = null;
            empty = true;
        }
    }

    private static long part(long p) { return BlockPos.asLong(CrackShape.x(p) >> 4, CrackShape.y(p) >> 4, CrackShape.z(p) >> 4); }

    static void init() {
        NeoForge.EVENT_BUS.addListener(CrackFx::onTick);
        NeoForge.EVENT_BUS.addListener(CrackFx::onRender);
    }

    public static void show(Cracks.Crack p) {
        ClientLevel level = Minecraft.getInstance().level;
        if (level == null || broken) return;
        world(level);
        try {
            start(level, p);
        } catch (RuntimeException ex) {
            off(ex);
        }
    }

    private static void start(ClientLevel level, Cracks.Crack p) {
        Vec3 at = new Vec3(p.x(), p.y(), p.z()), dir = new Vec3(p.dx(), p.dy(), p.dz());
        Vec3 way = p.wall() && dir.lengthSqr() > 1e-6 ? dir.normalize() : new Vec3(0, -1, 0);
        BlockHitResult hit = level.clip(new ClipContext(at.subtract(way.scale(0.6)), at.add(way.scale(p.wall() ? 3 : 4)), ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, CollisionContext.empty()));
        if (hit.getType() == HitResult.Type.MISS || hit.isInside()) return;
        Look look = new Look(level);
        var r = new java.util.Random(p.seed());
        int axis = hit.getDirection().getAxis().ordinal(), sign = hit.getDirection().getAxisDirection().getStep(), side = axis * 2 + (sign > 0 ? 1 : 0);
        double[] in = {hit.getLocation().x * 2, hit.getLocation().y * 2, hit.getLocation().z * 2};
        in[axis] -= sign * 0.02;
        // the middle of the block that is hit, not where two of them meet: one block gets the base crack
        int[] block = {hit.getBlockPos().getX(), hit.getBlockPos().getY(), hit.getBlockPos().getZ()};
        double[] mid = in.clone();
        for (int i = 1; i < 3; i++) mid[(axis + i) % 3] = block[(axis + i) % 3] * 2 + 1 + (r.nextInt(5) - 2) / 8.0 + 0.06;
        int[] c = cell(mid);
        if (!open(look, c, axis, sign)) {
            mid = in;
            c = cell(mid);
            if (!open(look, c, axis, sign)) return;
        }
        double hard = p.hard();
        int a = (axis + 1) % 3, b = (axis + 2) % 3;
        CrackShape s = new CrackShape(look, CrackFx::line, c[0], c[1], c[2], side, (mid[a] - c[a]) * 8, (mid[b] - c[b]) * 8, hard, (1.6 + 4.2 * hard) * Math.max(0.1, p.size()),
                p.dx(), p.dy(), p.dz(), p.seed(), 200 + (int) (900 * hard));
        CRACKS.add(new Crack(s, hit.getBlockPos(), Math.max(10, Math.round(p.seconds() * 20)), 4 + (int) (6 * hard)));
        int most = Math.max(1, p.most()), sum = 0;
        for (int i = CRACKS.size() - 1, n = 0; i >= 0; i--) {
            sum += CRACKS.get(i).shape.pixels.length;
            if (++n > most || sum > PIXELS) CRACKS.get(i).close(10);
        }
        while (CRACKS.size() > most * 2) { // more than can close in time
            CRACKS.get(0).touch();
            CRACKS.remove(0);
        }
    }

    private static int[] cell(double[] d) { return new int[]{(int) Math.floor(d[0]), (int) Math.floor(d[1]), (int) Math.floor(d[2])}; }

    private static boolean open(Look look, int[] c, int axis, int sign) {
        int[] f = c.clone();
        f[axis] += sign;
        return look.at(c[0], c[1], c[2]) && !look.at(f[0], f[1], f[2]);
    }

    /** Is there a line in this pixel? */
    private static boolean line(long pixel) {
        Part p = PARTS.get(part(pixel));
        return p != null && p.lines.containsKey(pixel);
    }

    /** Craters close here (null: the whole field is whole again): the cracks around them go too. */
    static void heal(long[] at) {
        for (Crack c : CRACKS) {
            if (at == null) c.close(CLOSE);
            else for (long p : at) if (c.at.distSqr(BlockPos.of(p)) < 36) {
                c.close(CLOSE);
                break;
            }
        }
    }

    private static void world(ClientLevel level) {
        if (level == world) return;
        world = level;
        clear();
    }

    private static void clear() {
        CRACKS.clear();
        PARTS.values().forEach(Part::close);
        PARTS.clear();
    }

    private static void off(RuntimeException ex) {
        broken = true;
        clear();
        ClayArena.LOGGER.error("Clay Arena: the cracks switched themselves off", ex);
    }

    private static void onTick(ClientTickEvent.Post e) {
        Minecraft mc = Minecraft.getInstance();
        world(mc.level);
        if (mc.level == null || mc.isPaused() || CRACKS.isEmpty() && PARTS.isEmpty()) return;
        ticks++;
        try {
            CRACKS.removeIf(c -> {
                if (c.tick()) return false;
                c.touch();
                return true;
            });
            Look look = new Look(mc.level);
            int n = 0;
            for (var it = PARTS.values().iterator(); it.hasNext(); ) {
                Part p = it.next();
                if (!p.dirty && (ticks + p.x / 8 + p.z / 8 & 3) == 0 && ground(look, p.lines) != p.ground) p.dirty = true; // a block is gone, back or another one
                if (!p.dirty || ++n > 24) continue;
                make(look, p);
                if (!p.lines.isEmpty()) continue;
                p.close();
                it.remove();
            }
        } catch (RuntimeException ex) {
            off(ex);
        }
    }

    /** One number for all the surface the lines are on. */
    private static long ground(Look look, Long2ByteOpenHashMap lines) {
        long sum = 0;
        LongOpenHashSet sides = new LongOpenHashSet();
        for (long p : lines.keySet()) if (sides.add(p >> 6)) {
            int x = CrackShape.x(p), y = CrackShape.y(p), z = CrackShape.z(p), side = CrackShape.side(p);
            sum += (p >> 6) * 31 * (look.shows(x, y, z, side) ? 7 + Block.getId(look.state(x >> 1, y >> 1, z >> 1)) : 3) + Float.floatToIntBits(side == 3 ? look.top(x, y, z) : 0);
        }
        return sum;
    }

    private static void make(Look look, Part part) {
        part.dirty = false;
        Long2ByteOpenHashMap lines = part.lines;
        lines.clear();
        long key = BlockPos.asLong(part.x / 8, part.y / 8, part.z / 8);
        for (Crack c : CRACKS) {
            IntArrayList mine = c.parts.get(key);
            if (mine == null) continue;
            CrackShape s = c.shape;
            for (int k = 0; k < mine.size(); k++) {
                int i = mine.getInt(k);
                if (s.when[i] <= c.front && lines.get(s.pixels[i]) < s.depth[i]) lines.put(s.pixels[i], s.depth[i]);
            }
        }
        part.ground = ground(look, lines);
        // the colours, by side of a half block
        Long2ObjectOpenHashMap<int[]> sides = new Long2ObjectOpenHashMap<>();
        for (var it = lines.long2ByteEntrySet().fastIterator(); it.hasNext(); ) {
            var e = it.next();
            long p = e.getLongKey();
            int deep = e.getByteValue(), side = CrackShape.side(p);
            if (!look.shows(CrackShape.x(p), CrackShape.y(p), CrackShape.z(p), side)) continue;
            put(sides, p, look.color(p, CrackShape.line(deep), true));
            long q = CrackShape.beside(look, p, side / 2 == 1 ? 2 : 1, side / 2 == 1 ? 1 : -1); // the light comes from above
            if (part(q) != key || lines.containsKey(q)) continue;
            float lip = CrackShape.lip(deep, look.light(q));
            if (lip <= 0) continue;
            int color = look.color(q, lip, false);
            int[] there = sides.get(q >> 6);
            if (there == null || (there[(int) q & 63] >>> 24) < (color >>> 24)) put(sides, q, color);
        }
        BufferBuilder b = Tesselator.getInstance().begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR);
        for (var e : sides.long2ObjectEntrySet()) quads(look, part, b, e.getLongKey() << 6, e.getValue());
        MeshData mesh = b.build();
        part.empty = mesh == null;
        if (mesh == null) return;
        if (part.mesh == null) part.mesh = new VertexBuffer(VertexBuffer.Usage.DYNAMIC);
        part.mesh.bind();
        part.mesh.upload(mesh);
        VertexBuffer.unbind();
    }

    private static void put(Long2ObjectOpenHashMap<int[]> sides, long p, int color) {
        int[] s = sides.get(p >> 6);
        if (s == null) sides.put(p >> 6, s = new int[64]);
        s[(int) p & 63] = color;
    }

    /** One side of a half block; pixels of one colour next to each other are one quad. */
    private static void quads(Look look, Part part, BufferBuilder b, long p, int[] colors) {
        int side = CrackShape.side(p), axis = side / 2, u = (axis + 1) % 3, v = (axis + 2) % 3;
        int cx = CrackShape.x(p), cy = CrackShape.y(p), cz = CrackShape.z(p);
        float[] low = {cx * 0.5f - part.x, cy * 0.5f - part.y, cz * 0.5f - part.z}, at = new float[3];
        at[axis] = side == 3 ? look.top(cx, cy, cz) - part.y + 0.002f : low[axis] + ((side & 1) == 1 ? 0.502f : -0.002f);
        for (int i = 0; i < 8; i++) for (int j = 0; j < 8; ) {
            int c = colors[i << 3 | j], from = j++;
            if (c == 0) continue;
            while (j < 8 && colors[i << 3 | j] == c) j++;
            for (int k = 0; k < 4; k++) {
                at[u] = low[u] + (k == 1 || k == 2 ? i + 1 : i) / 16f;
                at[v] = low[v] + (k > 1 ? j : from) / 16f;
                b.addVertex(at[0], at[1], at[2]).setColor(c);
            }
        }
    }

    private static void onRender(RenderLevelStageEvent e) {
        if (e.getStage() != RenderLevelStageEvent.Stage.AFTER_TRANSLUCENT_BLOCKS || PARTS.isEmpty()) return;
        Vec3 cam = e.getCamera().getPosition();
        boolean set = false;
        for (Part p : PARTS.values()) {
            if (p.empty || p.mesh == null) continue;
            double x = p.x - cam.x, y = p.y - cam.y, z = p.z - cam.z;
            if ((x + 4) * (x + 4) + (y + 4) * (y + 4) + (z + 4) * (z + 4) > FAR * FAR || !e.getFrustum().isVisible(new AABB(p.x, p.y, p.z, p.x + 8, p.y + 8.3, p.z + 8))) continue;
            if (!set) {
                set = true;
                RenderSystem.enableBlend();
                RenderSystem.defaultBlendFunc();
                RenderSystem.enableDepthTest();
                RenderSystem.depthMask(false);
                RenderSystem.disableCull();
                RenderSystem.polygonOffset(-1, -10); // as the game's own cracks: never fights with the block behind it
                RenderSystem.enablePolygonOffset();
                RenderSystem.setShaderColor(1, 1, 1, 1);
                RenderSystem.setShader(GameRenderer::getPositionColorShader);
            }
            Matrix4f m = new Matrix4f(RenderSystem.getModelViewMatrix()).mul(e.getPoseStack().last().pose()).translate((float) x, (float) y, (float) z);
            p.mesh.bind();
            p.mesh.drawWithShader(m, RenderSystem.getProjectionMatrix(), RenderSystem.getShader());
        }
        if (!set) return;
        VertexBuffer.unbind();
        RenderSystem.polygonOffset(0, 0);
        RenderSystem.disablePolygonOffset();
        RenderSystem.enableCull();
        RenderSystem.depthMask(true);
        RenderSystem.disableBlend();
    }

    /** The blocks as the cracks see them, each looked up once. */
    private static final class Look implements CrackShape.Solid {
        private final ClientLevel level;
        private final BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        /** 8 bits: which of the block's half cubes are solid; x + 2y + 4z. */
        private final Long2IntOpenHashMap known = new Long2IntOpenHashMap();

        Look(ClientLevel level) {
            this.level = level;
            known.defaultReturnValue(-1);
        }

        BlockState state(int x, int y, int z) { return level.getBlockState(pos.set(x, y, z)); }

        @Override
        public boolean at(int x, int y, int z) {
            long k = BlockPos.asLong(x >> 1, y >> 1, z >> 1);
            int s = known.get(k);
            if (s < 0) known.put(k, s = solid(x >> 1, y >> 1, z >> 1));
            return (s >> ((x & 1) + 2 * (y & 1) + 4 * (z & 1)) & 1) == 1;
        }

        private int solid(int x, int y, int z) {
            BlockState s = state(x, y, z);
            if (s.isAir() || s.hasBlockEntity() || s.getRenderShape() != RenderShape.MODEL || s.getBlock() instanceof LeavesBlock) return 0;
            VoxelShape shape = s.getShape(level, pos);
            if (shape.isEmpty()) return 0;
            if (Block.isShapeFullBlock(shape)) return 255;
            if (s.getBlock() instanceof SlabBlock || s.getBlock() instanceof StairBlock) {
                int bits = 0;
                for (AABB b : shape.toAabbs()) for (int i = 0; i < 8; i++)
                    if (b.contains(0.25 + 0.5 * (i & 1), 0.25 + 0.5 * (i >> 1 & 1), 0.25 + 0.5 * (i >> 2))) bits |= 1 << i;
                return bits;
            }
            return wide(shape) && shape.bounds().maxY > 0.8 ? 255 : 0; // a path, farmland
        }

        /** Lies on the whole block below. */
        private static boolean wide(VoxelShape s) {
            AABB b = s.bounds();
            return b.minY <= 0 && b.minX <= 0 && b.minZ <= 0 && b.maxX >= 1 && b.maxZ >= 1 && s.toAabbs().size() == 1;
        }

        boolean shows(int x, int y, int z, int side) {
            int n = (side & 1) == 1 ? 1 : -1, a = side / 2;
            return at(x, y, z) && !at(x + (a == 0 ? n : 0), y + (a == 1 ? n : 0), z + (a == 2 ? n : 0));
        }

        /** How high the top of this half block really is: a path is lower, snow and carpet lie on top. */
        float top(int x, int y, int z) {
            float plain = (y + 1) * 0.5f;
            if ((y & 1) == 0) return plain;
            BlockState s = state(x >> 1, y >> 1, z >> 1);
            VoxelShape shape = s.getShape(level, pos);
            if (!shape.isEmpty() && shape.bounds().maxY < 1 && !(s.getBlock() instanceof SlabBlock)) return (y >> 1) + (float) shape.bounds().maxY;
            BlockState on = state(x >> 1, (y >> 1) + 1, z >> 1);
            if (on.isAir()) return plain;
            shape = on.getShape(level, pos);
            return !shape.isEmpty() && shape.bounds().maxY <= 0.25 && wide(shape) ? plain + (float) shape.bounds().maxY : plain;
        }

        /** How light the block of this pixel is, 0 black to 1 white, -1 glass. */
        float light(long p) {
            BlockState s = state(CrackShape.x(p) >> 1, CrackShape.y(p) >> 1, CrackShape.z(p) >> 1);
            int c = s.getMapColor(level, pos).col;
            if (c == 0 || s.getBlock() instanceof net.minecraft.world.level.block.TransparentBlock) return -1; // glass: what shows is behind it (stars under a Galaxy floor)
            return (0.3f * (c >> 16 & 255) + 0.59f * (c >> 8 & 255) + 0.11f * (c & 255)) / 255;
        }

        /** The colour of a line or of the edge beside it, as bright as the light there. */
        int color(long p, float strong, boolean line) {
            float tone = line ? CrackShape.tone(light(p)) : 1;
            if (tone > 0.1f) {
                int a = CrackShape.side(p) / 2, n = (CrackShape.side(p) & 1) == 1 ? 1 : -1;
                pos.set((CrackShape.x(p) >> 1) + (a == 0 ? n : 0), (CrackShape.y(p) >> 1) + (a == 1 ? n : 0), (CrackShape.z(p) >> 1) + (a == 2 ? n : 0));
                int l = Math.max(level.getBrightness(LightLayer.BLOCK, pos), level.getBrightness(LightLayer.SKY, pos) - level.getSkyDarken());
                tone *= (0.2f + 0.8f * Math.max(0, l) / 15) * (a == 1 ? 1 : a == 0 ? 0.6f : 0.8f);
            }
            int g = Math.round(255 * tone);
            return Math.round(255 * strong) << 24 | g << 16 | g << 8 | g;
        }
    }
}
