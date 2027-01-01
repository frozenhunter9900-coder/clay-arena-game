package com.clayarena;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.ComponentSerialization;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

import java.util.ArrayList;
import java.util.List;

/**
 * The soldiers without an entity ({@link Army}): what clients need to draw them. Everywhere else in the arena's packets
 * (chat bubbles, auras, team colours) they go by the number -id, which no entity ever has.
 */
public final class ArmyNet {
    private ArmyNet() {}

    /** What a soldier is doing. */
    public static final int SIT = 0, STAND = 1, FIGHT = 2, WAVE = 3, DANCE = 4, JUMP = 5, CLAP = 6, CHEER = 7;

    static int doing(Rvb.Order o) {
        return switch (o) { case WAVE -> WAVE; case DANCE -> DANCE; case CLAP -> CLAP; case CHEER -> CHEER; default -> JUMP; };
    }

    /** From this number on: one certain dance. */
    public static final int DANCES = 16;

    /** Shadow boxing, 8 to 15 ({@link DanceMoves#SHADOW} and on): a bit of everything, a blow from the left, the top, the right, the guard, a dodge to the left, the right, backwards. */
    public static final int BOX = 8;

    /** What a fight command looks like from a seat; call null: a bit of everything. random: for whatever it leaves open. */
    static int box(MoveCall.Call call, int random) {
        if (call == null) return BOX;
        return switch (call.stance()) {
            case ATTACK -> BOX + 1 + (call.side() != null ? call.side().ordinal() : Math.floorMod(random, 3));
            case BLOCK -> BOX + 4;
            case DODGE -> BOX + 5 + (call.evade() != null ? call.evade().ordinal() : Math.floorMod(random, 3));
        };
    }

    public static boolean boxes(int doing) { return doing >= BOX && doing < DANCES; }

    /** Which dance ({@link DanceMoves}) that is; below 0: none. */
    public static int dance(int doing, int id) {
        return doing >= DANCES ? doing - DANCES : boxes(doing) ? doing - BOX + DanceMoves.SHADOW : doing == DANCE ? id % DanceMoves.NAMES.length : doing == CLAP ? DanceMoves.CLAP : doing == CHEER ? DanceMoves.CHEER : -1;
    }

    /** A move for show, on the spot. */
    public static boolean show(int doing) { return doing >= WAVE; }

    /** On its seat while it does this. */
    public static boolean seated(int doing) { return doing == SIT || doing == CLAP || doing == CHEER; }

    /** How one looks. gear: main hand, other hand, chest, head, legs, feet. */
    public record Look(int id, Component name, String material, boolean stands, List<ItemStack> gear) {}

    /** Where one is and what it does. */
    public record Spot(int id, int doing, double x, double y, double z, float yaw) {}

    public record Looks(List<Look> list) implements CustomPacketPayload {
        public static final Type<Looks> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(ClayArena.MODID, "army_looks"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Looks> CODEC = StreamCodec.of((b, p) -> {
            b.writeVarInt(p.list.size());
            for (Look l : p.list) {
                b.writeVarInt(l.id);
                ComponentSerialization.STREAM_CODEC.encode(b, l.name);
                b.writeUtf(l.material);
                b.writeBoolean(l.stands);
                for (ItemStack s : l.gear) ItemStack.OPTIONAL_STREAM_CODEC.encode(b, s);
            }
        }, b -> {
            int n = b.readVarInt();
            List<Look> l = new ArrayList<>();
            for (int i = 0; i < n; i++) {
                int id = b.readVarInt();
                Component name = ComponentSerialization.STREAM_CODEC.decode(b);
                String material = b.readUtf();
                boolean stands = b.readBoolean();
                List<ItemStack> gear = new ArrayList<>();
                for (int k = 0; k < GEAR; k++) gear.add(ItemStack.OPTIONAL_STREAM_CODEC.decode(b));
                l.add(new Look(id, name, material, stands, gear));
            }
            return new Looks(l);
        });

        @Override
        public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    static final int GEAR = 6;

    /** jump: they are there at once (just appeared), instead of walking over. */
    public record Spots(List<Spot> list, boolean jump) implements CustomPacketPayload {
        public static final Type<Spots> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(ClayArena.MODID, "army_spots"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Spots> CODEC = StreamCodec.of((b, p) -> {
            b.writeBoolean(p.jump);
            b.writeVarInt(p.list.size());
            for (Spot s : p.list) {
                b.writeVarInt(s.id);
                b.writeByte(s.doing);
                b.writeDouble(s.x);
                b.writeFloat((float) s.y);
                b.writeDouble(s.z);
                b.writeByte((int) Math.floor(s.yaw * 256 / 360));
            }
        }, b -> {
            boolean jump = b.readBoolean();
            int n = b.readVarInt();
            List<Spot> l = new ArrayList<>();
            for (int i = 0; i < n; i++) l.add(new Spot(b.readVarInt(), b.readByte(), b.readDouble(), b.readFloat(), b.readDouble(), b.readByte() * 360f / 256));
            return new Spots(l, jump);
        });

        @Override
        public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    /** Not there any more: out of sight or a real soldier now; fell: knocked out, it falls over first. all: everybody. */
    public record Gone(List<Integer> ids, List<Integer> fell, boolean all) implements CustomPacketPayload {
        public static final Type<Gone> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(ClayArena.MODID, "army_gone"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Gone> CODEC = StreamCodec.of((b, p) -> {
            b.writeBoolean(p.all);
            for (List<Integer> l : List.of(p.ids, p.fell)) {
                b.writeVarInt(l.size());
                for (int i : l) b.writeVarInt(i);
            }
        }, b -> {
            boolean all = b.readBoolean();
            List<List<Integer>> two = List.of(new ArrayList<>(), new ArrayList<>());
            for (List<Integer> l : two) for (int i = b.readVarInt(); i > 0; i--) l.add(b.readVarInt());
            return new Gone(two.get(0), two.get(1), all);
        });

        @Override
        public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    public static void register(RegisterPayloadHandlersEvent e) {
        var r = e.registrar("1").optional();
        r.playToClient(Looks.TYPE, Looks.CODEC, (p, ctx) -> ctx.enqueueWork(() -> com.clayarena.client.ArmyClient.looks(p.list())));
        r.playToClient(Spots.TYPE, Spots.CODEC, (p, ctx) -> ctx.enqueueWork(() -> com.clayarena.client.ArmyClient.spots(p.list(), p.jump())));
        r.playToClient(Gone.TYPE, Gone.CODEC, (p, ctx) -> ctx.enqueueWork(() -> com.clayarena.client.ArmyClient.gone(p.ids(), p.fell(), p.all())));
    }

    /** to: null = everybody. */
    private static void send(ServerPlayer to, CustomPacketPayload p) {
        try {
            if (to == null) PacketDistributor.sendToAllPlayers(p);
            else PacketDistributor.sendToPlayer(to, p);
        } catch (RuntimeException e) {
            ClayArena.LOGGER.debug("Clay Arena: soldiers without an entity were not sent", e);
        }
    }

    static void looks(ServerPlayer to, List<Look> l) {
        for (int i = 0; i < l.size(); i += 250) send(to, new Looks(List.copyOf(l.subList(i, Math.min(l.size(), i + 250)))));
    }

    static void spots(ServerPlayer to, List<Spot> l, boolean jump) {
        for (int i = 0; i < l.size(); i += 2000) send(to, new Spots(List.copyOf(l.subList(i, Math.min(l.size(), i + 2000))), jump));
    }

    static void gone(List<Integer> ids, List<Integer> fell, boolean all) {
        if (all || !ids.isEmpty() || !fell.isEmpty()) send(null, new Gone(List.copyOf(ids), List.copyOf(fell), all));
    }

    static void bubble(int id, String text, int ticks, boolean falls, boolean edge) { send(null, new GuardNet.Bubble(-id, text, Math.max(20, ticks), falls, edge)); }
}
