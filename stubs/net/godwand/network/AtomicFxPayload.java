package net.godwand.network;

import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record AtomicFxPayload(int casterId, long startedAt, double x, double y, double z, int phase, long releasedAt) implements CustomPacketPayload {
    @Override public Type<? extends CustomPacketPayload> type() { throw new UnsupportedOperationException("stub"); }
}
