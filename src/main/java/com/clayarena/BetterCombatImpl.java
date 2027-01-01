package com.clayarena;

import bmc_re.better_mob_combat.network.BMCNetwork;
import net.bettercombat.api.WeaponAttributes;
import net.bettercombat.api.fx.TrailAppearance;
import net.bettercombat.logic.WeaponRegistry;
import net.bettercombat.particle.SlashParticleEffect;
import net.minecraft.core.particles.ParticleType;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;

/** Only loaded when Better Combat and Better Mob Combat Reimagined are present (see {@link BetterCombat}). */
final class BetterCombatImpl {
    private BetterCombatImpl() {}

    static double upswing(ItemStack weapon) {
        WeaponAttributes attrs = WeaponRegistry.getAttributes(weapon);
        if (attrs == null || attrs.attacks() == null || attrs.attacks().length == 0 || attrs.attacks()[0] == null) return 0.5;
        return Mth.clamp(attrs.attacks()[0].upswing(), 0.2, 0.9);
    }

    /** Same as Better Combat for a player: the weapon's fixed range, else the 3-block reach plus its range bonus. */
    static double range(ItemStack weapon) {
        WeaponAttributes attrs = WeaponRegistry.getAttributes(weapon);
        return net.bettercombat.logic.PlayerAttackHelper.combineAttackRange(attrs, 3.0);
    }

    /** The weapon's attributes; items without any (the starting stick) use Better Combat's sword moveset. */
    static WeaponAttributes attrsOrSword(ItemStack weapon) {
        WeaponAttributes a = WeaponRegistry.getAttributes(weapon);
        if (a == null || a.attacks() == null || a.attacks().length == 0) a = WeaponRegistry.getAttributes(new ItemStack(net.minecraft.world.item.Items.WOODEN_SWORD));
        return a;
    }

    /** The weapon's full combo, in Better Combat's order (animation ids). */
    static String[] combo(ItemStack weapon) {
        WeaponAttributes a = attrsOrSword(weapon);
        if (a == null || a.attacks() == null) return new String[0];
        java.util.List<String> l = new java.util.ArrayList<>();
        for (WeaponAttributes.Attack at : a.attacks()) if (at != null && at.animation() != null) l.add(at.animation());
        return l.toArray(new String[0]);
    }

    static double upswingAt(ItemStack weapon, int idx) {
        WeaponAttributes a = attrsOrSword(weapon);
        if (a == null || a.attacks() == null || a.attacks().length == 0) return 0.5;
        WeaponAttributes.Attack at = a.attacks()[Math.floorMod(idx, a.attacks().length)];
        return at == null ? 0.5 : Mth.clamp(at.upswing(), 0.2, 0.9);
    }

    /** Plays combo step idx exactly as Better Combat would for a player (animation, upswing, swing sound). */
    static boolean swingStep(Mob mob, ItemStack weapon, int idx, boolean heavy, ArenaConfig cfg) {
        WeaponAttributes attrs = attrsOrSword(weapon);
        if (attrs == null || attrs.attacks() == null || attrs.attacks().length == 0) return false;
        WeaponAttributes.Attack at = attrs.attacks()[Math.floorMod(idx, attrs.attacks().length)];
        if (at == null || at.animation() == null) return false;
        int[] timing = BetterCombat.timing(weapon, cfg);
        float upswing = (float) Mth.clamp(at.upswing(), 0.2, 0.9);
        float length = timing[0];
        boolean twoHanded = attrs.isTwoHanded();
        BMCNetwork.sendAttackAnimation(mob, at.animation(), false, twoHanded, length, upswing, upswing);
        if (at.swingSound() != null && at.swingSound().id() != null) {
            ResourceLocation id = ResourceLocation.tryParse(at.swingSound().id());
            SoundEvent sound = id == null ? null : BuiltInRegistries.SOUND_EVENT.get(id);
            if (sound != null) {
                float pitch = (heavy ? 0.85f : 1.1f);
                int hit = Math.round(length * upswing);
                ClayArena.later(Math.max(0, hit - 2), () -> mob.level().playSound(null, mob.getX(), mob.getY(), mob.getZ(), sound, SoundSource.HOSTILE, 0.5f, pitch));
            }
        }
        return true;
    }

    static boolean swing(Mob mob, ItemStack weapon, Duel.Dir dir, boolean heavy, boolean thrust, ArenaConfig cfg) {
        int[] timing = BetterCombat.timing(weapon, cfg);
        int windupTicks = timing[1];
        WeaponAttributes attrs = WeaponRegistry.getAttributes(weapon);
        boolean twoHanded = attrs != null && attrs.isTwoHanded();
        String anim = animation(twoHanded, dir, heavy, thrust, cfg);
        float upswing = 0.5f;
        WeaponAttributes.Attack match = null;
        if (attrs != null && attrs.attacks() != null) {
            for (WeaponAttributes.Attack a : attrs.attacks()) {
                if (a != null && anim.equals(a.animation())) match = a;
            }
            if (match == null && attrs.attacks().length > 0) match = attrs.attacks()[0];
        }
        if (match != null) upswing = (float) Mth.clamp(match.upswing(), 0.2, 0.9);
        float length = timing[0]; // player speed, 1:1
        BMCNetwork.sendAttackAnimation(mob, anim, false, twoHanded, length, upswing, upswing);
        // the weapon's own swing sound, played when the blade comes round
        if (match != null && match.swingSound() != null && match.swingSound().id() != null) {
            ResourceLocation id = ResourceLocation.tryParse(match.swingSound().id());
            SoundEvent sound = id == null ? null : BuiltInRegistries.SOUND_EVENT.get(id);
            if (sound != null) {
                float pitch = heavy ? 0.85f : 1.1f;
                ClayArena.later(Math.max(0, windupTicks - 2), () -> mob.level().playSound(null, mob.getX(), mob.getY(), mob.getZ(), sound, SoundSource.HOSTILE, 0.5f, pitch));
            }
        }
        return true;
    }

    /** Which Better Combat animation shows a blow from this side (seen by the defender). */
    static String animation(boolean twoHanded, Duel.Dir dir, boolean heavy, boolean thrust, ArenaConfig cfg) {
        String key = (twoHanded ? "two_handed" : "one_handed") + "." + dir.name() + (thrust && dir == Duel.Dir.TOP ? ".thrust" : "");
        String anim = cfg.betterCombatAnimations == null ? null : cfg.betterCombatAnimations.get(key);
        if (anim == null) anim = cfg.betterCombatAnimations == null ? null : cfg.betterCombatAnimations.get(key.replace(".thrust", ""));
        return anim == null ? "bettercombat:one_handed_slash_horizontal_right" : anim;
    }

    static void slash(ServerLevel level, Mob mob, ItemStack weapon, Duel.Dir dir, boolean heavy, boolean thrust, double reach, ArenaConfig cfg) {
        String kind = thrust && dir == Duel.Dir.TOP ? "stab" : (heavy ? "slash180" : "slash90");
        ParticleType<?> top = BuiltInRegistries.PARTICLE_TYPE.get(ResourceLocation.fromNamespaceAndPath("bettercombat", "top" + kind));
        ParticleType<?> bot = BuiltInRegistries.PARTICLE_TYPE.get(ResourceLocation.fromNamespaceAndPath("bettercombat", "bot" + kind));
        if (top == null || bot == null) return;
        double h = mob.getBbHeight();
        float yaw = mob.getYRot();
        float yawRad = yaw * Mth.DEG_TO_RAD;
        Vec3 fwd = new Vec3(-Mth.sin(yawRad), 0, Mth.cos(yawRad));
        // Better Combat (players): at eye height - 0.25, sized by the weapon range in blocks. Same here, at soldier size.
        Vec3 p = mob.position().add(0, h * cfg.slashHeight, 0).add(fwd.scale(h * cfg.slashForward));
        float side = dir == Duel.Dir.RIGHT ? -1f : 1f;
        float roll = switch (dir) {
            case LEFT -> cfg.slashRollLeft;
            case RIGHT -> cfg.slashRollRight;
            case TOP -> cfg.slashRollTop;
        };
        float scale = (float) (reach * cfg.slashScale);
        TrailAppearance look = TrailAppearance.DEFAULT;
        WeaponAttributes attrs = WeaponRegistry.getAttributes(weapon);
        if (attrs != null && attrs.trailAppearance() != null) {
            try {
                TrailAppearance t = attrs.trailAppearance().resolve(weapon);
                if (t != null && t.primary != null && t.secondary != null) look = t;
            } catch (RuntimeException ignored) { }
        }
        send(level, cast(bot), p, yaw, roll, side, scale, look.primary);
        send(level, cast(top), p, yaw, roll, side, scale, look.secondary);
    }

    @SuppressWarnings("unchecked")
    private static ParticleType<SlashParticleEffect> cast(ParticleType<?> t) { return (ParticleType<SlashParticleEffect>) t; }

    private static void send(ServerLevel level, ParticleType<SlashParticleEffect> type, Vec3 p, float yaw, float roll, float side, float scale, TrailAppearance.Part part) {
        if (part == null) return;
        // constructor order is (type, scale, pitch, yaw, localYaw, roll, light, color); 0.5 sent the scale as 0
        level.sendParticles(new SlashParticleEffect(type, scale, 0f, yaw, 0f, roll * side, part.glows(), part.color_rgba()), p.x, p.y, p.z, 1, 0, 0, 0, 0);
    }
}
