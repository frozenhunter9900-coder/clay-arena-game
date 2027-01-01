package com.clayarena;

import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.phys.Vec3;

import java.util.HashMap;
import java.util.Map;

/**
 * "!dance", "!jump" and "!wave" in the smaller arena for everybody who is not fighting right now: from the seat,
 * on the way in or out, before the bell and after the last blow. On a seat they get up for it, on the spot, and sit down again;
 * the seat stays theirs. {@link RingOrders} has the same for those who fight.
 */
final class StandOrders {
    /** home: the seat, null if it wasn't sitting. ground: how high it stood. */
    private record Act(Viewers.Viewer v, Mob mob, Rvb.Order order, long from, long until, Vec3 home, double ground, ShadowBox box) {}

    private final Match match;
    private final Map<Viewers.Viewer, Act> acts = new HashMap<>();
    private final Map<Viewers.Viewer, Long> next = new HashMap<>();

    StandOrders(Match match) { this.match = match; }

    private long now() { return match.level().getServer().getTickCount(); }

    /** Somebody picks it up: whatever it was doing is over. */
    void stop(Viewers.Viewer v) {
        Act was = acts.remove(v);
        if (was != null) end(was);
    }

    /** It got up from its seat to dance or jump: nobody sends it anywhere until it sits again. */
    boolean up(Viewers.Viewer v) {
        if (match.hands.has(v)) return true;
        Act a = acts.get(v);
        return a != null && a.home != null && (a.order == null || !a.order.sitting());
    }

    void chat(Viewers.Viewer v, String text) {
        Rvb.Order o = Rvb.order(text);
        if (o == null) return;
        if (!o.show()) {
            match.notNow(v, o, "is in the stands: % works in a fight");
            return;
        }
        Mob mob = match.soldierOf(v);
        long t = now();
        if (mob == null && t >= next.getOrDefault(v, 0L) && match.gallery.act(v, o)) { // in the crowd, without a soldier of its own
            next.put(v, t + Math.round(match.config().rvbOrderSeconds * 20));
            match.standOrders++;
            if (o == Rvb.Order.DANCE) match.gallery.dance(v, DanceMoves.pick(Rvb.word(text)));
            ClayArena.LOGGER.info("Clay Arena order: {} {} in the crowd", v.name, o);
            return;
        }
        if (mob == null || !mob.isAlive() || match.hands.has(v) || t < next.getOrDefault(v, 0L)) return;
        ArenaConfig cfg = match.config();
        match.standOrders++;
        next.put(v, t + Math.round(cfg.rvbOrderSeconds * 20));
        Act was = acts.remove(v);
        if (was != null) end(was);
        Vec3 home = match.seatHome(v, mob);
        Act a = new Act(v, mob, o, t, t + o.ticks(cfg), home, mob.getY(), null);
        acts.put(v, a);
        if (home != null && !o.sitting()) {
            mob.stopRiding();
            mob.setPos(home.x, home.y, home.z);
        }
        if (o == Rvb.Order.DANCE || o.claps()) Dances.start(mob, o.dance(DanceMoves.pick(Rvb.word(text))), o.ticks(cfg), () -> acts.get(v) == a && on(a));
        ClayArena.LOGGER.info("Clay Arena order: {} {} {}", v.name, o, home != null ? "in the stands" : "outside a fight");
    }

    /** "!dodge", "!attack", "!block", "!fight" on a seat. call null: a bit of everything. */
    void box(Viewers.Viewer v, MoveCall.Call call) {
        Mob mob = match.soldierOf(v);
        long t = now();
        if (mob == null && t >= next.getOrDefault(v, 0L) && match.gallery.box(v, call)) { // in the crowd, without a soldier of its own
            next.put(v, t + ShadowBox.TICKS + 10);
            match.standOrders++;
            ClayArena.LOGGER.info("Clay Arena order: {} shadow boxes in the crowd ({})", v.name, call == null ? "fight" : call.describe());
            return;
        }
        if (mob == null || !mob.isAlive() || match.hands.has(v) || t < next.getOrDefault(v, 0L)) return;
        Vec3 home = match.seatHome(v, mob);
        if (home == null || acts.values().stream().filter(a -> a.box != null).count() >= match.config().standBoxersMax) return;
        next.put(v, t + ShadowBox.TICKS + 10);
        Act was = acts.remove(v);
        if (was != null) end(was);
        float yaw = mob.getYRot();
        mob.stopRiding();
        acts.put(v, new Act(v, mob, null, t, t + ShadowBox.TICKS, home, mob.getY(), new ShadowBox(mob, home, yaw, call, 0.1, t))); // (three seats to a block: little room)
        match.standOrders++;
        ClayArena.LOGGER.info("Clay Arena order: {} shadow boxes ({})", v.name, call == null ? "fight" : call.describe());
    }

    /** Off for a walk: whatever it was doing is over. False: not yet. */
    boolean free(Viewers.Viewer v) {
        long t = now();
        if (t < next.getOrDefault(v, 0L)) return false;
        next.put(v, t + Math.round(match.config().rvbOrderSeconds * 20));
        Act was = acts.remove(v);
        if (was != null) end(was);
        return true;
    }

    /** Nothing better to do meanwhile: its fight hasn't begun, its seat is still its own. */
    private boolean on(Act a) {
        if (!a.mob.isAlive() || match.soldierOf(a.v) != a.mob) return false;
        if (a.home != null) return a.home.equals(match.seatHome(a.v, a.mob));
        return !(match.canStrike() && match.fighting(a.v) >= 0);
    }

    void tick() {
        if (acts.isEmpty()) return;
        long t = now();
        acts.values().removeIf(a -> {
            if (!on(a) || t >= a.until) {
                end(a);
                return true;
            }
            if (a.box != null) {
                a.box.step(t, match.config());
                return false;
            }
            long age = t - a.from;
            if (a.order == Rvb.Order.WAVE) {
                if (age % 7 == 0) a.mob.swing(InteractionHand.MAIN_HAND, true);
            } else if (a.order == Rvb.Order.JUMP) {
                if (a.home != null) a.mob.setPos(a.home.x, a.home.y + 0.4 * Math.abs(Math.sin(age * 0.3)), a.home.z);
                else if (a.mob.isNoAi()) a.mob.setPos(a.mob.getX(), a.ground + 0.3 * Math.abs(Math.sin(age * 0.3)), a.mob.getZ()); // (nothing pulls it down again)
                else Duel.hop(a.mob, age, 12, 0.55);
            }
            return false;
        });
        if (t % 1200 == 0) next.values().removeIf(at -> at < t);
    }

    /** Back on the seat, if that is still where it belongs. */
    private void end(Act a) {
        if (a.box != null) a.box.stop();
        if (a.home == null && a.order == Rvb.Order.JUMP && a.mob.isAlive() && a.mob.isNoAi() && Math.abs(a.mob.getY() - a.ground) < 0.5) a.mob.setPos(a.mob.getX(), a.ground, a.mob.getZ());
        if (a.home != null && (a.order == null || !a.order.sitting()) && a.mob.isAlive() && a.home.equals(match.seatHome(a.v, a.mob))) match.sitAgain(a.v, a.mob);
    }
}
