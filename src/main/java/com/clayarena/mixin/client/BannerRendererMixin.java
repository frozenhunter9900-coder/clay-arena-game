package com.clayarena.mixin.client;

import com.clayarena.client.BannerNames;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.blockentity.BannerRenderer;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.world.level.block.entity.BannerBlockEntity;
import net.minecraft.world.phys.AABB;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** The names on the arena's MVP and OG banners. */
@Mixin(BannerRenderer.class)
public abstract class BannerRendererMixin implements BlockEntityRenderer<BannerBlockEntity> {
    @Inject(method = "render(Lnet/minecraft/world/level/block/entity/BannerBlockEntity;FLcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;II)V", at = @At("HEAD"))
    private void clayarena$grow(BannerBlockEntity banner, float partial, PoseStack ps, MultiBufferSource buf, int light, int overlay, CallbackInfo ci) {
        ps.pushPose();
    }

    @Inject(method = "render(Lnet/minecraft/world/level/block/entity/BannerBlockEntity;FLcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;II)V", at = @At("TAIL"))
    private void clayarena$name(BannerBlockEntity banner, float partial, PoseStack ps, MultiBufferSource buf, int light, int overlay, CallbackInfo ci) {
        BannerNames.draw(banner, partial, ps, buf, light);
        ps.popPose();
    }

    /** From one side of the big stadium to the other (the game stops drawing banners at 64 blocks). */
    @Override
    public int getViewDistance() { return 128; }

    @Override
    public AABB getRenderBoundingBox(BannerBlockEntity banner) {
        return new AABB(banner.getBlockPos()).expandTowards(0, -1, 0);
    }
}
