package com.clayarena;

import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Mob;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;

/** Between a hand and the server: what the player did to which soldier, what they hold now, and who falls to pieces. */
public final class HandNet {
    private HandNet() {}

    public static final int PICK = 0, THROW = 1, SMASH = 2, BACK = 3, HAMMER = 4;

    /** From the player. The server checks who it is, how far away the soldier is and what they really hold. */
    public record Act(int what, int entity) implements CustomPacketPayload {
        public static final Type<Act> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(ClayArena.MODID, "hand"));
        public static final StreamCodec<ByteBuf, Act> CODEC = StreamCodec.composite(ByteBufCodecs.VAR_INT, Act::what, ByteBufCodecs.VAR_INT, Act::entity, Act::new);

        @Override
        public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    /** To the player: the soldier in their hand, -1 = none. */
    public record Held(int entity) implements CustomPacketPayload {
        public static final Type<Held> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(ClayArena.MODID, "held"));
        public static final StreamCodec<ByteBuf, Held> CODEC = StreamCodec.composite(ByteBufCodecs.VAR_INT, Held::entity, Held::new);

        @Override
        public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    /** This soldier falls to pieces, thrown along (dx, dz). It grows back as after an impact frame. */
    public record Crumble(int entity, float dx, float dz) implements CustomPacketPayload {
        public static final Type<Crumble> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(ClayArena.MODID, "crumble"));
        public static final StreamCodec<ByteBuf, Crumble> CODEC = StreamCodec.composite(ByteBufCodecs.VAR_INT, Crumble::entity, ByteBufCodecs.FLOAT, Crumble::dx, ByteBufCodecs.FLOAT, Crumble::dz, Crumble::new);

        @Override
        public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    static void register(PayloadRegistrar r) {
        r.playToServer(Act.TYPE, Act.CODEC, (p, ctx) -> ctx.enqueueWork(() -> {
            Match m = ClayArena.match();
            if (m != null && ctx.player() instanceof ServerPlayer s) m.hands.act(s, p.what(), p.entity());
        }));
        r.playToClient(Held.TYPE, Held.CODEC, (p, ctx) -> ctx.enqueueWork(() -> com.clayarena.client.HandsClient.holds(p.entity())));
        r.playToClient(Crumble.TYPE, Crumble.CODEC, (p, ctx) -> ctx.enqueueWork(() -> com.clayarena.client.Shatter.crumble(p.entity(), p.dx(), p.dz())));
    }

    static void held(ServerPlayer p, int entity) {
        try {
            PacketDistributor.sendToPlayer(p, new Held(entity));
        } catch (RuntimeException ignored) { }
    }

    static void crumble(Mob m, double dx, double dz) {
        try {
            PacketDistributor.sendToPlayersTrackingEntity(m, new Crumble(m.getId(), (float) dx, (float) dz));
        } catch (RuntimeException ignored) { }
    }
}
