package com.clayarena;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.thecurator.media.api.CuratorMediaApi;
import com.thecurator.media.api.Overlays;
import io.netty.buffer.ByteBuf;
import net.minecraft.core.BlockPos;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The touch screen fight card: a TV whose VCR has the overlay "fight_desk" shows production everybody with their
 * health, power and the five they mention most, and the coming fights, and they change the card by clicking on the TV. What is picked
 * belongs to the TV, so everybody in front of it sees the same. Every change goes through {@link Backstage#change}, which keeps the
 * fight on the floor out of it. Only the crew gets any of it. Needs Curator Media's tapes; see ClayArena.panel.
 */
public final class FightDesk {
    public static final String OVERLAY = "fight_desk";
    /** Lines of players on a page; fights on a page. */
    public static final int ROWS = 11, FIGHTS = 4;
    /** Lengths of an intermission, in seconds. */
    private static final int[] PAUSES = {30, 60, 120, 180, 300, 420, 600, 900, 1200, 1800, 2700, 3600};
    private static final double REACH = 24;

    private static final class Desk {
        String sort = "line", who, foe, said = "", sure = "";
        int page, fightsPage, kind, pause = 4;
        /** The place on the card somebody else shall take: that fight and who is there now. */
        long fight;
        String slot;
        long saidAt, sureAt, madeAt;
        String state = "{}";
    }

    private static final Map<BlockPos, Desk> DESKS = new HashMap<>();

    private FightDesk() {}

    static void init() { Overlays.add(OVERLAY, "Touch fight card", 0x30D0A0); }

    static void clear() { DESKS.clear(); }

    // ---- what goes over the line

    /** button "" = only show me; seen: what the fight looked like to whoever clicked. */
    public record Tap(BlockPos vcr, String button, String arg, int seen) implements CustomPacketPayload {
        public static final Type<Tap> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(ClayArena.MODID, "desk_tap"));
        public static final StreamCodec<ByteBuf, Tap> CODEC = StreamCodec.composite(BlockPos.STREAM_CODEC, Tap::vcr, ByteBufCodecs.stringUtf8(16), Tap::button, ByteBufCodecs.stringUtf8(128), Tap::arg, ByteBufCodecs.INT, Tap::seen, Tap::new);

        @Override
        public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    public record State(BlockPos vcr, String json) implements CustomPacketPayload {
        public static final Type<State> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(ClayArena.MODID, "desk"));
        public static final StreamCodec<ByteBuf, State> CODEC = StreamCodec.composite(BlockPos.STREAM_CODEC, State::vcr, ByteBufCodecs.stringUtf8(32000), State::json, State::new);

        @Override
        public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    static void register(PayloadRegistrar r) {
        r.playToServer(Tap.TYPE, Tap.CODEC, (p, ctx) -> ctx.enqueueWork(() -> {
            if (ctx.player() instanceof ServerPlayer s) tap(s, p);
        }));
        r.playToClient(State.TYPE, State.CODEC, (p, ctx) -> ctx.enqueueWork(() -> com.clayarena.client.FightDeskTv.state(p.vcr(), p.json())));
    }

    // ---- the server's side

    private static void tap(ServerPlayer p, Tap t) {
        Match m = ClayArena.match();
        if (m == null || m.center() == null || m.level() != p.serverLevel() || !net.neoforged.fml.ModList.get().isLoaded("curator_media")) return;
        if (!p.level().isLoaded(t.vcr) || t.vcr.distToCenterSqr(p.position()) > REACH * REACH || !on(p, t.vcr)) return;
        if (!StadiumPanel.crew(p)) {
            send(p, t.vcr, "{\"no\":true}");
            return;
        }
        if (DESKS.size() > 64) DESKS.clear();
        Desk d = DESKS.computeIfAbsent(t.vcr.immutable(), k -> new Desk());
        long now = System.currentTimeMillis();
        if (!t.button.isEmpty()) {
            try {
                press(m, d, t, p.getGameProfile().getName(), now);
            } catch (NumberFormatException e) {
                return; // not one of ours
            }
        }
        if (!t.button.isEmpty() || now - d.madeAt > 450) {
            d.madeAt = now;
            d.state = show(m, d, now).toString();
        }
        send(p, t.vcr, d.state);
    }

    private static boolean on(ServerPlayer p, BlockPos vcr) {
        var be = p.level().getBlockEntity(vcr);
        List<String> l = be == null ? null : CuratorMediaApi.overlaysOf(be);
        return l != null && l.contains(OVERLAY);
    }

    private static void send(ServerPlayer p, BlockPos vcr, String json) {
        try {
            PacketDistributor.sendToPlayer(p, new State(vcr, json));
        } catch (RuntimeException ignored) { }
    }

    private static void press(Match m, Desk d, Tap t, String by, long now) {
        // what can't be taken back is asked for twice
        boolean sure = d.sure.equals(t.button + t.arg) && now - d.sureAt < 4000;
        d.sure = "";
        switch (t.button) {
            case "sort" -> {
                if (!List.of("power", "health", "line").contains(t.arg)) return;
                d.sort = t.arg;
                d.page = 0;
            }
            case "page" -> d.page = Math.max(0, d.page + (t.arg.equals("+") ? 1 : -1));
            case "fights" -> d.fightsPage = Math.max(0, d.fightsPage + (t.arg.equals("+") ? 1 : -1));
            case "who" -> {
                d.who = t.arg.equals(d.who) ? null : t.arg;
                d.foe = null;
            }
            case "foe" -> d.foe = t.arg.equals(d.foe) ? null : t.arg;
            case "slot" -> { // fight id, a space, who
                int i = t.arg.indexOf(' ');
                if (i < 0) return;
                long fight = Long.parseLong(t.arg.substring(0, i));
                String who = t.arg.substring(i + 1);
                boolean off = fight == d.fight && who.equals(d.slot);
                d.fight = off ? 0 : fight;
                d.slot = off ? null : who;
            }
            case "long" -> d.pause = Math.max(0, Math.min(PAUSES.length - 1, d.pause + (t.arg.equals("+") ? 1 : -1)));
            case "pause" -> { // a fight's id: before it (or not any more); none: as soon as the floor is empty
                JsonObject o = action("pause", by);
                o.addProperty("seconds", PAUSES[d.pause]);
                if (!t.arg.isEmpty()) {
                    long id = Long.parseLong(t.arg);
                    for (Match.Bout b : m.card) if (b.id() == id && Backstage.sig(b).hashCode() == t.seen) o.addProperty("seen", Backstage.sig(b));
                    o.addProperty("fight", id);
                    if (m.pauseBefore(id) > 0) o.addProperty("seconds", 0);
                }
                say(m, d, o, now);
            }
            case "more" -> {
                JsonObject o = action("pauseMove", by);
                o.addProperty("by", Integer.parseInt(t.arg));
                say(m, d, o, now);
            }
            case "resume" -> say(m, d, action("pauseEnd", by), now);
            case "push", "top", "free" -> { // push: who, a space, the place
                int i = t.arg.lastIndexOf(' ');
                String who = t.button.equals("push") && i > 0 ? t.arg.substring(0, i) : d.who;
                if (who == null) return;
                JsonObject o = action("push", by);
                o.addProperty("viewer", who);
                o.addProperty("place", t.button.equals("top") ? 1 : t.button.equals("free") ? 0 : Integer.parseInt(t.arg.substring(i + 1)));
                say(m, d, o, now);
            }
            case "kind" -> d.kind = (d.kind + 1) % Backstage.KINDS.size();
            case "swap" -> swap(m, d, t, by, now);
            case "fight" -> {
                if (d.who == null || d.foe == null) return;
                JsonObject o = action("add", by);
                o.addProperty("kind", "");
                o.addProperty("after", 0);
                o.add("red", one(d.who));
                o.add("blue", one(d.foe));
                if (say(m, d, o, now)) d.who = d.foe = null;
            }
            case "new" -> {
                JsonObject o = action("add", by);
                o.addProperty("kind", Backstage.KINDS.get(d.kind));
                say(m, d, o, now);
            }
            case "redraw" -> {
                if (!sure) {
                    d.sure = t.button + t.arg;
                    d.sureAt = now;
                    return;
                }
                JsonObject o = action("redraw", by);
                o.add("seen", open(m));
                say(m, d, o, now);
            }
            case "remove", "up", "down" -> {
                long id = Long.parseLong(t.arg);
                Match.Bout b = null;
                for (Match.Bout x : m.card) if (x.id() == id) b = x;
                if (b == null || Backstage.sig(b).hashCode() != t.seen) {
                    said(d, "The card changed just now: look again", now);
                    return;
                }
                if (t.button.equals("remove")) {
                    if (!sure) {
                        d.sure = t.button + t.arg;
                        d.sureAt = now;
                        return;
                    }
                    JsonObject o = action("remove", by);
                    o.addProperty("fight", id);
                    o.addProperty("seen", Backstage.sig(b));
                    say(m, d, o, now);
                    return;
                }
                List<Long> l = Backstage.open(m);
                int at = l.indexOf(id), to = at + (t.button.equals("up") ? -1 : 1);
                if (at < 0 || to < 0 || to >= l.size()) return;
                JsonObject o = action("order", by);
                o.add("seen", array(l));
                java.util.Collections.swap(l, at, to);
                o.add("order", array(l));
                say(m, d, o, now);
            }
            default -> { }
        }
    }

    /** Whoever is picked in the list takes the place picked on the card; are they on the card too, the two trade places. */
    private static void swap(Match m, Desk d, Tap t, String by, long now) {
        if (d.who == null || d.slot == null || d.who.equals(d.slot)) return;
        Match.Bout to = null, from = null;
        List<Long> open = Backstage.open(m);
        for (Match.Bout b : m.card) {
            if (!open.contains(b.id())) continue;
            if (b.id() == d.fight) to = b;
            else if (b.all().stream().anyMatch(v -> v.id.equals(d.who))) from = b;
        }
        if (to == null || to.all().stream().noneMatch(v -> v.id.equals(d.slot))) {
            d.slot = null;
            said(d, "That place is not on the card any more", now);
            return;
        }
        JsonObject o;
        if (from != null) {
            o = action("trade", by);
            JsonObject a = new JsonObject(), b = new JsonObject();
            a.addProperty("fight", to.id());
            a.addProperty("seen", Backstage.sig(to));
            a.addProperty("viewer", d.slot);
            b.addProperty("fight", from.id());
            b.addProperty("seen", Backstage.sig(from));
            b.addProperty("viewer", d.who);
            o.add("a", a);
            o.add("b", b);
        } else {
            o = action("set", by);
            o.addProperty("fight", to.id());
            o.addProperty("seen", Backstage.sig(to));
            o.addProperty("kind", to.mode());
            JsonArray red = new JsonArray(), blue = new JsonArray();
            for (Viewers.Viewer v : to.red()) red.add(v.id.equals(d.slot) ? d.who : v.id);
            for (Viewers.Viewer v : to.blue()) blue.add(v.id.equals(d.slot) ? d.who : v.id);
            o.add("red", red);
            o.add("blue", blue);
        }
        if (say(m, d, o, now)) d.slot = d.who = d.foe = null;
    }

    private static JsonObject action(String what, String by) {
        JsonObject o = new JsonObject();
        o.addProperty("action", what);
        o.addProperty("who", by);
        return o;
    }

    private static JsonArray one(String id) {
        JsonArray a = new JsonArray();
        a.add(id);
        return a;
    }

    private static JsonArray array(List<Long> l) {
        JsonArray a = new JsonArray();
        l.forEach(a::add);
        return a;
    }

    private static JsonArray open(Match m) { return array(Backstage.open(m)); }

    private static boolean say(Match m, Desk d, JsonObject o, long now) {
        int gone = Backstage.firstOpen(m); // the screen counts from the next fight, the whole card from its first
        JsonObject a = Backstage.change(m, o);
        String said = java.util.regex.Pattern.compile("(?<=\\b[Ff]ight )\\d{1,3}\\b").matcher(a.get("said").getAsString()).replaceAll(r -> Integer.parseInt(r.group()) > gone ? String.valueOf(Integer.parseInt(r.group()) - gone) : r.group());
        said(d, said, now);
        return a.get("ok").getAsBoolean();
    }

    private static void said(Desk d, String s, long now) {
        d.said = s;
        d.saidAt = now;
    }

    // ---- what is on the screen

    private static JsonObject show(Match m, Desk d, long now) {
        JsonObject o = new JsonObject();
        // on the floor: only to look at
        JsonArray floor = new JsonArray();
        if (m.duel != null && !m.big()) for (Duel.Fighter x : m.duel.f) {
            if (floor.size() == 2) break;
            JsonObject j = new JsonObject();
            j.addProperty("n", x.viewer.name);
            j.addProperty("h", Math.max(0, Math.round(x.health)));
            j.addProperty("m", Math.round(x.maxHealth));
            floor.add(j);
        }
        o.add("floor", floor);
        if (m.duel != null && !m.big() && m.duel.f.length > 2) o.addProperty("title", m.floorTitle());
        // the coming fights
        List<Long> open = Backstage.open(m);
        List<Match.Bout> fights = new ArrayList<>();
        for (Match.Bout b : m.card) if (open.contains(b.id())) fights.add(b);
        d.fightsPage = Math.min(d.fightsPage, Math.max(0, (fights.size() - 1) / FIGHTS));
        JsonArray card = new JsonArray();
        for (int i = d.fightsPage * FIGHTS; i < Math.min(fights.size(), (d.fightsPage + 1) * FIGHTS); i++) {
            Match.Bout b = fights.get(i);
            JsonObject j = new JsonObject();
            j.addProperty("id", String.valueOf(b.id()));
            j.addProperty("at", i + 1);
            j.addProperty("k", b.mode().isEmpty() ? "1v1" : m.modeName(b.mode()));
            j.addProperty("seen", Backstage.sig(b).hashCode());
            if (m.pauseBefore(b.id()) > 0) j.addProperty("pause", m.pauseBefore(b.id()));
            j.add("r", side(b.red()));
            j.add("b", side(b.blue()));
            card.add(j);
        }
        o.add("card", card);
        o.addProperty("fights", fights.size());
        o.addProperty("fightsPage", d.fightsPage);
        // everybody
        List<Viewers.Viewer> pool = m.poolNow(), all = new ArrayList<>(pool);
        Set<Viewers.Viewer> in = new HashSet<>(all);
        for (Viewers.Viewer v : m.viewers.all()) if (in.add(v)) all.add(v);
        all.removeIf(v -> v.away);
        if (d.sort.equals("power")) all.sort(Comparator.comparingDouble((Viewers.Viewer v) -> -power(v)));
        else if (d.sort.equals("health")) all.sort(Comparator.comparingDouble((Viewers.Viewer v) -> -m.healthNow(v)));
        d.page = Math.min(d.page, Math.max(0, (all.size() - 1) / ROWS));
        List<Viewers.Viewer> rows = all.subList(Math.min(all.size(), d.page * ROWS), Math.min(all.size(), (d.page + 1) * ROWS));
        double best = 1;
        for (Viewers.Viewer v : rows) best = Math.max(best, m.healthNow(v));
        Viewers.Viewer picked = d.who != null ? m.viewers.get(d.who) : d.slot != null ? m.viewers.get(d.slot) : null;
        Set<String> ask = new HashSet<>();
        for (Viewers.Viewer v : rows) ask.add(v.id);
        if (picked != null) ask.add(picked.id);
        Map<String, List<Rivals.Count>> after = m.mentionsOf(ask, 5);
        JsonArray people = new JsonArray();
        for (Viewers.Viewer v : rows) {
            JsonObject j = person(m, v, best, after);
            int place = pool.indexOf(v);
            if (place >= 0) j.addProperty("at", place + 1);
            people.add(j);
        }
        o.add("people", people);
        o.addProperty("page", d.page);
        o.addProperty("pages", (all.size() + ROWS - 1) / ROWS);
        o.addProperty("all", all.size());
        o.addProperty("pool", pool.size());
        if (picked != null) o.add("picked", person(m, picked, Math.max(best, m.healthNow(picked)), after));
        if (d.who != null) o.addProperty("who", d.who);
        if (d.foe != null) o.addProperty("foe", d.foe);
        if (d.slot != null) {
            o.addProperty("slot", d.slot);
            o.addProperty("fight", String.valueOf(d.fight));
        }
        o.addProperty("long", PAUSES[d.pause]);
        if (m.pauseLeft() > 0) o.addProperty("pause", m.pauseLeft());
        else if (m.pauseWanted() > 0) o.addProperty("soon", m.pauseWanted());
        o.addProperty("sort", d.sort);
        String kind = Backstage.KINDS.get(d.kind);
        o.addProperty("kind", kind.isEmpty() ? "1v1" : m.modeName(kind));
        if (now - d.sureAt < 4000 && !d.sure.isEmpty()) o.addProperty("sure", d.sure);
        if (now - d.saidAt < 8000) o.addProperty("said", d.said);
        return o;
    }

    private static double power(Viewers.Viewer v) { return v.strength; }

    private static JsonArray side(List<Viewers.Viewer> l) {
        JsonArray a = new JsonArray();
        for (Viewers.Viewer v : l) {
            JsonObject o = new JsonObject();
            o.addProperty("id", v.id);
            o.addProperty("n", v.name);
            a.add(o);
        }
        return a;
    }

    private static JsonObject person(Match m, Viewers.Viewer v, double best, Map<String, List<Rivals.Count>> after) {
        JsonObject o = new JsonObject();
        double h = m.healthNow(v);
        o.addProperty("id", v.id);
        o.addProperty("n", v.name);
        o.addProperty("p", Math.round(power(v)));
        o.addProperty("x", Math.round(v.tapBoost * 100) / 100.0);
        o.addProperty("h", Math.round(h));
        o.addProperty("f", Math.round(1000 * h / best) / 1000.0);
        o.addProperty("w", v.wins);
        if (m.fighting(v) >= 0) o.addProperty("now", true);
        if (v.sitOut) o.addProperty("out", true);
        JsonArray at = new JsonArray();
        for (Rivals.Count c : after.getOrDefault(v.id, List.of())) {
            Viewers.Viewer w = m.viewers.get(c.who());
            if (w == null) continue;
            JsonObject j = new JsonObject();
            j.addProperty("id", w.id);
            j.addProperty("n", w.name);
            j.addProperty("c", c.times());
            at.add(j);
        }
        o.add("says", at);
        if (v.pushed >= 0) o.addProperty("up", true);
        return o;
    }
}
