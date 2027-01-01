package com.clayarena;

import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.Mob;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;

import java.util.Map;
import java.util.WeakHashMap;
import java.util.regex.Pattern;

/**
 * "!bread": the soldier eats a piece of bread, standing or sitting. Only a picture: the clients draw it
 * (client/BreadFx), there is no item, and it changes nothing about the soldier or its fight. Server thread only.
 */
public final class Bread {
    private Bread() {}

    static final int TICKS = 64;
    private static final Pattern WORD = Pattern.compile("(?<!\\S)!\\s?(?:bread|breb)(?![\\p{L}\\p{N}])", Pattern.CASE_INSENSITIVE);

    public record Eat(int entity, int ticks) implements CustomPacketPayload {
        public static final Type<Eat> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(ClayArena.MODID, "bread"));
        public static final StreamCodec<ByteBuf, Eat> CODEC = StreamCodec.composite(ByteBufCodecs.VAR_INT, Eat::entity, ByteBufCodecs.VAR_INT, Eat::ticks, Eat::new);

        @Override
        public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    static void register(PayloadRegistrar r) {
        r.playToClient(Eat.TYPE, Eat.CODEC, (p, ctx) -> ctx.enqueueWork(() -> com.clayarena.client.BreadFx.start(p)));
    }

    /** When each soldier has finished its last piece. */
    private static final Map<Mob, Long> UNTIL = new WeakHashMap<>();

    static void chat(Match match, Viewers.Viewer v, String text) {
        if (text == null || !WORD.matcher(text).find()) return;
        Mob mob = match.soldierOf(v);
        if (mob == null || !mob.isAlive()) return;
        long t = mob.level().getGameTime();
        Long until = UNTIL.get(mob);
        if (until != null && t < until && until - t <= TICKS) return; // one piece at a time
        UNTIL.put(mob, t + TICKS);
        match.standOrders++;
        ClayArena.LOGGER.info("Clay Arena: {} eats bread", v.name);
        try {
            PacketDistributor.sendToPlayersTrackingEntity(mob, new Eat(mob.getId(), TICKS));
        } catch (RuntimeException ignored) { }
    }
}
