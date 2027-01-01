package com.clayarena;

import com.clayarena.RvbLand.Biome;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.PinkPetalsBlock;
import net.minecraft.world.level.block.state.BlockState;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * What a round battlefield of a certain size looks like in every biome: its hills, its ground and what stands on it, worked out
 * from the place alone. The stadium's is drawn by hand; a smaller one is the same drawing made smaller, a bigger one gets more
 * hills and trees further out. Whatever would trap a soldier or stand in a gate's way is left out again ({@link #tidy}).
 */
final class FieldShape {
    /** dy from LOW, TALL blocks. */
    static final int LOW = -5, TALL = 34;
    /** The size the biomes are drawn for: level from here outwards. */
    private static final double DRAWN = 22;

    /** Columns from -R to R both ways. */
    final int R, W;
    /** Blocks change up to WALL; from LEVEL to the wall the ground is flat, level with the gates. */
    final double WALL, LEVEL;
    /** Where the gates are, in degrees (0 = east, 90 = south). */
    final double[] gates;
    private final double k;
    /** The versus arena: a clearing, flat and with nothing on it to hide behind; the biome is its ground. */
    private final boolean clearing;
    /** x, z, width x, width z, height; and kind, x, z: both sides already in it. */
    private final Map<Biome, List<double[]>> hills = new EnumMap<>(Biome.class);
    private final Map<Biome, List<Object[]>> things = new EnumMap<>(Biome.class);

    FieldShape(double wall, double level, double... gates) { this(false, wall, level, gates); }

    FieldShape(boolean clearing, double wall, double level, double... gates) {
        this.clearing = clearing;
        WALL = wall;
        LEVEL = level;
        R = (int) Math.ceil(wall);
        W = 2 * R + 1;
        this.gates = gates;
        k = level / DRAWN;
        for (Biome b : Biome.values()) {
            draw(b);
            if (!drawn()) tidy(b);
        }
    }

    /** The size it was drawn for: nothing is changed about it. */
    private boolean drawn() { return !clearing && Math.abs(k - 1) < 0.01; }

    int index(int dx, int dz) { return (dx + R) * W + dz + R; }

    boolean inside(int dx, int dz) { return Math.hypot(dx, dz) <= WALL; }

    /** Everything that stands on the field in this biome: kind, dx, dz. */
    List<Object[]> things(Biome b) { return things.get(b); }

    private void draw(Biome b) {
        List<double[]> h = new ArrayList<>();
        List<Object[]> t = new ArrayList<>();
        hills.put(b, h);
        things.put(b, t);
        if (clearing) return;
        double s = Math.min(1, k);
        double[][] flat = b == Biome.PLAINS ? new double[][]{{-9, 8, 4.6, 4.6, 2.3}, {4, 15, 3.6, 3.6, 1.3}} : b.hills;
        Object[][] on = b != Biome.PLAINS ? b.things : drawn() ? new Object[0][] // (the stadium's own trees came with it)
                : new Object[][]{{"oak", -16, -9}, {"oak", -14, 14}, {"oak", -19, 4}, {"rock", -7, -5}, {"rock", 13, 15}};
        for (double[] q : flat) for (int d = -1; d <= 1; d += 2) h.add(new double[]{d * q[0] * s, d * q[1] * s, q[2] * s, q[3] * s, q[4] * s});
        for (Object[] q : on) {
            int x = (int) Math.round((Integer) q[1] * s), z = (int) Math.round((Integer) q[2] * s);
            if (!drawn() && !room(t, x, z)) continue;
            for (int d = -1; d <= 1; d += 2) t.add(new Object[]{q[0], d * x, d * z});
        }
        if (k < 1.3) return;
        // further out: more of the same, spread evenly
        int more = (int) Math.round(flat.length * (k * k - 1));
        for (int i = 1; i < 3000 && more > 0; i++) {
            double[] q = flat[i % flat.length];
            double w = Math.max(q[2], q[3]), r = DRAWN + (LEVEL - DRAWN) * (i * 0.6180339 % 1), a = i * 2.3999632;
            double x = Math.cos(a) * r, z = Math.sin(a) * r;
            if (r + 2.2 * w > LEVEL - 1 || lane(x, z) < 1.8 * w + 3) continue;
            if (h.stream().anyMatch(o -> Math.min(Math.hypot(o[0] - x, o[1] - z), Math.hypot(o[0] + x, o[1] + z)) < 1.2 * (w + Math.max(o[2], o[3])))) continue;
            for (int d = -1; d <= 1; d += 2) h.add(new double[]{d * x, d * z, q[2], q[3], q[4]});
            more--;
        }
        more = (int) Math.round(on.length * (k * k - 1));
        for (int i = 1; i < 3000 && more > 0; i++) {
            double r = DRAWN - 3 + (LEVEL - DRAWN) * (i * 0.6180339 % 1), a = i * 2.3999632 + 1;
            int x = (int) Math.round(Math.cos(a) * r), z = (int) Math.round(Math.sin(a) * r);
            if (!room(t, x, z)) continue;
            for (int d = -1; d <= 1; d += 2) t.add(new Object[]{on[i % on.length][0], d * x, d * z});
            more--;
        }
    }

    /** Far enough from everything else, its own twin across the middle, the wall and the gates' ways. */
    private boolean room(List<Object[]> t, int x, int z) {
        if (2 * Math.hypot(x, z) < 6 || Math.hypot(x, z) > LEVEL - 1 || lane(x, z) < 6) return false;
        for (Object[] o : t) if (Math.hypot((Integer) o[1] - x, (Integer) o[2] - z) < 6) return false;
        return true;
    }

    /** How far from the nearest gate's way onto the field; far away in the middle, where everybody walks anyway. */
    private double lane(double x, double z) {
        double best = 99;
        for (double g : gates) {
            double a = Math.toRadians(g), along = x * Math.cos(a) + z * Math.sin(a);
            if (along > LEVEL * 0.64) best = Math.min(best, Math.abs(x * Math.sin(a) - z * Math.cos(a)));
        }
        return best;
    }

    /** Lowers what is too steep, takes away what somebody could get caught behind. */
    private void tidy(Biome b) {
        for (int i = 0; i < 60; i++) {
            Look l = look(b);
            if (l.steep > 0) {
                for (double[] h : hills.get(b)) h[4] *= 0.93;
                continue;
            }
            List<Object[]> t = things.get(b);
            int[] at = !l.ends.isEmpty() ? l.ends.get(0) : l.lost != null ? l.lost : l.inWay;
            if (at == null || t.isEmpty()) return;
            Object[] near = t.stream().min(java.util.Comparator.comparingDouble(o -> Math.hypot((Integer) o[1] - at[0], (Integer) o[2] - at[1]))).get();
            t.removeIf(o -> Math.abs((Integer) o[1]) == Math.abs((Integer) near[1]) && Math.abs((Integer) o[2]) == Math.abs((Integer) near[2]));
        }
    }

    int height(Biome b, int dx, int dz) {
        if (b == Biome.PLAINS && drawn()) return RvbArena.hill(dx, dz);
        if (Math.hypot(dx, dz) > LEVEL) return 0; // level with the gates
        double h = 0;
        for (double[] q : hills.get(b)) {
            double x = (dx - q[0]) / q[2], z = (dz - q[1]) / q[3];
            h = Math.max(h, q[4] * Math.exp(-(x * x + z * z) / 2));
        }
        return (int) Math.floor(h);
    }

    private static int hash(int x, int z) {
        int h = x * 374761393 + z * 668265263;
        h = (h ^ (h >>> 13)) * 1274126177;
        return (h ^ (h >>> 16)) & 0x7fffffff;
    }

    /** Soft patches a few blocks wide, 0 to 1. */
    private static double patch(int x, int z) {
        return 0.5 + 0.25 * (Math.sin(x * 0.55 + 1.3 * Math.sin(z * 0.31)) + Math.sin(z * 0.6 + 1.7 * Math.sin(x * 0.27 + 2)));
    }

    // ---- the blocks ---------------------------------------------------------------------------------------------

    private static final Block[] BANDS = {Blocks.TERRACOTTA, Blocks.RED_TERRACOTTA, Blocks.YELLOW_TERRACOTTA, Blocks.TERRACOTTA, Blocks.WHITE_TERRACOTTA, Blocks.BROWN_TERRACOTTA};

    private static Block band(int dy) { return BANDS[Math.floorMod(dy, BANDS.length)]; }

    /** The whole field in this biome, by column and height. */
    BlockState[][] build(Biome b) {
        BlockState[][] out = new BlockState[W * W][];
        BlockState air = Blocks.AIR.defaultBlockState();
        for (int dx = -R; dx <= R; dx++) for (int dz = -R; dz <= R; dz++) {
            if (!inside(dx, dz)) continue;
            BlockState[] col = out[index(dx, dz)] = new BlockState[TALL];
            int top = height(b, dx, dz) - 1;
            Block[] floor = clearing ? temple(b, dx, dz) : null;
            for (int i = 0; i < TALL; i++) {
                int dy = i + LOW;
                col[i] = dy > top ? air : (clearing && dy <= top && dy >= top - 1 && floor[top - dy] != null ? floor[top - dy] : dy == top ? surface(b, dx, dz) : dy > top - 3 ? below(b, dy) : b == Biome.WARPED ? Blocks.NETHERRACK : Blocks.STONE).defaultBlockState();
            }
            BlockState plant = plant(b, dx, dz);
            if (plant != null) col[top + 1 - LOW] = plant;
        }
        for (Object[] t : things.get(b)) thing(out, b, (String) t[0], (Integer) t[1], (Integer) t[2]);
        return out;
    }

    static Block surface(Biome b, int dx, int dz) {
        double p = patch(dx, dz);
        return switch (b) {
            case PLAINS -> Blocks.GRASS_BLOCK;
            case DESERT -> Blocks.SAND;
            case SNOW -> Blocks.SNOW_BLOCK;
            case ICE -> Blocks.ICE; // (only plain ice is a mirror with the shader)
            case CHERRY -> p > 0.72 ? Blocks.MOSS_BLOCK : Blocks.GRASS_BLOCK;
            case BADLANDS -> p > 0.62 ? Blocks.ORANGE_TERRACOTTA : Blocks.RED_SAND;
            case WARPED -> Blocks.WARPED_NYLIUM;
        };
    }

    /** What the sun temple floor is made of in one biome; glass lies over its light. */
    private record Temple(Block base, Block arc, Block core, Block heart, Block heartLight, Block ring, Block beam, Block beamLight, Block tip, Block bright, Block dark,
                          Block carved, Block smooth, Block cut, Block border, Block stone, Block edge) {}

    private static final Map<Biome, Temple> TEMPLES = new EnumMap<>(Map.of(
            Biome.PLAINS, new Temple(Blocks.GRASS_BLOCK, Blocks.MOSS_BLOCK, Blocks.GOLD_BLOCK, Blocks.YELLOW_STAINED_GLASS, Blocks.OCHRE_FROGLIGHT, Blocks.CHISELED_STONE_BRICKS,
                    Blocks.LIME_STAINED_GLASS, Blocks.VERDANT_FROGLIGHT, Blocks.GOLD_BLOCK, Blocks.YELLOW_TERRACOTTA, Blocks.GREEN_TERRACOTTA,
                    Blocks.CHISELED_STONE_BRICKS, Blocks.STONE_BRICKS, Blocks.MOSSY_STONE_BRICKS, Blocks.MOSSY_COBBLESTONE, Blocks.CHISELED_STONE_BRICKS, Blocks.STONE_BRICKS),
            Biome.DESERT, new Temple(Blocks.SMOOTH_SANDSTONE, Blocks.CHISELED_SANDSTONE, Blocks.GOLD_BLOCK, Blocks.YELLOW_STAINED_GLASS, Blocks.OCHRE_FROGLIGHT, Blocks.CHISELED_RED_SANDSTONE,
                    Blocks.ORANGE_STAINED_GLASS, Blocks.OCHRE_FROGLIGHT, Blocks.GOLD_BLOCK, Blocks.YELLOW_TERRACOTTA, Blocks.RED_TERRACOTTA,
                    Blocks.CHISELED_RED_SANDSTONE, Blocks.SMOOTH_RED_SANDSTONE, Blocks.CUT_RED_SANDSTONE, Blocks.MUD_BRICKS, Blocks.CHISELED_SANDSTONE, Blocks.CUT_SANDSTONE),
            Biome.SNOW, new Temple(Blocks.SNOW_BLOCK, Blocks.CHISELED_QUARTZ_BLOCK, Blocks.DIAMOND_BLOCK, Blocks.LIGHT_BLUE_STAINED_GLASS, Blocks.SEA_LANTERN, Blocks.PRISMARINE_BRICKS,
                    Blocks.LIGHT_BLUE_STAINED_GLASS, Blocks.SEA_LANTERN, Blocks.DIAMOND_BLOCK, Blocks.LIGHT_BLUE_CONCRETE, Blocks.CYAN_CONCRETE,
                    Blocks.DARK_PRISMARINE, Blocks.PRISMARINE_BRICKS, Blocks.DARK_PRISMARINE, Blocks.POLISHED_ANDESITE, Blocks.CHISELED_QUARTZ_BLOCK, Blocks.QUARTZ_BRICKS),
            Biome.CHERRY, new Temple(Blocks.CALCITE, Blocks.CHERRY_PLANKS, Blocks.GOLD_BLOCK, Blocks.PINK_STAINED_GLASS, Blocks.PEARLESCENT_FROGLIGHT, Blocks.CHERRY_PLANKS,
                    Blocks.MAGENTA_STAINED_GLASS, Blocks.PEARLESCENT_FROGLIGHT, Blocks.GOLD_BLOCK, Blocks.PINK_CONCRETE, Blocks.MAGENTA_TERRACOTTA,
                    Blocks.CHISELED_QUARTZ_BLOCK, Blocks.CHERRY_PLANKS, Blocks.PINK_TERRACOTTA, Blocks.DARK_OAK_PLANKS, Blocks.CHISELED_QUARTZ_BLOCK, Blocks.MOSS_BLOCK),
            Biome.BADLANDS, new Temple(Blocks.TERRACOTTA, Blocks.CHISELED_RED_SANDSTONE, Blocks.GILDED_BLACKSTONE, Blocks.ORANGE_STAINED_GLASS, Blocks.SHROOMLIGHT, Blocks.CHISELED_POLISHED_BLACKSTONE,
                    Blocks.ORANGE_STAINED_GLASS, Blocks.SHROOMLIGHT, Blocks.GOLD_BLOCK, Blocks.ORANGE_TERRACOTTA, Blocks.POLISHED_BLACKSTONE,
                    Blocks.CHISELED_POLISHED_BLACKSTONE, Blocks.POLISHED_BLACKSTONE_BRICKS, Blocks.POLISHED_BLACKSTONE, Blocks.POLISHED_BLACKSTONE_BRICKS, Blocks.CHISELED_RED_SANDSTONE, Blocks.RED_SAND),
            Biome.WARPED, new Temple(Blocks.WARPED_NYLIUM, Blocks.WARPED_WART_BLOCK, Blocks.GOLD_BLOCK, Blocks.CYAN_STAINED_GLASS, Blocks.VERDANT_FROGLIGHT, Blocks.CHISELED_NETHER_BRICKS,
                    Blocks.LIME_STAINED_GLASS, Blocks.VERDANT_FROGLIGHT, Blocks.GOLD_BLOCK, Blocks.WARPED_PLANKS, Blocks.CRIMSON_PLANKS,
                    Blocks.CHISELED_NETHER_BRICKS, Blocks.RED_NETHER_BRICKS, Blocks.NETHER_BRICKS, Blocks.POLISHED_BLACKSTONE_BRICKS, Blocks.GILDED_BLACKSTONE, Blocks.WARPED_PLANKS)));

    /**
     * The sun temple (style 1 of three): a glowing sun in the middle, four long rays and four short ones, a border, and
     * a rim that shines red on red's side (east) and blue on blue's. All of it lies in the ground. The second one is the light under
     * the glass, null where there is none.
     */
    private Block[] temple(Biome b, int dx, int dz) {
        Temple t = TEMPLES.get(b);
        if (t == null) return new Block[]{surface(b, dx, dz), null};
        double s = 12.3 / WALL, r = Math.hypot(dx, dz) * s, x = Math.abs(dx) * s, z = Math.abs(dz) * s; // drawn for 25 blocks across
        if (r < 1.1) return new Block[]{t.core, null};
        if (r < 2.3) return new Block[]{t.heart, t.heartLight};
        if (r < 3.2) return new Block[]{t.ring, null};
        boolean turn = (dx * dz > 0) == (x > z); // the bright side of a ray
        if (r < 9.75) {
            double lo = Math.min(x, z), hi = Math.max(x, z);
            if (dx == 0 || dz == 0) return hi > 8.5 ? new Block[]{t.tip, null} : new Block[]{t.beam, t.beamLight};
            if (lo <= (9.9 - hi) * 0.33) return new Block[]{turn ? t.bright : t.dark, null};
            double u = (x + z) / 2, v = Math.abs(x - z);
            if (v <= (6.3 - u) * 0.9) return new Block[]{v < 0.01 ? t.carved : turn ? t.smooth : t.cut, null};
            return new Block[]{r >= 6.4 && r < 7.35 ? t.arc : t.base, null};
        }
        if (r < 10.45) return new Block[]{t.border, null};
        if (r >= 11.45) return new Block[]{t.edge, null};
        if (dz == 0) return new Block[]{Blocks.GOLD_BLOCK, null};
        if (dx == 0 || Math.abs(dz) == 1) return new Block[]{t.stone, null};
        return dx > 0 ? new Block[]{Blocks.RED_STAINED_GLASS, Blocks.OCHRE_FROGLIGHT} : new Block[]{Blocks.BLUE_STAINED_GLASS, Blocks.SEA_LANTERN};
    }

    private static Block below(Biome b, int dy) {
        return switch (b) {
            case PLAINS, SNOW, CHERRY -> Blocks.DIRT;
            case DESERT -> Blocks.SANDSTONE;
            case BADLANDS -> band(dy);
            case WARPED -> Blocks.NETHERRACK;
            case ICE -> Blocks.PACKED_ICE;
        };
    }

    /** A plant is taller than a soldier: none where they fight, and a clear row along the wall. */
    private BlockState plant(Biome b, int dx, int dz) {
        double r = Math.hypot(dx, dz);
        if (clearing || r < LEVEL * 17 / DRAWN || r > WALL - 1) return null;
        int k = hash(dx, dz) % 100;
        return switch (b) {
            case PLAINS -> k < 5 ? Blocks.SHORT_GRASS.defaultBlockState() : k == 7 ? Blocks.DANDELION.defaultBlockState() : k == 8 ? Blocks.OXEYE_DAISY.defaultBlockState() : k == 9 ? Blocks.CORNFLOWER.defaultBlockState() : null;
            case DESERT, BADLANDS -> k < 5 ? Blocks.DEAD_BUSH.defaultBlockState() : null;
            case SNOW, ICE -> null;
            case CHERRY -> k < 45 ? Blocks.PINK_PETALS.defaultBlockState().setValue(PinkPetalsBlock.AMOUNT, 1 + k % 4) : k < 50 ? Blocks.SHORT_GRASS.defaultBlockState() : null;
            case WARPED -> k < 14 ? Blocks.WARPED_ROOTS.defaultBlockState() : k < 26 ? Blocks.NETHER_SPROUTS.defaultBlockState() : k < 30 ? Blocks.WARPED_FUNGUS.defaultBlockState() : k == 31 ? Blocks.CRIMSON_FUNGUS.defaultBlockState() : null;
        };
    }

    private void put(BlockState[][] out, int dx, int dy, int dz, BlockState s) {
        if (!inside(dx, dz) || dy < LOW || dy >= LOW + TALL) return;
        out[index(dx, dz)][dy - LOW] = s;
    }

    /** A solid piece from the ground of its own column up to dy (so nothing floats on a slope). */
    private void stack(Biome b, BlockState[][] out, int dx, int dy, int dz, java.util.function.IntFunction<Block> what) {
        for (int y = height(b, dx, dz); y <= dy; y++) put(out, dx, y, dz, what.apply(y).defaultBlockState());
    }

    private static BlockState leaf(Block b) { return b.defaultBlockState().setValue(LeavesBlock.PERSISTENT, true).setValue(LeavesBlock.DISTANCE, 1); }

    private void disc(BlockState[][] out, int dx, int dy, int dz, double r, BlockState s) {
        int n = (int) Math.ceil(r);
        for (int x = -n; x <= n; x++) for (int z = -n; z <= n; z++) if (x * x + z * z <= r * r) put(out, dx + x, dy, dz + z, s);
    }

    /** Everything that stands on the field: small and round, so nobody gets caught in it; open under its crown. */
    private void thing(BlockState[][] out, Biome b, String kind, int dx, int dz) {
        int g = height(b, dx, dz), k = hash(dx, dz);
        switch (kind) {
            case "palm" -> {
                int tall = 6 + k % 2;
                BlockState leaf = leaf(Blocks.JUNGLE_LEAVES);
                for (int[] d : new int[][]{{1, 0}, {-1, 0}, {0, 1}, {0, -1}}) {
                    put(out, dx + d[0], g + tall, dz + d[1], leaf);
                    put(out, dx + 2 * d[0], g + tall, dz + 2 * d[1], leaf);
                    put(out, dx + 3 * d[0], g + tall - 1, dz + 3 * d[1], leaf);
                    put(out, dx + d[0] + d[1], g + tall, dz + d[1] - d[0], leaf);
                }
                put(out, dx, g + tall, dz, leaf);
                for (int y = 0; y < tall; y++) put(out, dx, g + y, dz, Blocks.JUNGLE_LOG.defaultBlockState());
            }
            case "oak" -> {
                int tall = 5 + k % 2;
                BlockState leaf = leaf(Blocks.OAK_LEAVES);
                disc(out, dx, g + tall - 1, dz, 2.3, leaf);
                disc(out, dx, g + tall, dz, 2.3, leaf);
                disc(out, dx, g + tall + 1, dz, 1.5, leaf);
                disc(out, dx, g + tall + 2, dz, 1, leaf);
                for (int y = 0; y <= tall; y++) put(out, dx, g + y, dz, Blocks.OAK_LOG.defaultBlockState());
            }
            case "spruce" -> {
                int tall = 8 + k % 2;
                BlockState leaf = leaf(Blocks.SPRUCE_LEAVES), snow = Blocks.SNOW.defaultBlockState();
                double[] rings = {0, 1, 1.5, 1, 2.3, 1.5, 2.3}; // from the tip down
                for (int i = 0; i < rings.length && tall - i >= 3; i++) {
                    disc(out, dx, g + tall - i, dz, rings[i], leaf);
                }
                for (int x = -3; x <= 3; x++) for (int z = -3; z <= 3; z++) { // snow on top of every bough
                    if (!inside(dx + x, dz + z)) continue;
                    BlockState[] col = out[index(dx + x, dz + z)];
                    for (int y = g + tall + 1; y > g + 2; y--) {
                        if (!col[y - 1 - LOW].is(Blocks.SPRUCE_LEAVES)) continue;
                        if (col[y - LOW].isAir()) col[y - LOW] = snow;
                        break;
                    }
                }
                for (int y = 0; y < tall; y++) put(out, dx, g + y, dz, Blocks.SPRUCE_LOG.defaultBlockState());
            }
            case "cherry" -> {
                int tall = 5 + k % 2;
                BlockState leaf = leaf(Blocks.CHERRY_LEAVES);
                disc(out, dx, g + tall - 1, dz, 2.3, leaf);
                disc(out, dx, g + tall, dz, 3.2, leaf);
                disc(out, dx, g + tall + 1, dz, 2.3, leaf);
                disc(out, dx, g + tall + 2, dz, 1, leaf);
                for (int y = 0; y <= tall; y++) put(out, dx, g + y, dz, Blocks.CHERRY_LOG.defaultBlockState());
            }
            case "fungus" -> {
                int tall = 6 + k % 2;
                BlockState cap = Blocks.WARPED_WART_BLOCK.defaultBlockState(), glow = Blocks.SHROOMLIGHT.defaultBlockState();
                disc(out, dx, g + tall - 1, dz, 3, cap); // its rim hangs down, hollow inside
                disc(out, dx, g + tall - 1, dz, 2.3, Blocks.AIR.defaultBlockState());
                disc(out, dx, g + tall, dz, 2.9, cap);
                disc(out, dx, g + tall + 1, dz, 1.5, cap);
                put(out, dx + 1, g + tall, dz + 1, glow);
                put(out, dx - 1, g + tall, dz - 1, glow);
                put(out, dx + 2, g + tall, dz - 1, glow);
                for (int y = 0; y <= tall; y++) put(out, dx, g + y, dz, Blocks.WARPED_STEM.defaultBlockState());
            }
            case "ice" -> { // a spike
                for (int[] d : new int[][]{{0, 0, 5}, {1, 0, 3}, {-1, 0, 2}, {0, 1, 3}, {0, -1, 2}})
                    stack(b, out, dx + d[0], g + d[2] + (d[2] == 5 ? k % 2 : 0), dz + d[1], y -> d[2] == 5 ? Blocks.BLUE_ICE : Blocks.PACKED_ICE);
            }
            case "ruin" -> { // two broken pillars on one foot
                for (int[] d : new int[][]{{0, 0, 3}, {1, 0, 0}, {2, 0, 1}, {0, 1, 0}, {1, 1, 0}, {2, 1, 0}})
                    stack(b, out, dx + d[0], g + d[2], dz + d[1], y -> y == g + 3 ? Blocks.CHISELED_SANDSTONE : y == g ? Blocks.SMOOTH_SANDSTONE : Blocks.CUT_SANDSTONE);
            }
            case "tower" -> { // banded rock, wider at the foot
                for (int[] d : new int[][]{{0, 0, 6}, {1, 0, 4}, {0, 1, 5}, {1, 1, 3}, {-1, 0, 1}, {0, -1, 2}})
                    stack(b, out, dx + d[0], g + d[2], dz + d[1], FieldShape::band);
            }
            case "basalt" -> {
                for (int[] d : new int[][]{{0, 0, 4}, {1, 0, 2}, {0, 1, 3}, {1, 1, 1}, {-1, 0, 1}})
                    stack(b, out, dx + d[0], g + d[2], dz + d[1], y -> hash(dx + d[0], dz + d[1] + y) % 4 == 0 ? Blocks.BLACKSTONE : Blocks.BASALT);
            }
            case "rock" -> {
                Block[] of = switch (b) {
                    case DESERT -> new Block[]{Blocks.SANDSTONE, Blocks.SMOOTH_SANDSTONE};
                    case BADLANDS -> new Block[]{Blocks.TERRACOTTA, Blocks.RED_TERRACOTTA, Blocks.BROWN_TERRACOTTA};
                    case SNOW -> new Block[]{Blocks.STONE, Blocks.ANDESITE};
                    default -> new Block[]{Blocks.MOSSY_COBBLESTONE, Blocks.COBBLESTONE, Blocks.ANDESITE};
                };
                for (int[] p : new int[][]{{0, 0, 1}, {1, 0, 1}, {0, 1, 0}, {1, 1, 0}, {-1, 0, 0}, {0, -1, 0}})
                    stack(b, out, dx + p[0], g + p[2], dz + p[1], y -> of[hash(dx + p[0] + y * 7, dz + p[1]) % of.length]);
            }
            default -> throw new IllegalArgumentException(kind);
        }
    }

    // ---- a check of the design ------------------------------------------------------------------------------------

    private static final class Look {
        int top, open, steep, gate, cut, hide;
        final List<int[]> ends = new ArrayList<>();
        int[] lost, inWay;
    }

    /** No step higher than a soldier climbs, free ways out of the gates, no corner nobody gets out of. */
    private Look look(Biome b) {
        BlockState[][] all = build(b);
        Look l = new Look();
        boolean[] free = new boolean[W * W], seen = new boolean[W * W];
        for (int dx = -R; dx <= R; dx++) for (int dz = -R; dz <= R; dz++) {
            if (!inside(dx, dz)) continue;
            int h = height(b, dx, dz), i = index(dx, dz);
            l.top = Math.max(l.top, h);
            boolean bare = h == 0;
            for (int y = h - LOW; y < TALL; y++) bare &= all[i][y].isAir();
            if (!bare) l.hide++;
            free[i] = !solid(all[i][h - LOW]) && !solid(all[i][h + 1 - LOW]);
            if (free[i]) l.open++;
            else if (lane(dx, dz) < 5) {
                l.gate++;
                l.inWay = new int[]{dx, dz};
            }
            for (int[] d : new int[][]{{1, 0}, {0, 1}, {1, 1}, {1, -1}})
                if (inside(dx + d[0], dz + d[1]) && Math.abs(h - height(b, dx + d[0], dz + d[1])) > 1) l.steep++;
        }
        double a = Math.toRadians(gates[0]);
        int[] from = {(int) Math.round(Math.cos(a) * LEVEL), (int) Math.round(Math.sin(a) * LEVEL)};
        ArrayDeque<int[]> q = new ArrayDeque<>();
        q.add(from);
        seen[index(from[0], from[1])] = true;
        int reached = 0;
        while (!q.isEmpty()) {
            int[] p = q.poll();
            reached++;
            int ways = 0;
            for (int[] d : new int[][]{{1, 0}, {-1, 0}, {0, 1}, {0, -1}}) {
                int x = p[0] + d[0], z = p[1] + d[1];
                if (!inside(x, z) || !free[index(x, z)] || Math.abs(height(b, x, z) - height(b, p[0], p[1])) > 1) continue;
                ways++;
                if (seen[index(x, z)]) continue;
                seen[index(x, z)] = true;
                q.add(new int[]{x, z});
            }
            if (ways < 2) l.ends.add(p);
        }
        l.cut = l.open - reached;
        for (int dx = -R; dx <= R && l.cut > 0 && l.lost == null; dx++) for (int dz = -R; dz <= R; dz++)
            if (inside(dx, dz) && free[index(dx, dz)] && !seen[index(dx, dz)]) l.lost = new int[]{dx, dz};
        return l;
    }

    String check() {
        StringBuilder out = new StringBuilder();
        for (Biome b : Biome.values()) {
            Look l = look(b);
            out.append(b).append(": highest ").append(l.top).append(", open ").append(l.open).append(", places to hide ").append(l.hide).append(", things ").append(things.get(b).size()).append(", too steep ").append(l.steep)
                    .append(", in the gates' way ").append(l.gate).append(", cut off ").append(l.cut).append(", dead ends ").append(l.ends.size())
                    .append(", sum ").append(Integer.toHexString(Arrays.deepToString(build(b)).hashCode())).append('\n');
        }
        return out.toString().strip();
    }

    private static boolean solid(BlockState s) {
        return !s.getCollisionShape(net.minecraft.world.level.EmptyBlockGetter.INSTANCE, BlockPos.ZERO).isEmpty();
    }
}
