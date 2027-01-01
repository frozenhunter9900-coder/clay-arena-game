package com.clayarena.mixin;

import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.phys.HitResult;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

/** Lets the arena say where exactly a missile hits. */
@Mixin(Projectile.class)
public interface ProjectileHitMixin {
    @Invoker("onHit")
    void clayarena$hit(HitResult at);
}
