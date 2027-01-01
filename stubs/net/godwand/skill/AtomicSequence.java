package net.godwand.skill;

import net.minecraft.world.phys.Vec3;

public final class AtomicSequence {
    private static RuntimeException stub() { return new UnsupportedOperationException("stub"); }
    public record Shot(Vec3 offset, Vec3 focus, float fov) {}
    public static float beamRadius(double t) { throw stub(); }
    public static Shot shot(double age, float yaw) { throw stub(); }
}
