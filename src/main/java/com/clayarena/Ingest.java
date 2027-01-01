package com.clayarena;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentLinkedQueue;

/**
 * The only door between the TikTok bridge and Minecraft: a tiny HTTP server on 127.0.0.1 (nothing outside this PC
 * can reach it).
 *   POST /event    one normalized event or an array of them (see ViewerEvent); queued, handled on the server thread
 *   GET  /state    JSON snapshot for the overlay
 *   GET  /overlay  the browser overlay (add as an OBS Browser Source)
 *   GET  /health   "ok"
 *   GET/POST /backstage  the crew's page (see Backstage), only with its key
 * Duplicate event ids (bridge retries, double feeds) are dropped here.
 */
public final class Ingest {
    private HttpServer http;
    private final ConcurrentLinkedQueue<ViewerEvent> queue = new ConcurrentLinkedQueue<>();
    private final Map<String, Boolean> seen = new LinkedHashMap<>(4096, 0.75f, false) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Boolean> e) { return size() > 4000; }
    };
    private volatile String state = "{}";
    public volatile long received, rejected;

    public void start(int port) {
        try {
            http = HttpServer.create(new InetSocketAddress(InetAddress.getByName("127.0.0.1"), port), 0);
            http.createContext("/", this::handle);
            http.setExecutor(null);
            http.start();
            ClayArena.LOGGER.info("Clay Arena: listening for the TikTok bridge on http://127.0.0.1:{}/ (overlay: /overlay)", port);
        } catch (IOException e) {
            ClayArena.LOGGER.error("Clay Arena: could not open port {} ({}). Change \"port\" in clayarena.json.", port, e.toString());
        }
    }

    public void stop() {
        if (http != null) http.stop(0);
        http = null;
    }

    public boolean listening() { return http != null; }

    /** Hands queued events to the match (server thread). */
    public void drain(Match match, int max) {
        for (int i = 0; i < max; i++) {
            ViewerEvent e = queue.poll();
            if (e == null) return;
            try {
                match.handle(e);
            } catch (RuntimeException ex) {
                ClayArena.LOGGER.warn("Clay Arena: event {} failed: {}", e, ex.toString());
            }
        }
    }

    /** Used by /arena like|gift|chat so test events take exactly the same path. */
    public void offer(ViewerEvent e) { queue.add(e); }

    private void handle(HttpExchange ex) throws IOException {
        try {
            ex.getResponseHeaders().add("Access-Control-Allow-Origin", "*");
            ex.getResponseHeaders().add("Access-Control-Allow-Headers", "*");
            String path = ex.getRequestURI().getPath();
            String method = ex.getRequestMethod();
            if (method.equalsIgnoreCase("OPTIONS")) {
                ex.sendResponseHeaders(204, -1);
            } else if (path.equals("/event") && method.equalsIgnoreCase("POST")) {
                String body = new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                int accepted = accept(body);
                reply(ex, 200, "application/json", "{\"accepted\":" + accepted + "}");
            } else if (path.equals("/viewer") && method.equalsIgnoreCase("POST")) {
                viewer(ex);
            } else if (path.equals("/backstage")) {
                backstage(ex, method);
            } else if (path.equals("/hammer") && method.equalsIgnoreCase("POST")) {
                hammer(ex);
            } else if (path.equals("/state")) {
                reply(ex, 200, "application/json", state);
            } else if (path.equals("/overlay") || path.equals("/overlay.html")) {
                try (InputStream in = Ingest.class.getResourceAsStream("/assets/clayarena/overlay.html")) {
                    reply(ex, 200, "text/html; charset=utf-8", in == null ? "overlay missing" : new String(in.readAllBytes(), StandardCharsets.UTF_8));
                }
            } else if (path.equals("/health")) {
                reply(ex, 200, "text/plain", "ok");
            } else {
                reply(ex, 404, "text/plain", "not found");
            }
        } finally {
            ex.close();
        }
    }

    /** The Discord app (see ViewerStore.request). Browsers always send an Origin: no web page may change viewers. */
    private void viewer(HttpExchange ex) throws IOException {
        JsonObject answer = null;
        if (ex.getRequestHeaders().getFirst("Origin") == null) {
            try {
                JsonObject o = JsonParser.parseString(new String(ex.getRequestBody().readNBytes(4096), StandardCharsets.UTF_8)).getAsJsonObject();
                if ("give".equals(str(o, "action"))) answer = give(str(o, "discord"), str(o, "value"), str(o, "field"));
                else answer = ClayArena.viewerStore().request(str(o, "action"), str(o, "discord"), str(o, "field"), str(o, "value"));
            } catch (RuntimeException e) {
                answer = null;
            }
        }
        reply(ex, answer == null ? 400 : 200, "application/json", answer == null ? "{\"error\":\"bad request\"}" : answer.toString());
    }

    /** What the crew sees (GET) and changes (POST). */
    private static void backstage(HttpExchange ex, String method) throws IOException {
        if (!Backstage.allowed(ex.getRequestHeaders().getFirst("Origin"), ex.getRequestHeaders().getFirst("X-Backstage-Key"))) {
            reply(ex, 403, "text/plain", "closed");
            return;
        }
        Match m = ClayArena.match();
        if (m == null) {
            reply(ex, 503, "text/plain", "no arena");
            return;
        }
        if (method.equalsIgnoreCase("GET")) {
            reply(ex, 200, "application/json", Backstage.state());
            return;
        }
        java.util.concurrent.CompletableFuture<JsonObject> done = null;
        try {
            JsonObject o = JsonParser.parseString(new String(ex.getRequestBody().readNBytes(16384), StandardCharsets.UTF_8)).getAsJsonObject();
            java.util.concurrent.atomic.AtomicInteger turn = new java.util.concurrent.atomic.AtomicInteger(); // 1 = it is being done, 2 = too late
            done = m.level().getServer().submit(() -> turn.compareAndSet(0, 1) ? Backstage.change(m, o) : null);
            JsonObject a;
            try {
                a = done.get(2000, java.util.concurrent.TimeUnit.MILLISECONDS);
            } catch (java.util.concurrent.TimeoutException e) {
                a = turn.compareAndSet(0, 2) ? null : done.get(5000, java.util.concurrent.TimeUnit.MILLISECONDS); // it began: wait for how it ends
            }
            if (a == null) reply(ex, 503, "text/plain", "busy");
            else reply(ex, 200, "application/json", a.toString());
        } catch (Exception e) {
            ClayArena.LOGGER.warn("Clay Arena backstage: a change failed", e);
            reply(ex, 400, "text/plain", "failed");
        }
    }

    /** The program that kicks and bans on Twitch, YouTube and Discord (see Bans.request), with the crew page's key. */
    private static void hammer(HttpExchange ex) throws IOException {
        if (!Backstage.allowed(ex.getRequestHeaders().getFirst("Origin"), ex.getRequestHeaders().getFirst("X-Backstage-Key"))) {
            reply(ex, 403, "text/plain", "closed");
            return;
        }
        Match m = ClayArena.match();
        if (m == null) {
            reply(ex, 503, "text/plain", "no arena");
            return;
        }
        try {
            JsonObject o = JsonParser.parseString(new String(ex.getRequestBody().readNBytes(4096), StandardCharsets.UTF_8)).getAsJsonObject();
            JsonObject a = m.level().getServer().submit(() -> m.bans.request(o)).get(2000, java.util.concurrent.TimeUnit.MILLISECONDS);
            if (a == null) reply(ex, 400, "text/plain", "failed");
            else reply(ex, 200, "application/json", a.toString());
        } catch (Exception e) {
            reply(ex, 503, "text/plain", "busy");
        }
    }

    /** Hands an item over, on the server thread. {result: given | away | gone | better | full | self | busy}. */
    private static JsonObject give(String from, String to, String item) {
        Match m = ClayArena.match();
        if (m == null || from == null || to == null || item == null) return null;
        JsonObject o = new JsonObject();
        var done = m.level().getServer().submit(() -> m.giveTo(from, to, item));
        String r;
        try {
            r = done.get(1500, java.util.concurrent.TimeUnit.MILLISECONDS);
        } catch (Exception e) {
            done.cancel(false); // not started yet: it won't be
            r = "busy";
        }
        o.addProperty("result", r);
        return o;
    }

    private int accept(String body) {
        JsonElement root;
        try {
            root = JsonParser.parseString(body);
        } catch (RuntimeException e) {
            rejected++;
            return 0;
        }
        int n = 0;
        if (root.isJsonArray()) {
            for (JsonElement el : root.getAsJsonArray()) if (acceptOne(el)) n++;
        } else if (acceptOne(root)) {
            n++;
        }
        return n;
    }

    private boolean acceptOne(JsonElement el) {
        if (el == null || !el.isJsonObject()) {
            rejected++;
            return false;
        }
        JsonObject o = el.getAsJsonObject();
        String type = str(o, "type"), user = str(o, "userId");
        if (type == null || user == null || user.isBlank()) {
            rejected++;
            return false;
        }
        user = ViewerEvent.inside(part(str(o, "platform")), part(str(o, "platformId")), user);
        String id = str(o, "eventId");
        if (id != null) {
            synchronized (seen) {
                if (seen.put(id, Boolean.TRUE) != null) return false; // duplicate
            }
        }
        if (type.equals("like")) { // TikTok's own total for this LIVE
            DropParty.heard(str(o, "roomId"), num(o, "roomLikes", 0));
            LikeRecord.heard(str(o, "roomId"), many(o, "roomLikes"));
        }
        int count = num(o, "count", 1);
        if (count < 0 || count > 100000 && !type.equals("like")) {
            rejected++;
            return false;
        }
        String nick = str(o, "nickname");
        if ((nick == null || nick.isBlank()) && user.indexOf('/') > 0) nick = str(o, "userId"); // never "youtube/UC..." above a soldier
        if (nick != null && nick.length() > 32) nick = nick.substring(0, 32);
        String image = str(o, "image");
        if (image != null && (!image.startsWith("https://") || image.length() > 600)) image = null; // TikTok's gift picture only
        String emotes = str(o, "emotes");
        if (emotes != null && (emotes.isBlank() || emotes.length() > 600)) emotes = null;
        String gift = tidy(str(o, "giftName"));
        int coins = num(o, "diamonds", 0);
        if (type.equals("gift")) { // its fixed value, not what TikTok says this time
            GiftTable.Fixed f = GiftTable.game().of(str(o, "giftId"), gift, coins, ClayArena.config() == null ? 0 : ClayArena.config().rvbBiomeCoins);
            gift = f.name();
            coins = f.coins();
        }
        String role = str(o, "role"), mentions = str(o, "mentions");
        if (role != null && !role.equals("mod") && !role.equals("host")) role = null;
        if (mentions != null && mentions.length() > 600) mentions = null;
        queue.add(new ViewerEvent(type, user.length() > 64 ? user.substring(0, 64) : user, nick, count,
                gift, coins, str(o, "text"), id, image, part(str(o, "platform")), part(str(o, "platformId")), emotes, role, mentions));
        received++;
        return true;
    }

    /** A platform name or id is short and plain, or it is not used. */
    private static String part(String s) { return s != null && s.matches("[A-Za-z0-9_-]{1,64}") ? s : null; }

    /** TikTok ends the name "Gold Boxing Gloves" with a line break (seen in the logs, 12-29). */
    private static String tidy(String s) { return s == null ? null : s.replaceAll("\\s+", " ").strip(); }

    private static String str(JsonObject o, String k) {
        JsonElement e = o.get(k);
        return e == null || e.isJsonNull() || !e.isJsonPrimitive() ? null : e.getAsString();
    }

    /** A number that may be bigger than two billion. */
    private static long many(JsonObject o, String k) {
        try {
            JsonElement e = o.get(k);
            return e == null || e.isJsonNull() ? 0 : e.getAsLong();
        } catch (RuntimeException ex) {
            return 0;
        }
    }

    private static int num(JsonObject o, String k, int def) {
        try {
            JsonElement e = o.get(k);
            return e == null || e.isJsonNull() ? def : e.getAsInt();
        } catch (RuntimeException ex) {
            return def;
        }
    }

    private static void reply(HttpExchange ex, int status, String type, String text) throws IOException {
        byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().add("Content-Type", type);
        ex.getResponseHeaders().add("Cache-Control", "no-store");
        ex.sendResponseHeaders(status, bytes.length);
        try (OutputStream out = ex.getResponseBody()) {
            out.write(bytes);
        }
    }

    /** Rebuilds the overlay snapshot (server thread, a few times a second). */
    public void snapshot(Match m) {
        JsonObject o = new JsonObject();
        o.addProperty("phase", m.phase.name());
        o.addProperty("match", m.finished + 1);
        o.addProperty("secondsLeft", m.secondsLeft());
        o.addProperty("winner", m.winner);
        o.addProperty("watching", m.seated());
        long tick = m.level().getServer().getTickCount();
        JsonArray fighters = new JsonArray();
        for (int i = 0; i < 2; i++) {
            JsonObject f = new JsonObject();
            Viewers.Viewer v = m.fighters[i];
            f.addProperty("side", Match.SIDE_NAMES[i]);
            f.addProperty("name", v == null ? null : v.name);
            f.addProperty("material", v == null ? null : v.material);
            f.addProperty("auraColor", v == null ? ViewerStore.WHITE : v.auraColor);
            f.addProperty("strength", v == null ? (Number) 0 : Num.whole(v.strength));
            if (m.duel != null && m.duel.f.length > 1) {
                Duel.Fighter d = m.duel.f[i == 1 && m.kingFight() ? m.duel.foeOf(0) : i];
                f.addProperty("health", Num.whole(d.health));
                f.addProperty("maxHealth", Num.whole(d.maxHealth));
                f.addProperty("guard", d.guard.name());
                f.addProperty("attack", d.windingUp() ? d.attackDir.name() : null);
                f.addProperty("hits", d.hits);
                f.addProperty("blocks", d.blocks);
                f.addProperty("parries", d.parries);
            f.addProperty("swings", d.swings);
            f.addProperty("whiffs", d.whiffs);
            f.addProperty("dodges", d.dodges);
            f.addProperty("feints", d.feints);
            f.addProperty("clashes", d.clashes);
            f.addProperty("combos", d.comboSteps);
                f.addProperty("damageBuff", tick < d.damageUntil ? d.damageMult : 1);
                f.addProperty("unblockable", d.unblockable);
            } else {
                f.addProperty("health", 0);
                f.addProperty("maxHealth", 0);
            }
            fighters.add(f);
        }
        o.add("fighters", fighters);
        JsonArray queue = new JsonArray();
        var q = m.waitingLine();
        for (int i = 0; i < Math.min(8, q.size()); i++) {
            JsonObject j = new JsonObject();
            j.addProperty("name", q.get(i).name);
            j.addProperty("diamonds", q.get(i).diamonds);
            queue.add(j);
        }
        o.add("queue", queue);
        JsonArray feed = new JsonArray();
        for (Feed.Line l : m.feed.recent()) {
            JsonObject j = new JsonObject();
            j.addProperty("text", l.text());
            j.addProperty("color", l.color());
            j.addProperty("time", l.time());
            feed.add(j);
        }
        o.add("feed", feed);
        state = o.toString();
    }
}
