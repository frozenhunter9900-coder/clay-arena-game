package com.clayarena.mixin;

import com.clayarena.Soldiers;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;

import java.util.List;
import java.util.function.Predicate;

/** Tiny Soldiers looks for soldiers nearby in its tick and does nothing with the answer: left out for the stands. */
@Pseudo
@Mixin(targets = "com.tinysoldiers.entity.TinySoldierEntity")
public abstract class CrowdSoldierMixin {
    @WrapOperation(method = "tick", require = 0, at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/Level;getEntitiesOfClass(Ljava/lang/Class;Lnet/minecraft/world/phys/AABB;Ljava/util/function/Predicate;)Ljava/util/List;"))
    private List<?> clayarena$crowd(Level level, Class<?> type, AABB box, Predicate<?> which, Operation<List<?>> original) {
        return Soldiers.crowd(this) ? List.of() : original.call(level, type, box, which);
    }
}
