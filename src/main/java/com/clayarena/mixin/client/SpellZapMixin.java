package com.clayarena.mixin.client;

import com.clayarena.client.SpellSize;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

/** Iron's Spellbooks' lightning arcs: thin and with small zigzags and branches, still from one end to the other. */
@Pseudo
@Mixin(targets = "io.redspace.ironsspellbooks.particle.ZapParticle")
public abstract class SpellZapMixin {
    @ModifyVariable(method = "drawTube", at = @At("HEAD"), argsOnly = true, ordinal = 1, require = 0)
    private float clayarena$thin(float width) { return width * SpellSize.pieces(); }

    @ModifyExpressionValue(method = "renderLightningPass", at = @At(value = "FIELD", target = "Lio/redspace/ironsspellbooks/particle/ZapParticle;destination:Lnet/minecraft/world/phys/Vec3;"), require = 0)
    private Vec3 clayarena$end(Vec3 to) { return to.add(SpellSize.shift(to)); }

    @ModifyReturnValue(method = "randomOffset", at = @At("RETURN"), require = 0)
    private Vec3 clayarena$calm(Vec3 v) { return v.scale(SpellSize.spells()); }
}
