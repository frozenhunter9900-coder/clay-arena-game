package net.godwand.network;

import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record BlueRedPayload(int kind, int ownerId, int otherId, long tick, double x, double y, double z, double dx, double dy, double dz, int state) implements CustomPacketPayload {
    @Override public Type<? extends CustomPacketPayload> type() { throw new UnsupportedOperationException("stub"); }
}
