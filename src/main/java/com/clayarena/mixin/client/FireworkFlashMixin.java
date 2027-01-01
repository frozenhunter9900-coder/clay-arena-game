package com.clayarena.mixin.client;

import com.clayarena.client.ClayArenaClient;
import com.clayarena.client.SpellSize;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** The glow of a firework burst is 14 blocks wide and has a size of its own, which Particle.scale does not reach. */
@Mixin(targets = "net.minecraft.client.particle.FireworkParticles$OverlayParticle")
public abstract class FireworkFlashMixin {
    @ModifyReturnValue(method = "getQuadSize", at = @At("RETURN"))
    private float clayarena$small(float size) { return size * ClayArenaClient.fireworkScale() * SpellSize.spells(); }
}
