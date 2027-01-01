package com.clayarena.mixin.client;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;

/**
 * The Red vs Blue stadium's TVs are 21 blocks wide, and Vista makes a picture finer the bigger the TV is: 63 million pixels
 * for one of those, many times a second. They get the same picture as the old arena's 7 block TV (108 = 16 * 7 - 4),
 * and that picture's name too: with a name of their own the world was drawn once more for every size of TV.
 */
@Pseudo
@Mixin(targets = "net.mehvahdjukaar.vista.client.textures.perspective.LiveFeedTexturesManager$Handle", remap = false)
public abstract class TvSizeMixin {
    @org.spongepowered.asm.mixin.Shadow @org.spongepowered.asm.mixin.Final private net.minecraft.resources.ResourceLocation textureId;

    @ModifyExpressionValue(method = "lambda$getTexture$0", at = @At(value = "INVOKE", target = "Lnet/mehvahdjukaar/moonlight/api/util/math/Vec2i;x()I"), require = 0)
    private int clayarena$width(int side) { return com.clayarena.client.TvSaver.side(textureId, true, side); }

    @ModifyExpressionValue(method = "lambda$getTexture$0", at = @At(value = "INVOKE", target = "Lnet/mehvahdjukaar/moonlight/api/util/math/Vec2i;y()I"), require = 0)
    private int clayarena$height(int side) { return com.clayarena.client.TvSaver.side(textureId, false, side); }

    /** One picture for all sizes that come out the same. */
    @ModifyExpressionValue(method = {"getTexture", "lambda$getTexture$0"}, at = @At(value = "FIELD", opcode = org.objectweb.asm.Opcodes.GETFIELD,
            target = "Lnet/mehvahdjukaar/vista/client/textures/perspective/LiveFeedTexturesManager$Handle;textureId:Lnet/minecraft/resources/ResourceLocation;"), require = 0)
    private net.minecraft.resources.ResourceLocation clayarena$one(net.minecraft.resources.ResourceLocation own) { return com.clayarena.client.TvSaver.shared(own); }
}
