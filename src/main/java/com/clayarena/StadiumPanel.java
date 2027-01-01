package com.clayarena;

import com.thecurator.media.api.CuratorMediaApi;
import com.thecurator.media.api.PanelCameras;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * The arena's cameras on Curator Media's control panel: a crew member puts one of them on a hollow VCR's TV, turns
 * and zooms it, or lets it follow the fight. The automatic cameras go on for every other TV. Needs Curator Media 0.7.7: only
 * loaded when that is there (see ClayArena.panel).
 */
final class StadiumPanel implements PanelCameras {
    private static final double WIDEST = 100, CLOSEST = 4;

    /** One camera in the crew's hands. Angles in degrees, zoom the logarithm of its angle of view. */
    private static final class Hand {
        double yaw, pitch, zoom = Math.log(50), yawV, pitchV, zoomV;
        boolean aimed, follows = true;
        long seen;
    }

    private final Map<String, Hand> hands = new HashMap<>();

    private StadiumPanel() {}

    /** At the start of the game. */
    static void init() {
        CuratorMediaApi.panelCameras(new StadiumPanel());
        CuratorMediaApi.panelCrew(StadiumPanel::crew);
    }

    /** Operators, the owner of the world, and the names of /arena crew. */
    static boolean crew(ServerPlayer p) {
        if (p.hasPermissions(2) || p.server.isSingleplayerOwner(p.getGameProfile())) return true;
        List<String> names = ClayArena.config().panelCrew;
        return names != null && names.stream().anyMatch(n -> n.equalsIgnoreCase(p.getGameProfile().getName()));
    }

    static UUID feed(String id) { return UUID.nameUUIDFromBytes(("clayarena:panel:" + id).getBytes(StandardCharsets.UTF_8)); }

    private static Stadium stadium(ServerLevel level) {
        Match m = ClayArena.match();
        return m == null || m.center() == null || m.level() != level ? null : m.stadium;
    }

    @Override
    public List<Cam> cameras(ServerLevel level) {
        List<Cam> l = new ArrayList<>();
        Stadium s = stadium(level);
        if (s != null) for (Stadium.Lens x : s.lenses()) l.add(new Cam(x.id(), x.name(), feed(x.id()), true, !hands.containsKey(x.id()) || hands.get(x.id()).follows));
        for (ServerPlayer p : level.players()) { // a camcorder in somebody's hand: they do the aiming
            UUID held = CuratorMediaApi.feedInHand(p);
            if (held != null) l.add(new Cam("hand:" + p.getUUID(), p.getGameProfile().getName() + "'s camcorder", held, false, false));
        }
        return l;
    }

    // ---- one viewer's soldier: the shared focus of mod-cams/FOCUS.md. All automatic TVs: 15 seconds; one screen: until it is switched back

    /** The camera on one viewer for the screens that show them; two screens with the same viewer share it. */
    private static final class Solo {
        final String name;
        final Stadium of;
        final Stadium.Solo shot;
        long seen, found, filmed = -1;
        boolean there = true;

        Solo(String id, String name, Stadium of, long now) {
            this.name = name;
            this.of = of;
            shot = of.solo(id);
            seen = found = now;
        }
    }

    private final Map<String, Solo> solos = new HashMap<>();
    /** Names nobody had, and when they were looked for last: not again in every tick. */
    private final Map<String, Long> nobody = new HashMap<>();

    private static Stadium.Found exactly(Stadium s, String name) {
        for (Stadium.Found f : s.findPeople(name, 5000)) if (f.name().equalsIgnoreCase(name)) return f;
        return null;
    }

    @Override
    public List<String> people(ServerLevel level, String part, int most) {
        Stadium s = stadium(level);
        return s == null ? List.of() : s.findPeople(part, most).stream().map(Stadium.Found::name).distinct().toList();
    }

    @Override
    public Cam person(ServerLevel level, String name) {
        Stadium s = stadium(level);
        if (s == null) return null;
        long now = level.getServer().getTickCount();
        String key = name.toLowerCase(java.util.Locale.ROOT);
        Solo x = solos.get(key);
        if (x != null && x.of != s) {
            solos.remove(key);
            x = null;
        }
        if (x == null) {
            Long asked = nobody.get(key);
            if (asked != null && now >= asked && now - asked < 20) return null;
            Stadium.Found f = exactly(s, name);
            if (f == null) {
                if (nobody.size() > 100) nobody.clear();
                nobody.put(key, now);
                return null;
            }
            nobody.remove(key);
            solos.put(key, x = new Solo(f.id(), f.name(), s, now));
        } else if (now - x.found >= 100) { // left for good: that screen goes back to automatic until they are here again
            x.found = now;
            x.there = exactly(s, x.name) != null;
        }
        return x.there ? new Cam(PERSON + name, "@" + x.name, feed(PERSON + key), false, true) : null;
    }

    @Override
    public void focusAll(ServerLevel level, String name, String by) {
        Stadium s = stadium(level);
        if (s == null) return;
        if (name.isEmpty()) {
            s.focusAuto(by);
            return;
        }
        Stadium.Found f = exactly(s, name);
        Viewers.Viewer v = f == null ? null : ClayArena.match().viewers.get(f.id());
        String said = v == null ? "No soldier of " + name + " is here now" : s.focus(v, by, ClayArena.config().stadiumFocusSeconds).text();
        for (ServerPlayer p : level.players()) if (p.getGameProfile().getName().equals(by)) p.displayClientMessage(net.minecraft.network.chat.Component.literal(said), true);
    }

    @Override
    public String focusedAll(ServerLevel level) {
        Stadium s = stadium(level);
        Stadium.Now on = s == null ? null : s.focusNow();
        return on == null ? "" : on.name();
    }

    private void film(ServerLevel level, Set<String> ids, long now) {
        for (String id : ids) {
            if (!id.startsWith(PERSON) || person(level, id.substring(PERSON.length())) == null) continue;
            String key = id.substring(PERSON.length()).toLowerCase(java.util.Locale.ROOT);
            Solo x = solos.get(key);
            if (x.filmed == now) continue; // (typed in another way on another screen)
            x.filmed = now;
            x.seen = now;
            Stadium.Shot t = x.shot.tick();
            if (t != null) CuratorMediaApi.driveCamera(level, feed(PERSON + key), t.eye().add(Vec3.directionFromRotation(t.pitch(), t.yaw()).scale(0.3)), t.yaw(), t.pitch(), t.fov(), t.cut());
        }
        solos.values().removeIf(x -> now - x.seen > 100 || now < x.seen);
    }

    private static float[] towards(Vec3 from, Vec3 to) {
        Vec3 d = to.subtract(from);
        return new float[]{(float) (Mth.atan2(d.z, d.x) * Mth.RAD_TO_DEG - 90), (float) (-Mth.atan2(d.y, d.horizontalDistance()) * Mth.RAD_TO_DEG)};
    }

    @Override
    public void onAir(ServerLevel level, Set<String> ids) {
        Stadium s = stadium(level);
        if (s == null) return;
        long now = level.getServer().getTickCount();
        film(level, ids, now);
        for (Stadium.Lens x : s.lenses()) {
            if (!ids.contains(x.id())) continue;
            Hand h = hands.computeIfAbsent(x.id(), k -> new Hand());
            boolean cut = !h.aimed || now - h.seen > 5 || now < h.seen;
            h.seen = now;
            if (!h.aimed) { // the first time: over the middle of the arena
                float[] a = towards(x.eye(), ClayArena.match().center().add(0, 1, 0));
                h.yaw = a[0];
                h.pitch = a[1];
                h.aimed = true;
            }
            Stadium.Aim to = h.follows ? s.action(x) : null;
            if (to != null) {
                float[] a = towards(x.eye(), to.look());
                double zoom = Math.log(Mth.clamp(to.angle(), CLOSEST, WIDEST));
                if (cut) {
                    h.yaw = a[0];
                    h.pitch = a[1];
                    h.zoom = zoom;
                    h.yawV = h.pitchV = h.zoomV = 0;
                } else {
                    double[] r = Stadium.follow(h.yaw, h.yaw + Mth.wrapDegrees(a[0] - h.yaw), h.yawV, 0.5);
                    h.yaw = Mth.wrapDegrees(r[0]);
                    h.yawV = r[1];
                    r = Stadium.follow(h.pitch, a[1], h.pitchV, 0.5);
                    h.pitch = r[0];
                    h.pitchV = r[1];
                    r = Stadium.follow(h.zoom, zoom, h.zoomV, zoom > h.zoom ? 0.6 : 1.6);
                    h.zoom = r[0];
                    h.zoomV = r[1];
                }
            }
            float yaw = (float) h.yaw, pitch = (float) h.pitch;
            CuratorMediaApi.driveCamera(level, feed(x.id()), x.eye().add(Vec3.directionFromRotation(pitch, yaw).scale(0.3)), yaw, pitch, (float) Math.exp(h.zoom), cut);
        }
    }

    @Override
    public void aim(ServerLevel level, String id, float yaw, float pitch, float zoom) {
        Hand h = hands.get(id);
        if (h == null) return;
        h.follows = false;
        h.yawV = h.pitchV = h.zoomV = 0;
        double fine = Math.exp(h.zoom) / 60; // zoomed in, the same move of the hand turns it less
        h.yaw = Mth.wrapDegrees(h.yaw + yaw * fine);
        h.pitch = Mth.clamp(h.pitch + pitch * fine, -89, 89);
        h.zoom = Mth.clamp(h.zoom + Math.log(zoom), Math.log(CLOSEST), Math.log(WIDEST));
    }

    @Override
    public void follow(ServerLevel level, String id, boolean on) {
        Hand h = hands.get(id);
        if (h != null) h.follows = on;
    }
}
