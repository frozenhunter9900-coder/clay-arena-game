package com.clayarena.client;

import com.clayarena.ClayArena;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.FastColor;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import net.neoforged.neoforge.common.NeoForge;
import org.joml.Matrix4f;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Red vs Blue: a pool of light in the team's colour under every soldier, so the teams are easy to tell apart whatever block,
 * armor and name colour a viewer picked. It is the soldier's shadow: it lies on the ground under the body as it
 * is drawn, over steps and slabs, and when the soldier jumps or a dance lifts it, it stays down there, wider and fainter.
 * Also shows the whole stadium: while the teams are out, the game draws at least as far as it is wide, and goes back to the
 * streamer's own render distance afterwards.
 */
public final class TeamRings {
    private static final Map<Integer, Boolean> TEAM = new HashMap<>();
    /** The light: a tint that colours the ground, and real light added on top (the type that shader packs let glow). */
    private static final RenderType TINT = RenderType.text(ResourceLocation.fromNamespaceAndPath(ClayArena.MODID, "textures/misc/light_tint.png"));
    private static final RenderType LIGHT = RenderType.eyes(ResourceLocation.fromNamespaceAndPath(ClayArena.MODID, "textures/misc/light_pool.png"));
    /** For Foxy, which draws the tint blindingly bright and the added light not at all: the type the arena's glowing text uses. */
    private static final RenderType FOXY = RenderType.beaconBeam(ResourceLocation.fromNamespaceAndPath(ClayArena.MODID, "textures/misc/light_tint.png"), true);
    /** How far the light reaches, in soldier widths, and how far down it looks for the ground, in blocks. */
    private static final double WIDE = 5.2;
    private static final int DOWN = 6;

    /** Where the body is drawn, away from the entity's own spot: a dance or a blow moves it. Filled while the soldiers are drawn. */
    private static final Map<Integer, Vector3f> BODY = new HashMap<>();
    private static final Matrix4f ROOT = new Matrix4f();

    /** Its own buffer: Iris holds back the game's shared one, which puts the layers together again in one batch. */
    private static final MultiBufferSource.BufferSource BUFFERS = MultiBufferSource.immediate(new ByteBufferBuilder(64 * 1024));

    /** One piece of ground with light on it: its corners, seen from the camera, and how much light. */
    private record Tile(float x0, float z0, float x1, float z1, float y, float cx, float cz, float reach, float light, boolean red) {}

    private TeamRings() {}

    static void init() {
        NeoForge.EVENT_BUS.addListener(TeamRings::onRender);
        NeoForge.EVENT_BUS.addListener(TeamRings::onTick);
    }

    public static void set(List<Integer> red, List<Integer> blue) {
        if (TEAM.isEmpty() && red.size() + blue.size() > 0) com.clayarena.ClayArena.LOGGER.debug("Clay Arena: team rings for {} red and {} blue", red.size(), blue.size());
        TEAM.clear();
        for (int id : red) TEAM.put(id, true);
        for (int id : blue) TEAM.put(id, false);
    }

    /** Red vs Blue is on (many soldiers, and only those looked at have a health bar). */
    public static boolean on() { return !TEAM.isEmpty(); }

    private static void onTick(ClientTickEvent.Post e) {
        if (Minecraft.getInstance().level != null) return;
        TEAM.clear(); // the world was closed
    }

    /** A soldier is about to be drawn: the pose its body moves away from. */
    public static void begin(PoseStack ps) {
        if (!TEAM.isEmpty()) ROOT.set(ps.last().pose());
    }

    /** The soldier is posed: how far its chest is from where it would be standing still. */
    public static void posed(LivingEntity e, Object model, PoseStack ps) {
        if (!TEAM.containsKey(e.getId()) || !(model instanceof HumanoidModel<?> hm)) return;
        Vector3f chest = new Vector3f(hm.body.x / 16, (hm.body.y + 6) / 16, hm.body.z / 16);
        ps.last().pose().transformPosition(chest);
        new Matrix4f(ROOT).invert().transformPosition(chest);
        chest.y -= 18 / 16f * 0.9375f * e.getScale();
        if (chest.isFinite() && chest.lengthSquared() < 16) BODY.put(e.getId(), chest);
    }

    /** Does this soldier have a light instead of the game's dark round shadow? */
    public static boolean lit(Entity e) { return TEAM.containsKey(e.getId()); }

    private static void onRender(RenderLevelStageEvent e) {
        if (e.getStage() != RenderLevelStageEvent.Stage.AFTER_TRANSLUCENT_BLOCKS || TEAM.isEmpty()) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null) return;
        Vec3 cam = e.getCamera().getPosition();
        float pt = e.getPartialTick().getGameTimeDeltaPartialTick(false);
        List<Tile> tiles = new ArrayList<>();
        for (var t : TEAM.entrySet()) {
            Entity m = mc.level.getEntity(t.getKey());
            if (m == null || !m.isAlive() || m.isInvisible()) continue;
            Vec3 p = m.getPosition(pt);
            if (p.distanceToSqr(cam) < 90 * 90) light(mc.level, m, p, cam, t.getValue(), tiles);
        }
        BODY.clear();
        if (tiles.isEmpty()) return;
        PoseStack.Pose pose = e.getPoseStack().last();
        if (foxy()) {
            VertexConsumer vc = BUFFERS.getBuffer(FOXY);
            for (Tile t : tiles) draw(vc, pose, t, t.red ? 0xFF1420 : 0x1450FF, 1.25f * t.light, 1, FOXY);
            BUFFERS.endBatch(FOXY); // on its own: in one batch the game sorts the pieces, and the middle ends up under some of them
            vc = BUFFERS.getBuffer(FOXY);
            for (Tile t : tiles) {
                draw(vc, pose, t, t.red ? 0xFFC4AC : 0xBCE4FF, 0.85f * t.light, 0.45f, FOXY); // the bright middle
            }
            BUFFERS.endBatch(FOXY);
            return;
        }
        VertexConsumer vc = BUFFERS.getBuffer(TINT);
        for (Tile t : tiles) draw(vc, pose, t, t.red ? 0xFF1428 : 0x1450FF, 0.38f * t.light * t.light, 1, TINT);
        BUFFERS.endBatch(TINT);
        vc = BUFFERS.getBuffer(LIGHT);
        for (Tile t : tiles) {
            draw(vc, pose, t, t.red ? 0xFF1E28 : 0x1E5AFF, 0.7f * t.light, 1, LIGHT);
            draw(vc, pose, t, t.red ? 0xFFA088 : 0x90C8FF, 0.55f * t.light, 0.5f, LIGHT); // the bright middle
        }
        BUFFERS.endBatch(LIGHT);
    }

    private static boolean foxy, other;
    private static long asked = Long.MIN_VALUE;

    /** Is the Foxy shader on? Asked once a second, by name, so the arena still runs without Iris. */
    private static boolean foxy() {
        long now = System.currentTimeMillis() / 1000;
        if (now == asked) return foxy;
        asked = now;
        try {
            Class<?> iris = Class.forName("net.irisshaders.iris.Iris");
            boolean on = (boolean) iris.getMethod("isPackInUseQuick").invoke(null);
            foxy = on && String.valueOf(iris.getMethod("getCurrentPackName").invoke(null)).toLowerCase(java.util.Locale.ROOT).contains("foxy");
            other = on && !foxy;
        } catch (ReflectiveOperationException | LinkageError e) {
            foxy = other = false;
        }
        return foxy;
    }

    /** Is a shader pack on that is not Foxy? */
    static boolean otherShader() {
        foxy();
        return other;
    }

    /** The light of one soldier, laid over the blocks under it. */
    private static void light(ClientLevel level, Entity m, Vec3 p, Vec3 cam, boolean red, List<Tile> out) {
        Vector3f body = BODY.get(m.getId());
        double x = p.x + (body == null ? 0 : body.x), z = p.z + (body == null ? 0 : body.z), feet = p.y;
        double floor = ground(level, x, z, feet);
        if (Double.isNaN(floor)) return;
        double w = m.getBbWidth(), tall = m.getBbHeight() * 1.85, up = Math.max(0, feet - floor + (body == null ? 0 : Math.max(0, body.y))) / tall;
        double reach = w * WIDE * (1 + 0.45 * Math.min(2, up)), light = 1 / (1 + 0.9 * up);
        for (int bx = Mth.floor(x - reach); bx <= Mth.floor(x + reach); bx++) {
            for (int bz = Mth.floor(z - reach); bz <= Mth.floor(z + reach); bz++) {
                double y = ground(level, Mth.clamp(x, bx + 0.01, bx + 0.99), Mth.clamp(z, bz + 0.01, bz + 0.99), Math.max(floor, feet));
                double drop = Math.abs(floor - y); // light on a lower step is weaker, and gone a block and a half down
                if (Double.isNaN(y) || drop > 1.5) continue;
                double lift = 0.02 + 0.0012 * Math.sqrt(p.distanceToSqr(cam)); // a little higher from far away: no flicker with the ground
                out.add(new Tile((float) (Math.max(bx, x - reach) - cam.x), (float) (Math.max(bz, z - reach) - cam.z), (float) (Math.min(bx + 1, x + reach) - cam.x),
                        (float) (Math.min(bz + 1, z + reach) - cam.z), (float) (y + lift - cam.y), (float) (x - cam.x), (float) (z - cam.z), (float) reach,
                        (float) (light * (1 - drop / 1.5)), red));
            }
        }
    }

    /** The top of the first thing to stand on under (x, z), no more than half a step above the feet; NaN if there is none near. */
    private static double ground(ClientLevel level, double x, double z, double feet) {
        BlockPos.MutableBlockPos at = new BlockPos.MutableBlockPos();
        int from = Mth.floor(feet + 0.3);
        for (int y = from; y >= from - DOWN; y--) {
            var shape = level.getBlockState(at.set(Mth.floor(x), y, Mth.floor(z))).getCollisionShape(level, at);
            if (shape.isEmpty()) continue;
            double top = y + shape.max(Direction.Axis.Y);
            if (top <= feet + 0.3) return top;
        }
        return Double.NaN;
    }

    /** size: the light's share of the tile's reach. Added light has its strength in the colour, the tint in its opacity. */
    private static void draw(VertexConsumer vc, PoseStack.Pose pose, Tile t, int rgb, float strength, float size, RenderType type) {
        boolean added = type == LIGHT;
        float r = t.reach * size, x0 = Math.max(t.x0, t.cx - r), x1 = Math.min(t.x1, t.cx + r), z0 = Math.max(t.z0, t.cz - r), z1 = Math.min(t.z1, t.cz + r);
        if (x0 >= x1 || z0 >= z1) return;
        float y = t.y + (added ? (size < 1 ? 2 : 1) * (0.003f + 0.0006f * Mth.sqrt(t.cx * t.cx + t.y * t.y + t.cz * t.cz)) : 0); // the tint fills the depth: the light must be above it
        float k = added ? Math.min(1, strength) : 1;
        int c = FastColor.ARGB32.color(added ? 255 : (int) (255 * Math.min(1, strength)), (int) ((rgb >> 16 & 255) * k), (int) ((rgb >> 8 & 255) * k), (int) ((rgb & 255) * k));
        for (int i = 0; i < 4; i++) {
            float x = i < 2 ? x0 : x1, z = i == 0 || i == 3 ? z0 : z1;
            vc.addVertex(pose, x, y, z).setColor(c).setUv((x - t.cx) / r * 0.5f + 0.5f, (z - t.cz) / r * 0.5f + 0.5f);
            if (added) vc.setOverlay(OverlayTexture.NO_OVERLAY);
            vc.setLight(0xF000F0);
            if (type != TINT) vc.setNormal(pose, 0, 1, 0);
        }
    }
}
