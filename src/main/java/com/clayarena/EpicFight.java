package com.clayarena;

import net.minecraft.world.entity.Mob;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModList;

import java.util.List;

/**
 * Optional link to Epic Fight (it replaces Better Combat, and a blow misses only when the weapon did not
 * touch). The soldiers swing with Epic Fight's movesets, and the blade is looked up in the very pose that is drawn, so
 * the duel can test it against the body. The arena still decides about blocks, parries, damage and knockback: Epic Fight's own damage
 * is off for soldiers. All its classes are touched only in {@link EpicFightImpl} and client/EpicFightDraw.
 */
public final class EpicFight {
    private static Boolean loaded;

    /** Test log of every blow ("/arena epic log"). */
    static boolean log;

    private EpicFight() {}

    /** Every weapon the arena knows with its Epic Fight combo, into a file next to the log. */
    static String weapons(Mob mob) {
        if (!installed()) return "Epic Fight is not installed";
        StringBuilder sb = new StringBuilder("scale " + mob.getScale() + ", collision box " + mob.getBbWidth() + " x " + mob.getBbHeight() + "\n");
        ItemStack held = mob.getMainHandItem();
        int n = 0;
        for (var item : net.minecraft.core.registries.BuiltInRegistries.ITEM) {
            ItemStack s = new ItemStack(item);
            if (Gear.kind(s) != Gear.Kind.WEAPON) continue;
            mob.setItemSlot(net.minecraft.world.entity.EquipmentSlot.MAINHAND, s);
            sb.append(net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(item)).append('\t').append(EpicFightImpl.about(s)).append('\t').append(BetterCombat.range(s));
            Moves all = moves(mob, s);
            List<Step> every = new java.util.ArrayList<>(all.combo());
            for (Step x : new Step[]{all.dash(), all.air(), all.finisher(), all.top()}) if (x != null) every.add(x);
            for (Step x : every) sb.append(String.format(java.util.Locale.ROOT, "\t%s %s hit@%d+%d len%d reach%.2f", x.name(), x.dir(), x.hitTick(), x.active(), x.length(), x.reach() / height(mob)));
            sb.append('\n');
            n++;
        }
        mob.setItemSlot(net.minecraft.world.entity.EquipmentSlot.MAINHAND, held);
        try {
            java.nio.file.Files.writeString(java.nio.file.Path.of("logs/epic-weapons.txt"), sb);
        } catch (java.io.IOException e) { return e.toString(); }
        return n + " weapons in logs/epic-weapons.txt";
    }

    /** One blow of a weapon's combo. Times in ticks from the start of the swing; reach in blocks from the soldier's middle. */
    public record Step(Object anim, String name, Duel.Dir dir, int hitTick, int active, int length, double reach, float from, float to, double travel) {}

    /** How far the body itself goes this tick in the move it is playing (blocks, world); null: no move, it may walk. */
    static Vec3 motion(Mob mob) { return on() ? EpicFightImpl.motion(mob) : null; }

    /** A weapon's whole set: the combo, one blow for a dash in, one from a jump, a finisher and a blow from above for combos without one (each may be null). */
    public record Moves(List<Step> combo, Step dash, Step air, Step finisher, Step top) {
        static final Moves NONE = new Moves(List.of(), null, null, null, null);
    }

    /** Things a soldier does besides swinging. */
    enum Act { STEP_LEFT, STEP_RIGHT, STEP_BACK, ROLL_BACK, HIT, HARD_HIT, THROWN, BLOCKED, PARRIED, PARRIES }

    /** The drawn body at one moment: which part is at this point (the blade's thickness added, in body heights), and how far the nearest one is. */
    interface Shape {
        Duel.Part part(Vec3 p, double edge);
        double gap(Vec3 p);
    }

    /** The weapon at one moment, in the world: from the hand to the tip. */
    public record Blade(Vec3 grip, Vec3 tip) {}

    public static boolean installed() {
        if (loaded == null) loaded = ModList.get().isLoaded("epicfight");
        return loaded;
    }

    /** Epic Fight drives the fights (config epicFight, and the mod is there). */
    public static boolean on() { return installed() && ClayArena.config().epicFight; }

    static void init(IEventBus modBus) {
        if (!installed()) return;
        EpicFightImpl.init(modBus);
        if (net.neoforged.fml.loading.FMLEnvironment.dist.isClient()) com.clayarena.client.EpicFightDraw.init();
        ClayArena.LOGGER.info("Clay Arena: Epic Fight found");
    }

    /** The weapon's moves; an empty combo: this one can't be swung with Epic Fight. */
    static Moves moves(Mob mob, ItemStack weapon) {
        if (!on()) return Moves.NONE;
        try {
            return EpicFightImpl.moves(mob, weapon);
        } catch (RuntimeException | LinkageError e) {
            ClayArena.LOGGER.warn("Clay Arena: no Epic Fight combo for {}", weapon, e);
            return Moves.NONE;
        }
    }

    /** A dodge, a hit taken, a parry: only the animation. */
    /** A clean hit: the part gives way in the direction of the blow for as long as the stun lasts, in the picture and in its hitbox. */
    static void struck(Mob mob, Duel.Part part, boolean hard, Vec3 push, int ticks, double strength) { if (on()) EpicFightImpl.struck(mob, part, hard, push, ticks, (float) strength); }

    /** Which part this blow would touch first if the soldier stood turned by so many degrees and stepped in as the move does; null = none. */
    static Duel.Part would(Mob mob, Mob foe, Step s, float turned, double edge) { return on() ? EpicFightImpl.would(mob, foe, s, turned, edge) : null; }

    /** How much of this swing would still touch the foe if it dodged this way now, the blade being out in so many ticks (0 = none of it). */
    static int touches(Mob mob, Mob foe, Step s, double edge, Act how, long lead) { return on() ? EpicFightImpl.touches(mob, foe, s, edge, how, lead) : 0; }

    static void act(Mob mob, Act a) { if (on()) EpicFightImpl.act(mob, a); }

    /** The blade has landed: it stops there, on both sides at the same moment of the swing. */
    static void hold(Mob mob, double at, int ticks) {
        if (!on() || at < 0 || ticks <= 0) return;
        EpicFightImpl.pose(mob, (float) at, ticks);
        GuardNet.pose(mob, (float) at, ticks);
    }

    /** The hand goes up for a spell. */
    static void casts(Mob mob, int ticks) { if (on()) GuardNet.pose(mob, -1, ticks); }

    /** A spell's touch: only the part gives way, whatever it is doing goes on. */
    static void nudge(Mob mob, Duel.Part part, Vec3 push, double strength) {
        if (!on()) return;
        float way = (float) Math.atan2(push.z, push.x);
        EpicFightImpl.flinch(mob, part.ordinal(), 8, way, (float) strength);
        GuardNet.flinch(mob, part.ordinal(), 8, way, (float) strength);
    }

    /** part: 0..1 through this tick. */
    static Shape body(Mob mob, double part) { return EpicFightImpl.body(mob, (float) part); }

    static void play(Mob mob, Step s) { EpicFightImpl.play(mob, s); }

    /** Raises the weapon to block for some ticks (0: lowers it). */
    static void guard(Mob mob, int ticks, int dir) { EpicFightImpl.guard(mob, ticks, dir); }

    /** Where the weapon is at this moment of the animation (seconds); empty between two blows of one animation. */
    static List<Blade> blades(Mob mob, Step s, double time) { return EpicFightImpl.blades(mob, s, (float) time); }

    /** The stretch of the swing (seconds) the soldier plays in this tick, which is what everybody sees; null: it plays something else. */
    static float[] playing(Mob mob, Step s) { return EpicFightImpl.playing(mob, s); }

    /** How tall the soldier is drawn, in blocks. */
    static double height(Mob mob) { return 2.0 * mob.getScale(); }

    static String trace(Mob mob) { return installed() ? EpicFightImpl.trace(mob) : "no Epic Fight"; }
}
