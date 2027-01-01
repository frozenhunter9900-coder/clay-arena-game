package com.clayarena.mixin.client;

import com.clayarena.client.SpellSize;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;

/** Iron's Spellbooks' beams: thinner, just as long. */
@Pseudo
@Mixin(targets = {"io.redspace.ironsspellbooks.entity.spells.ray_of_frost.RayOfFrostRenderer",
        "io.redspace.ironsspellbooks.entity.spells.eldritch_blast.EldritchBlastRenderer",
        "io.redspace.ironsspellbooks.entity.spells.sunbeam.SunbeamRenderer"})
public abstract class SpellBeamMixin {
    @ModifyExpressionValue(method = "render", at = @At(value = "INVOKE", target = "Lnet/minecraft/util/Mth;clampedLerp(FFF)F"), require = 0)
    private float clayarena$thin(float width) { return width * SpellSize.spells(); }
}
