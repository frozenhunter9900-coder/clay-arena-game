package com.clayarena;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/**
 * How the arena's TVs film a God Wand spell: cinematic angles like the mod's own, at the soldier's size and on the
 * soldier of whoever sent the gift. Only the TVs' broadcast: no player's own view ever moves.
 */
final class GodCam {
    private GodCam() {}

    /** A camera here looking there. scene: another number is a cut. */
    record Shot(Vec3 at, Vec3 look, double fov, int scene) {}

    /** What the spell is doing, in arena blocks; k = its scale, age in ticks. */
    record Scene(ServerLevel level, net.minecraft.world.entity.Mob caster, double k, Vec3 mid, double wall) {}

    private static double ease(double t, double from, double to) {
        double x = Mth.clamp((t - from) / (to - from), 0, 1);
        return x * x * (3 - 2 * x);
    }

    /** Around the caster: 0 degrees = in front of it. Distances in a player's size. */
    private static Shot portrait(Scene s, double degrees, double far, double high, double lookAt, double fov, int scene) {
        Vec3 feet = s.caster.position(), ahead = Vec3.directionFromRotation(0, s.caster.getYRot() + (float) degrees);
        double h = s.caster.getBbHeight() / 1.8;
        return new Shot(feet.add(ahead.scale(far * h)).add(0, high * h, 0), feet.add(0, lookAt * h, 0), fov, scene);
    }

    private static Shot chase(Scene s, Vec3 head, Vec3 dir, double back, double side, double up, int scene) {
        Vec3 right = dir.cross(new Vec3(0, 1, 0));
        return new Shot(head.subtract(dir.scale(back * s.k)).add(right.scale(side * s.k)).add(0, up * s.k, 0), head.add(dir.scale(6 * s.k)), 74, scene);
    }

    /** Hollow Purple: round the caster while the two orbs meet, then behind the shot; every bounce is a cut. */
    static Shot purple(Scene s, int age, int charge, Vec3 orb, Vec3 dir, int bounces, boolean over) {
        if (over) return portrait(s, 24, 4, 1.5, 1.2, 50, 99);
        if (orb == null) {
            double t = ease(age, 0, charge);
            return portrait(s, 62 - 50 * t, 6.5 - 2 * t, 1.1 + 0.5 * t, 1.4, 62, 0);
        }
        return chase(s, orb, dir, 15, 4, 5, 1 + bounces);
    }

    /** Fuga: the face, the clap, over the shoulder along the arrow, behind it in flight, then the pillar of fire and last the shooter in front of it. */
    static Shot fuga(Scene s, int age, int draw, Vec3 from, Vec3 spot, int flown, int flight, int landed) {
        if (landed < 0 && flown < 0) {
            if (age < 44) return portrait(s, 18 - 10 * ease(age, 0, 44), 2.3 - 0.4 * ease(age, 0, 44), 1.7, 1.5, 46, 0);
            if (age < 96) return portrait(s, -34 + 20 * ease(age, 44, 96), 3.1, 1.35, 1.25, 54, 1);
            if (age < 146) return portrait(s, 42 + 26 * ease(age, 96, 146), 4.6, 1.9, 1.3, 60, 2);
            double t = ease(age, 146, draw), h = s.caster.getBbHeight() / 1.8;
            Shot a = portrait(s, 110 + 50 * t, 4.2 - 0.6 * t, 2.1 + 0.4 * t, 1.5, 62, 3);
            return new Shot(a.at, a.look.lerp(spot.add(0, 2 * h, 0), 0.7 * t), a.fov, a.scene);
        }
        Vec3 way = spot.subtract(from), flat = way.multiply(1, 0, 1);
        flat = flat.lengthSqr() < 1e-6 ? new Vec3(1, 0, 0) : flat.normalize();
        if (landed < 0) return chase(s, from.add(way.scale(Mth.clamp(flown / (double) Math.max(1, flight), 0, 1))), way.lengthSqr() < 1e-6 ? flat : way.normalize(), 44, 10, 14, 4);
        Vec3 away = flat.scale(-1), across = away.cross(new Vec3(0, 1, 0));
        if (landed < 80) return new Shot(spot.add(away.scale((78 + 22 * ease(landed, 0, 76)) * s.k)).add(across.scale(4 * s.k)).add(0, 3 * s.k, 0), spot.add(0, (60 - 45 * ease(landed, 0, 76)) * s.k, 0), 80, 5);
        if (landed < 170) return new Shot(spot.add(away.scale((118 + 25 * ease(landed, 80, 170)) * s.k)).add(across.scale(6 * s.k)).add(0, 6 * s.k, 0), spot.add(0, (80 - 30 * ease(landed, 80, 170)) * s.k, 0), 92, 6);
        if (landed < 235 && ClayArena.config().godOutsideShot) return outside(s, OUTSIDE);
        if (landed < 235) {
            double a = 0.6 + 1.2 * ease(landed, 170, 235);
            return new Shot(spot.add(away.scale(Math.cos(a) * 120 * s.k)).add(across.scale(Math.sin(a) * 120 * s.k)).add(0, 80 * s.k, 0), spot.add(0, 30 * s.k, 0), 80, 7);
        }
        return portrait(s, 20 - 14 * ease(landed, 235, 305), 3.4, 1.2, 1.3, 58, 8); // the one who bought it, the fire going out
    }

    /** I am Atomic: the mod's own list of angles (it is plain numbers a server may ask for), and a last look at the caster. */
    static Shot atomic(Scene s, double age, float yaw, Vec3 at) {
        if (age >= 734) return portrait(s, 22 - 14 * ease(age, 734, 834), 3.6, 1.2, 1.3, 56, 99);
        if (age >= 614 && ClayArena.config().godOutsideShot) return outside(s, OUTSIDE);
        double[] o = GodWandImpl.atomicShot(age, yaw);
        int scene = 0;
        for (int cut : new int[]{40, 115, 205, 285, 414, 466, 614}) if (age >= cut) scene++;
        return new Shot(at.add(o[0] * s.k, o[1] * s.k, o[2] * s.k), at.add(o[3] * s.k, o[4] * s.k, o[5] * s.k), Math.min(100, o[6]), scene);
    }

    /** The caster's face, slowly closer: x from 0 to 1. */
    static Shot face(Scene s, double x, int scene) { return portrait(s, 24 - 14 * ease(x, 0, 1), 3.6 - 0.8 * ease(x, 0, 1), 1.4, 1.3, 56, scene); }

    private static final int OUTSIDE = 50;

    /** The whole arena from outside, over a corner between two TVs: the camera stands still. It takes the place of the last wide shot, after the blast has hit. */
    static Shot outside(Scene s, int scene) {
        double far = s.wall > 15 ? 62 : 24, high = s.wall > 15 ? 68 : 23;
        return new Shot(s.mid.add(-far, high, -far), s.mid.add(0, s.wall > 15 ? 8 : 3, 0), 56, scene);
    }

    /** Out of walls, trees and the ground: closer to what it looks at instead. */
    static Shot clear(Scene s, Shot v) {
        if (v.at.subtract(s.mid).horizontalDistance() > s.wall * 2.5 && v.at.y > s.mid.y + 20) return v; // the one from outside looks in over the rim
        Vec3 out = v.at.subtract(s.mid).multiply(1, 0, 1), at = v.at;
        if (out.length() > s.wall - 0.5 && at.y < s.mid.y + 9) { // low shots stay in front of the stands
            Vec3 in = out.normalize().scale(s.wall - 0.5);
            at = new Vec3(s.mid.x + in.x, at.y, s.mid.z + in.z);
        }
        BlockPos p = BlockPos.containing(v.look);
        if (!s.level.getBlockState(p).getCollisionShape(s.level, p).isEmpty()) return new Shot(at, v.look, v.fov, v.scene);
        var hit = s.level.clip(new ClipContext(v.look, at, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, s.caster));
        if (hit.getType() != HitResult.Type.MISS) {
            Vec3 back = v.look.subtract(hit.getLocation());
            if (back.length() > 0.4) at = hit.getLocation().add(back.normalize().scale(0.15));
        }
        return new Shot(at, v.look, v.fov, v.scene);
    }
}
