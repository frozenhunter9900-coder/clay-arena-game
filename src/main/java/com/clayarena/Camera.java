package com.clayarena;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.level.GameType;
import net.minecraft.world.phys.Vec3;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Lightweight stream camera on top of vanilla spectator mode (The Curator has no reusable camera).
 *   orbit    - slow circle around the fight, always looking at the fighters
 *   overhead - high view straight down onto the arena
 *   red/blue - spectate a fighter's own eyes (vanilla spectate)
 *   close    - low, tight orbit for finishing moments
 *   free     - give control back (fly with normal spectator controls)
 */
public final class Camera {
    public enum Mode { FREE, ORBIT, CLOSE }

    private static final Map<UUID, Mode> MODES = new HashMap<>();
    private static float angle;

    private Camera() {}

    public static String set(ServerPlayer p, String mode, Match m) {
        if (p.gameMode.getGameModeForPlayer() != GameType.SPECTATOR) p.setGameMode(GameType.SPECTATOR);
        p.setCamera(p);
        MODES.remove(p.getUUID());
        Vec3 c = m.center();
        switch (mode) {
            case "orbit" -> MODES.put(p.getUUID(), Mode.ORBIT);
            case "close" -> MODES.put(p.getUUID(), Mode.CLOSE);
            case "overhead" -> {
                if (c == null) return "No arena yet";
                p.teleportTo(m.level(), c.x, c.y + m.radius() * 1.6 + 3, c.z, p.getYRot(), 89f);
            }
            case "red", "blue" -> {
                if (m.duel == null || m.duel.f.length < 2) return "No fighters yet";
                Mob f = m.duel.f[mode.equals("red") ? 0 : 1].mob;
                p.teleportTo(m.level(), f.getX(), f.getY() + 1, f.getZ(), p.getYRot(), p.getXRot());
                p.setCamera(f);
            }
            case "free" -> { }
            default -> { return "Modes: orbit, close, overhead, red, blue, free"; }
        }
        return "Camera: " + mode;
    }

    public static void tick(Match m) {
        if (MODES.isEmpty()) return;
        Vec3 c = m.center();
        if (c == null) return;
        angle += 0.35f;
        for (ServerPlayer p : m.level().getServer().getPlayerList().getPlayers()) {
            Mode mode = MODES.get(p.getUUID());
            if (mode == null) continue;
            Vec3 focus = c.add(0, 0.3, 0);
            if (m.duel != null && !m.big() && m.duel.bodiesValid()) {
                focus = m.duel.f[0].mob.position().add(m.duel.f[1].mob.position()).scale(0.5).add(0, 0.3, 0);
            }
            double dist = mode == Mode.CLOSE ? 1.6 : m.radius() * 0.9 + 2;
            double h = mode == Mode.CLOSE ? 0.6 : m.radius() * 0.45 + 1;
            double a = Math.toRadians(angle * (mode == Mode.CLOSE ? 1.5 : 1));
            Vec3 pos = new Vec3(focus.x + Math.cos(a) * dist, focus.y + h, focus.z + Math.sin(a) * dist);
            Vec3 d = focus.subtract(pos);
            float yaw = (float) (Mth.atan2(d.z, d.x) * Mth.RAD_TO_DEG) - 90f;
            float pitch = (float) -(Mth.atan2(d.y, Math.sqrt(d.x * d.x + d.z * d.z)) * Mth.RAD_TO_DEG);
            p.teleportTo(m.level(), pos.x, pos.y, pos.z, yaw, pitch);
        }
    }

    public static void forget(UUID id) { MODES.remove(id); }
}
