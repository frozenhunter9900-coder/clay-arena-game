package com.clayarena;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

import java.util.List;

/**
 * One arena's round battlefield: all that the biomes ({@link RvbLand}), the Galaxy's glass ({@link RvbFloor}) and the craters
 * ({@link GodScar}) have to know about the place they work in. Every arena has its own, with files of its own in the world,
 * so what was built by hand in one never ends up in another.
 */
interface Field {
    /** Start of the names of its files in the world folder; never change it for an arena that is in use. */
    String files();

    /** The middle, at the height where soldiers stand on flat ground. */
    BlockPos c();

    /** How big it is and where its gates are. */
    FieldShape shape();

    /** The glass and the craters reach this far from the middle. */
    default double reach() { return shape().WALL - 0.5; }

    /** Blocks above flat, for the biome that is there now. */
    int top(int dx, int dz);

    /** The biomes that take turns here, by name. */
    List<String> biomes();

    /** Is this viewer part of what goes on here? */
    boolean here(Viewers.Viewer v);

    /** The soldier a change bursts out of; null: not now, it waits. */
    Mob star(Viewers.Viewer v);

    /** The glass and the craters of this field. */
    RvbFloor floor();

    /** Places round something that stands on the field, for "!hide". */
    default void around(List<Vec3> out, double x, double z, double back) {}

    default Vec3 middle() { return new Vec3(c().getX() + 0.5, c().getY(), c().getZ() + 0.5); }

    /** What belongs at this place under a crater and under the glass. */
    default BlockState under(BlockPos p, BlockState s) { return floor().under(p, s); }

    /** The Red vs Blue stadium. */
    record Stadium(Match match) implements Field {
        static final FieldShape SHAPE = new FieldShape(24.5, RvbArena.FIELD - 2, 0, 180);

        @Override public String files() { return "clayarena-rvb"; }
        @Override public BlockPos c() { return match.rvb.arena().c; }
        @Override public FieldShape shape() { return SHAPE; }
        @Override public double reach() { return RvbArena.FIELD; }
        @Override public int top(int dx, int dz) { return match.rvb.arena().top(dx, dz); }
        @Override public List<String> biomes() { return match.config().rvbBiomes; }
        @Override public boolean here(Viewers.Viewer v) { return match.rvb.viewers().contains(v); }
        @Override public Mob star(Viewers.Viewer v) { return match.rvb.star(v); }
        @Override public RvbFloor floor() { return match.rvb.floor; }
        @Override public void around(List<Vec3> out, double x, double z, double back) { match.rvb.arena().around(out, x, z, back); }
    }
}
