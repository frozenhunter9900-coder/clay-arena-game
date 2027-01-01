package com.clayarena;

import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * The RESTART button: Minecraft saves, closes and opens again.
 * All of it happens in a script (restartScript in clayarena.json); this only starts it. Two presses, and only the owner.
 */
final class Restart {
    private Restart() {}

    private static final long APART = 600_000_000L, WINDOW = 6_000_000_000L, AGAIN = 120_000_000_000L; // a held button clicks 5 times a second
    private static long last, armed, started;

    static String press(Match m, ServerPlayer p) {
        MinecraftServer server = m.level().getServer();
        String set = ClayArena.config().restartScript;
        if (p != null ? !server.isSingleplayerOwner(p.getGameProfile()) : !server.isDedicatedServer()) return "Only the owner of this world can restart Minecraft";
        if (set.isBlank()) return "There is no restart script (restartScript in clayarena.json)";
        Path script = Path.of(set);
        if (!Files.isRegularFile(script)) return "Restart script not found: " + script;
        long now = System.nanoTime();
        boolean held = last != 0 && now - last < APART;
        last = now;
        if (started != 0 && now - started < AGAIN) return "The restart is already on its way";
        if (armed == 0 || now - armed > WINDOW) {
            armed = now;
            return "Press again within 6 seconds to restart Minecraft";
        }
        if (held) return "Let go, then press again to restart Minecraft";
        armed = 0;
        try {
            new ProcessBuilder("cmd", "/c", "start", "Clay Arena restart", "powershell", "-NoProfile", "-ExecutionPolicy", "Bypass", "-File", script.toString())
                    .directory(script.getParent().toFile()).redirectInput(ProcessBuilder.Redirect.from(new File("NUL")))
                    .redirectOutput(ProcessBuilder.Redirect.DISCARD).redirectError(ProcessBuilder.Redirect.DISCARD).start();
        } catch (IOException ex) {
            ClayArena.LOGGER.warn("Clay Arena: the restart script did not start: {}", ex.toString());
            return "The restart did not start: " + ex.getMessage();
        }
        started = now;
        m.feed.add("Quick restart! Back in about 2 minutes, everybody keeps their gear", Feed.GOLD);
        return "Restarting: Minecraft saves, closes and opens again";
    }
}
