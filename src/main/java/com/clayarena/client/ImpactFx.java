package com.clayarena.client;

import com.clayarena.ArenaConfig;
import com.clayarena.ClayArena;
import com.clayarena.FxNet;
import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import com.mojang.blaze3d.pipeline.RenderTarget;
import net.minecraft.client.renderer.PostChain;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import net.neoforged.neoforge.client.event.ViewportEvent;
import net.neoforged.neoforge.common.NeoForge;
import org.joml.Matrix4f;
import org.joml.Vector4f;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Impact frames: the picture turns to black and white ink for a moment (white on black, then black on
 * white, then grey back to colour), a storm of particles bursts out and the wind blows away from the attacker.
 * Each picture decides for itself (no overlay that follows you round the world): the player's own screen and every
 * TV's picture get it only if the hit can be seen in them, through the camera they are drawn from. The bits fly at the place itself.
 * It runs on real time, so slow motion cannot stretch it. Any error switches it off until the game restarts.
 * One light change each way and never two effects within a second: more would be a strobe for the viewers.
 */
public final class ImpactFx {
    private ImpactFx() {}

    private static final double NEGATIVE = 0.12, INK = 0.34, GREY = 0.75, END = 1.1, REST = 1.5;

    /** Counts the effects; particles of an older or stopped one remove themselves. */
    static volatile int run;

    private static boolean broken;

    /** One hit: where, how big a soldier is there, when, and which one it was. */
    private record Hit(Vec3 point, double body, long at, int number) {
        double age() { return (System.nanoTime() - at) / 1e9; }
    }

    private static final List<Hit> HITS = new ArrayList<>();
    private static int number;

    /** One picture: the player's own screen, or a TV's. */
    private static final class View {
        PostChain chain;
        int width, height;
        /** The hit it shows now, when the last one it showed was, and where its camera stood. */
        Hit hit;
        long shown = Long.MIN_VALUE;
        Vec3 eye = Vec3.ZERO;

        void close() {
            if (chain != null) chain.close();
            chain = null;
        }
    }

    private static final View SCREEN = new View();
    private static final Map<RenderTarget, View> TVS = new LinkedHashMap<>();
    /** The screen's own picture, as it was drawn last. */
    private static final Matrix4f VIEW = new Matrix4f(), PROJECTION = new Matrix4f();

    static void init() {
        NeoForge.EVENT_BUS.addListener((RenderLevelStageEvent e) -> {
            if (GodTv.drawing() || e.getStage() != RenderLevelStageEvent.Stage.AFTER_LEVEL) return;
            VIEW.set(e.getModelViewMatrix());
            PROJECTION.set(e.getProjectionMatrix());
        });
        NeoForge.EVENT_BUS.addListener((ViewportEvent.ComputeCameraAngles e) -> {
            double s = GodTv.drawing() ? 0 : shake();
            if (s <= 0) return;
            double t = System.nanoTime() / 1e9 % 1000 * 60;
            e.setYaw((float) (e.getYaw() + Math.sin(t * 1.3) * s));
            e.setPitch((float) (e.getPitch() + Math.sin(t * 1.7 + 1) * s));
            e.setRoll((float) (e.getRoll() + Math.sin(t * 1.1 + 2) * s * 1.5));
        });
        NeoForge.EVENT_BUS.addListener((ViewportEvent.ComputeFov e) -> {
            double s = GodTv.drawing() ? 0 : shake();
            if (s > 0) e.setFOV(e.getFOV() * (1 - 0.07 * s));
        });
    }

    private static long joltAt = Long.MIN_VALUE;
    private static double jolt;

    /** A short camera shake without the ink (a wall smash), for who sees it. */
    static void jolt(Vec3 at, double strength) {
        if (!sees(at, 0.5, eye(), VIEW, PROJECTION, false)) return;
        joltAt = System.nanoTime();
        jolt = strength;
    }

    private static Vec3 eye() { return Minecraft.getInstance().gameRenderer.getMainCamera().getPosition(); }

    /**
     * Is this place to be seen in this picture? In front of the camera, not too far for its zoom, and no wall between: glass and the
     * like let it through. tv: its camera sits inside a block of its own.
     */
    private static boolean sees(Vec3 at, double body, Vec3 eye, Matrix4f view, Matrix4f projection, boolean tv) {
        ClientLevel level = Minecraft.getInstance().level;
        if (level == null) return false;
        Vec3 to = at.subtract(eye);
        double far = to.length();
        ArenaConfig cfg = ClayArena.config();
        if (far / Math.max(0.1, projection.m11()) > (cfg == null ? 35 : cfg.impactSight)) return false;
        Vector4f c = new Vector4f((float) to.x, (float) to.y, (float) to.z, 1).mul(view).mul(projection);
        if (c.w <= 0.01f || Math.abs(c.x / c.w) > 1.15 || Math.abs(c.y / c.w) > 1.15) return false;
        double flat = Math.max(1e-4, Math.sqrt(to.x * to.x + to.z * to.z)), sx = -to.z / flat * body * 0.6, sz = to.x / flat * body * 0.6;
        for (double[] o : new double[][]{{0, 0, 0}, {0, body * 0.8, 0}, {sx, body * 0.3, sz}, {-sx, body * 0.3, -sz}, {0, 1.3, 0}, {sx / body, 1, sz / body}, {-sx / body, 1, -sz / body}}) { // a post or a low block in front hides nobody: the blast rises over it
            Vec3 end = at.add(o[0], o[1], o[2]), from = tv && far > 2 ? eye.add(end.subtract(eye).normalize()) : eye;
            if (clear(level, from, end)) return true;
        }
        return false;
    }

    private static double shake() {
        double j = joltAt == Long.MIN_VALUE ? 0 : 1 - (System.nanoTime() - joltAt) / 0.4e9;
        ArenaConfig c = ClayArena.config();
        return Math.max(inkShake(), j <= 0 ? 0 : j * j * jolt * (c == null ? 1 : Mth.clamp(c.impactShake, 0, 5)));
    }

    /** No block in the way that hides what is behind it: glass, leaves and the barriers in front of the stands don't. */
    private static boolean clear(ClientLevel level, Vec3 from, Vec3 to) {
        return BlockGetter.traverseBlocks(from, to, level, (l, pos) -> {
            BlockState s = l.getBlockState(pos);
            if (s.isAir() || !s.canOcclude() || s.getRenderShape() == RenderShape.INVISIBLE) return null;
            return s.getShape(l, pos).clip(from, to, pos) == null ? null : Boolean.FALSE;
        }, l -> Boolean.TRUE);
    }

    private static double inkShake() {
        if (SCREEN.hit == null) return 0;
        double k = 1 - SCREEN.hit.age() / 0.55;
        ArenaConfig cfg = ClayArena.config();
        return k <= 0 ? 0 : k * k * (cfg == null ? 1 : Mth.clamp(cfg.impactShake, 0, 5));
    }

    /** Which hit this picture shows. It starts only in the first moment and ends for good when the camera is taken away: one light change, no flicker. */
    private static Hit pick(View v, Vec3 eye, Matrix4f view, Matrix4f projection, boolean tv) {
        HITS.removeIf(h -> h.age() >= END);
        boolean cut = eye.distanceToSqr(v.eye) > 6 * 6;
        v.eye = eye;
        if (v.hit != null && (v.hit.age() >= END || cut && !sees(v.hit.point, v.hit.body, eye, view, projection, tv))) v.hit = null;
        if (v.hit == null) for (Hit h : HITS) {
            if (h.age() > INK || v.shown != Long.MIN_VALUE && (h.at - v.shown) / 1e9 < REST || !sees(h.point, h.body, eye, view, projection, tv)) continue;
            v.hit = h;
            v.shown = h.at;
            break;
        }
        return v.hit;
    }

    public static void start(FxNet.Impact p) {
        ClientLevel level = Minecraft.getInstance().level;
        if (level == null) return;
        if (level.getEntity(p.victim()) instanceof net.minecraft.world.entity.LivingEntity hit) Shatter.hit(hit, p.part(), p.kill(), p.dx(), p.dz());
        if (broken) return;
        Entity victim = level.getEntity(p.victim());
        double h = victim == null ? 0.5 : Math.max(0.2, victim.getBbHeight());
        HITS.add(new Hit(new Vec3(p.x(), p.y(), p.z()), h, System.nanoTime(), ++number));
        try {
            burst(level, p, victim == null ? p.y() - h * 0.6 : victim.getY(), h);
        } catch (RuntimeException ex) {
            fail(ex);
        }
    }

    /** The obsidian button: picture, shake, wind and particles are gone at once. */
    public static void stop() {
        Shatter.clear();
        HITS.clear();
        SCREEN.hit = null;
        for (View v : TVS.values()) v.hit = null;
        run++;
        LocalWind.calmBlast();
    }

    private static void fail(Exception ex) {
        broken = true;
        stop();
        ClayArena.LOGGER.error("Clay Arena: impact frames switched themselves off", ex);
    }

    private static void burst(ClientLevel level, FxNet.Impact p, double floor, double h) {
        ThreadLocalRandom r = ThreadLocalRandom.current();
        double dx = p.dx(), dz = p.dz(), x = p.x(), y = p.y(), z = p.z();
        LocalWind.blow(x, y, z, dx, dz, h * 0.7, h * 18, 16);
        // bigger blows burst wider: 1,000 damage = 1, 10,000 = 1.6
        double big = Mth.clamp(1 + 0.6 * Math.log10(Math.max(1, p.damage() / 1000)), 1, 2);
        ArenaConfig cfg = ClayArena.config();
        double many = big * (cfg == null ? 1 : Mth.clamp(cfg.impactParticles, 0, 3));
        for (int i = 0; i < 520 * many; i++) { // speed lines: most in a cone away from the attacker
            double[] v = cone(r, dx, dz, i % 4 == 0 ? 3 : 0.55);
            double s = h * big * (0.5 + 2.6 * r.nextDouble());
            boolean white = i % 3 != 0;
            new FxParticle(level, "streak", x, y, z, v[0] * s, v[1] * s, v[2] * s, (float) (h * (0.018 + 0.045 * r.nextDouble())), 8 + r.nextInt(12),
                    white ? 0xFFFFFF : 0x050505, 1, false).streak(8 + 12 * r.nextFloat()).motion(0.8f, 0).impact(run).far(1).add();
        }
        for (int i = 0; i < 420 * many; i++) { // shards of clay
            double[] v = cone(r, dx, dz, 0.9);
            double s = h * big * (0.2 + 1.5 * r.nextDouble());
            int c = r.nextInt(3);
            new FxParticle(level, "shard", x, y, z, v[0] * s, v[1] * s + h * 0.06, v[2] * s, (float) (h * (0.03 + 0.08 * r.nextDouble())), 14 + r.nextInt(18),
                    c == 0 ? 0x080808 : c == 1 ? 0xFFFFFF : 0x9A9A9A, 1, false).motion(0.84f, (float) (h * 0.012))
                    .spin((r.nextFloat() - 0.5f) * 0.9f, r.nextFloat() * 6).impact(run).far(1).add();
        }
        for (int i = 0; i < 200 * many; i++) { // dust rolling over the floor, all round but mostly with the wind
            double a = r.nextDouble() * Math.PI * 2, s = h * big * (0.3 + 0.45 * r.nextDouble());
            new FxParticle(level, "puff", x, floor + h * 0.1, z, (Math.cos(a) + dx * 0.9) * s, h * 0.015 * r.nextDouble(), (Math.sin(a) + dz * 0.9) * s,
                    (float) (h * (0.16 + 0.24 * r.nextDouble())), 16 + r.nextInt(16), r.nextInt(4) == 0 ? 0x303030 : 0xE8E8E8, 0.5f, false)
                    .grow(2.6f).motion(0.86f, 0).spin((r.nextFloat() - 0.5f) * 0.1f, r.nextFloat() * 6).impact(run).far(0.5f).add();
        }
        for (int i = 0; i < 200 * many; i++) { // sparks that outlive the black and white
            double[] v = cone(r, dx, dz, 1.2);
            double s = h * big * (0.3 + 1.6 * r.nextDouble());
            new FxParticle(level, "spark", x, y, z, v[0] * s, v[1] * s, v[2] * s, (float) (h * (0.03 + 0.04 * r.nextDouble())), 18 + r.nextInt(20),
                    r.nextBoolean() ? 0xFFD060 : 0xFFFFFF, 1, true).motion(0.84f, (float) (h * 0.004)).impact(run).far(1).add();
        }
        for (int i = 0; i < 3; i++) { // shock waves
            new FxParticle(level, "ring", x, y, z, dx * h * 0.12 * i, 0, dz * h * 0.12 * i, (float) (h * 0.4), 7 + i * 3, 0xFFFFFF, 0.9f, false)
                    .grow((float) (big * (6 + 3 * i))).impact(run).add();
        }
    }

    /** A direction around (dx, dz), tilted a little upwards; loose 0 = straight, 3 = nearly any way. */
    private static double[] cone(ThreadLocalRandom r, double dx, double dz, double loose) {
        double a = dx + r.nextGaussian() * loose * 0.6, b = 0.12 + r.nextGaussian() * loose * 0.45, c = dz + r.nextGaussian() * loose * 0.6;
        double l = Math.max(1e-4, Math.sqrt(a * a + b * b + c * c));
        return new double[]{a / l, b / l, c / l};
    }

    /** Called by GameRendererMixin once the world is drawn, before the HUD. */
    public static void draw(float pt) {
        if (Minecraft.getInstance().level == null) {
            if (!HITS.isEmpty() || SCREEN.hit != null) stop();
            reload();
            return;
        }
        paint(SCREEN, Minecraft.getInstance().getMainRenderTarget(), eye(), VIEW, PROJECTION, false, pt);
    }

    /** Called by GodTv once a TV's picture is drawn. */
    static void tv(RenderTarget target, Vec3 eye, Matrix4f view, Matrix4f projection) {
        if (HITS.isEmpty()) return;
        View v = TVS.computeIfAbsent(target, t -> new View());
        paint(v, target, eye, view, projection, true, 0);
        if (TVS.size() > 8) TVS.remove(TVS.keySet().iterator().next()).close();
    }

    private static void paint(View v, RenderTarget target, Vec3 eye, Matrix4f view, Matrix4f projection, boolean tv, float pt) {
        if (broken || HITS.isEmpty() && v.hit == null) return;
        Hit hit = pick(v, eye, view, projection, tv);
        if (hit == null) return;
        Minecraft mc = Minecraft.getInstance();
        double t = hit.age();
        try {
            if (v.chain == null) {
                v.chain = new PostChain(mc.getTextureManager(), mc.getResourceManager(), target, ResourceLocation.fromNamespaceAndPath(ClayArena.MODID, "shaders/post/impact.json"));
                v.width = 0;
            }
            if (v.width != target.width || v.height != target.height) {
                v.width = target.width;
                v.height = target.height;
                v.chain.resize(v.width, v.height);
            }
            // where the hit is in the picture, and how big a soldier is there
            Vector4f c = new Vector4f((float) (hit.point.x - eye.x), (float) (hit.point.y - eye.y), (float) (hit.point.z - eye.z), 1).mul(view).mul(projection);
            boolean ahead = c.w > 0.01f;
            double cx = ahead ? c.x / c.w * 0.5 + 0.5 : 0.5, cy = ahead ? c.y / c.w * 0.5 + 0.5 : 0.5;
            double r = ahead ? Mth.clamp(hit.body * 1.4 * projection.m11() / c.w * 0.5, 0.03, 0.4) : 0;
            double fade = Mth.clamp((t - INK) / (GREY - INK), 0, 1), color = Mth.clamp((t - GREY) / (END - GREY), 0, 1);
            v.chain.setUniform("CenterX", (float) Mth.clamp(cx, -0.5, 1.5));
            v.chain.setUniform("CenterY", (float) Mth.clamp(cy, -0.5, 1.5));
            v.chain.setUniform("Radius", (float) r);
            v.chain.setUniform("Negative", t < NEGATIVE ? 1 : 0);
            v.chain.setUniform("Ink", (float) (1 - fade));
            v.chain.setUniform("Grey", (float) (1 - color));
            v.chain.setUniform("Blur", (float) (0.12 * Math.max(0, 1 - t / INK)));
            v.chain.setUniform("Seed", (float) (hit.number % 50 + (t < NEGATIVE ? 0 : t < (NEGATIVE + INK) / 2 ? 0.37 : 0.71)));
            RenderSystem.disableBlend();
            RenderSystem.disableDepthTest();
            RenderSystem.resetTextureMatrix();
            v.chain.process(pt);
        } catch (Exception ex) {
            fail(ex);
        }
        target.bindWrite(true);
    }

    /** Resources were reloaded: the shaders are built again at the next impact. */
    static void reload() {
        SCREEN.close();
        for (View v : TVS.values()) v.close();
        TVS.clear();
    }
}
