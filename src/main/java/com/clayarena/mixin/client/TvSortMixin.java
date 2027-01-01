package com.clayarena.mixin.client;

import com.clayarena.client.GodTv;
import com.clayarena.client.TvSaver;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * For Sodium the eye jumped from the streamer to the TV's camera and back with every picture, and all the glass and water in
 * between was sorted anew each time. The sorting stays with the streamer (Vista does the same for its mirrors).
 */
@Pseudo
@Mixin(targets = "net.caffeinemc.mods.sodium.client.render.SodiumWorldRenderer", remap = false)
public abstract class TvSortMixin {
    @Shadow private double lastCameraPitch;

    @ModifyExpressionValue(method = "setupTerrain", at = @At(value = "INVOKE", target = "Lorg/joml/Vector3d;equals(Ljava/lang/Object;)Z"), require = 0)
    private boolean clayarena$stay(boolean same) { return same || GodTv.drawing() && TvSaver.on("sort"); }

    /** What is in view is looked up anew for each of the two all the same. */
    @Inject(method = "setupTerrain", at = {@At("HEAD"), @At("RETURN")}, require = 0)
    private void clayarena$look(CallbackInfo ci) { if (GodTv.drawing()) lastCameraPitch = Double.NaN; }
}
