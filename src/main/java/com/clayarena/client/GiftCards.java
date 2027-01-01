package com.clayarena.client;

import com.google.gson.JsonObject;
import net.minecraft.client.Minecraft;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;

/** On a server the bridge can't reach the Chats Flotantes mod on this PC, so this game hands it the gift notices: one card per combo. */
final class GiftCards {
    private static final long QUIET = 3000;
    private record Combo(String name, String gift, int count, long last) {}
    private static final Map<String, Combo> OPEN = new LinkedHashMap<>();
    private static HttpClient http;

    private GiftCards() {}

    static void add(String name, String gift, int count) {
        if (Minecraft.getInstance().getSingleplayerServer() != null || OPEN.size() > 200) return;
        OPEN.merge(name + "|" + gift, new Combo(name, gift, count, System.currentTimeMillis()), (a, b) -> new Combo(name, gift, a.count + b.count, b.last));
    }

    static void tick() {
        if (OPEN.isEmpty()) return;
        long now = System.currentTimeMillis();
        OPEN.values().removeIf(c -> {
            if (now - c.last < QUIET) return false;
            JsonObject o = new JsonObject();
            o.addProperty("platform", "tiktok");
            o.addProperty("user", c.name);
            o.addProperty("text", "sent " + c.gift + (c.count > 1 ? " x" + c.count : "") + "!");
            if (http == null) http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(1)).build();
            http.sendAsync(HttpRequest.newBuilder(URI.create("http://127.0.0.1:8766/message")).timeout(Duration.ofSeconds(2)).header("content-type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(o.toString())).build(), HttpResponse.BodyHandlers.discarding()).exceptionally(e -> null); // the mod is not there, or its door is shut
            return true;
        });
    }
}
