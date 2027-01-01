package com.clayarena;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.WeakHashMap;

/**
 * Red vs Blue with more viewers than the game can carry as real soldiers. Up to rvbRealSoldiers everybody is
 * real, exactly as before, and nothing in here does anything. Over that the others live in an {@link Army}, drawn by the
 * client, and the two swap places all the time: whoever did something last, and whoever the streamer looks at, is real.
 * A swap changes only the body: the Member (team, knockouts) and the viewer's gear stay what they are.
 */
final class RvbExtras extends Figures {
    private final Rvb rvb;
    private RvbArena arena;
    int swaps;
    /** How many viewers have a figure now. */
    private int figures;
    /** How long a tick of all this takes (ms, slowly following). */
    private double cost;

    RvbExtras(Rvb rvb, Match match) {
        super(match);
        this.rvb = rvb;
    }

    void begin(RvbArena arena, List<Vec3> seats, int real) {
        match.gallery.close();
        this.arena = arena;
        ArenaConfig cfg = match.config();
        Army.Limits l = new Army.Limits();
        l.field = Math.max(0, cfg.rvbSquadSoldiers);
        l.squadSize = Math.max(2, Math.min(60, cfg.rvbSquadSize));
        l.knockout = Math.max(1, cfg.rvbSquadKnockoutSeconds * 20);
        l.radius = RvbArena.FIELD - 1;
        open(l, seats, real);
        swaps = figures = 0;
    }

    @Override
    void close() {
        super.close();
        figures = 0;
    }

    @Override Vec3 middle() { return arena.middle(); }

    @Override List<Vec3> across(Vec3 from, Vec3 to) {
        if (from.y > arena.c.getY() + 15 == to.y > arena.c.getY() + 15) return arena.stroll(from, to, 0);
        List<Vec3> way = new ArrayList<>(arena.way(from)); // to the other storey: out of the doors, and in again up there
        Collections.reverse(way);
        way.addAll(arena.way(to));
        return way;
    }

    @Override double depth(Vec3 p) { return arena.depth(p); }

    @Override double back(Vec3 seat) { return Math.hypot(seat.x - cx(), seat.z - cz()); }

    /** The seats that are open now; 0 = no groups. */
    int openSeats() { return homes == null ? 0 : homes.seats(); }

    /** A real soldier's seat in the back row. */
    int backSeat(Viewers.Viewer v) {
        if (homes == null) return -1;
        homes.hide(v, true);
        return homes.place(v, true);
    }

    @Override Viewers.Viewer viewer(Army.Body b) { return ((Rvb.Member) b.who).v; }

    @Override Army.Body body(Viewers.Viewer v) {
        Rvb.Member m = rvb.member(v);
        return m == null ? null : m.body;
    }

    int count() { return figures; }

    int size(int team) { return army == null ? 0 : army.onField(team); }

    private int real() { return rvb.members().size() - count(); }

    /** With few viewers everybody; once there are more than that, whoever fights and a few in the stands: the rest cost next to nothing to draw as figures. */
    private int budget() {
        ArenaConfig cfg = match.config();
        if (!cfg.crowdBattles) return Integer.MAX_VALUE / 2; // everybody is a soldier
        int most = Math.max(4, cfg.rvbRealSoldiers);
        return rvb.members().size() <= most ? most : Math.min(most, 2 * cfg.rvbTeamSize + cfg.rvbRealSeats);
    }

    /** Somebody new: real if there is room, else one of the others. */
    void join(Rvb.Member m) {
        here(m.v);
        if (real() <= budget()) return; // (the new one is counted already)
        m.body = army.join(m);
        figures++;
    }

    boolean free(int s) { return army.seats.contains(s); }

    void take(int s) { army.seats.remove(s); }

    @Override public int seat(Army.Body b) { return homes != null ? homes.place(viewer(b), false) : rvb.place((Rvb.Member) b.who); }

    void freeSeat(int s) { if (army != null && s >= 0) army.seats.add(s); }

    void leave(Rvb.Member m) {
        figures--;
        if (homes != null) homes.leave(m.v);
        army.leave(m.body); // (it stays the body's own while it walks out)
        if (!army.all().contains(m.body)) hide(m.body);
    }

    /** Somebody with a real soldier left. */
    void forget(Viewers.Viewer v) { if (homes != null) homes.leave(v); }

    /** Its body goes at once, without anything in its place. */
    void drop(Rvb.Member m) {
        Army.Body b = m.body;
        m.body = null;
        if (army == null) return;
        figures--;
        hide(b);
        army.drop(b, false);
    }

    void active(Rvb.Member m) { if (m.body != null) army.active(m.body); }

    void recall() { army.recall(); }

    void wave() { army.wave(); }

    boolean atGate(int g) {
        for (Army.Body b : army.seen()) if (b.level == Army.Level.FIELD && b.way != null && b.x < 0 == (g == 0) && Math.abs(Math.abs(b.x) - RvbArena.GATE) < 9) return true;
        return false;
    }

    /** The entity number clients know somebody by; 0 = not to be seen. */
    int number(Rvb.Member m) { return number(m.body); }

    void bubble(Rvb.Member m, String text, int ticks, boolean falls, boolean edge) {
        bubble(m.body, text, ticks, falls, edge);
    }

    /** "!wave", "!dance", "!jump" on a seat. */
    boolean act(Rvb.Member m, Rvb.Order o, int ticks) { return act(m.body, o, ticks); }

    // ---- the two kinds swap places ------------------------------------------------------------------------------

    /** A command on the field can't wait for the next swap. */
    boolean realNow(Rvb.Member m) { return real() < budget() + 20 && promote(m); }

    /** Gets a real soldier where its figure is. False = not at this moment. */
    private boolean promote(Rvb.Member m) {
        Army.Body b = m.body;
        if (b == null || b.leaving || b.way != null) return false;
        Vec3 at = new Vec3(b.x + cx(), b.y, b.z + cz());
        if (b.seated()) {
            int seat = b.seat;
            army.drop(b, true);
            hide(b);
            m.body = null;
            rvb.seatReal(m, seat);
        } else if (b.fights()) {
            army.drop(b, false);
            hide(b);
            m.body = null;
            rvb.fightReal(m, at, b.yaw);
        } else {
            army.drop(b, false);
            m.body = null;
        }
        swaps++;
        figures--;
        return true;
    }

    /** Gives its real soldier away and stays as a figure. */
    private boolean demote(Rvb.Member m) {
        if (m.next || m.out != null || m.leaving || m.ready) return false;
        if (m.x != null) {
            if (match.config().rvbSquadSoldiers <= 0) return false; // everybody on the field is real
            if (m.x.down || m.x.mention != null || m.x.order != null || m.v.galaxyAura) return false;
            Mob mob = m.x.mob;
            Vec3 p = mob.position();
            if (Math.hypot(p.x - cx(), p.z - cz()) > RvbArena.FIELD - 1.5) return false;
            double health = mob.getHealth();
            float yaw = mob.getYRot();
            rvb.release(m);
            m.v.carriedHealth = health;
            mob.discard();
            freeSeat(m.seatNo);
            m.seat = null;
            m.seatNo = -1;
            m.body = army.fighting(m, m.team, p.x - cx(), p.y, p.z - cz(), yaw);
        } else if (m.watching != null) {
            if (!m.seated || m.called) return false;
            Mob mob = m.watching;
            float yaw = mob.getYRot();
            int seat = m.seatNo;
            rvb.up(m);
            m.watching = null;
            m.act = null;
            m.seat = null;
            m.seatNo = -1;
            mob.discard();
            Vec3 s = seats.get(seat);
            m.body = army.sitting(m, seat, s.x - cx(), s.y, s.z - cz(), yaw);
        } else {
            freeSeat(m.seatNo);
            m.seat = null;
            m.seatNo = -1;
            m.called = false;
            m.body = army.join(m);
        }
        figures++;
        if (homes != null && homes.earned(m.v)) homes.get(m.v).up--; // from the front again
        if (m.lastActive + army.limits.active > rvb.now()) army.active(m.body);
        return true;
    }

    /** How much somebody should be real: what they did lately, a friend or foe they called, and how close the streamer is. */
    private double score(Rvb.Member m, Vec3 eye, Vec3 beacon, long t) {
        double s = 100 * Math.max(0, 1 - (t - m.lastActive) / 1200.0);
        if (homes != null && m.x == null) return s; // in the stands only talking counts; close by a figure looks the same
        if (t < m.wanted) s += 100;
        if (eye == null) return s;
        double x, y, z;
        if (m.body != null) {
            if (!m.body.visible()) return s;
            x = m.body.x + cx();
            y = m.body.y;
            z = m.body.z + cz();
        } else {
            Mob mob = rvb.soldier(m.v);
            if (mob == null) return s;
            x = mob.getX();
            y = mob.getY();
            z = mob.getZ();
        }
        s += 4 * Math.max(0, 12 - Math.sqrt(eye.distanceToSqr(x, y, z)));
        if (beacon != null && m.body == null ? m.x != null : beacon != null && m.body.level == Army.Level.FIELD) s += 3 * Math.max(0, 8 - Math.hypot(x - beacon.x, z - beacon.z));
        return s;
    }

    private void swap(long t) {
        ServerPlayer p = rvb.streamer();
        Vec3 eye = p == null ? null : p.getEyePosition(), beacon = match.duel == null ? null : match.duel.beacon;
        int over = real() - budget();
        // the best figure and the weakest real one, on the field and off it
        Rvb.Member[] best = new Rvb.Member[2], worst = new Rvb.Member[2];
        double[] high = {-1, -1}, low = {1e9, 1e9};
        for (Rvb.Member m : rvb.members()) {
            int k;
            if (m.body != null) {
                if (m.body.leaving || m.body.way != null) continue;
                k = m.body.level == Army.Level.FIELD ? 0 : 1;
                if (k == 1 && homes != null && over >= 0 && !homes.earned(m.v)) continue; // step by step to the front first
                double s = score(m, eye, beacon, t);
                if (s > high[k]) {
                    high[k] = s;
                    best[k] = m;
                }
            } else {
                if (m.out != null || m.leaving || m.ready || m.called || m.next || m.x != null && (match.config().rvbSquadSoldiers <= 0 || m.x.down || m.x.mention != null || m.x.order != null || m.v.galaxyAura)) continue;
                k = m.x != null ? 0 : 1;
                double s = score(m, eye, beacon, t);
                if (s < low[k]) {
                    low[k] = s;
                    worst[k] = m;
                }
            }
        }
        int fighting = rvb.fighting();
        if (over > 0) { // too many: the weakest one
            int k = low[0] < low[1] ? 0 : 1;
            if (worst[k] != null) demote(worst[k]);
            return;
        }
        if (over == 0 && t % 10 != 0) return;
        for (int k = 0; k < 2; k++) {
            if (best[k] == null) continue;
            if (over < 0 && (k == 1 || fighting < 2 * match.config().rvbTeamSize)) { // room for one more
                if (promote(best[k])) over++;
            } else if (worst[k] != null && high[k] > low[k] + 25) {
                if (demote(worst[k])) promote(best[k]);
            } else if (k == 1 && worst[0] != null && high[1] > low[0] + 60) { // everybody real is fighting: one of them makes room
                if (demote(worst[0])) promote(best[1]);
            }
        }
    }

    // ---- one tick -----------------------------------------------------------------------------------------------

    void tick(long t, long untilWave) {
        if (army == null) return;
        if (army.all().isEmpty() && real() <= budget()) {
            flush();
            return;
        }
        long from = System.nanoTime();
        if (t % 5 == 0 || real() > budget()) swap(t);
        int k = 6;
        for (Rvb.Member m : rvb.members()) if (m.next && m.body != null && k > 0 && promote(m)) k--; // the next wave: real before they get up
        army.tick(untilWave);
        shift();
        ground();
        send();
        cost += ((System.nanoTime() - from) / 1e6 - cost) * 0.02;
    }

    /** How high they stand. */
    private void ground() {
        for (Army.Body b : army.seen()) {
            if (b.way == null && (b.level == Army.Level.STANDS || (army.now() + b.id) % 4 != 0) && !Double.isNaN(b.y)) continue;
            double x = b.x + cx(), z = b.z + cz();
            arena.inPit = b.level == Army.Level.FIELD;
            if (Double.isNaN(b.y)) b.y = arena.floor(x, z);
            else {
                double d = arena.floor(x, z, b.y) - b.y, most = b.way != null ? 0.35 : 1.2;
                b.y += Math.max(-most, Math.min(most, d));
            }
            arena.inPit = false;
        }
    }

    @Override ArmyNet.Look look(Army.Body b) {
        Rvb.Member m = (Rvb.Member) b.who;
        Viewers.Viewer v = m.v;
        boolean stands = b.level == Army.Level.STANDS;
        return new ArmyNet.Look(b.id, Look.name(v, v.name, stands || b.team < 0 ? net.minecraft.ChatFormatting.WHITE : Rvb.COLOR[b.team], !stands),
                stands || b.team < 0 ? v.material : rvb.block(v), stands, gear(v, match.config()));
    }

    /** Whose figures (as numbers for the clients) are on which side. */
    void teams(List<Integer> red, List<Integer> blue) {
        if (army != null) for (Army.Body b : army.seen()) if (b.level == Army.Level.FIELD && b.team >= 0 && b.told != Long.MIN_VALUE) (b.team == 0 ? red : blue).add(-b.id);
    }

    // ---- what the army asks -------------------------------------------------------------------------------------

    @Override
    public int side(Army.Body b) {
        Rvb.Member m = (Rvb.Member) b.who;
        m.team = rvb.side(m.v);
        m.fell = true;
        return m.team;
    }

    @Override
    public double[][] up(int seat) {
        List<Vec3> way = arena.way(seats.get(seat));
        double[][] f = flat(way);
        f[0] = new double[]{f[0][0], f[0][1], arena.start(seats.get(seat), way.get(0))};
        return f;
    }

    @Override
    public double[][] down(Army.Body b) {
        if (b.seat < 0) return new double[][]{{b.x, b.z}};
        List<Vec3> way = new ArrayList<>(arena.way(seats.get(b.seat)));
        Collections.reverse(way);
        int near = 0;
        for (int i = 1; i < way.size(); i++) if (far(way.get(i), b) < far(way.get(near), b)) near = i;
        return flat(way.subList(near, way.size()));
    }

    private double far(Vec3 p, Army.Body b) { return Math.hypot(p.x - cx() - b.x, p.z - cz() - b.z); }

    @Override
    public double[][] march(int team, int k) { return flat(arena.march(team, k, (match.random().nextDouble() - 0.5) * 22)); }

    @Override
    public double[][] exit(Army.Body b) {
        ((Rvb.Member) b.who).v.carriedHealth = -1; // rested when it comes back, as the real ones are
        return flat(arena.exit(new Vec3(b.x + cx(), b.y, b.z + cz()), b.leaving ? -1 : b.team));
    }

    @Override
    public void fell(Army.Body b, Army.Body by) {
        fell.add(b.id);
        b.told = Long.MIN_VALUE;
        rvb.fellFar((Rvb.Member) b.who, (Rvb.Member) by.who);
    }

    @Override
    public void gone(Army.Body b) { hide(b); }

    @Override
    public boolean free(double x, double z) {
        double wx = x + cx(), wz = z + cz();
        return arena.free(new Vec3(wx, arena.floor(wx, wz) + 0.1, wz));
    }

    String status() {
        if (army == null || army.all().isEmpty()) return "";
        int stands = 0, field = 0;
        for (Army.Body b : army.seen()) if (b.level == Army.Level.FIELD) field++; else stands++;
        return String.format(java.util.Locale.ROOT, " | figures %d: on the field %d in %d squads, in the stands %d, out of sight %d; real %d, swaps %d, %.2f ms a tick", count(), field, army.squads().size(), stands, army.all().size() - field - stands, real(), swaps, cost) + crowd();
    }

    /** Is everybody exactly once somewhere? For the tests: what is wrong, or nothing. */
    String check() {
        if (army == null) return "Red vs Blue is off";
        List<String> bad = new ArrayList<>();
        java.util.Set<Integer> taken = new java.util.HashSet<>();
        int bodies = 0;
        for (Rvb.Member m : rvb.members()) {
            if (m.body != null) {
                bodies++;
                if (m.body.who != m || !army.all().contains(m.body)) bad.add(m.v.name + ": somebody else's figure");
                if (m.x != null || m.out != null || m.watching != null || m.seatNo >= 0) bad.add(m.v.name + ": figure and real soldier");
                if (m.body.seat >= 0 && !taken.add(m.body.seat)) bad.add(m.v.name + ": seat " + m.body.seat + " twice");
                if (m.body.level == Army.Level.FIELD && m.body.team >= 0 && m.body.team != m.team) bad.add(m.v.name + ": on two sides");
            } else if (m.seatNo >= 0 && !taken.add(m.seatNo)) bad.add(m.v.name + ": seat " + m.seatNo + " twice");
        }
        for (int s : taken) if (army.seats.contains(s)) bad.add("seat " + s + " is taken and free");
        int leaving = 0;
        for (Army.Body b : army.all()) if (b.leaving) {
            leaving++;
            if (b.seat >= 0) taken.add(b.seat);
        }
        if (bodies != figures) bad.add("counted " + figures + " figures, there are " + bodies);
        if (bodies + leaving != army.all().size()) bad.add(army.all().size() + " figures for " + bodies + " viewers and " + leaving + " leaving");
        if (taken.size() + army.seats.size() != seats.size()) bad.add(taken.size() + " + " + army.seats.size() + " seats of " + seats.size());
        return bad.isEmpty() ? "everybody is there once" : bad.size() + " WRONG: " + String.join("; ", bad.subList(0, Math.min(6, bad.size())));
    }
}
