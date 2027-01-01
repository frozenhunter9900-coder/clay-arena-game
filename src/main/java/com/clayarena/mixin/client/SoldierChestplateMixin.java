package com.clayarena.mixin.client;

import com.clayarena.client.ModArmor;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.layers.RenderLayer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Tiny Soldiers' chestplate layer: chestplates with a model of their own are drawn with it (ModArmor). */
@Pseudo
@Mixin(targets = "com.tinysoldiers.renderer.TinySoldierEntityRenderer$TinySoldierArmorFeatureRenderer", remap = false)
public abstract class SoldierChestplateMixin {
    @Shadow @Final private HumanoidModel<?> outerModel;

    @Inject(method = "render(Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;ILcom/tinysoldiers/entity/TinySoldierEntity;FFFFFF)V",
            at = @At("HEAD"), cancellable = true, require = 0)
    private void clayarena$ownModel(PoseStack pose, MultiBufferSource buffers, int light, @Coerce LivingEntity entity, float limbSwing, float limbAmount,
                                    float pt, float age, float headYaw, float headPitch, CallbackInfo ci) {
        if (((RenderLayer<?, ?>) (Object) this).getParentModel() instanceof HumanoidModel<?> parent
                && ModArmor.draw(pose, buffers, light, entity, entity.getItemBySlot(EquipmentSlot.CHEST), EquipmentSlot.CHEST, parent, this.outerModel,
                limbSwing, limbAmount, pt, headYaw, headPitch)) ci.cancel();
    }
}
