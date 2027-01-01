package com.clayarena.client;

import com.clayarena.ArenaConfig;
import com.clayarena.ClayArena;
import net.minecraft.client.Minecraft;
import net.minecraft.client.OptionInstance;
import net.minecraft.client.Options;

/**
 * The arenas are drawn whole: with a render distance of 3 chunks the far side of the Red vs Blue stadium,
 * its stands and TVs were missing. Near an arena the game draws at least as far as that arena needs; anywhere else, and
 * when the world closes, the player's own setting is back.
 */
public final class FarView {
    private FarView() {}

    private static int own = -1, set = -1;

    static void tick(Minecraft mc) {
        if (mc.player != null && mc.player.tickCount % 20 != 0) return;
        OptionInstance<Integer> view = mc.options.renderDistance();
        int now = view.get();
        if (own >= 0 && now != set) own = set = -1; // changed by hand meanwhile: that counts
        int want = Math.min(8, wanted(mc)), mine = own >= 0 ? own : now;
        if (want <= mine) {
            if (own >= 0) {
                view.set(own);
                mc.options.broadcastOptions();
                own = set = -1;
            }
        } else if (now != want) {
            own = mine;
            view.set(want);
            set = view.get();
            mc.options.broadcastOptions(); // the server only sends what the game asks for
        }
    }

    /** Around the writing of options.txt. */
    public static void saving(Options o, boolean before) {
        if (own < 0 || o.renderDistance() == null) return;
        if (before) {
            changed = o.renderDistance().get() != set;
            if (!changed) o.renderDistance().set(own);
        } else if (!changed) {
            o.renderDistance().set(set);
            o.broadcastOptions(); // save() has just told the server the other one
        }
    }

    /**
     * How far a TV's picture reaches near an arena, in blocks: as far as the game draws. Vista's own setting stops at 64, and
     * everybody further from the camera than that was lost in the fog.
     */
    public static int feed(int blocks) { return wanted(Minecraft.getInstance()) > 0 && ClayArena.config().stadiumFar ? Math.max(blocks, 128) : blocks; }

    private static long moved;

    /**
     * From how far a TV's picture moves. Further away than Vista's own setting it does too in the big arenas, about 15 times a
     * second instead of 30: from the streamer's place the TV at the other end is 128 blocks away and stood still. All the TVs
     * show the same picture, so it is drawn once however many of them are in view, and not at all with none in view.
     */
    public static double live(double blocks) {
        if (blocks >= 150 || !ClayArena.config().stadiumFar || wanted(Minecraft.getInstance()) < 8) return blocks;
        long ms = System.currentTimeMillis();
        if (ms - moved >= 60) moved = ms;
        else if (ms - moved > 4) return blocks; // (every TV of the same frame gets the same answer)
        return 150;
    }

    private static boolean changed;

    private static int wanted(Minecraft mc) {
        ArenaConfig cfg = ClayArena.config();
        if (mc.level == null || mc.player == null || cfg == null) return 0;
        if (cfg.extractionArenaBuilt > 0 && near(mc, cfg.extractionCenter)) return cfg.rvbViewChunks;
        if (near(mc, cfg.rvbCenter)) return cfg.rvbArenaBuilt > 0 ? cfg.rvbViewChunks : 0;
        return near(mc, cfg.center) || near(mc, cfg.versusCenter) ? cfg.viewChunks : 0;
    }

    private static boolean near(Minecraft mc, int[] c) {
        return c != null && c.length == 3 && Math.hypot(mc.player.getX() - c[0], mc.player.getZ() - c[2]) < 150;
    }
}
