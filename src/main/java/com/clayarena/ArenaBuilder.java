package com.clayarena;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ButtonBlock;
import net.minecraft.world.level.block.WallSignBlock;
import net.minecraft.world.level.block.entity.SignBlockEntity;
import net.minecraft.world.level.block.entity.SignText;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.AttachFace;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * A stone-and-sandstone gladiator colosseum for a void world, sized for Tiny Soldiers:
 *   - round sandstone fighting floor (radius r) with a low stone-brick wall and an invisible barrier above it
 *   - red and blue gates on the west and east side
 *   - five rising rows of stands where the audience soldiers sit, facing the floor
 *   - a tall outer wall with pillars and lanterns
 *   - south of the arena: the test station, one coloured block per action with a sign and a button on top
 * Nothing flammable and nothing that falls (no sand, gravel or wool), so fire and the Physics Mod have nothing to
 * pull down; the whole area is also protected by the mod (see ClayArena's block and explosion handlers).
 */
public final class ArenaBuilder {
    public static final int TIERS = 5;

    public record Station(String id, Block block, String[] lines) {}

    public record Layout(List<Vec3> seats, Map<BlockPos, String> buttons, BlockPos min, BlockPos max, Vec3 redGate, Vec3 blueGate) {
        public boolean contains(BlockPos p) {
            return p.getX() >= min.getX() && p.getX() <= max.getX() && p.getY() >= min.getY() && p.getY() <= max.getY()
                    && p.getZ() >= min.getZ() && p.getZ() <= max.getZ();
        }
    }

    private ArenaBuilder() {}

    static int outer(int r) { return r + TIERS + 4; }

    static int stationZ(int r) { return outer(r) + 5; }

    /** Where everything is, without building anything (used after a restart as well). */
    public static Layout layout(BlockPos c, int r, List<Station> stations) {
        List<Vec3> seats = new ArrayList<>();
        for (int k = 1; k <= TIERS; k++) {
            List<double[]> row = new ArrayList<>();
            int ring = r + 1 + k;
            for (int dx = -ring - 1; dx <= ring + 1; dx++) {
                for (int dz = -ring - 1; dz <= ring + 1; dz++) {
                    if ((int) Math.round(Math.sqrt(dx * dx + dz * dz)) != ring) continue;
                    row.add(new double[]{Math.atan2(dz, dx), dx, dz});
                }
            }
            row.sort((a, b) -> Double.compare(a[0], b[0]));
            for (double[] s : row) seats.add(new Vec3(c.getX() + 0.5 + s[1], c.getY() + k, c.getZ() + 0.5 + s[2]));
        }
        Map<BlockPos, String> buttons = new LinkedHashMap<>();
        int sz = stationZ(r), n = stations.size();
        for (int i = 0; i < n; i++) {
            int x = c.getX() - (n - 1) + 2 * i;
            buttons.put(new BlockPos(x, c.getY() + 1, c.getZ() + sz), stations.get(i).id());
        }
        int o = outer(r) + 1, half = Math.max(o, n + 2);
        BlockPos min = new BlockPos(c.getX() - half, c.getY() - 3, c.getZ() - o);
        BlockPos max = new BlockPos(c.getX() + half, c.getY() + 14, c.getZ() + sz + 4);
        Vec3 red = new Vec3(c.getX() + 0.5 - (r - 1.5), c.getY(), c.getZ() + 0.5);
        Vec3 blue = new Vec3(c.getX() + 0.5 + (r - 1.5), c.getY(), c.getZ() + 0.5);
        return new Layout(seats, buttons, min, max, red, blue);
    }

    public static int build(ServerLevel level, BlockPos c, int r, List<Station> stations) {
        int placed = 0;
        int o = outer(r);
        for (int dx = -o - 1; dx <= o + 1; dx++) {
            for (int dz = -o - 1; dz <= o + 1; dz++) {
                double d = Math.sqrt(dx * dx + dz * dz);
                if (d > o + 0.5) continue;
                int ring = (int) Math.round(d);
                for (int y = 0; y <= 13; y++) placed += set(level, c.offset(dx, y, dz), Blocks.AIR);
                placed += set(level, c.offset(dx, -2, dz), Blocks.STONE);
                placed += set(level, c.offset(dx, -3, dz), Blocks.STONE);
                if (ring <= r) {
                    Block b = ring <= 1 ? Blocks.CHISELED_SANDSTONE : ring == r ? Blocks.CUT_SANDSTONE
                            : (ring % 3 == 0 ? Blocks.CUT_SANDSTONE : Blocks.SMOOTH_SANDSTONE);
                    placed += set(level, c.offset(dx, -1, dz), b);
                } else if (ring == r + 1) {
                    placed += set(level, c.offset(dx, -1, dz), Blocks.STONE_BRICKS);
                    boolean gate = Math.abs(dz) <= 1 && Math.abs(dx) >= r;
                    Block wall = gate ? (dx < 0 ? Blocks.RED_CONCRETE : Blocks.BLUE_CONCRETE) : Blocks.STONE_BRICKS;
                    placed += set(level, c.offset(dx, 0, dz), wall);
                    placed += set(level, c.offset(dx, 1, dz), gate ? wall : Blocks.CHISELED_STONE_BRICKS);
                    for (int y = 2; y <= 6; y++) placed += set(level, c.offset(dx, y, dz), Blocks.BARRIER);
                } else if (ring <= r + 1 + TIERS) {
                    int k = ring - (r + 1);
                    placed += set(level, c.offset(dx, -1, dz), Blocks.STONE_BRICKS);
                    for (int y = 0; y < k; y++) {
                        Block b = y == k - 1 ? (k % 2 == 0 ? Blocks.SMOOTH_SANDSTONE : Blocks.CUT_SANDSTONE) : Blocks.SANDSTONE;
                        placed += set(level, c.offset(dx, y, dz), b);
                    }
                } else if (ring < o) {
                    // top concourse behind the last row
                    placed += set(level, c.offset(dx, -1, dz), Blocks.STONE_BRICKS);
                    for (int y = 0; y <= TIERS; y++) placed += set(level, c.offset(dx, y, dz), y == TIERS ? Blocks.POLISHED_ANDESITE : Blocks.STONE_BRICKS);
                } else {
                    // outer wall with arches and pillars
                    placed += set(level, c.offset(dx, -1, dz), Blocks.STONE_BRICKS);
                    double a = Math.toDegrees(Math.atan2(dz, dx)) + 360;
                    boolean isPillar = ring == o && (a % 30) < 6;
                    boolean arch = !isPillar && ring == o && (a % 30) > 12 && (a % 30) < 24;
                    int top = isPillar ? 12 : 10;
                    for (int y = 0; y <= top; y++) {
                        if (arch && y >= TIERS + 2 && y <= TIERS + 4) continue;
                        Block b = isPillar ? Blocks.CHISELED_STONE_BRICKS : (y == top ? Blocks.SMOOTH_SANDSTONE : (y % 4 == 3 ? Blocks.CUT_SANDSTONE : Blocks.STONE_BRICKS));
                        placed += set(level, c.offset(dx, y, dz), b);
                    }
                    if (isPillar && (a % 30) < 1.5) placed += set(level, c.offset(dx, top + 1, dz), Blocks.LANTERN);
                }
            }
        }
        // banners of colour over the gates (concrete: not flammable)
        for (int y = 2; y <= 4; y++) {
            placed += set(level, c.offset(-(o), y + TIERS, 0), Blocks.RED_CONCRETE);
            placed += set(level, c.offset(o, y + TIERS, 0), Blocks.BLUE_CONCRETE);
        }
        placed += set(level, c.offset(0, -2, 0), Blocks.GLOWSTONE);
        placed += buildStation(level, c, r, stations);
        return placed;
    }

    /** Rebuilds only the test station (after buttons were added). */
    public static int rebuildStation(ServerLevel level, BlockPos c, int r, List<Station> stations) {
        return buildStation(level, c, r, stations);
    }

    private static int buildStation(ServerLevel level, BlockPos c, int r, List<Station> stations) {
        int placed = 0;
        int n = stations.size(), sz = stationZ(r);
        int half = n + 1;
        // walkway from the arena wall and a platform for the station
        for (int z = outer(r) + 1; z <= sz + 4; z++) {
            int w = z < sz - 2 ? 1 : half;
            for (int dx = -w; dx <= w; dx++) {
                placed += set(level, c.offset(dx, -1, z), z < sz - 2 ? Blocks.STONE_BRICKS : Blocks.POLISHED_ANDESITE);
                placed += set(level, c.offset(dx, -2, z), Blocks.STONE);
                if (z >= sz - 2) for (int y = 0; y <= 3; y++) placed += set(level, c.offset(dx, y, z), Blocks.AIR);
            }
        }
        // a tunnel under the concourse and through the outer wall to the walkway
        for (int dx = -1; dx <= 1; dx++) for (int y = 0; y <= 2; y++) for (int z = r + TIERS + 2; z <= outer(r) + 1; z++) {
            placed += set(level, c.offset(dx, y, z), Blocks.AIR);
        }
        for (int i = 0; i < n; i++) {
            Station s = stations.get(i);
            BlockPos base = new BlockPos(c.getX() - (n - 1) + 2 * i, c.getY(), c.getZ() + sz);
            placed += set(level, base, s.block());
            BlockState button = Blocks.STONE_BUTTON.defaultBlockState()
                    .setValue(ButtonBlock.FACE, AttachFace.FLOOR).setValue(ButtonBlock.FACING, Direction.SOUTH);
            level.setBlock(base.above(), button, Block.UPDATE_ALL);
            BlockPos signPos = base.south();
            level.setBlock(signPos, Blocks.OAK_WALL_SIGN.defaultBlockState().setValue(WallSignBlock.FACING, Direction.SOUTH), Block.UPDATE_ALL);
            if (level.getBlockEntity(signPos) instanceof SignBlockEntity sign) {
                SignText text = new SignText();
                for (int l = 0; l < 4 && l < s.lines().length; l++) text = text.setMessage(l, Component.literal(s.lines()[l]));
                text = text.setColor(DyeColor.BLACK);
                sign.setText(text, true);
                sign.setWaxed(true);
                sign.setChanged();
                level.sendBlockUpdated(signPos, sign.getBlockState(), sign.getBlockState(), Block.UPDATE_ALL);
            }
            placed += 3;
        }
        return placed;
    }

    private static int set(ServerLevel level, BlockPos pos, Block block) {
        BlockState state = block.defaultBlockState();
        if (level.getBlockState(pos) == state) return 0;
        level.setBlock(pos, state, Block.UPDATE_CLIENTS);
        return 1;
    }
}
