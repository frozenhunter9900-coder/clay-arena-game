package com.clayarena;

import net.minecraft.server.level.ServerLevel;

/**
 * Each fighter's health bar (no numbers), drawn by the client between the name and the power line. The bar of the
 * fighter on the right of the screen mirrors the one on the left, and each grows out to its own side, so the two
 * never cover each other when the fighters stand close. The server only sends the health share.
 */
public final class HealthBars {
    /** Old text-display bars carried this tag (removed on load). */
    public static final String TAG = "clayarena_hpbar";
    private String[] last = new String[2];
    private Duel duel;
    /** Only these get a bar (null: everyone). */
    private java.util.function.Predicate<Duel.Fighter> only;

    void only(java.util.function.Predicate<Duel.Fighter> who) { only = who; }

    public void create(ServerLevel level, Duel duel, ArenaConfig cfg) {
        remove();
        if (!cfg.healthBars) return;
        this.duel = duel;
        only = null;
        last = new String[duel.f.length];
    }

    public void tick(Duel duel, ArenaConfig cfg) {
        if (duel == null || this.duel != duel || duel.f.length == 0) return;
        if (last.length < duel.f.length) last = java.util.Arrays.copyOf(last, duel.f.length); // challengers let in later
        long t = duel.f[0].mob.level().getGameTime();
        for (int i = 0; i < duel.f.length && i < last.length; i++) {
            Duel.Fighter f = duel.f[i];
            if (f.down) { // its bar was taken away when it fell
                last[i] = null;
                continue;
            }
            if (only != null && !only.test(f)) {
                if (last[i] != null) GuardNet.health(f.mob, -1, -1, 0);
                last[i] = null;
                continue;
            }
            int foe = duel.foeOf(i);
            // health in units of a fresh soldier's (1 = full); above 1 is overheal, drawn in layers
            float r = (float) Math.max(0, Math.min(1e30, f.health / Math.max(1, cfg.fighterMaxHealth)));
            String key = Math.round(r * 400.0) + ":" + foe;
            if (key.equals(last[i]) && t % 10 != 0) continue;
            last[i] = key;
            GuardNet.health(f.mob, r, duel.f[foe].mob.getId(), (float) Math.max(0.1, Math.min(1, cfg.healthBarOpacity)));
        }
    }

    public void remove() {
        if (duel != null) for (Duel.Fighter f : duel.f) GuardNet.health(f.mob, -1, -1, 0);
        duel = null;
    }
}
