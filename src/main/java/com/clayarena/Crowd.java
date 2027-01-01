package com.clayarena;

import net.minecraft.server.MinecraftServer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.scores.PlayerTeam;
import net.minecraft.world.scores.Scoreboard;

/**
 * Name tags and see-through stands are drawn on the client now (names on hover, the stands at 25% unless hovered).
 * This only removes the teams older versions made, so worlds that had them go back to normal.
 */
public final class Crowd {
    private static final String[] OLD_TEAMS = {"clayarena_crowd", "clayarena_fight"};
    private static boolean cleaned;

    private Crowd() {}

    public static void audience(Mob m) {
        m.setInvisible(false);
    }

    public static void fighter(Mob m) { }

    public static void forget(Entity e) { }

    public static void tick(MinecraftServer server, Match m) {
        if (cleaned) return;
        cleaned = true;
        Scoreboard sb = server.getScoreboard();
        for (String name : OLD_TEAMS) {
            PlayerTeam t = sb.getPlayerTeam(name);
            if (t != null) sb.removePlayerTeam(t);
        }
    }
}
