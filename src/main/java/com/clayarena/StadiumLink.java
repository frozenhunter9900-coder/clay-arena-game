package com.clayarena;

import com.thecurator.media.api.CuratorMediaApi;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** Everything of Curator Media's the stadium cameras touch (0.7.4+). Only loaded when that mod is there: see {@link Stadium}. */
final class StadiumLink {
    private static final java.util.Set<ResourceLocation> VCRS = java.util.Set.of(ResourceLocation.fromNamespaceAndPath("curator_media", "vcr"), ResourceLocation.fromNamespaceAndPath("curator_media", "hollow_vcr"));

    private StadiumLink() {}

    private static boolean there() { return net.neoforged.fml.ModList.get().isLoaded("curator_media"); }

    static void drive(ServerLevel level, UUID feed, Vec3 pos, float yaw, float pitch, float fov, float focus, boolean cut) {
        if (there()) CuratorMediaApi.driveCamera(level, feed, pos, yaw, pitch, fov, focus, cut);
    }

    static boolean isTripod(Entity e) { return there() && !CuratorMediaApi.onTripod(e).isEmpty(); }

    static boolean telescope(Entity tripod) { return there() && CuratorMediaApi.hasTelescope(CuratorMediaApi.onTripod(tripod)); }

    static void aim(Entity tripod, float yaw, float pitch) { if (there()) CuratorMediaApi.aimTripod(tripod, yaw, pitch); }

    static List<Entity> tripods(ServerLevel level, Vec3 c, double range) {
        return level.getEntities((Entity) null, AABB.ofSize(c, range * 2, range * 2, range * 2), StadiumLink::isTripod);
    }

    /** The camera a player has selected on their hotbar, or null. */
    static UUID inHand(ServerLevel level) {
        if (!there()) return null;
        for (ServerPlayer p : level.players()) {
            UUID feed = CuratorMediaApi.feedInHand(p);
            if (feed != null) return feed;
        }
        return null;
    }

    /** Puts the feed on every VCR driven TV around the arena (null: gives the TVs back), or two of them side by side (left and right not null; needs 0.7.5) or one above the other (stacked; needs 0.7.6). Returns how many. */
    static int screens(ServerLevel level, BlockPos c, int range, int below, UUID feed, UUID held, boolean canSplit, boolean stacked, UUID left, UUID right) {
        if (!there()) return 0;
        List<BlockPos> vcrs = new ArrayList<>();
        for (int cx = (c.getX() - range) >> 4; cx <= (c.getX() + range) >> 4; cx++) {
            for (int cz = (c.getZ() - range) >> 4; cz <= (c.getZ() + range) >> 4; cz++) {
                LevelChunk ch = level.getChunkSource().getChunkNow(cx, cz);
                if (ch == null) continue;
                for (BlockEntity be : ch.getBlockEntities().values()) {
                    if (be.getBlockPos().getY() >= c.getY() - below && VCRS.contains(BuiltInRegistries.BLOCK.getKey(be.getBlockState().getBlock()))) vcrs.add(be.getBlockPos());
                }
            }
        }
        int n = 0;
        for (BlockPos p : vcrs) {
            boolean own = held != null && linked(level.getBlockEntity(p), held); // the camcorder in a hand: only on the TVs it is linked to
            if (CuratorMediaApi.showOnVcr(level, p, own ? held : feed)) n++;
            if (stacked) CuratorMediaApi.stackOnVcr(level, p, own ? null : left, own ? null : right);
            else if (canSplit) CuratorMediaApi.splitOnVcr(level, p, own ? null : left, own ? null : right);
        }
        return n;
    }

    /** Before Curator Media 0.7.8 nobody can tell: then it stays off the TVs. */
    private static boolean linked(BlockEntity be, UUID feed) {
        try {
            return CuratorMediaApi.linked(be, feed);
        } catch (LinkageError e) {
            return false;
        }
    }
}
