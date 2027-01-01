package com.clayarena;

import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Random;

/**
 * Magic, with the real spells of Iron's Spells 'n Spellbooks:
 *  - a scroll without a spell book is cast once every fight; it stays until the soldier dies, and then the winner can take it
 *  - a soldier with a spell book writes its scrolls into the book and keeps casting a random spell from it
 *  - which gift holds the book is for the viewers to find out
 * The spells look and fly as in the mod; the damage goes through the arena's own health, with a budget per cast.
 */
public final class Magic {
    private static final boolean PRESENT = net.neoforged.fml.ModList.get().isLoaded("irons_spellbooks");
    static final int MAX_SCROLLS = 20;

    private final Match m;
    private final Random random = new Random();
    private final List<Cast> casts = new ArrayList<>();
    private Duel seen;

    /** One spell in the air: how much arena damage it may still do. */
    private static final class Cast {
        final Duel.Fighter by, at;
        final String name;
        final double budget;
        final long until;
        double dealt, raw;
        int hits;
        long lastHit = -100;
        /** What it leaves on the shield, and how many of its missiles have. */
        int kind, out;
        /** Whoever has met it already: one block or parry each. */
        final java.util.Set<Duel.Fighter> met = new java.util.HashSet<>();
        /** Whoever had its chance to dodge it, whoever did, and whoever's barrier has pushed already. */
        final java.util.Set<Duel.Fighter> looked = new java.util.HashSet<>(), dodged = new java.util.HashSet<>(), pushed = new java.util.HashSet<>();
        /** Whoever has felt it: only the first touch interrupts. */
        final java.util.Set<Duel.Fighter> felt = new java.util.HashSet<>();
        String id = "";
        Vec3 aim = Vec3.ZERO;
        int missed;

        Cast(Duel.Fighter by, Duel.Fighter at, String name, double budget, long until) {
            this.by = by;
            this.at = at;
            this.name = name;
            this.budget = budget;
            this.until = until;
        }
    }

    /** A spell about to leave: the caster's hand is up, and the other one may dodge. */
    private static final class Windup {
        Duel.Fighter by, foe;
        String id;
        int lv;
        double budget;
        boolean scroll, looked, dodged;
        long at, giveUp;
        Vec3 aim;
    }

    /** The small barrier of the books on somebody's armor. */
    private static final class Ward {
        double left;
        int level;
        long back;
        boolean broken;
    }

    private final List<Windup> windups = new ArrayList<>();
    private final java.util.Map<Duel.Fighter, Ward> wards = new java.util.IdentityHashMap<>();
    /** The test button: whoever the next spell goes for dodges it. */
    boolean dodgeNext;

    Magic(Match m) { this.m = m; }

    public static boolean present() { return PRESENT; }

    static String pretty(String id) {
        StringBuilder b = new StringBuilder();
        for (String w : id.split("_")) b.append(b.length() == 0 ? "" : " ").append(w.substring(0, 1).toUpperCase(Locale.ROOT)).append(w.substring(1));
        return b.toString();
    }

    static String nameOf(ItemStack scroll) {
        Object[] p = MagicImpl.pick(scroll, new Random(0));
        return p == null ? "scroll" : pretty((String) p[0]);
    }

    /** The magic in a gift: scrolls (by name or price) and, for one of them, the spell book. */
    void gift(Viewers.Viewer v, String gift, int coins, int count) {
        ArenaConfig cfg = m.config();
        if (!PRESENT || !cfg.magic) return;
        String g = gift.toLowerCase(Locale.ROOT);
        int n = Math.max(1, Math.min(count, 10));
        if (cfg.bookGift != null && !cfg.bookGift.isBlank() && g.contains(cfg.bookGift.toLowerCase(Locale.ROOT))) {
            take(v, MagicImpl.book(cfg.bookItem));
            n--;
        }
        int scrolls = coins >= 5000 ? 5 : coins >= 1000 ? 3 : coins >= cfg.scrollFromCoins ? 1 : 0;
        for (String w : cfg.scrollGifts) {
            if (w == null || w.isBlank() || !g.contains(w.toLowerCase(Locale.ROOT))) continue;
            scrolls = Math.max(1, scrolls) + (coins >= cfg.scrollFromCoins ? 1 : 0);
            break;
        }
        double rarity = coins >= 1000 ? 1 : coins >= 500 ? 0.7 : coins >= 99 ? 0.5 : 0.2;
        for (int i = 0; i < Math.min(MAX_SCROLLS, scrolls * n); i++) take(v, MagicImpl.scroll(cfg.magicSpells, rarity, random));
    }

    /** A scroll or book handed to a viewer's soldier (gift, barrel or picked up). False if the item isn't magic. */
    boolean take(Viewers.Viewer v, ItemStack s) {
        if (!PRESENT || s.isEmpty()) return false;
        if (MagicImpl.isBook(s)) {
            if (v.book.isEmpty()) {
                v.book = s.copyWithCount(1);
                List<ItemStack> left = new ArrayList<>();
                for (ItemStack sc : v.scrolls) if (!MagicImpl.write(v.book, sc)) left.add(sc);
                v.scrolls.clear();
                v.scrolls.addAll(left);
                v.scrollsUsed = Math.min(v.scrollsUsed, left.size());
                m.feed.add(v.name + " found a SPELL BOOK! Scrolls now go in it for good (" + MagicImpl.count(v.book) + " spells)", Feed.GOLD);
                ClayArena.LOGGER.info("Clay Arena magic: {} got a spell book ({} spells)", v.name, MagicImpl.count(v.book));
                m.regear(v);
            } else {
                if (MagicImpl.write(v.book, s)) m.regear(v);
                v.keep(s); // its spells are copied, the book itself stays theirs
                ClayArena.LOGGER.info("Clay Arena magic: {} has a spell book already ({} spells now), the other one goes in the bag", v.name, MagicImpl.count(v.book));
            }
            return true;
        }
        if (!MagicImpl.isScroll(s)) return false;
        for (int i = 0; i < s.getCount(); i++) {
            ItemStack one = s.copyWithCount(1);
            if (!v.book.isEmpty() && MagicImpl.write(v.book, one)) {
                ClayArena.LOGGER.info("Clay Arena magic: {} writes the scroll {} into their spell book", v.name, nameOf(one));
                m.feed.add(v.name + " writes " + nameOf(one) + " into their spell book (" + MagicImpl.count(v.book) + " spells)", Feed.GOLD);
                m.regear(v);
            } else if (v.scrolls.size() < MAX_SCROLLS) {
                v.scrolls.add(one);
                ClayArena.LOGGER.info("Clay Arena magic: {} gets the scroll {} ({} ready)", v.name, nameOf(one), v.scrolls.size());
                m.feed.add(v.name + " gets a scroll: " + nameOf(one) + (v.book.isEmpty() ? " (once every fight, no spell book)" : " (once every fight)"), Feed.GOLD);
            } else {
                v.keep(one);
                ClayArena.LOGGER.info("Clay Arena magic: {} puts the scroll {} in the bag ({} stacks)", v.name, nameOf(one), v.bag.size());
            }
        }
        return true;
    }

    /** What falls with a soldier: its book (spells still in it) and the scrolls it never used. */
    List<ItemStack> drop(Viewers.Viewer v) {
        List<ItemStack> out = new ArrayList<>(v.scrolls);
        if (!v.book.isEmpty()) out.add(v.book);
        v.scrolls.clear();
        v.scrollsUsed = 0;
        v.book = ItemStack.EMPTY;
        return out;
    }

    private Duel cleared;
    /** Missiles that have reached the shield: each leaves one mark. */
    private final java.util.Set<Integer> flown = new java.util.HashSet<>();

    void tick(long now) {
        if (!PRESENT) return;
        rest();
        Duel d = m.duel;
        if (d != null && d.winner >= 0 && cleared != d) {
            // a win: every spell stops on the spot, no more damage or flashes over the winner's moment
            cleared = d;
            net.minecraft.world.phys.AABB box = null;
            for (Duel.Fighter x : d.f) {
                net.minecraft.world.phys.AABB b = x.mob.getBoundingBox().inflate(20, 12, 20);
                box = box == null ? b : box.minmax(b);
            }
            if (box != null) {
                int n = MagicImpl.clear(m.level(), box);
                if (n > 0) ClayArena.LOGGER.info("Clay Arena magic: the fight is won, {} spell effects stopped", n);
            }
        }
        if (d == null || m.phase != Match.Phase.FIGHT || d.winner >= 0) {
            casts.clear();
            windups.clear();
            return;
        }
        ArenaConfig cfg = m.config();
        if (seen != d) { // the bell: scrolls soon, books a little later
            seen = d;
            flown.clear();
            marks.clear();
            paths.clear();
            casts.clear();
            windups.clear();
            wards.clear();
            for (Duel.Fighter x : d.f) x.viewer.nextCast = now + 20 + random.nextInt(40);
        }
        for (int i = 0; i < d.f.length; i++) {
            Duel.Fighter x = d.f[i];
            Viewers.Viewer v = x.viewer;
            if (x.casting) continue; // a God Wand spell takes its time: scrolls meanwhile would win the fight before it lands
            if (x.down || now < v.nextCast || x.state == Duel.State.STAGGER || x.state == Duel.State.STUN) continue;
            if (!d.hasFoe(i)) continue; // the king between two waves: nobody to cast at
            // cast at a good moment (spacing thread): out of the foe's reach or with the foe stuck; waits up to casterHoldTicks for one
            if (!d.castMoment(i) && now < v.nextCast + cfg.casterHoldTicks) continue;
            if (v.scrollsUsed < v.scrolls.size()) {
                Object[] p = MagicImpl.pick(v.scrolls.get(v.scrollsUsed++), random);
                v.nextCast = now + Math.round(cfg.scrollCastSeconds * 20);
                if (p != null) cast(i, (String) p[0], (int) p[1], cfg.scrollDamageMin + (cfg.scrollDamageMax - cfg.scrollDamageMin) * (double) p[2], true, now);
            } else if (!v.book.isEmpty()) {
                Object[] p = MagicImpl.pick(v.book, random);
                v.nextCast = now + Math.round(cfg.bookCastSeconds * (0.8 + random.nextDouble() * 0.4) * 20);
                if (p != null) cast(i, (String) p[0], (int) p[1], cfg.bookDamageMin + (cfg.bookDamageMax - cfg.bookDamageMin) * (double) p[2], false, now);
            }
            if (m.duel != d || d.winner >= 0) return;
        }
        follow(d);
        fly(d);
        release(d, now);
        if (m.duel != d || d.winner >= 0) return;
        look(d, now);
        mend(now);
        if (d.center != null && cfg.godShield) for (Cast c : casts) { // what misses flies into the shield
            if (c.out >= 4) continue;
            Vec3[] at = MagicImpl.reaches(m.level(), c.by.mob, d.center, GodWand.wall(d) - 0.4, flown);
            if (at == null) continue;
            c.out++;
            double hard = 0.25 + Math.min(0.35, c.budget / 100);
            GodWand.shield(m.level(), d, at[0], hard, 0.8);
            GodWand.mark(m.level(), d, at[0], c.kind, hard + 0.1, at[1]);
        }
        for (Cast c : new ArrayList<>(casts)) {
            if (c.dealt < c.budget - 1e-6 && now < c.until) continue;
            casts.remove(c);
            if (c.id.equals("thunderstorm")) MagicImpl.calm(c.by.mob); // no strikes that do nothing any more
            ClayArena.LOGGER.info("Clay Arena magic: {} by {}: {} hits, raw {}, {} of {} damage, {} times it did not touch, {} dodged", c.name, c.by.viewer.name, c.hits,
                    Math.round(c.raw * 10) / 10.0, Math.round(c.dealt * 10) / 10.0, Math.round(c.budget), c.missed, c.dodged.size());
        }
    }

    private static int index(Duel d, Duel.Fighter x) {
        for (int i = 0; i < d.f.length; i++) if (d.f[i] == x) return i;
        return -1;
    }

    /** The hand goes up; the spell leaves magicWindupTicks later. */
    private boolean cast(int side, String id, int lv, double budget, boolean scroll, long now) {
        if (!MagicImpl.known(id)) return false;
        Duel d = m.duel;
        Windup w = new Windup();
        w.by = d.f[side];
        w.foe = d.f[d.foeOf(side)];
        w.id = id;
        w.lv = lv;
        w.budget = budget;
        w.scroll = scroll;
        w.at = now + Math.max(0, m.config().magicWindupTicks);
        w.giveUp = w.at + 100;
        w.aim = middle(w.foe);
        windups.add(w);
        FxNet.surge(w.by.mob, 3, 10, 1);
        EpicFight.casts(w.by.mob, (int) (w.at - now) + 8);
        Vec3 p = w.by.mob.getEyePosition();
        m.level().sendParticles(ParticleTypes.ENCHANT, p.x, p.y, p.z, 12, 0.1, 0.1, 0.1, 0.3);
        return true;
    }

    private void release(Duel d, long now) {
        ArenaConfig cfg = m.config();
        for (Windup w : new ArrayList<>(windups)) {
            if (w.by.down || now > w.giveUp) {
                windups.remove(w);
                continue;
            }
            if (w.foe.down || !d.foes(w.by, w.foe)) { // fell meanwhile: the next one
                int s = index(d, w.by);
                if (s < 0 || !d.hasFoe(s)) continue;
                w.foe = d.f[d.foeOf(s)];
                w.dodged = false;
            }
            if (!w.dodged) w.aim = middle(w.foe); // it follows the foe until that one dodges
            if (!w.looked && now >= w.at - 3 && (!MagicImpl.flies(w.id) || w.by.mob.distanceTo(w.foe.mob) < 3)) { // from far away it dodges the missile itself
                w.looked = true;
                w.dodged = dodge(w.foe, now, pretty(w.id));
            }
            if (now < w.at) continue;
            windups.remove(w);
            Cast c = new Cast(w.by, w.foe, pretty(w.id), w.budget, now + (w.id.equals("thunderstorm") ? 150 : 90));
            c.kind = MagicImpl.mark(w.id);
            c.id = w.id;
            c.aim = w.aim;
            if (w.looked) c.looked.add(w.foe);
            if (w.dodged) c.dodged.add(w.foe);
            casts.add(c); // before the cast: some spells hit on the spot
            Vec3[] path = paths.get(w.foe);
            lead = w.dodged || path == null ? Vec3.ZERO : path[1];
            this.now = c;
            try {
                if (!MagicImpl.cast((ServerLevel) w.by.mob.level(), w.by.mob, w.foe.mob, w.aim, w.id, w.lv, w.scroll)) {
                    casts.remove(c);
                    continue;
                }
            } catch (RuntimeException | LinkageError ex) {
                ClayArena.LOGGER.warn("Clay Arena magic: {} failed: {}", w.id, ex.toString());
            } finally {
                this.now = null;
            }
            // it bursts right at the foe, for everybody to see: then it also does (the mod's own look at who is in it misses bodies this small)
            int at = index(d, w.foe);
            if (at >= 0 && m.duel == d && d.winner < 0 && MagicImpl.instant(w.id) && c.hits == 0 && !w.dodged && !w.foe.down && w.foe.state != Duel.State.DODGE) {
                c.hits++;
                c.lastHit = now;
                double dmg = c.budget * 0.8;
                c.dealt += dmg;
                dmg = warded(w.foe, c, guard(d, at, c, dmg, true), null, now);
                if (dmg > 0) land(d, at, c, dmg, middle(w.foe), w.foe.mob.position().subtract(w.by.mob.position()));
            }
            m.feed.add(w.by.viewer.name + (w.scroll ? " uses a scroll: " : " casts ") + c.name + " " + w.lv + "!", w.by.team == 0 ? Feed.RED : Feed.BLUE);
            if (m.duel != d || d.winner >= 0) return;
        }
    }

    /** Spells in the air about to reach somebody: a chance to dodge, and a small barrier pushes its soldier aside. */
    private void look(Duel d, long now) {
        for (Cast c : new ArrayList<>(casts)) {
            if (c.by.mob.isRemoved() || !MagicImpl.flies(c.id)) continue;
            for (var p : MagicImpl.missiles(m.level(), c.by.mob)) {
                Vec3 v = p.getDeltaMovement(), at = p.getBoundingBox().getCenter();
                if (v.lengthSqr() < 1e-6) continue;
                for (Duel.Fighter x : d.f) {
                    if (x.down || !d.foes(c.by, x)) continue;
                    Vec3 body = middle(x);
                    double t = body.subtract(at).dot(v) / v.lengthSqr();
                    if (t < 0 || t > 6) continue; // (time to get out of the way)
                    Vec3 off = body.subtract(at.add(v.scale(t)));
                    if (off.length() > 0.45) continue;
                    if (c.looked.add(x) && dodge(x, now, c.name)) c.dodged.add(x);
                    Ward w = ward(x);
                    if (w == null || w.left <= 0 || !c.pushed.add(x)) continue;
                    Vec3 side = new Vec3(-v.z, 0, v.x);
                    if (side.dot(off) < 0) side = side.scale(-1);
                    shove(x, side, w.level);
                    wear(x, w, m.config().wardPushCost, now);
                }
            }
        }
    }

    /** The side step of a soldier that sees a spell coming, if it is free to move and quick enough. */
    private boolean dodge(Duel.Fighter x, long now, String spell) {
        ArenaConfig cfg = m.config();
        boolean sure = dodgeNext;
        if (x.down || x.casting || x.fly != null || !sure && !x.canDefend()) return false;
        double chance = MagicGuard.dodge(MagicGuard.worn(Gear.on(x.viewer)), cfg);
        if (x.stance == Duel.Stance.DODGE && now < x.stanceUntil) chance += cfg.magicDodgeCalled;
        if (!sure && random.nextDouble() >= Math.min(cfg.magicDodgeMost, chance)) return false;
        dodgeNext = false;
        x.dodges++;
        x.state = Duel.State.DODGE;
        x.sideStep = true;
        x.stepSide = x.stance == Duel.Stance.DODGE && x.stanceEvade == Duel.Evade.LEFT ? -1 : x.stance == Duel.Stance.DODGE && x.stanceEvade == Duel.Evade.RIGHT ? 1 : random.nextBoolean() ? 1 : -1;
        x.stateUntil = now + Math.max(3, cfg.magicDodgeTicks);
        x.spellDodge = x.stateUntil;
        m.level().sendParticles(ParticleTypes.POOF, x.mob.getX(), x.mob.getY() + 0.05, x.mob.getZ(), 4, 0.05, 0.01, 0.05, 0.01);
        FxNet.surge(x.mob, 2, Math.max(1, cfg.magicDodgeTicks - 2), 0.55);
        EpicFight.act(x.mob, x.stepSide > 0 ? EpicFight.Act.STEP_RIGHT : EpicFight.Act.STEP_LEFT); // it really steps aside: the spell used to fly right through it
        tell(x.viewer.name + " DODGES " + spell + "!", x.team);
        ClayArena.LOGGER.info("Clay Arena magic: {} (books on armor {}) dodges {}", x.viewer.name, MagicGuard.worn(Gear.on(x.viewer)), spell);
        return true;
    }

    /** The barrier of the books on this one's armor, or null. */
    private Ward ward(Duel.Fighter x) {
        int lv = MagicGuard.worn(Gear.on(x.viewer));
        Ward w = wards.get(x);
        if (lv <= 0) {
            if (w != null) wards.remove(x);
            return null;
        }
        double per = m.config().wardPerLevel;
        if (w == null) {
            wards.put(x, w = new Ward());
            w.level = lv;
            w.left = lv * per;
        }
        if (w.level != lv) { // another book in the middle of a fight
            if (!w.broken) w.left = Math.max(0, Math.min(lv * per, w.left + Math.max(0, lv - w.level) * per));
            w.level = lv;
        }
        return w;
    }

    private void wear(Duel.Fighter x, Ward w, double by, long now) {
        w.left -= by;
        w.back = now + Math.round(m.config().wardBackSeconds * 20);
        Vec3 p = x.mob.getBoundingBox().getCenter();
        double r = x.mob.getBbHeight() * 0.7;
        for (int i = 0; i < 10; i++) {
            double a = Math.PI * 2 * i / 10;
            m.level().sendParticles(ParticleTypes.ENCHANTED_HIT, p.x + Math.cos(a) * r, p.y, p.z + Math.sin(a) * r, 1, 0, 0.05, 0, 0);
        }
        if (w.left > 1e-6) {
            x.mob.playSound(net.minecraft.sounds.SoundEvents.AMETHYST_BLOCK_CHIME, 0.6f, 1.6f);
            return;
        }
        w.left = 0;
        w.broken = true;
        x.mob.playSound(net.minecraft.sounds.SoundEvents.GLASS_BREAK, 0.7f, 1.5f);
        m.level().sendParticles(ParticleTypes.CRIT, p.x, p.y, p.z, 16, 0.12, 0.18, 0.12, 0.25);
        tell(x.viewer.name + "'s magic barrier BREAKS!", x.team);
        ClayArena.LOGGER.info("Clay Arena magic: the barrier of {} (books on armor {}) breaks", x.viewer.name, w.level);
    }

    /** Some seconds without a spell: whole again. */
    private void mend(long now) {
        wards.entrySet().removeIf(e -> e.getKey().down || e.getKey().released);
        for (var e : wards.entrySet()) {
            Ward w = e.getValue();
            double full = w.level * m.config().wardPerLevel;
            if (w.left >= full || now < w.back) continue;
            w.left = full;
            if (!w.broken) continue;
            w.broken = false;
            Vec3 p = e.getKey().mob.getBoundingBox().getCenter();
            m.level().sendParticles(ParticleTypes.ENCHANT, p.x, p.y, p.z, 16, 0.12, 0.18, 0.12, 0.3);
        }
    }

    private void shove(Duel.Fighter x, Vec3 way, int level) {
        Vec3 flat = way.multiply(1, 0, 1);
        if (flat.lengthSqr() < 1e-8 || x.casting) return;
        x.push = x.push.add(flat.normalize().scale(0.4 * m.config().wardPush * level / MagicGuard.MAX * x.mob.getBbHeight() / 1.8));
    }

    /** What the small barrier leaves of a spell's damage. */
    private double warded(Duel.Fighter x, Cast c, double dmg, Entity spell, long now) {
        Ward w = dmg > 0 ? ward(x) : null;
        if (w == null || w.left <= 0) return dmg;
        double take = Math.min(dmg, w.left);
        if (c.pushed.add(x)) shove(x, x.mob.position().subtract((spell == null ? c.by.mob : spell).position()), w.level);
        ClayArena.LOGGER.info("Clay Arena magic: the barrier of {} (books on armor {}) takes {} of {}", x.viewer.name, w.level, Math.round(take * 10) / 10.0, Math.round(dmg * 10) / 10.0);
        wear(x, w, take, now);
        return dmg - take;
    }

    private boolean touched(Duel.Fighter x, Cast c, Entity spell) {
        return exact || x.state != Duel.State.DODGE && MagicImpl.touches(spell, c.by.mob, MagicImpl.body(x.mob), c.aim, c.id, c.dodged.contains(x), m.config());
    }

    /** The middle of the body as it is drawn. */
    private static Vec3 middle(Duel.Fighter x) { return x.mob.position().add(0, EpicFight.height(x.mob) * 0.55, 0); }

    /** The spell being cast right now: what it makes is put in place as it enters the world. */
    private Cast now;
    private Vec3 lead = Vec3.ZERO;
    /** Our own exact hit is on its way: the mod may have it. */
    private boolean exact;
    /** Whom a strike from the sky is meant for: its mark goes along until shortly before it comes down. */
    private final java.util.Map<Entity, Duel.Fighter> marks = new java.util.IdentityHashMap<>();
    /** Where everybody was last tick, and how fast they go: a spell is thrown at where its foe will be. */
    private final java.util.Map<Duel.Fighter, Vec3[]> paths = new java.util.IdentityHashMap<>();

    /** Something enters the world. True: it shouldn't. */
    boolean makes(Entity e) { // part of a spell that is being cast right now
        return PRESENT && now != null && net.minecraft.core.registries.BuiltInRegistries.ENTITY_TYPE.getKey(e.getType()).getNamespace().equals("irons_spellbooks");
    }

    boolean joins(Entity e) {
        if (!PRESENT) return false;
        if (now != null) MagicImpl.place(e, now.by.mob, now.at.mob, now.aim, lead, now.id, m.config());
        Duel d = m.duel;
        if (d == null || casts.isEmpty()) return false;
        if (now != null) MagicImpl.gather(e, now.at.mob, lead, now.id);
        else if (e instanceof net.minecraft.world.entity.TraceableEntity o && o.getOwner() != null) for (Cast c : casts) {
            if (c.by.mob != o.getOwner() || c.dodged.contains(c.at)) continue;
            Vec3[] path = paths.get(c.at);
            MagicImpl.gather(e, c.at.mob, path == null ? Vec3.ZERO : path[1], c.id);
            break;
        }
        if (!(e instanceof net.minecraft.world.entity.projectile.Projectile p)) return false;
        boolean strike = MagicImpl.strike(e);
        if (!strike && !MagicImpl.swirl(e)) return false;
        for (Cast c : casts) {
            if (c.by.mob != p.getOwner()) continue;
            Duel.Fighter at = null;
            double near = 0.5;
            for (Duel.Fighter x : d.f) {
                double far = x.down || !d.foes(c.by, x) ? 99 : x.mob.position().distanceToSqr(e.position());
                if (far >= near) continue;
                near = far;
                at = x;
            }
            if (at != null) marks.put(e, at);
            return strike && at == null; // the mod strikes at everything around, the crowd as well
        }
        return false;
    }

    private void follow(Duel d) {
        paths.keySet().removeIf(x -> x.down || index(d, x) < 0);
        for (Duel.Fighter x : d.f) {
            if (x.down) continue;
            Vec3 at = x.mob.position();
            Vec3[] was = paths.computeIfAbsent(x, k -> new Vec3[]{at, Vec3.ZERO});
            Vec3 step = at.subtract(was[0]).multiply(1, 0, 1);
            was[1] = step.lengthSqr() > 0.25 ? Vec3.ZERO : was[1].scale(0.6).add(step.scale(0.4));
            was[0] = at;
        }
        marks.entrySet().removeIf(k -> {
            Entity e = k.getKey();
            Duel.Fighter x = k.getValue();
            if (e.isRemoved() || x.down || x.state == Duel.State.DODGE || e.tickCount >= (MagicImpl.strike(e) ? 15 : 5)) return true;
            e.setPos(x.mob.position());
            return false;
        });
    }

    /** The touch of a spell, for everybody to see: at the body, the moment it does its damage. */
    private void land(Duel d, int i, Cast c, double dmg, Vec3 at, Vec3 way) {
        Duel.Fighter x = d.f[i];
        x.lastFoe = c.by;
        Vec3 flat = way.multiply(1, 0, 1);
        if (flat.lengthSqr() < 1e-8) flat = x.mob.position().subtract(c.by.mob.position()).multiply(1, 0, 1);
        d.spellHit(i, at, flat.lengthSqr() < 1e-8 ? new Vec3(1, 0, 0) : flat.normalize(), c.felt.add(x));
        d.hurt(i, -1, dmg);
    }

    /** Missiles that reach a body this tick hit it, exactly there: the mod's own look is off by up to 0.3 blocks, almost a soldier's height. */
    private final java.util.WeakHashMap<Entity, Object[]> stuck = new java.util.WeakHashMap<>();

    /** What has hit sits in the body for a moment, then it is gone. On its own: the cast may be over as soon as it has hit. */
    private void rest() {
        stuck.keySet().removeIf(Entity::isRemoved);
        for (var e : new ArrayList<>(stuck.entrySet())) {
            Entity p = e.getKey();
            Object[] in = e.getValue();
            Entity body = ((Duel.Fighter) in[0]).mob;
            if (m.level().getServer().getTickCount() >= (int) in[2] || body.isRemoved()) {
                p.discard();
                continue;
            }
            Vec3 q = body.position().add((Vec3) in[1]);
            p.setPos(q.x, q.y - p.getBbHeight() / 2, q.z);
            p.setDeltaMovement(p.getDeltaMovement().normalize().scale(0.001)); // (keeps pointing the way it flew)
            p.hasImpulse = true; // (tells the clients, or it flies on there)
            p.hurtMarked = true;
        }
    }

    private void fly(Duel d) {
        for (Cast c : new ArrayList<>(casts)) for (var p : MagicImpl.missiles(m.level(), c.by.mob)) {
            if (!MagicImpl.missile(p) || p.isRemoved()) continue;
            if (stuck.containsKey(p)) continue; // (see rest)
            Duel.Fighter to = null;
            Vec3 at = null, from = p.getBoundingBox().getCenter();
            for (Duel.Fighter x : d.f) { // the first one in its way
                if (x.down || !d.foes(c.by, x)) continue; // (a dodge has to get the body out of the way)
                Vec3 k = MagicImpl.contact(p, MagicImpl.body(x.mob), m.config());
                if (k == null || at != null && k.distanceToSqr(from) >= at.distanceToSqr(from)) continue;
                at = k;
                to = x;
            }
            if (to == null) continue;
            exact = true;
            int before = c.hits;
            try {
                p.setPos(at.x, at.y - p.getBbHeight() / 2, at.z);
                ((com.clayarena.mixin.ProjectileHitMixin) p).clayarena$hit(new net.minecraft.world.phys.EntityHitResult(to.mob, at));
            } catch (RuntimeException ex) {
                ClayArena.LOGGER.warn("Clay Arena magic: {} failed to hit: {}", c.name, ex.toString());
            } finally {
                exact = false;
            }
            int i = index(d, to);
            if (i >= 0 && m.duel == d && d.winner < 0 && c.hits == before && !to.down && !c.felt.contains(to) && c.dealt < c.budget - 1e-6) { // it burst on the body, but the mod left that one out
                c.hits++;
                c.lastHit = m.level().getServer().getTickCount();
                double dmg = (c.budget - c.dealt) * 0.8;
                c.dealt += dmg;
                dmg = warded(to, c, guard(d, i, c, dmg, true), p, c.lastHit);
                if (dmg > 0) land(d, i, c, dmg, at, p.getDeltaMovement());
            }
            if (d.f.length == 2 && !p.isRemoved()) stuck.put(p, new Object[]{to, at.subtract(to.mob.position()), m.level().getServer().getTickCount() + 6}); // it ends in the body; the mod lets some fly on through
            rest();
            if (m.duel != d || d.winner >= 0) return;
        }
    }

    /** A missile the mod counts as a hit, though it only comes near the soldier (or that one is dodging): it flies on. */
    boolean misses(Entity missile, Entity victim) {
        Duel d = m.duel;
        if (!PRESENT || casts.isEmpty() || d == null || !(missile instanceof net.minecraft.world.entity.projectile.Projectile p)) return false;
        for (Duel.Fighter x : d.f) {
            if (x.mob != victim || x.down) continue;
            for (int k = casts.size() - 1; k >= 0; k--) {
                Cast c = casts.get(k);
                if (c.by.mob == p.getOwner() && d.foes(c.by, x)) return MagicImpl.missile(missile) ? !exact : !touched(x, c, missile); // (missiles: see fly)
            }
        }
        return false;
    }

    /** /arena cast: one spell from a fighter, for testing. */
    public String test(String user, String id, int lv) {
        Duel d = m.duel;
        if (!PRESENT) return "Iron's Spellbooks is not installed";
        if (d == null || m.phase != Match.Phase.FIGHT) return "No fight on";
        ArenaConfig cfg = m.config();
        for (int i = 0; i < d.f.length; i++) {
            if (d.f[i].down || !d.f[i].viewer.name.equalsIgnoreCase(user)) continue;
            return cast(i, id, lv, cfg.scrollDamageMin + (cfg.scrollDamageMax - cfg.scrollDamageMin) * MagicImpl.share(id, lv), true, m.level().getServer().getTickCount())
                    ? "Cast " + id : "No spell " + id;
        }
        return user + " is not fighting";
    }

    /** What Magic Resistance leaves of a spell's damage. The first touch may be parried: the spell is over, and part of it hits its caster. */
    private double guard(Duel d, int i, Cast c, double dmg, boolean parry) {
        ArenaConfig cfg = m.config();
        Duel.Fighter x = d.f[i];
        int lv = MagicGuard.level(x.viewer, cfg);
        if (lv <= 0) return dmg;
        double left = MagicGuard.through(lv, cfg);
        if (!c.met.add(x)) return dmg * left;
        if (parry && x.canDefend() && random.nextDouble() < lv * cfg.magicParryPerLevel) {
            c.dealt = c.budget;
            x.parries++;
            shine(x, true);
            tell(x.viewer.name + " PARRIES " + c.by.viewer.name + "'s " + c.name + "!", x.team);
            int by = index(d, c.by);
            double back = c.budget * cfg.magicParryReturn * MagicGuard.through(MagicGuard.level(c.by.viewer, cfg), cfg);
            ClayArena.LOGGER.info("Clay Arena magic: {} (resistance {}) parries {} by {}, {} goes back", x.viewer.name, lv, c.name, c.by.viewer.name, Math.round(back));
            if (by >= 0 && !c.by.down && back > 0) {
                c.by.lastFoe = x;
                d.hurt(by, -1, back);
            }
            return 0;
        }
        x.blocks++;
        shine(x, false);
        tell(x.viewer.name + (left <= 0 ? " BLOCKS ALL of " : " blocks " + Math.round((1 - left) * 100) + "% of ") + c.name + "!", x.team);
        ClayArena.LOGGER.info("Clay Arena magic: {} (resistance {}) blocks {} by {}, {} of {} gets through", x.viewer.name, lv, c.name, c.by.viewer.name, Math.round(dmg * left * 10) / 10.0, Math.round(dmg * 10) / 10.0);
        return dmg * left;
    }

    private void tell(String s, int team) {
        if (m.ex.on()) m.feed.quiet(s, Feed.NEUTRAL);
        else if (m.rvb.on()) m.feed.quiet(s, team == 0 ? Feed.RED : Feed.BLUE);
        else m.feed.add(s, team == 0 ? Feed.RED : Feed.BLUE);
    }

    private void shine(Duel.Fighter x, boolean parry) {
        Soldiers.shieldBlock(x.mob);
        Vec3 p = x.mob.getBoundingBox().getCenter();
        m.level().sendParticles(ParticleTypes.ENCHANT, p.x, p.y, p.z, 24, 0.12, 0.18, 0.12, 0.4);
        m.level().sendParticles(ParticleTypes.ENCHANTED_HIT, p.x, p.y, p.z, parry ? 20 : 8, 0.08, 0.12, 0.08, 0.1);
        if (parry) x.mob.playSound(net.minecraft.sounds.SoundEvents.ANVIL_LAND, 0.5f, 1.9f);
    }

    /** A God Wand spell passes over somebody: only level 10 stops it, and then all of it. */
    boolean stopsGod(Duel.Fighter x, Duel.Fighter by) {
        if (MagicGuard.level(x.viewer, m.config()) < MagicGuard.MAX) return false;
        x.blocks++;
        shine(x, true);
        tell(x.viewer.name + " BLOCKS " + by.viewer.name + "'s GOD WAND SPELL!", x.team);
        ClayArena.LOGGER.info("Clay Arena magic: {} (resistance 10) blocks the God Wand spell of {}", x.viewer.name, by.viewer.name);
        return true;
    }

    /** A spell touched someone: arena damage if it was cast by a fighter at the other side. */
    void hit(Entity victim, DamageSource src, float amount) {
        if (!PRESENT || casts.isEmpty() || amount <= 0 || !MagicImpl.isSpell(src)) return;
        Duel d = m.duel;
        if (d == null || m.phase != Match.Phase.FIGHT) return;
        long now = m.level().getServer().getTickCount();
        for (int i = 0; i < d.f.length; i++) {
            Duel.Fighter foe = d.f[i];
            if (foe.mob != victim || foe.down) continue;
            for (int k = casts.size() - 1; k >= 0; k--) {
                Cast c = casts.get(k);
                if (c.by.mob != src.getEntity() || !d.foes(c.by, foe) || c.dealt >= c.budget - 1e-6) continue;
                if (!touched(foe, c, src.getDirectEntity())) {
                    c.missed++;
                    return;
                }
                if (now - c.lastHit < 4 && now != c.lastHit) return; // spells that hit every tick
                c.lastHit = now;
                c.hits++;
                c.raw += amount;
                double dmg = Math.min(c.budget - c.dealt, amount * m.config().magicDamageScale);
                c.dealt += dmg;
                dmg = warded(foe, c, guard(d, i, c, dmg, true), src.getDirectEntity(), now);
                Entity spell = src.getDirectEntity();
                boolean flew = spell != null && MagicImpl.missile(spell);
                if (dmg > 0) land(d, i, c, dmg, flew ? spell.getBoundingBox().getCenter() : middle(foe),
                        flew && spell.getDeltaMovement().lengthSqr() > 1e-6 ? spell.getDeltaMovement() : foe.mob.position().subtract(c.by.mob.position()));
                return;
            }
        }
    }
}
