package com.clayarena;

import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;

/** Where a drop party comes down: at every flag of the field, or, while there are none, at five places of its own. The only place that asks for flags. */
final class DropSpots {
    private DropSpots() {}

    /** at: on the ground. flag: its name in the chat sends a soldier there. */
    record Spot(String name, Vec3 at, boolean flag) {}

    private static final String[] NAMES = {"MIDDLE", "NORTH", "EAST", "SOUTH", "WEST"};
    private static final int[][] PLACES = {{0, 0}, {0, -26}, {26, 0}, {0, 26}, {-26, 0}};

    static List<Spot> of(Match m) {
        List<Spot> out = new ArrayList<>();
        if (m.ex.on()) for (Flags.Flag f : m.flags.here()) if (!f.gone()) out.add(new Spot(f.name(), f.at(), m.config().flags));
        if (out.isEmpty()) for (int i = 0; i < NAMES.length; i++) out.add(new Spot(NAMES[i], m.ex.arena().ground(PLACES[i][0], PLACES[i][1]), false));
        return out;
    }
}
