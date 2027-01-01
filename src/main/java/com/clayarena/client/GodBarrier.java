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
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import net.neoforged.neoforge.common.NeoForge;
import org.joml.Matrix4f;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;

/**
 * The shield in front of the stands: a pillar around the arena that nobody sees until something hits it. Then
 * square pixels light up around that place, and the harder the hit, the further they spread and the further their colour
 * runs through the rainbow: a pale blue ripple, then green and gold, then all of it. It starts
 * out as fast as the thing that hit and dies down quickly: the shield swallows the blow. Nothing ever breaks it.
 * It is one single surface like water, however many hits it takes at once ({@link ShieldWaves}), and
 * its next picture is worked out beside the game, never in the way of a frame.
 */
public final class GodBarrier {
    private GodBarrier() {}

    /** How many hits run at once; past that the oldest goes. */
    private static final int MOST = 24;

    /** The surface of one arena. */
    private static final class Pillar {
        final Vec3 mid;
        final double radius;
        /** The ripples alone, or everything as one surface; each has its picture, and the other rests. */
        final ShieldWaves waves;
        ShieldSkin skin;
        boolean blend;
        /** Shapes that are still being worked out, and those that came since the last picture. */
        final List<Come> coming = new ArrayList<>();
        int behind;
        /** Milliseconds a picture takes lately; when the machine is that busy, every second tick has to do. */
        volatile double took;
        final List<ShieldWaves.Hit> hits = new ArrayList<>();
        final ResourceLocation name;
        final RenderType type;
        final NativeImage image;
        final DynamicTexture texture;
        CompletableFuture<Void> work;
        /** What the picture on the screen covers, and which rows of it are left over from before. */
        int low, top, first, last, idle;
        /** With one surface: which pieces of the picture there is something in; null = all of them count. */
        boolean[] seen;
        private final boolean[] pieces;

        Pillar(Vec3 mid, double radius) {
            this.mid = mid;
            this.radius = radius;
            waves = new ShieldWaves(radius);
            pieces = new boolean[waves.cols / ShieldSkin.WIDE * (waves.rows / ShieldSkin.TALL)];
            name = ResourceLocation.fromNamespaceAndPath(ClayArena.MODID, "shield/" + ++made);
            image = new NativeImage(waves.cols, waves.rows, true);
            texture = new DynamicTexture(image);
            Minecraft.getInstance().getTextureManager().register(name, texture);
            type = RenderType.entityTranslucentEmissive(name);
        }

        /** Starts on the next picture, from the hits as they are now. */
        void begin() {
            if (work != null) return;
            ShieldWaves.Hit[] h = hits.toArray(new ShieldWaves.Hit[0]);
            int[] ages = new int[h.length];
            for (int i = 0; i < h.length; i++) ages[i] = h[i].age;
            int from = low, to = top;
            if (blend) {
                if (skin == null) skin = new ShieldSkin(radius);
                ShieldSkin s = skin;
                List<Come> now = new ArrayList<>();
                coming.removeIf(c -> c.work.isDone() && now.add(c));
                int ticks = Math.max(1, Math.min(3, behind));
                behind = 0;
                work = CompletableFuture.runAsync(() -> {
                    for (Come c : now) if (!c.work.isCompletedExceptionally()) s.stamp(c.work.join(), c.col, c.up, c.speed, c.seconds);
                    long began = System.nanoTime();
                    s.paint(h, ages, ticks);
                    took += ((System.nanoTime() - began) / 1e6 - took) * 0.1;
                    copy(s.pixels, Math.min(from, s.low), Math.max(to, s.top));
                });
                return;
            }
            work = CompletableFuture.runAsync(() -> {
                waves.paint(h, ages);
                copy(waves.pixels, Math.min(from, waves.low), Math.max(to, waves.top));
            });
        }

        private void copy(int[] pixels, int a, int b) {
            java.util.stream.IntStream.range(a, Math.max(a, b)).parallel().forEach(y -> {
                for (int x = 0, i = y * waves.cols; x < waves.cols; x++, i++) image.setPixelRGBA(x, y, pixels[i]);
            });
        }

        /** From one look to the other: nothing of the old one stays behind. */
        void look(boolean want) {
            if (blend == want) return;
            if (work != null) work.handle((v, x) -> null).join();
            work = null;
            blend = want;
            coming.clear();
            skin = null;
            seen = null;
            if (top <= low && waves.top <= waves.low) return;
            for (int i = 0; i < waves.pixels.length; i++) waves.pixels[i] = 0;
            image.fillRect(0, 0, waves.cols, waves.rows, 0);
            texture.upload();
            low = top = 0;
        }

        /** Shows the picture once it is done. */
        void show() {
            if (work == null || !work.isDone()) return;
            boolean fine = !work.isCompletedExceptionally();
            work = null;
            if (!fine) return;
            int l = blend ? skin.low : waves.low, t = blend ? skin.top : waves.top, a = Math.min(low, l), b = Math.max(top, t);
            low = l;
            top = t;
            first = blend ? 0 : waves.first;
            last = blend ? waves.cols : waves.last;
            if (blend) {
                System.arraycopy(skin.piece, 0, pieces, 0, pieces.length);
                seen = pieces;
            } else seen = null;
            if (b <= a) return;
            texture.bind();
            image.upload(0, 0, a, 0, a, waves.cols, b - a, false, false);
        }

        void close() {
            if (work != null) work.handle((v, x) -> null).join();
            Minecraft.getInstance().getTextureManager().release(name);
        }
    }

    /** What hit it, on its way to the surface. */
    private record Come(CompletableFuture<MarkShape> work, int col, double up, double speed, double seconds) {}

    /** On the field of the arena it stands around (none known yet: anywhere). */
    static boolean inside(Vec3 at) {
        for (Pillar p : PILLARS) if (at.subtract(p.mid).horizontalDistance() < p.radius) return true;
        return PILLARS.isEmpty();
    }

    private static int made;
    private static final List<Pillar> PILLARS = new ArrayList<>();

    static void init() {
        NeoForge.EVENT_BUS.addListener(GodBarrier::onTick);
        NeoForge.EVENT_BUS.addListener(GodBarrier::onRender);
    }

    public static void mark(GodWand.Mark p) {
        if (!p.blend()) {
            GodMarks.add(p);
            return;
        }
        if (Minecraft.getInstance().level == null) return;
        Pillar on = pillar(new Vec3(p.mx(), p.my(), p.mz()), p.radius());
        on.look(true);
        if (on.coming.size() > 24) return;
        double around = Math.atan2(p.z() - p.mz(), p.x() - p.mx()), up = p.y() - p.my();
        // along the wall to the side the angle grows, and up; the rest went straight into it
        double side = -Math.sin(around) * p.dx() + Math.cos(around) * p.dz(), all = Math.sqrt(p.dx() * p.dx() + p.dy() * p.dy() + p.dz() * p.dz());
        double lean = all < 1e-6 ? 0 : Math.min(1, Math.hypot(side, p.dy()) / all), dir = Math.atan2(p.dy(), side), widest = Math.PI * 1.6 * p.radius();
        int col = Math.floorMod((int) Math.floor(around / (Math.PI * 2) * on.waves.cols), on.waves.cols);
        // the ripple that sets off from the same place with it takes on its shape
        ShieldWaves.Hit with = null;
        for (ShieldWaves.Hit h : on.hits) if (h.age <= 2 && h.arrives == null && h.form == null && Math.abs(h.up - up) < 3 && Math.abs(Math.floorMod(h.col - col + on.waves.cols / 2, on.waves.cols) - on.waves.cols / 2) < 3 * ShieldWaves.FINE) with = h;
        ShieldWaves.Hit ripple = with;
        var work = CompletableFuture.supplyAsync(() -> {
            MarkShape m = new MarkShape(p.kind(), p.hard(), dir, lean, p.seed(), p.size(), p.vague(), widest);
            if (ripple != null && ripple.age <= 3) ripple.form = m.form();
            return m;
        });
        on.coming.add(new Come(work, col, up, with == null ? 1.2 : with.reach / with.slows * 0.6, p.seconds()));
        on.idle = 0;
    }

    private static Pillar pillar(Vec3 mid, float radius) {
        for (Pillar x : PILLARS) if (x.mid.distanceToSqr(mid) < 0.01 && Math.abs(x.radius - radius) < 0.01) return x;
        Pillar on = new Pillar(mid, radius);
        PILLARS.add(on);
        return on;
    }

    public static void hit(GodWand.Shield p) {
        if (Minecraft.getInstance().level == null) return;
        Vec3 mid = new Vec3(p.mx(), p.my(), p.mz());
        Pillar on = pillar(mid, p.radius());
        on.look(p.blend());
        if (p.hard() <= 0) { // a spell begins in there
            held = on;
            on.idle = 0;
            return;
        }
        double around = Math.atan2(p.z() - p.mz(), p.x() - p.mx()) / (Math.PI * 2);
        if (on.hits.size() >= MOST) on.hits.remove(0);
        on.hits.add(new ShieldWaves.Hit(p.radius(), on.waves.cols, around, p.y() - p.my(), p.hard(), p.speed()));
        on.idle = 0;
        on.begin();
    }

    /** The shield that holds a spell in right now, and how hard it has to. */
    private static Pillar held;
    private static float strain;
    private static int turn;
    private static long around0;
    /** Ripples of the strain itself: no blow, so they may be painted at half the pace. */
    private static final java.util.Set<ShieldWaves.Hit> SOFT = java.util.Collections.newSetFromMap(new java.util.WeakHashMap<>());

    /** Once a tick: the magic presses against the shield from inside, now here, now there. */
    private static void press(long time) {
        float want = held == null ? 0 : GodWandFx.strain();
        strain += (want - strain) * 0.08f;
        if (want == 0 && strain > 0 && strain < 0.01f) {
            strain = 0;
            if (!GodWandFx.active()) held = null;
        }
        if (want == 0 || time % 14 != 0 || held.hits.size() > 8) return;
        var r = java.util.concurrent.ThreadLocalRandom.current();
        double around = ++turn * 0.381966 + 0.05 * r.nextDouble(), high = held.radius * (0.1 + 0.25 * r.nextDouble());
        var h = new ShieldWaves.Hit(held.radius, held.waves.cols, around - Math.floor(around), high, (0.15 + 0.5 * strain) * (0.75 + 0.25 * r.nextDouble()), 0.5);
        if (want > 0.6f && time - around0 >= 56) { // the blast: all of it glows around the whole arena, and the power runs up it
            around0 = time;
            h = new ShieldWaves.Hit(held.radius, held.waves.cols, around - Math.floor(around), high, 1.5, 1.5);
        }
        SOFT.add(h);
        held.hits.add(h);
        held.idle = 0;
    }

    /** The same for something else that sticks to the shield around this middle. */
    static double bulge(Vec3 mid, double a, double up, double time) { return held == null || strain == 0 || held.mid.distanceToSqr(mid) > 0.01 ? 0 : bulge(held, a, up, time); }

    /** How far the shield is pushed out here: slow swells that run around it, none at its foot. */
    private static double bulge(Pillar p, double a, double up, double time) {
        if (p != held || strain == 0 || up <= 0) return 0;
        double most = Math.min(1.2, 0.07 * p.radius);
        return strain * most * Math.min(1, up / 4) * (0.55 + 0.35 * Math.sin(3 * a + time * 0.09) + 0.2 * Math.sin(5 * a - time * 0.13));
    }

    /** A TV looks at the whole arena: from its edge or from above. */
    private static boolean wide(Pillar p, Vec3 cam) {
        return GodTv.drawing() && p == held && strain > 0.05f && GodWandFx.big() && (cam.subtract(p.mid).horizontalDistance() > 0.75 * p.radius || cam.y > p.mid.y + 8);
    }

    static boolean lit() {
        for (Pillar p : PILLARS) if (!p.hits.isEmpty()) return true;
        return false;
    }

    private static void onTick(ClientTickEvent.Post e) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null) {
            PILLARS.forEach(Pillar::close);
            PILLARS.clear();
            held = null;
            strain = 0;
        }
        if (mc.level == null || mc.isPaused()) return;
        long time = mc.level.getGameTime();
        press(time);
        PILLARS.removeIf(p -> {
            p.show();
            p.hits.removeIf(h -> ++h.age >= h.life);
            p.behind++;
            if (!p.hits.isEmpty() || p.top > p.low || !p.coming.isEmpty() || p.blend && p.skin != null && p.work == null && p.skin.alive()) {
                // what only fades needs fewer pictures than a blow
                boolean calm = p.coming.isEmpty() && SOFT.containsAll(p.hits);
                if (!calm && (!p.blend || p.took < 18 || time % 2 == 0) || time % (p.blend && p.hits.isEmpty() ? 3 : 2) == 0) p.begin();
            } else if (p != held && ++p.idle > 1200 && PILLARS.size() > 2) { // one for each arena stays, making it takes a moment; an older one goes
                p.close();
                return true;
            }
            return false;
        });
    }

    private static void onRender(RenderLevelStageEvent e) {
        if (e.getStage() != RenderLevelStageEvent.Stage.AFTER_TRANSLUCENT_BLOCKS || PILLARS.isEmpty()) return;
        Vec3 cam = e.getCamera().getPosition();
        Matrix4f m = e.getPoseStack().last().pose();
        var buffers = Minecraft.getInstance().renderBuffers().bufferSource();
        for (Pillar p : PILLARS) {
            p.show();
            if (p.top <= p.low) continue;
            double cx = p.mid.x - cam.x, cy = p.mid.y - cam.y, cz = p.mid.z - cam.z;
            if (cx * cx + cz * cz > 200 * 200) continue;
            VertexConsumer vc = buffers.getBuffer(p.type);
            double time = Minecraft.getInstance().level == null ? 0 : Minecraft.getInstance().level.getGameTime() + e.getPartialTick().getGameTimeDeltaPartialTick(false);
            draw(p, vc, m, cx, cy, cz, 1, time);
            // the same picture again behind the last row of the stands: it costs no second painting
            if (wide(p, cam)) draw(p, vc, m, cx, cy, cz, (p.radius > 15 ? 54 : p.radius + 11) / p.radius, time);
            buffers.endBatch(p.type);
        }
    }

    /** One pillar, this many times as wide and high as the shield. */
    private static void draw(Pillar p, VertexConsumer vc, Matrix4f m, double cx, double cy, double cz, double size, double time) {
            double turn = Math.PI * 2 / p.waves.cols;
            int step = ShieldWaves.FINE / 2, tall = ShieldWaves.FINE * 2;
            for (int x = p.first; x < p.last; x += step) {
                int right = Math.min(p.waves.cols, x + step);
                double a = x * turn, b = right * turn;
                double ca = Math.cos(a), sa = Math.sin(a), cb = Math.cos(b), sb = Math.sin(b);
                for (int y = p.low / tall * tall; y < p.top; y += tall) {
                    if (p.seen != null && !p.seen[y / tall * (p.waves.cols / step) + x / step]) continue;
                    int up = Math.min(p.waves.rows, y + tall);
                    double h0 = y / (double) ShieldWaves.FINE - ShieldWaves.UNDER, h1 = up / (double) ShieldWaves.FINE - ShieldWaves.UNDER;
                    double ra0 = size * (p.radius + bulge(p, a, h0, time)), rb0 = size * (p.radius + bulge(p, b, h0, time)), ra1 = size * (p.radius + bulge(p, a, h1, time)), rb1 = size * (p.radius + bulge(p, b, h1, time));
                    float x0 = (float) (cx + ca * ra0), z0 = (float) (cz + sa * ra0), y0 = (float) (cy + size * h0), y1 = (float) (cy + size * h1), near = Mth.clamp(0, y0, y1);
                    if (x0 * x0 + near * near + z0 * z0 < 16) continue; // never right in front of the camera
                    float u0 = x / (float) p.waves.cols, u1 = right / (float) p.waves.cols, v0 = y / (float) p.waves.rows, v1 = up / (float) p.waves.rows;
                    put(vc, m, x0, y0, z0, u0, v0);
                    put(vc, m, (float) (cx + cb * rb0), y0, (float) (cz + sb * rb0), u1, v0);
                    put(vc, m, (float) (cx + cb * rb1), y1, (float) (cz + sb * rb1), u1, v1);
                    put(vc, m, (float) (cx + ca * ra1), y1, (float) (cz + sa * ra1), u0, v1);
                }
            }
    }

    private static void put(VertexConsumer vc, Matrix4f m, float x, float y, float z, float u, float v) {
        vc.addVertex(m, x, y, z).setColor(-1).setUv(u, v).setOverlay(OverlayTexture.NO_OVERLAY).setLight(0xF000F0).setNormal(0, 1, 0);
    }
}
