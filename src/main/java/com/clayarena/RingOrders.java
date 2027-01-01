package com.clayarena;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * The chat commands of Red vs Blue in the fights of the smaller arena too. There is less room and nothing to hide
 * behind, so "!hide" is the far side of the ring, and nobody can dodge a fight for good: one command lasts a few seconds, and in
 * one fight they add up to a quarter of a minute at most. The other one keeps fighting meanwhile.
 */
final class RingOrders {
    private static final int LONGEST = 100, ALL = 300, REST = 80;

    private final Match match;
    private Duel of;
    /** Per fighter: when the next command counts, and how long they were busy with commands in this fight. */
    private final Map<Viewers.Viewer, long[]> spent = new HashMap<>();

    RingOrders(Match match) { this.match = match; }

    /** True if it was a command for somebody who is fighting. */
    boolean chat(Viewers.Viewer v, String text, Duel duel) {
        String w = Rvb.word(text);
        int i = w == null ? -1 : match.fighting(v);
        if (i < 0) return false;
        if (!match.canStrike()) return false;
        Duel.Fighter x = duel.f[i];
        if (w.equals("stop") || w.equals("fight") || w.equals("attack")) {
            x.order = null;
            return true;
        }
        Rvb.Order o = Rvb.order(text);
        if (o == null) return false;
        fresh(duel);
        long t = match.level().getServer().getTickCount();
        long[] s = spent.computeIfAbsent(v, k -> new long[2]);
        boolean small = o == Rvb.Order.JUMP || o.sitting();
        if (t < s[0] || !small && s[1] >= ALL) {
            if (x.order != o) match.notNow(v, o, s[1] >= ALL ? "has no % left in this fight" : "needs a breather before the next %");
            return true;
        }
        double r = duel.radius - 1.2;
        List<Vec3> edge = new ArrayList<>();
        for (int k = 0; k < 16; k++) edge.add(duel.center.add(Math.cos(k * Math.PI / 8) * r, 0, Math.sin(k * Math.PI / 8) * r));
        duel.covers = edge;
        duel.beacon = beacon(duel);
        duel.order(i, o, o == Rvb.Order.COME ? duel.beacon : null, t, DanceMoves.pick(w));
        long lasts = Math.min(o.ticks(match.config()), small ? LONGEST : Math.min(LONGEST, ALL - s[1]));
        x.orderUntil = t + lasts;
        if (!small) s[1] += lasts;
        s[0] = t + lasts + REST;
        if (o == Rvb.Order.SIT) match.sitDown(match.level(), x.mob, x.mob.position());
        ClayArena.LOGGER.info("Clay Arena order in the ring: {} {}", v.name, o);
        return true;
    }

    /** To the middle, a side or a banner in the ring ({@link Flags}): the same limits as every command here. True if it goes there. */
    boolean go(Viewers.Viewer v, Duel duel, Vec3 to, boolean run) {
        int i = match.fighting(v);
        if (i < 0) return false;
        fresh(duel);
        long t = match.level().getServer().getTickCount();
        long[] s = spent.computeIfAbsent(v, k -> new long[2]);
        if (t < s[0] || s[1] >= ALL) return false;
        Duel.Fighter x = duel.f[i];
        duel.order(i, Rvb.Order.FLAG, to, t);
        x.flagRun = run;
        long lasts = Math.min(LONGEST, ALL - s[1]);
        x.orderUntil = t + lasts;
        s[1] += lasts;
        s[0] = t + lasts + REST;
        ClayArena.LOGGER.info("Clay Arena order in the ring: {} goes to {} {}", v.name, Math.round(to.x), Math.round(to.z));
        return true;
    }

    private void fresh(Duel duel) {
        if (of == duel) return;
        of = duel;
        spent.clear();
    }

    /** Every tick of a fight outside Red vs Blue. */
    void tick(Duel duel, long t) {
        for (Duel.Fighter x : duel.f) {
            if (duel.winner >= 0) x.order = null;
            if (x.order == Rvb.Order.FOLLOW && t % 4 == 0) duel.beacon = beacon(duel);
            if (x.order != Rvb.Order.HIDE && x.mob.isShiftKeyDown() && of == duel && spent.containsKey(x.viewer)) x.mob.setShiftKeyDown(false);
            Entity seat = x.mob.getVehicle();
            if (seat != null && seat.getTags().contains(Match.SEAT_TAG) && (x.order != Rvb.Order.SIT || x.down)) Rvb.offSeat(x);
        }
    }

    /** The spot in the ring in the middle of the streamer's view, or null. */
    private Vec3 beacon(Duel duel) {
        ServerPlayer p = null;
        for (ServerPlayer q : match.level().players()) {
            if (q.position().distanceTo(duel.center) > 80) continue;
            if (p == null || ClayArena.isCamera(q)) p = q;
        }
        if (p == null) return null;
        Vec3 eye = p.getEyePosition();
        var hit = match.level().clip(new ClipContext(eye, eye.add(p.getViewVector(1).scale(80)), ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, p));
        Vec3 d = hit.getLocation().subtract(duel.center).multiply(1, 0, 1);
        double max = Math.max(0.5, duel.radius - 1);
        return duel.center.add(d.length() > max ? d.normalize().scale(max) : d);
    }
}
