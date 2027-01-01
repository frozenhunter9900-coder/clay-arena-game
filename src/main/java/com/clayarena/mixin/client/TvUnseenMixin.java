package com.clayarena.mixin.client;

import com.clayarena.client.TvCost;
import com.clayarena.client.TvSaver;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.phys.AABB;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;

/** A TV that isn't in view needs no new picture (see TvSaver). */
@Pseudo
@Mixin(targets = "net.mehvahdjukaar.vista.client.renderer.OcclusionChecker", remap = false)
public abstract class TvUnseenMixin {
    @Shadow private static Frustum mainFrustum;

    @ModifyReturnValue(method = "isOutsideFrustum", at = @At("RETURN"), require = 0)
    private static boolean clayarena$unseen(boolean outside, BlockEntity screen, AABB box, float pt) {
        return outside || mainFrustum != null && TvSaver.on("view") && TvSaver.unseen(box, mainFrustum);
    }

    @ModifyReturnValue(method = "isOccluded", at = @At("RETURN"), require = 0)
    private static boolean clayarena$count(boolean hidden) {
        if (!hidden) TvCost.wanted();
        return hidden;
    }
}
