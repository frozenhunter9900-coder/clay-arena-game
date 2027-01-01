package com.clayarena.client;

import com.clayarena.ClayArena;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.neoforged.neoforge.client.event.ClientChatReceivedEvent;
import net.neoforged.neoforge.client.event.RenderLivingEvent;
import net.neoforged.neoforge.common.NeoForge;

import java.io.File;

/**
 * Only for test runs on a copy (-Dclayarena.stats=true; otherwise nothing here runs): how well it runs every 5 seconds,
 * a picture for every "SHOT name" in chat, and the end when a file "quit" appears. So no script has to touch the window.
 */
final class TestHooks {
    private TestHooks() {}

    static final boolean ON = Boolean.getBoolean("clayarena.stats");
    private static boolean hooked;
    private static int drawn, ticks;
    private static String shot;

    static void tick(Minecraft mc) {
        if (!hooked) {
            hooked = true;
            TvCost.init();
            NeoForge.EVENT_BUS.addListener((RenderLivingEvent.Pre<?, ?> e) -> drawn++);
            NeoForge.EVENT_BUS.addListener((ClientChatReceivedEvent e) -> {
                var m = java.util.regex.Pattern.compile("SHOT (\\w+)").matcher(e.getMessage().getString());
                if (m.find()) shot = m.group(1);
                var h = java.util.regex.Pattern.compile("HIT (-?\\d+) (-?\\d+) (-?\\d+)").matcher(e.getMessage().getString());
                if (h.find()) mc.execute(() -> mc.gameMode.startDestroyBlock(new net.minecraft.core.BlockPos(Integer.parseInt(h.group(1)), Integer.parseInt(h.group(2)), Integer.parseInt(h.group(3))), net.minecraft.core.Direction.UP));
            });
        }
        if (shot != null) {
            String name = shot;
            shot = null;
            File f = new File(mc.gameDirectory, "screenshots/" + name + ".png");
            if (f.exists()) f.delete();
            Screenshot.grab(mc.gameDirectory, name + ".png", mc.getMainRenderTarget(), c -> ClayArena.LOGGER.info("Clay Arena took {}", name));
        }
        if (++ticks % 100 != 0 || mc.level == null) return;
        var server = mc.getSingleplayerServer();
        ClayArena.LOGGER.info("Clay Arena stats: {} fps, tick {} ms, view {}, {} entities, {} soldiers drawn a second", mc.getFps(), server == null ? -1 : Math.round(server.getAverageTickTimeNanos() / 1e5) / 10.0, mc.options.renderDistance().get(), mc.level.getEntityCount(), drawn / 5);
        drawn = 0;
        TvCost.log();
        if (new File(mc.gameDirectory, "quit").exists()) mc.stop();
    }
}
