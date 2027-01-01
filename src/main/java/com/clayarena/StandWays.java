package com.clayarena;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import net.minecraft.world.phys.Vec3;

/**
 * The ways through the stands for figures without an entity: they went in a straight line, through walls and up over them. Every spot to stand on that can be reached from a
 * door is looked up once; after that a way is only a walk along these spots. One step is at most as high as a soldier's.
 */
final class StandWays {
    /** The height of what somebody at height y could step on in this column; NaN = nothing, or no room to stand there. */
    interface Ground { double top(int x, int z, double y); }

    private static final double STEP = 1.1;
    private static final int MOST = 40_000, LOOK = 4_000;

    private static final class Spot {
        final int x, z;
        final double y;
        final List<Spot> next = new ArrayList<>(8);
        Spot home, from; // towards the nearest door / in the search that runs now
        double far = Double.MAX_VALUE, cost;
        int search;

        Spot(int x, int z, double y) {
            this.x = x;
            this.z = z;
            this.y = y;
        }
    }

    private record Step(Spot spot, double cost) {}

    private final Map<Long, List<Spot>> columns = new HashMap<>();
    private int count, search;

    StandWays(Ground ground, Collection<Vec3> seats, Collection<Vec3> doors) {
        int x0 = Integer.MAX_VALUE, z0 = x0, x1 = Integer.MIN_VALUE, z1 = x1;
        for (Collection<Vec3> some : List.of(seats, doors)) for (Vec3 p : some) {
            x0 = Math.min(x0, (int) Math.floor(p.x) - 3);
            z0 = Math.min(z0, (int) Math.floor(p.z) - 3);
            x1 = Math.max(x1, (int) Math.floor(p.x) + 3);
            z1 = Math.max(z1, (int) Math.floor(p.z) + 3);
        }
        ArrayDeque<Spot> open = new ArrayDeque<>();
        List<Spot> starts = new ArrayList<>();
        for (Vec3 d : doors) {
            int x = (int) Math.floor(d.x), z = (int) Math.floor(d.z);
            double y = ground.top(x, z, d.y);
            if (Double.isNaN(y) || spot(x, z, y) != null) continue;
            Spot s = put(x, z, y);
            starts.add(s);
            open.add(s);
        }
        while (!open.isEmpty() && count < MOST) {
            Spot s = open.poll();
            Spot[] side = new Spot[4];
            for (int k = 0; k < 4; k++) {
                int x = s.x + (k == 0 ? 1 : k == 1 ? -1 : 0), z = s.z + (k == 2 ? 1 : k == 3 ? -1 : 0);
                if (x < x0 || x > x1 || z < z0 || z > z1) continue;
                double y = ground.top(x, z, s.y);
                if (Double.isNaN(y) || Math.abs(y - s.y) > STEP) continue;
                Spot o = spot(x, z, y);
                if (o == null) open.add(o = put(x, z, y));
                side[k] = o;
                s.next.add(o);
            }
            for (int a = 0; a < 2; a++) for (int b = 2; b < 4; b++) { // over a corner only where both sides are just as high
                if (side[a] == null || side[b] == null || Math.abs(side[a].y - s.y) > 0.01 || Math.abs(side[b].y - s.y) > 0.01) continue;
                int x = side[a].x, z = side[b].z;
                double y = ground.top(x, z, s.y);
                if (Double.isNaN(y) || Math.abs(y - s.y) > 0.01) continue;
                Spot o = spot(x, z, y);
                if (o == null) open.add(o = put(x, z, y));
                s.next.add(o);
            }
        }
        PriorityQueue<Step> queue = new PriorityQueue<>(Comparator.comparingDouble(Step::cost));
        for (Spot s : starts) {
            s.far = 0;
            queue.add(new Step(s, 0));
        }
        while (!queue.isEmpty()) {
            Step at = queue.poll();
            if (at.cost > at.spot.far) continue;
            for (Spot o : at.spot.next) {
                double c = at.cost + cost(at.spot, o);
                if (c >= o.far) continue;
                o.far = c;
                o.home = at.spot;
                queue.add(new Step(o, c));
            }
        }
    }

    int size() { return count; }

    /** The middle of every floor somebody can walk on. */
    List<Vec3> floors() {
        List<Vec3> all = new ArrayList<>(count);
        for (List<Spot> c : columns.values()) for (Spot s : c) if (s.far < Double.MAX_VALUE) all.add(new Vec3(s.x + 0.5, s.y, s.z + 0.5));
        all.sort(Comparator.comparingDouble((Vec3 p) -> p.x).thenComparingDouble(p -> p.z).thenComparingDouble(p -> p.y));
        return all;
    }

    /** In through the nearest door and up to this seat; null = no way there. */
    List<Vec3> in(Vec3 seat) {
        Spot s = near(seat);
        if (s == null) return null;
        List<Vec3> way = new ArrayList<>();
        for (Spot p = s.home; p != null; p = p.home) way.add(point(p, seat));
        Collections.reverse(way);
        if (way.isEmpty()) way.add(point(s, seat));
        way.add(seat);
        return way;
    }

    /** From one seat to another; null = no way, or a very long one. */
    List<Vec3> across(Vec3 from, Vec3 to) {
        Spot a = near(from), b = near(to);
        if (a == null || b == null) return null;
        if (a == b) return List.of(to);
        search++;
        PriorityQueue<Step> queue = new PriorityQueue<>(Comparator.comparingDouble(Step::cost));
        a.search = search;
        a.cost = 0;
        a.from = null;
        queue.add(new Step(a, away(a, b)));
        for (int k = 0; k < LOOK && !queue.isEmpty(); k++) {
            Spot s = queue.poll().spot;
            if (s == b) {
                List<Vec3> way = new ArrayList<>();
                for (Spot p = b.from; p != null && p != a; p = p.from) way.add(point(p, to));
                Collections.reverse(way);
                way.add(to);
                return way;
            }
            for (Spot o : s.next) {
                double c = s.cost + cost(s, o);
                if (o.search == search && c >= o.cost) continue;
                o.search = search;
                o.cost = c;
                o.from = s;
                queue.add(new Step(o, c + away(o, b)));
            }
        }
        return null;
    }

    private static double cost(Spot a, Spot b) { return (a.x != b.x && a.z != b.z ? 1.42 : 1) + Math.abs(a.y - b.y) * 0.5; }

    private static double away(Spot a, Spot b) { return Math.hypot(a.x - b.x, a.z - b.z); }

    /** Not all of them exactly along the middle: a little to one side, by where they are going, but never into the next block. */
    private static Vec3 point(Spot s, Vec3 to) {
        int h = (int) Math.floor(to.x * 16) * 31 + (int) Math.floor(to.z * 16) * 17;
        return new Vec3(s.x + 0.5 + (Math.floorMod(h, 7) - 3) * 0.08, s.y, s.z + 0.5 + (Math.floorMod(h / 7, 7) - 3) * 0.08);
    }

    private Spot near(Vec3 p) {
        for (Spot s : columns.getOrDefault(key((int) Math.floor(p.x), (int) Math.floor(p.z)), List.of())) if (Math.abs(s.y - p.y) < 0.6) return s;
        return null;
    }

    private Spot spot(int x, int z, double y) {
        for (Spot s : columns.getOrDefault(key(x, z), List.of())) if (Math.abs(s.y - y) < 0.01) return s;
        return null;
    }

    private Spot put(int x, int z, double y) {
        Spot s = new Spot(x, z, y);
        columns.computeIfAbsent(key(x, z), k -> new ArrayList<>(1)).add(s);
        count++;
        return s;
    }

    private static long key(int x, int z) { return (long) x << 32 ^ z & 0xffffffffL; }
}
