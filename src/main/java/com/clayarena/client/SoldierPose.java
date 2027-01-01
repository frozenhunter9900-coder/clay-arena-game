package com.clayarena.client;

import com.clayarena.ClayArena;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import dev.kosmx.playerAnim.api.TransformType;
import dev.kosmx.playerAnim.core.util.Vec3f;
import dev.kosmx.playerAnim.impl.animation.AnimationApplier;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.LivingEntity;

/** Soldier-sized Better Combat body motion and the sword-across guard pose. */
public final class SoldierPose {
    private SoldierPose() {}

    /**
     * Better Mob Combat applies the animation's "body" track in player units: it pivots 0.7 blocks up (above a tiny
     * soldier's head) and shifts by player-sized offsets, so the whole soldier swings over. Same motion, soldier-sized.
     */
    public static void bodyTransform(AnimationApplier anim, PoseStack ps, float tickDelta, LivingEntity e) {
        if (anim == null) return;
        anim.setTickDelta(tickDelta);
        if (!anim.isActive()) return;
        var cfg = ClayArena.config();
        double twist = cfg == null ? 1 : cfg.bodyTwist, lean = cfg == null ? 0.7 : cfg.bodyLean, shift = cfg == null ? 1 : cfg.bodyShift;
        float scale = Math.max(0.01f, e.getScale());
        double s = e.getBbHeight() / scale / 1.8; // soldier height in player heights (the stack is already scaled)
        Vec3f pos = anim.get3DTransform("body", TransformType.POSITION, Vec3f.ZERO);
        Vec3f rot = anim.get3DTransform("body", TransformType.ROTATION, Vec3f.ZERO);
        // the step: the animation's body offset, soldier-sized; the turn: the whole soldier on its feet
        ps.translate(pos.getX().floatValue() * s * shift, pos.getY().floatValue() * s * shift, pos.getZ().floatValue() * s * shift);
        ps.mulPose(Axis.YP.rotation((float) (rot.getY().floatValue() * twist)));
        // the lean goes on the upper body at the hips (legs stay planted), applied once the model is posed
        leanId = e.getId();
        leanX = (float) (rot.getX().floatValue() * lean);
        leanZ = (float) (rot.getZ().floatValue() * lean);
    }

    private static int leanId = Integer.MIN_VALUE;
    private static float leanX, leanZ;

    /**
     * Better Combat's body lean, lined up with the soldier's own body: head, torso and arms bend at the hips
     * (where a player's animation bends), legs stay on the ground. Model space is flipped (x and y), so the
     * lean about X turns the other way there.
     */
    public static void leanUpper(LivingEntity e, Object model) {
        if (leanId != e.getId()) return;
        leanId = Integer.MIN_VALUE;
        if (!(model instanceof HumanoidModel<?> hm) || (Math.abs(leanX) < 1e-4 && Math.abs(leanZ) < 1e-4)) return;
        org.joml.Quaternionf l = new org.joml.Quaternionf().rotationZ(leanZ).rotateX(-leanX);
        float hy = (hm.rightLeg.y + hm.leftLeg.y) / 2f, hz = (hm.rightLeg.z + hm.leftLeg.z) / 2f;
        java.util.List<ModelPart> parts = new java.util.ArrayList<>(java.util.List.of(hm.head, hm.hat, hm.body, hm.rightArm, hm.leftArm));
        if (hm instanceof net.minecraft.client.model.PlayerModel<?> pm) parts.addAll(java.util.List.of(pm.jacket, pm.rightSleeve, pm.leftSleeve));
        org.joml.Vector3f v = new org.joml.Vector3f(), a = new org.joml.Vector3f();
        for (ModelPart p : parts) {
            v.set(p.x, p.y - hy, p.z - hz).rotate(l);
            p.x = v.x;
            p.y = v.y + hy;
            p.z = v.z + hz;
            new org.joml.Quaternionf(l).mul(new org.joml.Quaternionf().rotationZYX(p.zRot, p.yRot, p.xRot)).getEulerAnglesZYX(a);
            p.xRot = a.x;
            p.yRot = a.y;
            p.zRot = a.z;
        }
    }

    /** Sword held across the front of the body (old sword block), blended in over two ticks. */
    public static void guard(LivingEntity e, Object model, float partialTick) {
        if (!(model instanceof HumanoidModel<?> hm)) return;
        float f = ClayArenaClient.guardBlend(e, partialTick);
        if (f <= 0) return;
        boolean right = e.getMainArm() == HumanoidArm.RIGHT;
        ModelPart arm = right ? hm.rightArm : hm.leftArm;
        float side = right ? 1f : -1f;
        // where the blade covers (seen from the soldier): 0 its left, 1 its right, 2 top/center.
        // Left-handed soldiers mirror the right-handed pose of the other side.
        int dir = ClayArenaClient.guardDir(e);
        if (!right && dir < 2) dir = 1 - dir;
        float[] p = switch (dir) {
            case 0 -> new float[]{-1.35f, -0.65f, 0.15f};  // blade upright across to the left
            case 1 -> new float[]{-1.25f, 0.25f, -0.15f};  // blade upright on the right
            default -> new float[]{-1.35f, 0.9f, 1.55f};   // blade level above the head (center/overhead)
        };
        arm.xRot = Mth.lerp(f, arm.xRot, p[0]);
        arm.yRot = Mth.lerp(f, arm.yRot, p[1] * side);
        arm.zRot = Mth.lerp(f, arm.zRot, p[2] * side);
        // the other hand comes up to brace the blade
        ModelPart off = right ? hm.leftArm : hm.rightArm;
        off.xRot = Mth.lerp(f, off.xRot, -1.1f);
        off.yRot = Mth.lerp(f, off.yRot, 0.6f * side);
        off.zRot = Mth.lerp(f, off.zRot, 0f);
    }
}
