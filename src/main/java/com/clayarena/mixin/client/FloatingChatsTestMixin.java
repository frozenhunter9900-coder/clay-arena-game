package com.clayarena.mixin.client;

import com.clayarena.ClayArena;
import com.clayarena.GuardNet;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.lang.reflect.Method;

/**
 * Chats Flotantes 3D's test mode (F7) makes up chat messages. With the arena running, each one goes to the arena
 * instead: the made-up user becomes a viewer with a soldier in the stands and the message shows in a bubble over it.
 * Real messages and test donations are left to Chats Flotantes.
 */
@Pseudo
@Mixin(targets = "dev.loquendo.floatnote.FloatNoteClient", remap = false)
public abstract class FloatingChatsTestMixin {
    private static Method clayarena$simulated, clayarena$user, clayarena$text, clayarena$kind;

    @Inject(method = "receive(Ldev/loquendo/floatnote/ChatMessage;)V", at = @At("HEAD"), cancellable = true, remap = false, require = 0)
    private void clayarena$toArena(@Coerce Object msg, CallbackInfo ci) {
        try {
            var cfg = ClayArena.config();
            if (cfg == null || !cfg.floatingTestToArena || ClayArena.match() == null) return;
            if (clayarena$simulated == null) {
                Class<?> c = msg.getClass();
                clayarena$simulated = c.getDeclaredMethod("simulated");
                clayarena$user = c.getDeclaredMethod("user");
                clayarena$text = c.getDeclaredMethod("text");
                clayarena$kind = c.getDeclaredMethod("eventKind");
                for (Method m : new Method[]{clayarena$simulated, clayarena$user, clayarena$text, clayarena$kind}) m.setAccessible(true);
            }
            if (!(Boolean) clayarena$simulated.invoke(msg)) return;
            Object kind = clayarena$kind.invoke(msg);
            if (kind != null && !"NONE".equals(kind.toString())) return; // donations, gifts, follows stay as cards
            String user = String.valueOf(clayarena$user.invoke(msg));
            String text = String.valueOf(clayarena$text.invoke(msg));
            net.neoforged.neoforge.network.PacketDistributor.sendToServer(new GuardNet.ClientChat(
                    user.length() > 64 ? user.substring(0, 64) : user, text.length() > 500 ? text.substring(0, 500) : text));
            ci.cancel();
        } catch (Throwable ignored) {
            // anything unexpected: leave the message to Chats Flotantes
        }
    }
}
