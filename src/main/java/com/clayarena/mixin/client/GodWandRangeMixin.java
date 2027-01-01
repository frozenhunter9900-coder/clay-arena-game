package com.clayarena.mixin.client;

import com.clayarena.client.GodWandFx;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;

/** A shrunk Purple flies on until the arena stops it: the field is wider than its own range at that size. */
@Pseudo
@Mixin(targets = "net.godwand.skill.BlueRedRules", remap = false)
public abstract class GodWandRangeMixin {
    @ModifyReturnValue(method = "shotRange", at = @At("RETURN"), require = 0)
    private static double clayarena$far(double range) { return GodWandFx.active() ? Math.max(range, 60 / GodWandFx.scale()) : range; }
}
