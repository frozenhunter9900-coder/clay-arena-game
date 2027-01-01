package com.clayarena.mixin.client;

import com.clayarena.client.ArenaText;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.Gui;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * The big on-screen titles (the "X vs Y" and "... WINS" announcements) shrink to fit inside the centre square that the
 * camcorder viewfinder films (its black bars cover the sides), so they are never cut off on stream.
 */
@Mixin(Gui.class)
public abstract class GuiTitleFitMixin {
    @Shadow private Component title;
    @Shadow private Component subtitle;

    @Inject(method = "renderTitle", at = @At("HEAD"))
    private void clayarena$fitStart(GuiGraphics g, DeltaTracker delta, CallbackInfo ci) {
        float k = 1f;
        if (title != null) {
            var font = Minecraft.getInstance().font;
            int w = g.guiWidth(), h = g.guiHeight();
            float side = Math.min(w, h) * 0.92f;
            float need = Math.max(font.width(title) * 4f, subtitle == null ? 0 : font.width(subtitle) * 2f);
            if (need > side) k = side / need;
        }
        g.pose().pushPose();
        if (k < 1f) {
            float cx = g.guiWidth() / 2f, cy = g.guiHeight() / 2f;
            g.pose().translate(cx, cy, 0);
            g.pose().scale(k, k, 1);
            g.pose().translate(-cx, -cy, 0);
        }
    }

    @Inject(method = "renderTitle", at = @At("RETURN"))
    private void clayarena$fitEnd(GuiGraphics g, DeltaTracker delta, CallbackInfo ci) {
        g.pose().popPose();
    }

    /** The arena's own titles and feed line in the arena's text style (client/ArenaText); anyone else's stay vanilla. */
    @Redirect(method = {"renderTitle", "renderOverlayMessage"}, at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/gui/GuiGraphics;drawStringWithBackdrop(Lnet/minecraft/client/gui/Font;Lnet/minecraft/network/chat/Component;IIII)I"))
    private int clayarena$style(GuiGraphics g, Font font, Component text, int x, int y, int width, int color) {
        return ArenaText.title(g, font, text, x, y, color) ? x + width : g.drawStringWithBackdrop(font, text, x, y, width, color);
    }
}
