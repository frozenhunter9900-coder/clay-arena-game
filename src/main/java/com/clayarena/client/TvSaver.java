package com.clayarena.client;

import com.clayarena.ClayArena;
import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/**
 * A TV's live picture is the whole world drawn once more. It costs less without looking worse, and nothing at all while no TV is
 * in view. The parts, each to be switched off with its
 * name in tvSaverOff: view, clouds, sort, words, share, sky.
 */
public final class TvSaver {
    private TvSaver() {}

    public static boolean on(String part) {
        var cfg = ClayArena.config();
        return cfg != null && cfg.tvSaver && (cfg.tvSaverOff == null || !cfg.tvSaverOff.contains(part));
    }

    /** What the streamer's view is about to do: degrees and blocks a tick. */
    private static double turn, step;
    private static float yaw, pitch;
    private static Vec3 at = Vec3.ZERO;

    static void tick(Minecraft mc) {
        if (mc.player == null) return;
        var cam = mc.gameRenderer.getMainCamera();
        turn = Math.max(Math.abs(Mth.wrapDegrees(cam.getYRot() - yaw)), Math.abs(cam.getXRot() - pitch));
        step = Math.min(3, cam.getPosition().distanceTo(at));
        yaw = cam.getYRot();
        pitch = cam.getXRot();
        at = cam.getPosition();
    }

    /**
     * Nobody can see this TV: its picture keeps the last frame. Vista asks for a box half as wide as the TV is far away, so a TV
     * well outside the view still cost its full price. This one is the TV itself and a little around it, more while the view turns
     * or moves (as far as it gets in three ticks), so the picture is running before the TV comes in.
     */
    public static boolean unseen(AABB tv, Frustum view) {
        Vec3 cam = Minecraft.getInstance().gameRenderer.getMainCamera().getPosition();
        double away = tv.getCenter().distanceTo(cam);
        double around = 0.5 + 3 * step + away * Math.min(0.5, 0.03 + Math.tan(Math.toRadians(Math.min(25, 3 * turn))));
        if (!view.isVisible(tv.inflate(around))) return true;
        double tall = Math.max(tv.getYsize(), Math.max(tv.getXsize(), tv.getZsize())) / Math.max(1, away);
        return tall * RenderSystem.getProjectionMatrix().m11() / 2 * Minecraft.getInstance().getWindow().getHeight() < 24; // a dot
    }

    /** What stands on a TV (clock, names, leaderboard) is only drawn when its front is in view. */
    static boolean wordsSeen(Vec3 center, net.minecraft.core.Direction facing, double width, double height, Vec3 cam, Frustum view) {
        if (!on("words")) return true;
        if ((cam.x - center.x) * facing.getStepX() + (cam.z - center.z) * facing.getStepZ() <= 0) return false;
        boolean x = facing.getAxis() == net.minecraft.core.Direction.Axis.X;
        return view.isVisible(AABB.ofSize(center, (x ? 0 : width) + 1, height + 1, (x ? width : 0) + 1));
    }

    private static final java.util.regex.Pattern SIZE = java.util.regex.Pattern.compile("^(live_feed_.*_)(\\d+)x(\\d+)$");
    private static final java.util.Map<net.minecraft.resources.ResourceLocation, net.minecraft.resources.ResourceLocation> SHARED = new java.util.HashMap<>();

    /** The name of a TV's picture ("live_feed_<camera>_<width>x<height>") with the size it is really drawn in: equal ones are one. */
    public static net.minecraft.resources.ResourceLocation shared(net.minecraft.resources.ResourceLocation own) {
        if (!on("share")) return own;
        if (SHARED.size() > 500) SHARED.clear();
        return SHARED.computeIfAbsent(own, id -> {
            var m = SIZE.matcher(id.getPath());
            if (!m.matches()) return id;
            int[] s = size(Integer.parseInt(m.group(2)), Integer.parseInt(m.group(3)));
            return id.withPath(m.group(1) + s[0] + "x" + s[1]);
        });
    }

    /** All TVs of about the same shape, whatever their size, have the picture of a 7 block TV (108 = 16 * 7 - 4). */
    private static int[] size(int w, int h) {
        double k = 108.0 / Math.max(1, Math.max(w, h));
        int a = Math.max(4, (int) Math.round(w * k)), b = Math.max(4, (int) Math.round(h * k));
        return Math.abs(a - b) <= 5 ? new int[]{108, 108} : new int[]{a, b};
    }

    public static int side(net.minecraft.resources.ResourceLocation own, boolean width, int side) {
        var m = on("share") ? SIZE.matcher(own.getPath()) : null;
        return m == null || !m.matches() ? Math.min(side, 108) : size(Integer.parseInt(m.group(2)), Integer.parseInt(m.group(3)))[width ? 0 : 1];
    }

    /** The TV's camera looks so far down that no sky can be in its picture. */
    public static boolean noSky(net.minecraft.client.Camera camera, org.joml.Matrix4f projection) {
        return GodTv.drawing() && on("sky") && camera.getXRot() - Math.toDegrees(Math.atan(1 / projection.m11())) > 1;
    }
}
