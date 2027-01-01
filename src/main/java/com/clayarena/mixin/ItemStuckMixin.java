package com.clayarena.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** A dropped item checks every tick whether it is stuck: in blocks only, without going through every soldier and spell nearby. */
@Mixin(ItemEntity.class)
public abstract class ItemStuckMixin {
    @WrapOperation(method = "tick", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/Level;noCollision(Lnet/minecraft/world/entity/Entity;Lnet/minecraft/world/phys/AABB;)Z"))
    private boolean clayarena$blocksOnly(Level level, Entity self, AABB box, Operation<Boolean> original) {
        return level.noBlockCollision(self, box);
    }
}
