package com.clayarena;

import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** The shape of some magic right now, in the arena. */
interface Touch {
    /** Does it touch this hitbox? */
    boolean on(AABB box);

    static double nearest(AABB b, Vec3 mid) {
        return Math.hypot(Math.max(0, Math.max(b.minX - mid.x, mid.x - b.maxX)), Math.max(0, Math.max(b.minZ - mid.z, mid.z - b.maxZ)));
    }

    static double furthest(AABB b, Vec3 mid) {
        return Math.hypot(Math.max(Math.abs(b.minX - mid.x), Math.abs(b.maxX - mid.x)), Math.max(Math.abs(b.minZ - mid.z), Math.abs(b.maxZ - mid.z)));
    }

    static Touch ball(Vec3 mid, double r) { return b -> b.distanceToSqr(mid) <= r * r; }

    /** From the ground here up into the sky. */
    static Touch pillar(Vec3 foot, double r) { return b -> r > 0 && nearest(b, foot) <= r && b.maxY > foot.y - 6; }

    /** A wave that has run from this far to this far since the last tick, so high above the ground: a jump gets over a low one. */
    static Touch wave(Vec3 foot, double before, double now, double high) {
        return b -> nearest(b, foot) <= now && furthest(b, foot) >= before && b.minY <= foot.y + high && b.maxY > foot.y - 6;
    }

    /** A blade or a beam from here to there, half this wide. */
    static Touch blade(Vec3 a, Vec3 z, double half) {
        return b -> {
            AABB fat = b.inflate(half);
            return fat.contains(a) || fat.contains(z) || fat.clip(a, z).isPresent();
        };
    }
}
