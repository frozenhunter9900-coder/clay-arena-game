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
import org.spongepowered.asm.mixin.injection.ModifyVariable;

/** The light that falls into the Supernova, at the arena's size. */
@Pseudo
@Mixin(targets = "net.godwand.client.SupernovaAccretionRenderer", remap = false)
public abstract class GodWandNovaRibbonMixin {
    @ModifyVariable(method = "render", at = @At("HEAD"), argsOnly = true, require = 0)
    private static PoseStack clayarena$small(PoseStack pose) {
        if (!GodWandFx.is(6)) return pose;
        GodVeil.before();
        return GodWandFx.small(pose);
    }

    @ModifyExpressionValue(method = "render", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/Camera;getPosition()Lnet/minecraft/world/phys/Vec3;"), require = 0)
    private static Vec3 clayarena$eye(Vec3 eye) { return GodWandFx.is(6) ? GodWandFx.eye(eye) : eye; }
}
