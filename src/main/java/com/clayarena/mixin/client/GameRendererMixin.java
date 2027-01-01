package com.clayarena.mixin.client;

import com.clayarena.client.ImpactFx;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.renderer.GameRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Impact frames go over the finished world, under the HUD (and also with the HUD hidden). */
@Mixin(GameRenderer.class)
public abstract class GameRendererMixin {
    @Inject(method = "render", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/LevelRenderer;doEntityOutline()V", shift = At.Shift.AFTER))
    private void clayarena$impactFrame(DeltaTracker delta, boolean renderLevel, CallbackInfo ci) {
        ImpactFx.draw(delta.getGameTimeDeltaTicks());
    }
}
