package com.clayarena.mixin.client;

import com.clayarena.client.GodWandFx;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** No arena spell shakes anybody's own view. */
@Pseudo
@Mixin(targets = "net.godwand.client.GodWandCinematicEngine", remap = false)
public abstract class GodWandStillMixin {
    @Inject(method = {"addTrauma", "holdTrauma", "setFovPunch", "setFovFocus"}, at = @At("HEAD"), cancellable = true, require = 0)
    private static void clayarena$still(CallbackInfo ci) { if (GodWandFx.active()) ci.cancel(); }
}
