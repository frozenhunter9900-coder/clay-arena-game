package net.godwand.network;

import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record SilentGatePayload(int casterId, long startedAt, long phaseAt, int phase, double x, double y, double z, float yaw, long seed, int skyCircles, int barrageTicks, int[] shots, double[] hits, int featured) implements CustomPacketPayload {
    @Override public Type<? extends CustomPacketPayload> type() { throw new UnsupportedOperationException("stub"); }
}
