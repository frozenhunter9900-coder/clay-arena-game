package com.clayarena.client;

import com.clayarena.ClayArena;
import com.mojang.blaze3d.pipeline.RenderTarget;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import net.neoforged.neoforge.common.NeoForge;
import org.joml.Matrix4f;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * A God Wand spell on the arena's TVs: Vista leaves other mods' effects out of its pictures, so while a spell or the shield is to
 * be seen they are let in, and the glowing volumes of the two big spells are painted over the TV's picture as over the screen.
 */
public final class GodTv {
    private GodTv() {}

    private static final String[] STATE = {"chain", "width", "height", "downsample", "pending"};
    private static final Field[] FIELDS = new Field[STATE.length];
    /** The mod keeps one set of buffers, for the screen: each TV picture gets its own. */
    private static final Map<RenderTarget, Object[]> OWN = new LinkedHashMap<>();
    private static Method capture, render;
    private static Field failed;
    private static boolean broken;
    private static RenderTarget target;
    private static Camera camera;
    private static Matrix4f view, projection;
    private static float delta;
    /** The same for every TV picture, spell or not (CrowdTvMixin). */
    private static Matrix4f tvView, tvProjection;

    static void init() {
        NeoForge.EVENT_BUS.addListener(GodTv::onStage);
        NeoForge.EVENT_BUS.addListener((ClientTickEvent.Post e) -> { if (Minecraft.getInstance().level == null) close(); });
    }

    /** TV pictures show it. */
    public static boolean on() { return GodWandFx.active() || GodBarrier.lit(); }

    /** A TV's picture is being drawn right now. */
    public static boolean drawing() { return target != null; }

    public static Vec3 eye(Vec3 main) { return camera == null ? main : camera.getPosition(); }

    public static int width(int screen) { return target == null ? screen : target.width; }

    public static int height(int screen) { return target == null ? screen : target.height; }

    public static void begin(RenderTarget to, Camera from) {
        target = to;
        camera = from;
        view = projection = tvView = tvProjection = null;
    }

    public static void matrices(Matrix4f v, Matrix4f p) {
        tvView = new Matrix4f(v);
        tvProjection = new Matrix4f(p);
    }

    private static void onStage(RenderLevelStageEvent e) {
        if (target == null || e.getStage() != RenderLevelStageEvent.Stage.AFTER_TRANSLUCENT_BLOCKS) return;
        view = new Matrix4f(e.getModelViewMatrix());
        projection = new Matrix4f(e.getProjectionMatrix());
        delta = e.getPartialTick().getGameTimeDeltaPartialTick(false);
    }

    /** The TV's picture is drawn: the glow goes on top. */
    public static void end() {
        try {
            if (target != null && view != null && !broken && GodWandFx.active()) {
                if (GodWandFx.is(6)) nova();
                else paint();
            }
        } catch (ReflectiveOperationException | RuntimeException x) {
            broken = true;
            ClayArena.LOGGER.warn("Clay Arena: no God Wand glow on the TVs", x);
        } finally {
            if (target != null && tvView != null) ImpactFx.tv(target, camera.getPosition(), tvView, tvProjection);
            target = null;
            camera = null;
        }
    }

    private static void paint() throws ReflectiveOperationException {
        if (render == null) {
            Class<?> c = Class.forName("net.godwand.client.AtomicPostFx");
            for (int i = 0; i < STATE.length; i++) (FIELDS[i] = c.getDeclaredField(STATE[i])).setAccessible(true);
            (failed = c.getDeclaredField("failed")).setAccessible(true);
            for (Method m : c.getDeclaredMethods()) if (m.getName().equals("capture")) (capture = m).setAccessible(true);
            (render = c.getDeclaredMethod("renderAfterWorld")).setAccessible(true);
        }
        if (failed.getBoolean(null)) return;
        Object[] screen = get(), own = OWN.computeIfAbsent(target, t -> new Object[]{null, 0, 0, 0, null});
        set(own);
        try {
            capture.invoke(null, view, projection, delta);
            render.invoke(null);
            if (failed.getBoolean(null)) { // the screen's own must go on
                failed.setBoolean(null, false);
                broken = true;
            }
        } finally {
            OWN.put(target, get());
            set(screen);
        }
        if (OWN.size() > 6) drop(OWN.keySet().iterator().next());
    }

    private static final String[] NOVA = {"novaProcessor", "postProcessor", "lastWidth", "lastHeight", "pendingFrame"};
    private static final Field[] NOVA_FIELDS = new Field[NOVA.length];
    private static final Map<RenderTarget, Object[]> NOVA_OWN = new LinkedHashMap<>();

    /** The Supernova is painted by another part of the mod, in the same way. */
    private static void nova() throws ReflectiveOperationException {
        Class<?> c = Class.forName("net.godwand.client.GodWandPostFxManager");
        if (NOVA_FIELDS[0] == null) for (int i = NOVA.length - 1; i >= 0; i--) (NOVA_FIELDS[i] = c.getDeclaredField(NOVA[i])).setAccessible(true);
        Object[] screen = new Object[NOVA.length], own = NOVA_OWN.computeIfAbsent(target, t -> new Object[]{null, null, -1, -1, null});
        for (int i = 0; i < screen.length; i++) {
            screen[i] = NOVA_FIELDS[i].get(null);
            NOVA_FIELDS[i].set(null, own[i]);
        }
        try {
            c.getMethod("onWorldRender", Matrix4f.class, Matrix4f.class, float.class).invoke(null, view, projection, delta);
            c.getMethod("renderAfterWorld").invoke(null);
        } finally {
            for (int i = 0; i < screen.length; i++) {
                own[i] = NOVA_FIELDS[i].get(null);
                NOVA_FIELDS[i].set(null, screen[i]);
            }
        }
        if (NOVA_OWN.size() > 6) dropNova(NOVA_OWN.keySet().iterator().next());
    }

    private static void dropNova(RenderTarget t) { for (Object o : NOVA_OWN.remove(t)) if (o instanceof net.minecraft.client.renderer.PostChain c) c.close(); }

    private static Object[] get() throws IllegalAccessException {
        Object[] v = new Object[FIELDS.length];
        for (int i = 0; i < v.length; i++) v[i] = FIELDS[i].get(null);
        return v;
    }

    private static void set(Object[] v) throws IllegalAccessException {
        for (int i = 0; i < v.length; i++) FIELDS[i].set(null, v[i]);
    }

    private static void drop(RenderTarget t) {
        if (OWN.remove(t)[0] instanceof net.minecraft.client.renderer.PostChain c) c.close();
    }

    private static void close() { 
        while (!OWN.isEmpty()) drop(OWN.keySet().iterator().next());
        while (!NOVA_OWN.isEmpty()) dropNova(NOVA_OWN.keySet().iterator().next());
    }
}
