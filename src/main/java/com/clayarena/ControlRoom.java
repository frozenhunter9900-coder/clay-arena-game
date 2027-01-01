package com.clayarena;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ButtonBlock;
import net.minecraft.world.level.block.WallSignBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.AttachFace;
import net.minecraft.world.phys.Vec3;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * The control rooms: a room under each arena with every button and a TV that shows what happens above, also
 * to be AFK in. The one under the old arena is the room with the TV that the streamer built there; its buttons come from the wall
 * two floors up. The Red vs Blue stadium gets a copy of it. Each is done once; after that the rooms are the streamer's.
 */
final class ControlRoom {
    private ControlRoom() {}

    /** The room with its walls, floor and ceiling, from the middle of the old arena's floor. */
    private static final int X0 = -17, X1 = 15, Y0 = -33, Y1 = -22, Z0 = -9, Z1 = 3;
    /** How much higher the copy lies: right under the stadium's ground. */
    private static final int LIFT = 15;
    private static final int TV_X = 1, TV_Y = -32, TV_Z = -8, TV_SIZE = 8;
    private static final List<String> TESTS = List.of("add5", "emotes", "fulltest", "universe", "tap_both", "orders", "heavy_light", "emote_combo", "magic_block", "galaxy", "gift_blue_big", "god_spells");
    /** Room for two more beside the test buttons, one over the other. */
    private static final List<String> MORE = List.of("flags", "drop_party");
    private static final List<String> CONTROLS = List.of("room", "next", "end", "reset", "stadium", "impact", "protect", "restart");

    private static Block tv() { return BuiltInRegistries.BLOCK.get(ResourceLocation.fromNamespaceAndPath("vista", "television")); }

    private static Block vcr() { return BuiltInRegistries.BLOCK.get(ResourceLocation.fromNamespaceAndPath("curator_media", "vcr")); }

    /** In front of the TV. lift: 0 for the room under the old arena, else the copy. */
    static Vec3 spot(BlockPos c, boolean copy) { return new Vec3(c.getX() + 5, c.getY() + Y0 + 1 + (copy ? LIFT : 0), c.getZ() + 0.5); }

    static boolean inside(BlockPos c, boolean copy, Vec3 p) {
        double y = p.y - c.getY() - (copy ? LIFT : 0);
        return p.x > c.getX() + X0 && p.x < c.getX() + X1 + 1 && y > Y0 && y < Y1 + 1 && p.z > c.getZ() + Z0 && p.z < c.getZ() + Z1 + 1;
    }

    static boolean there(ServerLevel level, BlockPos c, boolean copy) {
        BlockPos p = c.offset(TV_X, TV_Y + (copy ? LIFT : 0), TV_Z);
        level.getChunk(p);
        return tv() != Blocks.AIR && level.getBlockState(p).is(tv());
    }

    /** Two rows of buttons, each over its sign: columns from the left. */
    private static void place(Map<String, BlockPos> to, BlockPos c, int x, int columns, List<String> ids) {
        for (int i = 0; i < ids.size(); i++) to.put(ids.get(i), c.offset(x + i % columns, i < columns ? -28 : -30, TV_Z));
    }

    /** Brings the buttons from the wall upstairs down here. Says what happened; nothing is touched unless everything has a free place. */
    static String moveIn(ServerLevel level, BlockPos c, Map<String, String> old) {
        if (!there(level, c, false)) return "no room with a TV under the arena, the buttons stay where they are";
        Map<String, BlockPos> to = new LinkedHashMap<>();
        place(to, c, -14, 6, TESTS);
        place(to, c, -15, 1, List.of("cracks"));
        place(to, c, -8, 1, MORE);
        place(to, c, -7, 7, Station.MODES);
        place(to, c, 11, 4, CONTROLS);
        Map<String, ArenaBuilder.Station> all = new LinkedHashMap<>();
        for (ArenaBuilder.Station s : Station.list()) all.put(s.id(), s);
        if (!to.keySet().equals(all.keySet())) return "the buttons and their places don't match, nothing moved";
        for (BlockPos b : to.values()) {
            if (!level.isEmptyBlock(b) || !level.isEmptyBlock(b.below())) return "something stands at " + b.toShortString() + ", nothing moved";
            if (!level.getBlockState(b.north()).isSolid() || !level.getBlockState(b.north().below()).isSolid() || level.getBlockEntity(b.north()) != null) return "no wall at " + b.north().toShortString() + ", nothing moved";
        }
        BlockState button = Blocks.STONE_BUTTON.defaultBlockState().setValue(ButtonBlock.FACE, AttachFace.WALL).setValue(ButtonBlock.FACING, Direction.SOUTH);
        for (var e : to.entrySet()) {
            BlockPos b = e.getValue();
            ArenaBuilder.Station s = all.get(e.getKey());
            level.setBlock(b.north(), s.block().defaultBlockState(), Block.UPDATE_ALL);
            level.setBlock(b, button, Block.UPDATE_ALL);
            level.setBlock(b.below(), Blocks.SPRUCE_WALL_SIGN.defaultBlockState().setValue(WallSignBlock.FACING, Direction.SOUTH), Block.UPDATE_ALL);
            StationMap.writeSign(level, b.below(), s.lines());
        }
        int n = 0;
        for (String k : old.keySet()) { // the old places: button and sign off, and the wall's own planks behind them again
            BlockPos b = StationMap.parse(k);
            if (inside(c, false, Vec3.atCenterOf(b)) || !(level.getBlockState(b).getBlock() instanceof ButtonBlock)) continue;
            BlockPos behind = StationMap.attachedTo(level, b);
            for (BlockPos s : new BlockPos[]{b.above(), b.below()})
                if (level.getBlockState(s).getBlock() instanceof WallSignBlock) level.setBlock(s, Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
            level.setBlock(b, Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
            ArenaBuilder.Station s = all.get(old.get(k));
            if (behind != null && s != null && level.getBlockState(behind).is(s.block())) {
                BlockState plank = null;
                for (int up : new int[]{1, 2, -1}) {
                    BlockState w = level.getBlockState(behind.above(up));
                    if (plank == null && w.is(net.minecraft.tags.BlockTags.PLANKS)) plank = w;
                }
                level.setBlock(behind, plank == null ? Blocks.STONE.defaultBlockState() : plank, Block.UPDATE_ALL);
            }
            n++;
        }
        return to.size() + " buttons in the control room, " + n + " taken off the old wall";
    }

    /** The signs of the buttons that do something else now get their new text; nothing moves. A new button goes on a free place of the test buttons, once in each room. */
    static String renew(ServerLevel level, BlockPos c, int room, List<String> placed) {
        boolean copy = room > 0;
        if (!there(level, c, copy)) return null;
        BlockPos o = copy ? c.above(LIFT) : c;
        Map<String, ArenaBuilder.Station> all = new LinkedHashMap<>();
        for (ArenaBuilder.Station s : Station.list()) all.put(s.id(), s);
        int n = 0;
        for (BlockPos p : BlockPos.betweenClosed(o.offset(X0, Y0, Z0), o.offset(X1, Y1, Z1))) {
            if (!(level.getBlockEntity(p) instanceof net.minecraft.world.level.block.entity.SignBlockEntity sign)) continue;
            String now = Station.BEFORE.get(StationMap.norm(sign.getFrontText()));
            if (now == null || !(level.getBlockState(p.above()).getBlock() instanceof ButtonBlock) && !(level.getBlockState(p.below()).getBlock() instanceof ButtonBlock)) continue;
            StationMap.writeSign(level, p.immutable(), all.get(now).lines());
            n++;
        }
        String more = "";
        Map<String, BlockPos> to = new LinkedHashMap<>();
        place(to, o, -14, 6, TESTS);
        place(to, o, -15, 1, List.of("cracks"));
        place(to, o, -8, 1, MORE);
        to.put(TestCrowd.CHAT, o.offset(9, -28, TV_Z)); // together, between the big TV and the controls
        to.put(TestCrowd.TAPS, o.offset(10, -28, TV_Z));
        to.put(TestCrowd.ALL, o.offset(10, -30, TV_Z));
        to.put("supply", o.offset(-15, -30, TV_Z)); // under "cracks"
        place(to, o, 11, 4, CONTROLS);
        for (String id : new String[]{"cracks", "god_spells", "restart", "flags", "drop_party", TestCrowd.CHAT, TestCrowd.TAPS, TestCrowd.ALL, "supply"}) {
            String key = id + "@" + room;
            if (placed.contains(key)) continue;
            BlockPos b = to.get(id), w = b.north();
            if (level.getBlockState(b).getBlock() instanceof ButtonBlock && level.getBlockState(w).is(all.get(id).block())) { // came with the copy of the room
                placed.add(key);
                continue;
            }
            if (level.isEmptyBlock(b) && level.isEmptyBlock(b.below()) && level.getBlockState(w).isSolid() && level.getBlockState(w.below()).isSolid() && level.getBlockEntity(w) == null) {
                level.setBlock(w, all.get(id).block().defaultBlockState(), Block.UPDATE_ALL);
                level.setBlock(b, Blocks.STONE_BUTTON.defaultBlockState().setValue(ButtonBlock.FACE, AttachFace.WALL).setValue(ButtonBlock.FACING, Direction.SOUTH), Block.UPDATE_ALL);
                level.setBlock(b.below(), Blocks.SPRUCE_WALL_SIGN.defaultBlockState().setValue(WallSignBlock.FACING, Direction.SOUTH), Block.UPDATE_ALL);
                StationMap.writeSign(level, b.below(), all.get(id).lines());
                placed.add(key);
                more += ", " + id + " button at " + b.toShortString();
            } else more += ", no free place for the " + id + " button at " + b.toShortString();
        }
        return n == 0 && more.isEmpty() ? null : n + " signs changed" + more;
    }

    /** A new game mode's button on its place among the others, once in each room. Null: nothing to do. */
    static String addMode(ServerLevel level, BlockPos c, boolean copy, String id, List<String> placed) {
        String key = id + "@" + (copy ? 1 : 0);
        if (placed.contains(key) || !there(level, c, copy)) return null;
        Map<String, BlockPos> to = new LinkedHashMap<>();
        place(to, copy ? c.above(LIFT) : c, -7, 7, Station.MODES);
        BlockPos b = to.get(id), w = b.north();
        ArenaBuilder.Station s = Station.list().stream().filter(x -> x.id().equals(id)).findFirst().orElseThrow();
        if (!level.isEmptyBlock(b) || !level.isEmptyBlock(b.below()) || !level.getBlockState(w).isSolid() || !level.getBlockState(w.below()).isSolid() || level.getBlockEntity(w) != null) return "no free place for the " + id + " button at " + b.toShortString();
        level.setBlock(w, s.block().defaultBlockState(), Block.UPDATE_ALL);
        level.setBlock(b, Blocks.STONE_BUTTON.defaultBlockState().setValue(ButtonBlock.FACE, AttachFace.WALL).setValue(ButtonBlock.FACING, Direction.SOUTH), Block.UPDATE_ALL);
        level.setBlock(b.below(), Blocks.SPRUCE_WALL_SIGN.defaultBlockState().setValue(WallSignBlock.FACING, Direction.SOUTH), Block.UPDATE_ALL);
        StationMap.writeSign(level, b.below(), s.lines());
        placed.add(key);
        return id + " button at " + b.toShortString();
    }

    /** The same room under the Red vs Blue stadium. */
    static String copy(ServerLevel level, BlockPos from, BlockPos stadium) {
        if (!there(level, from, false)) return "no room under the old arena to copy";
        BlockPos to = stadium.above(LIFT);
        for (BlockPos p : BlockPos.betweenClosed(to.offset(X0, Y0, Z0), to.offset(X1, Y1, Z1))) if (!level.isEmptyBlock(p)) return "blocks under the stadium at " + p.toShortString();
        UUID id = UUID.randomUUID();
        BlockPos master = to.offset(TV_X, TV_Y, TV_Z);
        for (int pass = 0; pass < 2; pass++) for (int y = Y0; y <= Y1; y++) for (int x = X0; x <= X1; x++) for (int z = Z0; z <= Z1; z++) {
            BlockPos a = from.offset(x, y, z), b = to.offset(x, y, z);
            BlockState s = level.getBlockState(a);
            boolean hangs = s.getBlock() instanceof ButtonBlock || s.getBlock() instanceof WallSignBlock; // when their wall stands
            if (hangs != (pass == 1)) continue;
            boolean wall = x == X0 || x == X1 || y == Y0 || z == Z0 || z == Z1; // the old room's doorway leads into nothing here
            if (s.isAir() && !wall) continue;
            if (s.getBlock() instanceof ButtonBlock) s = s.setValue(ButtonBlock.POWERED, false);
            level.setBlock(b, s.isAir() ? Blocks.STONE.defaultBlockState() : s, Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
            BlockEntity was = level.getBlockEntity(a), now = level.getBlockEntity(b);
            if (was == null || now == null) continue;
            CompoundTag t = was.saveWithFullMetadata(level.registryAccess());
            t.putInt("x", b.getX());
            t.putInt("y", b.getY());
            t.putInt("z", b.getZ());
            if (s.is(tv())) t.remove("Items"); // the picture comes from its own VCR
            if (s.is(vcr())) {
                t.putUUID("Id", id);
                t.putLong("Tv", master.asLong());
            }
            now.loadWithComponents(t, level.registryAccess());
            now.setChanged();
            level.sendBlockUpdated(b, now.getBlockState(), now.getBlockState(), Block.UPDATE_CLIENTS);
        }
        return "control room under the Red vs Blue stadium";
    }
}
