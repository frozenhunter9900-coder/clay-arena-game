package com.clayarena;

import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

import java.util.ArrayList;
import java.util.List;

/** The flaring auras and the impact frames: what the server tells the clients to draw. */
public final class FxNet {
    private FxNet() {}

    public static final int FIGHTER = 1, GIFT = 2, GALAXY = 4;

    /** One soldier's aura: the power it holds, its wins in a row, the flags above, how hard likes come in now (0-1) and its colour. */
    public record Glow(int entity, float power, int streak, int flags, float building, int color) {
        static final StreamCodec<ByteBuf, Glow> CODEC = StreamCodec.composite(ByteBufCodecs.VAR_INT, Glow::entity, ByteBufCodecs.FLOAT, Glow::power,
                ByteBufCodecs.VAR_INT, Glow::streak, ByteBufCodecs.VAR_INT, Glow::flags,
                ByteBufCodecs.FLOAT, Glow::building, ByteBufCodecs.INT, Glow::color, Glow::new);
    }

    /** Every aura there is right now (sent again every few ticks; one that is missing fades out). */
    public record Auras(List<Glow> list) implements CustomPacketPayload {
        public static final Type<Auras> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(ClayArena.MODID, "auras"));
        public static final StreamCodec<ByteBuf, Auras> CODEC = StreamCodec.composite(Glow.CODEC.apply(ByteBufCodecs.list(256)), Auras::list, Auras::new);

        @Override
        public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    /**
     * A fighter does something (the wind is low until there is an action): its wind climbs for "up" ticks to
     * this share of what its power allows, holds, then dies down. Force 0: the action was cut short.
     */
    public record Surge(int entity, int up, int hold, float force) implements CustomPacketPayload {
        public static final Type<Surge> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(ClayArena.MODID, "surge"));
        public static final StreamCodec<ByteBuf, Surge> CODEC = StreamCodec.composite(ByteBufCodecs.VAR_INT, Surge::entity, ByteBufCodecs.VAR_INT, Surge::up,
                ByteBufCodecs.VAR_INT, Surge::hold, ByteBufCodecs.FLOAT, Surge::force, Surge::new);

        @Override
        public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    /**
     * A huge hit landed: where the blade touched, and which way (flat) the attacker blew the victim. The body part it
     * touched (Duel.Part, -1 = none) shatters; if the blow killed, the rest of the body follows a moment later.
     */
    public record Impact(int victim, float x, float y, float z, float dx, float dz, float damage, int part, boolean kill) implements CustomPacketPayload {
        public static final Type<Impact> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(ClayArena.MODID, "impact"));
        public static final StreamCodec<ByteBuf, Impact> CODEC = StreamCodec.of((b, p) -> {
            ByteBufCodecs.VAR_INT.encode(b, p.victim);
            for (float v : new float[]{p.x, p.y, p.z, p.dx, p.dz, p.damage}) b.writeFloat(v);
            b.writeByte(p.part);
            b.writeBoolean(p.kill);
        }, b -> new Impact(ByteBufCodecs.VAR_INT.decode(b), b.readFloat(), b.readFloat(), b.readFloat(), b.readFloat(), b.readFloat(), b.readFloat(), b.readByte(), b.readBoolean()));

        @Override
        public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    /** A soldier hit the wall at (x, y, z), flying along (dx, dz); hard: 1 = full speed. */
    public record Smash(int victim, float x, float y, float z, float dx, float dz, float hard) implements CustomPacketPayload {
        public static final Type<Smash> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(ClayArena.MODID, "smash"));
        public static final StreamCodec<ByteBuf, Smash> CODEC = StreamCodec.of((b, p) -> {
            ByteBufCodecs.VAR_INT.encode(b, p.victim);
            for (float v : new float[]{p.x, p.y, p.z, p.dx, p.dz, p.hard}) b.writeFloat(v);
        }, b -> new Smash(ByteBufCodecs.VAR_INT.decode(b), b.readFloat(), b.readFloat(), b.readFloat(), b.readFloat(), b.readFloat(), b.readFloat()));

        @Override
        public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    /** The obsidian button turned impact frames off: whatever is on screen stops now. */
    public record ImpactStop() implements CustomPacketPayload {
        public static final Type<ImpactStop> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(ClayArena.MODID, "impact_stop"));
        public static final StreamCodec<ByteBuf, ImpactStop> CODEC = StreamCodec.unit(new ImpactStop());

        @Override
        public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    public static void register(RegisterPayloadHandlersEvent e) {
        var r = e.registrar("4").optional();
        Dances.register(r);
        Bread.register(r);
        HandNet.register(r);
        FightDesk.register(r);
        r.playToClient(Auras.TYPE, Auras.CODEC, (p, ctx) -> ctx.enqueueWork(() -> com.clayarena.client.AuraFx.set(p.list())));
        r.playToClient(Impact.TYPE, Impact.CODEC, (p, ctx) -> ctx.enqueueWork(() -> {
            com.clayarena.client.ArmyClient.push(p.x(), p.z(), p.kill() ? 0.1 : 0.04, p.kill() ? 9 : 6);
            com.clayarena.client.ImpactFx.start(p);
        }));
        r.playToClient(Surge.TYPE, Surge.CODEC, (p, ctx) -> ctx.enqueueWork(() -> com.clayarena.client.AuraFx.surge(p)));
        r.playToClient(Smash.TYPE, Smash.CODEC, (p, ctx) -> ctx.enqueueWork(() -> com.clayarena.client.Shatter.smash(p)));
        r.playToClient(ImpactStop.TYPE, ImpactStop.CODEC, (p, ctx) -> ctx.enqueueWork(com.clayarena.client.ImpactFx::stop));
    }

    static void auras(List<Glow> list) {
        try {
            PacketDistributor.sendToAllPlayers(new Auras(list.size() > 256 ? new ArrayList<>(list.subList(0, 256)) : list));
        } catch (RuntimeException ignored) { }
    }

    static void surge(Mob mob, long up, long hold, double force) {
        try {
            PacketDistributor.sendToPlayersTrackingEntity(mob, new Surge(mob.getId(), (int) Math.max(0, up), (int) Math.max(0, hold), (float) force));
        } catch (RuntimeException ignored) { }
    }

    /** away: from the attacker to the victim. */
    static void impact(Mob victim, Vec3 at, Vec3 away, double damage, int part, boolean kill) {
        try {
            PacketDistributor.sendToPlayersTrackingEntity(victim, new Impact(victim.getId(), (float) at.x, (float) at.y, (float) at.z,
                    (float) away.x, (float) away.z, (float) Math.min(1e30, damage), part, kill));
        } catch (RuntimeException ignored) { }
    }

    static void smash(Mob victim, Vec3 at, Vec3 dir, double hard) {
        try {
            PacketDistributor.sendToPlayersTrackingEntity(victim, new Smash(victim.getId(), (float) at.x, (float) at.y, (float) at.z, (float) dir.x, (float) dir.z, (float) hard));
        } catch (RuntimeException ignored) { }
    }

    static void impactStop() {
        try {
            PacketDistributor.sendToAllPlayers(new ImpactStop());
        } catch (RuntimeException ignored) { }
    }
}
