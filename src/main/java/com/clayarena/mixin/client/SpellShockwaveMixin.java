package com.clayarena.mixin.client;

import com.clayarena.client.SpellSize;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;

/** Its ring has a size of its own, which Particle.scale does not reach. */
@Pseudo
@Mixin(targets = "io.redspace.ironsspellbooks.particle.ShockwaveParticle")
public abstract class SpellShockwaveMixin {
    @ModifyReturnValue(method = "getQuadSize", at = @At("RETURN"), require = 0)
    private float clayarena$small(float size) { return size * SpellSize.spells(); }
}
