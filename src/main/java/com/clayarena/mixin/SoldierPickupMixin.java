package com.clayarena.mixin;

import com.clayarena.Soldiers;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import net.minecraft.world.entity.Entity;
import org.objectweb.asm.Opcodes;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Tiny Soldiers' own soldiers take armor, weapons, shields and materials off the floor. An arena soldier must not: the arena hands
 * things out itself (Match.pickUp), and what Tiny Soldiers took was lost for the viewer. Its check number 5 does nothing.
 */
@Pseudo
@Mixin(targets = "com.tinysoldiers.entity.TinySoldierEntity")
public abstract class SoldierPickupMixin {
    @ModifyExpressionValue(method = "tick", require = 0, at = @At(value = "FIELD", opcode = Opcodes.GETFIELD, ordinal = 0,
            target = "Lcom/tinysoldiers/entity/TinySoldierEntity;currentCheckIndex:I"))
    private int clayarena$hands(int check) {
        Entity me = (Entity) (Object) this;
        return me.getTags().contains(Soldiers.TAG) || me.getTags().contains(Soldiers.AUDIENCE_TAG) ? 5 : check;
    }
}
