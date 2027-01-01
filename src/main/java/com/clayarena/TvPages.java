package com.clayarena;

import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.fml.loading.FMLPaths;
import net.neoforged.neoforge.network.PacketDistributor;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * The pages of the news and how-to-play TVs, from a server to everybody on it: clayarena-ads.txt and clayarena-howto.txt in the
 * server's config. Looked at every 5 seconds, because the Discord bot puts a new invite in for every stream. In a world of one's
 * own nothing is sent: the TVs read the same files themselves.
 */
final class TvPages {
    private static final int MOST = 30_000;
    private static String ads = "", howto = "";
    private static long stamps = -1;

    private TvPages() {}

    static void tick(MinecraftServer server) {
        if (!server.isDedicatedServer() || server.getTickCount() % 100 != 11) return;
        Path a = FMLPaths.CONFIGDIR.get().resolve("clayarena-ads.txt"), h = a.resolveSibling("clayarena-howto.txt");
        try {
            long s = (Files.exists(a) ? Files.getLastModifiedTime(a).toMillis() : 0) * 31 + (Files.exists(h) ? Files.getLastModifiedTime(h).toMillis() : 0);
            if (s == stamps) return;
            ads = read(a);
            howto = read(h);
            stamps = s;
            for (ServerPlayer p : server.getPlayerList().getPlayers()) send(p);
        } catch (Exception e) { // being written right now: again in 5 seconds
            ClayArena.LOGGER.warn("Clay Arena TV pages: {}", e.toString());
        }
    }

    private static String read(Path f) throws java.io.IOException {
        if (!Files.exists(f)) return "";
        String s = new String(Files.readAllBytes(f), StandardCharsets.UTF_8);
        return s.length() > MOST ? s.substring(0, MOST) : s;
    }

    static void send(ServerPlayer p) {
        if (!p.getServer().isDedicatedServer() || p.hasDisconnected() || ads.isEmpty() && howto.isEmpty()) return;
        try {
            PacketDistributor.sendToPlayer(p, new GuardNet.TvText(ads, howto));
        } catch (RuntimeException ignored) { } // a game with an older arena keeps its own pages
    }
}
