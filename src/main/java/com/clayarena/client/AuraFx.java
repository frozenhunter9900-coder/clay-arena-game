package com.clayarena.client;

import com.clayarena.ArenaConfig;
import com.clayarena.ClayArena;
import com.clayarena.FxNet;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import net.neoforged.neoforge.common.NeoForge;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;

/**
 * The auras. Power a soldier holds is a steady one, none without power: a smooth envelope around the body like the
 * aura in Hunter x Hunter, with motes streaming up in it; every level is 1.65 times as high as the one below and the colour runs from level to level (AuraShape). While likes come in, the same envelope flares up like somebody
 * powering up in Dragon Ball, harder the faster they come. Few particles, and hardly any in the stands.
 * Wins, gifts and the Galaxy have their own sparks, which surge with each action (FxNet.Surge).
 */
public final class AuraFx {
    private AuraFx() {}

    private static final class Aura {
        FxNet.Glow glow;
        /** Ticks since the server last named it; the motes per tick and the flare (0-1) now, easing to where they should be. */
        int age;
        double motes, flare;
        /** The level its power is on (AuraShape.level), easing too, and whether it is one of the few to be seen from far away. */
        double tall;
        boolean giant;
        /** The surge: how far up it is now (0-1), where it started, where it goes, and its timing in ticks. */
        double gust, from, peak;
        int surgeAge = 1000, up, hold;

        void surge(int up, int hold, double peak) {
            from = gust;
            this.up = up;
            this.hold = hold;
            this.peak = peak;
            surgeAge = 0;
        }

        void blow() {
            int t = ++surgeAge;
            if (peak <= 0 || t > up + hold) gust = gust < 0.01 ? 0 : gust * 0.82;
            else if (t >= up) gust = Math.max(gust, peak);
            else {
                double k = t / (double) up;
                gust = from + Math.max(0, peak - from) * k * k;
            }
        }
    }

    private static final Map<Integer, Aura> AURAS = new HashMap<>();

    static void init() {
        NeoForge.EVENT_BUS.addListener((ClientTickEvent.Post e) -> tick());
        NeoForge.EVENT_BUS.addListener((RenderLevelStageEvent e) -> {
            if (e.getStage() == RenderLevelStageEvent.Stage.AFTER_PARTICLES) RenderSystem.defaultBlendFunc(); // FxParticle.GLOW changed it
            if (e.getStage() == RenderLevelStageEvent.Stage.AFTER_TRANSLUCENT_BLOCKS) envelopes(e);
        });
        try { // Living Wind's own way to leave a particle alone: flames rise straight in any weather
            Class.forName("com.macatmovie.livingwind.api.ParticleWindApi").getMethod("registerImmuneParticleClass", Class.class).invoke(null, FxParticle.class);
        } catch (ReflectiveOperationException | LinkageError ignored) { }
    }

    public static void set(List<FxNet.Glow> list) {
        for (FxNet.Glow g : list) {
            Aura a = AURAS.computeIfAbsent(g.entity(), k -> new Aura());
            // a gift or a Galaxy arriving is worth a surge too
            if ((g.flags() & 0xFF & ~FxNet.FIGHTER & ~(a.glow == null ? 0 : a.glow.flags())) != 0) a.surge(6, 30, 1);
            a.glow = g;
            a.age = 0;
        }
    }

    /** Is this soldier in the fight (or the showcase)? */
    static boolean fighter(int id) {
        Aura a = AURAS.get(id);
        return a != null && a.glow != null && (a.glow.flags() & FxNet.FIGHTER) != 0;
    }

    public static void surge(FxNet.Surge s) {
        Aura a = AURAS.get(s.entity());
        if (a != null) a.surge(s.up(), s.hold(), Mth.clamp(s.force(), 0, 1));
    }

    /** The motes of the held power, in the order of Look.SHAPES, and how much bigger than a spark each is drawn. */
    private static final String[] SHAPES = {"spark", "shape_square", "shape_star", "shape_heart", "shape_bubble"};
    private static final float[] SHAPE_SIZE = {1, 0.55f, 0.7f, 0.65f, 0.65f};

    /** New particles a tick, all auras together. */
    private static final int MOST = 260;

    /** The stands have hardly any particles, one or two around a soldier at a time (too noisy). */
    private static double crowd(Aura a) { return (a.glow.flags() & FxNet.FIGHTER) != 0 ? 1 : envelope() ? 0.08 : 0.3; }

    /** How tall the body is drawn: two blocks at scale 1 (measured in the game 12-31; 1.85 hitboxes, as before, was half a body too much). */
    private static double drawn(Entity m) { return Math.max(0.2, 2 * (m instanceof net.minecraft.world.entity.LivingEntity e ? e.getScale() : com.clayarena.Soldiers.size())); }

    /** A point at the body's skin, all the way round it (it is wider than deep); out = 1 is right at the arms. */
    private static double[] skin(Entity m, Vec3 mid, double h, double out, ThreadLocalRandom r) {
        double t = r.nextDouble() * Math.PI * 2, side = Math.cos(t) * 0.29 * h * out, front = Math.sin(t) * 0.17 * h * out;
        double yaw = (m instanceof net.minecraft.world.entity.LivingEntity e ? e.yBodyRot : m.getYRot()) * Mth.DEG_TO_RAD;
        return new double[]{mid.x + Math.cos(yaw) * side - Math.sin(yaw) * front, mid.z + Math.sin(yaw) * side + Math.cos(yaw) * front};
    }

    /** Motes a tick for this much power: 0 without any, about 0.3 at 100, 0.6 at 1,000, 0.9 at 10,000, never more than 2: the envelope shows the rest. */
    static double motes(double power) {
        if (power < 1) return 0;
        if (!envelope()) return Math.min(24, 1.1 * Math.pow(Math.log10(1 + power / 10), 2.1));
        return Math.min(2, 0.3 * Math.log10(1 + power / 10));
    }

    // ---- the envelope ----

    /** Soldiers with an envelope at once, the nearest first; and how far away they still get one, fighters and the stands. */
    private static final int ENVELOPES = 70;
    private static final double SEEN = 40, SEEN_STANDS = 20;

    private static final net.minecraft.resources.ResourceLocation WHITE = net.minecraft.resources.ResourceLocation.fromNamespaceAndPath(ClayArena.MODID, "textures/misc/white.png");
    /** Foxy and the plain game blend this one as it is; other shader packs get added light (see TeamRings). */
    private static final RenderType SOFT = RenderType.beaconBeam(WHITE, true), ADDED = RenderType.eyes(WHITE);
    private static final MultiBufferSource.BufferSource BUFFERS = MultiBufferSource.immediate(new ByteBufferBuilder(256 * 1024));
    private static final AuraShape NEAR = new AuraShape(61), MIDDLE = new AuraShape(31), FAR = new AuraShape(11);

    private record Drawn(Vec3 at, double h, double tall, double flare, boolean sits, double strength, int color, int seed, double far, boolean giant) {}

    private static void envelopes(RenderLevelStageEvent e) {
        ClientLevel level = Minecraft.getInstance().level;
        ArenaConfig cfg = ClayArena.config();
        if (level == null || AURAS.isEmpty() || !envelope() || cfg != null && cfg.auraFlare <= 0) return;
        Camera camera = e.getCamera();
        Vec3 cam = camera.getPosition();
        float pt = e.getPartialTick().getGameTimeDeltaPartialTick(false);
        List<Drawn> all = new ArrayList<>();
        for (Aura a : AURAS.values()) {
            if (a.tall < 0.02 && a.flare < 0.02) continue;
            int id = a.glow.entity();
            double[] place = id < 0 ? ArmyClient.spot(id, pt, cam) : null; // below 0: somebody in the crowd, who is no entity
            Entity m = id < 0 ? null : level.getEntity(id);
            if (place == null && (m == null || m.isInvisible())) continue;
            Vec3 at = place != null ? new Vec3(place[0], place[1], place[2]) : m.getPosition(pt);
            boolean fights = (a.glow.flags() & FxNet.FIGHTER) != 0;
            double far = at.distanceTo(cam), seen = fights ? SEEN : SEEN_STANDS, near = Mth.clamp((seen - far) / (seen * 0.25), 0, 1);
            if (near <= 0 && !a.giant || behind(camera, at.subtract(cam))) continue;
            double strength = (fights ? 1 : 0.7) * Math.min(1, AuraShape.strength(a.tall) + 0.6 * a.flare);
            boolean sits = place != null ? place[4] > 0 : m.isPassenger();
            all.add(new Drawn(at, place != null ? place[3] : drawn(m), a.tall + 0.3 * a.gust * Math.min(1, a.tall), a.flare, sits, a.giant ? Math.max(strength * near, column(far)) : strength * near, a.glow.color(), id, far, a.giant));
        }
        if (all.isEmpty()) return;
        all.sort(Comparator.comparingDouble(Drawn::far));
        List<Drawn> some = new ArrayList<>();
        int near = 0;
        for (Drawn d : all) if (d.giant || near++ < ENVELOPES) some.add(d);
        boolean added = TeamRings.otherShader();
        RenderType type = added ? ADDED : SOFT;
        VertexConsumer vc = BUFFERS.getBuffer(type);
        PoseStack.Pose pose = e.getPoseStack().last();
        double zoom = Math.max(0.1, e.getProjectionMatrix().m11()); // 1 / the tangent of half the picture's angle
        double time = (level.getGameTime() % 72000 + pt) / 20;
        Vector3f right = new Vector3f(camera.getLeftVector()).negate();
        Vector3f lean = new Vector3f(camera.getUpVector()).mul(0.35f).add(0, 0.65f, 0).normalize(); // upright, but not a line when seen from above
        for (int i = some.size() - 1; i >= 0; i--) { // the furthest first
            Drawn d = some.get(i);
            Vec3 at = d.at.subtract(cam);
            double seed = (d.seed & 1023) * 0.618;
            double tower = d.giant ? column(d.far) : 0;
            if (tower < 1) {
                AuraShape s = d.far < 7 ? NEAR : d.far < 18 ? MIDDLE : FAR;
                // the whole of it takes up about 75 % of the picture's height at most, so the tallest never hide a close-up of a fight
                double room = Math.max(1, 1.5 * d.far / zoom / d.h - 1);
                double rise = AuraShape.fit(AuraShape.rise(d.tall), room), off = AuraShape.off(d.tall), low = d.sits ? AuraShape.SEAT : 0;
                s.fill(d.h, rise, off, d.flare, low, time, seed);
                Vec3 back = at.add(at.normalize().scale(d.h * 0.3)); // behind the body and its name tag
                draw(vc, pose, s, back, right, lean, d.h, d.color, AuraShape.color(d.tall), d.strength * (1 - tower), added);
                if (d.flare > 0.1 && s != FAR) { // the flare's bright heart, close to the body
                    s.fill(d.h, rise * 0.45, off * 0.4, d.flare, low, time * 1.2 + 3, seed);
                    draw(vc, pose, s, back, right, lean, d.h, mix(d.color, 0xFFFFFF, 0.6), mix(AuraShape.color(d.tall), 0xFFFFFF, 0.6), d.flare * 0.6 * d.strength * (1 - tower), added);
                }
            }
            if (tower > 0) { // it grows with the distance, so it stays as tall on the screen
                double high = Math.max(d.h * (1 + AuraShape.rise(d.tall)), d.far * Math.min(0.35, 0.055 * Math.pow(1.5, Mth.clamp(d.tall - 3, 0, 2)) * (1 + 0.12 * Math.max(0, d.tall - 5))));
                FAR.column(high * 0.13, high, time, seed);
                draw(vc, pose, FAR, at, right, new Vector3f(0, 1, 0), high * 0.4, d.color, AuraShape.color(d.tall), tower, added);
            }
        }
        BUFFERS.endBatch(type);
    }

    /** Nothing up close, everything from 24 blocks on: how much of the far column there is. */
    private static double column(double far) { return Mth.clamp((far - 14) / 10, 0, 1); }

    private static boolean behind(Camera c, Vec3 to) {
        Vector3f look = c.getLookVector();
        return to.x * look.x + to.y * look.y + to.z * look.z < -2;
    }

    private static void draw(VertexConsumer vc, PoseStack.Pose pose, AuraShape s, Vec3 at, Vector3f right, Vector3f up, double h, int color, int levels, double strength, boolean added) {
        if (strength <= 0.01) return;
        for (int r = 0; r + 1 < AuraShape.RINGS; r++) for (int i = 0; i + 1 < s.points; i++) {
            corner(vc, pose, s, r, i, at, right, up, h, color, levels, strength, added);
            corner(vc, pose, s, r + 1, i, at, right, up, h, color, levels, strength, added);
            corner(vc, pose, s, r + 1, i + 1, at, right, up, h, color, levels, strength, added);
            corner(vc, pose, s, r, i + 1, at, right, up, h, color, levels, strength, added);
        }
    }

    private static void corner(VertexConsumer vc, PoseStack.Pose pose, AuraShape s, int r, int i, Vec3 at, Vector3f right, Vector3f up, double h, int color, int levels, double strength, boolean added) {
        float x = s.x[r][i], y = s.y[r][i];
        double a = Math.min(1, s.alpha[r][i] * strength);
        int rgb = AuraShape.paint(color, levels, y / h, r), alpha = (int) (255 * a);
        if (added) { // added light has its strength in the colour
            rgb = mix(0, rgb, a);
            alpha = 255;
        }
        vc.addVertex(pose, (float) at.x + right.x * x + up.x * y, (float) at.y + right.y * x + up.y * y, (float) at.z + right.z * x + up.z * y).setColor(alpha << 24 | rgb).setUv(0.5f, 0.5f);
        if (added) vc.setOverlay(OverlayTexture.NO_OVERLAY);
        vc.setLight(0xF000F0).setNormal(pose, 0, 1, 0);
    }

    /** Is the envelope switched on? Without it the stored power is only motes, as before. */
    private static boolean envelope() {
        ArenaConfig cfg = ClayArena.config();
        return cfg == null || cfg.auraEnvelope;
    }

    /** Marks the few that are to be seen from far away. */
    private static void giants() {
        List<FxNet.Glow> glows = new ArrayList<>();
        for (Aura a : AURAS.values()) glows.add(a.glow);
        java.util.Set<Integer> most = new java.util.HashSet<>(CrowdAura.pick(glows));
        for (Aura a : AURAS.values()) a.giant = most.contains(a.glow.entity());
    }

    private static void tick() {
        Minecraft mc = Minecraft.getInstance();
        ClientLevel level = mc.level;
        if (level == null) {
            AURAS.clear();
            LocalWind.clear();
            return;
        }
        if (mc.isPaused() || !level.tickRateManager().runsNormally()) return;
        ArenaConfig cfg = ClayArena.config();
        double amount = cfg == null ? 1 : Mth.clamp(cfg.auraFlare, 0, 3);
        if (level.getGameTime() % 5 == 0) giants();
        List<LocalWind.Updraft> up = new ArrayList<>();
        List<Aura> all = new ArrayList<>(AURAS.values()); // the fighters first, so a full crowd never thins theirs out
        all.sort(Comparator.comparingInt(a -> (a.glow.flags() & FxNet.FIGHTER) != 0 ? 0 : 1));
        // with many soldiers everybody's gets thinner by the same share, so more power still shows as more motes
        double need = 0;
        for (Aura a : all) need += (a.motes + (envelope() ? 2 * a.flare : 13 * a.flare + 7 * a.flare * a.flare)) * crowd(a) * amount;
        double share = amount * Math.min(1, MOST / Math.max(1, need));
        int budget = MOST * 3 / 2;
        for (Aura a : all) {
            Entity m = ArmyClient.entity(level, a.glow.entity());
            boolean gone = a.age++ > 12 || m == null || !m.isAlive();
            double motes = gone ? 0 : motes(a.glow.power()), flare = gone ? 0 : a.glow.building();
            a.motes += (motes - a.motes) * 0.25;
            a.tall += ((gone ? 0 : AuraShape.level(a.glow.power())) - a.tall) * 0.15;
            a.flare += (flare - a.flare) * (flare > a.flare ? 0.3 : 0.12);
            if (m == null || (gone && a.motes < 0.05 && a.tall < 0.03 && a.flare < 0.02)) {
                AURAS.remove(a.glow.entity());
                continue;
            }
            a.blow();
            if (amount <= 0) continue;
            double h = drawn(m);
            if (a.flare > 0.02) up.add(new LocalWind.Updraft(m.getX(), m.getY(), m.getZ(), h * 0.45, h * 2, h * (0.015 + 0.06 * a.flare)));
            if (budget > 0 && m.distanceToSqr(mc.gameRenderer.getMainCamera().getPosition()) < 64 * 64) {
                Vec3 mid = m.position();
                double low = m.isPassenger() ? AuraShape.SEAT : 0;
                double[] spot = a.glow.entity() < 0 ? ArmyClient.spot(a.glow.entity(), 1, mc.gameRenderer.getMainCamera().getPosition()) : null; // a figure's own place is its seat, not where it is drawn
                if (spot != null) {
                    mid = new Vec3(spot[0], spot[1], spot[2]);
                    low = spot[4] > 0 ? AuraShape.SEAT : 0;
                }
                budget -= flames(level, a, m, mid.add(0, low * h, 0), h * (1 - low), h, share);
            }
        }
        LocalWind.tick(up);
    }

    private static int flames(ClientLevel level, Aura a, Entity m, Vec3 mid, double body, double h, double amount) {
        ThreadLocalRandom r = ThreadLocalRandom.current();
        double crowd = crowd(a) * amount, f = a.flare;
        double far = Mth.clamp(Math.sqrt(m.distanceToSqr(Minecraft.getInstance().gameRenderer.getMainCamera().getPosition())) / 4, 1, 2.2); // small things vanish from far away
        double mx = (m.getX() - m.xo) * 0.8, mz = (m.getZ() - m.zo) * 0.8; // a running soldier drags its aura along
        int color = a.glow.color(), motes = a.motes < 0.05 ? 0 : some(a.motes * crowd);
        int shape = Math.min(SHAPES.length - 1, a.glow.flags() >> 16 & 0xF);
        boolean blow = f > 0.02, high = envelope();
        int flames = blow && !high ? some((1 + 12 * f) * crowd) : 0, lines = blow ? some((high ? 1.5 : 7) * f * f * crowd) : 0; // with the envelope the flare is its own state
        int held = high ? AuraShape.paint(color, AuraShape.color(a.tall), 0, 0) : color; // the level's colour, or the viewer's own
        double climb = high ? h * Math.min(0.12, 0.012 + 0.03 * AuraShape.rise(a.tall)) : h * 0.014; // the more power, the higher they get before they are gone
        for (int i = 0; i < motes; i++) { // the power it holds: calm motes streaming up in the envelope
            double[] at = skin(m, mid, h, 1 + 0.35 * r.nextDouble(), r);
            new FxParticle(level, SHAPES[shape], at[0], mid.y + body * 0.95 * r.nextDouble(), at[1],
                    mx, high ? climb * (0.7 + 0.6 * r.nextDouble()) : climb, mz, (float) (h * Math.sqrt(far) * 0.06) * SHAPE_SIZE[shape], 16 + r.nextInt(8), held, 0.95f, false).grow(0.5f).motion(0.99f, 0).add();
        }
        double rise = h * (0.03 + 0.11 * f);
        for (int i = 0; i < flames; i++) { // power coming in: blown up from under the feet
            double[] at = skin(m, mid, h, 0.95 + 0.25 * r.nextDouble(), r);
            float s = (float) (h * (0.08 + 0.06 * r.nextDouble()) * (0.8 + 0.7 * f));
            new FxParticle(level, "aura_flame", at[0], mid.y + s * 0.7 + r.nextDouble() * h * 0.12, at[1],
                    mx, rise * (0.6 + 0.7 * r.nextDouble()), mz, s, 8 + r.nextInt(8), color, 0.8f, false)
                    .grow(0.25f).flame(mid.x, mid.z, 0.05f).motion(0.985f, 0).add();
        }
        for (int i = 0; i < lines; i++) { // the wind itself
            double[] at = skin(m, mid, h, 1.05 + 0.3 * r.nextDouble(), r);
            new FxParticle(level, "streak", at[0], mid.y + r.nextDouble() * h * 0.4, at[1],
                    mx, rise * (1.6 + r.nextDouble()), mz, (float) (h * 0.009 * far), 6 + r.nextInt(6), color, 0.7f, false)
                    .streak((float) (9 + 10 * f)).motion(0.97f, 0).add();
        }
        return motes + flames + lines + sparks(level, a.glow, m, mid, body, h, crowd * (high ? 0.4 : 1), a.gust, mx, mz, far, r);
    }

    /** Wins, gifts and the Galaxy: sparks that leave the body itself and stream straight up, close together. */
    private static int sparks(ClientLevel level, FxNet.Glow glow, Entity m, Vec3 mid, double body, double h, double crowd, double gust, double mx, double mz, double far, ThreadLocalRandom r) {
        boolean gift = (glow.flags() & FxNet.GIFT) != 0, galaxy = (glow.flags() & FxNet.GALAXY) != 0;
        int all = 0;
        for (int kind = 0; kind < 3; kind++) {
            double rate = kind == 0 ? (glow.streak() > 0 ? 3 + 0.6 * Math.min(12, glow.streak()) : 0) : kind == 1 ? (gift ? 4 : 0) : galaxy ? 4 : 0;
            if (rate == 0) continue;
            int n = some(rate * crowd * (1 + gust));
            all += n;
            for (int i = 0; i < n; i++) {
                double[] at = skin(m, mid, h, 0.95 + 0.15 * r.nextDouble(), r);
                double up = h * (0.02 + 0.02 * r.nextDouble()) * (1 + gust);
                int rgb = kind == 0 ? mix(0x3BE81E, 0xD8FF5A, r.nextDouble()) : kind == 1 ? mix(0xFFB428, 0xFFF0A8, r.nextDouble()) : galaxy(glow, r);
                boolean flame = r.nextBoolean();
                new FxParticle(level, flame ? "aura_flame" : "spark", at[0], mid.y + body * 0.85 * r.nextDouble(), at[1],
                        mx, up, mz, (float) (h * (flame ? 0.065 + 0.04 * r.nextDouble() : Math.sqrt(far) * (0.024 + 0.019 * r.nextDouble()))), 12 + r.nextInt(10), rgb, flame ? 0.7f : 0.95f, false)
                        .grow(0.3f).flame(mid.x, mid.z, 0.02f).motion(0.99f, 0).add();
            }
        }
        return all;
    }

    /** Violet to cyan, half of them in the colour of the glass floor. */
    private static int galaxy(FxNet.Glow g, ThreadLocalRandom r) {
        int floor = (g.flags() >> 8 & 0xFF) - 1;
        if (floor >= 0 && floor < com.clayarena.GalaxyFloor.RGB.length && r.nextBoolean()) {
            float[] c = com.clayarena.GalaxyFloor.RGB[floor];
            return Mth.color(c[0], c[1], c[2]) & 0xFFFFFF;
        }
        return Mth.hsvToRgb(0.52f + 0.32f * r.nextFloat(), 0.7f, 1f) & 0xFFFFFF;
    }

    private static int some(double n) {
        int i = (int) n;
        return i + (ThreadLocalRandom.current().nextDouble() < n - i ? 1 : 0);
    }

    private static int mix(int a, int b, double t) {
        int o = 0;
        for (int s = 0; s <= 16; s += 8) o |= (int) Mth.lerp(t, a >> s & 255, b >> s & 255) << s;
        return o;
    }
}
