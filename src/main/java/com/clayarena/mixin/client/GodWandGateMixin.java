package com.clayarena.mixin.client;

import com.clayarena.client.GodVeil;
import com.clayarena.client.GodWandFx;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.Camera;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Silent Gate at the arena's size (see GodWandFx). */
@Pseudo
@Mixin(targets = "net.godwand.client.SilentGateRenderer", remap = false)
public abstract class GodWandGateMixin {
    @ModifyVariable(method = "render", at = @At("HEAD"), argsOnly = true, require = 0)
    private static PoseStack clayarena$small(PoseStack pose) {
        if (!GodWandFx.is(5)) return pose;
        GodVeil.before();
        return GodWandFx.small(pose);
    }

    /** The fight still shows through it. */
    @Inject(method = "render", at = @At("RETURN"), require = 0)
    private static void clayarena$veil(PoseStack pose, Camera camera, float delta, CallbackInfo ci) { if (GodWandFx.is(5)) GodVeil.show(GodWandFx.veil()); }

    @ModifyExpressionValue(method = {"render", "planBloom", "wands", "depthPrepass"}, at = @At(value = "INVOKE", target = "Lnet/minecraft/client/Camera;getPosition()Lnet/minecraft/world/phys/Vec3;"), require = 0)
    private static Vec3 clayarena$eye(Vec3 eye) { return GodWandFx.is(5) ? GodWandFx.eye(eye) : eye; }

    /** It pulls in what would be too far to draw: at the arena's size nothing is. */
    @ModifyExpressionValue(method = "render", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/GameRenderer;getDepthFar()F"), require = 0)
    private static float clayarena$deep(float far) { return GodWandFx.is(5) ? (float) (far / GodWandFx.scale()) : far; }
}
