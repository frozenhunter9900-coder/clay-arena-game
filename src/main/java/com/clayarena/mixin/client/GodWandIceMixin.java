package com.clayarena.mixin.client;

import com.clayarena.client.GodVeil;
import com.clayarena.client.GodWandFx;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.Camera;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** The ice spears and the cut at the arena's size (see GodWandFx). */
@Pseudo
@Mixin(targets = "net.godwand.client.IceDomainRenderer", remap = false)
public abstract class GodWandIceMixin {
    @ModifyVariable(method = "render", at = @At("HEAD"), argsOnly = true, require = 0)
    private static PoseStack clayarena$small(PoseStack pose) {
        if (!GodWandFx.is(7)) return pose;
        GodVeil.before();
        return GodWandFx.small(pose);
    }

    /** The fight still shows through it. */
    @Inject(method = "render", at = @At("RETURN"), require = 0)
    private static void clayarena$veil(PoseStack pose, Camera camera, float delta, CallbackInfo ci) { if (GodWandFx.is(7)) GodVeil.show(GodWandFx.veil()); }

    @ModifyExpressionValue(method = {"render0", "planBloom"}, at = @At(value = "INVOKE", target = "Lnet/minecraft/client/Camera;getPosition()Lnet/minecraft/world/phys/Vec3;"), require = 0)
    private static Vec3 clayarena$eye(Vec3 eye) { return GodWandFx.is(7) ? GodWandFx.eye(eye) : eye; }

    /** It pulls in what would be too far to draw: at the arena's size nothing is. */
    @ModifyExpressionValue(method = "render0", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/GameRenderer;getDepthFar()F"), require = 0)
    private static float clayarena$deep(float far) { return GodWandFx.is(7) ? (float) (far / GodWandFx.scale()) : far; }

    @Inject(method = "groundAt", at = @At("HEAD"), cancellable = true, require = 0)
    private static void clayarena$field(ClientLevel level, BlockPos.MutableBlockPos at, int x, int z, CallbackInfoReturnable<Double> cir) { if (GodWandFx.is(7)) cir.setReturnValue(GodWandFx.floor()); }

    @ModifyExpressionValue(method = "*", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/multiplayer/ClientLevel;getHeight(Lnet/minecraft/world/level/levelgen/Heightmap$Types;II)I"), require = 0)
    private static int clayarena$flat(int top) { return GodWandFx.is(7) ? (int) Math.floor(GodWandFx.floor()) : top; }
}
