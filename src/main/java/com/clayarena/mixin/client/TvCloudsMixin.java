package com.clayarena.mixin.client;

import com.clayarena.client.GodTv;
import com.clayarena.client.TvSaver;
import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.renderer.LevelRenderer;
import org.joml.Matrix4f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** What can be left out of a TV's picture: the sky when its camera looks down (the stars and moons cost a third of a picture), and the clouds (gained nothing, off). */
@Mixin(LevelRenderer.class)
public abstract class TvCloudsMixin {
    @WrapWithCondition(method = "renderLevel", require = 0, at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/LevelRenderer;renderClouds(Lcom/mojang/blaze3d/vertex/PoseStack;Lorg/joml/Matrix4f;Lorg/joml/Matrix4f;FDDD)V"))
    private boolean clayarena$clouds(LevelRenderer self, PoseStack ps, Matrix4f view, Matrix4f projection, float pt, double x, double y, double z) {
        return !GodTv.drawing() || !TvSaver.on("clouds");
    }

    @WrapWithCondition(method = "renderLevel", require = 0, at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/LevelRenderer;renderSky(Lorg/joml/Matrix4f;Lorg/joml/Matrix4f;FLnet/minecraft/client/Camera;ZLjava/lang/Runnable;)V"))
    private boolean clayarena$sky(LevelRenderer self, Matrix4f view, Matrix4f projection, float pt, net.minecraft.client.Camera camera, boolean foggy, Runnable fog) {
        return !TvSaver.noSky(camera, projection);
    }
}
