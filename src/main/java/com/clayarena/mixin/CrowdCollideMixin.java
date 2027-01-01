package com.clayarena.mixin;

import com.clayarena.Soldiers;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import java.util.List;

/** Walking in the stands and dropped items only stop at blocks: no search for solid neighbours (boats, shulkers). */
@Mixin(Entity.class)
public abstract class CrowdCollideMixin {
    @WrapOperation(method = "collide", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/Level;getEntityCollisions(Lnet/minecraft/world/entity/Entity;Lnet/minecraft/world/phys/AABB;)Ljava/util/List;"))
    private List<VoxelShape> clayarena$crowd(Level level, Entity self, AABB box, Operation<List<VoxelShape>> original) {
        return self instanceof ItemEntity || Soldiers.crowd(self) ? List.of() : original.call(level, self, box);
    }
}
