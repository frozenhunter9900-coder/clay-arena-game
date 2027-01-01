package com.clayarena.mixin.client;

import com.clayarena.client.LocalWind;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Living Wind only knows one wind for the whole world; this adds the impact blast to it around the fighters. */
@Pseudo
@Mixin(targets = "com.macatmovie.livingwind.client.ClientWindState", remap = false)
public abstract class LivingWindMixin {
    /** Living Wind's strong wind is about 1; the blast is in blocks per tick. */
    private static final float CLAYARENA$SCALE = 5f;

    @Inject(method = "windXAt(DDD)F", at = @At("RETURN"), cancellable = true, require = 0)
    private static void clayarena$x(double x, double y, double z, CallbackInfoReturnable<Float> cir) {
        if (!LocalWind.calm()) cir.setReturnValue(cir.getReturnValueF() + (float) LocalWind.gust(x, y, z, 0) * CLAYARENA$SCALE);
    }

    @Inject(method = "windZAt(DDD)F", at = @At("RETURN"), cancellable = true, require = 0)
    private static void clayarena$z(double x, double y, double z, CallbackInfoReturnable<Float> cir) {
        if (!LocalWind.calm()) cir.setReturnValue(cir.getReturnValueF() + (float) LocalWind.gust(x, y, z, 1) * CLAYARENA$SCALE);
    }
}
