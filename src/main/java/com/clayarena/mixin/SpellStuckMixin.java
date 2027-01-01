package com.clayarena.mixin;

import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Iron's Spells' small magic arrows stay in the ground for 15 seconds, harmless: here one second, or hundreds pile up in a big battle. */
@Pseudo
@Mixin(targets = "io.redspace.ironsspellbooks.entity.spells.small_magic_arrow.SmallMagicArrow")
public abstract class SpellStuckMixin {
    @Shadow protected boolean inGround;
    @Unique private int clayarena$stuck;

    @Inject(method = "tick", at = @At("TAIL"))
    private void clayarena$leave(CallbackInfo ci) {
        Entity me = (Entity) (Object) this;
        if (me.level().isClientSide) return;
        clayarena$stuck = inGround ? clayarena$stuck + 1 : 0;
        if (clayarena$stuck > 20) me.discard();
    }
}
