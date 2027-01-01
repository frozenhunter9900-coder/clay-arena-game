package com.clayarena;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * A blow's power goes into the terrain too: about 100 only cracks it, more shatters it, more and wider with the
 * power. In the Red vs Blue field the blocks really go and heal in the break (GodScar); a wall, and everything in the first arena,
 * is only drawn cracked and in pieces: no block of the streamer's build changes.
 */
final class PowerTerrain {
    private PowerTerrain() {}

    /** Blocks that may still break: a crowd of strong soldiers must not eat the whole field, one huge blow always may. */
    private static double left = MOST();
    private static long at;

    private static double MOST() { return 160; }

    /** How hard this much power hits the shield: 10,000 and more run all the way around the arena (above 1). */
    static double shield(double power) {
        if (power < 100) return 0;
        double l = Math.log10(power);
        return l < 4 ? 0.15 + 0.4 * (l - 2) : Math.min(2, 1.5 + (l - 4) * 0.2);
    }

    /** A blow of this power goes into the ground below spot, or into the wall that way. */
    static void hit(Duel d, ServerLevel level, Vec3 spot, Vec3 dir, double power, boolean wall) {
        ArenaConfig cfg = ClayArena.config();
        if (!cfg.powerTerrain || d.center == null || power < cfg.powerCracksFrom) return;
        double l = Math.min(4.6, Math.log10(power / cfg.powerCracksFrom)), r = 0.8 + 0.5 * l;
        BlockPos mid = BlockPos.containing(wall ? spot.add(dir.scale(0.8)) : spot.add(0, -0.4, 0));
        List<BlockPos> around = new ArrayList<>();
        int n = Mth.ceil(r);
        for (BlockPos p : BlockPos.betweenClosed(mid.offset(-n, -n, -n), mid.offset(n, n, n)))
            if (p.distSqr(mid) <= r * r && level.getBlockState(p).isCollisionShapeFullBlock(level, p) && open(level, p)) around.add(p.immutable());
        if (around.isEmpty()) return;
        around.sort(Comparator.comparingDouble(p -> p.distSqr(mid)));
        long t = level.getGameTime();
        left = Math.min(MOST(), left + Math.max(0, t - at) * cfg.powerBlocksPerSecond / 20);
        at = t;
        boolean shatters = power >= cfg.powerCracksFrom * 1.5 && (left >= 8 || power >= 10000), whole = cfg.wholeFloor(spot.x, spot.y, spot.z);
        if (whole && !wall) shatters = false; // only the crack below: nothing flies up in front of the final blow
        if (shatters && !wall && d.terrain) {
            List<BlockState> states = new ArrayList<>();
            Match m = ClayArena.match();
            List<BlockPos> gone = m.dig(spot, 0.7 + 0.6 * l, 1 + (int) (l / 1.6), states);
            left -= gone.size();
            if (!gone.isEmpty()) GodWand.blocks(level, d.center, GodWand.BREAK, spot, (float) (2 + l), gone, states);
        } else if (shatters) { // only drawn: the blocks stay
            List<BlockPos> some = whole ? around.stream().filter(p -> p.getY() >= cfg.ring()[1]).toList() : around; // out of the wall, not the floor in front of it
            some = some.subList(0, Math.min(some.size(), 3 + (int) (7 * l)));
            left -= some.size();
            GodWand.blocks(level, d.center, GodWand.BREAK, wall ? spot.add(dir) : spot, (float) (2 + l), some, some.stream().map(level::getBlockState).toList());
        }
        // one break that runs over the blocks; the lines below are the look from before it (crackLines = false)
        if (!Cracks.hit(level, spot, dir, l / 4.6, wall)) {
        int id = 0x6C000000 + level.random.nextInt(1 << 20) * 64;
        for (int i = 0; i < Math.min(48, around.size()); i++) {
            BlockPos p = around.get(i);
            if (!level.getBlockState(p).isAir()) level.destroyBlockProgress(id + i, p, Mth.clamp((int) (3 + 3 * l - 3 * Math.sqrt(p.distSqr(mid)) / r), 0, 9));
        }
        }
        level.playSound(null, spot.x, spot.y, spot.z, level.getBlockState(around.get(0)).getSoundType().getBreakSound(), SoundSource.BLOCKS, (float) (0.6 + 0.4 * l), (float) (1 - 0.1 * l));
    }

    private static boolean open(ServerLevel level, BlockPos p) {
        for (var side : net.minecraft.core.Direction.values()) if (!level.getBlockState(p.relative(side)).isCollisionShapeFullBlock(level, p.relative(side))) return true;
        return false;
    }
}
