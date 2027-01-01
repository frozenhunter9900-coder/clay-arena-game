package com.clayarena;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.TreeSet;

/**
 * Everybody who is there without a real soldier (thousands simulated, few really rendered): where they are, and
 * how they fight, a squad at a time. Knows nothing about Minecraft, so it can be tested without the game (tools/ArmyTest);
 * whoever runs a mode is the {@link Host}. A {@link Body} belongs to one viewer. They live as the real ones do: behind the
 * doors, up in a seat, down again before a wave, in through a gate, and when they fall back behind the doors. Whoever does
 * something in the chat comes first: for a seat, and for a place in the next wave.
 */
final class Army {
    enum Level {
        /** Nothing to see: behind the doors. */
        RECORD,
        /** In the stands: in a seat, or on the way there or back. */
        STANDS,
        /** In the fight, or on the way through a gate. */
        FIELD
    }

    static final class Body {
        final int id;
        /** Whatever the host knows this viewer by. */
        final Object who;
        Level level = Level.RECORD;
        int team = -1;
        double x, y, z;
        float yaw;
        /** Place in the stands, -1 = none. */
        int seat = -1;
        Squad squad;
        int slot;
        long activeUntil = Long.MIN_VALUE, backAt;
        /** The way it walks now, null = it is where it belongs. */
        double[][] way;
        int at;
        /** Goes in with the next wave; and: on its way out for good. */
        boolean ready, leaving;
        private long stuck;
        /** The host's: what clients were told last. */
        long told = Long.MIN_VALUE;
        int look;
        int act;
        long actUntil;
        String say;
        long sayUntil;

        private Body(int id, Object who) {
            this.id = id;
            this.who = who;
        }

        boolean visible() { return level != Level.RECORD; }

        boolean seated() { return level == Level.STANDS && way == null; }

        boolean fights() { return squad != null; }
    }

    static final class Squad {
        final int team;
        final List<Body> men = new ArrayList<>();
        double x, z;
        Squad foe;
        boolean fighting;
        private double blow;

        private Squad(int team, double x, double z) {
            this.team = team;
            this.x = x;
            this.z = z;
        }
    }

    /** Every place is taken. */
    static final int FULL = -2;

    interface Host {
        /** A free seat for this one; -1: the first free one; FULL: there is none. */
        default int seat(Body b) { return -1; }

        /** The side this one fights on in the life that begins now. */
        int side(Body b);

        /** From behind the doors to the seat; the first place with its height as a third number. */
        double[][] up(int seat);

        /** From where it is out of the doors again. */
        double[][] down(Body b);

        /** The k-th one of a wave, from the room behind the gate onto the field. */
        double[][] march(int team, int k);

        /** From the field out through a gate. */
        double[][] exit(Body b);

        /** Knocked out: it is not on the field any more, and by gets the point. */
        void fell(Body b, Body by);

        /** Gone for good after leave(). */
        void gone(Body b);

        /** May somebody stand here? */
        boolean free(double x, double z);
    }

    /** All of these are settings; the numbers are guesses until measured in the game. */
    static final class Limits {
        int field = 700, squadSize = 18, walkersPerTick = 3, gatePerTick = 2;
        double radius = 23, run = 0.15, march = 0.075, stairs = 0.16;
        /** Ticks: how long a chat, command or gift counts; how long before a wave they are called down. */
        int active = 600, call = 100;
        /** One squad knocks somebody out about this often (ticks, at full size). */
        double knockout = 100;
    }

    final Limits limits;
    private final Host host;
    private final Random random;
    private final Map<Integer, Body> bodies = new LinkedHashMap<>();
    /** Everybody who is somewhere to be seen. */
    private final LinkedHashSet<Body> seen = new LinkedHashSet<>();
    private final List<Squad> squads = new ArrayList<>();
    /** Waiting for a wave: first those who did something lately, then whoever has waited longest. */
    private final LinkedHashSet<Body> eager = new LinkedHashSet<>(), line = new LinkedHashSet<>();
    /** In a seat, whoever has been quiet the longest first; and those of the waiting ones without a seat. */
    private final LinkedHashSet<Body> seated = new LinkedHashSet<>(), standing = new LinkedHashSet<>(), eagerStanding = new LinkedHashSet<>();
    /** The free places in the stands, the best first. Shared with the host's real soldiers. */
    final TreeSet<Integer> seats = new TreeSet<>();
    private final LinkedHashSet<Body> called = new LinkedHashSet<>();
    private final int[] onField = new int[2], gate = new int[2];
    private int nextId = 1000;
    private boolean open, fetched;
    private long now;

    Army(Limits limits, Host host, int places, long seed) {
        this.limits = limits;
        this.host = host;
        random = new Random(seed);
        for (int i = 0; i < places; i++) seats.add(i);
    }

    Collection<Body> all() { return bodies.values(); }

    Collection<Body> seen() { return seen; }

    List<Squad> squads() { return squads; }

    int onField(int team) { return onField[team]; }

    int ready() { return called.size(); }

    long now() { return now; }

    // ---- coming, going, doing something -------------------------------------------------------------------------

    /** Behind the doors. */
    Body join(Object who) {
        Body b = new Body(++nextId, who);
        bodies.put(b.id, b);
        behind(b, 0);
        return b;
    }

    /** Somebody who had a real soldier in this seat until now. */
    Body sitting(Object who, int seat, double x, double y, double z, float yaw) {
        Body b = join(who);
        b.x = x;
        b.y = y;
        b.z = z;
        b.yaw = yaw;
        sit(b, seat);
        return b;
    }

    /** Somebody who had a real soldier on the field until now. */
    Body fighting(Object who, int team, double x, double y, double z, float yaw) {
        Body b = join(who);
        unline(b);
        b.team = team;
        b.x = x;
        b.y = y;
        b.z = z;
        b.yaw = yaw;
        b.level = Level.FIELD;
        seen.add(b);
        onField[team]++;
        intoSquad(b);
        return b;
    }

    /** It goes away at once: it gets a real soldier (which keeps the seat: keepSeat), or the mode ends. */
    void drop(Body b, boolean keepSeat) {
        if (bodies.remove(b.id) == null) return;
        if (keepSeat) {
            seated.remove(b);
            b.seat = -1;
        }
        clear(b);
        unline(b);
    }

    /** They left the stream: they walk out, if they are to be seen. */
    void leave(Body b) {
        if (!bodies.containsKey(b.id) || b.leaving) return;
        unline(b);
        if (!b.visible()) {
            drop(b, false);
            host.gone(b);
            return;
        }
        b.leaving = true;
        if (b.level == Level.STANDS) down(b);
        else walkOff(b);
    }

    /** They chatted, liked, gifted or gave a command. */
    void active(Body b) {
        if (!bodies.containsKey(b.id) || b.leaving) return;
        b.activeUntil = now + limits.active;
        if (line.remove(b)) eager.add(b);
        if (seated.remove(b)) seated.add(b); // to the end: the quiet ones give up their seat first
        if (standing.remove(b)) eagerStanding.add(b);
    }

    /** The gates open. Whoever was called goes in, and if there is still room, whoever else is behind the doors. */
    void wave() {
        open = true;
        fetched = false;
        gate[0] = gate[1] = 0;
        call(false);
    }

    /** The round is over: everybody off the field. */
    void recall() {
        open = fetched = false;
        for (Body b : called) b.ready = false;
        called.clear();
        for (Body b : new ArrayList<>(seen)) if (b.level == Level.FIELD && !b.leaving && !(b.way != null && b.squad == null && b.team < 0)) walkOff(b);
    }

    /** Everybody who is behind the doors sits down at once (the mode begins, nobody has looked yet). */
    void seatNow(java.util.function.Function<Integer, double[]> place) {
        for (Body b : new ArrayList<>(bodies.values())) {
            if (b.visible() || seats.isEmpty()) continue;
            int s = free(b);
            if (s < 0) return;
            double[] p = place.apply(s);
            b.x = p[0];
            b.y = p[1];
            b.z = p[2];
            b.yaw = (float) p[3];
            sit(b, s);
        }
    }

    // ---- from one place to the next -----------------------------------------------------------------------------

    private void behind(Body b, int rest) {
        b.level = Level.RECORD;
        b.way = null;
        b.backAt = now + rest;
        boolean a = b.activeUntil > now;
        if (!b.ready) (a ? eager : line).add(b);
        (a ? eagerStanding : standing).add(b);
    }

    private void unline(Body b) {
        eager.remove(b);
        line.remove(b);
        standing.remove(b);
        eagerStanding.remove(b);
        called.remove(b);
        b.ready = false;
    }

    /** Nowhere any more: no seat, no squad, no way. */
    private void clear(Body b) {
        outOfSquad(b);
        if (b.level == Level.FIELD && b.team >= 0) onField[b.team]--;
        if (b.seat >= 0) {
            seats.add(b.seat);
            b.seat = -1;
        }
        seated.remove(b);
        seen.remove(b);
        b.way = null;
        b.level = Level.RECORD;
    }

    private void sit(Body b, int seat) {
        standing.remove(b);
        eagerStanding.remove(b);
        b.level = Level.STANDS;
        b.seat = seat;
        b.way = null;
        seen.add(b);
        seated.add(b);
    }

    private int free(Body b) {
        int s = host.seat(b);
        if (s == FULL) return FULL;
        if (s < 0 || !seats.remove(s)) s = seats.pollFirst();
        return s;
    }

    private void climb(Body b) {
        int s = free(b);
        if (s < 0) return;
        double[][] w = host.up(s);
        sit(b, s);
        go(b, w);
        b.x = w[0][0];
        b.z = w[0][1];
        b.y = w[0][2];
    }

    private void go(Body b, double[][] way) {
        b.way = way;
        b.at = 0;
        b.stuck = 0;
    }

    private void down(Body b) {
        double[][] w = host.down(b);
        if (b.seat >= 0) seats.add(b.seat);
        b.seat = -1;
        seated.remove(b);
        go(b, w);
    }

    /** Off its place and behind the doors at once, until there is another one. */
    void out(Body b) {
        if (!b.seated() || b.leaving) return;
        clear(b);
        behind(b, 20);
    }

    /** Over to another place in the stands, on foot. */
    void move(Body b, int seat, double[][] way) {
        if (!b.seated() || !seats.remove(seat)) return;
        seats.add(b.seat);
        b.seat = seat;
        go(b, way);
    }

    private void walkOff(Body b) {
        outOfSquad(b);
        go(b, host.exit(b));
        if (b.team >= 0) onField[b.team]--;
        b.team = -1; // not one of the fighters any more
    }

    private void launch(Body b) {
        unline(b);
        b.team = host.side(b);
        double[][] w = host.march(b.team, gate[b.team]++);
        b.level = Level.FIELD;
        b.x = w[0][0];
        b.z = w[0][1];
        b.y = Double.NaN;
        b.yaw = b.team == 0 ? -90 : 90;
        seen.add(b);
        onField[b.team]++;
        go(b, w);
    }

    private void arrived(Body b) {
        b.way = null;
        if (b.leaving) {
            bodies.remove(b.id);
            clear(b);
            host.gone(b);
        } else if (b.level == Level.FIELD && b.team >= 0) intoSquad(b);
        else if (b.seat < 0) { // out of sight again
            boolean field = b.level == Level.FIELD;
            clear(b);
            behind(b, field ? 10 : 0);
        } else if (b.level == Level.STANDS) b.yaw = (float) (Math.toDegrees(Math.atan2(-b.z, -b.x)) - 90); // sits down facing the field
    }

    /** Who goes in next: those who did something first. fetch: also from the seats (there is time to walk down). */
    private void call(boolean fetch) {
        int room = limits.field - onField[0] - onField[1] - called.size();
        for (LinkedHashSet<Body> from : List.of(eager, line)) for (Body b : new ArrayList<>(from)) {
            if (room <= 0) return;
            if (b.visible() && !fetch || b.way != null || b.leaving) continue;
            from.remove(b);
            b.ready = true;
            called.add(b);
            room--;
            if (b.visible()) down(b);
        }
    }

    // ---- one tick -----------------------------------------------------------------------------------------------

    /** untilWave: ticks until the next wave (or the next round). */
    void tick(long untilWave) {
        now++;
        if (untilWave <= limits.call && !fetched) {
            fetched = true;
            call(true);
        }
        if (open) {
            int k = limits.gatePerTick;
            for (Body b : new ArrayList<>(called.size() > 64 ? new ArrayList<>(called).subList(0, 64) : called)) {
                if (k <= 0) break;
                if (b.visible() || b.backAt > now) continue;
                launch(b);
                k--;
            }
        }
        if (untilWave > limits.call + 10 || untilWave < 0) seat();
        for (Body b : new ArrayList<>(seen)) if (b.way != null) walk(b);
        if (now % 10 == 0) aim();
        for (Squad s : squads) march(s);
        for (int i = 0; i < squads.size(); i++) blow(squads.get(i));
        squads.removeIf(s -> s.men.isEmpty());
    }

    private void seat() {
        int k = limits.walkersPerTick;
        for (LinkedHashSet<Body> from : List.of(eagerStanding, standing)) {
            List<Body> up = new ArrayList<>();
            for (Body b : from) {
                if (up.size() >= k) break;
                if (!b.ready && b.backAt <= now) up.add(b);
                else if (up.isEmpty() && b.backAt > now + 200) break;
            }
            for (Body b : up) {
                if (seats.isEmpty()) { // somebody quiet makes room for somebody who spoke
                    if (from != eagerStanding || seated.isEmpty()) return;
                    Body quiet = null;
                    for (Body o : seated) {
                        if (o.activeUntil > now) break;
                        if (o.way != null) continue;
                        quiet = o;
                        break;
                    }
                    if (quiet == null) return;
                    down(quiet);
                }
                climb(b);
                k--;
            }
        }
    }

    private void walk(Body b) {
        double left = b.level == Level.STANDS ? limits.stairs : Math.max(limits.run, 0.2);
        while (b.at < b.way.length) {
            double dx = b.way[b.at][0] - b.x, dz = b.way[b.at][1] - b.z, d = Math.hypot(dx, dz);
            if (d <= left) {
                b.x += dx;
                b.z += dz;
                left -= d;
                b.at++;
                continue;
            }
            dx /= d;
            dz /= d;
            if (b.level == Level.FIELD && Math.hypot(b.x, b.z) < limits.radius && ++b.stuck < 2000) for (double turn : new double[]{0, 0.7, -0.7, 1.4, -1.4}) { // round a tree or a rock
                double c = Math.cos(turn), s = Math.sin(turn), ex = dx * c - dz * s, ez = dx * s + dz * c;
                if (!host.free(b.x + ex * 0.8, b.z + ez * 0.8)) continue;
                dx = ex;
                dz = ez;
                break;
            }
            b.x += dx * left;
            b.z += dz * left;
            face(b, dx, dz);
            return;
        }
        arrived(b);
    }

    private static void face(Body b, double dx, double dz) {
        float want = (float) Math.toDegrees(Math.atan2(-dx, dz)), d = (want - b.yaw) % 360;
        b.yaw += (d > 180 ? d - 360 : d < -180 ? d + 360 : d) * 0.35f;
    }

    // ---- squads -------------------------------------------------------------------------------------------------

    private void intoSquad(Body b) {
        Squad best = null;
        double near = 90;
        for (Squad s : squads) {
            if (s.team != b.team || s.men.isEmpty() || s.men.size() >= limits.squadSize) continue;
            double d = (s.x - b.x) * (s.x - b.x) + (s.z - b.z) * (s.z - b.z);
            if (d < near) {
                near = d;
                best = s;
            }
        }
        if (best == null) squads.add(best = new Squad(b.team, b.x, b.z));
        long used = 0;
        for (Body o : best.men) used |= 1L << o.slot;
        b.slot = Long.numberOfTrailingZeros(~used);
        b.squad = best;
        best.men.add(b);
    }

    private static void outOfSquad(Body b) {
        if (b.squad != null) b.squad.men.remove(b);
        b.squad = null;
    }

    /** Every squad goes for the nearest one of the other team. */
    private void aim() {
        for (Squad s : squads) {
            Squad best = null;
            double near = Double.MAX_VALUE;
            for (Squad o : squads) {
                if (o.team == s.team || o.men.isEmpty()) continue;
                double d = (o.x - s.x) * (o.x - s.x) + (o.z - s.z) * (o.z - s.z) + (o.foe == s ? 0 : 9);
                if (d < near) {
                    near = d;
                    best = o;
                }
            }
            s.foe = best;
        }
    }

    private void march(Squad s) {
        s.fighting = false;
        Squad f = s.foe != null && !s.foe.men.isEmpty() ? s.foe : null;
        double tx = f == null ? 0 : f.x, tz = f == null ? 0 : f.z, d = Math.hypot(tx - s.x, tz - s.z);
        if (d > (f == null ? 4 : 3.1)) {
            s.x += (tx - s.x) / d * limits.march;
            s.z += (tz - s.z) / d * limits.march;
        } else s.fighting = f != null;
        for (Squad o : squads) { // two squads of one side don't stand in each other
            double ox = s.x - o.x, oz = s.z - o.z, q = Math.hypot(ox, oz);
            if (o == s || o.team != s.team || q > 4 || q < 1e-3) continue;
            s.x += ox / q * (4 - q) * 0.02;
            s.z += oz / q * (4 - q) * 0.02;
        }
        double far = Math.hypot(s.x, s.z);
        if (far > limits.radius - 2) {
            s.x *= (limits.radius - 2) / far;
            s.z *= (limits.radius - 2) / far;
        }
        for (Body b : s.men) {
            double a = b.slot * 2.39996, r = 0.95 * Math.sqrt(b.slot + 0.4), ox = b.x, oz = b.z;
            step(b, s.x + Math.cos(a) * r, s.z + Math.sin(a) * r);
            if (s.fighting) face(b, f.x - b.x, f.z - b.z);
            else if (Math.hypot(b.x - ox, b.z - oz) > 0.02) face(b, b.x - ox, b.z - oz);
        }
    }

    private void step(Body b, double x, double z) {
        double dx = x - b.x, dz = z - b.z, d = Math.hypot(dx, dz);
        if (d < 0.02) return;
        double k = Math.min(1, limits.run / d), nx = b.x + dx * k, nz = b.z + dz * k, r = Math.hypot(nx, nz);
        if (r > limits.radius) {
            nx *= limits.radius / r;
            nz *= limits.radius / r;
        }
        if (host.free(nx, nz)) {
            b.x = nx;
            b.z = nz;
        } else if (host.free(b.x - dz * k, b.z + dx * k)) { // around whatever stands there
            b.x -= dz * k;
            b.z += dx * k;
        } else if (!host.free(b.x, b.z)) { // already inside it: straight on
            b.x = nx;
            b.z = nz;
        }
    }

    /** The whole squad's fighting is one roll; whoever falls is still somebody, and so is whoever did it. */
    private void blow(Squad s) {
        if (!s.fighting || s.men.isEmpty() || s.foe.men.isEmpty()) return;
        s.blow += (0.6 + 0.8 * random.nextDouble()) * s.men.size() / limits.squadSize / limits.knockout;
        if (s.blow < 1) return;
        s.blow -= 1;
        Body by = s.men.get(random.nextInt(s.men.size())), b = s.foe.men.get(random.nextInt(s.foe.men.size()));
        if (b.activeUntil > now) b = s.foe.men.get(random.nextInt(s.foe.men.size())); // whoever just spoke is watching: less likely
        host.fell(b, by);
        clear(b);
        behind(b, 24);
    }
}
