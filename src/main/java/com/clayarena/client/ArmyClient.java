package com.clayarena.client;

import com.clayarena.ArenaConfig;
import com.clayarena.ArmyNet;
import com.clayarena.ClayArena;
import com.clayarena.Soldiers;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.LivingEntityRenderer;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Display;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import net.neoforged.neoforge.common.NeoForge;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Draws the soldiers that have no entity (thousands of them, faked). Close by, and for whoever speaks or is
 * looked at, with a soldier that was never put into the world and the game's own drawing: gear, name and chat bubble come
 * with it. Further away only the body, further still without arms.
 */
public final class ArmyClient {
    private ArmyClient() {}

    private static final class Figure {
        final int id;
        ArmyNet.Look look;
        int doing;
        /** Now, a tick ago, and where the server has it. */
        double x, y, z, ox, oy, oz, tx, ty, tz;
        float yaw, oyaw, tyaw;
        int steps, dying, light, idle, shown;
        float walk, walkO, stride, strideO;
        /** Drawn finely now. */
        boolean near, spoke;
        Mob body;
        double dist;

        Figure(int id) { this.id = id; }

        ResourceLocation skin() { return ResourceLocation.fromNamespaceAndPath("tinysoldiers", "textures/skins/" + look.material() + "_skin.png"); }
    }

    /** From this far away without arms. */
    private static final double SIMPLE = 40;
    /** Ticks between two places from the server. */
    private static final int STEPS = 4;
    private static final Map<Integer, Figure> FIGURES = new HashMap<>();
    /** Those drawn simply, one material after the other. */
    private static List<Figure> far = List.of(), near = List.of();
    /** Those who just sit there, by block of the stands. */
    private static Map<Long, CrowdMesh.Block<Figure>> still = Map.of();
    private static Vec3 middle = Vec3.ZERO;
    private static final CrowdMesh<Figure> MESH = new CrowdMesh<>();
    private static final CrowdWater WATER = new CrowdWater();
    /** The lowest and the highest row somebody sits in. */
    private static double rowLow, rowHigh = 1;
    private static ClientLevel level;
    private static Mob model, standIn;
    private static int time, hovered;
    private static double sitY, sitFor = -1;
    private static boolean broken;

    static void init() {
        NeoForge.EVENT_BUS.addListener((ClientTickEvent.Post e) -> tick());
        NeoForge.EVENT_BUS.addListener(TestHooks.ON ? ArmyClient::timed : ArmyClient::render);
    }

    public static void looks(List<ArmyNet.Look> l) {
        fresh();
        for (ArmyNet.Look k : l) {
            Figure f = FIGURES.computeIfAbsent(k.id(), Figure::new);
            f.look = k;
            if (f.body != null) dress(f);
        }
    }

    public static void spots(List<ArmyNet.Spot> l, boolean jump) {
        fresh();
        for (ArmyNet.Spot s : l) {
            Figure f = FIGURES.get(s.id());
            if (f == null) continue;
            boolean first = jump || f.steps < 0;
            f.doing = s.doing();
            f.tx = s.x();
            f.ty = s.y();
            f.tz = s.z();
            f.tyaw = s.yaw();
            f.steps = STEPS;
            f.dying = 0;
            if (!first) continue;
            f.x = f.ox = f.tx;
            f.y = f.oy = f.ty;
            f.z = f.oz = f.tz;
            f.yaw = f.oyaw = f.tyaw;
            f.steps = 0;
            f.light = light(f);
        }
    }

    public static void gone(List<Integer> ids, List<Integer> fell, boolean all) {
        if (all) clear();
        for (int id : ids) FIGURES.remove(id);
        for (int id : fell) {
            Figure f = FIGURES.get(id);
            if (f != null) f.dying = 1;
        }
    }

    private static void clear() {
        FIGURES.clear();
        far = near = List.of();
        still = Map.of();
        MESH.clear();
        model = standIn = null;
        sitFor = -1;
    }

    /** Where a figure (its number below 0) is, for its voice; builds no soldier. Null = not there. */
    static Vec3 voiceAt(int id) {
        Figure f = FIGURES.get(-id);
        return f == null || f.look == null || f.dying > 0 ? null : new Vec3(f.x, f.y, f.z);
    }

    private static void fresh() {
        if (Minecraft.getInstance().level == level) return;
        clear();
        level = Minecraft.getInstance().level;
    }

    /** The soldier with this number: a real one, or for a figure (below 0) the one it is drawn with. Null = there is none. */
    static Entity entity(ClientLevel level, int id) {
        if (id >= 0) return level.getEntity(id);
        Figure f = FIGURES.get(-id);
        if (f == null || f.look == null || f.dying > 0) return null;
        if (f.near) return body(f);
        // Everybody with an aura kept a whole soldier for it, however far away: now one stands in for all of them, for this call.
        if (standIn == null) standIn = Soldiers.figure(level, f.look.material(), f.look.gear(), scale(f));
        if (standIn == null) return null;
        double[] at = place(f);
        standIn.setId(-f.id);
        standIn.setPos(at[0], at[1], at[2]);
        standIn.xo = at[0] - (f.x - f.ox);
        standIn.yo = at[1] - (f.y - f.oy);
        standIn.zo = at[2] - (f.z - f.oz);
        standIn.setYRot(f.yaw);
        standIn.yBodyRot = standIn.yHeadRot = f.yaw;
        return standIn;
    }

    /** Where its feet (or its seat) are drawn. */
    private static double[] place(Figure f) {
        if (!ArmyNet.seated(f.doing)) return new double[]{f.x, f.y, f.z};
        double a = f.yaw * Mth.DEG_TO_RAD, d = config().sitForward;
        return new double[]{f.x - Math.sin(a) * d, f.y, f.z + Math.cos(a) * d};
    }

    /** Somebody in the crowd for an aura seen from far away: place of the feet and drawn height (x, y, z, height). Null = not a figure that is there. */
    static double[] place(int id) {
        Figure f = id < 0 ? FIGURES.get(-id) : null;
        if (f == null || f.look == null || f.dying > 0) return null;
        double[] at = place(f);
        return new double[]{at[0], at[1], at[2], height(f)};
    }

    /** The same exactly where it is drawn in this picture, seat, hop and wave included: x, y, z of the feet, height as drawn, and 1 if it sits. */
    static double[] spot(int id, float pt, Vec3 cam) {
        Figure f = id < 0 ? FIGURES.get(-id) : null;
        if (f == null || f.look == null || f.dying > 0) return null;
        double x = Mth.lerp(pt, f.ox, f.x), y = Mth.lerp(pt, f.oy, f.y) + hop(f, pt) + lift(f, cam, pt), z = Mth.lerp(pt, f.oz, f.z);
        boolean sits = ArmyNet.seated(f.doing);
        if (sits) {
            double a = f.yaw * Mth.DEG_TO_RAD, d = config().sitForward;
            x -= Math.sin(a) * d;
            y += sit(f);
            z += Math.cos(a) * d;
        }
        return new double[]{x, y, z, 2 * scale(f), sits ? 1 : 0};
    }

    // ---- moving like water ------------------------------------------------------------------------------------------

    /** Something happens here: the crowd feels it as a wave. */
    public static void push(double x, double z, double force, double radius) {
        if (config().crowdWater > 0 && !FIGURES.isEmpty()) WATER.push(x, z, force, radius);
    }

    /** 0 = lowest row, 1 = highest. */
    private static double up(double y) { return Mth.clamp((y - rowLow) / Math.max(1, rowHigh - rowLow), 0, 1); }

    private static int layer(Figure f) { return up(f.ty) < 0.6 ? 0 : 1 + f.id % 3; }

    /** Close to the camera that looks nobody floats over the seat. */
    private static double calm(double x, double y, double z, Vec3 cam) { return config().crowdWater * Mth.clamp((Math.sqrt(cam.distanceToSqr(x, y, z)) - 5) / 12, 0, 1); }

    private static double lift(Figure f, Vec3 cam, float pt) {
        if (!ArmyNet.seated(f.doing) || config().crowdWater <= 0) return 0;
        double k = calm(f.x, f.y, f.z, cam);
        return k <= 0 ? 0 : k * size() * WATER.lift(f.x, f.z, up(f.ty), layer(f), pt, config().crowdSpray);
    }

    /** Whoever the streamer points at in the stands, if it is a figure and closer to the middle than score. */
    static double hover(Vec3 cam, Vec3 look, double score) {
        hovered = 0;
        for (Figure f : FIGURES.values()) {
            if (f.look == null || !f.look.stands()) continue;
            double h = height(f), dx = f.x - cam.x, dy = f.y + h * 0.55 - cam.y, dz = f.z - cam.z, d = Math.sqrt(dx * dx + dy * dy + dz * dz);
            if (d > 96 || d < 0.05) continue;
            double cos = (dx * look.x + dy * look.y + dz * look.z) / d;
            if (cos < 0.9) continue;
            double k = Math.acos(Math.min(1, cos)) / (Math.atan2(Math.max(0.12, h * 0.6), d) + Math.toRadians(0.3));
            if (k <= 1 && k < score) {
                score = k;
                hovered = f.id;
            }
        }
        return score;
    }

    /** The figure in the way of this look: -number, 0 = none closer than most. */
    static int aimed(Vec3 eye, Vec3 to, double most) {
        int best = 0;
        for (Figure f : FIGURES.values()) {
            if (f.look == null || !f.look.stands()) continue;
            double h = height(f), w = h * 0.2 + 0.06;
            var box = new net.minecraft.world.phys.AABB(f.x - w, f.y - 0.06, f.z - w, f.x + w, f.y + h + 0.06, f.z + w);
            double d = box.contains(eye) ? 0 : box.clip(eye, to).map(v -> v.distanceTo(eye)).orElse(1e9);
            if (d >= most) continue;
            most = d;
            best = -f.id;
        }
        return best;
    }

    static int hovered() { return -hovered; }

    // ---- the soldier behind a figure ----------------------------------------------------------------------------

    private static ArenaConfig config() { return ClayArena.config() == null ? DEFAULTS : ClayArena.config(); }

    private static final ArenaConfig DEFAULTS = new ArenaConfig();

    private static double scale(Figure f) { return com.clayarena.Soldiers.size(); }

    /** How big they are against the size all distances and hops were tried out with (0.3). */
    private static double size() { return Math.min(1, com.clayarena.Soldiers.size() / 0.3); }

    /** (A soldier at scale 1 is about as high as a player's hitbox; only used to aim at it.) */
    private static double height(Figure f) { return model == null ? 1.8 * scale(f) : model.getBbHeight() / Math.max(0.01, model.getScale()) * scale(f); }

    private static Mob body(Figure f) {
        if (f.body == null && !broken) {
            f.body = Soldiers.figure(level, f.look.material(), f.look.gear(), scale(f));
            if (f.body == null) {
                broken = true;
                return null;
            }
            f.body.setId(-f.id);
            f.body.setNoAi(true); // never ticked: Epic Fight must leave the drawing (and the sitting) to the soldier's own model
            dress(f);
            f.body.setPos(f.x, f.y, f.z);
        }
        if (f.body != null) follow(f);
        return f.body;
    }

    private static void dress(Figure f) {
        Soldiers.dress(f.body, f.look.material(), f.look.gear(), scale(f));
        f.body.setCustomName(f.look.name());
        f.body.setCustomNameVisible(!f.look.stands());
        f.body.setSilent(f.look.stands()); // (that is how the client tells the stands from the field)
    }

    /** The soldier stands where its figure is, and moves as it does. */
    private static void follow(Figure f) {
        Mob b = f.body;
        boolean sit = ArmyNet.seated(f.doing);
        if (f.shown != f.doing) { // clapping and cheering are done like the dances of the real ones
            int dance = ArmyNet.dance(f.doing, f.id), was = ArmyNet.dance(f.shown, f.id);
            if (dance >= 0 || was >= 0) DanceFx.set(new com.clayarena.Dances.Step(-f.id, Math.max(dance, was), 0, dance >= 0 ? 1200 : 0));
            f.shown = f.doing;
        }
        if (sit != b.isPassenger()) {
            if (sit) {
                Display.BlockDisplay chair = EntityType.BLOCK_DISPLAY.create(level);
                if (chair != null) b.startRiding(chair, true);
            } else b.stopRiding();
        }
        b.setPos(f.x, f.y, f.z);
        b.xo = b.xOld = f.ox;
        b.yo = b.yOld = f.oy;
        b.zo = b.zOld = f.oz;
        b.setYRot(f.yaw);
        b.yRotO = f.oyaw;
        b.yBodyRot = b.yHeadRot = f.yaw;
        b.yBodyRotO = b.yHeadRotO = f.oyaw;
        b.tickCount = time + f.id * 7;
        b.deathTime = f.dying;
        b.oAttackAnim = swing(f, time - 1);
        b.attackAnim = swing(f, time);
        if (b.attackAnim < b.oAttackAnim) b.oAttackAnim = 0;
    }

    /** 0-1: how far the arm is through its blow. */
    private static float swing(Figure f, int t) {
        int every = f.doing == ArmyNet.FIGHT ? 17 + f.id % 9 : f.doing == ArmyNet.WAVE ? 7 : 0;
        if (every == 0 || f.dying > 0) return 0;
        int k = Math.floorMod(t + f.id * 5, every);
        return k < 6 ? k / 6f : 0;
    }

    private static int light(Figure f) { return level == null ? 0xF000F0 : LevelRenderer.getLightColor(level, BlockPos.containing(f.x, f.y + 0.3, f.z)); }

    /** How far under its place a soldier in a seat is drawn, as a real one is by the invisible seat it rides. */
    private static double sit(Figure f) {
        double s = scale(f);
        if (s == sitFor) return sitY;
        Mob m = Soldiers.figure(level, f.look.material(), f.look.gear(), s);
        Display.BlockDisplay chair = EntityType.BLOCK_DISPLAY.create(level);
        if (m == null || chair == null) return 0;
        chair.setPos(0, 0, 0);
        m.startRiding(chair, true);
        chair.positionRider(m);
        sitY = m.getY() - config().sitDrop * m.getBbHeight();
        sitFor = s;
        m.stopRiding();
        return sitY;
    }

    // ---- moving ---------------------------------------------------------------------------------------------------

    private static void tick() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null) {
            if (!FIGURES.isEmpty()) clear();
            level = null;
            return;
        }
        if (FIGURES.isEmpty() || mc.isPaused()) return;
        time++;
        Vec3 cam = mc.gameRenderer.getMainCamera().getPosition();
        List<Figure> all = new ArrayList<>(FIGURES.size());
        for (var it = FIGURES.values().iterator(); it.hasNext(); ) {
            Figure f = it.next();
            if (f.dying > 0 && ++f.dying > 20) {
                it.remove();
                continue;
            }
            if (f.look == null) continue;
            f.ox = f.x;
            f.oy = f.y;
            f.oz = f.z;
            f.oyaw = f.yaw;
            if (f.steps > 0) {
                f.x += (f.tx - f.x) / f.steps;
                f.y += (f.ty - f.y) / f.steps;
                f.z += (f.tz - f.z) / f.steps;
                f.yaw += Mth.wrapDegrees(f.tyaw - f.yaw) / f.steps;
                f.steps--;
            }
            double moved = Math.hypot(f.x - f.ox, f.z - f.oz);
            f.walkO = f.walk;
            f.strideO = f.stride;
            f.stride += ((moved < 0.002 || moved > 0.5 ? 0 : com.clayarena.Soldiers.legs(moved, com.clayarena.Soldiers.size())) - f.stride) * 0.4f;
            f.walk += f.stride;
            if ((time + f.id) % 20 == 0) f.light = light(f);
            f.dist = Math.sqrt(cam.distanceToSqr(f.x, f.y, f.z));
            if (f.body != null) {
                if (!f.near && ++f.idle > 100) f.body = null;
                else {
                    follow(f);
                    f.body.walkAnimation.update(f.stride, 0.4f);
                }
            }
            all.add(f);
        }
        ArenaConfig cfg = config();
        if (cfg.crowdWater > 0) {
            WATER.around(middle.x, middle.z);
            WATER.tick();
            if (time % 100 == 1) {
                double low = 1e9, high = -1e9;
                for (Figure f : all) {
                    if (f.doing != ArmyNet.SIT) continue;
                    low = Math.min(low, f.ty);
                    high = Math.max(high, f.ty);
                }
                if (low < high) {
                    rowLow = low;
                    rowHigh = high;
                }
            }
        }
        List<Figure> fine = new ArrayList<>();
        for (Figure f : all) {
            boolean must = f.id == hovered || ChatBubbles.speaks(-f.id);
            if (must) f.dist = Math.min(f.dist, 0.01);
            boolean speaks = must && ChatBubbles.speaks(-f.id);
            if (speaks && !f.spoke) push(f.x, f.z, 0.03, 3);
            f.spoke = speaks;
            if (f.dist < cfg.rvbFigureNear * size() + (f.near ? 1.5 : 0)) fine.add(f); // smaller people belong to their group from closer on
            f.near = false;
        }
        fine.sort(Comparator.comparingDouble(f -> f.dist));
        int most = Math.max(0, cfg.rvbFiguresNear);
        if (fine.size() > most) fine = new ArrayList<>(fine.subList(0, most));
        for (Figure f : fine) {
            f.near = true;
            f.idle = 0;
        }
        List<Figure> rest = new ArrayList<>(all.size());
        Map<Long, CrowdMesh.Block<Figure>> sit = new HashMap<>();
        double mx = 0, my = 0, mz = 0;
        int n = 0;
        for (Figure f : all) {
            if (f.near) continue;
            if (ArmyNet.show(f.doing) && f.steps == 0 && f.dying == 0 && MESH.takes(f.look.material(), f.skin())) {
                int phase = f.id & 3;
                CrowdMesh.Block<Figure> b = sit.computeIfAbsent(CrowdMesh.movingKey(f.x, f.z, phase), k -> CrowdMesh.moving(f.x, f.z, phase));
                if (b.hold == 0) b.hold = Flipbook.hold(Math.sqrt(cam.distanceToSqr(b.x, f.y, b.z)));
                b.up = up(f.ty);
                b.add(f, f.y, ((f.id * 31L + f.doing) * 31 + f.look.material().hashCode()) * 31 + b.hold);
                continue;
            }
            if (f.doing != ArmyNet.SIT && f.doing != ArmyNet.STAND || f.steps > 0 || f.dying > 0 || f.x != f.ox || f.z != f.oz || f.y != f.oy || f.stride > 0.02f || !MESH.takes(f.look.material(), f.skin())) {
                rest.add(f);
                continue;
            }
            long looks = (((f.id * 31L + f.doing) * 31 + f.look.material().hashCode()) * 31 + f.light) * 31 + Float.floatToIntBits(f.yaw);
            looks = ((looks * 31 + Double.hashCode(f.x)) * 31 + Double.hashCode(f.y)) * 31 + Double.hashCode(f.z);
            int layer = cfg.crowdWater > 0 && cfg.crowdSpray > 0 ? layer(f) : 0;
            sit.computeIfAbsent(CrowdMesh.key(f.x, f.z, layer), k -> {
                CrowdMesh.Block<Figure> b = CrowdMesh.block(f.x, f.z);
                b.layer = layer;
                b.up = up(f.ty);
                return b;
            }).add(f, f.y, looks);
            mx += f.x;
            my += f.y;
            mz += f.z;
            n++;
        }
        still = sit;
        if (n > 0) middle = new Vec3(mx / n, my / n, mz / n);
        rest.sort(Comparator.comparing((Figure f) -> f.look.material()));
        near = fine;
        far = rest;
        names(fine);
    }

    /** Those in the stands whose name is shown: in the middle of the picture first, and none over another one. */
    private static java.util.Set<Integer> named = java.util.Set.of();

    static boolean named(int entity) { return named.contains(-entity); }

    private static void names(List<Figure> fine) {
        var cam = Minecraft.getInstance().gameRenderer.getMainCamera();
        var font = Minecraft.getInstance().font;
        org.joml.Vector3f look = cam.getLookVector(), up = cam.getUpVector(), left = cam.getLeftVector();
        double s = 0.025 * Math.max(0.1, Math.min(2, config().nameTagScale));
        List<double[]> all = new ArrayList<>();
        for (Figure f : fine) {
            if (!f.look.stands()) continue;
            double x = f.x - cam.getPosition().x, y = f.y + height(f) + 0.5 - cam.getPosition().y, z = f.z - cam.getPosition().z;
            double d = x * look.x + y * look.y + z * look.z;
            if (d < 0.2) continue;
            double a = (x * left.x + y * left.y + z * left.z) / d, b = (x * up.x + y * up.y + z * up.z) / d;
            double first = f.id == hovered ? -10 : Math.hypot(a, b) - (named.contains(f.id) ? 0.08 : 0); // who has it keeps it a little longer
            all.add(new double[]{first, a, b, (font.width(f.look.name()) / 2.0 + 3) * s / d, 6 * s / d, f.id});
        }
        all.sort(Comparator.comparingDouble(r -> r[0]));
        List<double[]> shown = new ArrayList<>();
        java.util.Set<Integer> ids = new java.util.HashSet<>();
        for (double[] r : all) {
            if (shown.stream().anyMatch(o -> Math.abs(o[1] - r[1]) < o[3] + r[3] && Math.abs(o[2] - r[2]) < o[4] + r[4])) continue;
            shown.add(r);
            ids.add((int) r[5]);
        }
        named = ids;
    }

    // ---- drawing --------------------------------------------------------------------------------------------------

    private static long spent;
    private static int passes;

    /** Test runs only: what drawing the figures costs. */
    private static void timed(RenderLevelStageEvent e) {
        if (e.getStage() != RenderLevelStageEvent.Stage.AFTER_ENTITIES) return;
        Minecraft.getInstance().renderBuffers().bufferSource().endBatch(); // what others left there is not ours
        long t = System.nanoTime();
        render(e);
        spent += System.nanoTime() - t;
        if (++passes < 200) return;
        ClayArena.LOGGER.info("Clay Arena figures: {} fine, {} simple, {} bodies and {} flat in {} blocks, {} ms each time", near.size(), far.size(), MESH.bodies, MESH.flat, MESH.blocks, Math.round(spent / 1e4 / passes) / 100.0);
        spent = passes = 0;
    }

    private static boolean tv;

    /** Into a TV's picture (see CrowdTvMixin). */
    public static void onTv(RenderLevelStageEvent e) {
        tv = true;
        try {
            render(e);
        } finally {
            tv = false;
        }
    }

    private static void render(RenderLevelStageEvent e) {
        if (e.getStage() != RenderLevelStageEvent.Stage.AFTER_ENTITIES || GodTv.drawing() && !tv || FIGURES.isEmpty() || broken) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || mc.level != level) return;
        Vec3 cam = e.getCamera().getPosition();
        float pt = e.getPartialTick().getGameTimeDeltaPartialTick(false);
        PoseStack ps = e.getPoseStack();
        var buf = mc.renderBuffers().bufferSource();
        var draws = mc.getEntityRenderDispatcher();
        List<Figure> small = far;
        for (Figure f : near) {
            if (tv && cam.distanceToSqr(f.x, f.y, f.z) > 20 * 20) { // near the streamer, but not near this TV's camera
                if (small == far) small = new ArrayList<>(far);
                small.add(f);
                continue;
            }
            double x = Mth.lerp(pt, f.ox, f.x), y = Mth.lerp(pt, f.oy, f.y) + hop(f, pt) + lift(f, cam, pt), z = Mth.lerp(pt, f.oz, f.z);
            if (!e.getFrustum().isVisible(new AABB(x - 0.6, y - 0.3, z - 0.6, x + 0.6, y + 1.6, z + 0.6))) continue;
            Mob b = body(f);
            if (b == null) return;
            if (ArmyNet.seated(f.doing)) { // where the invisible seat of a real one has it
                y += sit(f);
                double a = f.yaw * Mth.DEG_TO_RAD, d = config().sitForward;
                x -= Math.sin(a) * d;
                z += Math.cos(a) * d;
            }
            draws.render(b, x - cam.x, y - cam.y, z - cam.z, Mth.rotLerp(pt, f.oyaw, f.yaw), pt, ps, buf, f.light);
        }
        if (small != far) small.sort(Comparator.comparing((Figure f) -> f.look.material()));
        if (!small.isEmpty()) simple(small, e, cam, pt, ps, buf, null);
        if (!small.isEmpty() || !near.isEmpty()) buf.endBatch();
        if (!still.isEmpty()) {
            Vec3 mid = MESH.middle(middle);
            MESH.draw(still, flatFrom(e.getProjectionMatrix()), cam,
                    e.getFrustum(), e.getModelViewMatrix(), e.getProjectionMatrix(), (b, sink, view, picture) -> {
                hold = b.hold;
                shown = picture;
                if (view < 0) simple(b.men, null, mid, 1, new PoseStack(), null, sink);
                else flat(b.men, mid, sink, view);
                hold = 0;
            }, config().crowdWater <= 0 ? null : (b, x, z) -> {
                double k = calm(b.x, rowLow, b.z, cam);
                return k <= 0 ? 0 : k * size() * WATER.lift(x, z, b.up, b.layer, pt, config().crowdSpray);
            }, time + pt);
        }
    }

    /** The picture of a flipbook that is being made right now; hold 0: none, it moves smoothly. */
    private static int hold;
    private static long shown;

    /** How far into its move it is, in ticks. */
    private static double beat(Figure f, float pt) { return hold > 0 ? Flipbook.pose(shown, hold, f.doing, f.x, f.z) : time + pt + Math.floorMod(f.id * 5, 40); }

    /** From how far away somebody is small enough on this screen for a flat picture: zoomed in later, on a small TV earlier. */
    private static double flatFrom(org.joml.Matrix4f projection) {
        if (config().crowdFlatFrom <= 0) return 1e9;
        double tall = com.clayarena.Soldiers.size() * CrowdMesh.HIGH / 16.0, half = com.mojang.blaze3d.platform.GlStateManager.Viewport.height() / 2.0;
        double small = tall * projection.m11() * half / Math.max(1, config().crowdFlatPixels);
        return Math.max(config().crowdFlatFrom * (tv ? 0.5 : 1), small);
    }

    /** Those who sit in one block as flat pictures, turned to a camera in this direction. */
    private static void flat(List<Figure> figures, Vec3 mid, CrowdMesh<Figure>.Sink sink, int view) {
        double a = view * 2 * Math.PI / CrowdMesh.VIEWS, cx = Math.cos(a), cz = Math.sin(a); // to the camera
        double rx = -cz, rz = cx; // seen from there, to the left
        for (Figure f : figures) {
            double s = scale(f), yaw = f.yaw * Mth.DEG_TO_RAD, lx = -Math.sin(yaw), lz = Math.cos(yaw), d = config().sitForward;
            double x = f.x + lx * d - mid.x, z = f.z + lz * d - mid.z, y = f.y + sit(f) - mid.y + 10 / 16.0 * s;
            double to = lx * cx + lz * cz, left = lx * rx + lz * rz;
            int which = to > 0.5 ? 0 : to < -0.5 ? 1 : 2; // (well away from 45 degrees, or neighbours in one row get different pictures)
            boolean mirrored = which == 2 && left > 0;
            double half = 0.5 * s, shift = which == 2 ? 0.25 * s * (left > 0 ? 1 : -1) : 0; // (from the side the legs stick out to the front)
            double mx = x + rx * shift, mz = z + rz * shift;
            sink.skin(f.look.material()).picture(which, mirrored, (float) (mx + rx * half), (float) (mz + rz * half), (float) (mx - rx * half), (float) (mz - rz * half), (float) y,
                    (float) (CrowdMesh.HIGH / 16.0 * s), OverlayTexture.NO_OVERLAY, f.light, (float) cx, (float) cz);
        }
    }

    private static double hop(Figure f, float pt) { return f.doing == ArmyNet.JUMP ? 0.4 * size() * Flipbook.jump(beat(f, pt)) : 0; }

    /** Only the body in its own skin, posed by hand. With a sink: into that, all of them, measured from cam. */
    private static void simple(List<Figure> figures, RenderLevelStageEvent e, Vec3 cam, float pt, PoseStack ps, MultiBufferSource.BufferSource buf, CrowdMesh<Figure>.Sink sink) {
        if (model == null) model = Soldiers.figure(level, figures.get(0).look.material(), figures.get(0).look.gear(), com.clayarena.Soldiers.size());
        if (model == null) {
            broken = true;
            return;
        }
        EntityRenderer<? super Mob> r = Minecraft.getInstance().getEntityRenderDispatcher().getRenderer(model);
        if (!(r instanceof LivingEntityRenderer<?, ?> l) || !(l.getModel() instanceof HumanoidModel<?> m)) return;
        ModelPart[] parts = {m.head, m.body, m.rightLeg, m.leftLeg, m.rightArm, m.leftArm};
        boolean[] shown = new boolean[parts.length];
        for (int i = 0; i < parts.length; i++) {
            shown[i] = parts[i].visible;
            parts[i].visible = true;
            parts[i].resetPose();
        }
        String skin = null;
        VertexConsumer vc = null;
        for (Figure f : figures) {
            double x = Mth.lerp(pt, f.ox, f.x), y = Mth.lerp(pt, f.oy, f.y) + hop(f, pt) + (sink == null ? lift(f, cam, pt) : 0), z = Mth.lerp(pt, f.oz, f.z);
            if (e != null && !e.getFrustum().isVisible(new AABB(x - 0.5, y - 0.3, z - 0.5, x + 0.5, y + 0.8, z + 0.5))) continue;
            if (hold > 0) for (ModelPart p : parts) p.resetPose(); // (a dance moves them off their joints)
            if (sink != null) vc = sink.skin(f.look.material());
            else if (!f.look.material().equals(skin)) {
                skin = f.look.material();
                vc = buf.getBuffer(RenderType.entityCutoutNoCull(f.skin()));
            }
            float yaw = Mth.rotLerp(pt, f.oyaw, f.yaw), s = (float) scale(f);
            boolean sit = ArmyNet.seated(f.doing);
            if (sit) {
                y += sit(f);
                double a = yaw * Mth.DEG_TO_RAD, d = config().sitForward;
                x -= Math.sin(a) * d;
                z += Math.cos(a) * d;
            }
            pose(f, m, sit, pt);
            ps.pushPose();
            ps.translate(x - cam.x, y - cam.y, z - cam.z);
            ps.scale(s, s, s);
            ps.mulPose(Axis.YP.rotationDegrees(180 - yaw));
            if (f.dying > 0) ps.mulPose(Axis.ZP.rotationDegrees(90 * Math.min(1, Mth.sqrt((f.dying + pt - 1) / 20f * 1.6f))));
            ps.scale(-1, -1, 1);
            ps.translate(0, -1.501, 0);
            int dance = ArmyNet.seated(f.doing) ? -1 : ArmyNet.dance(f.doing, f.id);
            if (dance >= 0) DanceFx.pose(m, ps, com.clayarena.DanceMoves.at(dance, beat(f, pt)), 1);
            int overlay = f.dying > 0 ? OverlayTexture.pack(OverlayTexture.u(0), OverlayTexture.v(true)) : OverlayTexture.NO_OVERLAY;
            int n = f.dist > SIMPLE && sink == null && !ArmyNet.show(f.doing) ? 4 : parts.length;
            for (int i = 0; i < n; i++) parts[i].render(ps, vc, f.light, overlay, -1);
            ps.popPose();
        }
        for (int i = 0; i < parts.length; i++) {
            parts[i].resetPose();
            parts[i].visible = shown[i];
        }
    }

    private static void pose(Figure f, HumanoidModel<?> m, boolean sit, float pt) {
        float w = Mth.lerp(pt, f.walkO, f.walk) * 0.6662f, k = Math.min(1, Mth.lerp(pt, f.strideO, f.stride));
        float now = swing(f, time), before = swing(f, time - 1), blow = now < before ? now : Mth.lerp(pt, before, now);
        if (sit) {
            m.rightLeg.xRot = m.leftLeg.xRot = -1.41f;
            m.rightLeg.yRot = 0.31f;
            m.leftLeg.yRot = -0.31f;
            m.rightArm.xRot = m.leftArm.xRot = -0.63f;
        } else {
            m.rightLeg.xRot = Mth.cos(w) * 1.4f * k;
            m.leftLeg.xRot = -m.rightLeg.xRot;
            m.rightLeg.yRot = m.leftLeg.yRot = 0;
            m.rightArm.xRot = -Mth.cos(w) * k;
            m.leftArm.xRot = -m.rightArm.xRot;
        }
        m.head.xRot = m.rightArm.yRot = m.leftArm.yRot = m.rightArm.zRot = m.leftArm.zRot = 0;
        if (sit && f.doing != ArmyNet.SIT) {
            var p = com.clayarena.DanceMoves.at(f.doing == ArmyNet.CLAP ? com.clayarena.DanceMoves.CLAP : com.clayarena.DanceMoves.CHEER, beat(f, pt));
            m.head.xRot = (float) p.headPitch;
            m.rightArm.setRotation((float) -p.rArmFwd, (float) -p.rArmYaw, (float) p.rArmOut);
            m.leftArm.setRotation((float) -p.lArmFwd, (float) p.lArmYaw, (float) -p.lArmOut);
        } else if (f.doing == ArmyNet.WAVE) {
            m.rightArm.xRot = -2.9f;
            m.rightArm.zRot = 0.15f + 0.55f * (float) Flipbook.wave(beat(f, pt));
        } else if (f.doing == ArmyNet.JUMP) m.rightArm.zRot = -(m.leftArm.zRot = -(0.3f + 1.6f * (float) Flipbook.jump(beat(f, pt))));
        else if (blow > 0) m.rightArm.xRot = -0.4f - 1.5f * Mth.sin(blow * Mth.PI);
    }
}
