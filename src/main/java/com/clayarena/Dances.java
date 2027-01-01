package com.clayarena;

import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.Mob;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.BooleanSupplier;

/** Who dances what right now. The server only says so; the clients move the body ({@link DanceMoves}). Server thread only. */
public final class Dances {
    private Dances() {}

    /** A soldier dances: number, how far into it, how long in all (ticks). Ticks 0: it stops now. */
    public record Step(int entity, int dance, int age, int ticks) implements CustomPacketPayload {
        public static final Type<Step> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(ClayArena.MODID, "dance"));
        public static final StreamCodec<ByteBuf, Step> CODEC = StreamCodec.composite(ByteBufCodecs.VAR_INT, Step::entity, ByteBufCodecs.VAR_INT, Step::dance,
                ByteBufCodecs.VAR_INT, Step::age, ByteBufCodecs.VAR_INT, Step::ticks, Step::new);

        @Override
        public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    static void register(PayloadRegistrar r) {
        r.playToClient(Step.TYPE, Step.CODEC, (p, ctx) -> ctx.enqueueWork(() -> com.clayarena.client.DanceFx.set(p)));
    }

    private record On(int dance, long from, int ticks, BooleanSupplier still) {}

    private static final Map<Mob, On> ON = new LinkedHashMap<>();

    /** dance: -1 = any but the last one it did. still: false as soon as it has something else to do (it was hit, called, told otherwise). */
    static void start(Mob mob, int dance, int ticks, BooleanSupplier still) { start(mob, dance, ticks, false, still); }

    /** steps: it moves about on the ground while it dances, which makes some blows miss. */
    static void start(Mob mob, int dance, int ticks, boolean steps, BooleanSupplier still) {
        On was = ON.get(mob);
        int n = DanceMoves.NAMES.length, d = dance >= 0 && dance < n || dance == DanceMoves.CLAP || dance == DanceMoves.CHEER ? dance : ThreadLocalRandom.current().nextInt(n);
        if (dance < 0 && was != null && d == was.dance % DanceMoves.STEPS) d = (d + 1) % n;
        int as = steps ? d + DanceMoves.STEPS : d;
        ON.put(mob, new On(as, now(mob), ticks, still));
        send(mob, new Step(mob.getId(), as, 0, ticks));
        ClayArena.LOGGER.info("Clay Arena dance: {}", DanceMoves.name(d));
    }

    static void tick() {
        if (ON.isEmpty()) return;
        ON.entrySet().removeIf(e -> {
            Mob mob = e.getKey();
            On o = e.getValue();
            int age = (int) (now(mob) - o.from);
            if (mob.isRemoved() || age >= o.ticks) return true; // (the clients know when it is over)
            if (!o.still.getAsBoolean()) {
                send(mob, new Step(mob.getId(), o.dance, age, 0));
                ClayArena.LOGGER.info("Clay Arena dance: {} stops after {} of {} ticks", DanceMoves.name(o.dance), age, o.ticks);
                return true;
            }
            if (age > 0 && age % 20 == 0) send(mob, new Step(mob.getId(), o.dance, age, o.ticks)); // for who came near only now
            return false;
        });
    }

    /** Is it dancing right now? */
    static boolean on(Mob mob) {
        On o = ON.isEmpty() ? null : ON.get(mob);
        return o != null && now(mob) - o.from < o.ticks && o.still.getAsBoolean();
    }

    /** Where its body is this many ticks from now (the past: below 0); null: it isn't dancing. As client/DanceFx shows it. */
    static DanceBody body(Mob mob, double in) {
        if (!on(mob)) return null;
        On o = ON.get(mob);
        double age = Math.max(0, now(mob) - o.from + in), f = Math.max(0, Math.min(1, Math.min(age, o.ticks - age) / DanceMoves.BLEND));
        return new DanceBody(DanceMoves.at(o.dance, age), (float) DanceMoves.smooth(f));
    }

    private static long now(Mob mob) { return mob.level().getGameTime(); }

    private static void send(Mob mob, Step s) {
        try {
            PacketDistributor.sendToPlayersTrackingEntity(mob, s);
        } catch (RuntimeException ignored) { }
    }
}
