package com.clayarena;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.VoxelShape;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * The arena as the streamer built it, read from the world: seats (the tops of smooth sandstone blocks, never the slabs),
 * the corridor doors (black concrete doorways), the red and blue waiting rooms (the wool behind the TVs) and the
 * iron-bar gates between the rooms and the floor.
 */
public final class Venue {
    public final List<Vec3> seats = new ArrayList<>();
    /** Where a soldier steps out of each corridor door. */
    public final List<Vec3> doors = new ArrayList<>();
    /** White concrete doorways: where fighters leave for (and come back from) the wool. */
    public final List<Vec3> fighterDoors = new ArrayList<>();
    /** Standing spots on the red (0) and blue (1) wool. */
    public final Vec3[] pads = new Vec3[2];
    /** A spot on the arena floor just past each side's gate. */
    public final Vec3[] entry = new Vec3[2];
    /** The iron bars of each side's gate. */
    @SuppressWarnings("unchecked")
    public final List<BlockPos>[] gates = new List[]{new ArrayList<BlockPos>(), new ArrayList<BlockPos>()};
    public int minSeatY = Integer.MAX_VALUE, maxSeatY = Integer.MIN_VALUE;
    public int slabSeats;
    /** The front of the crowd: seats on the ledge of the entrance under the TV with the diamond block (also in seats). */
    public final List<Vec3> front = new ArrayList<>();
    /** The middle of the front; null when there is no diamond block TV. */
    public Vec3 frontMid;
    /** Each side's gate (red, blue). */
    private final boolean[] open = new boolean[2];

    public boolean walkable() {
        return !doors.isEmpty() && pads[0] != null && pads[1] != null && entry[0] != null && entry[1] != null;
    }

    public String describe() {
        return seats.size() + " seats (" + slabSeats + " on slabs, " + front.size() + " at the front" + (frontMid == null ? ", no diamond block TV" : "") + "), " + doors.size() + " doors, " + fighterDoors.size() + " fighter doors, pads " + (pads[0] != null) + "/" + (pads[1] != null)
                + ", gates " + gates[0].size() + "/" + gates[1].size() + " bars";
    }

    public static Venue scan(ServerLevel level, BlockPos c, int r, ArenaConfig cfg) {
        Venue v = new Venue();
        int h = r + 22;
        List<BlockPos> black = new ArrayList<>(), white = new ArrayList<>(), red = new ArrayList<>(), blue = new ArrayList<>(), bars = new ArrayList<>();
        BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos();
        for (int y = c.getY() - 6; y <= c.getY() + 16; y++) {
            for (int x = c.getX() - h; x <= c.getX() + h; x++) {
                for (int z = c.getZ() - h; z <= c.getZ() + h; z++) {
                    p.set(x, y, z);
                    BlockState s = level.getBlockState(p);
                    if (s.isAir()) continue;
                    Block b = s.getBlock();
                    if (b == Blocks.SMOOTH_SANDSTONE) {
                        if (passable(level, p.above())) {
                            // a block seats several soldiers side by side, along the row (across the line to the centre)
                            double toX = c.getX() - x, toZ = c.getZ() - z;
                            boolean rowAlongX = Math.abs(toZ) >= Math.abs(toX);
                            int perBlock = Math.max(1, cfg.seatsPerBlock);
                            for (int sk = 0; sk < perBlock; sk++) {
                                double off = perBlock == 1 ? 0 : (sk - (perBlock - 1) / 2.0) / perBlock;
                                v.seats.add(new Vec3(x + 0.5 + (rowAlongX ? off : 0), y + 1, z + 0.5 + (rowAlongX ? 0 : off)));
                            }
                            v.minSeatY = Math.min(v.minSeatY, y + 1);
                            v.maxSeatY = Math.max(v.maxSeatY, y + 1);
                        }
                    } else if (b instanceof net.minecraft.world.level.block.SlabBlock
                            && s.getValue(net.minecraft.world.level.block.SlabBlock.TYPE) == net.minecraft.world.level.block.state.properties.SlabType.BOTTOM
                            && !net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(b).getPath().contains("deepslate")) {
                        // half slabs in the stands seat soldiers too; the corridors' deepslate slabs don't
                        if (passable(level, p.above())) {
                            double toX = c.getX() - x, toZ = c.getZ() - z;
                            boolean rowAlongX = Math.abs(toZ) >= Math.abs(toX);
                            int perBlock = Math.max(1, cfg.seatsPerBlock);
                            for (int sk = 0; sk < perBlock; sk++) {
                                double off = perBlock == 1 ? 0 : (sk - (perBlock - 1) / 2.0) / perBlock;
                                v.seats.add(new Vec3(x + 0.5 + (rowAlongX ? off : 0), y + 0.5, z + 0.5 + (rowAlongX ? 0 : off)));
                            }
                            v.slabSeats += perBlock;
                            v.minSeatY = Math.min(v.minSeatY, y);
                            v.maxSeatY = Math.max(v.maxSeatY, y + 1);
                        }
                    } else if (b == Blocks.BLACK_CONCRETE) black.add(p.immutable());
                    else if (b == Blocks.WHITE_CONCRETE) white.add(p.immutable());
                    else if (b == Blocks.RED_WOOL) red.add(p.immutable());
                    else if (b == Blocks.BLUE_WOOL) blue.add(p.immutable());
                    else if (isGate(b)) {
                        bars.add(p.immutable());
                        cfg.gateBlock = net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(b).toString();
                    }
                }
            }
        }
        // gates: remember the bars (they are removed while open), or use the remembered ones
        if (!bars.isEmpty()) {
            cfg.gateBars = new ArrayList<>();
            for (BlockPos b : bars) cfg.gateBars.add(new int[]{b.getX(), b.getY(), b.getZ()});
        } else if (cfg.gateBars != null) {
            for (int[] a : cfg.gateBars) if (a != null && a.length == 3) bars.add(new BlockPos(a[0], a[1], a[2]));
            v.open[0] = v.open[1] = !bars.isEmpty(); // left open (a restart mid-match): closing puts them back
        }
        if (cfg.gateBlock != null) {
            Block gb = net.minecraft.core.registries.BuiltInRegistries.BLOCK.get(net.minecraft.resources.ResourceLocation.tryParse(cfg.gateBlock));
            if (gb != null && isGate(gb)) v.gateBlock = gb;
        }
        v.pads[0] = pad(red);
        v.pads[1] = pad(blue);
        // doors: black concrete doorways (at least two blocks tall; the one-block ceilings over the wool are not doors)
        Vec3 center = Vec3.atBottomCenterOf(c);
        v.doors.addAll(doorways(level, black, center));
        // white concrete doorways: the fighters' way to and from the wool, out of sight
        v.fighterDoors.addAll(doorways(level, white, center));
        // gates: each bar cluster belongs to the nearer wool
        gates(v, bars, center);
        v.findFront(level, c, h, cfg);
        return v;
    }

    /**
     * The front of the crowd: the entrance under the TV with a diamond block on it. Its ledge, the
     * block closest to the arena in every column of the opening, gets seats of its own.
     */
    private void findFront(ServerLevel level, BlockPos c, int h, ArenaConfig cfg) {
        if (seats.isEmpty()) return;
        Vec3 tv = null;
        for (BlockPos p : BlockPos.betweenClosed(c.offset(-h, -6, -h), c.offset(h, 32, h))) {
            if (!level.getBlockState(p).is(Blocks.DIAMOND_BLOCK)) continue;
            for (Direction d : Direction.values()) {
                if (!isTv(level, p.relative(d))) continue;
                // the whole screen: every TV joined to this one
                Set<BlockPos> seen = new HashSet<>();
                ArrayDeque<BlockPos> q = new ArrayDeque<>();
                q.add(p.relative(d));
                seen.add(p.relative(d));
                while (!q.isEmpty() && seen.size() < 400) {
                    BlockPos b = q.poll();
                    for (Direction e : Direction.values()) {
                        BlockPos n = b.relative(e);
                        if (!seen.contains(n) && isTv(level, n)) {
                            seen.add(n);
                            q.add(n);
                        }
                    }
                }
                tv = mid(new ArrayList<>(seen));
                break;
            }
            if (tv != null) break;
        }
        if (tv == null) return;
        double dx = tv.x - (c.getX() + 0.5), dz = tv.z - (c.getZ() + 0.5);
        Direction out = Math.abs(dx) > Math.abs(dz) ? (dx > 0 ? Direction.EAST : Direction.WEST) : (dz > 0 ? Direction.SOUTH : Direction.NORTH);
        Direction side = out.getClockWise();
        int far = (int) Math.round(Math.max(Math.abs(dx), Math.abs(dz)));
        BlockPos mid = BlockPos.containing(out.getAxis() == Direction.Axis.X ? c.getX() : tv.x, 0, out.getAxis() == Direction.Axis.X ? tv.z : c.getZ());
        int perBlock = Math.max(1, cfg.seatsPerBlock);
        for (int s = -3; s <= 3; s++) {
            column:
            for (int o = 3; o <= far; o++) {
                for (int y = minSeatY; y >= minSeatY - 1; y--) {
                    BlockPos b = mid.relative(side, s).relative(out, o).atY(y);
                    BlockState st = level.getBlockState(b);
                    if (st.is(Blocks.BARRIER) || isTv(level, b) || !passable(level, b.above())) continue;
                    // how high it is on the arena's side (the low half of a stair)
                    double px = 0.5 - out.getStepX() * 0.2, pz = 0.5 - out.getStepZ() * 0.2, top = -1;
                    for (var box : st.getCollisionShape(level, b).toAabbs()) {
                        if (px >= box.minX && px <= box.maxX && pz >= box.minZ && pz <= box.maxZ) top = Math.max(top, box.maxY);
                    }
                    if (top <= 0) continue;
                    if (net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(st.getBlock()).getPath().startsWith("smooth_sandstone")) break column; // the stands' own seats
                    for (int k = 0; k < perBlock; k++) {
                        double off = perBlock == 1 ? 0 : (k - (perBlock - 1) / 2.0) / perBlock;
                        front.add(new Vec3(b.getX() + px + side.getStepX() * off, y + top, b.getZ() + pz + side.getStepZ() * off));
                    }
                    break column;
                }
            }
        }
        Vec3 sum = Vec3.ZERO;
        if (front.isEmpty()) { // no ledge: the seat closest to under the TV
            for (Vec3 s : seats) if (sum == Vec3.ZERO || s.distanceToSqr(tv) < sum.distanceToSqr(tv)) sum = s;
            frontMid = sum;
            return;
        }
        for (Vec3 s : front) sum = sum.add(s);
        frontMid = sum.scale(1.0 / front.size());
        seats.addAll(front);
    }

    private static boolean isTv(ServerLevel level, BlockPos p) {
        BlockState s = level.getBlockState(p);
        return !s.isAir() && net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(s.getBlock()).getPath().contains("television");
    }

    /** Every seat as x, y, z and how far it is from the front of the crowd (for {@link CrowdMood}). */
    public static double[][] grid(List<Vec3> seats, Vec3 frontMid, int frontSeats, Vec3 fallback) {
        double low = Double.MAX_VALUE;
        for (Vec3 s : seats) low = Math.min(low, s.y);
        Vec3 f = frontMid != null ? frontMid : fallback;
        double[][] g = new double[seats.size()][];
        for (int i = 0; i < g.length; i++) {
            Vec3 s = seats.get(i);
            double d = Math.sqrt((s.x - f.x) * (s.x - f.x) + (s.z - f.z) * (s.z - f.z));
            // the front itself fills from its middle; then the seats next to it, and every row up is further back
            g[i] = new double[]{s.x, s.y, s.z, i >= g.length - frontSeats ? d * 0.3 : 1 + d * 0.8 + (s.y - low) * 2};
        }
        return g;
    }

    /** Iron bars, or the streamer's copper grates. */
    static boolean isGate(Block b) {
        if (b == Blocks.IRON_BARS) return true;
        return net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(b).getPath().endsWith("copper_grate");
    }

    /** Where a soldier steps out of each doorway (a block cluster at least two tall). */
    private static List<Vec3> doorways(ServerLevel level, List<BlockPos> blocks, Vec3 center) {
        List<Vec3> out = new ArrayList<>();
        for (List<BlockPos> cl : clusters(blocks)) {
            int lo = Integer.MAX_VALUE, hi = Integer.MIN_VALUE;
            for (BlockPos b : cl) {
                lo = Math.min(lo, b.getY());
                hi = Math.max(hi, b.getY());
            }
            if (hi - lo < 1) continue;
            Vec3 best = null;
            double bd = Double.MAX_VALUE;
            for (BlockPos b : cl) {
                if (b.getY() != lo) continue;
                for (Direction d : Direction.Plane.HORIZONTAL) {
                    BlockPos n = b.relative(d);
                    Vec3 spot = standOn(level, n);
                    if (spot == null) continue;
                    double dd = spot.distanceToSqr(center);
                    if (dd < bd) {
                        bd = dd;
                        best = spot;
                    }
                }
            }
            if (best != null) out.add(best);
        }
        return out;
    }

    private static void gates(Venue v, List<BlockPos> bars, Vec3 center) {
        for (List<BlockPos> cl : clusters(bars)) {
            Vec3 mid = mid(cl);
            int side = v.pads[0] == null ? 1 : v.pads[1] == null ? 0 : (mid.distanceToSqr(v.pads[0]) <= mid.distanceToSqr(v.pads[1]) ? 0 : 1);
            v.gates[side].addAll(cl);
            // the floor just past the bars, on the arena side, a step toward the middle
            int lo = Integer.MAX_VALUE;
            for (BlockPos b : cl) lo = Math.min(lo, b.getY());
            double sx = 0, sz = 0;
            int n = 0;
            for (BlockPos b : cl) {
                if (b.getY() != lo) continue;
                BlockPos best = null;
                double bd = Double.MAX_VALUE;
                for (Direction d : Direction.Plane.HORIZONTAL) {
                    BlockPos nb = b.relative(d);
                    if (cl.contains(nb)) continue;
                    double dd = Vec3.atCenterOf(nb).distanceToSqr(center.x, Vec3.atCenterOf(nb).y, center.z);
                    if (dd < bd) {
                        bd = dd;
                        best = nb;
                    }
                }
                if (best != null) {
                    sx += best.getX() + 0.5;
                    sz += best.getZ() + 0.5;
                    n++;
                }
            }
            if (n > 0) {
                Vec3 in = new Vec3(sx / n, lo, sz / n);
                Vec3 toC = new Vec3(center.x - in.x, 0, center.z - in.z);
                double len = toC.length();
                if (len > 1e-3) in = in.add(toC.scale(Math.min(2.0, len * 0.4) / len));
                v.entry[side] = in;
            }
        }
    }

    /** The block the gates are made of (iron bars, or the streamer's waxed oxidized copper grates). */
    public Block gateBlock = Blocks.IRON_BARS;

    /** Opens (removes) or closes (puts back) the gate blocks. */
    public void setOpen(ServerLevel level, boolean open) {
        for (int side = 0; side < 2; side++) setOpen(level, side, open);
    }

    /** One side's gate only (King of the Castle lets challengers in through the blue one). */
    public void setOpen(ServerLevel level, int side, boolean open) {
        if (this.open[side] == open) return;
        this.open[side] = open;
        List<BlockPos> g = gates[side];
        for (BlockPos b : g) {
            if (open) {
                if (isGate(level.getBlockState(b).getBlock())) level.setBlock(b, Blocks.AIR.defaultBlockState(), 3);
            } else if (level.getBlockState(b).isAir()) {
                level.setBlock(b, gateBlock.defaultBlockState(), 3);
            }
        }
        if (!open) for (BlockPos b : g) {
            BlockState s = level.getBlockState(b);
            if (s.is(Blocks.IRON_BARS)) level.setBlock(b, Block.updateFromNeighbourShapes(s, level, b), 3);
        }
    }

    /** The fighters' doorway (white concrete) closest to a spot; the corridor doors if there are none. */
    public Vec3 fighterDoor(Vec3 from) {
        Vec3 best = null;
        double bd = Double.MAX_VALUE;
        for (Vec3 d : fighterDoors) {
            double dd = d.distanceToSqr(from);
            if (dd < bd) {
                bd = dd;
                best = d;
            }
        }
        return best != null ? best : nearestDoor(from);
    }

    public boolean isOpen() { return open[0] || open[1]; }

    /** Forces the next setOpen to act (after a restart the world may hold either state). */
    public void forget() { for (int i = 0; i < 2; i++) open[i] = !open[i]; }

    public Vec3 nearestDoor(Vec3 from) {
        Vec3 best = null;
        double bd = Double.MAX_VALUE;
        for (Vec3 d : doors) {
            double dd = d.distanceToSqr(from);
            if (dd < bd) {
                bd = dd;
                best = d;
            }
        }
        return best;
    }

    private static boolean passable(ServerLevel level, BlockPos p) {
        return level.getBlockState(p).getCollisionShape(level, p).isEmpty();
    }

    /** Where a soldier stands in or on this block: on a slab in it, or on the floor under it. Null if there is no room. */
    private static Vec3 standOn(ServerLevel level, BlockPos n) {
        BlockState s = level.getBlockState(n);
        VoxelShape shape = s.getCollisionShape(level, n);
        if (!shape.isEmpty()) {
            double top = shape.max(Direction.Axis.Y);
            if (top <= 0.55 && passable(level, n.above())) return new Vec3(n.getX() + 0.5, n.getY() + top, n.getZ() + 0.5);
            return null;
        }
        if (!passable(level, n.above()) && !passable(level, n)) return null;
        BlockPos below = n.below();
        VoxelShape bs = level.getBlockState(below).getCollisionShape(level, below);
        if (bs.isEmpty()) return null;
        return new Vec3(n.getX() + 0.5, below.getY() + bs.max(Direction.Axis.Y), n.getZ() + 0.5);
    }

    private static Vec3 pad(List<BlockPos> wool) {
        if (wool.isEmpty()) return null;
        // the biggest cluster, standing on top of it
        List<BlockPos> best = null;
        for (List<BlockPos> cl : clusters(wool)) if (best == null || cl.size() > best.size()) best = cl;
        Vec3 m = mid(best);
        int top = Integer.MIN_VALUE;
        for (BlockPos b : best) top = Math.max(top, b.getY());
        return new Vec3(m.x, top + 1, m.z);
    }

    private static Vec3 mid(List<BlockPos> cl) {
        double x = 0, y = 0, z = 0;
        for (BlockPos b : cl) {
            x += b.getX() + 0.5;
            y += b.getY();
            z += b.getZ() + 0.5;
        }
        return new Vec3(x / cl.size(), y / cl.size(), z / cl.size());
    }

    private static List<List<BlockPos>> clusters(List<BlockPos> all) {
        Set<BlockPos> left = new HashSet<>(all);
        List<List<BlockPos>> out = new ArrayList<>();
        while (!left.isEmpty()) {
            BlockPos start = left.iterator().next();
            left.remove(start);
            List<BlockPos> cl = new ArrayList<>();
            ArrayDeque<BlockPos> q = new ArrayDeque<>();
            q.add(start);
            while (!q.isEmpty()) {
                BlockPos b = q.poll();
                cl.add(b);
                for (Direction d : Direction.values()) {
                    BlockPos n = b.relative(d);
                    if (left.remove(n)) q.add(n);
                }
            }
            out.add(cl);
        }
        return out;
    }
}
