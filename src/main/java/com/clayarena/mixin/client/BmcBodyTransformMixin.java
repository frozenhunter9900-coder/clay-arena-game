package com.clayarena.mixin.client;

import com.clayarena.ClayArena;
import com.clayarena.client.ClayArenaClient;
import com.clayarena.client.SoldierPose;
import com.mojang.blaze3d.vertex.PoseStack;
import dev.kosmx.playerAnim.impl.animation.AnimationApplier;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Better Mob Combat Reimagined moves and tilts the whole mob with the player animation's "body" track, in player
 * units: on a tiny soldier that pivots above its head and tips the whole body over. Replace it with the same motion
 * shrunk to the soldier (twist, lean and step), or skip it if bodyMotion is off.
 */
@Pseudo
@Mixin(targets = "bmc_re.better_mob_combat.internal.mobanim.EmbeddedPlayerAnimator", remap = false)
public abstract class BmcBodyTransformMixin {
    @Inject(method = "applyBodyTransform", at = @At("HEAD"), cancellable = true, remap = false, require = 0)
    private static void clayarena$soldierBody(AnimationApplier anim, PoseStack ps, float tickDelta, CallbackInfo ci) {
        if (!ClayArenaClient.blockBodyTransform()) return;
        ci.cancel();
        var cfg = ClayArena.config();
        if ((cfg == null || cfg.bodyMotion) && ClayArenaClient.rendering instanceof LivingEntity e) {
            SoldierPose.bodyTransform(anim, ps, tickDelta, e);
        }
    }
}
