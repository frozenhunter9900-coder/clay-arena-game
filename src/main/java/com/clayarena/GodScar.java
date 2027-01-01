package com.clayarena;

import net.minecraft.commands.arguments.blocks.BlockStateParser;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * What the God Wand spells tear out of the battlefield. Only blocks
 * of the field are ever broken, never the wall, a gate or anything with contents. Every block is written to a file in the world
 * before it goes, so a crash heals too. Healing only fills places that are still empty: what was built there by hand meanwhile
 * stays. It lies on top of the Galaxy glass and the biomes: they undo it first ({@link #restore}) or take over ({@link #under}).
 */
final class GodScar {
    private static final int FLAGS = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE | Block.UPDATE_SUPPRESS_DROPS;
    private static final BlockState AIR = Blocks.AIR.defaultBlockState();
    /** Ticks a block flies on the clients before the server puts it down. */
    static final int FLIGHT = 16;
    /** Lower than this a crater never gets, however often it is hit. */
    private static final int DEEPEST = 3;

    private final Map<BlockPos, BlockState> was = new LinkedHashMap<>();
    /** How high the ground was, by column. */
    private final Map<Long, Integer> tops = new HashMap<>();
    /** While it heals: all broken places in the order they come back, how many have set off, how many landed, and how many had set off in the last ticks. */
    private List<BlockPos> order;
    private int sent, landed, perTick;
    private final ArrayDeque<Integer> flying = new ArrayDeque<>();

    private final String craters;

    GodScar(String craters) { this.craters = craters; }

    private Path file(ServerLevel level) { return level.getServer().getWorldPath(LevelResource.ROOT).resolve(craters); }

    int size() { return was.size(); }

    /** What belongs at this place where the field is broken, else what is there now. (For a layer below, like the biomes.) */
    BlockState under(BlockPos p, BlockState now) {
        BlockState s = was.get(p);
        return s != null && broken(s, now) ? s : now;
    }

    /** The field is laid new: nothing of this comes back. */
    void forget(ServerLevel level) {
        was.clear();
        tops.clear();
        order = null;
        flying.clear();
        sent = landed = 0;
        try {
            Files.deleteIfExists(file(level));
        } catch (IOException e) {
            ClayArena.LOGGER.warn("Clay Arena: {}", e.toString());
        }
    }

    /** The blocks are on their way back. */
    boolean healing() { return order != null; }

    /** Is this still the hole we made? */
    private static boolean broken(BlockState s, BlockState now) {
        return now != s && (now.isAir() || !now.getFluidState().isEmpty() || now.is(Blocks.BLACK_CONCRETE) && s.is(Blocks.END_PORTAL) || now.is(Blocks.GRASS_BLOCK) && s.is(Blocks.DIRT));
    }

    /** A crater of this radius and depth in the ground around at. Returns what broke. */
    List<BlockPos> dig(ServerLevel level, Field field, Vec3 at, double radius, int deep, List<BlockState> states) {
        List<BlockPos> gone = new ArrayList<>();
        if (order != null) return gone;
        int bx = (int) Math.floor(at.x), bz = (int) Math.floor(at.z), r = (int) Math.ceil(radius);
        Map<Long, int[]> cols = new HashMap<>(); // now, wanted
        for (int x = bx - r - 1; x <= bx + r + 1; x++) for (int z = bz - r - 1; z <= bz + r + 1; z++) {
            int top = top(level, field, x, z);
            if (top == Integer.MIN_VALUE) continue;
            int want = top;
            double d = Math.hypot(x + 0.5 - at.x, z + 0.5 - at.z) / radius, dx = x - field.c().getX(), dz = z - field.c().getZ();
            if (d < 1 && Math.hypot(dx, dz) <= field.reach() - 0.5) {
                int down = Math.max(deep == 1 ? 1 : 0, (int) Math.round(deep * Math.sqrt(1 - d * d) - (d > 0.6 ? level.random.nextDouble() * 0.7 : 0)));
                int first = tops.getOrDefault(BlockPos.asLong(x, 0, z), top);
                want = Math.min(top, first - Math.min(DEEPEST, down));
                if (level.getBlockEntity(new BlockPos(x, top + 1, z)) instanceof net.minecraft.world.level.block.entity.BannerBlockEntity) want = top; // a flag keeps its ground
                if (level.getBlockState(new BlockPos(x, top - 1, z)).is(Blocks.END_PORTAL)) want = Math.max(want, top - 1); // the stars under Galaxy glass
                while (want < top && !level.getBlockState(new BlockPos(x, want, z)).isCollisionShapeFullBlock(level, new BlockPos(x, want, z)) && !level.getBlockState(new BlockPos(x, want, z)).is(Blocks.END_PORTAL)) want++;
            }
            cols.put(BlockPos.asLong(x, 0, z), new int[]{top, want});
        }
        // a soldier climbs one block, not two: no step may get higher than that
        for (boolean again = true; again; ) {
            again = false;
            for (var e : cols.entrySet()) {
                int[] c = e.getValue();
                if (c[1] >= c[0]) continue;
                int x = BlockPos.getX(e.getKey()), z = BlockPos.getZ(e.getKey());
                for (int[] n : new int[][]{{1, 0}, {-1, 0}, {0, 1}, {0, -1}}) {
                    int[] o = cols.get(BlockPos.asLong(x + n[0], 0, z + n[1]));
                    if (o != null && c[1] < c[0] && o[1] > c[1] + 1) {
                        c[1]++;
                        again = true;
                    }
                }
            }
        }
        Map<BlockPos, BlockState> fresh = new LinkedHashMap<>();
        List<BlockPos> away = new ArrayList<>(), stars = new ArrayList<>();
        for (var e : cols.entrySet()) {
            int[] c = e.getValue();
            if (c[1] >= c[0]) continue;
            int x = BlockPos.getX(e.getKey()), z = BlockPos.getZ(e.getKey());
            List<BlockPos> all = new ArrayList<>();
            boolean ok = true;
            for (int y = c[1]; y <= c[0] + 2; y++) {
                BlockPos p = new BlockPos(x, y, z);
                BlockState s = level.getBlockState(p);
                if (y > c[0] && s.isAir()) break;
                if (s.hasBlockEntity() && !s.is(Blocks.END_PORTAL) || !s.getFluidState().isEmpty() || s.getDestroySpeed(level, p) < 0 && !s.is(Blocks.END_PORTAL)) ok = false;
                all.add(p);
            }
            if (!ok) continue;
            tops.putIfAbsent(e.getKey(), c[0]);
            for (BlockPos p : all) {
                BlockState s = level.getBlockState(p);
                if (!was.containsKey(p)) fresh.put(p, s); // the new bottom too: grass may grow on it
                if (p.getY() > c[1]) away.add(p);
                else if (s.is(Blocks.END_PORTAL)) stars.add(p); // nobody may fall through it
            }
        }
        if (away.isEmpty() || !write(level, fresh)) return gone;
        was.putAll(fresh);
        for (BlockPos p : stars) level.setBlock(p, Blocks.BLACK_CONCRETE.defaultBlockState(), FLAGS);
        away.sort(Comparator.comparingInt(p -> -p.getY())); // plants before what they stand on
        for (BlockPos p : away) {
            BlockState s = level.getBlockState(p);
            level.setBlock(p, AIR, FLAGS);
            gone.add(p);
            states.add(s);
        }
        return gone;
    }

    /** The highest solid block of the ground in this column; MIN_VALUE: a trunk, a wall or something else that stays. */
    private int top(ServerLevel level, Field field, int x, int z) {
        int plan = field.c().getY() + field.top(x - field.c().getX(), z - field.c().getZ()) - 1;
        for (int y = plan + 3; y >= plan - 6; y--) {
            BlockPos p = new BlockPos(x, y, z);
            if (level.getBlockState(p).getCollisionShape(level, p).isEmpty()) continue;
            return y == plan + 3 ? Integer.MIN_VALUE : y;
        }
        return Integer.MIN_VALUE;
    }

    /** First to the file, then out of the ground. */
    private boolean write(ServerLevel level, Map<BlockPos, BlockState> blocks) {
        if (blocks.isEmpty()) return true;
        StringBuilder b = new StringBuilder();
        blocks.forEach((p, s) -> b.append(p.getX()).append(' ').append(p.getY()).append(' ').append(p.getZ()).append(' ').append(BlockStateParser.serialize(s)).append('\n'));
        try {
            Files.writeString(file(level), b, StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
            return true;
        } catch (IOException e) { // no way back after a crash: then the field stays whole
            ClayArena.LOGGER.warn("Clay Arena: no craters, their blocks could not be saved: {}", e.toString());
            return false;
        }
    }

    private void load(ServerLevel level) {
        Path f = file(level);
        if (!Files.exists(f)) return;
        try {
            var lookup = level.registryAccess().lookupOrThrow(Registries.BLOCK);
            for (String line : Files.readAllLines(f, StandardCharsets.UTF_8)) {
                String[] w = line.split(" ", 4);
                if (w.length < 4) continue;
                try {
                    was.putIfAbsent(new BlockPos(Integer.parseInt(w[0]), Integer.parseInt(w[1]), Integer.parseInt(w[2])), BlockStateParser.parseForBlock(lookup, w[3], false).blockState());
                } catch (com.mojang.brigadier.exceptions.CommandSyntaxException | NumberFormatException e) { // half a line: it was cut off before its block broke
                    ClayArena.LOGGER.warn("Clay Arena: crater line skipped: {}", line);
                }
            }
        } catch (IOException e) {
            ClayArena.LOGGER.warn("Clay Arena: could not read {}: {}", f, e.toString());
        }
    }

    /** All of it back this moment (a new match, the glass, the mode ends, or a crash left it behind). */
    void restore(ServerLevel level) {
        if (was.isEmpty()) load(level);
        if (was.isEmpty()) return;
        int n = 0;
        for (BlockPos p : was.keySet().stream().sorted(Comparator.comparingInt(BlockPos::getY)).toList()) if (put(level, p)) n++;
        ClayArena.LOGGER.info("Clay Arena: spell craters closed, {} blocks put back at once", n);
        forget(level);
    }

    /** Every tick of the mode. In the break, once the field is about empty, the blocks fly back in, from the middle outwards. */
    void tick(ServerLevel level, Vec3 mid, boolean playing, long msLeft, double leaveSeconds) {
        if (was.isEmpty() || playing) return;
        if (order == null) {
            if (msLeft > leaveSeconds * 1000 - 1500) return;
            order = new ArrayList<>();
            was.forEach((p, s) -> { if (broken(s, level.getBlockState(p))) order.add(p); });
            int low = order.stream().mapToInt(BlockPos::getY).min().orElse(0);
            order.sort(Comparator.comparingDouble(p -> Math.hypot(p.getX() + 0.5 - mid.x, p.getZ() + 0.5 - mid.z) + (p.getY() - low) * 1.5));
            int time = (int) Math.max(1, Math.min(150, Math.min(20 + order.size() / 2, msLeft / 50 - FLIGHT - 50)));
            perTick = (order.size() + time - 1) / time;
            sent = landed = 0;
            flying.clear();
            ClayArena.LOGGER.info("Clay Arena: the battlefield heals, {} blocks in {} ticks", order.size(), time);
        }
        int to = Math.min(order.size(), sent + perTick);
        if (to > sent) {
            List<BlockPos> next = order.subList(sent, to);
            GodWand.blocks(level, mid, GodWand.HEAL, mid, 0, next, next.stream().map(was::get).toList());
        }
        flying.add(sent = to);
        if (flying.size() <= FLIGHT) return;
        int until = flying.poll();
        if (until > landed) {
            BlockPos p = order.get(until - 1);
            float done = until / (float) order.size();
            for (; landed < until; landed++) put(level, order.get(landed));
            level.playSound(null, p, was.get(p).getSoundType().getPlaceSound(), SoundSource.BLOCKS, 1.2f, 0.7f + 0.8f * done);
        }
        if (landed < order.size()) return;
        level.playSound(null, BlockPos.containing(mid), SoundEvents.BEACON_POWER_SELECT, SoundSource.BLOCKS, 2f, 1.4f);
        GodWand.blocks(level, mid, GodWand.HEALED, mid, 0, List.of(), List.of());
        int left = 0;
        for (var e : was.entrySet()) if (broken(e.getValue(), level.getBlockState(e.getKey()))) left++;
        ClayArena.LOGGER.info("Clay Arena: the battlefield is whole again, {} blocks back, {} missing", order.size(), left);
        if (left > 0) restore(level);
        else forget(level);
    }

    private boolean put(ServerLevel level, BlockPos p) {
        BlockState s = was.get(p);
        if (s == null || !broken(s, level.getBlockState(p))) return false;
        // the glass first, with everything that lies in the hole lifted on top of it: whatever touches the stars is gone to the End
        if (s.is(Blocks.END_PORTAL)) put(level, p.above());
        level.setBlock(p, s, FLAGS);
        if (!s.getCollisionShape(level, p).isEmpty())
            for (Entity e : level.getEntitiesOfClass(Entity.class, new AABB(p), e -> e instanceof LivingEntity || e instanceof ItemEntity)) // up with the ground
                if (!e.isSpectator()) e.teleportTo(e.getX(), p.getY() + 1.01, e.getZ());
        return true;
    }
}
