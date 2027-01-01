package com.clayarena.client;

import com.clayarena.ArenaConfig;
import com.clayarena.ClayArena;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.fml.ModList;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RenderFrameEvent;
import net.neoforged.neoforge.common.NeoForge;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

/**
 * Impact frames break soldiers: the body part the weapon touched bursts into blocks of the soldier's own
 * material, thrown about by the Physics Mod. A killing blow takes the rest of the body with it a moment later; on a
 * survivor the clay grows back. Without the Physics Mod the part still goes, only the blocks are missing.
 */
public final class Shatter {
    private Shatter() {}

    /** Ticks a killed soldier still stands without the part before the rest of it falls apart. */
    private static final int CRUMBLE = 8;
    private static final int ALL = 63;

    private static final class Broken {
        int parts, age, regrow;
        boolean kill;
        double dx, dz;
    }

    private static final Map<Integer, Broken> BROKEN = new HashMap<>();
    private static boolean physics;

    /** The parts as boxes, in body heights: middle to the right, up, half width, half height, half depth; then the blocks each way. */
    private static final double[][] BOX = {
            {0, 0.875, 0.125, 0.125, 0.125, 3, 3, 3}, {0, 0.565, 0.125, 0.185, 0.0625, 4, 5, 2},
            {-0.19, 0.565, 0.0625, 0.185, 0.0625, 2, 5, 2}, {0.19, 0.565, 0.0625, 0.185, 0.0625, 2, 5, 2},
            {-0.0625, 0.19, 0.0625, 0.19, 0.0625, 2, 5, 2}, {0.0625, 0.19, 0.0625, 0.19, 0.0625, 2, 5, 2}};

    static void init() {
        physics = ModList.get().isLoaded("physicsmod");
        Breeze.init();
        NeoForge.EVENT_BUS.addListener((ClientTickEvent.Post e) -> tick());
        NeoForge.EVENT_BUS.addListener((RenderFrameEvent.Pre e) -> {
            if (!physics) return;
            try {
                PhysicsBits.pace();
            } catch (RuntimeException | LinkageError ex) {
                fail(ex);
            }
        });
    }

    private static void fail(Throwable ex) {
        physics = false;
        ClayArena.LOGGER.error("Clay Arena: the Physics Mod blocks switched themselves off", ex);
    }

    /** The blow landed on this part and pushes along (dx, dz). */
    static void hit(LivingEntity e, int part, boolean kill, double dx, double dz) {
        if (part < 0 || part >= BOX.length) return;
        ArenaConfig cfg = ClayArena.config();
        if (kill && ragdolls(e, cfg)) { // a knockout: whole body, the Physics Mod's ragdoll falls; only chips fly off the hit part
            BROKEN.remove(e.getId());
            burst(e, 1 << part, dx, dz, 0.8);
            return;
        }
        Broken b = BROKEN.computeIfAbsent(e.getId(), k -> new Broken());
        int fresh = 1 << part & ~b.parts;
        b.parts |= fresh;
        b.age = 0;
        b.regrow = cfg == null ? 40 : Math.max(5, cfg.shatterRegrowTicks);
        b.kill |= kill;
        b.dx = dx;
        b.dz = dz;
        burst(e, fresh, dx, dz, 1);
    }

    /** Thrown against something, smashed or hit with a hammer ({@link com.clayarena.Hands}): all of it at once. */
    public static void crumble(int entity, double dx, double dz) {
        ClientLevel level = Minecraft.getInstance().level;
        if (level == null || !(level.getEntity(entity) instanceof LivingEntity e)) return;
        Broken b = BROKEN.computeIfAbsent(entity, k -> new Broken());
        int fresh = ALL & ~b.parts;
        ArenaConfig cfg = ClayArena.config();
        b.parts = ALL;
        b.age = 0;
        b.regrow = cfg == null ? 40 : Math.max(5, cfg.shatterRegrowTicks);
        burst(e, fresh, dx, dz, 0.8);
    }

    private static boolean ragdolls(LivingEntity e, ArenaConfig cfg) {
        if (!physics || cfg != null && !cfg.ragdollKnockouts) return false;
        try {
            return PhysicsBits.ragdolls(e);
        } catch (RuntimeException | LinkageError ex) {
            fail(ex);
            return false;
        }
    }

    /** A soldier hit the wall: the wall's own blocks burst out as crumbled voxels, dust and a jolt. */
    public static void smash(com.clayarena.FxNet.Smash p) {
        ClientLevel level = Minecraft.getInstance().level;
        if (level == null) return;
        double hard = Mth.clamp(p.hard(), 0.2, 2), dx = p.dx(), dz = p.dz(), sx = -dz, sz = dx;
        java.util.concurrent.ThreadLocalRandom r = java.util.concurrent.ThreadLocalRandom.current();
        // a crater: one big piece in the middle, smaller ones around it
        int around = (int) Math.round(3 + 4 * hard);
        for (int i = 0; i <= around; i++) {
            double a = i == 0 ? 0 : (i + r.nextDouble() * 0.6) / around * Math.PI * 2, d = i == 0 ? 0 : 0.35 + 0.45 * hard * r.nextDouble();
            double side = Math.cos(a) * d, up = Math.sin(a) * d * 0.8 + 0.1, size = (i == 0 ? 0.55 : 0.2 + 0.2 * r.nextDouble()) * Math.min(1.2, 0.6 + 0.5 * hard);
            double x = p.x() + sx * side, y = p.y() + up, z = p.z() + sz * side;
            var cfg = com.clayarena.ClayArena.config();
            if (cfg != null && cfg.wholeFloor(x, y, z) && y < cfg.ring()[1]) continue; // pieces of the wall only, the floor stays whole
            BlockState wall = null;
            for (double in = 0.1; in < 1.2 && wall == null; in += 0.3) {
                BlockState s = level.getBlockState(net.minecraft.core.BlockPos.containing(x + dx * in, y, z + dz * in));
                if (!s.isAir() && s.getRenderShape() == net.minecraft.world.level.block.RenderShape.MODEL) wall = s;
            }
            if (wall == null) continue;
            var dust = new net.minecraft.core.particles.BlockParticleOption(net.minecraft.core.particles.ParticleTypes.BLOCK, wall);
            for (int k = 0; k < 10; k++) level.addParticle(dust, x - dx * 0.1, y, z - dz * 0.1, -dx * 2 * r.nextDouble() + r.nextGaussian(), 1.5 * r.nextDouble(), -dz * 2 * r.nextDouble() + r.nextGaussian());
            if (!physics) continue;
            try {
                double out = size * 0.6 + 0.05; // just in front of the wall, so nothing starts inside it
                PhysicsBits.crumble(level, wall, x - dx * out, y, z - dz * out, size, -dx, -dz, 2 + 3 * hard);
            } catch (RuntimeException | LinkageError ex) {
                fail(ex);
            }
        }
        for (int i = 0; i < 26 * hard; i++) { // dust rolling out of the hole
            double s = 0.05 + 0.16 * r.nextDouble();
            new FxParticle(level, "puff", p.x() - dx * 0.1, p.y() + 0.3 * r.nextGaussian() * 0.5, p.z() - dz * 0.1, -dx * s + sx * r.nextGaussian() * 0.07, 0.03 * r.nextGaussian() + 0.02,
                    -dz * s + sz * r.nextGaussian() * 0.07, (float) (0.12 + 0.18 * r.nextDouble()), 18 + r.nextInt(18), r.nextBoolean() ? 0xD8D0C4 : 0xA8A096, 0.5f, false)
                    .grow(2.6f).motion(0.86f, 0).spin((r.nextFloat() - 0.5f) * 0.1f, r.nextFloat() * 6).add();
        }
        double near = Minecraft.getInstance().gameRenderer.getMainCamera().getPosition().distanceTo(new net.minecraft.world.phys.Vec3(p.x(), p.y(), p.z()));
        if (near < 40) ImpactFx.jolt(new net.minecraft.world.phys.Vec3(p.x(), p.y(), p.z()), 0.8 * hard * Mth.clamp(1.3 - near / 40, 0.2, 1));
    }

    /** The obsidian button: everybody whole, all blocks gone. */
    static void clear() {
        BROKEN.clear();
        if (!physics) return;
        try {
            PhysicsBits.clear();
        } catch (RuntimeException | LinkageError ex) {
            fail(ex);
        }
    }

    private static void tick() {
        ClientLevel level = Minecraft.getInstance().level;
        if (level == null) {
            BROKEN.clear();
            return;
        }
        if (Minecraft.getInstance().isPaused() || !level.tickRateManager().runsNormally()) return;
        Breeze.tick(level);
        if (physics) try {
            PhysicsBits.wind(level);
        } catch (RuntimeException | LinkageError ex) {
            fail(ex);
        }
        for (Iterator<Map.Entry<Integer, Broken>> it = BROKEN.entrySet().iterator(); it.hasNext(); ) {
            Map.Entry<Integer, Broken> x = it.next();
            Broken b = x.getValue();
            if (!(level.getEntity(x.getKey()) instanceof LivingEntity e)) {
                it.remove();
                continue;
            }
            b.age++;
            if (b.kill) e.deathTime = 0; // it stands there for a moment instead of tipping over
            if (b.kill && b.parts != ALL && b.age >= CRUMBLE) {
                int rest = ALL & ~b.parts;
                b.parts = ALL;
                burst(e, rest, b.dx, b.dz, 0.35);
            }
            if (b.age >= b.regrow && !e.isDeadOrDying()) it.remove();
        }
    }

    private static void burst(LivingEntity e, int parts, double dx, double dz, double force) {
        if (!physics || parts == 0) return;
        try {
            double h = e.getBbHeight(), yaw = e.yBodyRot * Mth.DEG_TO_RAD, rx = -Math.cos(yaw), rz = -Math.sin(yaw);
            BlockState clay = material(e);
            for (int i = 0; i < BOX.length; i++) {
                if ((parts & 1 << i) == 0) continue;
                double[] b = BOX[i];
                PhysicsBits.box((ClientLevel) e.level(), clay, e.getX() + rx * b[0] * h, e.getY() + b[1] * h, e.getZ() + rz * b[0] * h, e.yBodyRot,
                        b[2] * h, b[3] * h, b[4] * h, (int) b[5], (int) b[6], (int) b[7], dx, dz, h, force);
            }
        } catch (RuntimeException | LinkageError ex) {
            fail(ex);
        }
    }

    /** The block a soldier is made of (Tiny Soldiers names its materials after the vanilla blocks). */
    private static BlockState material(LivingEntity e) {
        try {
            ResourceLocation id = ResourceLocation.tryParse(String.valueOf(e.getClass().getMethod("getSoldierMaterial").invoke(e)));
            if (id != null && BuiltInRegistries.BLOCK.containsKey(id)) return BuiltInRegistries.BLOCK.get(id).defaultBlockState();
        } catch (ReflectiveOperationException ignored) { }
        return Blocks.TERRACOTTA.defaultBlockState();
    }

    // ---- the soldier without its broken parts ----------------------------------------------------------

    private static final List<ModelPart> HIDDEN = new ArrayList<>();

    static boolean broken(LivingEntity e) { return BROKEN.containsKey(e.getId()); }

    /** After the pose: broken parts shrink to nothing. Armor and held items copy the part's scale, so they go too. */
    public static void hide(LivingEntity e, Object model) {
        Broken b = BROKEN.get(e.getId());
        if (b == null || !(model instanceof HumanoidModel<?> hm)) return;
        PlayerModel<?> pm = hm instanceof PlayerModel<?> p ? p : null;
        ModelPart[][] all = {{hm.head, hm.hat}, {hm.body, pm == null ? null : pm.jacket}, {hm.leftArm, pm == null ? null : pm.leftSleeve},
                {hm.rightArm, pm == null ? null : pm.rightSleeve}, {hm.leftLeg, pm == null ? null : pm.leftPants}, {hm.rightLeg, pm == null ? null : pm.rightPants}};
        for (int i = 0; i < all.length; i++) {
            if ((b.parts & 1 << i) == 0) continue;
            for (ModelPart p : all[i]) {
                if (p == null) continue;
                p.xScale = p.yScale = p.zScale = 1e-4f;
                HIDDEN.add(p);
            }
        }
    }

    /** All soldiers share one model: whole again for the next one. */
    public static void restore() {
        if (HIDDEN.isEmpty()) return;
        for (ModelPart p : HIDDEN) p.xScale = p.yScale = p.zScale = 1;
        HIDDEN.clear();
    }
}
