package com.clayarena;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;

/**
 * The Galaxy gift's floor: the cyan terracotta arena floor turns to stained glass. Every further
 * Galaxy changes the colour; a combo queues one change per Galaxy, a second apart, so a 100x combo keeps cycling.
 * Two minutes after the last change the terracotta comes back. The tiles are saved in the config, so a crash or
 * restart mid-effect still puts the floor back.
 */
public final class GalaxyFloor {
    static final Block[] GLASS = {
            Blocks.WHITE_STAINED_GLASS, Blocks.ORANGE_STAINED_GLASS, Blocks.MAGENTA_STAINED_GLASS, Blocks.LIGHT_BLUE_STAINED_GLASS,
            Blocks.YELLOW_STAINED_GLASS, Blocks.LIME_STAINED_GLASS, Blocks.PINK_STAINED_GLASS, Blocks.GRAY_STAINED_GLASS,
            Blocks.LIGHT_GRAY_STAINED_GLASS, Blocks.CYAN_STAINED_GLASS, Blocks.PURPLE_STAINED_GLASS, Blocks.BLUE_STAINED_GLASS,
            Blocks.BROWN_STAINED_GLASS, Blocks.GREEN_STAINED_GLASS, Blocks.RED_STAINED_GLASS, Blocks.BLACK_STAINED_GLASS};
    /** Aura particle colours, one per glass colour (RGB 0-1), so the aura can match the floor. */
    public static final float[][] RGB = {
            {1f, 1f, 1f}, {1f, 0.55f, 0.1f}, {0.85f, 0.25f, 0.85f}, {0.4f, 0.75f, 1f}, {1f, 0.95f, 0.25f}, {0.5f, 1f, 0.2f},
            {1f, 0.55f, 0.75f}, {0.45f, 0.45f, 0.5f}, {0.75f, 0.75f, 0.8f}, {0.1f, 0.75f, 0.8f}, {0.6f, 0.2f, 0.95f},
            {0.2f, 0.3f, 1f}, {0.6f, 0.4f, 0.2f}, {0.3f, 0.6f, 0.15f}, {1f, 0.15f, 0.15f}, {0.15f, 0.1f, 0.25f}};
    private static final int MAX_TILES = 40000;

    private final List<BlockPos> tiles = new ArrayList<>();
    private final Random random = new Random();
    private int color = -1, pending;
    private long nextChange, revertAt;

    public boolean active() { return !tiles.isEmpty(); }

    /** The floor's current glass colour (index into RGB), or -1 while it is terracotta. */
    public int color() { return tiles.isEmpty() ? -1 : color; }

    /** Galaxies sent: each one is a colour change (the first also turns the floor to glass), a second apart. */
    public void add(int galaxies) { pending = Math.min(10000, pending + Math.max(1, galaxies)); }

    public void tick(ServerLevel level, ArenaConfig cfg, long now) {
        if (pending > 0 && now >= nextChange) {
            if (tiles.isEmpty() && !grab(level, cfg)) {
                pending = 0;
                return;
            }
            pending--;
            int c;
            do c = random.nextInt(GLASS.length); while (c == color);
            color = c;
            BlockState s = GLASS[c].defaultBlockState();
            for (BlockPos p : tiles) if (ours(level.getBlockState(p))) level.setBlock(p, s, 2);
            nextChange = now + 20;
            revertAt = now + Math.round(Math.max(1, cfg.galaxyFloorSeconds) * 20);
        } else if (!tiles.isEmpty() && pending == 0 && now >= revertAt) {
            revert(level, cfg);
        }
    }

    /** Puts the cyan terracotta back now. */
    public void revert(ServerLevel level, ArenaConfig cfg) {
        BlockState t = Blocks.CYAN_TERRACOTTA.defaultBlockState();
        for (BlockPos p : tiles) if (ours(level.getBlockState(p))) level.setBlock(p, t, 2);
        tiles.clear();
        pending = 0;
        color = -1;
        if (cfg.galaxyTiles != null && !cfg.galaxyTiles.isEmpty()) {
            cfg.galaxyTiles = new ArrayList<>();
            ConfigIO.save(cfg);
        }
    }

    /** After a restart: a floor left as glass (saved tiles) goes back to terracotta. */
    public void recover(ServerLevel level, ArenaConfig cfg) {
        if (cfg.galaxyTiles == null || cfg.galaxyTiles.isEmpty()) return;
        tiles.clear();
        for (int[] a : cfg.galaxyTiles) if (a != null && a.length == 3) tiles.add(new BlockPos(a[0], a[1], a[2]));
        ClayArena.LOGGER.info("Clay Arena: putting back {} floor tiles left as Galaxy glass", tiles.size());
        revert(level, cfg);
    }

    /** Finds the arena floor: the cyan terracotta joined to the fight floor, around the floor level. */
    private boolean grab(ServerLevel level, ArenaConfig cfg) {
        if (cfg.center == null) return false;
        BlockPos c = new BlockPos(cfg.center[0], cfg.center[1], cfg.center[2]);
        int h = cfg.radius + 22, r = cfg.radius + 1;
        int y0 = c.getY() - 3, y1 = c.getY();
        ArrayDeque<BlockPos> q = new ArrayDeque<>();
        Set<BlockPos> seen = new HashSet<>();
        BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos();
        for (int y = y0; y <= y1; y++)
            for (int x = -r; x <= r; x++)
                for (int z = -r; z <= r; z++) {
                    if (x * x + z * z > r * r) continue;
                    p.set(c.getX() + x, y, c.getZ() + z);
                    if (level.getBlockState(p).is(Blocks.CYAN_TERRACOTTA) && seen.add(p.immutable())) q.add(p.immutable());
                }
        while (!q.isEmpty() && seen.size() < MAX_TILES) {
            BlockPos b = q.poll();
            for (Direction d : Direction.values()) {
                BlockPos n = b.relative(d);
                if (n.getY() < y0 || n.getY() > y1 || Math.abs(n.getX() - c.getX()) > h || Math.abs(n.getZ() - c.getZ()) > h) continue;
                if (!seen.contains(n) && level.getBlockState(n).is(Blocks.CYAN_TERRACOTTA)) {
                    seen.add(n);
                    q.add(n);
                }
            }
        }
        if (seen.isEmpty()) {
            ClayArena.LOGGER.warn("Clay Arena: Galaxy floor found no cyan terracotta around the arena floor");
            return false;
        }
        tiles.addAll(seen);
        cfg.galaxyTiles = new ArrayList<>();
        for (BlockPos b : tiles) cfg.galaxyTiles.add(new int[]{b.getX(), b.getY(), b.getZ()});
        ConfigIO.save(cfg);
        ClayArena.LOGGER.info("Clay Arena: Galaxy floor, {} tiles to glass", tiles.size());
        return true;
    }

    private static boolean ours(BlockState s) {
        if (s.is(Blocks.CYAN_TERRACOTTA)) return true;
        for (Block g : GLASS) if (s.is(g)) return true;
        return false;
    }
}
