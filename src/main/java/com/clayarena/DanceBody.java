package com.clayarena;

import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/**
 * Where the limbs of a dancing soldier are, for the blows. The same moves as client/DanceFx puts on the model, with the model's own boxes: what is seen is what gets hit.
 * Without Minecraft, so it can be tried outside the game.
 */
public final class DanceBody {
    /** Pivot, then the box around it, in model pixels (y points down, the ground is at 24, the front is -z), as the humanoid model has them. */
    private static final float[][] LIMB = {
            {0, 0, 0, -4, -8, -4, 4, 0, 4},       // head
            {0, 0, 0, -4, 0, -2, 4, 12, 2},       // torso
            {5, 2, 0, -1, -2, -2, 3, 10, 2},      // left arm
            {-5, 2, 0, -3, -2, -2, 1, 10, 2},     // right arm
            {1.9f, 12, 0, -2, 0, -2, 2, 12, 2},   // left leg
            {-1.9f, 12, 0, -2, 0, -2, 2, 12, 2}}; // right leg
    /** Which limb a blade meets first where two touch, and whether the blade's own width counts yet (as with a standing body). */
    private static final int[] ORDER = {0, 1, 2, 3, 4, 5, 1, 4, 5};
    private static final boolean[] EDGE = {true, false, true, true, false, false, true, true, true};

    /** From the soldier's space (pixels) into each limb's own. */
    private final Matrix4f[] into = new Matrix4f[6];

    /** f: how much of the dance shows (it blends in and out), from a soldier standing still. */
    public DanceBody(DanceMoves.Pose p, float f) {
        float ground = (float) (24 - p.pivot), wrapped = (float) Math.IEEEremainder(p.yaw, 2 * Math.PI);
        Matrix4f whole = new Matrix4f().translate((float) p.x * f, (float) -(p.y - p.sink()) * f + ground, (float) p.z * f)
                .rotateY(wrapped * f).rotateX((float) p.pitch * f).rotateZ((float) p.roll * f).translate(0, -ground, 0);
        Quaternionf hips = new Quaternionf().rotationZ((float) p.lean * f).rotateY((float) p.twist * f).rotateX((float) p.bend * f);
        float plant = (float) Math.asin(Math.max(-0.9, Math.min(0.9, p.hips / 12))), slide = (float) p.hips * f;
        double[][] turn = {{p.headPitch, p.headYaw, p.headRoll}, {0, 0, 0}, {-p.lArmFwd, p.lArmYaw, -p.lArmOut}, {-p.rArmFwd, -p.rArmYaw, p.rArmOut},
                {-p.lLegFwd, 0, -p.lLegOut + plant}, {-p.rLegFwd, 0, p.rLegOut + plant}};
        for (int i = 0; i < 6; i++) {
            Vector3f at = new Vector3f(LIMB[i][0], LIMB[i][1], LIMB[i][2]);
            Quaternionf q = new Quaternionf().rotationZYX((float) turn[i][2] * f, (float) turn[i][1] * f, (float) turn[i][0] * f);
            if (i < 4) { // the upper body bends at the hips, all in one piece
                at.sub(0, 12, 0).rotate(hips).add(0, 12, 0);
                q = new Quaternionf(hips).mul(q);
            }
            into[i] = new Matrix4f(whole).translate(at.x + slide, at.y, at.z).rotate(q).invert();
        }
    }

    /**
     * The limb (its place in Duel.Part) at this spot, -1: none. The spot in body heights: to its right, up from the ground, forwards.
     * edge: the blade's width. deep: how much further to the front and back it can be touched, as with a standing body (the
     * reach of a weapon is measured to that).
     */
    public int part(double right, double up, double front, double edge, double deep) {
        double z = Math.signum(front) * Math.max(0, Math.abs(front) - deep);
        Vector3f at = new Vector3f((float) (-32 * right), (float) (24 - 32 * up), (float) (-32 * z)), v = new Vector3f();
        for (int k = 0; k < ORDER.length; k++) {
            int i = ORDER[k];
            float e = EDGE[k] ? (float) (32 * edge) : 0;
            float[] l = LIMB[i];
            into[i].transformPosition(at, v);
            if (v.x >= l[3] - e && v.x <= l[6] + e && v.y >= l[4] - e && v.y <= l[7] + e && v.z >= l[5] - e && v.z <= l[8] + e) return i;
        }
        return -1;
    }
}
