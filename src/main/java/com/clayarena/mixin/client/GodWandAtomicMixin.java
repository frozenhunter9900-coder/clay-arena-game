package com.clayarena.mixin.client;

import com.clayarena.client.GodWandFx;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.blaze3d.vertex.PoseStack;
import java.util.Map;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Constant;
import org.spongepowered.asm.mixin.injection.ModifyConstant;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** God Wand's I am Atomic, shrunk around the soldier that casts it while an arena spell is on (see GodWandFx). */
@Pseudo
@Mixin(targets = "net.godwand.client.AtomicRenderer", remap = false)
public abstract class GodWandAtomicMixin {
    /** Its beam is made of panels: whoever stands inside them would see nothing else, the glow is enough there. */
    @Inject(method = "render", at = @At("HEAD"), cancellable = true, require = 0)
    private static void clayarena$inside(PoseStack pose, net.minecraft.client.Camera camera, float delta, CallbackInfo ci) { if (GodWandFx.big() && GodWandFx.inside() > 0.4f) ci.cancel(); }

    @ModifyVariable(method = "render", at = @At("HEAD"), argsOnly = true, require = 0)
    private static PoseStack clayarena$small(PoseStack pose) {
        if (GodWandFx.is(3)) com.clayarena.client.GodVeil.before();
        return GodWandFx.small(pose);
    }

    @ModifyExpressionValue(method = "render", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/Camera;getPosition()Lnet/minecraft/world/phys/Vec3;"), require = 0)
    private static Vec3 clayarena$eye(Vec3 eye) { return GodWandFx.big() ? GodWandFx.eye(eye) : eye; }

    /** Seen from anywhere in the stadium. */
    @ModifyConstant(method = "render", constant = @Constant(doubleValue = 102400.0), require = 0)
    private static double clayarena$far(double most) { return GodWandFx.big() ? 1e12 : most; }

    /** Full strength for everybody (also its sound): full-size distances mean nothing here. */
    @ModifyReturnValue(method = "distanceGain", at = @At("RETURN"), require = 0)
    private static float clayarena$near(float gain) { return GodWandFx.big() ? 1 : gain; }

    /** No glowing scars left behind at full size. */
    @WrapOperation(method = "receive", at = @At(value = "INVOKE", target = "Ljava/util/Map;put(Ljava/lang/Object;Ljava/lang/Object;)Ljava/lang/Object;"), require = 0)
    private static Object clayarena$noScar(Map<Object, Object> map, Object key, Object value, Operation<Object> put) {
        return GodWandFx.big() && value.getClass().getSimpleName().equals("Scar") ? null : put.call(map, key, value);
    }
}
