package com.clayarena.mixin.client;

import com.clayarena.client.FarView;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;

/** A TV at the other end of a big arena keeps moving: Vista freezes the picture from its update distance on (see FarView). */
@Pseudo
@Mixin(targets = "net.mehvahdjukaar.vista.client.renderer.TvBlockEntityRenderer", remap = false)
public abstract class TvFarMixin {
    @ModifyExpressionValue(method = "render(Lnet/mehvahdjukaar/vista/common/tv/TVBlockEntity;FLcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;II)V",
            at = @At(value = "INVOKE", target = "Ljava/lang/Double;doubleValue()D"), require = 0)
    private double clayarena$live(double blocks) { return FarView.live(blocks); }
}
