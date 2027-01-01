package com.clayarena;

import io.redspace.ironsspellbooks.api.item.ISpellbook;
import io.redspace.ironsspellbooks.api.magic.MagicData;
import io.redspace.ironsspellbooks.api.registry.SpellRegistry;
import io.redspace.ironsspellbooks.api.spells.AbstractSpell;
import io.redspace.ironsspellbooks.api.spells.CastSource;
import io.redspace.ironsspellbooks.api.spells.ISpellContainer;
import io.redspace.ironsspellbooks.api.spells.SpellData;
import io.redspace.ironsspellbooks.capabilities.magic.TargetEntityCastData;
import io.redspace.ironsspellbooks.damage.SpellDamageSource;
import net.minecraft.commands.arguments.EntityAnchorArgument;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.List;

/** Everything that touches Iron's Spells 'n Spellbooks. Only loaded when that mod is installed (see {@link Magic}). */
final class MagicImpl {
    private MagicImpl() {}

    static final String SCROLL = "irons_spellbooks:scroll";

    static boolean isScroll(ItemStack s) {
        return s.is(Gear.stack(SCROLL).getItem()) && ISpellContainer.isSpellContainer(s) && !ISpellContainer.get(s).isEmpty();
    }

    static boolean isBook(ItemStack s) { return s.getItem() instanceof ISpellbook; }

    static boolean isSpell(DamageSource src) { return src instanceof SpellDamageSource; }

    private static AbstractSpell spell(String id) {
        AbstractSpell s = SpellRegistry.getSpell(ResourceLocation.fromNamespaceAndPath("irons_spellbooks", id));
        return s == null || s == SpellRegistry.none() ? null : s;
    }

    /** Highest level (the mod only loads its spell settings once a player joins; until then its defaults). */
    private static int max(AbstractSpell s) { return Math.max(1, s.getMaxLevel() > 1 ? s.getMaxLevel() : s.getDefaultConfig().maxLevel); }

    /** A scroll of one of these spells; rarity 0-1 picks how high its level is. */
    static ItemStack scroll(List<String> ids, double rarity, java.util.Random r) {
        List<AbstractSpell> pool = new ArrayList<>();
        for (String id : ids) {
            AbstractSpell s = spell(id);
            if (s != null && s.isEnabled()) pool.add(s);
        }
        ItemStack st = Gear.stack(SCROLL);
        if (pool.isEmpty() || st.isEmpty()) return ItemStack.EMPTY;
        AbstractSpell s = pool.get(r.nextInt(pool.size()));
        int lv = (int) Math.max(1, Math.min(max(s), Math.round(max(s) * rarity)));
        ISpellContainer.set(st, ISpellContainer.createScrollContainer(s, lv, st));
        return st;
    }

    static ItemStack book(String id) {
        ItemStack st = Gear.stack(id);
        if (st.isEmpty() || !isBook(st)) return ItemStack.EMPTY;
        ISpellContainer.set(st, ISpellContainer.getOrCreate(st));
        return st;
    }

    /** Writes a scroll's spell (or every spell of another book) into a book. False if nothing went in (full, or already known). */
    static boolean write(ItemStack book, ItemStack from) {
        if (!ISpellContainer.isSpellContainer(from)) return false;
        var c = ISpellContainer.getOrCreate(book).mutableCopy();
        boolean any = false;
        for (var slot : ISpellContainer.get(from).getActiveSpells()) {
            SpellData d = slot.spellData();
            int at = c.getIndexForSpell(d.getSpell());
            if (at >= 0) {
                if (c.getSpellAtIndex(at).getLevel() >= d.getLevel() || !c.removeSpellAtIndex(at)) continue;
                any |= c.addSpellAtIndex(d.getSpell(), d.getLevel(), at, false);
            } else {
                any |= c.addSpell(d.getSpell(), d.getLevel(), false);
            }
        }
        if (any) ISpellContainer.set(book, c.toImmutable());
        return any;
    }

    static int count(ItemStack book) { return ISpellContainer.isSpellContainer(book) ? ISpellContainer.get(book).getActiveSpellCount() : 0; }

    /** A random spell of a scroll (its only one) or a book: {spell id, level, level as a share of its maximum}. Null if empty. */
    static Object[] pick(ItemStack s, java.util.Random r) {
        if (count(s) == 0) return null;
        var l = ISpellContainer.get(s).getActiveSpells();
        SpellData d = l.get(r.nextInt(l.size())).spellData();
        return new Object[]{d.getSpell().getSpellResource().getPath(), d.getLevel(), Math.min(1, d.getLevel() / (double) max(d.getSpell()))};
    }

    static double share(String id, int level) {
        AbstractSpell s = spell(id);
        return s == null ? 0 : Math.min(1, level / (double) max(s));
    }

    /** Casts for real: the spell's own projectiles, particles and sounds, aimed at the foe. */
    static boolean cast(ServerLevel level, Mob by, Mob at, net.minecraft.world.phys.Vec3 to, String id, int lv, boolean scroll) {
        AbstractSpell s = spell(id);
        if (s == null) return false;
        // these burst a fixed way in front of a player-sized caster, far behind a tiny foe: cast from as far away as they reach, unseen, and back in the same tick
        var home = by.position();
        double ahead = "shockwave".equals(id) ? (home.subtract(to).horizontalDistance() > 1 ? 0.25 : 0) : AHEAD.getOrDefault(id, 0.0);
        if (ahead > 0) {
            var way = to.subtract(home).multiply(1, 0, 1);
            var from = new net.minecraft.world.phys.Vec3(to.x, at.getY(), to.z).subtract(way.lengthSqr() < 1e-8 ? by.getForward().multiply(1, 0, 1).normalize().scale(ahead) : way.normalize().scale(ahead));
            var eye = from.add(0, by.getEyeHeight(), 0);
            if (io.redspace.ironsspellbooks.api.util.Utils.hasLineOfSight(level, eye, to.add(0, 0.05, 0), false)) by.setPos(from);
        }
        try {
            return cast(level, by, at, to, s, lv, scroll);
        } finally {
            by.setPos(home);
        }
    }

    /** Things that come up or down all over the place for player-sized bodies: this much closer together, round the foe. */
    private static final double CLOSER = 0.25;

    /** Fangs, tentacles and the arrows of a volley, whenever the spell makes them. */
    static void gather(net.minecraft.world.entity.Entity e, Mob at, net.minecraft.world.phys.Vec3 lead, String id) {
        var foe = at.position().add(cap(lead.scale(6)));
        if (e instanceof io.redspace.ironsspellbooks.entity.spells.firefly_swarm.FireflySwarmProjectile f) { // the mod's own look for a target can go past a body this small
            f.setPos(foe.x, foe.y + EpicFight.height(at) * 0.5, foe.z);
            f.setTarget((net.minecraft.world.entity.Entity) at);
            f.tickCount = 110; // it lives until 200: 90 ticks are enough here
            return;
        }
        if (e instanceof net.minecraft.world.entity.projectile.EvokerFangs || e.getClass().getSimpleName().equals("VoidTentacle")) {
            var off = e.position().subtract(at.position()).multiply(1, 0, 1).scale(CLOSER);
            if (off.length() < 6 * CLOSER) e.setPos(foe.x + off.x, e.getY(), foe.z + off.z);
        } else if (id.equals("arrow_volley") && e.getClass().getSimpleName().equals("SmallMagicArrow")) {
            double h = EpicFight.height(at);
            var r = e.level().random;
            var to = foe.add((r.nextDouble() - 0.5) * h * 0.8, h * (0.3 + r.nextDouble() * 0.5), (r.nextDouble() - 0.5) * h * 0.8);
            var from = to.add(e.position().subtract(at.position()).normalize().scale(h * 5));
            fly(e, from, to, 7);
        }
    }

    private static net.minecraft.world.phys.Vec3 cap(net.minecraft.world.phys.Vec3 v) { return v.length() > 0.3 ? v.normalize().scale(0.3) : v; }

    private static void fly(net.minecraft.world.entity.Entity e, net.minecraft.world.phys.Vec3 start, net.minecraft.world.phys.Vec3 to, int ticks) {
        var v = to.subtract(start).scale(1.0 / Math.max(1, ticks));
        if (v.lengthSqr() < 1e-6) return;
        e.setPos(start.x, start.y - e.getBbHeight() / 2, start.z);
        e.setDeltaMovement(v);
        e.setNoGravity(true); // slow as it is now, it would drop into the ground
        e.setYRot((float) Math.toDegrees(Math.atan2(v.x, v.z)));
        e.setXRot((float) Math.toDegrees(Math.atan2(v.y, v.horizontalDistance())));
        e.setOldPosAndRot();
    }

    private static final java.util.Map<String, Double> AHEAD = java.util.Map.of("raise_hell", 1.7, "divine_smite", 1.7, "flaming_strike", 1.9, "fang_strike", 1.5);

    /** Spells that do all they do at once, right at the foe. */
    static boolean instant(String id) { return AHEAD.containsKey(id) && !id.equals("fang_strike") || id.equals("shockwave") || id.equals("lightning_bolt"); }

    /** A spell of the mod that flies (not its areas on the ground). */
    static boolean missile(net.minecraft.world.entity.Entity e) {
        return e instanceof net.minecraft.world.entity.projectile.Projectile && e.getClass().getName().startsWith("io.redspace.ironsspellbooks.entity.spells.")
                && e instanceof io.redspace.ironsspellbooks.entity.spells.AbstractMagicProjectile;
    }

    /** A lightning strike of a thunderstorm: it marks the ground first and comes down a second later. */
    static boolean strike(net.minecraft.world.entity.Entity e) { return e instanceof io.redspace.ironsspellbooks.entity.spells.LightningStrike; }

    static boolean swirl(net.minecraft.world.entity.Entity e) { return e instanceof io.redspace.ironsspellbooks.entity.spells.FangSwirlEntity; }

    /** The storm over this soldier is over. */
    static void calm(Mob by) { by.removeEffect(io.redspace.ironsspellbooks.registries.MobEffectRegistry.THUNDERSTORM); }

    /** The body as it is drawn (the collision box only covers its lower half). */
    static net.minecraft.world.phys.AABB body(Mob m) {
        double h = EpicFight.height(m), w = Math.max(m.getBbWidth() / 2, h * 0.18);
        return new net.minecraft.world.phys.AABB(m.getX() - w, m.getY(), m.getZ() - w, m.getX() + w, m.getY() + h, m.getZ() + w);
    }

    /** Puts what the spell just made where it belongs, before anybody sees it: missiles leave the hand, or close in from around the foe, and fly straight at it (no homing). */
    static void place(net.minecraft.world.entity.Entity e, Mob by, Mob at, net.minecraft.world.phys.Vec3 to, net.minecraft.world.phys.Vec3 lead, String id, ArenaConfig cfg) {
        if (e instanceof net.minecraft.world.entity.LightningBolt) {
            e.setPos(to.x, at.getY(), to.z);
            return;
        }
        if (!missile(e) || e.getDeltaMovement().lengthSqr() < 1e-6 && !id.equals("wither_skull")) return;
        double h = EpicFight.height(by);
        var start = by.position().add(0, h * 0.62, 0);
        var way = to.subtract(start);
        int ticks;
        if (id.equals("acupuncture") || id.equals("chain_creeper")) { // a ring round the foe
            var out = e.position().subtract(at.position()).multiply(1, 0, 1);
            out = out.lengthSqr() < 1e-8 ? new net.minecraft.world.phys.Vec3(1, 0, 0) : out.normalize();
            start = to.add(out.scale(h * 2.2)).add(0, h * (id.equals("chain_creeper") ? 2 : 0.2 + e.level().random.nextDouble()), 0);
            ticks = 8;
        } else {
            if (way.lengthSqr() > 1e-8) start = start.add(way.normalize().scale(Math.min(way.length() / 2, h * 0.35)));
            ticks = (int) Math.round(Math.max(cfg.spellFlightMin, Math.min(cfg.spellFlightMax, cfg.spellFlightMin - 1 + to.distanceTo(start) / Math.max(0.05, cfg.spellFlightSpeed))));
        }
        fly(e, start, to.add(cap(lead.scale(Math.min(3, ticks)))), ticks);
    }

    /** Where this missile touches the body on its way through this tick; null = it doesn't. */
    static net.minecraft.world.phys.Vec3 contact(net.minecraft.world.entity.Entity e, net.minecraft.world.phys.AABB body, ArenaConfig cfg) {
        var at = e.getBoundingBox().getCenter();
        var to = at.add(e.getDeltaMovement());
        var box = body.inflate(e.getBbWidth() / 2 * 0.5 + cfg.magicTouch * Soldiers.small());
        var in = box.contains(at) ? java.util.Optional.of(at) : box.clip(at, to);
        if (in.isEmpty()) return null;
        var p = in.get(); // onto the body itself
        return new net.minecraft.world.phys.Vec3(Math.max(body.minX, Math.min(body.maxX, p.x)), Math.max(body.minY, Math.min(body.maxY, p.y)), Math.max(body.minZ, Math.min(body.maxZ, p.z)));
    }

    private static boolean cast(ServerLevel level, Mob by, Mob at, net.minecraft.world.phys.Vec3 to, AbstractSpell s, int lv, boolean scroll) {
        // what flies is put in place by itself (place); beams look for the collision box, only half as high as the body
        by.lookAt(EntityAnchorArgument.Anchor.EYES, new net.minecraft.world.phys.Vec3(to.x, Math.min(to.y, at.getY() + at.getBbHeight() * 0.85), to.z));
        by.setYHeadRot(by.getYRot());
        by.setYBodyRot(by.getYRot());
        MagicData data = MagicData.getPlayerMagicData(by);
        data.resetAdditionalCastData();
        if (!s.checkPreCastConditions(level, lv, by, data)) data.setAdditionalCastData(new TargetEntityCastData(at)); // a targeted spell that missed its look-at test
        s.playSound(s.getCastFinishSound(), by);
        s.onCast(level, lv, by, scroll ? CastSource.SCROLL : CastSource.SPELLBOOK, data);
        s.onServerCastComplete(level, lv, by, data, false);
        by.swing(InteractionHand.OFF_HAND, true);
        return true;
    }

    /** The fight is won: every spell still out there stops at once (its entities, and the soldiers' projectiles). */
    static int clear(ServerLevel level, net.minecraft.world.phys.AABB box) {
        int n = 0;
        for (var e : level.getEntities((net.minecraft.world.entity.Entity) null, box, x -> {
            String c = x.getClass().getName();
            if (c.startsWith("io.redspace.ironsspellbooks.entity.spells.") || c.startsWith("io.redspace.ironsspellbooks.entity.VisualFallingBlock")) return true;
            return x instanceof net.minecraft.world.entity.projectile.Projectile p && p.getOwner() instanceof Mob
                    && !(p.getOwner() instanceof net.minecraft.world.entity.player.Player);
        })) {
            e.discard();
            n++;
        }
        return n;
    }

    /** What this spell leaves on the shield. */
    static int mark(String id) {
        AbstractSpell s = spell(id);
        var home = s == null ? null : s.getDefaultConfig().schoolResource; // not getSchoolType: that is only right once a player has joined
        String school = home == null ? "" : home.getPath();
        return school.equals("fire") ? GodWand.MARK_FIRE : school.equals("ice") ? GodWand.MARK_FROST : id.contains("water") || school.equals("water") || school.equals("aqua") ? GodWand.MARK_WATER : GodWand.MARK_SPARK;
    }

    /** Where a missile of this soldier has just reached the shield and which way it flies, null = none; each one counts once. */
    static net.minecraft.world.phys.Vec3[] reaches(ServerLevel level, Mob by, net.minecraft.world.phys.Vec3 mid, double wall, java.util.Set<Integer> seen) {
        for (var p : level.getEntitiesOfClass(net.minecraft.world.entity.projectile.Projectile.class,
                new net.minecraft.world.phys.AABB(mid.x - wall - 6, mid.y - 4, mid.z - wall - 6, mid.x + wall + 6, mid.y + 24, mid.z + wall + 6), x -> x.getOwner() == by))
            if (p.position().add(p.getDeltaMovement()).subtract(mid).horizontalDistance() >= wall && seen.add(p.getId())) return new net.minecraft.world.phys.Vec3[]{p.position(), p.getDeltaMovement()};
        return null;
    }

    /** Spells that are a straight line from the caster, those around the caster, and those that fly. */
    private static final java.util.Set<String> BEAMS = java.util.Set.of("eldritch_blast", "ray_of_frost"),
            AROUND = java.util.Set.of("shockwave", "flaming_strike", "divine_smite"),
            FLYING = java.util.Set.of("blood_slash", "wither_skull", "magic_arrow", "magic_missile", "lob_creeper", "chain_creeper", "firebolt", "guiding_bolt",
                    "icicle", "lightning_lance", "poison_arrow", "acupuncture", "fireball");

    static boolean flies(String id) { return FLYING.contains(id); }

    static boolean known(String id) { return spell(id) != null; }

    /** The spells of this caster that are in the air now. */
    static List<net.minecraft.world.entity.projectile.Projectile> missiles(ServerLevel level, Mob by) {
        return level.getEntitiesOfClass(net.minecraft.world.entity.projectile.Projectile.class, by.getBoundingBox().inflate(20, 8, 20),
                x -> x.getOwner() == by && !(x instanceof io.redspace.ironsspellbooks.entity.spells.ChainLightning));
    }

    /** Does this part of a spell really touch the body? Sizes as drawn (spellScale). A blast or area that was dodged only counts well inside it. */
    static boolean touches(net.minecraft.world.entity.Entity e, Mob by, net.minecraft.world.phys.AABB body, net.minecraft.world.phys.Vec3 aim, String id, boolean dodged, ArenaConfig cfg) {
        double small = Soldiers.small(), k = cfg.spellScale * small, touch = cfg.magicTouch * small, ground = cfg.magicGroundTouch * small;
        if (e == null || e == by) {
            if (BEAMS.contains(id)) {
                var from = by.getEyePosition();
                return passes(body.inflate(touch), from, from.add(aim.subtract(from).normalize().scale(40)));
            }
            return !dodged && (away(body, aim) <= 1.5 * k || AROUND.contains(id) && away(body, by.position()) <= 5 * k);
        }
        if (e instanceof io.redspace.ironsspellbooks.entity.spells.ChainLightning) return !dodged;
        var box = e.getBoundingBox();
        if (e instanceof io.redspace.ironsspellbooks.entity.spells.AoeEntity a) {
            double r = Math.max(ground, Math.max(a.getRadius(), e.getBbWidth() / 2) * k) * (dodged ? 0.5 : 1);
            var p = e.position();
            return away(body, new net.minecraft.world.phys.Vec3(p.x, Math.max(body.minY, Math.min(body.maxY, p.y)), p.z)) <= r && body.minY <= p.y + 2 && body.maxY >= p.y - 1;
        }
        if (e instanceof net.minecraft.world.entity.projectile.Projectile) {
            var at = box.getCenter();
            var v = e.getDeltaMovement();
            double own = missile(e) ? 1 : k; // the mod's missiles are as small as they look already
            if (passes(body.inflate(box.getXsize() / 2 * own + touch, box.getYsize() / 2 * own + touch, box.getZsize() / 2 * own + touch), at, at.add(v))) return true;
            double blast = e instanceof net.minecraft.world.entity.projectile.FireworkRocketEntity ? 2
                    : e instanceof io.redspace.ironsspellbooks.entity.spells.AbstractMagicProjectile m ? m.getExplosionRadius() : 0;
            return !dodged && blast > 0 && away(body, at) <= blast * k;
        }
        var p = e.position();
        double w = e.getBbWidth() / 2 * k + ground;
        return body.intersects(p.x - w, p.y - ground, p.z - w, p.x + w, p.y + e.getBbHeight() * k + ground, p.z + w);
    }

    private static boolean passes(net.minecraft.world.phys.AABB box, net.minecraft.world.phys.Vec3 a, net.minecraft.world.phys.Vec3 b) {
        return box.contains(a) || box.contains(b) || box.clip(a, b).isPresent();
    }

    private static double away(net.minecraft.world.phys.AABB box, net.minecraft.world.phys.Vec3 p) { return Math.sqrt(box.distanceToSqr(p)); }
}