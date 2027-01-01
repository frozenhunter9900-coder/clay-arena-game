package com.clayarena;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.item.ItemStack;
import net.neoforged.fml.ModList;

/**
 * Optional link to Better Combat + Better Mob Combat Reimagined. When both are loaded, the soldiers swing with Better
 * Combat movesets (sent through Better Mob Combat's own animation packet, timed so the blade lands on the duel's hit
 * frame) and leave Better Combat's slash trails. Without them the arena falls back to Tiny Soldiers' own swings.
 * All Better Combat classes are touched only inside {@link BetterCombatImpl}.
 */
public final class BetterCombat {
    private static Boolean present;

    private BetterCombat() {}

    public static boolean present() {
        if (present == null) {
            present = ModList.get().isLoaded("better_mob_combat_reimagined") && ModList.get().isLoaded("bettercombat");
            ClayArena.LOGGER.info("Clay Arena: Better Combat movesets {}", present ? "ON (via Better Mob Combat Reimagined)" : "off (Tiny Soldiers swings)");
        }
        return present;
    }

    /**
     * Swing length and the tick the blade lands, exactly as Better Combat plays it for a player holding this item
     * (length = 20 / attack speed, contact at the attack's upswing). {length, hitTick}.
     */
    public static int[] timing(ItemStack weapon, ArenaConfig cfg) {
        double speed = Gear.attackSpeed(weapon, cfg.defaultAttackSpeed);
        int length = (int) Math.max(4, Math.round(20.0 / speed));
        double upswing = 0.5;
        if (present()) {
            try {
                upswing = BetterCombatImpl.upswing(weapon);
            } catch (Throwable ignored) { }
        }
        return new int[]{length, (int) Math.max(2, Math.round(length * upswing))};
    }

    /** Better Combat's attack range for this item, in player blocks (3.0 + the weapon's bonus). 0 = not available. */
    public static double range(ItemStack weapon) {
        if (!present()) return 0;
        try {
            return BetterCombatImpl.range(weapon);
        } catch (Throwable t) {
            return 0;
        }
    }

    /** The weapon's Better Combat combo (animation ids, in order); empty when Better Combat is off. */
    public static String[] combo(ItemStack weapon) {
        if (!present()) return new String[0];
        try {
            return BetterCombatImpl.combo(weapon);
        } catch (Throwable t) {
            return new String[0];
        }
    }

    /** Ticks from the start of combo step idx to blade contact (player speed, that attack's own upswing). */
    public static int hitTick(ItemStack weapon, int idx, ArenaConfig cfg) {
        int[] tm = timing(weapon, cfg);
        double up = 0.5;
        try {
            up = BetterCombatImpl.upswingAt(weapon, idx);
        } catch (Throwable ignored) { }
        return (int) Math.max(2, Math.round(tm[0] * up));
    }

    public static boolean swingStep(Mob mob, ItemStack weapon, int idx, boolean heavy, ArenaConfig cfg) {
        if (!present()) return false;
        try {
            return BetterCombatImpl.swingStep(mob, weapon, idx, heavy, cfg);
        } catch (Throwable t) {
            ClayArena.LOGGER.warn("Clay Arena: Better Combat combo swing failed: {}", t.toString());
            return false;
        }
    }

    /**
     * The side a Better Combat animation comes from, as the defender sees it: a slash to the right starts on the
     * attacker's left = the defender's right... mirrored: "_right" = from the defender's LEFT. Stabs, slams,
     * uppercuts and vertical slashes are CENTER (TOP).
     */
    public static Duel.Dir dirOf(String anim) {
        String a = anim == null ? "" : anim.toLowerCase(java.util.Locale.ROOT);
        if (a.contains("vertical") || a.contains("stab") || a.contains("slam") || a.contains("uppercut") || a.contains("thrust") || a.contains("pierce")) return Duel.Dir.TOP;
        if (a.endsWith("right") || a.contains("_right")) return Duel.Dir.LEFT;
        if (a.endsWith("left") || a.contains("_left")) return Duel.Dir.RIGHT;
        return Duel.Dir.TOP;
    }

    /** Starts a Better Combat swing at player speed. False = not available. */
    public static boolean swing(Mob mob, ItemStack weapon, Duel.Dir dir, boolean heavy, boolean thrust, ArenaConfig cfg) {
        if (!present()) return false;
        try {
            return BetterCombatImpl.swing(mob, weapon, dir, heavy, thrust, cfg);
        } catch (Throwable t) {
            ClayArena.LOGGER.warn("Clay Arena: Better Combat swing failed, using Tiny Soldiers swings from now on: {}", t.toString());
            present = false;
            return false;
        }
    }

    /** Better Combat's slash trail for a blow that just started (sized to the soldier). */
    public static void slash(ServerLevel level, Mob mob, ItemStack weapon, Duel.Dir dir, boolean heavy, boolean thrust, double reach, ArenaConfig cfg) {
        if (!present() || !cfg.betterCombatTrails) return;
        try {
            BetterCombatImpl.slash(level, mob, weapon, dir, heavy, thrust, reach, cfg);
        } catch (Throwable t) {
            ClayArena.LOGGER.warn("Clay Arena: Better Combat trail failed, trails off: {}", t.toString());
            cfg.betterCombatTrails = false;
        }
    }
}
