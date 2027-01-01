package com.clayarena.mixin.client;

import com.clayarena.client.Voices;
import net.minecraft.client.Options;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.options.OptionsSubScreen;
import net.minecraft.client.gui.screens.options.SoundOptionsScreen;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** "Soldier Voices" right under the master volume in Music & Sounds. */
@Mixin(SoundOptionsScreen.class)
public abstract class SoundOptionsMixin extends OptionsSubScreen {
    private SoundOptionsMixin(Screen last, Options options, Component title) { super(last, options, title); }

    @Inject(method = "addOptions", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/components/OptionsList;addBig(Lnet/minecraft/client/OptionInstance;)V", ordinal = 0, shift = At.Shift.AFTER))
    private void clayarena$voices(CallbackInfo ci) { if (list != null) list.addBig(Voices.slider()); }
}
