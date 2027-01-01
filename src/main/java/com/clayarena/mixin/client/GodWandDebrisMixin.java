package com.clayarena.mixin.client;

import com.clayarena.client.GodWandFx;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** The mod's own flying rubble is as big as at full size and lands in the stands: the arena throws its own. */
@Pseudo
@Mixin(targets = "net.godwand.client.ImpactDebrisRenderer", remap = false)
public abstract class GodWandDebrisMixin {
    @Inject(method = {"receive", "groundWave"}, at = @At("HEAD"), cancellable = true, require = 0)
    private static void clayarena$none(CallbackInfo ci) { if (GodWandFx.big()) ci.cancel(); }
}
