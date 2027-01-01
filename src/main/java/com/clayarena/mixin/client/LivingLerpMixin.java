package com.clayarena.mixin.client;

import com.clayarena.ClayArena;
import com.clayarena.EpicFight;
import com.clayarena.Soldiers;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

/** A fighter's place comes every tick with Epic Fight: go there at once, not over three ticks, or the body trails behind its own steps. */
@Mixin(LivingEntity.class)
public abstract class LivingLerpMixin {
    @ModifyVariable(method = "lerpTo", at = @At("HEAD"), argsOnly = true, ordinal = 0)
    private int clayarena$now(int steps) {
        return (Object) this instanceof Mob m && !m.isNoAi() && EpicFight.installed() && ClayArena.config().epicFight
                && BuiltInRegistries.ENTITY_TYPE.getKey(m.getType()).equals(Soldiers.SOLDIER_ID) ? 1 : steps;
    }

    /** The legs go as fast as the ground does, for a body of this size. */
    @ModifyArg(method = "updateWalkAnimation", index = 0, at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/WalkAnimationState;update(FF)V"))
    private float clayarena$legs(float speed) {
        LivingEntity me = (LivingEntity) (Object) this;
        if (!me.level().isClientSide || !BuiltInRegistries.ENTITY_TYPE.getKey(me.getType()).equals(Soldiers.SOLDIER_ID)) return speed;
        double x = me.getX() - me.xo, z = me.getZ() - me.zo, way = Math.sqrt(x * x + z * z);
        return way > 0.5 ? speed : way < 0.002 ? 0 : Soldiers.legs(way, me.getScale());
    }
}
