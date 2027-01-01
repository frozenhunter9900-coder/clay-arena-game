package com.clayarena;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.phys.Vec3;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

/**
 * A Galaxy in Red vs Blue: the grass of the battlefield turns to stained glass with stars under it, spreading
 * from the gate that was blown open. The rules are the old floor's ({@link GalaxyFloor}): every further Galaxy another colour, a
 * second apart, and two minutes after the last one the field is back exactly as it was, plants included. What was there is
 * written to a file in the world first, so a crash in the middle puts it back too.
 */
final class RvbFloor {
    private static final int A_TICK = 170;

    /** Craters of the God Wand spells: always on top, so closed before the glass changes anything. */
    final GodScar scars;
    private final String files;

    /** files: where it writes down what it covers; craters: the same for the holes. */
    RvbFloor(String files, String craters) {
        this.files = files;
        scars = new GodScar(craters);
    }

    private final Random random = new Random();
    /** What was there before we touched it; empty = the field is as it should be. */
    private final Map<BlockPos, BlockState> was = new LinkedHashMap<>();
    /** The glass places, the nearest to the gate first, and how far the change has come. */
    private List<BlockPos> tiles = List.of();
    private final java.util.Set<BlockPos> ground = new java.util.HashSet<>();
    private int color = -1, at, pending;
    private boolean laid, back;
    private long nextChange, revertAt;

    /** The glass colour (index into GalaxyFloor.RGB), -1 = grass. */
    int color() { return was.isEmpty() || back ? -1 : color; }

    private Path file(ServerLevel level) { return level.getServer().getWorldPath(LevelResource.ROOT).resolve(files + "-floor.nbt"); }

    void add(ServerLevel level, Field field, Vec3 from, int galaxies) {
        pending = Math.min(10000, pending + Math.max(1, galaxies));
        if (was.isEmpty()) scars.restore(level);
        if (was.isEmpty() && !grab(level, field)) {
            pending = 0;
            return;
        }
        if (!laid || back) tiles.sort(Comparator.comparingDouble(p -> p.distToCenterSqr(from.x, p.getY(), from.z)));
        back = false;
    }

    void tick(ServerLevel level, long now, double seconds) {
        if (was.isEmpty()) return;
        if (pending > 0 && now >= nextChange && (laid || at == 0 || at >= tiles.size())) {
            scars.restore(level);
            pending--;
            int c;
            do c = random.nextInt(GalaxyFloor.GLASS.length); while (c == color);
            color = c;
            at = 0;
            nextChange = now + 20;
            revertAt = now + Math.round(Math.max(1, seconds) * 20);
        } else if (!back && pending == 0 && now >= revertAt && at >= tiles.size()) {
            scars.restore(level);
            back = true;
            at = 0;
        }
        if (at >= tiles.size()) return;
        BlockState glass = back ? null : GalaxyFloor.GLASS[Math.max(0, color)].defaultBlockState();
        for (int end = Math.min(tiles.size(), at + A_TICK); at < end; at++) {
            BlockPos p = tiles.get(at);
            if (back) {
                put(level, p.below());
                put(level, p);
                put(level, p.above());
                continue;
            }
            if (was.containsKey(p.above()) && !level.getBlockState(p.above()).isAir()) set(level, p.above(), Blocks.AIR.defaultBlockState());
            set(level, p, glass);
            if (!laid) set(level, p.below(), (open(p) ? Blocks.BLACK_CONCRETE : Blocks.END_PORTAL).defaultBlockState());
        }
        if (at < tiles.size()) return;
        if (back) done(level);
        else laid = true;
    }

    /** Next to a lower place its side can be touched: no portal there, a soldier would be gone through it. */
    private boolean open(BlockPos p) {
        for (Direction d : Direction.Plane.HORIZONTAL) if (!was.containsKey(p.relative(d)) || !tileAt(p.relative(d))) return true;
        return false;
    }

    private boolean tileAt(BlockPos p) { return ground.contains(p); }

    private void put(ServerLevel level, BlockPos p) {
        BlockState s = was.get(p);
        if (s != null) set(level, p, s);
    }

    private static void set(ServerLevel level, BlockPos p, BlockState s) { level.setBlock(p, s, Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE | Block.UPDATE_SUPPRESS_DROPS); }

    /** What is really at this place, under the glass. */
    BlockState under(BlockPos p, BlockState s) { return was.getOrDefault(p, scars.under(p, s)); }

    /** The whole field is laid anew (another biome): nothing to put back any more. */
    void forget(ServerLevel level) { done(level); }

    /** Not in the middle of changing: only then may something else break its blocks. */
    boolean still() { return was.isEmpty() || laid && !back && at >= tiles.size(); }

    /** Everything back this moment (the mode ends, the world closes, or a crash left the glass behind). */
    void restore(ServerLevel level) {
        scars.restore(level);
        if (was.isEmpty()) load(level);
        if (was.isEmpty()) return;
        // from below: the ground first, then what grows on it
        was.keySet().stream().sorted(Comparator.comparingInt(BlockPos::getY)).forEach(p -> put(level, p));
        ClayArena.LOGGER.info("Clay Arena: {} blocks of the battlefield put back", was.size());
        done(level);
    }

    private void done(ServerLevel level) {
        was.clear();
        ground.clear();
        tiles = List.of();
        color = -1;
        at = pending = 0;
        laid = back = false;
        try {
            Files.deleteIfExists(file(level));
        } catch (IOException e) {
            ClayArena.LOGGER.warn("Clay Arena: {}", e.toString());
        }
    }

    private boolean grab(ServerLevel level, Field field) {
        List<BlockPos> found = new ArrayList<>();
        int r = (int) Math.ceil(field.reach()) + 1;
        for (int x = -r; x <= r; x++) for (int z = -r; z <= r; z++) {
            if (Math.hypot(x, z) > field.reach() + 0.5) continue;
            { // the ground, whatever it is made of
                BlockPos p = null;
                for (int up : new int[]{0, 1, -1}) { // (as it is now, it may have been changed by hand)
                    BlockPos q = field.c().offset(x, field.top(x, z) - 1 + up, z);
                    BlockState s = level.getBlockState(q);
                    if (!s.isCollisionShapeFullBlock(level, q) || s.hasBlockEntity() || !level.getBlockState(q.above()).getCollisionShape(level, q.above()).isEmpty()) continue;
                    p = q;
                    break;
                }
                if (p == null || level.getBlockState(p.below()).hasBlockEntity()) continue;
                BlockState above = level.getBlockState(p.above());
                if (!above.getCollisionShape(level, p.above()).isEmpty() || above.hasBlockEntity()) continue; // under a rock or a trunk: stays
                found.add(p);
                was.put(p, level.getBlockState(p));
                ground.add(p);
                was.put(p.below(), level.getBlockState(p.below()));
                if (!above.isAir()) was.put(p.above(), above);
            }
        }
        if (found.isEmpty()) return false;
        ListTag l = new ListTag();
        was.forEach((p, s) -> {
            CompoundTag t = NbtUtils.writeBlockState(s);
            t.putLong("At", p.asLong());
            l.add(t);
        });
        CompoundTag all = new CompoundTag();
        all.put("Blocks", l);
        try {
            NbtIo.writeCompressed(all, file(level));
        } catch (IOException e) { // no way back after a crash: then not at all
            ClayArena.LOGGER.warn("Clay Arena: no glass floor, its blocks could not be saved: {}", e.toString());
            was.clear();
            ground.clear();
            return false;
        }
        tiles = found;
        ClayArena.LOGGER.info("Clay Arena: Galaxy, {} tiles of the battlefield turn to glass", found.size());
        return true;
    }

    private void load(ServerLevel level) {
        Path f = file(level);
        if (!Files.exists(f)) return;
        try {
            var blocks = level.registryAccess().lookupOrThrow(Registries.BLOCK);
            for (var t : NbtIo.readCompressed(f, NbtAccounter.unlimitedHeap()).getList("Blocks", 10))
                was.put(BlockPos.of(((CompoundTag) t).getLong("At")), NbtUtils.readBlockState(blocks, (CompoundTag) t));
        } catch (IOException | RuntimeException e) {
            ClayArena.LOGGER.warn("Clay Arena: could not read {}: {}", f, e.toString());
        }
    }
}
