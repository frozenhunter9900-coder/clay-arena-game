package com.clayarena.client;

import com.clayarena.ClayArena;
import com.clayarena.GodWand;
import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import net.neoforged.neoforge.common.NeoForge;
import org.joml.Matrix4f;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;

/**
 * The stains that stay on the shield for a while after a hit ({@link MarkShape}). Each has one small picture that is painted
 * beside the game when it lands and a few times more while it crumbles; in between it costs a handful of quads.
 */
final class GodMarks {
    private GodMarks() {}

    /** Past that the oldest goes. */
    private static final int MOST = 24;
    private static final List<Mark> MARKS = new ArrayList<>();
    private static int made;

    private static final class Mark {
        final Vec3 mid;
        final double radius, around, up;
        final int life;
        int age, stage;
        CompletableFuture<MarkShape> work;
        MarkShape shape;
        NativeImage image;
        DynamicTexture texture;
        ResourceLocation name;
        RenderType type;

        Mark(GodWand.Mark p) {
            mid = new Vec3(p.mx(), p.my(), p.mz());
            radius = p.radius() - 0.04; // just in front of the ripples
            around = Math.atan2(p.z() - p.mz(), p.x() - p.mx());
            up = p.y() - p.my();
            life = Math.max(10, Math.round(p.seconds() * 20));
            // along the wall to the side the angle grows, and up; the rest went straight into it
            double side = -Math.sin(around) * p.dx() + Math.cos(around) * p.dz(), all = Math.sqrt(p.dx() * p.dx() + p.dy() * p.dy() + p.dz() * p.dz());
            double lean = all < 1e-6 ? 0 : Math.min(1, Math.hypot(side, p.dy()) / all), dir = Math.atan2(p.dy(), side), widest = Math.PI * 1.6 * radius;
            work = CompletableFuture.supplyAsync(() -> new MarkShape(p.kind(), p.hard(), dir, lean, p.seed(), p.size(), p.vague(), widest));
        }

        /** Takes over a finished picture. */
        void show() {
            if (work == null || !work.isDone()) return;
            boolean fine = !work.isCompletedExceptionally();
            if (fine) shape = work.join();
            else {
                ClayArena.LOGGER.warn("Clay Arena: a mark on the shield could not be painted");
                age = life;
            }
            work = null;
            if (!fine) return;
            if (texture == null) {
                image = new NativeImage(shape.wide, shape.high, true);
                texture = new DynamicTexture(image);
                name = ResourceLocation.fromNamespaceAndPath(ClayArena.MODID, "mark/" + ++made);
                Minecraft.getInstance().getTextureManager().register(name, texture);
                type = RenderType.entityTranslucentEmissive(name);
            }
            for (int y = 0, i = 0; y < shape.high; y++) for (int x = 0; x < shape.wide; x++) image.setPixelRGBA(x, y, shape.pixels[i++]);
            texture.upload();
        }

        /** Fresh for the first 40% of its time, then it crumbles away. */
        void tick() {
            age++;
            int want = (int) Math.floor(Math.max(0, (age - 0.4 * life) / (0.6 * life)) * MarkShape.STAGES);
            if (want <= stage || want >= MarkShape.STAGES || work != null || shape == null) return;
            int n = stage = want;
            MarkShape s = shape;
            work = CompletableFuture.supplyAsync(() -> {
                s.stage(n);
                return s;
            });
        }

        void close() {
            if (work != null) work.handle((v, x) -> null).join();
            if (name != null) Minecraft.getInstance().getTextureManager().release(name); // the picture goes with it
        }
    }

    static void init() {
        NeoForge.EVENT_BUS.addListener(GodMarks::onTick);
        NeoForge.EVENT_BUS.addListener(GodMarks::onRender);
    }

    static void add(GodWand.Mark p) {
        if (Minecraft.getInstance().level == null) return;
        if (MARKS.size() >= MOST) MARKS.remove(0).close();
        MARKS.add(new Mark(p));
    }

    private static void onTick(ClientTickEvent.Post e) {
        if (MARKS.isEmpty()) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null) {
            MARKS.forEach(Mark::close);
            MARKS.clear();
            return;
        }
        if (mc.isPaused()) return;
        MARKS.removeIf(m -> {
            m.tick();
            if (m.age < m.life) return false;
            m.close();
            return true;
        });
    }

    private static void onRender(RenderLevelStageEvent e) {
        if (e.getStage() != RenderLevelStageEvent.Stage.AFTER_TRANSLUCENT_BLOCKS || MARKS.isEmpty()) return;
        Vec3 cam = e.getCamera().getPosition();
        Matrix4f pose = e.getPoseStack().last().pose();
        var buffers = Minecraft.getInstance().renderBuffers().bufferSource();
        double time = Minecraft.getInstance().level == null ? 0 : Minecraft.getInstance().level.getGameTime() + e.getPartialTick().getGameTimeDeltaPartialTick(false);
        for (Mark m : MARKS) {
            m.show();
            if (m.texture == null) continue;
            double cx = m.mid.x - cam.x, cy = m.mid.y - cam.y, cz = m.mid.z - cam.z;
            if (cx * cx + cz * cz > 200 * 200) continue;
            double wide = m.shape.wide * m.shape.step, high = m.shape.high * m.shape.step, floor = m.up + m.shape.low;
            int across = Math.max(1, (int) Math.ceil(wide / Math.min(1, 0.06 * m.radius))), tall = Math.max(1, (int) Math.ceil(high / 2));
            VertexConsumer vc = buffers.getBuffer(m.type);
            for (int i = 0; i < across; i++) {
                float u0 = i / (float) across, u1 = (i + 1) / (float) across;
                double a = m.around + (m.shape.left + wide * u0) / m.radius, b = m.around + (m.shape.left + wide * u1) / m.radius;
                double ca = Math.cos(a), sa = Math.sin(a), cb = Math.cos(b), sb = Math.sin(b);
                for (int j = 0; j < tall; j++) {
                    float v0 = j / (float) tall, v1 = (j + 1) / (float) tall;
                    double h0 = floor + high * v0, h1 = floor + high * v1;
                    double a0 = m.radius + GodBarrier.bulge(m.mid, a, h0, time), b0 = m.radius + GodBarrier.bulge(m.mid, b, h0, time);
                    double a1 = m.radius + GodBarrier.bulge(m.mid, a, h1, time), b1 = m.radius + GodBarrier.bulge(m.mid, b, h1, time);
                    float x = (float) (cx + ca * a0), z = (float) (cz + sa * a0), y0 = (float) (cy + h0), y1 = (float) (cy + h1), near = Math.max(y0, Math.min(0, y1));
                    if (x * x + near * near + z * z < 16) continue; // never right in front of the camera
                    put(vc, pose, x, y0, z, u0, v0);
                    put(vc, pose, (float) (cx + cb * b0), y0, (float) (cz + sb * b0), u1, v0);
                    put(vc, pose, (float) (cx + cb * b1), y1, (float) (cz + sb * b1), u1, v1);
                    put(vc, pose, (float) (cx + ca * a1), y1, (float) (cz + sa * a1), u0, v1);
                }
            }
            buffers.endBatch(m.type);
        }
    }

    private static void put(VertexConsumer vc, Matrix4f m, float x, float y, float z, float u, float v) {
        vc.addVertex(m, x, y, z).setColor(-1).setUv(u, v).setOverlay(OverlayTexture.NO_OVERLAY).setLight(0xF000F0).setNormal(0, 1, 0);
    }
}
