package com.clayarena;

import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.IntPredicate;
import java.util.function.ToDoubleFunction;

/**
 * The stands of versus and extraction for more viewers than there are real soldiers: whoever has none sits here
 * as a figure, in the group they belong to. The mode decides who gets a real one; nothing here fights.
 */
final class Gallery extends Figures {
    /** The ways through one mode's stands. */
    interface Place {
        Vec3 middle();

        /** From behind the doors to a seat. */
        List<Vec3> way(Vec3 seat);

        List<Vec3> across(Vec3 from, Vec3 to);
    }

    private final Map<Viewers.Viewer, Army.Body> bodies = new HashMap<>();
    private Place place;
    private ToDoubleFunction<Vec3> depth;
    private IntPredicate taken;
    private double cost;
    private boolean ring;
    private int real;

    Gallery(Match match) { super(match); }

    boolean on() { return army != null; }

    /** ring: the battlefields' stands, where the back row is the furthest from the middle; in the old arena it is the deepest. */
    void begin(Place place, List<Vec3> seats, int real, boolean ring, ToDoubleFunction<Vec3> depth, IntPredicate taken) { begin(place, seats, real, 0, ring, depth, taken); }

    /** stand: so many of the places, the last ones, are only to stand. */
    void begin(Place place, List<Vec3> seats, int real, int stand, boolean ring, ToDoubleFunction<Vec3> depth, IntPredicate taken) {
        close();
        this.place = place;
        this.ring = ring;
        this.real = real;
        this.depth = depth;
        this.taken = taken;
        open(new Army.Limits(), seats, real, stand);
    }

    @Override
    void close() {
        super.close();
        bodies.clear();
    }

    @Override Vec3 middle() { return place.middle(); }

    @Override List<Vec3> across(Vec3 from, Vec3 to) { return place.across(from, to); }

    @Override double depth(Vec3 seat) { return depth.applyAsDouble(seat); }

    @Override double back(Vec3 seat) { return ring ? Math.hypot(seat.x - cx(), seat.z - cz()) : depth(seat); }

    @Override double backSlack() { return ring ? 0.5 : 1.5; }

    @Override boolean groups(ArenaConfig cfg) { return cfg.crowdGroups && (!ring || cfg.crowdBattles); }

    /** (In the old arena they have always sat all over the stands.) */
    @Override int least() { return ring ? super.least() : real; }

    @Override Viewers.Viewer viewer(Army.Body b) { return (Viewers.Viewer) b.who; }

    @Override boolean taken(int seat) { return taken.test(seat); }

    @Override Army.Body body(Viewers.Viewer v) { return bodies.get(v); }

    // ---- who is here ----------------------------------------------------------------------------------------------------

    int count() { return bodies.size(); }

    boolean has(Viewers.Viewer v) { return bodies.containsKey(v); }

    Collection<Viewers.Viewer> viewers() { return bodies.keySet(); }

    /** No real soldier for this one: in through the doors, and to its place. */
    void add(Viewers.Viewer v) {
        if (!on() || homes == null || has(v)) return;
        here(v);
        bodies.put(v, army.join(v));
    }

    boolean earned(Viewers.Viewer v) { return homes != null && homes.earned(v); }

    /** A seat for a real soldier: their own one, or closer the more they talked. -1 = no groups. */
    int place(Viewers.Viewer v) {
        if (homes == null) return -1;
        here(v);
        return homes.place(v, true);
    }

    /** It had a real soldier in this place until now. */
    void sit(Viewers.Viewer v, int seat, float yaw) {
        if (!on() || homes == null || has(v) || !army.seats.remove(seat)) return;
        here(v);
        if (homes.earned(v)) homes.get(v).up--; // from the front again
        Vec3 s = seats.get(seat);
        bodies.put(v, army.sitting(v, seat, s.x - cx(), s.y, s.z - cz(), yaw));
    }

    /** It gets a real soldier now. Where the figure was; null = it was not to be seen, or there is none. */
    Vec3 out(Viewers.Viewer v) {
        Army.Body b = bodies.remove(v);
        if (b == null || army == null) return null;
        Vec3 p = b.visible() && !Double.isNaN(b.y) ? at(b) : null;
        hide(b);
        army.drop(b, false);
        return p;
    }

    /** They left the stream. */
    void leave(Viewers.Viewer v) {
        if (homes != null) homes.leave(v);
        Army.Body b = bodies.remove(v);
        if (b == null || army == null) return;
        army.leave(b);
        if (!army.all().contains(b)) hide(b);
    }

    void active(Viewers.Viewer v) {
        Army.Body b = bodies.get(v);
        if (b != null) army.active(b);
    }

    /** Somebody who talked their way to the front and still is a figure. */
    Viewers.Viewer next() {
        Viewers.Viewer best = null;
        if (homes != null) for (Army.Body b : bodies.values()) {
            Viewers.Viewer v = viewer(b);
            if (b.seated() && homes.earned(v) && (best == null || v.lastSeen > best.lastSeen)) best = v;
        }
        return best;
    }

    int number(Viewers.Viewer v) { return number(bodies.get(v)); }

    boolean bubble(Viewers.Viewer v, String text, int ticks, boolean falls, boolean edge) {
        Army.Body b = bodies.get(v);
        if (b == null || army == null) return false;
        bubble(b, text, ticks, falls, edge);
        return true;
    }

    /** "!wave", "!dance", "!jump" on a seat. */
    boolean act(Viewers.Viewer v, Rvb.Order o) {
        return act(bodies.get(v), o, o.ticks(match.config()));
    }

    /** "!attack", "!block", "!dodge", "!fight" on a seat. */
    boolean box(Viewers.Viewer v, MoveCall.Call call) { return box(bodies.get(v), call); }

    /** Which dance it is (below 0: any). */
    void dance(Viewers.Viewer v, int dance) {
        Army.Body b = bodies.get(v);
        if (b != null && b.act == ArmyNet.DANCE && dance >= 0) b.act = ArmyNet.DANCES + dance;
    }

    // ---- one tick -------------------------------------------------------------------------------------------------------

    void tick() {
        if (!on()) return;
        if (army.all().isEmpty()) {
            flush();
            return;
        }
        long from = System.nanoTime();
        army.tick(Long.MAX_VALUE);
        shift();
        ServerLevel level = match.level();
        for (Army.Body b : army.seen()) {
            if (b.way == null && !Double.isNaN(b.y)) { // arrived: down (or up) onto the seat itself, not where the last step ended
                if (b.seated() && b.seat >= 0 && b.seat < seats.size()) b.y += Math.max(-0.35, Math.min(0.35, seats.get(b.seat).y - b.y));
                continue;
            }
            double x = b.x + cx(), z = b.z + cz();
            if (Double.isNaN(b.y)) b.y = floor(level, x, b.way == null || b.seat < 0 ? middle().y : seats.get(b.seat).y, z);
            else b.y += Math.max(-0.35, Math.min(0.35, floor(level, x, b.y, z) - b.y));
        }
        send();
        cost += ((System.nanoTime() - from) / 1e6 - cost) * 0.02;
    }

    /** For {@link StandWays}: what somebody at height y could step on here, with room above it. */
    static double ground(ServerLevel level, int x, int z, double y) {
        BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos();
        for (int k = (int) Math.floor(y + 1.1); k >= Math.floor(y - 1.1) - 1; k--) {
            p.set(x, k, z);
            var shape = level.getBlockState(p).getCollisionShape(level, p);
            if (shape.isEmpty()) continue;
            double top = k + shape.max(Direction.Axis.Y);
            if (Math.abs(top - y) > 1.1) continue;
            p.set(x, (int) Math.floor(top + 0.99), z);
            if (level.getBlockState(p).getCollisionShape(level, p).isEmpty()) return top;
        }
        return Double.NaN;
    }

    /** What somebody this high stands on: up to one block higher, or whatever is below. */
    private static double floor(ServerLevel level, double x, double y, double z) {
        BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos();
        for (int k = (int) Math.floor(y + 0.6); k > y - 6; k--) {
            p.set(Math.floor(x), k, Math.floor(z));
            var shape = level.getBlockState(p).getCollisionShape(level, p);
            if (shape.isEmpty()) continue;
            double top = k + shape.max(Direction.Axis.Y);
            if (top <= y + 1.1) return top;
        }
        return y;
    }

    // ---- what the army asks ---------------------------------------------------------------------------------------------

    @Override public int seat(Army.Body b) {
        int s = homes == null ? -1 : homes.place(viewer(b), false);
        return s < 0 ? Army.FULL : s;
    }

    @Override public double[][] up(int seat) {
        double[][] f = flat(place.way(seats.get(seat)));
        f[0] = new double[]{f[0][0], f[0][1], Double.NaN}; // tick() finds the floor
        return f;
    }

    @Override public double[][] down(Army.Body b) {
        if (b.seat < 0) return new double[][]{{b.x, b.z}};
        List<Vec3> way = new ArrayList<>(place.way(seats.get(b.seat)));
        Collections.reverse(way);
        double[][] f = flat(way);
        int near = 0;
        for (int i = 1; i < f.length; i++) if (Math.hypot(f[i][0] - b.x, f[i][1] - b.z) < Math.hypot(f[near][0] - b.x, f[near][1] - b.z)) near = i;
        return java.util.Arrays.copyOfRange(f, near, f.length);
    }

    @Override public int side(Army.Body b) { return 0; }

    @Override public double[][] march(int team, int k) { throw new IllegalStateException("nobody fights in the stands"); }

    @Override public double[][] exit(Army.Body b) { return down(b); }

    @Override public void fell(Army.Body b, Army.Body by) {}

    @Override public void gone(Army.Body b) { hide(b); }

    @Override public boolean free(double x, double z) { return true; }

    @Override ArmyNet.Look look(Army.Body b) {
        Viewers.Viewer v = viewer(b);
        return new ArmyNet.Look(b.id, Look.name(v, v.name, ChatFormatting.WHITE, false), v.material, true, gear(v, match.config()));
    }

    String status() {
        return !on() || bodies.isEmpty() ? "" : String.format(java.util.Locale.ROOT, " | figures %d (%d to be seen)%s, %.2f ms a tick", bodies.size(), army.seen().size(), crowd(), cost);
    }

    /** For the tests: what is wrong, or that all is well. */
    String check() {
        if (!on()) return "no figures";
        List<String> bad = new ArrayList<>();
        check(bad, new java.util.HashSet<>());
        for (Army.Body b : army.all()) {
            if (!b.leaving && bodies.get(viewer(b)) != b) bad.add(viewer(b).name + ": somebody else's figure");
            if (b.seat >= 0 && taken(b.seat)) bad.add(viewer(b).name + ": sits on a real soldier");
        }
        return bad.isEmpty() ? "everybody is there once" : bad.size() + " WRONG: " + String.join("; ", bad.subList(0, Math.min(6, bad.size())));
    }
}
