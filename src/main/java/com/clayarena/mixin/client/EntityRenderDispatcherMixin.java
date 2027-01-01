package com.clayarena.mixin.client;

import com.clayarena.client.SpellSize;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.EntityRenderDispatcher;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.culling.Frustum;
import com.clayarena.client.ClayArenaClient;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LightningBolt;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Spells and lightning are drawn smaller. */
@Mixin(EntityRenderDispatcher.class)
public abstract class EntityRenderDispatcherMixin {
    /** A spell is drawn closer to the fighters than it is: its own spot may be out of view. */
    @ModifyReturnValue(method = "shouldRender", at = @At("RETURN"))
    private boolean clayarena$inView(boolean seen, Entity e, Frustum view, double x, double y, double z) {
        return seen || SpellSize.shrinks(e)
                || ClayArenaClient.soldier(e) && e.distanceToSqr(x, y, z) < 130 * 130 && view.isVisible(e.getBoundingBox().inflate(0.5)); // so small that the game drops them at 30 blocks: across the big stadium they vanished
    }

    /** The round shadow under a spell stays player-sized and where the spell really is: none at all looks better. Team lights replace it too. */
    @WrapWithCondition(method = "render", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/entity/EntityRenderDispatcher;renderShadow(Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;Lnet/minecraft/world/entity/Entity;FFLnet/minecraft/world/level/LevelReader;F)V"))
    private boolean clayarena$noShadow(PoseStack ps, MultiBufferSource buf, Entity e, float weight, float pt, net.minecraft.world.level.LevelReader level, float size) { return !SpellSize.shrinks(e) && !com.clayarena.client.TeamRings.lit(e); }

    @WrapOperation(method = "render", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/entity/EntityRenderer;render(Lnet/minecraft/world/entity/Entity;FFLcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;I)V"))
    private void clayarena$small(EntityRenderer<Entity> renderer, Entity e, float yaw, float pt, PoseStack ps, MultiBufferSource buf, int light, Operation<Void> draw) {
        float k = SpellSize.of(e);
        if (k == 1) {
            draw.call(renderer, e, yaw, pt, ps, buf, light);
            return;
        }
        double mid = SpellSize.pivot(e);
        ps.pushPose();
        if (SpellSize.shrinks(e)) {
            Vec3 by = SpellSize.shift(e.getPosition(pt));
            ps.translate(by.x, by.y, by.z);
        }
        ps.translate(0, mid, 0);
        float wide = e instanceof LightningBolt ? k * 0.5f : k; // a bolt is thinner still, or it covers the soldier it hits
        ps.scale(wide, k, wide);
        ps.translate(0, -mid, 0);
        draw.call(renderer, e, yaw, pt, ps, buf, light);
        ps.popPose();
    }
}
