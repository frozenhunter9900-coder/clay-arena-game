package com.clayarena.mixin.client;

import com.clayarena.client.ClayArenaClient;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.LivingEntityRenderer;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import net.minecraft.client.model.EntityModel;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Constant;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyConstant;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Remembers which entity is being drawn (spectator name tags, Better Combat body lean), and the spectator alpha. */
@Mixin(LivingEntityRenderer.class)
public abstract class LivingEntityRendererMixin {
    @Shadow protected EntityModel<?> model;

    /** After the model (and Better Combat) posed the soldier: the sword guard, if one is up. */
    @Inject(method = "render(Lnet/minecraft/world/entity/LivingEntity;FFLcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;I)V", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/model/EntityModel;setupAnim(Lnet/minecraft/world/entity/Entity;FFFFF)V", shift = At.Shift.AFTER))
    private void clayarena$guard(LivingEntity entity, float yaw, float pt, PoseStack ps, MultiBufferSource buf, int light, CallbackInfo ci) {
        if (ClayArenaClient.isSoldier(entity)) {
            com.clayarena.client.SoldierPose.guard(entity, model, pt);
            com.clayarena.client.SoldierPose.leanUpper(entity, model);
            com.clayarena.client.DanceFx.apply(entity, model, ps, pt);
            com.clayarena.client.BreadFx.apply(entity, model, pt);
            com.clayarena.client.Shatter.hide(entity, model);
        }
    }

    @Inject(method = "render(Lnet/minecraft/world/entity/LivingEntity;FFLcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;I)V", at = @At("HEAD"))
    private void clayarena$begin(LivingEntity entity, float yaw, float pt, PoseStack ps, MultiBufferSource buf, int light, CallbackInfo ci) {
        ClayArenaClient.rendering = entity;
        com.clayarena.client.TeamRings.begin(ps);
    }

    /** Fully posed (dances too): the team light on the ground follows the body, like a shadow. */
    @Inject(method = "render(Lnet/minecraft/world/entity/LivingEntity;FFLcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;I)V",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/client/model/EntityModel;renderToBuffer(Lcom/mojang/blaze3d/vertex/PoseStack;Lcom/mojang/blaze3d/vertex/VertexConsumer;III)V"), require = 0)
    private void clayarena$teamLight(LivingEntity entity, float yaw, float pt, PoseStack ps, MultiBufferSource buf, int light, CallbackInfo ci) {
        com.clayarena.client.TeamRings.posed(entity, model, ps);
    }

    @Inject(method = "render(Lnet/minecraft/world/entity/LivingEntity;FFLcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;I)V", at = @At("RETURN"))
    private void clayarena$end(LivingEntity entity, float yaw, float pt, PoseStack ps, MultiBufferSource buf, int light, CallbackInfo ci) {
        ClayArenaClient.rendering = null;
        com.clayarena.client.DanceFx.restore();
        com.clayarena.client.Shatter.restore();
    }

    /** Fighters hit on a limb: no whole-body red flash (only the limb flashes, below). */
    @org.spongepowered.asm.mixin.injection.ModifyArg(method = "render(Lnet/minecraft/world/entity/LivingEntity;FFLcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;I)V",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/client/model/EntityModel;renderToBuffer(Lcom/mojang/blaze3d/vertex/PoseStack;Lcom/mojang/blaze3d/vertex/VertexConsumer;III)V"),
            index = 3, require = 0)
    private int clayarena$noBodyFlash(int overlay) {
        var e = ClayArenaClient.rendering;
        return e != null && com.clayarena.client.HealthBarsClient.partFlashOnly(e) ? net.minecraft.client.renderer.texture.OverlayTexture.NO_OVERLAY : overlay;
    }

    /** The limb the blade touched flashes red (drawn again over the model with the hurt overlay). */
    @Inject(method = "render(Lnet/minecraft/world/entity/LivingEntity;FFLcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;I)V",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/client/model/EntityModel;renderToBuffer(Lcom/mojang/blaze3d/vertex/PoseStack;Lcom/mojang/blaze3d/vertex/VertexConsumer;III)V", shift = At.Shift.AFTER),
            require = 0)
    private void clayarena$limbFlash(LivingEntity entity, float yaw, float pt, PoseStack ps, MultiBufferSource buf, int light, CallbackInfo ci) {
        int part = com.clayarena.client.HealthBarsClient.flashPart(entity);
        if (part < 0 || !(model instanceof net.minecraft.client.model.HumanoidModel<?> hm)) return;
        java.util.List<net.minecraft.client.model.geom.ModelPart> parts = new java.util.ArrayList<>();
        boolean player = hm instanceof net.minecraft.client.model.PlayerModel<?>;
        var pm = player ? (net.minecraft.client.model.PlayerModel<?>) hm : null;
        switch (part) { // Duel.Part: HEAD, TORSO, LEFT_ARM, RIGHT_ARM, LEFT_LEG, RIGHT_LEG
            case 0 -> { parts.add(hm.head); parts.add(hm.hat); }
            case 1 -> { parts.add(hm.body); if (pm != null) parts.add(pm.jacket); }
            case 2 -> { parts.add(hm.leftArm); if (pm != null) parts.add(pm.leftSleeve); }
            case 3 -> { parts.add(hm.rightArm); if (pm != null) parts.add(pm.rightSleeve); }
            case 4 -> { parts.add(hm.leftLeg); if (pm != null) parts.add(pm.leftPants); }
            case 5 -> { parts.add(hm.rightLeg); if (pm != null) parts.add(pm.rightPants); }
            default -> { return; }
        }
        @SuppressWarnings({"unchecked", "rawtypes"})
        var tex = ((net.minecraft.client.renderer.entity.EntityRenderer) (Object) this).getTextureLocation(entity);
        var vc = buf.getBuffer(net.minecraft.client.renderer.RenderType.entityTranslucent(tex));
        int red = net.minecraft.client.renderer.texture.OverlayTexture.pack(net.minecraft.client.renderer.texture.OverlayTexture.u(0f), net.minecraft.client.renderer.texture.OverlayTexture.v(true));
        for (var p : parts) if (p.visible) p.render(ps, vc, light, red, 0xFFFFFFFF);
    }

    @ModifyConstant(method = "render", constant = @Constant(intValue = 654311423))
    private int clayarena$audienceAlpha(int color) {
        return getClass().getName().startsWith("com.tinysoldiers") ? ClayArenaClient.audienceAlpha() : color;
    }
}
