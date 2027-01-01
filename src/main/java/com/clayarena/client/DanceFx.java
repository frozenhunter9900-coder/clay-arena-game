package com.clayarena.client;

import com.clayarena.DanceMoves;
import com.clayarena.Dances;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.geom.PartPose;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.LivingEntity;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.HashMap;
import java.util.Map;

/** Puts a dancing soldier's body where {@link DanceMoves} says, blended in and out over a few ticks. */
public final class DanceFx {
    private DanceFx() {}

    private static final double BLEND = DanceMoves.BLEND;

    /** The dance, when it began and when it is over, in game time. */
    private record On(int dance, long from, double until) {}

    private static final Map<Integer, On> ON = new HashMap<>();

    public static void set(Dances.Step s) {
        var level = Minecraft.getInstance().level;
        if (level == null) return;
        long now = level.getGameTime();
        ON.values().removeIf(o -> now > o.until + BLEND || o.from > now + 40); // (another world's time)
        On was = ON.get(s.entity());
        if (s.ticks() <= 0) {
            if (was != null) ON.put(s.entity(), new On(was.dance, was.from, Math.min(was.until, now)));
        } else if (s.age() == 0 || was == null || was.dance != s.dance()) ON.put(s.entity(), new On(s.dance(), now - s.age(), now - s.age() + s.ticks() - BLEND));
    }

    /** Dancing right now, or still on its way out of it. */
    static boolean on(LivingEntity e) {
        On o = ON.isEmpty() ? null : ON.get(e.getId());
        return o != null && e.level().getGameTime() <= o.until + BLEND;
    }

    private static ModelPart[] parts;
    private static PartPose[] before;

    public static void apply(LivingEntity e, Object model, PoseStack ps, float pt) {
        On o = ON.isEmpty() ? null : ON.get(e.getId());
        if (o == null || !(model instanceof HumanoidModel<?> hm)) return;
        double t = e.level().getGameTime() + (e.getId() < 0 ? 0 : pt), age = t - o.from;
        double in = Math.min(1, age / BLEND), out = Math.min(1, (o.until + BLEND - t) / BLEND);
        double f0 = Math.max(0, Math.min(in, out));
        if (f0 <= 0) return;
        float f = (float) (f0 * f0 * (3 - 2 * f0));
        DanceMoves.Pose p = DanceMoves.at(o.dance, age);

        parts = new ModelPart[]{hm.head, hm.hat, hm.body, hm.rightArm, hm.leftArm, hm.rightLeg, hm.leftLeg};
        before = new PartPose[parts.length];
        for (int i = 0; i < parts.length; i++) before[i] = parts[i].storePose();

        pose(hm, ps, p, f);
    }

    /** The dance on the model: what {@link com.clayarena.DanceBody} says for the blows must stay the same as this. */
    static void pose(HumanoidModel<?> hm, PoseStack ps, DanceMoves.Pose p, float f) {
        if (p.arms) {
            turn(hm.head, f, p.headPitch, p.headYaw, p.headRoll);
            turn(hm.rightArm, f, -p.rArmFwd, -p.rArmYaw, p.rArmOut);
            turn(hm.leftArm, f, -p.lArmFwd, p.lArmYaw, -p.lArmOut);
            hm.hat.copyFrom(hm.head);
            return;
        }
        // the whole soldier (model space: y points down, the ground is at 24)
        ps.translate(p.x * f / 16, -(p.y - p.sink()) * f / 16, p.z * f / 16);
        float ground = (float) (24 - p.pivot) / 16;
        ps.translate(0, ground, 0);
        ps.mulPose(Axis.YP.rotation(Mth.wrapDegrees((float) Math.toDegrees(p.yaw)) * Mth.DEG_TO_RAD * f));
        ps.mulPose(Axis.XP.rotation((float) p.pitch * f));
        ps.mulPose(Axis.ZP.rotation((float) p.roll * f));
        ps.translate(0, -ground, 0);

        turn(hm.head, f, p.headPitch, p.headYaw, p.headRoll);
        turn(hm.body, f, 0, 0, 0);
        turn(hm.rightArm, f, -p.rArmFwd, -p.rArmYaw, p.rArmOut);
        turn(hm.leftArm, f, -p.lArmFwd, p.lArmYaw, -p.lArmOut);
        double plant = Math.asin(Math.max(-0.9, Math.min(0.9, p.hips / 12)));
        turn(hm.rightLeg, f, -p.rLegFwd, 0, p.rLegOut + plant);
        turn(hm.leftLeg, f, -p.lLegFwd, 0, -p.lLegOut + plant);

        // the upper body bends at the hips, all in one piece
        Quaternionf q = new Quaternionf().rotationZ((float) p.lean * f).rotateY((float) p.twist * f).rotateX((float) p.bend * f);
        Vector3f v = new Vector3f();
        for (ModelPart m : new ModelPart[]{hm.head, hm.body, hm.rightArm, hm.leftArm}) {
            v.set(m.x, m.y - 12, m.z).rotate(q);
            m.setPos(v.x, v.y + 12, v.z);
            Quaternionf o = new Quaternionf(q).mul(new Quaternionf().rotationZYX(m.zRot, m.yRot, m.xRot)); // (JOML's own getEulerAnglesZYX is off for a turned body)
            m.setRotation((float) Math.atan2(2 * (o.y * o.z + o.w * o.x), 1 - 2 * (o.x * o.x + o.y * o.y)), (float) Math.asin(Mth.clamp(2 * (o.w * o.y - o.x * o.z), -1, 1)),
                    (float) Math.atan2(2 * (o.x * o.y + o.w * o.z), 1 - 2 * (o.y * o.y + o.z * o.z)));
        }
        float slide = (float) p.hips * f;
        for (ModelPart m : new ModelPart[]{hm.head, hm.body, hm.rightArm, hm.leftArm, hm.rightLeg, hm.leftLeg}) m.x += slide;
        hm.hat.copyFrom(hm.head);
    }

    /** The soldier is drawn: the shared model goes back to how it was. */
    public static void restore() {
        if (parts == null) return;
        for (int i = 0; i < parts.length; i++) parts[i].loadPose(before[i]);
        parts = null;
    }

    private static void turn(ModelPart m, float f, double x, double y, double z) {
        m.setRotation(Mth.lerp(f, m.xRot, (float) x), Mth.lerp(f, m.yRot, (float) y), Mth.lerp(f, m.zRot, (float) z));
    }
}
