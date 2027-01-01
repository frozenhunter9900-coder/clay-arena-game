package net.godwand.network;

import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record ImpactFxPayload(double x, double y, double z, int fxType, int durationTicks, float intensity) implements CustomPacketPayload {
    @Override public Type<ImpactFxPayload> type() { throw new UnsupportedOperationException("stub"); }
}
