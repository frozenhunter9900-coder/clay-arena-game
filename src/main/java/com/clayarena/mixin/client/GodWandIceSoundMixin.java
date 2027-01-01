package com.clayarena.mixin.client;

import com.clayarena.client.GodWandFx;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

/** The ice is heard where it is seen. */
@Pseudo
@Mixin(targets = "net.godwand.client.IceAuraSounds", remap = false)
public abstract class GodWandIceSoundMixin {
    @ModifyVariable(method = "cast", at = @At("HEAD"), argsOnly = true, ordinal = 0, require = 0)
    private static Vec3 clayarena$heard(Vec3 at) { return GodWandFx.is(7) ? GodWandFx.real(at) : at; }
}
