package com.clayarena.client;

import com.clayarena.ClayArena;
import com.clayarena.GodWand;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.BlockParticleOption;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import net.neoforged.fml.ModList;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import net.neoforged.neoforge.common.NeoForge;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

/** The battlefield breaking under a God Wand spell (the Physics Mod's pieces) and its blocks flying back into place in the break. */
public final class GodRubble {
    private GodRubble() {}

    /** The server puts a block down this many ticks after it set off. */
    private static final int FLIGHT = 16;
    /** Blocks that burst into physics pieces per message; the others are only dust. */
    private static final int PIECES = 14;

    private record Flying(BlockPos to, BlockState state, double dx, double dz, double high, float turn, int light, int[] age) {}

    private static final List<Flying> FLYING = new ArrayList<>();
    private static boolean physics;

    static void init() {
        physics = ModList.get().isLoaded("physicsmod");
        NeoForge.EVENT_BUS.addListener(GodRubble::onTick);
        NeoForge.EVENT_BUS.addListener(GodRubble::onRender);
    }

    public static void show(GodWand.Rubble p) {
        ClientLevel level = Minecraft.getInstance().level;
        if (level == null) return;
        ThreadLocalRandom r = ThreadLocalRandom.current();
        if (p.kind() == GodWand.BREAK) {
            burst(level, p, r);
            return;
        }
        CrackFx.heal(p.kind() == GodWand.HEALED ? null : p.at());
        if (p.kind() == GodWand.HEALED) { // a soft ring of light runs over the whole field
            for (int i = 0; i < 3; i++) new FxParticle(level, "ring", p.x(), p.y() + 0.15, p.z(), 0, 0.01, 0, 2f, 22 + 5 * i, 0x8CFFB4, 0.5f, true).grow(9).add();
            return;
        }
        for (int i = 0; i < p.at().length; i++) {
            BlockPos to = BlockPos.of(p.at()[i]);
            double a = r.nextDouble() * Math.PI * 2, far = 1.5 + 3 * r.nextDouble();
            FLYING.add(new Flying(to, Block.stateById(p.states()[i]), Math.cos(a) * far, Math.sin(a) * far, 2.5 + 3 * r.nextDouble(), (r.nextFloat() - 0.5f) * 900, LevelRenderer.getLightColor(level, to.above(2)), new int[1]));
        }
    }

    private static void burst(ClientLevel level, GodWand.Rubble p, ThreadLocalRandom r) {
        int n = p.at().length, step = Math.max(1, n / PIECES);
        for (int i = 0; i < n; i++) {
            BlockPos at = BlockPos.of(p.at()[i]);
            BlockState s = Block.stateById(p.states()[i]);
            if (s.isAir() || s.getRenderShape() != RenderShape.MODEL) continue;
            double x = at.getX() + 0.5, y = at.getY() + 0.5, z = at.getZ() + 0.5, dx = x - p.x(), dz = z - p.z(), d = Math.max(0.3, Math.hypot(dx, dz));
            var dust = new BlockParticleOption(ParticleTypes.BLOCK, s);
            for (int k = 0; k < 2; k++) level.addParticle(dust, x + r.nextDouble() - 0.5, y + 0.6, z + r.nextDouble() - 0.5, dx / d * 3 * r.nextDouble(), 3 * r.nextDouble(), dz / d * 3 * r.nextDouble());
            if (!physics || i % step != 0) continue;
            try {
                PhysicsBits.crumble(level, s, x, y + 0.7, z, 0.6 + 0.35 * r.nextDouble(), dx / d, dz / d, p.force());
            } catch (RuntimeException | LinkageError ex) {
                physics = false;
                ClayArena.LOGGER.error("Clay Arena: the Physics Mod pieces of craters switched themselves off", ex);
            }
        }
        for (int i = 0; i < Math.min(30, 3 * p.force()); i++) { // dust rolling out
            double a = r.nextDouble() * Math.PI * 2, s = 0.02 * p.force() * r.nextDouble();
            new FxParticle(level, "puff", p.x(), p.y() - 0.2, p.z(), Math.cos(a) * s + Breeze.x() / 20, 0.02 + 0.05 * r.nextDouble(), Math.sin(a) * s + Breeze.z() / 20, (float) (0.2 + 0.03 * p.force() * r.nextDouble()), 24 + r.nextInt(22), r.nextBoolean() ? 0xB9A58C : 0x8F7F6C, 0.45f, false)
                    .grow(2.8f).motion(0.97f, 0).spin((r.nextFloat() - 0.5f) * 0.1f, r.nextFloat() * 6).add();
        }
    }

    private static void onTick(ClientTickEvent.Post e) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null) FLYING.clear();
        if (mc.level == null || mc.isPaused() || FLYING.isEmpty()) return;
        ThreadLocalRandom r = ThreadLocalRandom.current();
        for (Flying f : FLYING) {
            if (++f.age[0] != FLIGHT) continue;
            for (int i = 0; i < 2; i++) // it clicks in: sparks out of the seam
                new FxParticle(mc.level, "spark", f.to.getX() + r.nextDouble(), f.to.getY() + 1.02, f.to.getZ() + r.nextDouble(), (r.nextDouble() - 0.5) * 0.08, 0.05 + 0.08 * r.nextDouble(), (r.nextDouble() - 0.5) * 0.08, 0.09f, 10 + r.nextInt(8), 0x9CFFC0, 0.9f, true).add();
        }
        FLYING.removeIf(f -> f.age[0] > FLIGHT + 6 || f.age[0] >= FLIGHT && mc.level.getBlockState(f.to) == f.state);
    }

    private static void onRender(RenderLevelStageEvent e) {
        if (e.getStage() != RenderLevelStageEvent.Stage.AFTER_ENTITIES || FLYING.isEmpty()) return;
        Minecraft mc = Minecraft.getInstance();
        Vec3 cam = e.getCamera().getPosition();
        float pt = e.getPartialTick().getGameTimeDeltaPartialTick(false);
        PoseStack ps = e.getPoseStack();
        var buffers = mc.renderBuffers().bufferSource();
        for (Flying f : FLYING) {
            float t = Math.min(1, (f.age[0] + pt) / FLIGHT), in = t * t * (3 - 2 * t), off = 1 - in; // up out of the rubble, over, and into its place
            double up = Math.sin(Math.PI * Math.pow(t, 0.7)) * f.high;
            ps.pushPose();
            ps.translate(f.to.getX() + 0.5 + f.dx * off - cam.x, f.to.getY() + 0.5 + up + off * 0.8 - cam.y, f.to.getZ() + 0.5 + f.dz * off - cam.z);
            ps.mulPose(Axis.YP.rotationDegrees(f.turn * off));
            ps.mulPose(Axis.XP.rotationDegrees(f.turn * 0.6f * off));
            float s = 0.25f + 0.745f * in;
            ps.scale(s, s, s);
            ps.translate(-0.5, -0.5, -0.5);
            mc.getBlockRenderer().renderSingleBlock(f.state, ps, buffers, f.light, OverlayTexture.NO_OVERLAY);
            ps.popPose();
        }
        buffers.endBatch();
    }
}
