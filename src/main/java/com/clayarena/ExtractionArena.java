package com.clayarena;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.WallBannerBlock;
import net.minecraft.world.level.block.entity.BannerBlockEntity;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Property;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * The extraction arena: twice as wide as the Red vs Blue battlefield, with six gates. Five are entries, one is
 * the extraction gate, on the far side of where the streamer looks from. The same stands, giant TVs and banners as the Red vs
 * Blue stadium. Everything is worked out from the place (dx, dy, dz) around the centre. dy 0 is where soldiers stand on flat
 * ground. Built once, one chunk a tick; after that the world's copy counts and stays as it is.
 */
final class ExtractionArena {
    /** Which stadium this builds. An older one that stands is left alone (the streamer builds in it by hand); only /arena extraction rebuild puts a new one there. */
    static final int VERSION = 1;
    static final int FIELD = 48, OUTER = 76, LOW = -6, HIGH = 53;
    /** The row the banners hang from. */
    static final int BANNERS = 17;
    /** One giant TV: this many blocks wide and high, how far from the middle, and its lowest row. */
    static final int TV = 21, TV_AT = 72, TV_LOW = 29;
    private static final double WALL = 48.5, LOWER = 50.5, CONCOURSE = 60.5, BACK = 66.5, DECK = 59, RIM = 73.5, END = 75.5, GATE = 49.3;
    /** The gates, in degrees (0 = east, 90 = south): the extraction gate first, then the entries 1 to 5, clockwise from it. */
    static final double[] GATES = {270, 330, 30, 90, 150, 210};
    /** The gate that leads out. */
    static final int OUT = 0;
    private static final Block[] COLORS = {Blocks.LIME_CONCRETE, Blocks.YELLOW_CONCRETE, Blocks.ORANGE_CONCRETE, Blocks.MAGENTA_CONCRETE, Blocks.CYAN_CONCRETE, Blocks.PURPLE_CONCRETE};
    /** Half the width of the stairs through the stands, as a part of the 30 degrees between them. */
    private static final double STAIRS = 0.032;
    static final FieldShape SHAPE = new FieldShape(WALL, FIELD - 2, GATES);

    private final ServerLevel level;
    final BlockPos c;
    private final List<int[]> chunks = new ArrayList<>();
    private int at;

    ExtractionArena(ServerLevel level, BlockPos c) {
        this.level = level;
        this.c = c;
        for (int x = (c.getX() - OUTER) >> 4; x <= (c.getX() + OUTER) >> 4; x++)
            for (int z = (c.getZ() - OUTER) >> 4; z <= (c.getZ() + OUTER) >> 4; z++) chunks.add(new int[]{x, z});
    }

    // ---- where things are --------------------------------------------------------------------------------------

    /** How far out along a gate's way this place is, and how far to the side of it (negative: anticlockwise). */
    private static double along(int gate, double dx, double dz) { return dx * Math.cos(Math.toRadians(GATES[gate])) + dz * Math.sin(Math.toRadians(GATES[gate])); }

    private static double across(int gate, double dx, double dz) { return dz * Math.cos(Math.toRadians(GATES[gate])) - dx * Math.sin(Math.toRadians(GATES[gate])); }

    /** The gate on this side of the middle. */
    static int nearest(double dx, double dz) {
        int best = 0;
        for (int g = 1; g < GATES.length; g++) if (along(g, dx, dz) > along(best, dx, dz)) best = g;
        return best;
    }

    /** A place on a gate's way. */
    Vec3 on(int gate, double along, double across) {
        double a = Math.toRadians(GATES[gate]);
        return middle().add(Math.cos(a) * along - Math.sin(a) * across, 0, Math.sin(a) * along + Math.cos(a) * across);
    }

    /** The biome on the field; null while the stadium is being built. */
    RvbLand land;

    /** The same for the biome that is there now. */
    int top(int dx, int dz) { return land == null ? 0 : land.height(dx, dz); }

    Vec3 middle() { return new Vec3(c.getX() + 0.5, c.getY(), c.getZ() + 0.5); }

    /** The ground at this spot of the field. */
    Vec3 ground(double dx, double dz) {
        double x = c.getX() + 0.5 + dx, z = c.getZ() + 0.5 + dz;
        int y = c.getY() + top((int) Math.floor(dx + 0.5), (int) Math.floor(dz + 0.5));
        return new Vec3(x, stand(x, z, y, 4, 4, y), z);
    }

    /** Where somebody can stand in this column of the world as it is now, the nearest to height near; none: other. */
    private double stand(double x, double z, int near, int up, int down, double other) {
        BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos((int) Math.floor(x), near, (int) Math.floor(z));
        for (int k = 0; k <= Math.max(up, down); k++) for (int s = 1; s >= (k == 0 ? 1 : -1); s -= 2) {
            if (k > (s > 0 ? up : down)) continue;
            int y = near + s * k;
            p.setY(y + 1);
            boolean open = level.getBlockState(p).getCollisionShape(level, p).isEmpty();
            p.setY(y);
            var in = level.getBlockState(p).getCollisionShape(level, p);
            if (!in.isEmpty()) {
                double top = in.max(Direction.Axis.Y);
                if (open && top < 0.7) return y + top; // on a slab
                continue;
            }
            p.setY(y - 1);
            var under = level.getBlockState(p).getCollisionShape(level, p);
            if (!under.isEmpty() && under.max(Direction.Axis.Y) > 0.7) return y - 1 + Math.min(1, under.max(Direction.Axis.Y));
        }
        return other;
    }

    /** The same for somebody who walks and is this high now: at most one block up, or down off something. */
    double floor(double x, double z, double from) {
        double plan = floor(x, z);
        return stand(x, z, (int) Math.round(from), 1, 5, plan);
    }

    boolean free(Vec3 p) {
        BlockPos b = BlockPos.containing(p);
        return level.getBlockState(b).getCollisionShape(level, b).isEmpty() && level.getBlockState(b.above()).getCollisionShape(level, b.above()).isEmpty();
    }

    /** Eight places round something that stands here, as far as somebody fits there. */
    void around(List<Vec3> out, double x, double z, double back) {
        for (int k = 0; k < 8; k++) {
            double a = k * Math.PI / 4, px = x + Math.cos(a) * back, pz = z + Math.sin(a) * back;
            if (Math.hypot(px, pz) > FIELD - 1.5) continue;
            Vec3 p = ground(px, pz);
            if (free(p.add(0, 0.05, 0)) && Math.abs(p.y - c.getY() - top((int) Math.floor(px + 0.5), (int) Math.floor(pz + 0.5))) < 1.1) out.add(p);
        }
    }

    /** Places in the stands, the best ones first. */
    List<Vec3> seats() {
        List<Vec3> out = new ArrayList<>();
        for (int row = 0; row < 5; row++) { // the lower storey: room for over a thousand
            double r = LOWER + 2 * row + 1.2;
            int y = 6 + row, n = (int) (r * 2 * Math.PI / 0.8);
            for (int k = 0; k < n; k++) {
                double a = -Math.PI / 2 + (k % 2 == 0 ? 1 : -1) * (k + 1) / 2 * 2 * Math.PI / n; // from the side the streamer looks at round to the other
                if (!aisle(a)) out.add(new Vec3(c.getX() + 0.5 + Math.cos(a) * r, c.getY() + y, c.getZ() + 0.5 + Math.sin(a) * r));
            }
        }
        // on the blocks that are there now; a place that was built over is none
        List<Vec3> there = new ArrayList<>();
        for (Vec3 p : out) {
            double y = stand(p.x, p.z, (int) p.y, 2, 2, -999);
            if (y > -999) there.add(new Vec3(p.x, y, p.z));
        }
        out = there;
        // one full block of people opposite the streamer, not one thin row all the way round
        out.sort(java.util.Comparator.comparingDouble(this::depth));
        return out;
    }

    /** How far back in the stands: up, and round the side from opposite the streamer. */
    double depth(Vec3 p) {
        double dx = p.x - c.getX() - 0.5, dz = p.z - c.getZ() - 0.5, r = Math.hypot(dx, dz);
        return Math.abs(Math.atan2(dx, -dz)) * r + (p.y - c.getY() - 6) * 4;
    }

    private static boolean aisle(double a) {
        double k = Math.toDegrees(a) / 30;
        return Math.abs(k - Math.rint(k)) < STAIRS;
    }

    /** A spot in the stands: angle in degrees, distance from the middle. */
    private Vec3 polar(double deg, double r) {
        double a = Math.toRadians(deg);
        return new Vec3(c.getX() + 0.5 + Math.cos(a) * r, 0, c.getZ() + 0.5 + Math.sin(a) * r);
    }

    /** How high somebody stands at this place: the field, the tunnels, the first storey and the corridor behind its doors. */
    double floor(double x, double z) {
        int dx = (int) Math.floor(x) - c.getX(), dz = (int) Math.floor(z) - c.getZ();
        double r = Math.hypot(dx, dz);
        if (r <= WALL) return c.getY() + top(dx, dz);
        if (inPit && r < CONCOURSE - 1 && Math.abs(across(nearest(dx, dz), dx, dz)) <= 9.5) return c.getY();
        if (r <= LOWER) return c.getY() + 6;
        return c.getY() + (r <= CONCOURSE ? 6 + Math.min(4, (int) ((r - LOWER) / 2)) : 10);
    }

    /** Set while a way through the pit is asked about: the tunnels lie under the seats. */
    boolean inPit;

    /** The places of a gate's grate, one row: shut from wall to wall, at a slant too. */
    private static List<int[]> grate(int gate) {
        List<int[]> out = new ArrayList<>();
        Vec3 m = new Vec3(Math.cos(Math.toRadians(GATES[gate])) * GATE, 0, Math.sin(Math.toRadians(GATES[gate])) * GATE);
        for (int dx = (int) m.x - 5; dx <= m.x + 5; dx++) for (int dz = (int) m.z - 5; dz <= m.z + 5; dz++) if (inGrate(gate, dx, dz)) out.add(new int[]{dx, dz});
        return out;
    }

    private static boolean inGrate(int gate, int dx, int dz) {
        double a = Math.toRadians(GATES[gate]);
        return Math.abs(across(gate, dx, dz)) <= 2.5 && Math.abs(along(gate, dx, dz) - GATE) <= 0.5 * (Math.abs(Math.cos(a)) + Math.abs(Math.sin(a))) + 1e-6;
    }

    /** The grate of a gate: this many of its three rows are pulled up. */
    void gate(int gate, int up) {
        for (int[] q : grate(gate)) for (int dy = 0; dy < 3; dy++) {
            BlockPos p = c.offset(q[0], dy, q[1]);
            BlockState s = (dy < up ? Blocks.AIR : Blocks.WAXED_OXIDIZED_COPPER_GRATE).defaultBlockState();
            if (level.getBlockState(p) != s) level.setBlock(p, s, Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
        }
    }

    /** A Galaxy: the grate flies apart, also one that was up. */
    void blowOpen(int gate) {
        for (int[] q : grate(gate)) for (int dy = 0; dy < 3; dy++) {
            BlockPos p = c.offset(q[0], dy, q[1]);
            if (level.getBlockState(p).isAir()) set(q[0], dy, q[1], Blocks.WAXED_OXIDIZED_COPPER_GRATE.defaultBlockState());
            level.destroyBlock(p, false);
        }
    }

    Vec3 gateAt(int gate) { return on(gate, GATE, 0); }

    /** The way from the corridor behind the nearest door to a seat: through the door, down the stairs, along the row. */
    List<Vec3> way(Vec3 seat) {
        double dx = seat.x - c.getX() - 0.5, dz = seat.z - c.getZ() - 0.5, r = Math.hypot(dx, dz), s = Math.toDegrees(Math.atan2(dz, dx));
        double stairs = Math.rint(s / 30) * 30, side = s >= stairs ? 1 : -1, door = stairs + side * 7.5;
        List<Vec3> out = new ArrayList<>(List.of(polar(door + side * 5, 69.6), polar(door, 69.6), polar(door, 64), polar(stairs + side * 3, 60), polar(stairs + side * 0.5, 57.5)));
        out.removeIf(p -> Math.hypot(p.x - c.getX() - 0.5, p.z - c.getZ() - 0.5) < r);
        out.add(polar(stairs, r - 0.7));
        for (double a = 5; a < Math.abs(s - stairs); a += 5) out.add(polar(stairs + side * a, r - 0.7));
        out.add(seat);
        return out;
    }

    /** From one seat to another: along the row, on the stairs to the other row, and along that one. */
    List<Vec3> across(Vec3 from, Vec3 to) {
        double x = c.getX() + 0.5, z = c.getZ() + 0.5;
        double a = Math.toDegrees(Math.atan2(from.z - z, from.x - x)), b = Math.toDegrees(Math.atan2(to.z - z, to.x - x));
        double r = Math.hypot(from.x - x, from.z - z) - 0.7, q = Math.hypot(to.x - x, to.z - z) - 0.7, stairs = Math.abs(r - q) > 0.5 ? Math.rint(a / 30) * 30 : a;
        List<Vec3> out = new ArrayList<>();
        for (double k = 0; k < Math.abs(stairs - a); k += 4) out.add(polar(a + Math.signum(stairs - a) * k, r));
        out.add(polar(stairs, r));
        double turn = Math.IEEEremainder(b - stairs, 360);
        for (double k = 0; k < Math.abs(turn); k += 4) out.add(polar(stairs + Math.signum(turn) * k, q));
        out.add(polar(b, q));
        out.add(to);
        return out;
    }

    /** From the k-th place in the room behind an entry gate out onto the field. */
    List<Vec3> march(int gate, int k, double spread) {
        int side = k % 2 == 0 ? 1 : -1;
        double lane = ((k / 2) % 4 - 1.5) * 0.9;
        return List.of(on(gate, 55.2 + k / 2 % 4, side * (3.6 + k / 8 % 5)), on(gate, 55, lane), on(gate, 46, lane), on(gate, 41 + Math.abs(lane), spread));
    }

    /** From just inside the extraction gate out through it and out of sight. */
    List<Vec3> exit(Vec3 from) {
        double x = across(OUT, from.x - middle().x, from.z - middle().z), lane = Math.max(-1.4, Math.min(1.4, x * 0.12));
        return List.of(on(OUT, 46, lane * 1.2), on(OUT, 55, lane), on(OUT, 56, (x < 0 ? -1 : 1) * 5));
    }

    /** Where somebody who wants out runs to: just inside the extraction gate. */
    Vec3 wayOut() { return on(OUT, 46.5, 0); }

    /** At the extraction gate, close enough to get out. */
    boolean atExit(Vec3 p) {
        double dx = p.x - middle().x, dz = p.z - middle().z;
        return along(OUT, dx, dz) > 44.5 && Math.abs(across(OUT, dx, dz)) < 3;
    }

    /**
     * Four cameras low on the wall, four up on the edge of the second storey, and eight that hang over the field itself: from
     * the wall alone a fifth of the field was hidden or more than 40 blocks away (worked out for four biomes).
     */
    List<Vec3> cameras() {
        List<Vec3> out = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            double a = Math.PI / 8 + i * Math.PI / 4, r = i % 2 == 0 ? 49.5 : 57.5;
            out.add(new Vec3(c.getX() + 0.5 + Math.cos(a) * r, c.getY() + (i % 2 == 0 ? 8 : 19.5), c.getZ() + 0.5 + Math.sin(a) * r));
        }
        for (int i = 0; i < 8; i++) {
            double a = Math.toRadians(33.75 + i * 45);
            out.add(new Vec3(c.getX() + 0.5 + Math.cos(a) * 28, c.getY() + 13, c.getZ() + 0.5 + Math.sin(a) * 28));
        }
        return out;
    }

    /** The big letters over a gate would cover what a camera there sees (they turn towards whoever looks). */
    boolean letters(Vec3 from, Vec3 to) {
        Vec3 way = to.subtract(from);
        double long2 = way.lengthSqr();
        for (int g = 0; g < GATES.length; g++) {
            Vec3 at = on(g, 48.2, 0).add(0, Extraction.SIGN + 0.9, 0);
            double t = at.subtract(from).dot(way) / long2;
            if (t <= 0 || t >= 1) continue;
            Vec3 off = from.add(way.scale(t)).subtract(at);
            if (Math.abs(off.y) < 1.6 && Math.hypot(off.x, off.z) < (g == OUT ? 5 : 4.5)) return true;
        }
        return false;
    }

    /** Where the streamer starts: over the south wall, the whole field in front. */
    Vec3 view() { return middle().add(0, 13, 51); }

    // ---- the blocks --------------------------------------------------------------------------------------------

    private static int hash(int x, int z) {
        int h = x * 374761393 + z * 668265263;
        h = (h ^ (h >>> 13)) * 1274126177;
        return (h ^ (h >>> 16)) & 0x7fffffff;
    }

    /** The colour of the gate on this side, close to it; else plain. */
    private static BlockState color(int dx, int dz) {
        int g = nearest(dx, dz);
        return (Math.abs(across(g, dx, dz)) <= 9 ? COLORS[g] : Blocks.CHISELED_STONE_BRICKS).defaultBlockState();
    }

    /** What stands at this place; null = nothing. */
    private static BlockState at(int dx, int dy, int dz) {
        double r = Math.hypot(dx, dz), a = Math.atan2(dz, dx);
        if (r > END) return null;
        int noise = hash(dx * 31 + dy, dz);
        BlockState brick = (noise % 11 == 0 ? Blocks.CRACKED_STONE_BRICKS : noise % 13 == 0 ? Blocks.MOSSY_STONE_BRICKS : Blocks.STONE_BRICKS).defaultBlockState();
        if (r <= WALL) { // the battlefield
            // flat for now: the biome lays its hills, trees and rocks over it once everything stands (RvbLand.fresh)
            return dy == -1 ? Blocks.GRASS_BLOCK.defaultBlockState() : dy < -1 && dy >= -4 ? Blocks.DIRT.defaultBlockState() : dy == -5 ? Blocks.STONE.defaultBlockState() : null;
        }
        int g = nearest(dx, dz);
        double gate = Math.abs(across(g, dx, dz)), way = along(g, dx, dz);
        if (r <= LOWER) { // the wall around it, with the gates
            if (dy < -5 || dy > 5) return null;
            if (gate <= 3.5 && dy >= 0 && dy <= 4) // the grate goes up and down (gate)
                return gate <= 2.5 && dy <= 3 ? dy == 3 || inGrate(g, dx, dz) ? Blocks.WAXED_OXIDIZED_COPPER_GRATE.defaultBlockState() : null : (g == OUT ? Blocks.EMERALD_BLOCK : COLORS[g]).defaultBlockState();
            if (dy == 5) return Blocks.POLISHED_ANDESITE.defaultBlockState();
            if (dy == 4) return color(dx, dz);
            if (dy == 3 && Math.floorMod((int) Math.round(Math.toDegrees(a)), 6) == 3) return Blocks.SEA_LANTERN.defaultBlockState();
            return (noise % 4 == 0 ? Blocks.ANDESITE : Blocks.STONE).defaultBlockState();
        }
        if (r <= CONCOURSE && dy <= 10) { // first storey
            int row = Math.min(4, (int) ((r - LOWER) / 2)), top = 5 + row;
            if (dy < -5 || dy > top) return null;
            // behind the gates: a tunnel under the seats, and a room to both sides of its end where nobody on the field can see in
            boolean room = way >= 54 && gate <= 9.5 && r < CONCOURSE - 1;
            if (dy >= -1 && dy <= 4 && r < CONCOURSE - 1 && (gate <= 2.5 || room)) {
                if (dy == -1) return Blocks.POLISHED_ANDESITE.defaultBlockState();
                if (dy == 4) return (gate < 0.5 && Math.abs(way - 52) < 0.5 || Math.abs(gate - 6) < 0.5 ? Blocks.SEA_LANTERN : Blocks.STONE_BRICKS).defaultBlockState();
                return null;
            }
            if (dy == top) return aisle(a) ? Blocks.POLISHED_ANDESITE.defaultBlockState()
                    : (LOWER + 2 * row + 1 > r ? Blocks.CUT_SANDSTONE : Blocks.SMOOTH_SANDSTONE).defaultBlockState();
            return dy == top - 1 ? brick : Blocks.STONE.defaultBlockState();
        }
        // the edge of the second storey, its pillars and the gates' colours hanging from it
        double turn = Math.toDegrees(a) / 15, off = Math.abs(turn - Math.rint(turn)) * 15 * Math.PI / 180 * r;
        if (r > DECK && r <= DECK + 2 && dy >= 10 && dy <= 15 && off < 0.9 && r > CONCOURSE - 1.2)
            return dy == 10 || dy == 15 ? Blocks.CHISELED_STONE_BRICKS.defaultBlockState() : Blocks.POLISHED_ANDESITE.defaultBlockState();
        if (r > DECK - 1 && r <= DECK) {
            if (dy >= 16 && dy <= 17) return dy == 16 ? color(dx, dz) : Blocks.POLISHED_ANDESITE.defaultBlockState();
            return null; // the banners hang here
        }
        if (r > DECK && r <= RIM && dy >= 15) { // second storey
            int row = Math.min(6, (int) ((r - DECK) / 2)), top = 17 + row;
            if (dy > top || dy < Math.max(16, top - 2)) return null;
            if (dy == top) return aisle(a) ? Blocks.POLISHED_ANDESITE.defaultBlockState()
                    : (DECK + 2 * row + 1 > r ? Blocks.CUT_SANDSTONE : Blocks.SMOOTH_SANDSTONE).defaultBlockState();
            if (dy == 16 && row < 4 && row > 0 && off < 0.6 && Math.abs(r - 63.5) < 0.6) return Blocks.SEA_LANTERN.defaultBlockState();
            return brick;
        }
        if (r > CONCOURSE - 0.01 && r <= RIM && dy >= 8 && dy <= 9) return dy == 9 ? ((dx + dz & 1) == 0 ? Blocks.POLISHED_ANDESITE : Blocks.STONE_BRICKS).defaultBlockState() : brick;
        if (r > BACK && r <= BACK + 1 && dy >= -5 && dy <= 18) {
            double door = Math.abs(turn - Math.floor(turn) - 0.5) * 15 * Math.PI / 180 * r;
            if (dy == 14 && door < 0.6) return Blocks.SEA_LANTERN.defaultBlockState();
            if (door < 1.1 && dy >= 10 && dy <= 12) return null; // open: they come in and go out here
            return door < 2 && dy >= 10 && dy <= 13 ? (dy == 13 && door > 1.2 ? brick : Blocks.SPRUCE_PLANKS.defaultBlockState()) : brick;
        }
        if (r > RIM) { // the outside
            if (dy < -5 || dy > 28) return null;
            if (dy == 28) return Math.floorMod((int) Math.round(Math.toDegrees(a)), 6) < 3 ? brick : null;
            if (dy == 27) return Blocks.POLISHED_ANDESITE.defaultBlockState();
            if (off < 0.8) return Blocks.POLISHED_ANDESITE.defaultBlockState();
            boolean window = Math.abs(turn - Math.floor(turn) - 0.5) * 15 * Math.PI / 180 * r < 1.4;
            if (window && (dy >= 2 && dy <= 6 || dy >= 12 && dy <= 16)) return Blocks.LIGHT_GRAY_STAINED_GLASS.defaultBlockState();
            return brick;
        }
        return null;
    }

    // ---- building ---------------------------------------------------------------------------------------------

    /** Anything there already? (Only asked before the very first build: nobody's work gets built over.) */
    String inTheWay() {
        for (int[] ch : chunks) {
            LevelChunk k = level.getChunk(ch[0], ch[1]);
            for (int i = 0; i < k.getSectionsCount(); i++) {
                int y = k.getSectionYFromSectionIndex(i) << 4;
                if (y + 15 >= c.getY() + LOW && y <= c.getY() + HIGH && !k.getSection(i).hasOnlyAir()) return "blocks near " + (ch[0] * 16 + 8) + ", " + y + ", " + (ch[1] * 16 + 8);
            }
        }
        return null;
    }

    int percent() { return at * 100 / Math.max(1, chunks.size()); }

    void force(boolean on) { for (int[] ch : chunks) level.setChunkForced(ch[0], ch[1], on); }

    /** One chunk more. True when everything stands. */
    boolean step() {
        if (at < chunks.size()) {
            chunk(chunks.get(at)[0], chunks.get(at)[1]);
            at++;
            return false;
        }
        tv(Direction.SOUTH, Blocks.GOLD_BLOCK);
        tv(Direction.NORTH, Blocks.DIAMOND_BLOCK);
        tv(Direction.EAST, Blocks.LAPIS_BLOCK);
        tv(Direction.WEST, Blocks.LAPIS_BLOCK);
        // the way back: on the wall in front of the streamer (any button on this block works, wherever it is moved to)
        set(0, 6, 50, Blocks.PINK_GLAZED_TERRACOTTA.defaultBlockState());
        set(0, 7, 50, Blocks.STONE_BUTTON.defaultBlockState().setValue(net.minecraft.world.level.block.ButtonBlock.FACE, net.minecraft.world.level.block.state.properties.AttachFace.FLOOR));
        set(0, 6, 51, Blocks.OAK_WALL_SIGN.defaultBlockState().setValue(net.minecraft.world.level.block.WallSignBlock.FACING, Direction.SOUTH));
        if (level.getBlockEntity(c.offset(0, 6, 51)) instanceof net.minecraft.world.level.block.entity.SignBlockEntity sign) {
            var t = sign.getFrontText();
            String[] say = {"EXTRACTION", "back to the", "old arena", "(all get out)"};
            for (int i = 0; i < 4; i++) t = t.setMessage(i, net.minecraft.network.chat.Component.literal(say[i]));
            sign.setText(t, true);
            sign.setChanged();
        }
        return true;
    }

    private void set(int dx, int dy, int dz, BlockState s) {
        level.setBlock(c.offset(dx, dy, dz), s, Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
    }

    private void chunk(int cx, int cz) {
        LevelChunk k = level.getChunk(cx, cz);
        var plains = level.registryAccess().registryOrThrow(Registries.BIOME).getHolderOrThrow(Biomes.PLAINS); // green grass
        k.fillBiomesFromNoise((x, y, z, s) -> plains, level.getChunkSource().randomState().sampler());
        k.setUnsaved(true);
        for (int x = cx * 16; x < cx * 16 + 16; x++) {
            for (int z = cz * 16; z < cz * 16 + 16; z++) {
                int dx = x - c.getX(), dz = z - c.getZ();
                for (int dy = LOW; dy <= HIGH; dy++) {
                    BlockState s = at(dx, dy, dz);
                    if (s != null) set(dx, dy, dz, s);
                    else if (!k.getBlockState(c.offset(dx, dy, dz)).isAir()) set(dx, dy, dz, Blocks.AIR.defaultBlockState());
                }
            }
        }
        level.getChunkSource().chunkMap.resendBiomesForChunks(List.of(k));
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static BlockState with(BlockState s, String name, String value) {
        Property p = s.getBlock().getStateDefinition().getProperty(name);
        if (p == null) return s;
        var v = p.getValue(value);
        return v.isPresent() ? (BlockState) s.setValue(p, (Comparable) v.get()) : s;
    }

    /** One giant TV on the rim, facing this way, in a frame; the block next to it says what it shows (as in the old arena). */
    private void tv(Direction f, Block kind) {
        Direction right = f.getCounterClockWise(), back = f.getOpposite(); // right as seen from the field
        int half = TV / 2;
        BlockPos mid = c.relative(back, TV_AT).above(TV_LOW);
        for (int i = -half - 1; i <= half + 1; i++) for (int y = -1; y <= TV; y++) {
            boolean edge = Math.abs(i) == half + 1 || y == -1 || y == TV, corner = Math.abs(i) == half + 1 && (y == -1 || y == TV);
            BlockPos p = mid.relative(right, i).above(y);
            level.setBlock(p.relative(back), Blocks.STONE_BRICKS.defaultBlockState(), 2 | 16);
            if (edge) level.setBlock(p, (corner ? Blocks.SEA_LANTERN : Blocks.CHISELED_STONE_BRICKS).defaultBlockState(), 2 | 16);
        }
        // two feet down to the wall
        for (int side : new int[]{-half, half}) for (int y = -2; y >= -4; y--) for (int w = -1; w <= 1; w++)
            level.setBlock(mid.relative(right, side + w).above(y).relative(back), Blocks.POLISHED_ANDESITE.defaultBlockState(), 2 | 16);
        Block tv = BuiltInRegistries.BLOCK.get(ResourceLocation.fromNamespaceAndPath("vista", "television"));
        Block vcr = BuiltInRegistries.BLOCK.get(ResourceLocation.fromNamespaceAndPath("curator_media", "vcr"));
        BlockPos power = mid.above(half).relative(back), master = mid.relative(right, -half);
        level.setBlock(power, Blocks.REDSTONE_BLOCK.defaultBlockState(), 2 | 16);
        level.setBlock(mid.above(half + 3).relative(back), kind.defaultBlockState(), 2 | 16);
        if (tv == Blocks.AIR) {
            for (int i = -half; i <= half; i++) for (int y = 0; y < TV; y++) level.setBlock(mid.relative(right, i).above(y), Blocks.BLACK_CONCRETE.defaultBlockState(), 2 | 16);
            return;
        }
        for (int i = -half; i <= half; i++) for (int y = 0; y < TV; y++) {
            String col = i == -half ? "left" : i == half ? "right" : "", row = y == 0 ? "bottom" : y == TV - 1 ? "top" : "";
            String join = row.isEmpty() ? col.isEmpty() ? "center" : col : col.isEmpty() ? row : row + "_" + col;
            BlockState s = with(with(with(tv.defaultBlockState(), "facing", f.getName()), "connection", join), "powered", i == 0 && y == half ? "direct" : "indirect");
            level.setBlock(mid.relative(right, i).above(y), s, 2 | 16);
        }
        UUID id = UUID.randomUUID();
        if (level.getBlockEntity(master) instanceof BlockEntity be) {
            CompoundTag t = be.saveWithFullMetadata(level.registryAccess());
            t.putInt("ConnectionWidth", TV);
            t.putInt("ConnectionHeight", TV);
            be.loadWithComponents(t, level.registryAccess());
            be.setChanged();
            level.sendBlockUpdated(master, be.getBlockState(), be.getBlockState(), 2);
        }
        if (vcr == Blocks.AIR) return;
        BlockPos deck = mid.above(half + 1).relative(back);
        level.setBlock(deck, with(vcr.defaultBlockState(), "facing", back.getName()), 2 | 16);
        if (level.getBlockEntity(deck) instanceof BlockEntity be) {
            CompoundTag t = be.saveWithFullMetadata(level.registryAccess());
            t.putUUID("Id", id);
            t.putLong("Tv", master.asLong());
            be.loadWithComponents(t, level.registryAccess());
            be.setChanged();
        }
    }

    // ---- the banners --------------------------------------------------------------------------------------------

    /** Free spots for banners along the edge of the second storey, evenly round it. (Drawn large there: BigBanners.) */
    List<Map.Entry<BlockPos, Direction>> bannerSpots() {
        List<Map.Entry<BlockPos, Direction>> out = new ArrayList<>();
        for (int k = 0; k < 720; k++) {
            double a = -Math.PI / 2 + k * Math.PI / 360;
            for (double r = DECK - 0.5; r > DECK - 4; r -= 0.25) { // the first free place in front of the edge
                BlockPos p = c.offset((int) Math.round(Math.cos(a) * r), BANNERS, (int) Math.round(Math.sin(a) * r));
                if (!level.isEmptyBlock(p)) continue;
                double dx = p.getX() - c.getX(), dz = p.getZ() - c.getZ();
                Direction out1 = Math.abs(dx) > Math.abs(dz) ? dx > 0 ? Direction.EAST : Direction.WEST : dz > 0 ? Direction.SOUTH : Direction.NORTH;
                if (!level.getBlockState(p.relative(out1)).isFaceSturdy(level, p.relative(out1), out1.getOpposite())) break;
                if (out.isEmpty() || !out.get(out.size() - 1).getKey().equals(p)) out.add(Map.entry(p, out1.getOpposite()));
                break;
            }
        }
        return out;
    }

    void banner(BlockPos p, Direction facing, net.minecraft.world.item.ItemStack st) {
        var color = ((net.minecraft.world.item.BannerItem) st.getItem()).getColor();
        Block b = BuiltInRegistries.BLOCK.get(ResourceLocation.withDefaultNamespace(color.getName() + "_wall_banner"));
        if (!(b instanceof WallBannerBlock)) return;
        BlockState s = b.defaultBlockState().setValue(WallBannerBlock.FACING, facing);
        level.setBlock(p, s, Block.UPDATE_ALL);
        if (level.getBlockEntity(p) instanceof BannerBlockEntity be) {
            be.applyComponentsFromItemStack(st);
            be.setChanged();
            level.sendBlockUpdated(p, s, s, Block.UPDATE_CLIENTS);
        }
    }
}
