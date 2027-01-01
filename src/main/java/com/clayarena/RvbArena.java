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
import net.minecraft.world.level.block.LeavesBlock;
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
 * The Red vs Blue stadium: the old arena three times bigger, far away from it. A plains battlefield in the
 * middle, two storeys of stands all the way round, four giant TVs on the rim and the old arena's banners on the wall.
 * Everything is worked out from the place (dx, dy, dz) around the centre, so it is the same every time. dy 0 is where
 * soldiers stand on flat ground. Built once, one chunk a tick; after that the world's copy counts and stays as it is.
 */
final class RvbArena {
    /** Which stadium this builds. An older one that stands is left alone (the streamer builds in it by hand); only /arena rvb rebuild puts a new one there. */
    static final int VERSION = 6;
    static final int FIELD = 24, OUTER = 52, LOW = -6, HIGH = 53;
    /** One giant TV: this many blocks wide and high, how far from the middle, and its lowest row. */
    /** The row the banners hang from. */
    static final int BANNERS = 17, GATE = 25;
    static final int TV = 21, TV_AT = 48, TV_LOW = 29;
    private static final double WALL = 24.5, LOWER = 26.5, CONCOURSE = 36.5, BACK = 42.5, DECK = 35, RIM = 49.5, END = 51.5;
    /** Hills: dx, dz, width, height. The two halves are the same, turned around. */
    private static final double[][] HILLS = {{-9, 8, 4.6, 2.3}, {9, -8, 4.6, 2.3}, {4, 15, 3.6, 1.3}, {-4, -15, 3.6, 1.3}};
    private static final int[][] TREES = {{-16, -9}, {16, 9}, {-14, 14}, {6, -19}, {-19, 4}, {19, -4}};
    private static final int[][] ROCKS = {{-7, -5}, {7, 5}, {13, 15}, {-13, -15}};

    private final ServerLevel level;
    final BlockPos c;
    private final List<int[]> chunks = new ArrayList<>();
    private int at;

    RvbArena(ServerLevel level, BlockPos c) {
        this.level = level;
        this.c = c;
        for (int x = (c.getX() - OUTER) >> 4; x <= (c.getX() + OUTER) >> 4; x++)
            for (int z = (c.getZ() - OUTER) >> 4; z <= (c.getZ() + OUTER) >> 4; z++) chunks.add(new int[]{x, z});
    }

    // ---- where things are --------------------------------------------------------------------------------------

    /** How many blocks the ground is above flat. */
    static int hill(double dx, double dz) {
        double h = 0;
        for (double[] k : HILLS) h = Math.max(h, k[3] * Math.exp(-((dx - k[0]) * (dx - k[0]) + (dz - k[1]) * (dz - k[1])) / (2 * k[2] * k[2])));
        return Math.hypot(dx, dz) > FIELD - 2 ? 0 : (int) Math.floor(h);
    }

    /** The biome on the field; null while the stadium is being built. */
    RvbLand land;

    /** The same for the biome that is there now. */
    int top(int dx, int dz) { return land == null ? hill(dx, dz) : land.height(dx, dz); }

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
        double plan = from > c.getY() + 15 ? from : floor(x, z); // (the second storey: inside its outer wall there is no floor)
        return stand(x, z, (int) Math.round(from), 1, 5, plan);
    }

    boolean free(Vec3 p) {
        BlockPos b = BlockPos.containing(p);
        return level.getBlockState(b).getCollisionShape(level, b).isEmpty() && level.getBlockState(b.above()).getCollisionShape(level, b.above()).isEmpty();
    }

    /** Behind the trees and rocks, for "!hide". */
    List<Vec3> hides() {
        List<Vec3> out = new ArrayList<>();
        for (int[][] all : new int[][][]{TREES, ROCKS}) for (int[] t : all) {
            around(out, t[0], t[1], all == TREES ? 1.2 : 2.3);
        }
        return out;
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
        for (int row = 0; row < 7; row++) { // the second storey, for very many viewers
            double r = DECK + 2 * row + 1.2;
            int y = 18 + row, n = (int) (r * 2 * Math.PI / 0.8);
            for (int k = 0; k < n; k++) {
                double a = -Math.PI / 2 + (k % 2 == 0 ? 1 : -1) * (k + 1) / 2 * 2 * Math.PI / n;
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
        return Math.abs(k - Math.rint(k)) < 0.055;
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
        if (Math.abs(dx) > 20 && Math.abs(dz) <= 9 && r < CONCOURSE - 1 && inPit) return c.getY();
        if (r <= LOWER) return c.getY() + 6;
        return c.getY() + (r <= CONCOURSE ? 6 + Math.min(4, (int) ((r - LOWER) / 2)) : 10);
    }

    /** Set while a way through the pit is asked about: the tunnels lie under the seats. */
    boolean inPit;

    /** The grate of a team's gate: this many of its three rows are pulled up. */
    void gate(int team, int up) {
        int dx = team == 0 ? -GATE : GATE;
        for (int dy = 0; dy < 3; dy++) for (int dz = -2; dz <= 2; dz++) {
            BlockPos p = c.offset(dx, dy, dz);
            BlockState s = (dy < up ? Blocks.AIR : Blocks.WAXED_OXIDIZED_COPPER_GRATE).defaultBlockState();
            if (level.getBlockState(p) != s) level.setBlock(p, s, Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
        }
    }

    Vec3 gateAt(int team) { return middle().add(team == 0 ? -GATE : GATE, 0, 0); }

    /** Blown to pieces. (Physics Mod lets the pieces fly.) */
    void blowOpen(int team) {
        int dx = team == 0 ? -GATE : GATE;
        for (int dy = 0; dy < 3; dy++) for (int dz = -2; dz <= 2; dz++) {
            BlockPos p = c.offset(dx, dy, dz);
            if (level.getBlockState(p).isAir()) set(dx, dy, dz, Blocks.WAXED_OXIDIZED_COPPER_GRATE.defaultBlockState());
            level.destroyBlock(p, false);
        }
    }

    /** How high the way to this seat begins. */
    double start(Vec3 seat, Vec3 first) { return seat.y > c.getY() + 15 ? c.getY() + 24 : floor(first.x, first.z); }

    /** The way from the corridor behind the nearest door to a seat: through the door, down the stairs, along the row. */
    List<Vec3> way(Vec3 seat) {
        double dx = seat.x - c.getX() - 0.5, dz = seat.z - c.getZ() - 0.5, r = Math.hypot(dx, dz), s = Math.toDegrees(Math.atan2(dz, dx));
        double stairs = Math.rint(s / 30) * 30, side = s >= stairs ? 1 : -1, door = stairs + side * 7.5;
        if (seat.y > c.getY() + 15) { // the second storey has no doors: out of the outer wall at the top of the stairs
            List<Vec3> up = new ArrayList<>(List.of(polar(stairs, 50.6), polar(stairs, r - 0.7)));
            for (double a = 5; a < Math.abs(s - stairs); a += 5) up.add(polar(stairs + side * a, r - 0.7));
            up.add(seat);
            return up;
        }
        List<Vec3> out = new ArrayList<>(List.of(polar(door + side * 6, 45.6), polar(door, 45.6), polar(door, 40), polar(stairs + side * 4.5, 36), polar(stairs + side, 33.5)));
        out.removeIf(p -> Math.hypot(p.x - c.getX() - 0.5, p.z - c.getZ() - 0.5) < r);
        out.add(polar(stairs, r - 0.7));
        for (double a = 5; a < Math.abs(s - stairs); a += 5) out.add(polar(stairs + side * a, r - 0.7));
        out.add(seat);
        return out;
    }

    /** The place on the seats just behind somebody who walks along a row. */
    Vec3 behind(Vec3 p) {
        double dx = p.x - c.getX() - 0.5, dz = p.z - c.getZ() - 0.5, r = Math.hypot(dx, dz);
        return polar(Math.toDegrees(Math.atan2(dz, dx)), r + 0.7);
    }

    /** A walk through the stands: along the row, as far as detour (degrees), by the next stairs to the other row, and to the seat. Everybody keeps to one side. */
    List<Vec3> stroll(Vec3 from, Vec3 to, double detour) {
        double x = c.getX() + 0.5, z = c.getZ() + 0.5;
        double a = Math.toDegrees(Math.atan2(from.z - z, from.x - x)), b = Math.toDegrees(Math.atan2(to.z - z, to.x - x));
        double r = Math.hypot(from.x - x, from.z - z) - 0.7, q = Math.hypot(to.x - x, to.z - z) - 0.7, turn = a + detour;
        List<Vec3> out = new ArrayList<>(List.of(polar(a, r)));
        if (Math.abs(r - q) > 0.5) {
            along(out, a, turn, r);
            double stairs = Math.rint(turn / 30) * 30, lane = (q > r ? 1 : -1) * 0.3;
            along(out, turn, stairs + lane, r);
            out.add(polar(stairs + lane, q));
            turn = stairs + lane;
        } else along(out, a, turn, r);
        along(out, turn, turn + Math.IEEEremainder(b - turn, 360), q);
        out.add(to);
        return out;
    }

    /** Along a row, the ones going one way a little in front of the others. */
    private void along(List<Vec3> out, double a, double b, double r) {
        double way = Math.signum(b - a), lane = r + way * 0.15;
        for (double k = 0; k < Math.abs(b - a); k += 4) out.add(polar(a + way * k, lane));
        out.add(polar(b, lane));
    }

    /** From the k-th place in the room behind a team's gate out onto the field. */
    List<Vec3> march(int team, int k, double spread) {
        int f = team == 0 ? -1 : 1, side = k % 2 == 0 ? 1 : -1;
        Vec3 m = middle();
        double lane = ((k / 2) % 4 - 1.5) * 0.9;
        return List.of(m.add(f * (31.2 + k / 2 % 4), 0, side * (3.6 + k / 8 % 5)), m.add(f * 31, 0, lane), m.add(f * 23, 0, lane), m.add(f * (17 + Math.abs(lane)), 0, spread));
    }

    /** From anywhere on the field out through a team's gate (-1: the nearer one). */
    List<Vec3> exit(Vec3 from, int team) {
        Vec3 m = middle();
        int f = team == 0 || team < 0 && from.x < m.x ? -1 : 1, side = from.z < m.z ? -1 : 1;
        double lane = Math.max(-1.4, Math.min(1.4, (from.z - m.z) * 0.12));
        return List.of(m.add(f * 21, 0, lane * 1.6), m.add(f * 31, 0, lane), m.add(f * 32, 0, side * 5));
    }

    /** Four cameras low on the wall, four up on the edge of the second storey. */
    List<Vec3> cameras() {
        List<Vec3> out = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            double a = Math.PI / 8 + i * Math.PI / 4, r = i % 2 == 0 ? 25.5 : 33.5;
            out.add(new Vec3(c.getX() + 0.5 + Math.cos(a) * r, c.getY() + (i % 2 == 0 ? 8 : 19.5), c.getZ() + 0.5 + Math.sin(a) * r));
        }
        return out;
    }

    /** Where the streamer starts: over the south wall, the whole field in front. */
    Vec3 view() { return middle().add(0, 13, 27); }

    // ---- the blocks --------------------------------------------------------------------------------------------

    private static int hash(int x, int z) {
        int h = x * 374761393 + z * 668265263;
        h = (h ^ (h >>> 13)) * 1274126177;
        return (h ^ (h >>> 16)) & 0x7fffffff;
    }

    private static BlockState team(int dx, Block red, Block blue, Block none) {
        return (dx < -4 ? red : dx > 4 ? blue : none).defaultBlockState();
    }

    /** What stands at this place; null = nothing. */
    private static BlockState at(int dx, int dy, int dz) {
        double r = Math.hypot(dx, dz), a = Math.atan2(dz, dx);
        if (r > END) return null;
        int noise = hash(dx * 31 + dy, dz);
        BlockState brick = (noise % 11 == 0 ? Blocks.CRACKED_STONE_BRICKS : noise % 13 == 0 ? Blocks.MOSSY_STONE_BRICKS : Blocks.STONE_BRICKS).defaultBlockState();
        if (r <= WALL) { // the battlefield
            int top = hill(dx, dz) - 1;
            if (dy == top) return Blocks.GRASS_BLOCK.defaultBlockState();
            if (dy < top) return dy > top - 3 ? Blocks.DIRT.defaultBlockState() : dy >= -5 ? Blocks.STONE.defaultBlockState() : null;
            if (dy != top + 1 || r > WALL - 1) return null;
            int k = hash(dx, dz) % 100;
            if (r < 17 && k < 10) return null; // a flower is taller than a soldier: none where they fight
            return k < 5 ? Blocks.SHORT_GRASS.defaultBlockState() : k == 7 ? Blocks.DANDELION.defaultBlockState() : k == 8 ? Blocks.OXEYE_DAISY.defaultBlockState()
                    : k == 9 ? Blocks.CORNFLOWER.defaultBlockState() : null;
        }
        double gate = Math.abs(dz);
        if (r <= LOWER) { // the wall around it, with the two teams' gates
            if (dy < -5 || dy > 5) return null;
            if (Math.abs(dx) > 20 && gate <= 3 && dy >= 0 && dy <= 4) // the grate goes up and down (gate)
                return gate <= 2 && dy <= 3 ? dy == 3 || Math.abs(dx) == GATE ? Blocks.WAXED_OXIDIZED_COPPER_GRATE.defaultBlockState() : null : (dx < 0 ? Blocks.RED_CONCRETE : Blocks.BLUE_CONCRETE).defaultBlockState();
            if (dy == 5) return Blocks.POLISHED_ANDESITE.defaultBlockState();
            if (dy == 4) return team(dx, Blocks.RED_CONCRETE, Blocks.BLUE_CONCRETE, Blocks.CHISELED_STONE_BRICKS);
            if (dy == 3 && Math.floorMod((int) Math.round(Math.toDegrees(a)), 12) < 2) return Blocks.SEA_LANTERN.defaultBlockState();
            return (noise % 4 == 0 ? Blocks.ANDESITE : Blocks.STONE).defaultBlockState();
        }
        if (r <= CONCOURSE && dy <= 10) { // first storey
            int row = Math.min(4, (int) ((r - LOWER) / 2)), top = 5 + row;
            if (dy < -5 || dy > top) return null;
            // behind the gates: a tunnel under the seats, and a room to both sides of its end where nobody on the field can see in
            boolean room = Math.abs(dx) >= 30 && gate <= 9 && r < CONCOURSE - 1;
            if (Math.abs(dx) > 20 && dy >= -1 && dy <= 4 && (gate <= 2 || room)) {
                if (dy == -1) return Blocks.POLISHED_ANDESITE.defaultBlockState();
                if (dy == 4) return (gate == 0 && Math.abs(dx) == 28 || gate == 6 ? Blocks.SEA_LANTERN : Blocks.STONE_BRICKS).defaultBlockState();
                return null;
            }
            if (dy == top) return aisle(a) ? Blocks.POLISHED_ANDESITE.defaultBlockState()
                    : (LOWER + 2 * row + 1 > r ? Blocks.CUT_SANDSTONE : Blocks.SMOOTH_SANDSTONE).defaultBlockState();
            return dy == top - 1 ? brick : Blocks.STONE.defaultBlockState();
        }
        // the edge of the second storey, its pillars and the team colours hanging from it
        double turn = Math.toDegrees(a) / 15, off = Math.abs(turn - Math.rint(turn)) * 15 * Math.PI / 180 * r;
        if (r > DECK && r <= DECK + 2 && dy >= 10 && dy <= 15 && off < 0.9 && r > CONCOURSE - 1.2)
            return dy == 10 || dy == 15 ? Blocks.CHISELED_STONE_BRICKS.defaultBlockState() : Blocks.POLISHED_ANDESITE.defaultBlockState();
        if (r > DECK - 1 && r <= DECK) {
            if (dy >= 16 && dy <= 17) return dy == 16 ? team(dx, Blocks.RED_CONCRETE, Blocks.BLUE_CONCRETE, Blocks.CHISELED_STONE_BRICKS) : Blocks.POLISHED_ANDESITE.defaultBlockState();
            return null; // the banners hang here
        }
        if (r > DECK && r <= RIM && dy >= 15) { // second storey
            int row = Math.min(6, (int) ((r - DECK) / 2)), top = 17 + row;
            if (dy > top || dy < Math.max(16, top - 2)) return null;
            if (dy == top) return aisle(a) ? Blocks.POLISHED_ANDESITE.defaultBlockState()
                    : (DECK + 2 * row + 1 > r ? Blocks.CUT_SANDSTONE : Blocks.SMOOTH_SANDSTONE).defaultBlockState();
            if (dy == 16 && row < 4 && row > 0 && off < 0.6 && Math.abs(r - 39.5) < 0.6) return Blocks.SEA_LANTERN.defaultBlockState();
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
        for (int[] t : TREES) tree(t[0], t[1]);
        for (int[] t : ROCKS) rock(t[0], t[1]);
        tv(Direction.SOUTH, Blocks.GOLD_BLOCK);
        tv(Direction.NORTH, Blocks.DIAMOND_BLOCK);
        tv(Direction.EAST, Blocks.LAPIS_BLOCK);
        tv(Direction.WEST, Blocks.LAPIS_BLOCK);
        // the way back: on the wall in front of the streamer (any button on this block works, wherever it is moved to)
        set(0, 6, 26, Blocks.BLUE_GLAZED_TERRACOTTA.defaultBlockState());
        set(0, 7, 26, Blocks.STONE_BUTTON.defaultBlockState().setValue(net.minecraft.world.level.block.ButtonBlock.FACE, net.minecraft.world.level.block.state.properties.AttachFace.FLOOR));
        set(0, 6, 27, Blocks.OAK_WALL_SIGN.defaultBlockState().setValue(net.minecraft.world.level.block.WallSignBlock.FACING, Direction.SOUTH));
        if (level.getBlockEntity(c.offset(0, 6, 27)) instanceof net.minecraft.world.level.block.entity.SignBlockEntity sign) {
            var t = sign.getFrontText();
            String[] say = {"RED VS BLUE", "back to the", "old arena", "(after the match)"};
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

    private void tree(int dx, int dz) {
        int g = hill(dx, dz), tall = 5 + hash(dx, dz) % 2;
        BlockState leaf = Blocks.OAK_LEAVES.defaultBlockState().setValue(LeavesBlock.PERSISTENT, true).setValue(LeavesBlock.DISTANCE, 1);
        for (int y = tall - 2; y <= tall + 1; y++) {
            int w = y >= tall ? 1 : 2;
            for (int x = -w; x <= w; x++) for (int z = -w; z <= w; z++) {
                if (Math.abs(x) == w && Math.abs(z) == w && (y == tall + 1 || hash(dx + x, dz + z + y) % 2 == 0)) continue;
                set(dx + x, g + y, dz + z, leaf);
            }
        }
        set(dx, g - 1, dz, Blocks.DIRT.defaultBlockState());
        for (int y = 0; y < tall; y++) set(dx, g + y, dz, Blocks.OAK_LOG.defaultBlockState());
    }

    private void rock(int dx, int dz) {
        int[][] at = {{0, 0, 0}, {1, 0, 0}, {0, 0, 1}, {1, 0, 1}, {-1, 0, 0}, {0, 0, -1}, {0, 1, 0}, {1, 1, 0}};
        for (int[] p : at) {
            int x = dx + p[0], z = dz + p[2], k = hash(x + p[1] * 7, z) % 3;
            set(x, hill(dx, dz) + p[1], z, (k == 0 ? Blocks.MOSSY_COBBLESTONE : k == 1 ? Blocks.COBBLESTONE : Blocks.ANDESITE).defaultBlockState());
        }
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
