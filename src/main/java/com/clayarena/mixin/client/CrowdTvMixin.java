package com.clayarena.mixin.client;

import com.clayarena.client.ArmyClient;
import com.clayarena.client.GodTv;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.culling.Frustum;
import net.neoforged.neoforge.client.ClientHooks;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import org.joml.Matrix4f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** The seated crowd on the TVs: Vista leaves out what mods draw into the world, so there it is drawn from here (and only there). */
@Mixin(value = ClientHooks.class, remap = false)
public abstract class CrowdTvMixin {
    @Inject(method = "dispatchRenderStage(Lnet/neoforged/neoforge/client/event/RenderLevelStageEvent$Stage;Lnet/minecraft/client/renderer/LevelRenderer;Lcom/mojang/blaze3d/vertex/PoseStack;Lorg/joml/Matrix4f;Lorg/joml/Matrix4f;ILnet/minecraft/client/Camera;Lnet/minecraft/client/renderer/culling/Frustum;)V", at = @At("HEAD"), require = 0)
    private static void clayarena$crowd(RenderLevelStageEvent.Stage stage, LevelRenderer renderer, PoseStack pose, Matrix4f view, Matrix4f projection, int tick, Camera camera, Frustum frustum, CallbackInfo ci) {
        if (stage != RenderLevelStageEvent.Stage.AFTER_ENTITIES || !GodTv.drawing()) return;
        GodTv.matrices(view, projection);
        ArmyClient.onTv(new RenderLevelStageEvent(stage, renderer, pose, view, projection, tick, Minecraft.getInstance().getTimer(), camera, frustum));
    }
}
