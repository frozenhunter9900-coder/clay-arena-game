package com.clayarena.mixin.client;

import com.clayarena.client.GodWandFx;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

import java.util.function.Supplier;

/** The sound of a flying Purple follows the shrunk one. */
@Pseudo
@Mixin(targets = "net.godwand.client.BlueRedSounds", remap = false)
public abstract class GodWandSoundMixin {
    @ModifyVariable(method = "fireFollowing", at = @At("HEAD"), argsOnly = true, ordinal = 0, require = 0)
    private static Supplier<Vec3> clayarena$heard(Supplier<Vec3> head) { return () -> GodWandFx.real(head.get()); }
}
