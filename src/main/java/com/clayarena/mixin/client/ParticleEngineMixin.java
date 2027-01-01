package com.clayarena.mixin.client;

import com.clayarena.client.Shrinkable;
import net.minecraft.client.particle.Particle;
import net.minecraft.client.particle.ParticleEngine;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Every particle that appears next to a tiny soldier is shrunk (size and spread) to the soldier's scale. */
@Mixin(ParticleEngine.class)
public abstract class ParticleEngineMixin {
    @Inject(method = "add", at = @At("HEAD"), cancellable = true)
    private void clayarena$shrink(Particle particle, CallbackInfo ci) {
        if (!particle.isAlive() && com.clayarena.client.SpellSize.isSpellParticle(particle)) { // thrown-up ground over a floor that stays whole
            ci.cancel();
            return;
        }
        if (particle instanceof Shrinkable s) s.clayarena$shrinkNearSoldiers();
    }
}
