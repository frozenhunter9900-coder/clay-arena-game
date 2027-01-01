package com.clayarena.mixin.client;

import com.clayarena.client.GodTv;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.mojang.blaze3d.pipeline.RenderTarget;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import org.joml.Matrix4f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** The TVs show a God Wand spell and the shield (see GodTv); without one Vista stays as it is set. */
@Pseudo
@Mixin(targets = "net.mehvahdjukaar.vista.client.renderer.VistaLevelRenderer", remap = false)
public abstract class GodWandTvMixin {
    @ModifyReturnValue(method = "skipsModRenderEvents", at = @At("RETURN"), require = 0)
    private static boolean clayarena$spell(boolean skip) { return skip && !GodTv.on(); }

    @ModifyReturnValue(method = "calculateRenderDistance", at = @At("RETURN"), require = 0)
    private static Integer clayarena$far(Integer blocks) { return com.clayarena.client.FarView.feed(blocks); }

    @Inject(method = "renderLevel", at = @At("HEAD"), require = 0)
    private static void clayarena$begin(Minecraft mc, RenderTarget target, Camera camera, float delta, Matrix4f projection, CallbackInfo ci) {
        com.clayarena.client.TvCost.kind(target.width + "x" + target.height);
        GodTv.begin(target, camera);
    }

    @Inject(method = "renderLevel", at = @At("RETURN"), require = 0)
    private static void clayarena$end(Minecraft mc, RenderTarget target, Camera camera, float delta, Matrix4f projection, CallbackInfo ci) {
        GodTv.end();
    }

    @Inject(method = "doRender", at = @At("HEAD"), require = 0)
    private static void clayarena$from(CallbackInfo ci) { com.clayarena.client.TvCost.begin(); }

    @Inject(method = "doRender", at = @At("RETURN"), require = 0)
    private static void clayarena$to(CallbackInfo ci) { com.clayarena.client.TvCost.end(); }
}
