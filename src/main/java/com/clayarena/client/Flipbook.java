package com.clayarena.client;

import com.clayarena.ArmyNet;

/**
 * Moves in the crowd as an animator would do them: 24 pictures a second, and each one held on twos close by, on
 * fours, sixes and eights further away. It goes by the game's time, never by the frame rate. On sixes and eights only a few
 * strong poses are left, and who sits next to somebody is a little later, so that a move runs through the stands like a wave.
 */
final class Flipbook {
    private Flipbook() {}

    /** Pictures of 1/24 second in one tick. */
    private static final double RATE = 24 / 20.0;

    /** For how many of the 24 a picture stands, this many blocks from the camera. */
    static int hold(double blocks) { return blocks < 20 ? 2 : blocks < 32 ? 4 : blocks < 46 ? 6 : 8; }

    /** The number of the picture that is up now. phase (0-3): a quarter of them each changes a little later than the others. */
    static long picture(double ticks, int hold, int phase) { return (long) Math.floor((ticks * RATE + phase * hold / 4.0) / hold); }

    /** How far into its move somebody at this place is in that picture, in ticks. */
    static double pose(long picture, int hold, int doing, double x, double z) {
        double later = (x + z) * 0.5; // ticks: a neighbour one block further on
        if (hold < 6 || ArmyNet.dance(doing, 0) >= 0 && !ArmyNet.seated(doing) && !ArmyNet.boxes(doing)) return Math.floorMod(picture * hold, 24000L) / RATE + 200 - Math.IEEEremainder(later, 200);
        boolean odd = Math.floorMod(picture - Math.round(later * RATE / hold), 2L) == 1;
        return switch (doing) { // the two ends of each move
            case ArmyNet.CLAP -> odd ? 4 : 0;
            case ArmyNet.CHEER -> odd ? 7.5 : 2.5;
            case ArmyNet.BOX + 2 -> odd ? 6.3 : 11; // over the head, and down
            default -> ArmyNet.boxes(doing) ? odd ? com.clayarena.DanceMoves.SHADOW_BEAT / 2.0 : 0 : odd ? 7.85 : 2.62;
        };
    }

    /** !wave: the arm to the one side or the other. */
    static double wave(double t) { return Math.sin(t * 0.6); }

    /** !jump: 0 on the ground, 1 at the top. */
    static double jump(double t) { return Math.max(0, Math.sin(t * 0.6 - Math.PI)); }
}
