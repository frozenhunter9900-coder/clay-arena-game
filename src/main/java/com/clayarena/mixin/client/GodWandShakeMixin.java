package com.clayarena.mixin.client;

import com.clayarena.client.GodWandFx;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;

/** A shrunk blast never moves anybody's own view. */
@Pseudo
@Mixin(targets = "net.godwand.client.AtomicCinematic", remap = false)
public abstract class GodWandShakeMixin {
    @ModifyExpressionValue(method = "applyShake", at = @At(value = "INVOKE", target = "Lnet/godwand/skill/AtomicSequence;shake(D)F"), require = 0)
    private static float clayarena$calm(float shake) { return GodWandFx.big() ? 0 : shake; }
}
