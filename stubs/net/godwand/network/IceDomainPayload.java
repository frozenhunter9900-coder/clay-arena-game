package net.godwand.network;

import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record IceDomainPayload(int phase, int casterId, long startedAt, double x, double y, double z, int[] entityIds) implements CustomPacketPayload {
    public static final int DIVE = 6, SLASH = 8;
    @Override public Type<? extends CustomPacketPayload> type() { throw new UnsupportedOperationException("stub"); }
}
