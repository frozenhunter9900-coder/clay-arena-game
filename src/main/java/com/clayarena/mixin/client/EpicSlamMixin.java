package com.clayarena.mixin.client;

import com.clayarena.ArenaConfig;
import com.clayarena.ClayArena;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Epic Fight's greatsword dash tilts the ground's blocks up for some seconds: not in the versus arena, its floor stays whole. */
@Pseudo
@Mixin(targets = "yesman.epicfight.api.utils.LevelUtil")
public abstract class EpicSlamMixin {
    @Inject(method = "circleSlamFracture(Lnet/minecraft/world/entity/LivingEntity;Lnet/minecraft/world/level/Level;Lnet/minecraft/world/phys/Vec3;DZZZ)Z", at = @At("HEAD"), cancellable = true, require = 0)
    private static void clayarena$whole(LivingEntity caster, Level level, Vec3 at, double radius, boolean noSound, boolean noParticle, boolean hurt, CallbackInfoReturnable<Boolean> done) {
        ArenaConfig cfg = ClayArena.config();
        if (level.isClientSide && cfg != null && cfg.wholeFloor(at.x, at.y, at.z)) done.setReturnValue(false);
    }
}
