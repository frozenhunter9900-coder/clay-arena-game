package com.clayarena.mixin.client;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.client.Minecraft;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.LightningBolt;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

/**
 * The arena's own bolts (Match.lightning marks them silent) light up the sky and thunder only for who is near them: a real bolt does
 * so for everybody who has its chunk, with thunder that carries through the whole world. The weather's bolts stay as they are.
 */
@Mixin(LightningBolt.class)
public abstract class LightningMixin {
    @Unique
    private boolean clayarena$far() {
        LightningBolt bolt = (LightningBolt) (Object) this;
        return bolt.isSilent() && Minecraft.getInstance().gameRenderer.getMainCamera().getPosition().distanceTo(bolt.position()) > 70;
    }

    @WrapOperation(method = "tick", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/Level;setSkyFlashTime(I)V"))
    private void clayarena$flash(Level level, int time, Operation<Void> original) { if (!clayarena$far()) original.call(level, time); }

    @WrapOperation(method = "tick", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/Level;playLocalSound(DDDLnet/minecraft/sounds/SoundEvent;Lnet/minecraft/sounds/SoundSource;FFZ)V"))
    private void clayarena$thunder(Level level, double x, double y, double z, SoundEvent sound, SoundSource source, float volume, float pitch, boolean delay, Operation<Void> original) {
        if (!clayarena$far()) original.call(level, x, y, z, sound, source, volume, pitch, delay);
    }
}
