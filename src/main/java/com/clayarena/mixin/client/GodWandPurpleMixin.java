package com.clayarena.mixin.client;

import com.clayarena.client.GodTv;
import com.clayarena.client.GodWandFx;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

/** God Wand's Purple, shrunk around the soldier that casts it while an arena spell is on (see GodWandFx). */
@Pseudo
@Mixin(targets = "net.godwand.client.BlueRedRenderer", remap = false)
public abstract class GodWandPurpleMixin {
    @WrapOperation(method = "draw", at = @At(value = "INVOKE", target = "Lnet/godwand/client/BlueRedRenderer;emit(Lcom/mojang/blaze3d/vertex/VertexConsumer;Lorg/joml/Matrix4f;Lnet/minecraft/world/phys/Vec3;Lnet/minecraft/world/phys/Vec3;IF)I"), require = 0)
    private static int clayarena$small(VertexConsumer v, Matrix4f m, Vec3 eye, Vec3 look, int layer, float partial, Operation<Integer> draw) {
        if (!GodWandFx.active()) return draw.call(v, m, eye, look, layer, partial);
        return draw.call(v, new Matrix4f(m).scale((float) GodWandFx.scale()), GodWandFx.eye(eye), look, layer, partial);
    }

    /** The glow on the screen sits where the shrunk spell is. */
    @ModifyExpressionValue(method = "planBloom", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/Camera;getPosition()Lnet/minecraft/world/phys/Vec3;"), require = 0)
    private static Vec3 clayarena$eye(Vec3 eye) { return GodWandFx.eye(eye); }

    /** No black and white flash frames over the whole stream (seizure safety). */
    @ModifyArg(method = "flushPostFx", at = @At(value = "INVOKE", target = "Lnet/godwand/client/GatePostFx;process(FFFFFFFFFF)V"), index = 5, require = 0)
    private static float clayarena$noFlash(float ink) { return GodWandFx.active() ? 0 : ink; }

    /** Its glow filter is made for the screen, not for a TV's picture. */
    @WrapWithCondition(method = "flushPostFx", at = @At(value = "INVOKE", target = "Lnet/godwand/client/GatePostFx;process(FFFFFFFFFF)V"), require = 0)
    private static boolean clayarena$screenOnly(float a, float b, float c, float d, float e, float f, float g, float h, float i, float j) { return !GodTv.drawing(); }

    @ModifyVariable(method = "spray", at = @At("HEAD"), argsOnly = true, ordinal = 0, require = 0)
    private static Vec3 clayarena$at(Vec3 p) { return GodWandFx.real(p); }

    @ModifyVariable(method = "spray", at = @At("HEAD"), argsOnly = true, ordinal = 1, require = 0)
    private static Vec3 clayarena$slow(Vec3 v) { return GodWandFx.active() ? v.scale(GodWandFx.scale()) : v; }

    @ModifyVariable(method = "sound", at = @At("HEAD"), argsOnly = true, ordinal = 0, require = 0)
    private static Vec3 clayarena$heard(Vec3 at) { return GodWandFx.real(at); }
}
