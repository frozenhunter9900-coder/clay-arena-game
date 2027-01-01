package com.clayarena;

import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;

/** Where a soldier in somebody's hand is: the same sum on the server and on the holder's screen. */
public final class HandSpot {
    private HandSpot() {}

    /** In front of the eyes, a little low. */
    public static Vec3 of(Player p, float height) { return p.getEyePosition().add(p.getLookAngle().scale(1.1)).add(0, -height * 0.5 - 0.12, 0); }
}
