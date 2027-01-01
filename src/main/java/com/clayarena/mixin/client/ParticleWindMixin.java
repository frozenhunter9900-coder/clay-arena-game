package com.clayarena.mixin.client;

import com.clayarena.client.Breeze;
import com.clayarena.client.LocalWind;
import net.minecraft.client.particle.Particle;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

/** The arena's local winds (updrafts under the auras, the blast of an impact) carry every particle that moves. */
@Mixin(Particle.class)
public abstract class ParticleWindMixin {
    @Shadow protected double x;
    @Shadow protected double y;
    @Shadow protected double z;

    @ModifyVariable(method = "move", at = @At("HEAD"), argsOnly = true, ordinal = 0)
    private double clayarena$windX(double dx) {
        if (clayarena$debris()) dx += Breeze.x() / 20;
        return LocalWind.calm() ? dx : dx + LocalWind.gust(x, y, z, 0);
    }

    @ModifyVariable(method = "move", at = @At("HEAD"), argsOnly = true, ordinal = 1)
    private double clayarena$windY(double dy) {
        // the auras' own flames already rise by themselves
        return LocalWind.calm() || getClass().getName().startsWith("com.clayarena") ? dy : dy + LocalWind.rise(x, y, z);
    }

    @ModifyVariable(method = "move", at = @At("HEAD"), argsOnly = true, ordinal = 2)
    private double clayarena$windZ(double dz) {
        if (clayarena$debris()) dz += Breeze.z() / 20;
        return LocalWind.calm() ? dz : dz + LocalWind.gust(x, y, z, 1);
    }

    /** Crumbs of broken blocks: the wind takes them away. */
    @Unique
    private boolean clayarena$debris() { return (Object) this instanceof net.minecraft.client.particle.TerrainParticle; }
}
