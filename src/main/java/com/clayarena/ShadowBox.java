package com.clayarena;

import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;

/**
 * Fight commands from the stands: up from the seat, a few blows, blocks and dodges at nobody, and down again. Only
 * a picture: nothing is hit, no power is used. It stays within its own seat's room, so nobody bumps into who sits next to it.
 */
final class ShadowBox {
    private static final int BEAT = 18, BEATS = 4;
    static final int TICKS = BEAT * BEATS;

    private final Mob mob;
    private final Vec3 home;
    private final float yaw;
    /** Null: a bit of everything ("!fight"). */
    private final MoveCall.Call call;
    /** How far to the side there is room, in blocks. */
    private final double room;
    private final int seed;
    final long from;

    ShadowBox(Mob mob, Vec3 home, float yaw, MoveCall.Call call, double room, long from) {
        this.mob = mob;
        this.home = home;
        this.yaw = yaw;
        this.call = call;
        this.room = room;
        this.from = from;
        this.seed = mob.getRandom().nextInt(1000);
    }

    /** One tick. False: it is over. */
    boolean step(long t, ArenaConfig cfg) {
        int age = (int) (t - from), beat = age / BEAT, at = age % BEAT;
        if (age >= TICKS) return false;
        int roll = Math.floorMod((seed + beat * 7919) * 31, 97);
        Duel.Stance what = call != null ? call.stance() : roll % 4 == 0 ? Duel.Stance.BLOCK : roll % 4 == 1 ? Duel.Stance.DODGE : Duel.Stance.ATTACK;
        Duel.Dir side = call != null && call.side() != null ? call.side() : Duel.Dir.values()[(seed + beat) % Duel.Dir.values().length];
        double out = Math.sin(Math.PI * at / BEAT), ahead = 0, left = 0, up = 0;
        if (at == 0) stop();
        switch (what) {
            case ATTACK -> {
                ahead = 0.14 * out;
                if (at == 0) {
                    boolean heavy = call != null && call.kind() == Duel.Kind.HEAVY;
                    if (!BetterCombat.swing(mob, mob.getMainHandItem(), side, heavy, false, cfg)) mob.swing(InteractionHand.MAIN_HAND, true);
                }
            }
            case BLOCK -> {
                ahead = -0.05 * out;
                if (at == 0) {
                    if (mob.getOffhandItem().is(Items.SHIELD)) mob.startUsingItem(InteractionHand.OFF_HAND);
                    else GuardNet.send(mob, BEAT - 4, side.ordinal());
                }
            }
            case DODGE -> {
                Duel.Evade way = call != null ? call.evade() : null;
                if (way == Duel.Evade.BACK || way == null && roll % 3 == 0) ahead = -0.15 * out;
                else left = (way == Duel.Evade.LEFT || way == null && (seed + beat) % 2 == 0 ? 1 : -1) * room * out;
                up = 0.07 * out;
            }
            default -> { }
        }
        double a = Math.toRadians(yaw), fx = -Math.sin(a), fz = Math.cos(a); // ahead = towards the field; its left is (fz, -fx)
        mob.setPos(home.x + fx * ahead + fz * left, home.y + up, home.z + fz * ahead - fx * left);
        mob.setYRot(yaw);
        mob.setYBodyRot(yaw);
        mob.setYHeadRot(yaw);
        return true;
    }

    /** Shield down. */
    void stop() { if (mob.isUsingItem()) mob.stopUsingItem(); }
}
