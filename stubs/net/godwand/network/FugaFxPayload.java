package net.godwand.network;

import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record FugaFxPayload(int casterId, long startedAt, double x, double y, double z, double tx, double ty, double tz, int phase, long phaseAt) implements CustomPacketPayload {
    @Override public Type<? extends CustomPacketPayload> type() { throw new UnsupportedOperationException("stub"); }
}
