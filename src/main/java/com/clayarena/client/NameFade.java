package com.clayarena.client;

import com.clayarena.ArenaConfig;
import com.clayarena.ClayArena;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;

import java.util.HashMap;
import java.util.Map;

/**
 * Every arena: whoever the streamer looks at has a full name; the others' names get fainter the further they are from there and
 * from the streamer, and fainter still from above the ring. TVs have their own view: names stay full on them.
 */
final class NameFade {
    private NameFade() {}

    /** Per soldier: how much of the name is there, last tick and now. */
    private static final Map<Integer, float[]> SEEN = new HashMap<>();
    private static Vec3 eye;
    private static boolean on;

    static void tick(Minecraft mc) {
        ArenaConfig cfg = ClayArena.config();
        on = cfg != null && mc.level != null && mc.player != null;
        if (!on) {
            SEEN.clear();
            return;
        }
        eye = mc.gameRenderer.getMainCamera().getPosition();
        Vec3 look = new Vec3(mc.gameRenderer.getMainCamera().getLookVector());
        int[] ring = cfg.ring(); // the one the streamer is at
        if (cfg.rvbCenter != null && (ring == null || Math.abs(eye.x - cfg.rvbCenter[0]) < Math.abs(eye.x - ring[0]))) ring = cfg.rvbCenter;
        if (cfg.extractionArenaBuilt > 0 && cfg.extractionCenter != null && (ring == null || Math.abs(eye.x - cfg.extractionCenter[0]) < Math.abs(eye.x - ring[0]))) ring = cfg.extractionCenter;
        double up = ring == null ? 0 : ramp(eye.y - ring[1], 9, 15);
        // the one in the middle of the view
        int best = -1;
        double least = 1;
        Map<Integer, double[]> all = new HashMap<>();
        for (Entity e : mc.level.entitiesForRendering()) {
            if (!ClayArenaClient.isSoldier(e)) continue;
            Vec3 to = e.position().add(0, e.getBbHeight() * 0.6, 0).subtract(eye);
            double dist = to.length();
            if (dist > 80) continue;
            double angle = dist < 0.05 ? 0 : Math.toDegrees(Math.acos(Math.max(-1, Math.min(1, to.scale(1 / dist).dot(look)))));
            double room = 2.5 + Math.toDegrees(Math.atan2(e.getBbHeight() * 0.7, dist));
            all.put(e.getId(), new double[]{dist, angle});
            if (angle / room < least) {
                least = angle / room;
                best = e.getId();
            }
        }
        double floor = cfg.nameFadeFar + (cfg.nameFadeAbove - cfg.nameFadeFar) * up;
        for (var e : all.entrySet()) {
            double dist = e.getValue()[0], angle = e.getValue()[1];
            double faint = Math.max(up, Math.max(ramp(dist, 2, cfg.nameFadeBlocks), ramp(angle, 4, cfg.nameFadeDegrees)));
            float want = (float) (e.getKey() == best ? 1 : 1 + (floor - 1) * faint);
            float[] a = SEEN.computeIfAbsent(e.getKey(), k -> new float[]{want, want});
            a[0] = a[1];
            a[1] += (want - a[1]) * 0.3f;
        }
        SEEN.keySet().retainAll(all.keySet());
    }

    private static double ramp(double x, double from, double to) { return Math.max(0, Math.min(1, (x - from) / Math.max(0.01, to - from))); }

    /** 0 to 1. */
    static float of(Entity e, float pt) {
        float[] a = on ? SEEN.get(e.getId()) : null;
        if (a == null) return 1;
        var cam = Minecraft.getInstance().getEntityRenderDispatcher().camera;
        if (cam == null || cam.getPosition().distanceToSqr(eye) > 36) return 1; // a TV's picture
        return Math.max(0, Math.min(1, a[0] + (a[1] - a[0]) * pt));
    }
}
