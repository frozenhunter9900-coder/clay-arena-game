package com.clayarena;

import net.minecraft.ChatFormatting;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * "/arena showcase" (after the pose gallery of the YOMIM martial arts mod): still soldiers in a row in
 * front of you, each showing one aura over and over, and a pair with an impact frame every few seconds. No match and
 * no arena needed; the same command takes them away. "/arena showcase impact" shows only the pair.
 */
final class Showcase {
    private static final int EVERY = 100;

    private final Match match;
    final Map<Viewers.Viewer, Mob> row = new LinkedHashMap<>();
    private Mob hitter, victim;
    private long ticks;
    private int hits;

    Showcase(Match match) { this.match = match; }

    /** The two of the impact frame: they count as fighters, so spells cast at them are drawn as in a match. */
    List<Mob> pair() { return victim == null ? List.of() : List.of(hitter, victim); }

    boolean running() { return !row.isEmpty() || victim != null; }

    String toggle(ServerPlayer p, boolean impactOnly) {
        if (running()) {
            stop();
            return "Showcase off";
        }
        double a = Math.toRadians(p.getYRot());
        Vec3 ahead = new Vec3(-Math.sin(a), 0, Math.cos(a)), right = new Vec3(-ahead.z, 0, ahead.x), mid = p.position().add(ahead.scale(3));
        float back = p.getYRot() + 180;
        if (!impactOnly) {
            Object[][] looks = {{"no power", 0}, {"100", 100}, {"1,000", 1000}, {"10,000", 10_000}, {"a few likes", 100}, {"many likes", 1000},
                    {"own colour", 10_000}, {"gift", 0}, {"Galaxy", 0}, {"5 wins", 0}};
            for (int i = 0; i < looks.length; i++) {
                Viewers.Viewer v = new Viewers.Viewer("showcase:" + i, (String) looks[i][0], "white_terracotta");
                v.strength = (Integer) looks[i][1];
                if (i == 6) v.auraColor = 0x3C8CFF;
                if (i == 7) {
                    v.giftGlowUntil = Long.MAX_VALUE;
                    v.giftGlowCoins = 500;
                }
                v.galaxyAura = i == 8;
                v.streak = i == 9 ? 5 : 0;
                row.put(v, still(p, mid.add(right.scale((i - 4.5) * 0.7 + (i < 5 ? -0.5 : 0.5))), back, v.name, ChatFormatting.WHITE));
            }
            mid = mid.add(ahead.scale(-1));
        }
        hitter = still(p, mid.add(right.scale(-0.2)), (float) (p.getYRot() - 90), "", ChatFormatting.RED);
        victim = still(p, mid.add(right.scale(0.2)), (float) (p.getYRot() + 90), "", ChatFormatting.BLUE);
        ticks = 0;
        return "Showcase on: the same command takes it away";
    }

    /** "/arena showcase dances": every "!dance" side by side, with its number and name; the same command takes them away. */
    String dances(ServerPlayer p) {
        if (running()) {
            stop();
            return "Showcase off";
        }
        double a = Math.toRadians(p.getYRot());
        Vec3 ahead = new Vec3(-Math.sin(a), 0, Math.cos(a)), right = new Vec3(-ahead.z, 0, ahead.x), mid = p.position().add(ahead.scale(2.6));
        String[] looks = {"red_concrete", "light_blue_concrete", "yellow_concrete", "lime_concrete", "purple_concrete", "orange_concrete", "white_concrete", "pink_concrete", "gold_block", "diamond_block"};
        for (int i = 0; i < DanceMoves.NAMES.length; i++) {
            Viewers.Viewer v = new Viewers.Viewer("showcase:dance" + i, (i + 1) + " " + DanceMoves.NAMES[i], looks[i % looks.length]);
            Mob m = still(p, mid.add(right.scale((i - (DanceMoves.NAMES.length - 1) / 2.0) * 0.85)), p.getYRot() + 180, v.name, ChatFormatting.WHITE);
            Soldiers.setMaterial(m, v.material);
            row.put(v, m);
            Dances.start(m, i, 72000, () -> true);
        }
        return "Dances on: the same command takes them away";
    }

    private Mob still(ServerPlayer p, Vec3 at, float yaw, String name, ChatFormatting color) {
        Mob m = Soldiers.spawn(p.serverLevel(), at, yaw, "white_terracotta", match.config(), name, color, null);
        m.setNoAi(true);
        m.setCustomNameVisible(!name.isEmpty());
        return m;
    }

    void tick() {
        if (victim == null) return;
        if (ticks % 10 == 0) for (Viewers.Viewer v : row.keySet()) { // likes keep coming in for two of them
            if (v.name.equals("a few likes")) v.building(1, victim.getServer().getTickCount());
            if (v.name.equals("many likes")) v.building(15, victim.getServer().getTickCount());
        }
        if (ticks % 50 == 20) { // everyone swings: gift, Galaxy and win auras surge
            for (Mob m : row.values()) {
                FxNet.surge(m, 10, 4, 1);
                ClayArena.later(8, () -> Soldiers.playAttack(m, m, "sword_attack"));
            }
        }
        if (++ticks % EVERY != EVERY / 2 || !match.config().impactFrames) return;
        if (victim.isRemoved() || hitter.isRemoved()) {
            stop();
            return;
        }
        Soldiers.playAttack(hitter, victim, "sword_attack");
        Duel.Part[] parts = {Duel.Part.HEAD, Duel.Part.RIGHT_ARM, Duel.Part.TORSO, Duel.Part.LEFT_LEG, Duel.Part.HEAD};
        int n = hits++ % parts.length; // each part in turn, then a killing blow
        boolean shatter = match.config().shatter;
        FxNet.impact(victim, victim.position().add(0, victim.getBbHeight() * 0.6, 0),
                victim.position().subtract(hitter.position()).multiply(1, 0, 1).normalize(), match.config().impactDamage,
                shatter ? parts[n].ordinal() : -1, shatter && n == parts.length - 1);
        match.showcaseSlowMo();
    }

    void stop() {
        List<Mob> all = new ArrayList<>(row.values());
        all.add(hitter);
        all.add(victim);
        for (Mob m : all) if (m != null) m.discard();
        row.clear();
        hitter = victim = null;
    }
}
