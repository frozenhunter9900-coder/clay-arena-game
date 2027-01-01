package net.godwand.network;

import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record SwordRainPayload(int casterId, long startedAt, long phaseAt, int phase, double x, double y, double z, float yaw, long seed, int skySwords, double radius, double fx, double fy, double fz, int featured, int[] hitIds, double[] hits) implements CustomPacketPayload {
    @Override public Type<? extends CustomPacketPayload> type() { throw new UnsupportedOperationException("stub"); }
}
