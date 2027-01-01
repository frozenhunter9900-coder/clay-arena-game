package com.clayarena.mixin.client;

import com.clayarena.client.SpellSize;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.renderer.block.BlockRenderDispatcher;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** The ground and fire that earthquake and raise hell throw up: pebbles instead of blocks. */
@Pseudo
@Mixin(targets = "io.redspace.ironsspellbooks.particle.FallingBlockParticle")
public abstract class SpellBlockMixin {
    @Shadow(remap = false) private BlockState blockState;

    /** The versus arena's floor stays whole: no ground is thrown up there, only the fire. (ParticleEngineMixin leaves it out.) */
    @Inject(method = "<init>*", at = @At("RETURN"), require = 0)
    private void clayarena$whole(CallbackInfo ci) {
        if (blockState != null && blockState.canOcclude()) SpellSize.wholeFloor((net.minecraft.client.particle.Particle) (Object) this);
    }

    @WrapOperation(method = "globalrender", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/block/BlockRenderDispatcher;getBlockModel(Lnet/minecraft/world/level/block/state/BlockState;)Lnet/minecraft/client/resources/model/BakedModel;"), require = 0)
    private static BakedModel clayarena$small(BlockRenderDispatcher d, BlockState state, Operation<BakedModel> get, @Local PoseStack ps) {
        float k = SpellSize.pieces(), top = state.canOcclude() ? 1 : 0; // ground comes out of the floor, fire stands on it
        ps.translate(0.5f, top, 0.5f);
        ps.scale(k, k, k);
        ps.translate(-0.5f, -top, -0.5f);
        return get.call(d, state);
    }
}
