package com.clayarena.mixin.client;

import com.clayarena.client.GodWandFx;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.blaze3d.vertex.PoseStack;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** God Wand's Fuga, shrunk around the soldier that shoots it while an arena spell is on (see GodWandFx). */
@Pseudo
@Mixin(targets = "net.godwand.client.FugaRenderer", remap = false)
public abstract class GodWandFugaMixin {
    @ModifyVariable(method = "render", at = @At("HEAD"), argsOnly = true, require = 0)
    private static PoseStack clayarena$small(PoseStack pose) {
        if (GodWandFx.is(2)) com.clayarena.client.GodVeil.before();
        return GodWandFx.small(pose);
    }

    @ModifyExpressionValue(method = "render", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/Camera;getPosition()Lnet/minecraft/world/phys/Vec3;"), require = 0)
    private static Vec3 clayarena$eye(Vec3 eye) { return GodWandFx.big() ? GodWandFx.eye(eye) : eye; }

    /** Its rings lie on the field, not on whatever stands where a full-size ring would be. */
    @ModifyExpressionValue(method = "groundRing", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/multiplayer/ClientLevel;getHeight(Lnet/minecraft/world/level/levelgen/Heightmap$Types;II)I"), require = 0)
    private static int clayarena$flat(int top) { return GodWandFx.big() ? (int) Math.floor(GodWandFx.floor()) : top; }

    /** Its sparks are as big as a soldier and would come down in the stands. */
    @Inject(method = "particles", at = @At("HEAD"), cancellable = true, require = 0)
    private static void clayarena$noSparks(Minecraft client, CallbackInfo ci) { if (GodWandFx.big()) ci.cancel(); }

    /** No storm cloud for 45 seconds after it. */
    @WrapOperation(method = "tick", at = @At(value = "INVOKE", target = "Ljava/util/List;add(Ljava/lang/Object;)Z"), require = 0)
    private static boolean clayarena$noStorm(List<Object> list, Object storm, Operation<Boolean> add) { return !GodWandFx.big() && add.call(list, storm); }
}
