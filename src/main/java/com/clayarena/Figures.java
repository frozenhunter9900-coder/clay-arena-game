package com.clayarena;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;

/**
 * The viewers in the stands who have no real soldier, whatever the mode: their places ({@link Homes}), their bodies
 * ({@link Army}) and what the clients are told of them ({@link ArmyNet}). Red vs. Blue: {@link RvbExtras}; versus and
 * extraction: {@link Gallery}.
 */
abstract class Figures implements Army.Host {
    protected final Match match;
    protected Army army;
    protected Homes homes;
    /** All places, the ones for real soldiers first. */
    protected List<Vec3> seats = List.of();
    /** Since the last packet. */
    protected final List<Integer> gone = new ArrayList<>(), fell = new ArrayList<>();
    private final WeakHashMap<ServerPlayer, Boolean> told = new WeakHashMap<>();
    int moves;

    Figures(Match match) { this.match = match; }

    // ---- what each mode knows ---------------------------------------------------------------------------------------

    abstract Vec3 middle();

    /** From one place in the stands to another. */
    abstract List<Vec3> across(Vec3 from, Vec3 to);

    /** How far back a place is. */
    abstract double depth(Vec3 seat);

    abstract Viewers.Viewer viewer(Army.Body b);

    /** What clients draw. */
    abstract ArmyNet.Look look(Army.Body b);

    /** Which seats are the back row: the greatest of these, less so much. */
    abstract double back(Vec3 seat);

    double backSlack() { return 0.5; }

    /** Is the crowd sorted into groups in this arena? */
    boolean groups(ArenaConfig cfg) { return cfg.crowdGroups && cfg.crowdBattles; }

    /** At least so many seats are open from the start. */
    int least() { return Math.max(1, match.config().crowdLeastSeats); }

    /** Is a real soldier in this place? (Those the army knows of are not asked about.) */
    boolean taken(int seat) { return false; }

    // ---- begin and end ------------------------------------------------------------------------------------------------

    /** real: so many of the seats, from the first on, are for real soldiers too. */
    protected void open(Army.Limits limits, List<Vec3> seats, int real) { open(limits, seats, real, 0); }

    /** From this place on they stand. */
    private int sits = Integer.MAX_VALUE;

    private boolean stands(Army.Body b) { return b.seat >= sits; }

    /** How many may stand now: together with all who sit not more than crowdMost. */
    private int standing(int stand) { return Math.max(0, Math.min(stand, match.config().crowdMost - sits)); }

    /** Every seat is taken (by a figure or by a real soldier). */
    private boolean full() {
        for (int i : army.seats) {
            if (i >= sits) return true;
            if (!taken(i)) return false;
        }
        return true;
    }

    /** stand: so many of the places, the last ones, are only to stand. */
    protected void open(Army.Limits limits, List<Vec3> seats, int real, int stand) {
        this.seats = seats;
        sits = seats.size() - stand;
        army = new Army(limits, this, seats.size(), System.nanoTime());
        told.clear();
        gone.clear();
        fell.clear();
        homes = null;
        moves = 0;
        ArenaConfig cfg = match.config();
        if (groups(cfg) && !seats.isEmpty()) {
            double[][] s = new double[seats.size()][];
            for (int i = 0; i < s.length; i++) s[i] = new double[]{seats.get(i).x, seats.get(i).z, depth(seats.get(i))};
            Homes.Rules r = new Homes.Rules();
            r.group = Math.max(4, cfg.crowdGroupSize);
            r.steps = Math.max(1, cfg.crowdStepsToFront);
            r.step = Math.max(0.1, cfg.crowdStepTalk);
            r.forget = Math.round(Math.max(0.1, cfg.crowdHeatHalfMinutes) * 60_000);
            r.quiet = Math.round(Math.max(0.1, cfg.crowdStepBackMinutes) * 60_000);
            r.least = least();
            r.loose = Math.max(1, cfg.crowdSeatsPerViewer);
            r.clump = cfg.crowdClumps;
            double far = -1e9;
            for (int i = 0; i < real; i++) far = Math.max(far, back(seats.get(i)));
            List<Integer> back = new ArrayList<>();
            for (int i = 0; i < real; i++) if (back(seats.get(i)) >= far - backSlack()) back.add(i);
            back.sort(java.util.Comparator.comparingDouble(i -> s[i][2]));
            back = back.subList(0, (back.size() + 1) / 2); // the half of it that is in sight
            homes = new Homes(s, real, stand, back.stream().mapToInt(i -> i).toArray(), r, i -> army.seats.contains(i) && !taken(i), this::full);
            homes.standing = standing(stand);
        }
        ArmyNet.gone(List.of(), List.of(), true);
    }

    void close() {
        if (army == null) return;
        army = null;
        homes = null;
        gone.clear();
        fell.clear();
        ArmyNet.gone(List.of(), List.of(), true);
    }

    /**
     * More places between the ones there are: half a step to the side, and in front of and behind each, wherever the same step
     * goes on. The given ones stay the first in the list.
     */
    static List<Vec3> dense(ServerLevel level, List<Vec3> seats, Vec3 middle, ArenaConfig cfg) {
        if (!cfg.crowdGroups || cfg.crowdPlaceBlocks <= 0) return seats;
        double gap = Math.max(0.2, cfg.crowdPlaceBlocks * Math.min(1, cfg.fighterScale / 0.3)); // (smaller people sit closer together)
        List<Vec3> out = new ArrayList<>(seats);
        Map<Long, List<Vec3>> near = new HashMap<>();
        for (Vec3 s : seats) near.computeIfAbsent(cell(s, 0, 0), k -> new ArrayList<>()).add(s);
        for (Vec3 s : seats) {
            double dx = s.x - middle.x, dz = s.z - middle.z, r = Math.hypot(dx, dz);
            if (r < 0.1) continue;
            dx /= r;
            dz /= r;
            for (int back = -1; back <= 1; back++) for (int side = 0; side < 2; side++) {
                Vec3 p = new Vec3(s.x + (dx * back - dz * side) * gap, s.y, s.z + (dz * back + dx * side) * gap);
                if (crowded(near, p, gap * 0.8) || !same(level, p)) continue;
                out.add(p);
                near.computeIfAbsent(cell(p, 0, 0), k -> new ArrayList<>()).add(p);
            }
        }
        return out;
    }

    /**
     * Where people stand when every seat is taken: on every floor (x, y, z of a block's middle) next to a seat that has none itself,
     * so in the aisles and along the walls, the furthest back first; and when that is full, between those who sit.
     * eyes: the cameras, which nobody stands in front of.
     */
    static List<Vec3> standing(ServerLevel level, List<Vec3> floors, List<Vec3> seats, List<Vec3> eyes, java.util.function.ToDoubleFunction<Vec3> depth, int most, ArenaConfig cfg) {
        double gap = Math.max(0.16, 0.2 * cfg.fighterScale / 0.18);
        Map<Long, List<Vec3>> near = new HashMap<>();
        for (Vec3 s : seats) near.computeIfAbsent(cell(s, 0, 0), k -> new ArrayList<>()).add(s);
        List<Vec3> free = new ArrayList<>(), between = new ArrayList<>();
        double low = seats.stream().mapToDouble(s -> s.y).min().orElse(0);
        for (Vec3 f : floors) {
            if (f.y < low - 0.1) continue; // never down on the arena floor
            if (eyes.stream().anyMatch(e -> Math.hypot(e.x - f.x, e.z - f.z) < 1.5 && Math.abs(e.y - f.y) < 3)) continue;
            boolean here = false, beside = false;
            for (int x = -2; x <= 2; x++) for (int z = -2; z <= 2; z++) for (Vec3 s : near.getOrDefault(cell(f, x, z), List.of())) {
                if (Math.abs(s.y - f.y) > 1.6) continue;
                beside = true;
                if (x == 0 && z == 0 && Math.abs(s.y - f.y) < 0.6) here = true;
            }
            if (beside) (here ? between : free).add(f);
        }
        List<Vec3> out = new ArrayList<>();
        int n = Math.max(1, (int) Math.round(1 / gap));
        for (List<Vec3> some : List.of(free, between)) {
            some.sort(java.util.Comparator.comparingDouble(depth).reversed());
            for (Vec3 f : some) for (int i = 0; i < n * n && out.size() < most; i++) {
                // every other row half a step over, and nobody exactly in line
                int row = i / n, c = i % n;
                long h = (Double.hashCode(f.x) * 31L + Double.hashCode(f.z)) * 31 + i * 0x9E3779B9L;
                double x = f.x - 0.5 + (c + 0.5 + (row % 2 - 0.5) * 0.4 + ((h >>> 3 & 7) - 3.5) * 0.02) / n, z = f.z - 0.5 + (row + 0.5 + ((h >>> 7 & 7) - 3.5) * 0.02) / n;
                Vec3 p = new Vec3(x, f.y, z);
                if (some == between && crowded(near, p, gap * 0.85) || !same(level, p)) continue;
                out.add(p);
            }
        }
        return out;
    }

    private static long cell(Vec3 p, int x, int z) { return ((long) Math.floor(p.x) + x) * 1_000_003L + (long) Math.floor(p.z) + z; }

    private static boolean crowded(Map<Long, List<Vec3>> near, Vec3 p, double gap) {
        for (int x = -1; x <= 1; x++) for (int z = -1; z <= 1; z++) for (Vec3 o : near.getOrDefault(cell(p, x, z), List.of()))
            if (Math.abs(o.y - p.y) < 1 && Math.hypot(o.x - p.x, o.z - p.z) < gap) return true;
        return false;
    }

    /** Something to sit on at exactly this height, and nothing in the way. */
    private static boolean same(ServerLevel level, Vec3 p) {
        BlockPos under = BlockPos.containing(p.x, p.y - 0.01, p.z);
        var shape = level.getBlockState(under).getCollisionShape(level, under);
        if (shape.isEmpty() || Math.abs(under.getY() + shape.max(Direction.Axis.Y) - p.y) > 0.02) return false;
        BlockPos up = under.above();
        return level.getBlockState(up).getCollisionShape(level, up).isEmpty();
    }

    // ---- who sits where -------------------------------------------------------------------------------------------------

    /** The same person in every stream, also under a new @name; test viewers have only that. */
    private static String id(Viewers.Viewer v) { return v.saveKey != null ? v.saveKey : v.id; }

    /** In this mode, with a real soldier or without. */
    void here(Viewers.Viewer v) {
        if (homes == null) return;
        long ms = System.currentTimeMillis();
        homes.join(v, id(v), ms);
        homes.forget(v, ms);
        homes.hide(v, v.afk);
    }

    /** What the seating by mood has to know: their own taste, and the seat they always come back to. */
    int home(Viewers.Viewer v) {
        v.mood.seed = homes == null ? 0 : id(v).hashCode() * 0x9E3779B97F4A7C15L | 1;
        if (homes == null) return v.mood.home = -1;
        homes.hide(v, v.afk);
        homes.forget(v, System.currentTimeMillis());
        return v.mood.home = homes.seat(v);
    }

    /** "!walk" ended here: their place for this stream. */
    void settle(Viewers.Viewer v, int seat) { if (homes != null) homes.settle(v, seat); }

    /** This much of a chat counts. */
    void talked(Viewers.Viewer v, double weight) { if (homes != null) homes.talked(v, weight, System.currentTimeMillis()); }

    /** Liked or gifted. */
    void heard(Viewers.Viewer v) { if (homes != null) homes.heard(v, System.currentTimeMillis()); }

    /** Those who talked, went quiet, or belong into a group that opened: over to their new place, a few at a time. */
    protected void shift() {
        if (homes == null) return;
        long ms = System.currentTimeMillis();
        int walking = 0;
        homes.standing = standing(seats.size() - sits);
        for (Army.Body b : army.seen()) if (b.level == Army.Level.STANDS && b.way != null) walking++;
        for (int k = Math.min(60, 1 + homes.size() / 200); k > 0; k--) { // everybody about every ten seconds
            Homes.Member m = homes.next(ms);
            if (m == null) return;
            Viewers.Viewer v = (Viewers.Viewer) m.who;
            homes.hide(v, v.afk);
            Army.Body b = body(v);
            if (b != null && b.seated() && stands(b) && b.seat - sits >= homes.standing) { // switched off: they wait behind the doors, as before, and are gone at once
                hide(b);
                army.out(b);
                continue;
            }
            if (walking >= match.config().crowdWalkers || b == null || !b.seated() || b.ready || b.leaving) continue;
            int to = homes.better(v, b.seat);
            if (to < 0) continue;
            List<Vec3> way = across(seats.get(b.seat), seats.get(to));
            if (way == null) continue; // no way on foot: it stays where it is
            army.move(b, to, flat(way));
            walking++;
            moves++;
        }
    }

    abstract Army.Body body(Viewers.Viewer v);

    /** "!wave", "!clap" and the like on a seat. False: not now, or too many at once (those who move are drawn one by one). */
    protected boolean act(Army.Body b, Rvb.Order o, int ticks) { return o.show() && act(b, ArmyNet.doing(o), ticks); }

    /** Fight commands on a seat: up, a few blows at nobody, down again ({@link ShadowBox} for those without an entity). */
    protected boolean box(Army.Body b, MoveCall.Call call) { return act(b, ArmyNet.box(call, match.level().random.nextInt(3)), ShadowBox.TICKS); }

    private boolean act(Army.Body b, int doing, int ticks) {
        if (army == null || b == null || !b.seated() || army.now() < b.actUntil) return false;
        int busy = 0;
        for (Army.Body k : army.seen()) if (army.now() < k.actUntil) busy++;
        if (busy >= match.config().crowdActsMax) return false;
        b.act = doing;
        b.actUntil = army.now() + ticks;
        return true;
    }

    /** Off this place: a real soldier wants it. */
    void makeRoom(int seat) {
        if (army == null || army.seats.contains(seat)) return;
        for (Army.Body b : army.seen()) if (b.seat == seat) {
            army.seats.add(seat);
            int to = homes == null ? -1 : homes.place(viewer(b), false);
            army.seats.remove(seat);
            if (to < 0 || to == seat) return;
            List<Vec3> way = across(seats.get(seat), seats.get(to));
            army.move(b, to, flat(way != null ? way : List.of(seats.get(to))));
            return;
        }
    }

    // ---- places as the army wants them ------------------------------------------------------------------------------

    protected double cx() { return middle().x; }

    protected double cz() { return middle().z; }

    protected double[][] flat(List<Vec3> way) {
        double[][] out = new double[way.size()][];
        for (int i = 0; i < out.length; i++) out[i] = new double[]{way.get(i).x - cx(), way.get(i).z - cz()};
        return out;
    }

    protected static double look(double x, double z) { return Math.toDegrees(Math.atan2(-z, -x)) - 90; }

    /** The mode begins: they sit there already. */
    void seatNow() {
        army.seatNow(i -> {
            Vec3 s = seats.get(i);
            return new double[]{s.x - cx(), s.y, s.z - cz(), look(s.x - cx(), s.z - cz())};
        });
    }

    /** Where a figure stands in the world. */
    protected Vec3 at(Army.Body b) { return new Vec3(b.x + cx(), b.y, b.z + cz()); }

    // ---- what clients are told ------------------------------------------------------------------------------------------

    /** For the cameras: where this viewer's figure is to be seen; null = nowhere. */
    Stadium.Spot spot(Viewers.Viewer v) {
        Army.Body b = army == null ? null : body(v);
        return b == null || !b.visible() || Double.isNaN(b.y) ? null : new Stadium.Spot(at(b), 1.8 * match.config().fighterScale, b.yaw);
    }

    protected static boolean known(Army.Body b) { return b.told != Long.MIN_VALUE; }

    protected void hide(Army.Body b) {
        if (!known(b)) return;
        gone.add(b.id);
        b.told = Long.MIN_VALUE;
    }

    /** The entity number clients know this figure by; 0 = not to be seen. */
    protected static int number(Army.Body b) { return b != null && b.visible() && known(b) ? -b.id : 0; }

    protected void bubble(Army.Body b, String text, int ticks, boolean falls, boolean edge) {
        if (number(b) != 0) ArmyNet.bubble(b.id, text, ticks, falls, edge);
        else { // still behind the doors: as soon as they come out
            b.say = text;
            b.sayUntil = army.now() + 200;
        }
    }

    protected int doing(Army.Body b) {
        if (army.now() < b.actUntil) return b.act;
        return b.seated() && !stands(b) ? ArmyNet.SIT : b.squad != null && b.squad.fighting ? ArmyNet.FIGHT : ArmyNet.STAND;
    }

    protected void send() {
        long now = army.now();
        List<ArmyNet.Look> looks = new ArrayList<>();
        List<ArmyNet.Spot> fresh = new ArrayList<>(), moved = new ArrayList<>();
        List<Army.Body> speak = new ArrayList<>();
        for (Army.Body b : army.seen()) {
            boolean first = !known(b);
            if (first || (now + b.id) % 40 == 0) { // their gear or name may have changed
                ArmyNet.Look l = look(b);
                int h = hash(l);
                if (first || h != b.look) looks.add(l);
                b.look = h;
            }
            if (!first && (now + b.id) % 4 != 0) continue;
            float yaw = b.yaw;
            int doing = doing(b);
            long is = ((Double.hashCode(b.x) * 31L + Double.hashCode(b.y)) * 31 + Double.hashCode(b.z)) * 31 + (long) yaw * 64 + doing;
            if (is == b.told) continue;
            b.told = is == Long.MIN_VALUE ? 0 : is;
            (first ? fresh : moved).add(new ArmyNet.Spot(b.id, doing, b.x + cx(), b.y, b.z + cz(), yaw));
            if (first && b.say != null) speak.add(b);
        }
        for (Army.Body b : army.all()) if (!b.visible() && known(b)) hide(b); // through the doors
        flush();
        ArmyNet.looks(null, looks);
        ArmyNet.spots(null, fresh, true);
        ArmyNet.spots(null, moved, false);
        for (Army.Body b : speak) {
            if (now < b.sayUntil) ArmyNet.bubble(b.id, b.say, 100, false, false);
            b.say = null;
        }
        if (now % 20 == 0) for (ServerPlayer p : match.level().getServer().getPlayerList().getPlayers()) { // somebody who came in later (the first time they get what they have already)
            if (told.put(p, true) != null) continue;
            List<ArmyNet.Look> l = new ArrayList<>();
            List<ArmyNet.Spot> s = new ArrayList<>();
            for (Army.Body b : army.seen()) if (known(b)) {
                l.add(look(b));
                s.add(new ArmyNet.Spot(b.id, doing(b), b.x + cx(), b.y, b.z + cz(), b.yaw));
            }
            ArmyNet.looks(p, l);
            ArmyNet.spots(p, s, true);
        }
    }

    protected void flush() {
        if (gone.isEmpty() && fell.isEmpty()) return;
        ArmyNet.gone(gone, fell, false);
        gone.clear();
        fell.clear();
    }

    protected static List<ItemStack> gear(Viewers.Viewer v, ArenaConfig cfg) {
        ItemStack off = !v.shield.isEmpty() ? v.shield : v.book, weapon = v.weapon.isEmpty() ? Soldiers.weaponStack(cfg) : v.weapon;
        List<ItemStack> gear = new ArrayList<>();
        for (ItemStack s : new ItemStack[]{weapon, off, v.armor, v.helmet, v.legs, v.boots}) gear.add(s.copy());
        return gear;
    }

    private static int hash(ArmyNet.Look l) {
        int h = l.name().hashCode() * 31 + l.material().hashCode() * 2 + (l.stands() ? 1 : 0);
        for (ItemStack s : l.gear()) h = h * 31 + ItemStack.hashItemAndComponents(s);
        return h;
    }

    // ---- for the tests and the status line -------------------------------------------------------------------------------

    String crowd() {
        if (homes == null) return "";
        int[] up = new int[homes.rules.steps + 2];
        for (Army.Body b : army.all()) {
            Homes.Member m = homes.get(viewer(b));
            if (m != null) up[Math.min(up.length - 1, m.up)]++;
        }
        return ", groups " + homes.open() + " of " + homes.groups.size() + " open, " + Math.min(sits, seats.size()) + " places to sit, " + army.all().stream().filter(b -> stands(b)).count() + " stand (room for " + homes.standing + "), steps closer " + java.util.Arrays.toString(up) + ", " + moves + " changed places";
    }

    /** Nobody shares a place, and nobody's place is free. Adds what is wrong. */
    protected void check(List<String> bad, Set<Integer> taken) {
        Set<Integer> mine = new HashSet<>();
        for (Army.Body b : army.all()) if (b.seat >= 0) {
            if (!mine.add(b.seat) || taken.contains(b.seat)) bad.add(viewer(b).name + ": place " + b.seat + " twice");
            if (army.seats.contains(b.seat)) bad.add(viewer(b).name + ": place " + b.seat + " is free as well");
        }
        taken.addAll(mine);
    }
}
