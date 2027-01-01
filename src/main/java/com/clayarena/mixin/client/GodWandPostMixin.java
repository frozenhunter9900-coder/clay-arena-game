package com.clayarena.mixin.client;

import com.clayarena.client.GodTv;
import com.clayarena.client.GodVeil;
import com.clayarena.client.GodWandFx;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.client.renderer.PostChain;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;

/** The glowing volumes of Fuga and I am Atomic are painted over the picture: at the arena's size, and without flash frames. */
@Pseudo
@Mixin(targets = "net.godwand.client.AtomicPostFx", remap = false)
public abstract class GodWandPostMixin {
    @ModifyExpressionValue(method = "renderAfterWorld", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/Camera;getPosition()Lnet/minecraft/world/phys/Vec3;"), require = 0)
    private static Vec3 clayarena$eye(Vec3 eye) { return GodWandFx.big() ? GodWandFx.eye(GodTv.eye(eye)) : GodTv.eye(eye); }

    /** On a TV's picture: that picture's size. */
    @ModifyExpressionValue(method = "renderAfterWorld", at = @At(value = "INVOKE", target = "Lcom/mojang/blaze3d/platform/Window;getWidth()I"), require = 0)
    private static int clayarena$wide(int w) { return GodTv.width(w); }

    @ModifyExpressionValue(method = "renderAfterWorld", at = @At(value = "INVOKE", target = "Lcom/mojang/blaze3d/platform/Window;getHeight()I"), require = 0)
    private static int clayarena$high(int h) { return GodTv.height(h); }

    /** What it reads from the picture's depth is that much further away in the full-size world. */
    @ModifyExpressionValue(method = "renderAfterWorld", at = @At(value = "INVOKE", target = "Lorg/joml/Matrix4f;invert()Lorg/joml/Matrix4f;", ordinal = 0), require = 0)
    private static Matrix4f clayarena$depth(Matrix4f m) { return GodWandFx.big() ? m.scaleLocal((float) (1 / GodWandFx.scale())) : m; }

    /** From inside the blast the fight still shows through the glow. */
    @WrapOperation(method = "renderAfterWorld", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/PostChain;process(F)V"), require = 0)
    private static void clayarena$veil(PostChain chain, float delta, Operation<Void> process) {
        float veil = GodWandFx.big() ? GodWandFx.veil() : 0;
        if (veil > 0.01f) GodVeil.keep();
        process.call(chain, delta);
        if (veil > 0.01f) GodVeil.show(veil);
    }

    /** No black, white or inverted frames over the whole stream (seizure safety). */
    @WrapOperation(method = "renderAfterWorld", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/PostChain;setUniform(Ljava/lang/String;F)V"), require = 0)
    private static void clayarena$noFlash(PostChain chain, String name, float v, Operation<Void> set) {
        if (GodWandFx.big()) switch (name) {
            case "Cut", "ImpactFrames", "ImpactPulse", "ReleaseFlash" -> v = 0;
            case "BloomBurst" -> v *= 0.3f;
            case "Darken" -> v *= 0.6f;
            default -> { }
        }
        set.call(chain, name, v);
    }
}
