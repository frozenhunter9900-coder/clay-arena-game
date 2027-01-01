package com.clayarena.mixin.client;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.ItemEntityRenderer;
import net.minecraft.world.entity.item.ItemEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Dropped items are drawn 70% smaller (even a stick was too big next to the soldiers, too cluttered). */
@Mixin(ItemEntityRenderer.class)
public abstract class ItemEntityRendererMixin {
    @Inject(method = "render(Lnet/minecraft/world/entity/item/ItemEntity;FFLcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;I)V", at = @At("HEAD"))
    private void clayarena$shrink(ItemEntity e, float yaw, float pt, PoseStack pose, MultiBufferSource buf, int light, CallbackInfo ci) {
        pose.pushPose();
        float s = (float) com.clayarena.Soldiers.size() * 1.25f; // about as big as in a soldier's hand, a little more to find it
        pose.scale(s, s, s);
    }

    @Inject(method = "render(Lnet/minecraft/world/entity/item/ItemEntity;FFLcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;I)V", at = @At("RETURN"))
    private void clayarena$restore(ItemEntity e, float yaw, float pt, PoseStack pose, MultiBufferSource buf, int light, CallbackInfo ci) {
        pose.popPose();
    }
}
