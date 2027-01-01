package com.clayarena.mixin;

import com.clayarena.Soldiers;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Soldiers in the stands don't look for people to push away, every tick, each of them. Fighters still do. */
@Mixin(LivingEntity.class)
public abstract class CrowdPushMixin {
    @Inject(method = "pushEntities", at = @At("HEAD"), cancellable = true)
    private void clayarena$crowd(CallbackInfo ci) {
        if (Soldiers.crowd(this)) ci.cancel();
    }
}
