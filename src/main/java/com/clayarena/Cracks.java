package com.clayarena;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

import java.util.ArrayList;
import java.util.List;

/**
 * Cracks that run on from block to block. The server only says where, which way and how hard; the clients draw the lines on
 * whatever blocks are there ({@link com.clayarena.client.CrackFx}). No block changes. crackLines = false: the game's own cracks, as before.
 */
public final class Cracks {
    private Cracks() {}

    /** A hit cracks the ground below (wall false) or the wall that way. hard: 0 to 1. */
    public record Crack(boolean wall, double x, double y, double z, float dx, float dy, float dz, float hard, float size, float seconds, int most, long seed) implements CustomPacketPayload {
        public static final Type<Crack> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(ClayArena.MODID, "crack"));
        public static final StreamCodec<FriendlyByteBuf, Crack> CODEC = StreamCodec.of((b, p) -> {
            b.writeBoolean(p.wall);
            for (double v : new double[]{p.x, p.y, p.z}) b.writeDouble(v);
            for (float v : new float[]{p.dx, p.dy, p.dz, p.hard, p.size, p.seconds}) b.writeFloat(v);
            b.writeVarInt(p.most);
            b.writeLong(p.seed);
        }, b -> new Crack(b.readBoolean(), b.readDouble(), b.readDouble(), b.readDouble(), b.readFloat(), b.readFloat(), b.readFloat(), b.readFloat(), b.readFloat(), b.readFloat(), b.readVarInt(), b.readLong()));

        @Override
        public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    public static void register(RegisterPayloadHandlersEvent e) {
        e.registrar("1").optional().playToClient(Crack.TYPE, Crack.CODEC, (p, ctx) -> ctx.enqueueWork(() -> com.clayarena.client.CrackFx.show(p)));
    }

    private record Hit(ServerLevel level, Vec3 at, Vec3 dir, double hard, boolean wall) {}

    private static final List<Hit> NEXT = new ArrayList<>();
    /** Small cracks that may still come: a big fight must not fill the floor with them. Hard ones always may, a few at a time. */
    private static double left = 10;
    private static long refilled;

    /** Returns false when the old look is on: then the caller cracks its blocks the game's own way. */
    static boolean hit(ServerLevel level, Vec3 at, Vec3 dir, double hard, boolean wall) {
        if (!ClayArena.config().crackLines) return false;
        hard = Math.max(0.1, Math.min(1, hard));
        for (int i = 0; i < NEXT.size(); i++) { // thrown body and blow in the same place at once: one crack, the harder one
            Hit h = NEXT.get(i);
            if (h.wall != wall || h.level != level || h.at.distanceToSqr(at) > 9) continue;
            if (hard > h.hard) NEXT.set(i, new Hit(level, at, dir, hard, wall));
            return true;
        }
        if (NEXT.isEmpty()) ClayArena.later(1, Cracks::send); // when the blocks a blow tears out are gone on the clients too
        NEXT.add(new Hit(level, at, dir, hard, wall));
        return true;
    }

    private static void send() {
        ArenaConfig cfg = ClayArena.config();
        NEXT.sort((a, b) -> Double.compare(b.hard, a.hard));
        int n = 0;
        for (Hit h : NEXT) {
            long t = h.level.getGameTime();
            left = Math.min(10, left + Math.max(0, t - refilled) * 0.4);
            refilled = t;
            if (n >= 5 || left < 1 && h.hard < 0.6) continue;
            left = Math.max(0, left - 1);
            n++;
            try {
                PacketDistributor.sendToPlayersNear(h.level, null, h.at.x, h.at.y, h.at.z, 128, new Crack(h.wall, h.at.x, h.at.y, h.at.z, (float) h.dir.x, (float) h.dir.y, (float) h.dir.z,
                        (float) h.hard, (float) cfg.crackSize, (float) cfg.crackSeconds, cfg.crackMost, h.level.random.nextLong()));
            } catch (RuntimeException ignored) { } // somebody without this version is watching
        }
        NEXT.clear();
    }

    /** For the test button: a small, a medium and a huge one on the floor around here and one on the nearest wall that way. */
    static String show(ServerLevel level, Vec3 mid) {
        if (!ClayArena.config().crackLines) return "crackLines is off";
        double a = level.random.nextDouble() * Math.PI * 2;
        double[] hard = {0.2, 0.55, 1};
        int n = 0;
        for (int i = 0; i < 3; i++) {
            double b = a + i * Math.PI * 2 / 3;
            Vec3 over = mid.add(Math.cos(b) * 4, 8, Math.sin(b) * 4);
            var floor = clip(level, over, over.add(0, -20, 0));
            if (floor.getType() == net.minecraft.world.phys.HitResult.Type.MISS) continue;
            hit(level, floor.getLocation(), new Vec3(-Math.sin(b), 0, Math.cos(b)), hard[i], false);
            n++;
        }
        Vec3 from = mid.add(0, 2, 0), way = new Vec3(Math.cos(a), 0, Math.sin(a));
        var wall = clip(level, from, from.add(way.scale(80)));
        boolean there = wall.getType() != net.minecraft.world.phys.HitResult.Type.MISS && wall.getDirection().getAxis().isHorizontal();
        if (there) hit(level, wall.getLocation(), way, 0.7, true);
        return n + " cracks on the floor" + (there ? ", one on the wall" : ", no wall that way");
    }

    private static net.minecraft.world.phys.BlockHitResult clip(ServerLevel level, Vec3 a, Vec3 b) {
        return level.clip(new net.minecraft.world.level.ClipContext(a, b, net.minecraft.world.level.ClipContext.Block.COLLIDER, net.minecraft.world.level.ClipContext.Fluid.NONE,
                net.minecraft.world.phys.shapes.CollisionContext.empty()));
    }

    /** For /arena crack: a hit this hard (1 to 100) where this player looks. */
    static String test(net.minecraft.server.level.ServerPlayer p, int percent) {
        if (!ClayArena.config().crackLines) return "crackLines is off";
        var hit = p.pick(40, 1, false);
        if (hit.getType() == net.minecraft.world.phys.HitResult.Type.MISS) return "Look at a block within 40 blocks";
        boolean wall = hit instanceof net.minecraft.world.phys.BlockHitResult b && b.getDirection().getAxis().isHorizontal();
        Vec3 d = p.getLookAngle();
        hit(p.serverLevel(), wall ? hit.getLocation().subtract(d.scale(0.3)) : hit.getLocation(), d, percent / 100.0, wall);
        return "Crack at " + percent + "%";
    }
}
