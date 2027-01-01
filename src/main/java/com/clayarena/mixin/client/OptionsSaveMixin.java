package com.clayarena.mixin.client;

import com.clayarena.client.FarView;
import net.minecraft.client.Options;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** The draw distance near an arena is only borrowed: options.txt always gets the player's own one. */
@Mixin(Options.class)
public class OptionsSaveMixin {
    @Inject(method = "save", at = @At("HEAD"))
    private void clayarena$own(CallbackInfo ci) { FarView.saving((Options) (Object) this, true); }

    @Inject(method = "save", at = @At("RETURN"))
    private void clayarena$far(CallbackInfo ci) { FarView.saving((Options) (Object) this, false); }
}
