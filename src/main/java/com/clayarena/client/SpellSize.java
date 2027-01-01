package com.clayarena.client;

import com.clayarena.ArenaConfig;
import com.clayarena.ClayArena;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LightningBolt;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;

/**
 * Iron's Spellbooks draws for player-sized fights; next to tiny soldiers its spells hid everything.
 * Only the look shrinks (arena config spellScale / lightningScale): what a spell hits stays the same.
 */
public final class SpellSize {
    private SpellSize() {}

    private static final String MOD = "io.redspace.ironsspellbooks.";
    /** Beams keep their length, or they would stop short of the target: SpellBeamMixin makes them thinner instead. */
    private static final List<String> BEAMS = List.of("RayOfFrostVisualEntity", "EldritchBlastVisualEntity", "SunbeamEntity");

    private static final List<String> PIECES = List.of("VoidTentacle", "VisualFallingBlockEntity");

    /** What a loose spell particle belongs to: spells in the air, and the soldiers fighting. */
    private static volatile Vec3[] anchors = new Vec3[0];

    public static float spells() {
        ArenaConfig cfg = ClayArena.config();
        return cfg == null ? 0.4f : (float) (Math.max(0.05, Math.min(1, cfg.spellScale)) * com.clayarena.Soldiers.small());
    }

    public static float pieces() {
        ArenaConfig cfg = ClayArena.config();
        return cfg == null ? 0.12f : (float) (Math.max(0.05, Math.min(1, cfg.spellPieceScale)) * com.clayarena.Soldiers.small());
    }

    /** How big this entity is drawn (1 = as it is). */
    public static float of(Entity e) {
        if (e instanceof LightningBolt) {
            ArenaConfig cfg = ClayArena.config();
            return cfg == null ? 0.4f : (float) (Math.max(0.05, Math.min(1, cfg.lightningScale)) * com.clayarena.Soldiers.small());
        }
        if (!isSpell(e) || BEAMS.contains(e.getClass().getSimpleName())) return 1;
        if (e instanceof net.minecraft.world.entity.projectile.EvokerFangs) return Math.min(1, pieces() * 1.8f); // small to begin with
        return PIECES.contains(e.getClass().getSimpleName()) ? pieces() : spells();
    }

    /** The point it shrinks towards, above its feet: things that fly shrink around their middle, the rest stay on the floor. */
    public static double pivot(Entity e) {
        if (!(e instanceof net.minecraft.world.entity.projectile.Projectile)) return 0;
        for (Class<?> c = e.getClass(); c != null; c = c.getSuperclass()) if (c.getSimpleName().equals("AoeEntity")) return 0;
        return e.getBbHeight() * 0.5;
    }

    private static boolean isSpell(Entity e) {
        // the mod's fangs and skulls reach the client as the vanilla ones
        if (e instanceof net.minecraft.world.entity.projectile.EvokerFangs || e instanceof net.minecraft.world.entity.projectile.WitherSkull) return true;
        String n = e.getClass().getName();
        return n.startsWith(MOD + "entity.spells.") || n.startsWith(MOD + "entity.VisualFallingBlock");
    }

    /** Ground thrown up by a spell: gone before it is seen where the floor stays whole (ArenaConfig.wholeFloor). */
    public static void wholeFloor(net.minecraft.client.particle.Particle p) {
        ArenaConfig cfg = ClayArena.config();
        Vec3 at = p.getBoundingBox().getCenter();
        if (cfg != null && cfg.wholeFloor(at.x, at.y, at.z)) p.remove();
    }

    public static boolean isSpellParticle(Object p) { return p.getClass().getName().startsWith(MOD); }

    /** The ring the fighters stand in: its middle (at their feet) and its radius. Null = nobody fights. */
    private record Ring(Vec3 mid, double r) {}

    private static volatile Ring ring;

    static void tick(ClientLevel level) {
        List<Vec3> l = new ArrayList<>(), feet = new ArrayList<>();
        for (Entity e : level.entitiesForRendering()) if (AuraFx.fighter(e.getId())) feet.add(e.position());
        if (feet.isEmpty()) ring = null;
        else if (ring == null) {
            // fixed for the whole fight: a ring that followed the fighters dragged every spell along with
            // them, and the spells snapped back into the world when it moved on
            Vec3 mid = Vec3.ZERO;
            for (Vec3 f : feet) mid = mid.add(f.scale(1.0 / feet.size()));
            double r = 0;
            for (Vec3 f : feet) r = Math.max(r, f.distanceTo(mid));
            ring = new Ring(mid, Math.max(3.0, r + 1.5)); // with room for the fighters to move about in
        }
        for (Entity e : level.entitiesForRendering())
            if (isSpell(e) || AuraFx.fighter(e.getId())) l.add(e.position().add(0, isSpell(e) ? pivot(e) : e.getBbHeight() * 0.5, 0));
        anchors = l.toArray(new Vec3[0]);
    }

    /**
     * How far a spell is drawn from where it is. Tentacles, fangs and falling arrows spread over many blocks: outside the
     * ring of the fighters that spread shrinks like the spells do, inside it everything is where it really is.
     */
    public static Vec3 shift(Vec3 at) {
        Ring g = ring;
        if (g == null) return Vec3.ZERO;
        Vec3 out = at.subtract(g.mid);
        double d = out.length();
        return d <= g.r || d > 24 ? Vec3.ZERO : out.scale((g.r - d) * (1 - spells()) / d);
    }

    public static boolean shrinks(Entity e) { return isSpell(e); }

    /** Where a spell's particle goes instead: closer to what it came from. */
    public static Vec3 pull(double x, double y, double z) {
        Vec3 best = null;
        double d = 6 * 6;
        for (Vec3 a : anchors) {
            double k = a.distanceToSqr(x, y, z);
            if (k < d) {
                d = k;
                best = a;
            }
        }
        Vec3 p = new Vec3(x, y, z), to = p;
        if (best != null) to = best.lerp(p, spells());
        return to.add(shift(to));
    }
}
