package com.clayarena.mixin.client;

import com.clayarena.client.GodTv;
import com.clayarena.client.GodWandFx;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** The glow round the gate, the swords and the ice: no flash, no shaking picture (seizure safety), and only on the screen. */
@Pseudo
@Mixin(targets = "net.godwand.client.GatePostFx", remap = false)
public abstract class GodWandGlowMixin {
    @Inject(method = "process(FFFFFFFFFF)V", at = @At("HEAD"), cancellable = true, require = 0)
    private static void clayarena$calm(CallbackInfo ci) {
        if (GodTv.drawing()) ci.cancel(); // its filter is made for the screen, not for a TV's picture
        else if (GodWandFx.big()) GodWandFx.calm();
    }

    @ModifyVariable(method = "process(FFFFFFFFFF)V", at = @At("HEAD"), argsOnly = true, ordinal = 1, require = 0)
    private static float clayarena$burst(float v) { return GodWandFx.big() ? v * 0.3f : v; }

    @ModifyVariable(method = "process(FFFFFFFFFF)V", at = @At("HEAD"), argsOnly = true, ordinal = 5, require = 0)
    private static float clayarena$ink(float v) { return GodWandFx.big() ? 0 : v; }

    @ModifyVariable(method = "process(FFFFFFFFFF)V", at = @At("HEAD"), argsOnly = true, ordinal = 7, require = 0)
    private static float clayarena$warp(float v) { return GodWandFx.big() ? 0 : v; }
}
