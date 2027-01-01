package com.clayarena;

import net.minecraft.ChatFormatting;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.List;
import java.util.Random;

/**
 * A For Honor style duel between two soldiers.
 *
 * <p>Moves: light and heavy attacks from three directions (left, top, right), a guard held on one of those sides,
 * a parry (meeting the blow in the last {@link ArenaConfig#parryWindowTicks} ticks on the same side), a guard break,
 * heavy feints and a back dodge. A parried attacker is staggered long enough for a guaranteed punish; a whiffed parry
 * (baited by a feint) leaves the defender in recovery.
 *
 * <p>Hitbox, taken from YOMIM's rule that a strike is only judged on its active frames: instead of "in range =
 * hit", the weapon is a real blade swept through its arc during the active ticks. Every tick the blade is sampled
 * from grip to tip and tested against the defender's head, torso and legs boxes. The first box the edge touches is
 * the body part that is hit (or the shield, if the guard is on that side). If the blade never touches a box (the
 * defender dodged back, or is out of reach) the attack whiffs. Everything is measured in body heights, so it works
 * for tiny soldiers and giants alike.
 */
public final class Duel {
    public enum Dir {
        LEFT("\u25C4"), TOP("\u25B2"), RIGHT("\u25BA");
        public final String arrow;

        Dir(String arrow) { this.arrow = arrow; }
    }

    public enum Kind { LIGHT, HEAVY }

    /** Which way a called dodge goes (dodge left, right or back). */
    public enum Evade { LEFT, RIGHT, BACK }

    public enum Part {
        HEAD("head"), TORSO("body"), LEFT_ARM("left arm"), RIGHT_ARM("right arm"), LEFT_LEG("left leg"), RIGHT_LEG("right leg");
        public final String word;

        Part(String word) { this.word = word; }

        public boolean arm() { return this == LEFT_ARM || this == RIGHT_ARM; }

        public boolean leg() { return this == LEFT_LEG || this == RIGHT_LEG; }
    }

    enum State { IDLE, WINDUP, ACTIVE, RECOVERY, STUN, STAGGER, DODGE, GUARD_BREAK }

    enum Plan { NONE, PARRY, BLOCK, DODGE, WRONG, CLASH }

    public static final class Fighter {
        public final Mob mob;
        public final Viewers.Viewer viewer;
        public final ChatFormatting color;
        public double health, maxHealth;
        /** Team 0 (red) or 1 (blue). Team matches: 1v2, 2v3, 1v5 ... */
        public int team;
        /** Knocked out in a team match while teammates fight on (Match drops its gear and takes the body away). */
        public boolean down, downHandled;
        /** The enemy this fighter is facing (index in f). */
        int target = -1;
        public Dir guard = Dir.TOP;
        State state = State.IDLE;
        long stateUntil;
        // the attack in progress
        Kind kind;
        public Dir attackDir;
        long impactAt, activeEnd, feintAt = -1, animAt;
        double spent;
        boolean unblockableSwing, guaranteed;
        /** This swing went where a dancer would have stood, had it stood still. */
        boolean grazed;
        /** The dance it was told (-1: any), and whether it has begun: a swing it is in the middle of comes first. */
        int dance = -1;
        boolean danced;
        double sweepDone;
        long nextAttackAt;
        // reading the foe's attack
        long reactAt = -1, dodgeAt = -1, parryAt = -1;
        Plan plan = Plan.NONE;
        boolean sideStep;
        /** Stepping in to strike (the foe holds its ground and answers instead of backing off). */
        boolean stepping;
        /** Out of reach, waiting for the next step in (the neutral game between exchanges). */
        long neutralUntil;
        /** YOMIM in-and-out footwork: stepping back out of both reaches until this tick (after an exchange, or danger). */
        long stepOutUntil;
        /** Power knockback: this throw only thumps the wall (1,000+), or smashes it for this much extra damage (10,000+). */
        boolean softWall;
        double smashBonus;
        /** Knockback chain: which wave it belongs to, the strength it carries to whoever it runs into, until when. */
        int chainId;
        double chainS;
        long chainUntil;
        /** The power of the blow (likes) behind this knockback, halved with every link of a chain; 0 when not knocked back. For crashes into terrain/walls. */
        public double knockPower;
        /** "!hold" / "!meditate" / "!focus": keeping well out of every enemy's reach until this tick, so its viewer can tap up power; may use it again from nextHold. */
        public long holdUntil, nextHold, holdFrom;
        /** Holding, but an enemy has it against the wall: it fights back. */
        boolean holdCornered;
        long nextGrace;
        /** "!block" / "!dodge" / "!attack": the viewer's call, until stanceUntil; held since stanceSince; worn out, none before stanceRest. */
        Stance stance;
        long stanceUntil, stanceSince, stanceRest;
        int stanceDodges;
        /** Side orders: the side, dodge way and weight the viewer called with the stance (null = the soldier picks). */
        Dir stanceSide;
        Evade stanceEvade;
        Kind stanceKind;
        /** The weight the viewer called for the blow being swung now (null = the soldier's own pick), and for the next one. */
        Kind swingCall, callKindNext;
        Dir callSideNext;
        /**
         * Resolve: 1 = steady, worn down slowly near an enemy with far more stored power. Below cfg.resolveBreak
         * it drifts out of that one's reach and doesn't attack, until it recovers, is cornered, is hit, or has been afraid too long.
         */
        public double resolve = 1;
        Fighter afraid;
        long afraidSince, braveUntil;
        /** Two big power holders meeting: they size each other up (no attacks) until this tick, once per pair. */
        long stareUntil;
        Fighter stared;
        /** Its power, held a while after it is spent on blows (halves every resolveAweHalfLife s): how scary it is. */
        double awe;
        /** Its power at the last resolve check, to see a flare; moves refused in a row (see listens). */
        double lastPower = -1;
        int refusedRow;
        /** Jump: in the air until, the next attack is a jump attack until, ticks of lift left; this swing is a jump attack; a light blow passes under it. */
        long jumpUntil, jumpArmUntil;
        int hopLeft;
        boolean jumpAtk, passUnder;
        /** Tap to charge: gathering power right now; since, taps seen until, next charge not before, attacking after it until. */
        boolean charging;
        long chargeSince, tapUntil, chargeCool, releaseUntil;
        /** stateUntil of its last side step from a spell (Magic): that one is its own, not a move its viewer called. */
        long spellDodge = -1;
        /** Everyone this swing's blade has already passed through (one hit each per swing). */
        final java.util.Set<Integer> swingHit = new java.util.HashSet<>();
        /** Dropped gear it is running to grab mid-fight (set by Match), or null. */
        public Vec3 lootTarget;
        /** This swing answers a block (only one riposte per exchange, then both back out). */
        boolean riposting;
        /** Knockback still being slid off (blocks per tick, fades like vanilla ground friction). */
        Vec3 push = Vec3.ZERO;
        /** Not off the shield again before this tick. */
        long bounceAt;
        /** In the middle of one of the two big God Wand spells: it stands still and nothing touches it. */
        boolean casting;
        /** Hit by a test spell this life: falls without losing gear or power. */
        boolean spared;
        /** Where it was a tick ago. */
        Vec3 before;
        /** Thrown through the air: blocks per tick along the floor (null = on its feet), and upwards. */
        Vec3 fly;
        double flyY;
        boolean smashed;
        /** Which way and how hard the last blow threw it: the ragdoll of a knockout flies this way. */
        Vec3 blown = Vec3.ZERO;
        // Red vs Blue (Rvb): what their viewer told them to do, and the way around whatever is in front of them
        Rvb.Order order;
        /** Named with @ in the chat: on the other side they go for each other, on the same side they fight as a group. */
        Fighter mention;
        long mentionUntil;
        long orderAt, orderUntil, orderPause;
        /** "!run" on the way out: faster, and it stops for nobody until then. */
        long hurryUntil;
        /** The flag its viewer named ({@link Flags}): running there or walking, which place around it, there already; fighting there right now; not stopped again on the way before this tick. */
        Flags.Flag flag;
        boolean flagRun, atFlag, atHome;
        int flagPlace;
        long marchUntil;
        Vec3 orderTo;
        /** !hide and !run: when to look again where to go. */
        long lookAt;
        /** !grab: the thing it is on its way to, since when, and those it could not reach. */
        java.util.UUID goingFor;
        long goingSince;
        final java.util.Set<java.util.UUID> leave = new java.util.HashSet<>();
        int detour = 1;
        long detourUntil;
        /** Something stands between it and its foe. */
        boolean behind;
        /** Its viewer left the battle: the place in f is free for somebody else. */
        boolean released;
        /** Whose blow it took last (null = a gift or a wall). */
        Fighter lastBy;
        /** The last fighter that hurt it: a free-for-all counts the knockout for them, also when a wall or their gift finished it. */
        Fighter lastFoe;
        /** Back-dodged: next comes a forward leap into a heavy (it crits if it lands). */
        boolean leapPending, leap;
        long leapStart;
        int leapTicks;
        double leapDist;
        /** Health going into the match (lifesteal takes a share of it). */
        public double startHealth;
        /** The most health it had in this fight (overheal shrinks with every hit, the drop on death counts it all). */
        public double peakHealth;
        int stepSide = 1;
        Dir planDir;
        boolean gbCounter;
        boolean bcSwing, bcSent;
        long bcAt;
        // gear
        ArenaConfig.WeaponProfile weapon;
        net.minecraft.world.item.ItemStack weaponStack = net.minecraft.world.item.ItemStack.EMPTY;
        double weaponMult = 1, armorMult = 1;
        boolean shield;
        int bcLength = 12, bcHitTick = 6;
        /** Reach from the centre to the foe's body, in body heights (Better Combat's weapon range, shrunk). */
        double reachH = 0.75;
        // Better Combat combo: the weapon's attacks in order; the step being swung and the next one, if chaining
        String[] combo = new String[0];
        /** Epic Fight's combo, same places as combo; empty: Better Combat. */
        List<EpicFight.Step> epic = List.of();
        EpicFight.Moves moves = EpicFight.Moves.NONE;
        EpicFight.Step epicStep;
        /** When in its swing (seconds) the blade touched, and how far along the blade (0 hand, 1 tip). */
        double touchedAt = -1, touchedBy;
        boolean dash, dashNext, finisher, swept;
        Vec3 sentAt = Vec3.ZERO;
        float aim, heldYaw;
        int want = -1;
        long dodgedAt = -999, stunnedAt = -999;
        int stunRow;
        String lastPart = ",";
        String dodgedHow = "-";
        double epicNear;
        int comboStep = -1, comboNext = -1, comboLeft;
        // clash: answer a blow with one landing on the very same tick
        long clashAt = -1, clashTarget = -1;
        int clashStreak;
        /** Blows aimed at this fighter so far (a shield almost always blocks the first). */
        int incoming;
        /** Hits landed in a row (a combo), broken by a block, parry, whiff or being hit. */
        int hitStreak;
        // footwork
        int circle = 1;
        long circleFlip, gbUntil;
        // gift buffs
        public double damageMult = 1;
        public long damageUntil;
        public double guardBonus;
        public long guardUntil;
        public int unblockable;
        public double giantMult = 1;
        public long giantUntil;
        /** Galaxy aura: Strength/Speed for the rest of the soldier's life, and the swirling particles. */
        public boolean galaxy;
        double baseScale;
        public int hits, blocks, parries, headHits, swings, whiffs, dodges, feints, clashes, comboSteps;
        /** The most damage one of its hits did. */
        public double hardest;

        Fighter(Mob mob, Viewers.Viewer viewer, ChatFormatting color, double maxHealth) {
            this.mob = mob;
            this.viewer = viewer;
            this.color = color;
            this.maxHealth = maxHealth;
            this.health = maxHealth;
            this.startHealth = maxHealth;
            this.peakHealth = maxHealth;
        }

        public boolean windingUp() { return state == State.WINDUP; }

        boolean canDefend() { return state == State.IDLE || state == State.RECOVERY; } // guard stays up while recovering
    }

    public interface Events {
        void line(String text, ChatFormatting color);
    }

    /** push: the way the blade went there; null = not known. */
    private record Contact(Part part, Vec3 point, Vec3 push) {
        Contact(Part part, Vec3 point) { this(part, point, null); }
    }

    /** Everyone in this fight. King of the Castle lets more in as it goes ({@link #join}), so don't keep a copy. */
    public Fighter[] f;
    /** King of the Castle: only the king's death ends it, not a wave of challengers going down. */
    boolean castle;
    /** Free-for-all: everyone fights everyone, the teams only say which gate someone came in through. Match decides who wins. */
    boolean ffa;
    /** Red vs Blue: two teams on a big field, the fallen come back in, nobody wins by standing last. */
    boolean battle;
    /** The floor has hills, rocks and trees on it (in every battle, and in the new versus arena). */
    final boolean terrain;
    /** Size of the floor: the arena's, or the battlefield's. */
    double radius;
    /** Where "!follow" soldiers go. */
    Vec3 beacon;
    /** How many are after each fighter (battle only), so a crowd spreads over its foes. */
    private int[] after = new int[0];
    private long lastFrame = -100000;
    private final ArenaConfig cfg;
    final Vec3 center;
    private final Events events;
    private final Random random = new Random();
    public int winner = -1;
    /** A big moment (critical hit, combo): Match plays the slow motion for this many ms. */
    public long slowMoMs;
    /** That moment is an impact frame (slower still). */
    public boolean impact;
    private long lastMoment = -100000;

    public Duel(ArenaConfig cfg, Vec3 center, Fighter red, Fighter blue, Events events, long now) {
        this(cfg, center, teamUp(red, blue), events, now);
    }

    private static Fighter[] teamUp(Fighter red, Fighter blue) {
        red.team = 0;
        blue.team = 1;
        return new Fighter[]{red, blue};
    }

    /** Any number of fighters; each one's {@link Fighter#team} says its side. f[0] and f[1] are the team leaders (red, blue). */
    public Duel(ArenaConfig cfg, Vec3 center, Fighter[] all, Events events, long now) {
        this.cfg = cfg;
        this.center = center;
        this.events = events;
        this.f = all;
        radius = cfg.ringRadius();
        terrain = cfg.ringNew() || ClayArena.match() != null && ClayArena.match().big();
        for (int i = 0; i < f.length; i++) regear(i);
        for (int i = 0; i < f.length; i++) f[i].target = nearestFoe(i);
        for (Fighter x : f) {
            var s = x.mob.getAttribute(Attributes.SCALE);
            x.baseScale = s == null ? 1 : s.getBaseValue();
            x.nextAttackAt = now + 20 + random.nextInt(20);
        }
    }

    /** Re-reads a fighter's gear from its viewer (after a gift or a pickup) and dresses the soldier. */
    public void regear(int side) {
        Fighter x = f[side];
        Gear.outfit(x.viewer, cfg);
        Viewers.Viewer on = Gear.on(x.viewer);
        Soldiers.equip(x.mob, on, cfg);
        x.weaponStack = on.weapon.isEmpty() ? Gear.stack(cfg.weapon) : on.weapon;
        x.weapon = cfg.weaponProfile(net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(x.weaponStack.getItem()).toString());
        x.weaponMult = Gear.weaponMultiplier(x.weaponStack, cfg) * x.weapon.damageMultiplier * Gear.enchantMultiplier(x.weaponStack);
        x.armorMult = Gear.armorMultiplier(x.viewer, cfg);
        x.shield = !on.shield.isEmpty();
        int[] tm = BetterCombat.timing(x.weaponStack, cfg);
        x.bcLength = tm[0];
        x.bcHitTick = tm[1];
        x.reachH = x.weapon.arm + x.weapon.blade;
        double bcRange = BetterCombat.range(x.weaponStack);
        if (bcRange > 0) x.reachH = Math.max(x.reachH, bcRange / 1.8 * cfg.bcReachScale);
        x.combo = BetterCombat.combo(x.weaponStack);
        x.moves = EpicFight.moves(x.mob, x.weaponStack);
        x.epic = x.moves.combo();
        if (!x.epic.isEmpty()) { // the reach every blow of the combo really has
            x.combo = x.epic.stream().map(EpicFight.Step::name).toArray(String[]::new);
            x.reachH = x.epic.stream().mapToDouble(s -> s.reach() + s.travel()).min().orElse(0) / x.mob.getBbHeight();
            x.bcLength = x.epic.get(0).length();
            x.bcHitTick = x.epic.get(0).hitTick();
        }
        x.comboNext = -1;
    }

    /** Galaxy: a new soldier takes a fighter's place mid-fight, on the same team. */
    public Fighter replace(int side, Mob mob, Viewers.Viewer v, double health, long now) {
        Fighter old = f[side];
        Fighter x = new Fighter(mob, v, old.color, health);
        x.team = old.team;
        f[side] = x;
        var s = mob.getAttribute(Attributes.SCALE);
        x.baseScale = s == null ? 1 : s.getBaseValue();
        x.nextAttackAt = now + 10;
        regear(side);
        x.target = nearestFoe(side);
        for (Fighter o : f) {
            if (!foes(o, x)) continue;
            o.reactAt = o.dodgeAt = o.parryAt = -1; // whatever they were answering is gone
            o.plan = Plan.NONE;
        }
        return x;
    }

    /** King of the Castle and the free-for-alls: someone steps onto the floor and into the fight. Returns its place in f. */
    public int join(Fighter x, long now) {
        int i = f.length;
        for (int k = 0; (ffa || battle) && k < f.length; k++) if (f[k].down && f[k].viewer == x.viewer) i = k; // back in a free-for-all: the same place, or the list never stops growing
        for (int k = 0; battle && i == f.length && k < f.length; k++) if (f[k].down && f[k].released) i = k;
        if (i == f.length) f = java.util.Arrays.copyOf(f, i + 1);
        else if (f[i].viewer == x.viewer) {
            Fighter was = f[i];
            x.hits = was.hits;
            x.blocks = was.blocks;
            x.parries = was.parries;
            x.headHits = was.headHits;
            x.hardest = was.hardest;
        }
        f[i] = x;
        var s = x.mob.getAttribute(Attributes.SCALE);
        x.baseScale = s == null ? 1 : s.getBaseValue();
        x.nextAttackAt = now + 20 + random.nextInt(20);
        regear(i);
        x.target = nearestFoe(i);
        return i;
    }

    /** Red vs Blue, after a match: the winners are alone on the field and only collect. */
    boolean resting;

    /** Nobody left to fight for now (the king between two waves): it picks up what it wants, then waits in the middle. */
    private void alone(Fighter me, long t) {
        Mob m = me.mob;
        if (me.state == State.WINDUP || me.state == State.ACTIVE || me.state == State.GUARD_BREAK) me.state = State.IDLE;
        me.plan = Plan.NONE;
        me.reactAt = me.dodgeAt = me.parryAt = me.clashAt = me.feintAt = -1;
        me.comboNext = -1;
        me.guaranteed = me.leap = me.leapPending = false;
        me.gbUntil = 0;
        me.nextAttackAt = Math.max(me.nextAttackAt, t + cfg.stepInTicks + 5);
        m.getNavigation().stop();
        if (me.push.lengthSqr() > 1e-10) {
            m.move(MoverType.SELF, me.push);
            me.push = me.push.scale(0.546);
        }
        m.setDeltaMovement(0, m.getDeltaMovement().y, 0);
        if (!m.onGround()) m.move(MoverType.SELF, new Vec3(0, -0.15 * m.getBbHeight(), 0));
        if (me.state != State.IDLE) return;
        if (terrain && !battle && m.maxUpStep() < 1) Soldiers.attribute(m, Attributes.STEP_HEIGHT, 1.1); // up the slopes
        if (terrain && me.lootTarget != null) {
            run(me, me.lootTarget, cfg.rvbRunSpeed, t);
            return;
        }
        if (battle && resting) return;
        if (battle && me.lootTarget == null) { // the other team is all down or not here yet: look for them in the middle
            if (m.position().subtract(center).horizontalDistance() > radius * 0.35) run(me, center, cfg.rvbRunSpeed * 0.5, t);
            return;
        }
        Vec3 to = me.lootTarget != null ? me.lootTarget : center;
        Vec3 d = to.subtract(m.position()).multiply(1, 0, 1);
        double len = d.length(), step = footwork(me) * m.getBbHeight() * (me.lootTarget != null ? cfg.lootRunSpeed : 1);
        if (len < (me.lootTarget != null ? 1e-3 : 0.5)) return;
        m.move(MoverType.SELF, d.scale(Math.min(len, step) / len));
        face(m, to);
    }

    /** A gift knocks a fighter off its feet for a moment (it can't act or defend). */
    public void trip(int side, int ticks, long now) {
        if (f[side].casting) return;
        if (!fighting) return;
        Fighter x = f[side];
        if (x.down || winner >= 0) return;
        x.state = State.STAGGER;
        x.stateUntil = Math.max(x.stateUntil, now + ticks);
        x.plan = Plan.NONE;
        x.comboNext = -1;
        x.leap = x.leapPending = false;
    }

    /** Throws a fighter through the air: 1 = clear across the arena, into the wall if one is in the way. */
    public void fling(int side, Vec3 dir, double strength) {
        if (!fighting) return;
        Fighter x = f[side];
        Vec3 d = dir.multiply(1, 0, 1);
        if (x.down || x.casting || winner >= 0 || strength <= 0) return;
        d = d.lengthSqr() < 1e-8 ? new Vec3(1, 0, 0) : d.normalize();
        if (!cfg.fling) {
            shove(side, d, strength);
            return;
        }
        x.softWall = false; // a power hit sets it again right after
        x.smashBonus = 0;
        x.fly = d.scale(0.85 * Math.min(1.6, strength));
        x.flyY = 0.12 + 0.1 * Math.min(1.6, strength);
        x.smashed = false;
        x.push = Vec3.ZERO;
        x.blown = d.scale(0.3 + 0.6 * strength);
        EpicFight.act(x.mob, EpicFight.Act.THROWN);
        trip(side, 10, x.mob.getServer().getTickCount());
        ServerLevel level = (ServerLevel) x.mob.level();
        Vec3 p = x.mob.position();
        level.sendParticles(ParticleTypes.CLOUD, p.x, p.y + 0.1, p.z, 14, 0.15, 0.05, 0.15, 0.06);
        x.mob.playSound(SoundEvents.PLAYER_ATTACK_KNOCKBACK, 1f, 0.7f);
        ClayArena.LOGGER.info("Clay Arena: {} is thrown, strength {}", x.viewer.name, String.format("%.2f", strength));
    }

    public boolean flying(int side) { return f[side].fly != null; }

    /** One tick of a throw. */
    private void flight(Fighter x, long t) {
        Mob m = x.mob;
        Vec3 from = m.position();
        double speed = x.fly.length();
        x.state = State.STAGGER;
        x.stateUntil = Math.max(x.stateUntil, t + 8);
        m.move(MoverType.SELF, new Vec3(x.fly.x, x.flyY, x.fly.z));
        m.setDeltaMovement(Vec3.ZERO);
        double gone = m.position().subtract(from).multiply(1, 0, 1).length();
        double cx = m.getX() - center.x, cz = m.getZ() - center.z, far = Math.sqrt(cx * cx + cz * cz), edge = radius + 0.5;
        boolean outward = cx * x.fly.x + cz * x.fly.z > 0;
        if (far > edge && outward) m.teleportTo(center.x + cx / far * edge, m.getY(), center.z + cz / far * edge); // an open gate: nobody flies out
        if (!x.smashed && outward && far > radius - 1.5 && (gone < speed * 0.6 || far > edge)) {
            if (x.softWall) { // a 1,000+ power hit: thrown against the wall, a thump but no smash
                x.smashed = true;
                ripple((ServerLevel) m.level(), m.position().add(0, 0.2, 0), Math.max(0.2, PowerTerrain.shield(x.knockPower)), speed);
                stain(x, new Vec3(x.fly.x, x.flyY, x.fly.z), Math.max(0.25, PowerTerrain.shield(x.knockPower)));
                PowerTerrain.hit(this, (ServerLevel) m.level(), m.position().add(0, 0.2, 0), x.fly.normalize(), x.knockPower, true);
                x.fly = x.fly.normalize().scale(-0.3); // it bounces off the shield
                x.flyY = 0.06;
                m.playSound(SoundEvents.PLAYER_ATTACK_KNOCKBACK, 1f, 0.6f);
                m.playSound(m.level().getBlockState(m.blockPosition().offset((int) Math.signum(cx), 0, (int) Math.signum(cz))).getSoundType().getHitSound(), 1f, 0.8f);
                x.stateUntil = Math.max(x.stateUntil, t + 12);
                events.line(x.viewer.name + " is thrown into the wall!", x.color);
                return;
            }
            ripple((ServerLevel) m.level(), m.position().add(0, 0.2, 0), Math.max(speed < 0.2 ? 0.12 : Math.min(0.45, 0.25 + 0.15 * speed), PowerTerrain.shield(x.knockPower)), speed);
            stain(x, new Vec3(x.fly.x, x.flyY, x.fly.z), Math.max(Math.min(0.5, 0.2 + 0.25 * speed), PowerTerrain.shield(x.knockPower)));
            PowerTerrain.hit(this, (ServerLevel) m.level(), m.position().add(0, 0.2, 0), x.fly.normalize(), x.knockPower, true);
            smash(x, speed, t);
            return;
        }
        x.flyY -= 0.035;
        if (m.onGround() && x.flyY < 0) {
            x.flyY = 0;
            x.fly = x.fly.scale(0.6); // skids along the floor
        } else {
            x.fly = x.fly.scale(0.97);
        }
        if (x.fly.length() < 0.03 || (gone < 1e-3 && m.onGround())) { // it comes down, or runs into a hill or a rock
            PowerTerrain.hit(this, (ServerLevel) m.level(), m.position(), x.fly, x.knockPower * 0.5, false);
            x.fly = null;
        }
    }

    /** Into the wall at this speed (blocks per tick): the clients burst the wall's own blocks, the real wall stays whole. */
    private void smash(Fighter x, double speed, long t) {
        Mob m = x.mob;
        ServerLevel level = (ServerLevel) m.level();
        Vec3 dir = x.fly.normalize();
        x.smashed = true;
        x.fly = dir.scale(-0.16);
        x.flyY = 0.1;
        if (speed < 0.2) return; // only a bump
        Vec3 body = m.position().add(0, m.getBbHeight() * 0.5, 0);
        var hit = level.clip(new net.minecraft.world.level.ClipContext(body, body.add(dir.scale(2)), net.minecraft.world.level.ClipContext.Block.COLLIDER,
                net.minecraft.world.level.ClipContext.Fluid.NONE, m));
        Vec3 at = hit.getType() == net.minecraft.world.phys.HitResult.Type.MISS ? body.add(dir.scale(m.getBbWidth() * 0.5)) : hit.getLocation();
        double hard = Mth.clamp(speed / 0.7, 0.3, 1.5);
        FxNet.smash(m, at, dir, hard);
        // cracks in the wall that heal by themselves (only drawn, no block changes)
        var mid = net.minecraft.core.BlockPos.containing(at.add(dir.scale(0.3)));
        if (!Cracks.hit(level, at, dir, 0.45 * hard, true)) {
        int id = 0x5C000000 + random.nextInt(1 << 20) * 32, n = 0;
        for (var p : net.minecraft.core.BlockPos.betweenClosed(mid.offset(-1, -1, -1), mid.offset(1, 1, 1))) {
            int off = p.distManhattan(mid);
            if (off <= 2 && !level.getBlockState(p).isAir()) level.destroyBlockProgress(id + n++, p.immutable(), Mth.clamp((int) (9 * hard) - off * 3, 1, 9));
        }
        }
        float loud = (float) Math.min(1.4, 0.8 + 0.5 * hard);
        m.playSound(SoundEvents.MACE_SMASH_GROUND_HEAVY, loud, 0.7f);
        m.playSound(SoundEvents.GENERIC_EXPLODE.value(), loud * 0.6f, 1.4f);
        m.playSound(level.getBlockState(mid).getSoundType().getBreakSound(), loud, 0.7f);
        x.stateUntil = Math.max(x.stateUntil, t + Math.max(5, cfg.smashStaggerTicks));
        x.blown = dir.scale(-0.35);
        slowMoMs = Math.max(slowMoMs, 350);
        events.line(x.viewer.name + " SMASHES into the wall!", x.color);
        double dmg = fighting ? cfg.smashDamage * Math.min(1, hard) + x.smashBonus : 0; // + a 10,000+ power hit's wall bonus
        x.smashBonus = 0;
        ClayArena.LOGGER.info("Clay Arena: {} smashes into the wall at {} blocks per tick, {} damage", x.viewer.name, String.format("%.2f", speed), Math.round(dmg));
        hurt(indexOf(x), -1, dmg);
    }

    /** The bell has rung (gifts and throws before it don't knock anybody out). */
    private boolean fighting;

    /** Set by the match: true from the moment the gates are closed until the fight is over. Without it nothing hurts, throws or trips. */
    void live(boolean on) { fighting = on; }

    /** A gift shoves a fighter (strength in vanilla knockback units for a player-sized body). */
    public void shove(int side, Vec3 dir, double strength) {
        if (!fighting) return;
        Fighter x = f[side];
        Vec3 d = dir.multiply(1, 0, 1);
        if (d.lengthSqr() > 1e-8) x.push = x.push.add(d.normalize().scale(strength * x.mob.getBbHeight() / 1.8));
    }

    /** The Galaxy aura: Strength III + Speed III (configurable) and a swirl of particles, for life. */
    public void galaxy(int side) {
        Fighter x = f[side];
        x.galaxy = true;
        x.mob.addEffect(new net.minecraft.world.effect.MobEffectInstance(net.minecraft.world.effect.MobEffects.DAMAGE_BOOST,
                net.minecraft.world.effect.MobEffectInstance.INFINITE_DURATION, Math.max(0, cfg.galaxyStrengthLevel - 1), true, false));
        x.mob.addEffect(new net.minecraft.world.effect.MobEffectInstance(net.minecraft.world.effect.MobEffects.MOVEMENT_SPEED,
                net.minecraft.world.effect.MobEffectInstance.INFINITE_DURATION, Math.max(0, cfg.galaxySpeedLevel - 1), true, false));
    }

    private double galaxyDamage(Fighter x) { return (x.galaxy ? 1 + cfg.galaxyDamagePerLevel * Math.max(0, cfg.galaxyStrengthLevel) : 1) * (x.jumpAtk ? cfg.jumpAttackDamage : 1); }

    /** "!jump" in a fight: a hop straight up; an attack soon after is a jump attack. False when it can't jump now. */
    public boolean jump(int side, long t) {
        if (!cfg.jumpCombat || side < 0 || side >= f.length) return false;
        Fighter me = f[side];
        if (me.down || t < me.jumpUntil || me.fly != null || me.mob.isPassenger() || !(me.state == State.IDLE || me.state == State.RECOVERY)) return false;
        lift(me, t);
        me.jumpArmUntil = t + Math.round(cfg.jumpAttackSeconds * 20);
        ClayArena.LOGGER.info("Clay Arena: {} jumps", me.viewer.name);
        return true;
    }

    private void lift(Fighter me, long t) {
        me.hopLeft = 4;
        me.jumpUntil = t + 14;
    }

    private double footwork(Fighter x) {
        return cfg.footworkSpeed * (x.galaxy ? 1 + cfg.galaxySpeedPerLevel * Math.max(0, cfg.galaxySpeedLevel) : 1);
    }

    public static Fighter fighter(Mob mob, Viewers.Viewer v, ChatFormatting color, double maxHealth) {
        return new Fighter(mob, v, color, maxHealth);
    }

    public boolean bodiesValid() {
        for (Fighter x : f) if (!x.down && (!x.mob.isAlive() || x.mob.isRemoved())) return false;
        return true;
    }

    public boolean teamMatch() { return f.length > 2; }

    /** These two fight each other. */
    boolean foes(Fighter a, Fighter b) { return a != b && (ffa || a.team != b.team); }

    /** Everyone still standing. */
    public int standing() { return standing(0) + standing(1); }

    /** Fighters of a team still standing. */
    public int standing(int team) {
        int n = 0;
        for (Fighter x : f) if (x.team == team && !x.down) n++;
        return n;
    }

    public int indexOf(Fighter x) {
        for (int i = 0; i < f.length; i++) if (f[i] == x) return i;
        return 0;
    }

    /** The enemy this fighter faces: its target while that one stands, else the nearest standing enemy. */
    public int foeOf(int i) {
        Fighter me = f[i];
        int t = me.target;
        if (t >= 0 && t < f.length && !f[t].down && foes(f[t], me)) return t;
        me.target = nearestFoe(i);
        return me.target;
    }

    private int nearestFoe(int i) {
        int best = -1, any = -1;
        double bd = Double.MAX_VALUE;
        for (int j = 0; j < f.length; j++) {
            if (!foes(f[j], f[i])) continue;
            if (any < 0) any = j;
            if (f[j].down) continue;
            double d = gap(f[i], f[j]);
            if (battle && j < after.length) d = (d + 1.5) * (1 + 0.9 * Math.min(4, Math.max(0, after[j] - (f[i].target == j ? 1 : 0))));
            if (battle && focusing(f[j], f[j].mob.getServer().getTickCount())) d += 1000; // left alone: the others come first
            if (battle && f[i].afraid == f[j]) d += 1000; // lost its nerve before that one: anybody else
            else if (battle && f[i].afraid != null && gap(f[j], f[i].afraid) < cfg.resolveRangeH * f[i].mob.getBbHeight()) d += 500; // ...well away from it
            else if (battle && bigPower(f[i]) && bigPower(f[j])) d *= 0.3; // the big power holders seek each other out
            if (battle && f[j].afraid == f[i]) d += 50; // it lets the ones who lost their nerve go
            if (d < bd) {
                bd = d;
                best = j;
            }
        }
        return best >= 0 ? best : any >= 0 ? any : battle ? i : 0; // (nobody on the other team at all: itself, see hasFoe)
    }

    /** Somebody to fight (in a battle a whole team can be down or not here yet). */
    boolean hasFoe(int i) {
        Fighter foe = f[foeOf(i)];
        return !foe.down && foes(foe, f[i]);
    }

    /** Somebody was named with @: both know it for a while. Sides are looked at every time, they change with every life. */
    void mention(int i, int j, long until) {
        if (i == j) return;
        f[i].flag = null; // the newest wish counts (a flag in the same chat comes after this)
        f[i].mention = f[j];
        f[j].mention = f[i];
        f[i].mentionUntil = f[j].mentionUntil = until;
    }

    /** Picks the enemy because of a mention: the one named, or the one the friend is fighting. False = nothing of the kind. */
    private boolean called(int i, long t) {
        Fighter me = f[i], who = me.mention;
        if (who == null) return false;
        int j = t >= me.mentionUntil || who.down || who.released ? -1 : indexOf(who);
        if (j < 0 || f[j] != who) { // over: time is up, or one of them fell
            me.mention = null;
            return false;
        }
        if (me.state != State.IDLE) return true;
        if (foes(who, me)) me.target = j;
        else if (i > j && hasFoe(j)) me.target = foeOf(j); // one of the two picks for both
        else return false;
        return true;
    }

    /** Between blows: turn to a clearly nearer enemy (so a crowd spreads over its foes). */
    private void retarget(int i) {
        int cur = foeOf(i), near = nearestFoe(i);
        long now = f[i].mob.getServer().getTickCount();
        if (battle && near != cur && (focusing(f[cur], now) && !focusing(f[near], now) || f[i].afraid == f[cur])) f[i].target = near; // no staring at somebody who focuses / it fears
        else if (battle && bigPower(f[i]) && bigPower(f[cur])) return; // two big power holders: they stay on each other
        else if (near != cur && gap(f[i], f[near]) < gap(f[i], f[cur]) * 0.7) f[i].target = near;
        else if (near != cur && battle && after.length > cur && after[cur] > 1 && gap(f[i], f[cur]) > 2.2 * f[i].mob.getBbHeight()) f[i].target = near;
    }

    /** Team matches: soldiers don't stand inside each other. */
    private void separate() {
        for (int i = 0; i < f.length; i++) {
            if (f[i].down) continue;
            for (int j = i + 1; j < f.length; j++) {
                if (f[j].down) continue;
                Mob a = f[i].mob, b = f[j].mob;
                if (Math.abs(a.getX() - b.getX()) > 1.5 || Math.abs(a.getZ() - b.getZ()) > 1.5) continue;
                double min = battle ? a.getBbHeight() * (!foes(f[i], f[j]) ? 1.9 : f[i].target == j || f[j].target == i ? 0.66 : 1.6) // elbow room: every pair in the crowd can be seen
                        : (a.getBbWidth() + b.getBbWidth()) * (foes(f[i], f[j]) ? 0.55 : 0.9);
                Vec3 d = b.position().subtract(a.position()).multiply(1, 0, 1);
                double len = d.length();
                if (len >= min) continue;
                Vec3 dir = len < 1e-4 ? new Vec3(random.nextDouble() - 0.5, 0, random.nextDouble() - 0.5).normalize() : d.scale(1 / len);
                Vec3 step = dir.scale(Math.min((battle ? 0.14 : 0.06) * a.getBbHeight(), (min - len) / 2));
                a.move(MoverType.SELF, step.scale(-1));
                b.move(MoverType.SELF, step);
            }
        }
    }

    /** Horizontal centre-to-centre distance in world units. */
    private double gap() { return gap(f[0], f[1]); }

    private static double gap(Fighter x, Fighter y) {
        Mob a = x.mob, b = y.mob;
        double dx = a.getX() - b.getX(), dz = a.getZ() - b.getZ();
        return Math.sqrt(dx * dx + dz * dz);
    }

    /** Edge-to-edge gap in body heights (kept for the HUD / camera). */
    public double distance() {
        Mob a = f[0].mob, b = f[1].mob;
        double h = Math.max(0.05, (a.getBbHeight() + b.getBbHeight()) / 2);
        return Math.max(0, gap() - (a.getBbWidth() + b.getBbWidth()) / 2) / h;
    }

    private double reach(Fighter x) { return x.mob.getBbHeight() * x.reachH; }

    /** Centre distance at which the blade's tip just touches the foe's body. */
    private double tip(Fighter me, Fighter foe) { return reach(me) + foe.mob.getBbWidth() / 2; }

    // =====================================================================================================

    /** Before the fight: stand, face, guard up. */
    public void tickIdle() {
        for (int i = 0; i < f.length; i++) {
            Fighter me = f[i];
            Mob m = me.mob;
            if (me.fly != null) flight(me, m.getServer().getTickCount());
            if (Soldiers.hasGoals(m)) Soldiers.stripAi(m);
            m.setTarget(null);
            m.getNavigation().stop();
            face(m, f[foeOf(i)].mob, true);
            holdShield(m);
            mirror(me);
            label(me);
        }
    }

    public void tick(long t) {
        if (winner >= 0) return;
        fighting = true;
        if (battle) {
            after = new int[f.length];
            for (Fighter x : f) if (!x.down && x.target >= 0 && x.target < f.length) after[x.target]++;
        }
        for (int i = 0; i < f.length; i++) {
            if (f[i].down) continue;
            Fighter me = f[i];
            if (me.casting) {
                expire(me, t);
                continue;
            }
            if (!called(i, t) && t % 20 == i % 20 && me.state == State.IDLE) retarget(i);
            Fighter foe = f[foeOf(i)];
            Mob m = me.mob;
            if (Soldiers.hasGoals(m)) Soldiers.stripAi(m);
            m.setTarget(null);
            m.setNoActionTime(0);
            boolean none = foe.down || !foes(foe, me);
            if (me.flag != null) atFlag(me, foe, i, none, t);
            else if (battle && me.order == Rvb.Order.FLAG) me.order = null; // called off
            foe = f[foeOf(i)];
            none = foe.down || !foes(foe, me);
            if (!none && (me.order == null || me.atHome)) face(me, foe.mob, me.state != State.DODGE);
            expire(me, t);
            if ((me.state == State.RECOVERY || me.state == State.STUN || me.state == State.STAGGER || me.state == State.DODGE)
                    && t >= me.stateUntil) me.state = State.IDLE;
            if (me.fly != null) {
                flight(me, t);
                continue;
            }
            if (me.order != null && !obeying(me, t)) me.order = null;
            if (none && me.order == null) {
                alone(me, t);
                holdShield(m);
                continue;
            }
            if (!none && !(me.order != null && me.order != Rvb.Order.FLAG && me.state == State.IDLE)) react(me, foe, t);
            if (!me.epic.isEmpty() && me.push.lengthSqr() > 1e-10) { // a small push is the hit animation's own step back; a big one takes it off its feet
                double far = me.push.length() * 2.2;
                if (!me.swept && far < 0.6 * EpicFight.height(m)) me.push = Vec3.ZERO;
                else if (!me.swept) {
                    me.swept = true;
                    EpicFight.act(m, EpicFight.Act.THROWN);
                }
            } else me.swept = false;
            if (me.push.lengthSqr() > 1e-10) { // knockback: slides off like a vanilla hit on the ground
                m.move(MoverType.SELF, me.push);
                me.push = me.push.scale(0.546);
                if (me.push.lengthSqr() < 1e-10) me.push = Vec3.ZERO;
            }
            m.setDeltaMovement(0, m.getDeltaMovement().y, 0);
            if (!(me.leap && me.state == State.WINDUP) && !m.onGround()) m.move(MoverType.SELF, new Vec3(0, -0.15 * m.getBbHeight(), 0));
            if (me.order != null && !me.atHome && me.state == State.IDLE && t >= me.orderPause) {
                obey(me, foe, t);
                continue;
            }
            if (!none) move(me, foe, t);
            holdShield(m);
        }
        if (f.length > 2) separate();
        chainTick(t); // knockback rolling through a crowd (and knockPower cleared once it has stopped)
        if (t % 10 == 0) resolveTick(t);
        if (!battle) sampleSpacing();
        for (int i = 0; i < f.length; i++) {
            for (int j = i + 1; j < f.length; j++) {
                Fighter a = f[i], b = f[j];
                if (a.down || b.down || !foes(a, b) || a.target != j || b.target != i) continue;
                if (a.state == State.WINDUP && b.state == State.WINDUP && a.feintAt < 0 && b.feintAt < 0
                        && a.impactAt == t && b.impactAt == t) clash(t, a, b);
            }
        }
        for (int i = 0; i < f.length && winner < 0; i++) {
            if (f[i].down || f[i].casting) continue;
            Fighter me = f[i], foe = f[foeOf(i)];
            if (foe.down || !foes(foe, me)) continue;
            switch (me.state) {
                case WINDUP -> windup(i, t);
                case ACTIVE -> sweep(i, t);
                case GUARD_BREAK -> {
                    if (t >= me.stateUntil) guardBreak(i, t);
                }
                case IDLE -> {
                    Stance st = stance(me, t);
                    if (st == Stance.ATTACK && foe.state != State.DODGE && !focusing(foe, t)) me.nextAttackAt = Math.min(me.nextAttackAt, t); // "!attack": swing again as soon as it can
                    boolean turtle = turtling(me, foe, t) && !me.riposting; // only the answer to a block/dodge, no fresh attacks
                    if (me.afraid != null && (!battle || foe == me.afraid || tooClose(me, me.afraid)) || t < me.stareUntil) turtle = true; // lost its nerve / two big power holders sizing each other up
                    if (cfg.tapCharge && foe.charging && !me.charging && !careful(me, foe)) { // don't let it charge: press in and break it
                        if (st != Stance.BLOCK && st != Stance.DODGE && t >= me.stareUntil) { turtle = false; me.nextAttackAt = Math.min(me.nextAttackAt, t); }
                    } else if (cfg.tapCharge && foe.charging && careful(me, foe)) turtle = true; // high thousands: it keeps its distance
                    if (me.charging && st == null) turtle = true; // tapping: it only defends while it gathers power
                    else if (t < me.releaseUntil && me.afraid == null && t >= me.stareUntil) { turtle = false; me.nextAttackAt = Math.min(me.nextAttackAt, t); } // the taps stopped: now it goes in
                    if (!turtle && t >= me.nextAttackAt && foe.state != State.DODGE && (me.order == null || me.atHome || t < me.orderPause) && (t >= me.holdUntil || me.holdCornered) && !focusing(foe, t)) decide(i, t);
                }
                default -> { }
            }
        }
        for (Fighter x : f) {
            if (x.down) continue;
            if (x.hopLeft > 0) { // a jump: straight up for four ticks, gravity brings it back
                x.hopLeft--;
                double h = x.mob.getBbHeight();
                x.mob.move(MoverType.SELF, new Vec3(0, cfg.jumpHeight * h / 4 + 0.15 * h, 0));
            }
            mirror(x);
            if (!x.epic.isEmpty() && x.mob.position().distanceToSqr(x.sentAt) > 1e-8) { // every tick to the players, not every third: the body stays with its feet
                x.sentAt = x.mob.position();
                x.mob.hasImpulse = true;
            }
            if (x.fly == null && !x.mob.isPassenger()) {
                bounce(x, t);
                keepInArena(x.mob);
            }
            if (t % 4 == 0) label(x);
        }
        if (cfg.spacingDebug && !battle && t % 10 == 0) {
            double h = f[0].mob.getBbHeight();
            ClayArena.LOGGER.info("[spacing] g/h={} tipR={} tipB={} R={} B={} stepR={} stepB={} vR={} vB={}",
                    String.format("%.2f", gap() / h), String.format("%.2f", tip(f[0], f[1]) / h), String.format("%.2f", tip(f[1], f[0]) / h),
                    f[0].state, f[1].state, f[0].stepping, f[1].stepping,
                    String.format("%.3f", f[0].mob.getDeltaMovement().horizontalDistance() / h), String.format("%.3f", f[1].mob.getDeltaMovement().horizontalDistance() / h));
        }
    }

    // ---- the attacker ---------------------------------------------------------------------------------

    private void decide(int side, long t) {
        Fighter me = f[side]; int fi = foeOf(side); Fighter foe = f[fi];
        double g = gap(me, foe);
        double h = me.mob.getBbHeight();
        if (me.guaranteed) {
            long left = foe.stateUntil - t;
            if (foe.state != State.STAGGER || left <= windupOf(me, Kind.LIGHT)) {
                me.guaranteed = false; // the window closed while closing in
            } else if (g <= reach(me) + foe.mob.getBbWidth() / 2) {
                me.guaranteed = false;
                Kind k = left > windupOf(me, Kind.HEAVY) + 1 ? Kind.HEAVY : Kind.LIGHT;
                startAttack(side, k, Dir.values()[random.nextInt(3)], false, t);
            }
            return;
        }
        if (me.leapPending) {
            me.leapPending = false;
            if (foe.state != State.WINDUP && g <= tip(me, foe) + cfg.leapRange * h) {
                startAttack(side, Kind.HEAVY, Dir.TOP, false, t);
                me.leap = true;
                me.leapStart = t;
                me.leapTicks = (int) Math.max(3, me.impactAt - t);
                me.leapDist = Math.max(0, g - (tip(me, foe) - 0.07 * h));
                me.mob.playSound(SoundEvents.PLAYER_ATTACK_KNOCKBACK, 0.5f, 1.4f);
                events.line(me.viewer.name + " LEAPS in with a heavy!", me.color);
                return;
            }
        }
        if (me.moves.dash() != null && !battle && me.stepping && foe.state != State.WINDUP && g > tip(me, foe) + 0.1 * h && g <= me.moves.dash().reach() + me.moves.dash().travel() + foe.mob.getBbWidth() / 2
                && stance(me, t) != Stance.BLOCK && random.nextDouble() < cfg.epicDashChance) { // anime duels, it rushes in
            me.dashNext = true;
            startAttack(side, Kind.LIGHT, Dir.values()[random.nextInt(3)], false, t);
            me.leap = true;
            me.leapStart = t;
            me.leapTicks = (int) Math.max(3, me.impactAt - t);
            me.leapDist = Math.max(0, g - (me.dash ? me.epicStep.reach() + foe.mob.getBbWidth() / 2 : tip(me, foe)) + 0.07 * h);
            ClayArena.LOGGER.info("Clay Arena: {} dashes in", me.viewer.name);
            return;
        }
        if (foe.state == State.WINDUP) {
            // For Honor: answer an incoming blow with the guard; only a light that lands first can interrupt a heavy
            if (foe.kind == Kind.HEAVY && t + windupOf(me, Kind.LIGHT) < foe.impactAt && random.nextDouble() < 0.4
                    && g <= reach(me) + foe.mob.getBbWidth() / 2) startAttack(side, Kind.LIGHT, other(foe.guard), false, t);
            return;
        }
        if (t < me.gbUntil && g > cfg.guardBreakRange * h) return; // still stepping in for a guard break
        if (g <= cfg.guardBreakRange * h && t < me.gbUntil) {
            me.gbUntil = 0;
            me.state = State.GUARD_BREAK;
            me.stateUntil = t + cfg.guardBreakWindupTicks;
            FxNet.surge(me.mob, cfg.guardBreakWindupTicks, 2, 0.6);
            foe.gbCounter = foe.canDefend() && random.nextDouble() < cfg.guardBreakCounterChance;
            me.mob.playSound(SoundEvents.ARMOR_EQUIP_CHAIN.value(), 0.5f, 1.5f);
            return;
        }
        if (g > tip(me, foe) + 0.05 * h) return; // not in reach yet: footwork closes in
        boolean called = stance(me, t) == Stance.ATTACK && (me.stanceSide != null || me.stanceKind != null);
        if (!called && random.nextDouble() < cfg.guardBreakChance) { // now and then: walk in for a guard break instead
            me.gbUntil = t + 30;
            return;
        }
        Kind kind = random.nextDouble() < cfg.heavyChance ? Kind.HEAVY : Kind.LIGHT;
        Dir dir = random.nextDouble() < 0.6 ? other(foe.guard) : Dir.values()[random.nextInt(3)];
        boolean feint = kind == Kind.HEAVY && random.nextDouble() < Math.min(0.5, cfg.feintChance + 0.06 * foe.parries);
        if (called) { // the viewer's side and weight, no feint
            if (me.stanceKind != null) kind = me.stanceKind;
            if (me.stanceSide != null) dir = me.stanceSide;
            me.callKindNext = me.stanceKind;
            me.callSideNext = me.stanceSide;
            if (me.stanceKind == Kind.HEAVY) me.stanceKind = null; // a heavy is one blow with everything in it
            feint = false;
        }
        startAttack(side, kind, dir, feint, t);
    }

    /** Ticks from the start of a swing to blade contact: Better Combat's own (player) timing for the weapon. */
    private int swingWindup(Fighter x) {
        return !x.epic.isEmpty() || BetterCombat.present() ? Math.max(2, x.bcHitTick) : cfg.lightWindupTicks + x.weapon.extraWindup;
    }

    /** Lights swing at once; heavies hold a charge first, then the same player-speed swing. */
    private int windupOf(Fighter x, Kind k) {
        return k == Kind.HEAVY ? swingWindup(x) + cfg.heavyChargeTicks : swingWindup(x);
    }

    private void startAttack(int side, Kind kind, Dir dir, boolean feint, long t) {
        startAttack(side, kind, dir, feint, t, -1);
    }

    /** The combo step for a blow from this side: the chain's next step, else a step of the weapon's combo that comes from that side. */
    private int stepFor(Fighter me, Dir dir) {
        int n = me.combo.length;
        if (n == 0) return -1;
        if (me.comboNext >= 0) return me.comboNext % n;
        java.util.List<Integer> fits = new java.util.ArrayList<>();
        for (int i = 0; i < n; i++) if (dirOf(me, i) == dir) fits.add(i);
        return fits.isEmpty() ? random.nextInt(n) : fits.get(random.nextInt(fits.size()));
    }

    private void startAttack(int side, Kind kind, Dir dir, boolean feint, long t, long forceImpact) {
        Fighter me = f[side]; int fi = foeOf(side); Fighter foe = f[fi];
        if (swordGuard(me)) GuardNet.send(me.mob, 0, 0); // lower the sword guard to swing
        Kind calledKind = me.callKindNext;
        Dir calledSide = me.callSideNext;
        me.callKindNext = null;
        me.callSideNext = null;
        if (forceImpact < 0 && stance(me, t) == Stance.ATTACK) { // every blow while the call lasts (punishes and answers too), not only fresh ones
            if (calledSide == null && me.stanceSide != null) calledSide = me.stanceSide;
            if (calledKind == null && me.stanceKind == Kind.LIGHT) calledKind = Kind.LIGHT;
        }
        if (calledSide != null) dir = calledSide;
        if (calledKind != null) kind = calledKind;
        me.swingCall = calledKind;
        me.jumpAtk = forceImpact < 0 && cfg.jumpCombat && t < me.jumpArmUntil; // jump, then attack = a jump attack
        if (me.jumpAtk) {
            me.jumpArmUntil = 0;
            if (t >= me.jumpUntil) lift(me, t); // landed already: it hops into the blow, which lands on the way down
            ClayArena.LOGGER.info("Clay Arena: {} jump attacks ({} {})", me.viewer.name, kind, dir);
        }
        if (calledSide != null || calledKind != null) me.comboNext = -1; // the viewer's call starts its own chain, from its side
        boolean fresh = me.comboNext < 0;
        int step = stepFor(me, dir);
        me.want = target();
        if (fresh && step >= 0 && !me.epic.isEmpty() && calledSide == null && me.want >= 0) { // free to choose: opens with a blow that gets there
            int best = step, from = random.nextInt(me.epic.size());
            float well = 0;
            for (int i = -1; i < me.epic.size() && well < 2; i++) {
                int k = i < 0 ? step : (from + i) % me.epic.size();
                float[] a = turnFor(me, foe, me.epic.get(k), me.want);
                if (a != null && a[1] > well) { well = a[1]; best = k; }
            }
            step = best;
        }
        if (step >= 0 && calledSide != null && dirOf(me, step) != calledSide) step = me.epic.isEmpty() ? -1 : step; // no combo step from there: a plain swing from that side
        if (step >= 0) {
            if (me.comboNext < 0) me.comboLeft = me.combo.length; // a fresh chain: the whole combo
            me.comboNext = -1;
            dir = dirOf(me, step); // each swing comes from its own side
            if (me.comboLeft < me.combo.length && calledKind == null) kind = Kind.LIGHT; // follow-ups flow at once
            me.bcHitTick = me.epic.isEmpty() ? BetterCombat.hitTick(me.weaponStack, step, cfg) : me.epic.get(step).hitTick();
            if (!me.epic.isEmpty()) me.bcLength = me.epic.get(step).length();
        }
        me.comboStep = step;
        me.epicStep = me.epic.isEmpty() || step < 0 ? null : me.epic.get(step);
        me.dash = me.finisher = false;
        if (me.epicStep != null) {
            EpicFight.Step big = null;
            if (me.jumpAtk) big = me.moves.air();
            else if (me.dashNext) { big = me.moves.dash(); me.dash = big != null; }
            else if (calledSide != null && dir != calledSide) big = calledSide == Dir.TOP ? me.moves.top() : null;
            else if (kind == Kind.HEAVY && fresh && forceImpact < 0 && calledSide == null && !feint && me.moves.finisher() != null
                    && (foe.health < 0.25 * foe.maxHealth || random.nextDouble() < cfg.epicFinisherChance)) { big = me.moves.finisher(); me.finisher = true; }
            me.dashNext = false;
            if (big != null) { // after it the combo starts from its first blow
                me.epicStep = big;
                me.comboStep = me.combo.length - 1;
                dir = big.dir();
                me.bcHitTick = big.hitTick();
                me.bcLength = big.length();
            }
        }
        me.leap = false;
        me.state = State.WINDUP;
        me.kind = kind;
        me.attackDir = dir;
        me.impactAt = forceImpact >= 0 ? Math.max(t + 2, forceImpact) : t + windupOf(me, kind);
        me.animAt = me.impactAt - 3;
        me.bcAt = me.impactAt - swingWindup(me);
        me.bcSent = false;
        me.feintAt = feint && me.bcAt - 1 > t ? me.bcAt - 1 : -1; // a feint stops before the swing starts
        aim(me, foe);
        me.sweepDone = 0;
        me.swingHit.clear();
        me.bcSwing = false;
        if (me.feintAt < 0 && t >= me.bcAt) sendSwing(me, foe);
        me.mob.playSound(kind == Kind.HEAVY ? SoundEvents.PLAYER_ATTACK_STRONG : SoundEvents.PLAYER_ATTACK_WEAK, 0.4f, 1.6f);
        FxNet.surge(me.mob, me.impactAt - t, (kind == Kind.HEAVY ? cfg.heavyActiveTicks : cfg.lightActiveTicks) + 1, kind == Kind.HEAVY ? 1 : 0.8);
        if (forceImpact >= 0) return; // a clash swing: the foe is already swinging
        // a clash: answer with a blow timed to land on the very same tick (only when it can be swung in time)
        if (cfg.clashChance > 0 && (foe.state == State.IDLE || foe.state == State.RECOVERY) && random.nextDouble() < cfg.clashChance
                && gap(me, foe) <= tip(foe, me) + 0.05 * foe.mob.getBbHeight()) {
            // swing at once (or as late as its own timing allows) so the blade meets the other on the same tick
            long startAt = Math.max(t, me.impactAt - (swingWindup(foe) + 1));
            if (me.impactAt - startAt >= 3) {
                foe.plan = Plan.CLASH;
                foe.planDir = dir;
                foe.clashAt = startAt;
                foe.clashTarget = me.impactAt;
                foe.parryAt = -1;
                foe.dodgeAt = -1;
                return;
            }
        }
        // the defender's read: decided now, carried out after its reaction time (if that comes before the blow)
        foe.plan = Plan.NONE;
        foe.parryAt = -1;
        foe.dodgeAt = -1;
        if (foe.state == State.WINDUP && !foe.bcSent && foe.impactAt >= me.impactAt - 1 && random.nextDouble() < cfg.cancelToDefendChance) {
            foe.state = State.IDLE; // drops its own windup to answer the blow (For Honor: no trading into a faster hit)
            foe.feintAt = -1;
            foe.nextAttackAt = me.impactAt + 2;
        }
        boolean quick = false;
        if (foe.state == State.STAGGER && me.impactAt - t >= 3 && random.nextDouble() < cfg.quickRecoverChance) {
            // a quick reaction: back on guard in time to block even the punish after a parry
            foe.stateUntil = Math.min(foe.stateUntil, me.impactAt - 2);
            quick = true;
        }
        if (!foe.canDefend() && foe.state != State.WINDUP) {
            // stunned or staggered: only answers if back on their feet before the blow lands
            boolean back = (foe.state == State.STAGGER || foe.state == State.STUN || foe.state == State.DODGE)
                    && foe.stateUntil <= me.impactAt - 2;
            if (!back) return;
        }
        double roll = random.nextDouble();
        foe.incoming++;
        // the shorter weapon can't answer from out here: guard up and walk in
        boolean outreached = foe.reachH < me.reachH - 0.02 && gap(me, foe) > tip(foe, me);
        double block = cfg.blockChance + (t < foe.guardUntil ? foe.guardBonus : 0) + (foe.shield ? cfg.shieldBlockBonus : 0)
                + (outreached ? cfg.outreachedBlockBonus : 0);
        // the defender always reads the side the blow comes from (longer weapons are easier to read) and always
        // has time to raise the guard there: it goes for the parry, a dodge, or the block; a missed parry is a block
        double read = cfg.readPerReach * (me.reachH - 0.75);
        double parry = Math.max(0.05, Math.min(0.85, (outreached ? cfg.parryChance * 0.5 : cfg.parryChance) + read - (foe.shield ? 0.05 : 0)));
        double dodge = Math.max(0, cfg.dodgeChance - block * 0.1);
        // YOMIM: backing up and dodging out of the blow is the sure way not to get hit, so it comes first
        // when the blow is a real threat; a fumbled block (guard on the wrong side) takes the full hit
        if (quick || (foe.shield && foe.incoming == 1 && random.nextDouble() < cfg.shieldFirstBlockChance)) foe.plan = Plan.BLOCK;
        else if (roll < dodge) foe.plan = Plan.DODGE;
        else if (roll < dodge + parry) foe.plan = Plan.PARRY;
        else foe.plan = random.nextDouble() < cfg.blockMistakeChance ? Plan.WRONG : Plan.BLOCK;
        // "!block" / "!dodge": the viewer's call is the answer to every blow while it lasts
        if (stance(foe, t) == Stance.BLOCK) foe.plan = Plan.BLOCK;
        else if (stance(foe, t) == Stance.DODGE && foe.stanceDodges < cfg.stanceDodgeMax) { foe.plan = Plan.DODGE; foe.stanceDodges++; } // the legs tire
        foe.planDir = dir;
        // "!block left": the guard goes where the viewer said. The right side is a perfect block (a parry on the
        // right side, just off the timing); the wrong side lets the blow through
        if (stance(foe, t) == Stance.BLOCK && foe.stanceSide != null) {
            foe.planDir = foe.stanceSide;
            if (foe.stanceSide == dir) foe.plan = Plan.PARRY;
        }
        int lo = Math.max(0, cfg.reactionMinTicks), hi = Math.max(lo, cfg.reactionMaxTicks);
        int fit = (int) Math.max(0, me.impactAt - t - 2);
        int late = lo + random.nextInt(hi - lo + 1);
        if (foe.plan == Plan.DODGE && me.epicStep != null && !foe.epic.isEmpty()) late = Math.max(1, lo - 1); // a body needs longer to get away than a guard to come up
        foe.reactAt = t + Math.min(fit, late);
        if (!foe.canDefend()) foe.reactAt = Math.max(foe.reactAt, foe.stateUntil);
    }

    private void windup(int side, long t) {
        Fighter me = f[side]; int fi = foeOf(side); Fighter foe = f[fi];
        if (me.feintAt >= 0 && t >= me.feintAt) {
            feint(side, t);
            return;
        }
        if (!me.bcSent && me.feintAt < 0 && t >= me.bcAt) sendSwing(me, foe);
        if (t == me.animAt && (!me.bcSwing || battle && me.epicStep != null)) // (in a big fight those far from the camera are drawn without Epic Fight)
            Soldiers.playAttack(me.mob, foe.mob, me.weapon.thrust && me.attackDir == Dir.TOP ? "spear_thrust" : "sword_attack");
        if ((me.impactAt - t) % 3 == 0) telegraph(me, t);
        if (me.epicStep != null && me.bcSent && me.feintAt < 0) { // the blow counts from the very tick the drawn weapon gets there
            float[] now = EpicFight.playing(me.mob, me.epicStep);
            if (now != null && now[1] > me.epicStep.from()) me.impactAt = Math.min(me.impactAt, t);
            else if (now != null && t >= me.impactAt && t < me.bcAt + me.epicStep.length()) me.impactAt = t + 1;
        }
        if (t >= me.impactAt) {
            me.state = State.ACTIVE;
            me.activeEnd = me.impactAt + activeTicks(me);
            me.swings++;
            me.spent = me.viewer.strength; // carried by this blow; only spent if it lands (hit or block)
            me.unblockableSwing = me.unblockable > 0;
            if (me.unblockableSwing) me.unblockable--;
            me.mob.playSound(SoundEvents.PLAYER_ATTACK_SWEEP, 0.45f, me.kind == Kind.HEAVY ? 0.9f : 1.4f);
            BetterCombat.slash((ServerLevel) me.mob.level(), me.mob, me.weaponStack, me.attackDir, me.kind == Kind.HEAVY, me.weapon.thrust, reach(me), cfg);
            sweep(side, t);
        }
    }

    private void sendSwing(Fighter me, Fighter foe) {
        if (me.epicStep != null) { // the way it faces now is the way it swings
            face(me, foe.mob, true);
            me.heldYaw = me.mob.getYRot();
        }
        me.bcSent = true;
        if (me.epicStep != null) {
            EpicFight.play(me.mob, me.epicStep);
            me.bcSwing = true;
            return;
        }
        me.bcSwing = me.comboStep >= 0
                ? BetterCombat.swingStep(me.mob, me.weaponStack, me.comboStep, me.kind == Kind.HEAVY, cfg)
                : BetterCombat.swing(me.mob, me.weaponStack, me.attackDir, me.kind == Kind.HEAVY, me.weapon.thrust, cfg);
    }

    private void feint(int side, long t) {
        Fighter me = f[side]; int fi = foeOf(side); Fighter foe = f[fi];
        me.state = State.IDLE;
        me.feints++;
        me.feintAt = -1;
        if (foe.plan == Plan.PARRY && foe.parryAt >= 0 && foe.parryAt <= t + 5) {
            // the defender went for the parry and swung at nothing
            foe.state = State.RECOVERY;
            foe.stateUntil = t + cfg.heavyRecoveryTicks;
            foe.plan = Plan.NONE;
            foe.parryAt = -1;
            events.line(me.viewer.name + " FEINTS and baits the parry!", me.color);
            startAttack(side, Kind.LIGHT, Dir.values()[random.nextInt(3)], false, t);
        } else {
            foe.plan = Plan.NONE;
            foe.parryAt = -1;
            if (gap(me, foe) <= cfg.guardBreakRange * me.mob.getBbHeight() && random.nextBoolean()) {
                me.state = State.GUARD_BREAK;
                me.stateUntil = t + cfg.guardBreakWindupTicks;
            FxNet.surge(me.mob, cfg.guardBreakWindupTicks, 2, 0.6);
                foe.gbCounter = foe.canDefend() && random.nextDouble() < cfg.guardBreakCounterChance;
            } else {
                startAttack(side, Kind.LIGHT, other(me.attackDir), false, t);
            }
        }
    }

    /** One tick of the blade's arc: sample it and look for the first body part it touches. */
    private void sweep(int side, long t) {
        Fighter me = f[side]; int fi = foeOf(side); Fighter foe = f[fi];
        int active = Math.max(1, (int) (me.activeEnd - me.impactAt));
        double from = me.sweepDone, to = Math.min(1, (t - me.impactAt + 1) / (double) active);
        boolean first = from <= 0;
        me.sweepDone = to;
        if (me.epicStep != null) { // what the animation shows in this tick, in its own time
            float[] now = EpicFight.playing(me.mob, me.epicStep);
            from = now == null ? 0 : Math.max(me.epicStep.from(), now[0]);
            to = now == null ? -1 : Math.min(me.epicStep.to(), now[1]);
            me.activeEnd = now == null || now[1] >= me.epicStep.to() ? t + 1 : t + 2;
        }
        if (first) { // a light blow from the side can pass under a jumping foe
            me.grazed = false;
            me.passUnder = me.epicStep == null && cfg.jumpCombat && t < foe.jumpUntil && me.kind == Kind.LIGHT && me.attackDir != Dir.TOP && random.nextDouble() < cfg.jumpOverChance;
            if (me.passUnder) ClayArena.LOGGER.info("Clay Arena: {} jumps over {}'s blow", foe.viewer.name, me.viewer.name);
        }
        // every other enemy the blade passes through is hit too (weapons work by their hitbox, a greatsword
        // swing can hit several at once). They weren't watching this blow, so it lands clean (a dodge still slips it).
        for (int o = 0; o < f.length; o++) {
            Fighter x = f[o];
            if (o == fi || !foes(x, me) || x.down || me.epicStep == null && x.state == State.DODGE || me.swingHit.contains(o)) continue;
            if (cfg.multiHit) {
                Contact c = trace(me, x, from, to, me.epicStep == null ? powerReach(me) : 0); // more power, more of the crowd caught
                if (c != null) {
                    me.swingHit.add(o);
                    sideHit(side, o, c, t);
                }
            }
        }
        // a dodge is invulnerable while it lasts (YOMIM's dodge i-frames): the blade passes through nothing
        // with Epic Fight only the blade counts: a dodge or a jump has to get the body out of its way
        Contact hit = me.epicStep == null && foe.state == State.DODGE || me.passUnder || me.swingHit.contains(fi) ? null : trace(me, foe, from, to);
        if (hit == null && !me.grazed && foe.state != State.DODGE && Dances.on(foe.mob) && trace(me, foe, from, to, 0, false) != null) me.grazed = true;
        if (EpicFight.log && me.epicStep != null) check(me, foe, from, to, first, hit, t + 1 >= me.activeEnd);
        if (hit != null) {
            contact(side, hit, t);
        } else if (t + 1 >= me.activeEnd) {
            blowLog(me, foe, "MISS", t);
            me.state = State.RECOVERY;
            me.stateUntil = t + (me.kind == Kind.HEAVY ? cfg.heavyRecoveryTicks : cfg.lightRecoveryTicks) + 3;
            if (me.jumpAtk) { // a missed jump attack leaves it open
                me.stateUntil += cfg.jumpMissTicks;
                foe.nextAttackAt = Math.min(foe.nextAttackAt, t + 2);
                ClayArena.LOGGER.info("Clay Arena: {}'s jump attack misses, open", me.viewer.name);
            }
            me.nextAttackAt = me.stateUntil + 4;
            me.whiffs++;
            me.hitStreak = 0;
            if (me.swingCall == Kind.HEAVY && me.spent >= 1) { // a called heavy threw everything in, even into thin air
                double lost = Math.min(me.viewer.strength, me.spent);
                me.viewer.strength -= lost;
                if (lost >= 5) events.line(me.viewer.name + "'s HEAVY misses - " + Num.big(lost) + " power gone", me.color);
                ClayArena.LOGGER.info("Clay Arena: {}'s called heavy misses, {} power gone", me.viewer.name, Math.round(lost));
            }
            if (foe.state == State.DODGE) { // dodged: step back in and punish the whiff
                foe.nextAttackAt = Math.min(foe.nextAttackAt, foe.stateUntil + 1);
                foe.comboNext = -1;
            }
            chain(me, t);
            me.leap = false;
            disengage(me, t);
            foe.plan = Plan.NONE;
            if (me.grazed && Dances.on(foe.mob)) { // the body had just danced out of the way
                me.grazed = false;
                events.line(foe.viewer.name + " dances around " + me.viewer.name + "'s blow!", foe.color);
                ClayArena.LOGGER.info("Clay Arena dance: {} slips {}'s blow", foe.viewer.name, me.viewer.name);
            }
            if (me.spent >= 10 || foe.state == State.DODGE) events.line(me.viewer.name + "'s " + me.kind.name().toLowerCase() + " whiffs" + (foe.state == State.DODGE ? " - " + foe.viewer.name + " dodged!" : (me.spent >= 10 ? " (power kept)" : "")), me.color);
        }
    }

    private Contact trace(Fighter me, Fighter foe, double from, double to) { return trace(me, foe, from, to, 0); }

    /** grow: the blade reaches this share further, and its edge this much wider (power catching more of a crowd). */
    private Contact trace(Fighter me, Fighter foe, double from, double to, double grow) { return trace(me, foe, from, to, grow, Dances.on(foe.mob)); }

    /** dancing: the foe's body is where its dance has it at that moment, limb by limb; otherwise it stands upright. */
    private Contact trace(Fighter me, Fighter foe, double from, double to, double grow, boolean dancing) {
        if (me.epicStep != null) return traceEpic(me, foe, from, to, dancing);
        if (dancing && me.mob.position().distanceTo(foe.mob.position()) > reach(me) * (1 + grow) + 1.5 * foe.mob.getBbHeight()) return null; // far out of reach
        Mob m = me.mob;
        ServerLevel level = (ServerLevel) m.level();
        double h = m.getBbHeight();
        float yawRad = m.getYRot() * Mth.DEG_TO_RAD;
        Vec3 fwd = new Vec3(-Mth.sin(yawRad), 0, Mth.cos(yawRad));
        Vec3 right = new Vec3(-fwd.z, 0, fwd.x);
        Vec3 up = new Vec3(0, 1, 0);
        Body body = new Body(foe.mob, (me.weapon.edge + 0.3 * grow) * h);
        boolean thrust = me.weapon.thrust && me.attackDir == Dir.TOP;
        int steps = 6, points = 10;
        Vec3 tipLast = null;
        for (int s = 0; s <= steps; s++) {
            double frac = from + (to - from) * s / steps;
            Vec3 pivot;
            Vec3 dir;
            double len = h * me.reachH * (1 + grow); // Better Combat reach: the hit reaches past the drawn blade, as for players
            if (thrust) {
                pivot = m.position().add(0, 0.7 * h, 0).add(right.scale(0.08 * h));
                dir = fwd.add(0, -0.08, 0).normalize();
                len *= 0.35 + 0.65 * frac;
            } else if (me.attackDir == Dir.TOP) {
                double phi = Math.toRadians(Mth.lerp(frac, 115, -35));
                pivot = m.position().add(0, 0.82 * h, 0).add(right.scale(0.05 * h));
                dir = fwd.scale(Math.cos(phi)).add(up.scale(Math.sin(phi)));
            } else {
                // seen from the defender: LEFT comes from their left = the attacker's right side
                Vec3 sideV = me.attackDir == Dir.LEFT ? right : right.scale(-1);
                double theta = Math.toRadians(Mth.lerp(frac, 105, -105));
                double tilt = me.kind == Kind.HEAVY ? 0.12 : 0.2;
                pivot = m.position().add(0, 0.74 * h, 0);
                dir = fwd.scale(Math.cos(theta)).add(sideV.scale(Math.sin(theta))).add(0, -tilt, 0).normalize();
            }
            DanceBody posed = dancing ? Dances.body(foe.mob, s / (double) steps - 1) : null;
            double grip = h * me.weapon.arm * 0.8;
            for (int p = 0; p <= points; p++) {
                double r = grip + (len - grip) * p / points;
                if (r < grip) continue;
                Vec3 pt = pivot.add(dir.scale(r));
                Part touched = body.part(pt, posed);
                if (touched != null) return new Contact(touched, pt);
            }
            Vec3 tip = pivot.add(dir.scale(len));
            if (cfg.showSwingPath && (tipLast == null || tip.distanceToSqr(tipLast) > (0.04 * h) * (0.04 * h))) {
                level.sendParticles(new DustParticleOptions(me.color == ChatFormatting.RED ? new org.joml.Vector3f(1f, 0.31f, 0.31f) : new org.joml.Vector3f(0.31f, 0.5f, 1f), 0.15f), tip.x, tip.y, tip.z, 1, 0, 0, 0, 0);
                tipLast = tip;
            }
        }
        return null;
    }

    /** Test log: looks at the blow a second time, far finer and without the blade's thickness, and writes down how near it came. */
    private void check(Fighter me, Fighter foe, double from, double to, boolean first, Contact hit, boolean last) {
        double h = EpicFight.height(foe.mob);
        if (first) {
            me.epicNear = 99;
            ClayArena.LOGGER.info("[epic] {} starts {}: Epic Fight itself is at {}, the blow counts from {}", me.viewer.name, me.epicStep.name(), EpicFight.trace(me.mob), me.epicStep.from());
        }
        for (int s = 0; s <= 40; s++) {
            EpicFight.Shape body = EpicFight.body(foe.mob, s / 40.0);
            for (EpicFight.Blade b : EpicFight.blades(me.mob, me.epicStep, from + (to - from) * s / 40.0))
                for (int p = 0; p <= 40; p++) me.epicNear = Math.min(me.epicNear, body.gap(b.grip().lerp(b.tip(), p / 40.0)));
        }
        if (hit != null || last) ClayArena.LOGGER.info("[epic] {} {} {} {} with {} {}: {} nearest {} heights, apart {} heights, reach {}, foe {} up {}, along the blade {}", hit != null ? "HIT" : "MISS", me.viewer.name, me.kind, me.attackDir,
                me.weaponStack.getItem(), me.epicStep.name(), hit != null ? hit.part() : "-", String.format("%.3f", me.epicNear), String.format("%.2f", gap(me, foe) / h), String.format("%.2f", reach(me) / h),
                foe.state, String.format("%.2f", foe.mob.getY() - me.mob.getY()), String.format("%.2f", me.touchedBy));
    }

    /** Test log, one line per blow: weapon, move, light or heavy, side, how it ended, the foe's dodge during it (and its first tick), distance at the end in body heights, the part hit, its stun in ticks. */
    private void blowLog(Fighter me, Fighter foe, String end, long t) {
        if (!EpicFight.log || me.epicStep == null) return;
        long began = me.impactAt - me.epicStep.hitTick();
        boolean dodged = foe.dodgedAt >= began - 2;
        ClayArena.LOGGER.info("[blow],{},{},{},{},{},{},{},{},{}", net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(me.weaponStack.getItem()), me.epicStep.name(), me.kind, me.attackDir, end,
                dodged ? foe.dodgedHow : "-", dodged ? foe.dodgedAt - began : "", String.format(java.util.Locale.ROOT, "%.2f", gap(me, foe) / EpicFight.height(foe.mob)), end.equals("HIT") ? me.lastPart : ",");
    }

    private Dir dirOf(Fighter x, int step) { return x.epic.isEmpty() ? BetterCombat.dirOf(x.combo[step]) : x.epic.get(step).dir(); }

    private int activeTicks(Fighter x) {
        return x.epicStep != null ? x.epicStep.active() : x.kind == Kind.HEAVY ? cfg.heavyActiveTicks : cfg.lightActiveTicks;
    }

    /** Epic Fight: the drawn weapon, from the hand to the tip, against the drawn body. No reach beyond it, nothing by chance. */
    private Contact traceEpic(Fighter me, Fighter foe, double from, double to, boolean dancing) {
        if (to < from) return null; // its swing was cut short
        double h = EpicFight.height(foe.mob);
        if (me.mob.position().distanceTo(foe.mob.position()) > reach(me) * 1.6 + 2 * h) return null;
        Body upright = dancing ? new Body(foe.mob, me.weapon.edge * h, h) : null;
        List<EpicFight.Blade> before = null;
        int steps = 20, points = 26; // fine enough that a long, fast weapon never slips past an arm between two looks
        for (int s = 0; s <= steps; s++) {
            DanceBody posed = dancing ? Dances.body(foe.mob, s / (double) steps - 1) : null;
            EpicFight.Shape shape = dancing ? null : EpicFight.body(foe.mob, s / (double) steps);
            List<EpicFight.Blade> now = EpicFight.blades(me.mob, me.epicStep, from + (to - from) * s / steps);
            for (int i = 0; i < now.size(); i++) {
                EpicFight.Blade b = now.get(i);
                int[] count = new int[Part.values().length];
                Vec3[] at = new Vec3[count.length];
                Part most = null;
                double share = 0;
                for (int p = 0; p <= points; p++) {
                    Vec3 pt = b.grip().lerp(b.tip(), p / (double) points);
                    Part touched = shape != null ? shape.part(pt, me.weapon.edge) : upright.part(pt, posed);
                    if (touched == null) continue;
                    int k = touched.ordinal();
                    if (at[k] == null) {
                        at[k] = pt;
                        if (most == null) share = p / (double) points;
                    }
                    if (++count[k] > (most == null ? 0 : count[most.ordinal()])) { // touching two at once: the part it touches more of
                        most = touched;
                        share = p / (double) points;
                    }
                }
                if (most == null) continue;
                me.touchedAt = from + (to - from) * s / steps;
                me.touchedBy = share;
                Vec3 push = before == null || before.size() != now.size() ? null : b.grip().lerp(b.tip(), share).subtract(before.get(i).grip().lerp(before.get(i).tip(), share));
                return new Contact(most, at[most.ordinal()], push);
            }
            before = now;
        }
        return null;
    }

    /**
     * The defender's body, boxed per limb like YOMIM's body-part hitboxes and laid out like the model: head, torso,
     * both arms beside it and both legs under it, all turned with the body. Measured in body heights; the blade's
     * edge grows the boxes a little.
     */
    private static final class Body {
        final double cx, cz, y0, h, e, outer, half, dz;
        final double rx, rz, fx, fz;

        Body(Mob m, double edge) { this(m, edge, m.getBoundingBox().getYsize()); }

        /** tall: how high it is drawn (the collision box is lower). */
        Body(Mob m, double edge, double tall) {
            AABB bb = m.getBoundingBox();
            h = Math.max(0.05, tall);
            y0 = bb.minY;
            cx = (bb.minX + bb.maxX) / 2;
            cz = (bb.minZ + bb.maxZ) / 2;
            e = edge / h;
            outer = Math.max(0.25, bb.getXsize() / 2 / h * 1.05); // outside of the arms
            dz = Math.max(0.1, bb.getXsize() / 2 / h); // front to back: the collision box (the reach is measured to it)
            half = outer * 0.5; // torso half width (arms are as wide as half the torso, like the model)
            float yaw = m.yBodyRot * Mth.DEG_TO_RAD;
            fx = -Mth.sin(yaw);
            fz = Mth.cos(yaw);
            rx = -fz; // the body's own right
            rz = fx;
        }

        /** How far a point is from the nearest part, in body heights; 0 inside. */
        double gap(Vec3 p) {
            double ox = p.x - cx, oz = p.z - cz, x = (ox * rx + oz * rz) / h, z = (ox * fx + oz * fz) / h, y = (p.y - y0) / h, d = 99;
            double hz = Math.max(0.14, dz);
            for (double[] b : new double[][]{{0.14, 0.75, 1.02, hz}, {outer, 0.36, 0.76, dz}, {half, -0.02, 0.375, dz}}) {
                double gx = Math.max(0, Math.abs(x) - b[0]), gy = Math.max(0, Math.max(b[1] - y, y - b[2])), gz = Math.max(0, Math.abs(z) - b[3]);
                d = Math.min(d, Math.sqrt(gx * gx + gy * gy + gz * gz));
            }
            return d;
        }

        Part part(Vec3 p, DanceBody posed) {
            double ox = p.x - cx, oz = p.z - cz;
            double x = (ox * rx + oz * rz) / h, z = (ox * fx + oz * fz) / h, y = (p.y - y0) / h;
            if (posed != null) {
                int i = posed.part(x, y, z, e, Math.max(0, dz - 2 / 32.0));
                return i < 0 ? null : Part.values()[i];
            }
            if (in(x, y, z, -0.14, 0.14, 0.75, 1.02, -Math.max(0.14, dz), Math.max(0.14, dz), e)) return Part.HEAD;
            if (in(x, y, z, -half, half, 0.375, 0.76, -dz, dz, 0)) return Part.TORSO;
            if (in(x, y, z, half, outer, 0.36, 0.76, -dz, dz, e)) return Part.RIGHT_ARM;
            if (in(x, y, z, -outer, -half, 0.36, 0.76, -dz, dz, e)) return Part.LEFT_ARM;
            if (in(x, y, z, 0, half, -0.02, 0.375, -dz, dz, 0)) return Part.RIGHT_LEG;
            if (in(x, y, z, -half, 0, -0.02, 0.375, -dz, dz, 0)) return Part.LEFT_LEG;
            if (in(x, y, z, -half, half, 0.375, 0.76, -dz, dz, e)) return Part.TORSO;
            if (in(x, y, z, 0, half, -0.02, 0.375, -dz, dz, e)) return Part.RIGHT_LEG;
            if (in(x, y, z, -half, 0, -0.02, 0.375, -dz, dz, e)) return Part.LEFT_LEG;
            return null;
        }

        private static boolean in(double x, double y, double z, double x0, double x1, double y0, double y1, double z0, double z1, double e) {
            return x >= x0 - e && x <= x1 + e && y >= y0 - e && y <= y1 + e && z >= z0 - e && z <= z1 + e;
        }
    }

    /** The blade touched the defender: parry, block or hit. */
    private void contact(int side, Contact c, long t) {
        Fighter me = f[side]; int fi = foeOf(side); Fighter foe = f[fi];
        ServerLevel level = (ServerLevel) me.mob.level();
        Dir dir = me.attackDir;
        boolean dancing = Dances.on(foe.mob); // its hands are busy: what touches it, hits it
        boolean parried = !dancing && foe.canDefend() && foe.plan == Plan.PARRY && foe.planDir == dir && foe.parryAt >= 0
                && foe.parryAt <= t && foe.parryAt >= me.impactAt - cfg.parryWindowTicks;
        boolean blocked = !dancing && !parried && foe.canDefend() && foe.guard == dir && !me.unblockableSwing;
        // a perfect block: it went for the parry on the right side, just off the timing
        boolean perfect = blocked && foe.plan == Plan.PARRY && foe.planDir == dir;
        foe.plan = Plan.NONE;
        foe.parryAt = -1;
        int recovery = me.kind == Kind.HEAVY ? cfg.heavyRecoveryTicks : cfg.lightRecoveryTicks;
        if (parried) {
            foe.parries++;
            FxNet.surge(foe.mob, 1, 4, 0.9);
            FxNet.surge(me.mob, 0, 0, 0);
            EpicFight.act(foe.mob, EpicFight.Act.PARRIES);
            EpicFight.act(me.mob, EpicFight.Act.PARRIED);
            me.state = State.STAGGER;
            me.stateUntil = t + cfg.parryStaggerTicks;
            foe.guaranteed = cfg.parryPunish;
            // the parrier strikes back at once (no recovery), and the attacker's built-up power is gone
            if (foe.state == State.RECOVERY) foe.state = State.IDLE;
            foe.nextAttackAt = t + 1;
            foe.comboNext = -1;
            double lost = me.viewer.strength * Math.max(0, Math.min(1, cfg.parryPowerLoss));
            if (me.swingCall == Kind.LIGHT) lost = me.viewer.strength * Math.max(0, Math.min(1, cfg.blockPowerLoss)); // a called light risks little: a parry takes only a block's share
            if (lost >= 5) events.line(me.viewer.name + " loses " + Num.big(lost) + " power to the parry", me.color);
            me.viewer.strength -= lost;
            if (me.swingCall != null) ClayArena.LOGGER.info("Clay Arena: {}'s called {} is parried, loses {} power", me.viewer.name, me.swingCall.name().toLowerCase(java.util.Locale.ROOT), Math.round(lost));
            if (!BetterCombat.present()) Soldiers.playAttack(foe.mob, me.mob, "sword_attack");
            level.sendParticles(ParticleTypes.ENCHANTED_HIT, c.point.x, c.point.y, c.point.z, 14, 0.02, 0.02, 0.02, 0.08);
            level.sendParticles(ParticleTypes.CRIT, c.point.x, c.point.y, c.point.z, 10, 0.02, 0.02, 0.02, 0.08);
            level.sendParticles(ParticleTypes.END_ROD, c.point.x, c.point.y, c.point.z, 4, 0.01, 0.01, 0.01, 0.03);
            level.sendParticles(ParticleTypes.ELECTRIC_SPARK, c.point.x, c.point.y, c.point.z, 6, 0.01, 0.01, 0.01, 0.06);
            me.hitStreak = 0;
            foe.mob.playSound(SoundEvents.ANVIL_LAND, 0.5f, 1.9f);
            events.line(foe.viewer.name + " PARRIES " + me.viewer.name + "'s " + me.kind.name().toLowerCase() + "!", foe.color);
        } else if (blocked) {
            foe.blocks++;
            FxNet.surge(foe.mob, 1, 3, 0.45);
            me.state = State.STUN;
            me.stateUntil = t + (me.kind == Kind.HEAVY ? cfg.heavyBlockStunTicks : cfg.lightBlockStunTicks);
            Soldiers.shieldBlock(foe.mob);
            EpicFight.act(foe.mob, EpicFight.Act.BLOCKED);
            level.sendParticles(ParticleTypes.ELECTRIC_SPARK, c.point.x, c.point.y, c.point.z, 10, 0.015, 0.015, 0.015, 0.06);
            level.sendParticles(ParticleTypes.CRIT, c.point.x, c.point.y, c.point.z, 4, 0.01, 0.01, 0.01, 0.04);
            level.sendParticles(ParticleTypes.SMOKE, c.point.x, c.point.y, c.point.z, 3, 0.01, 0.01, 0.01, 0.01);
            me.hitStreak = 0;
            // a block lets a little through (weapon 30%, shield 10%), and the attacker's built-up power is gone
            double share = foe.shield ? cfg.shieldBlockDamage : cfg.weaponBlockDamage;
            double through = ((me.kind == Kind.HEAVY ? cfg.heavyDamage : cfg.lightDamage) + me.spent) * me.weaponMult * foe.armorMult
                    * (t < me.damageUntil ? me.damageMult : 1) * galaxyDamage(me) * Math.max(0, share);
            foe.lastBy = foe.lastFoe = me;
            me.hardest = Math.max(me.hardest, through);
            chip(fi, through);
            // power knocked off by the block: a block 10%, a perfect block 50% (a parry takes it all)
            double lost = me.viewer.strength * Math.max(0, Math.min(1, perfect ? cfg.perfectBlockPowerLoss : cfg.blockPowerLoss));
            // a called light keeps its power on a guard, a called heavy threw it all in
            if (me.swingCall == Kind.LIGHT) lost = 0;
            else if (me.swingCall == Kind.HEAVY) lost = Math.max(lost, Math.min(me.viewer.strength, me.spent));
            if (lost >= 5) events.line(foe.viewer.name + (perfect ? " PERFECT BLOCKS" : " BLOCKS") + " - " + me.viewer.name + " loses " + Num.big(lost) + " power", foe.color);
            else if (me.swingCall == Kind.LIGHT && me.spent >= 5) events.line(foe.viewer.name + " BLOCKS - " + me.viewer.name + "'s light keeps its power", foe.color);
            me.viewer.strength -= lost;
            if (me.swingCall != null) ClayArena.LOGGER.info("Clay Arena: {}'s called {} is blocked, loses {} power, keeps {}", me.viewer.name, me.swingCall.name().toLowerCase(java.util.Locale.ROOT), Math.round(lost), Math.round(me.viewer.strength));
            // answer right away (once); "!block" always answers, so turtling up trades back instead of only eating chip
            if (!me.riposting && (stance(foe, t) == Stance.BLOCK || random.nextDouble() < cfg.riposteChance)) {
                foe.nextAttackAt = Math.min(foe.nextAttackAt, t + 3);
                foe.neutralUntil = 0;
                foe.riposting = true;
            } else {
                disengage(foe, t); // the exchange is over: both back out of reach
            }
        } else {
            boolean counter = foe.state == State.WINDUP || foe.state == State.GUARD_BREAK;
            double base = me.kind == Kind.HEAVY ? cfg.heavyDamage : cfg.lightDamage;
            double part = switch (c.part) {
                case HEAD -> cfg.headMultiplier * cfg.headCritMultiplier; // a headshot is always a critical hit
                case TORSO -> cfg.torsoMultiplier;
                case LEFT_ARM, RIGHT_ARM -> cfg.armsMultiplier;
                case LEFT_LEG, RIGHT_LEG -> cfg.legsMultiplier;
            };
            double dmg = (base + me.spent) * part * me.weaponMult * foe.armorMult * (t < me.damageUntil ? me.damageMult : 1) * galaxyDamage(me) * (counter ? 1.15 : 1)
                    * (me.leap ? cfg.leapCritMultiplier : 1);
            me.hits++;
            if (c.part == Part.HEAD) me.headHits++;
            // the victim is interrupted
            foe.state = State.STUN;
            int stun = stun(foe, me.kind, c.part, t);
            foe.stateUntil = t + stun;
            foe.feintAt = -1;
            level.sendParticles(ParticleTypes.CRIT, c.point.x, c.point.y, c.point.z, 7, 0.015, 0.015, 0.015, 0.05);
            level.sendParticles(ParticleTypes.SWEEP_ATTACK, c.point.x, c.point.y, c.point.z, 1, 0, 0, 0, 0);
            if (c.part == Part.HEAD) {
                level.sendParticles(ParticleTypes.CRIT, c.point.x, c.point.y, c.point.z, 8, 0.02, 0.02, 0.02, 0.07);
                level.sendParticles(ParticleTypes.ENCHANTED_HIT, c.point.x, c.point.y, c.point.z, 6, 0.02, 0.02, 0.02, 0.06);
            }
            FxNet.surge(foe.mob, 0, 0, 0); // whatever it was doing is over
            struck(me, foe, c, me.kind == Kind.HEAVY || me.leap, stun);
            hurt(fi, side, dmg);
            boolean impact = cfg.impactFrames && dmg >= cfg.impactDamage;
            if (impact) impact(me, foe, c.point, dmg, c.part);
            else if (dmg >= cfg.impactDamage) shock(me, foe, c.point, dmg);
            powerKnock(side, fi, me.spent); // after the impact frame's own throw, so the power decides how hard
            if (me.finisher && cfg.epicLaunch > 0 && foe.fly == null && !foe.down) fling(fi, foe.mob.position().subtract(me.mob.position()), cfg.epicLaunch); // a finisher sends it flying
            spend(me);
            me.hitStreak++;
            foe.hitStreak = 0;
            boolean crit = c.part == Part.HEAD || counter || me.leap || me.spent >= cfg.critPower;
            GuardNet.hit(foe.mob, c.part.ordinal(), crit ? 1 : 0); // the hit indicator lights that limb
            if ((crit || me.hitStreak >= 2) && t - lastMoment >= cfg.momentCooldownTicks) {
                // a big moment: slow motion, like the knockout
                lastMoment = t;
                if (!impact) slowMoMs = cfg.momentSlowMotionMs;
                level.sendParticles(ParticleTypes.END_ROD, c.point.x, c.point.y, c.point.z, 4, 0.01, 0.01, 0.01, 0.015); // small white glint (the vanilla FLASH was far too big)
                level.sendParticles(ParticleTypes.TOTEM_OF_UNDYING, c.point.x, c.point.y, c.point.z, 10, 0.03, 0.03, 0.03, 0.15);
                events.line(me.hitStreak >= 2 ? me.viewer.name + " COMBO x" + me.hitStreak + "!" : me.viewer.name + (me.leap ? " lands the LEAPING CRIT!" : c.part == Part.HEAD ? " lands a CRITICAL HEADSHOT!" : " lands a CRITICAL HIT!"), me.color);
            }
            String how = me.unblockableSwing && foe.guard == dir ? " SMASHES THROUGH the guard" : counter ? " counter-hits" : " hits";
            if (me.spent >= 10 || c.part == Part.HEAD || me.kind == Kind.HEAVY || counter)
                events.line(me.viewer.name + how + (how.endsWith("guard") ? " into the " : " the ") + c.part.word + (me.spent >= 10 ? " with a powered blow!" : ""), me.color);
        }
        if (!parried) {
            int extra = me.state == State.STUN ? 0 : recovery;
            if (me.state != State.STUN) {
                me.state = State.RECOVERY;
                me.stateUntil = t + extra;
            }
        }
        int lo = Math.max(1, cfg.attackIntervalMinTicks), hi = Math.max(lo, cfg.attackIntervalMaxTicks);
        if (!me.guaranteed) me.nextAttackAt = Math.max(me.nextAttackAt, me.stateUntil + pace(me, lo + random.nextInt(hi - lo + 1)));
        blowLog(me, foe, parried ? "PARRIED" : perfect ? "PERFECT_BLOCK" : blocked ? "BLOCKED" : "HIT", t);
        // the blade bites and stops there for a moment, instead of swinging on through the foe
        if (!parried && me.epicStep != null && me.touchedAt >= 0) EpicFight.hold(me.mob, Math.min(me.epicStep.to(), me.touchedAt + 0.02), blocked ? cfg.hitHoldBlock : me.kind == Kind.HEAVY || me.leap ? cfg.hitHoldHeavy : cfg.hitHoldLight);
        me.clashStreak = 0;
        foe.clashStreak = 0;
        if (parried) me.comboNext = -1; // a parry breaks the chain
        else chain(me, t);
        me.leap = false;
        disengage(me, t);
    }

    /** How long this hit stuns: by the part it touched, and shorter for every further one in a row. */
    private int stun(Fighter x, Kind kind, Part part, long t) {
        x.stunRow = t - x.stunnedAt <= cfg.stunMemoryTicks ? x.stunRow + 1 : 0;
        x.stunnedAt = t;
        double by = part == Part.HEAD ? cfg.headStun : part.arm() ? cfg.armsStun : part.leg() ? cfg.legsStun : cfg.torsoStun;
        return (int) Math.max(1, Math.round((kind == Kind.HEAVY ? cfg.heavyHitStunTicks : cfg.lightHitStunTicks) * Math.max(0, by) * Math.pow(Math.min(1, Math.max(0, cfg.stunDecay)), x.stunRow)));
    }

    /** A spell has touched somebody there: sparks at that spot, the part gives way, and the first touch interrupts. */
    void spellHit(int victim, Vec3 at, Vec3 way, boolean first) {
        Fighter x = f[victim];
        if (!fighting || winner >= 0 || x.down || x.casting) return;
        ServerLevel level = (ServerLevel) x.mob.level();
        long t = level.getServer().getTickCount();
        level.sendParticles(ParticleTypes.CRIT, at.x, at.y, at.z, 10, 0.02, 0.02, 0.02, 0.07);
        level.sendParticles(ParticleTypes.ENCHANTED_HIT, at.x, at.y, at.z, 10, 0.02, 0.02, 0.02, 0.07);
        Part part = EpicFight.on() && !x.epic.isEmpty() && !Dances.on(x.mob) ? EpicFight.body(x.mob, 1).part(at, 0.15) : null;
        if (part == null) {
            double up = (at.y - x.mob.getY()) / EpicFight.height(x.mob);
            part = up > 0.75 ? Part.HEAD : up > 0.36 ? Part.TORSO : random.nextBoolean() ? Part.LEFT_LEG : Part.RIGHT_LEG;
        }
        GuardNet.hit(x.mob, part.ordinal(), 0);
        if (!first || x.fly != null || cfg.spellStunTicks <= 0) {
            EpicFight.nudge(x.mob, part, way, cfg.hitPose * 0.6);
            return;
        }
        x.mob.playSound(SoundEvents.PLAYER_ATTACK_STRONG, 0.6f, 1.1f);
        if (x.state != State.STAGGER) x.state = State.STUN;
        x.stateUntil = Math.max(x.stateUntil, t + cfg.spellStunTicks);
        x.plan = Plan.NONE;
        x.feintAt = -1;
        EpicFight.struck(x.mob, part, false, way, cfg.spellStunTicks, cfg.hitPose);
    }

    /** The hit animation: the part gives way with the blade, and a little away from the attacker. */
    private void struck(Fighter me, Fighter foe, Contact c, boolean hard, int stun) {
        Vec3 away = foe.mob.position().subtract(me.mob.position()).multiply(1, 0, 1).normalize();
        Vec3 blade = c.push == null ? Vec3.ZERO : c.push.multiply(1, 0, 1).normalize();
        EpicFight.struck(foe.mob, c.part, hard, away.scale(0.6).add(blade), stun, cfg.hitPose);
        me.lastPart = c.part.name() + "," + stun;
    }

    /** The blade also caught an enemy it wasn't aimed at: a clean hit (share of the damage and power), no parry or block. */
    private void sideHit(int side, int victim, Contact c, long t) {
        Fighter me = f[side], foe = f[victim];
        ServerLevel level = (ServerLevel) me.mob.level();
        double base = me.kind == Kind.HEAVY ? cfg.heavyDamage : cfg.lightDamage;
        double part = switch (c.part) {
            case HEAD -> cfg.headMultiplier;
            case TORSO -> cfg.torsoMultiplier;
            case LEFT_ARM, RIGHT_ARM -> cfg.armsMultiplier;
            case LEFT_LEG, RIGHT_LEG -> cfg.legsMultiplier;
        };
        double dmg = (base + me.spent) * part * me.weaponMult * foe.armorMult * (t < me.damageUntil ? me.damageMult : 1) * galaxyDamage(me)
                * Math.max(0, cfg.multiHitShare);
        foe.state = State.STUN;
        int stun = stun(foe, me.kind, c.part, t);
        foe.stateUntil = Math.max(foe.stateUntil, t + stun);
        foe.plan = Plan.NONE;
        foe.feintAt = -1;
        level.sendParticles(ParticleTypes.CRIT, c.point.x, c.point.y, c.point.z, 7, 0.015, 0.015, 0.015, 0.05);
        level.sendParticles(ParticleTypes.SWEEP_ATTACK, c.point.x, c.point.y, c.point.z, 1, 0, 0, 0, 0);
        FxNet.surge(foe.mob, 0, 0, 0);
        struck(me, foe, c, false, stun);
        GuardNet.hit(foe.mob, c.part.ordinal(), 0);
        hurt(victim, side, dmg);
        if (dmg >= cfg.impactDamage) shock(me, foe, c.point, dmg);
        powerKnock(side, victim, me.spent * Math.max(0, cfg.multiHitShare));
        me.hits++;
        events.line(me.viewer.name + "'s swing also catches " + foe.viewer.name + "!", me.color);
    }

    /**
     * Knockback from the power behind a clean hit: past 10 likes a little push, just enough to see the hit
     * land, growing with the power up to a throw across the arena that smashes the wall (see ArenaConfig knock*).
     */
    private void powerKnock(int side, int victim, double power) {
        Fighter me = f[side], x = f[victim];
        // the threshold in power: 10 likes' worth (a like gives strengthPerTap power before any boost)
        double min = Math.max(1e-3, cfg.knockLikes * Math.max(1e-3, cfg.strengthPerTap));
        if (power <= min) return;
        // one smooth curve: a little shove just past 10 likes, a throw across the arena for a huge stack
        double s = Math.min(Math.max(0, cfg.knockMax), Math.max(0, cfg.knockGrowth) * Math.log10(power / min));
        Vec3 away = x.mob.position().subtract(me.mob.position()).multiply(1, 0, 1);
        away = away.lengthSqr() < 1e-8 ? new Vec3(1, 0, 0) : away.normalize();
        PowerTerrain.hit(this, (ServerLevel) x.mob.level(), x.mob.position(), away, power, false);
        if (x.down || winner >= 0) { // knocked out by it: the ragdoll flies further the more power was behind it
            x.blown = away.scale(0.3 + 0.6 * s);
            if (s >= cfg.knockSmashFrom && center != null) { // still smashes the wall where the body flies to
                Vec3 d = away;
                ClayArena.later(5, () -> wallBurst(x.mob, d, power));
            }
            return;
        }
        knockApply(victim, away, s, true);
        // the wave: whoever it flies into gets half of it, and passes half on again
        long t = x.mob.getServer().getTickCount();
        int id = ++chainSeq;
        me.chainId = id; // never knocked back by its own victim
        startChain(x, id, s, t);
        x.knockPower = power;
        ClayArena.LOGGER.info("Clay Arena: {}'s {} power knocks {} back, strength {}", me.viewer.name, Math.round(power), x.viewer.name, String.format("%.2f", s));
    }

    /** Pushes or throws a fighter with this strength (see ArenaConfig knock*); a hit may smash the wall, a chained knock only thumps it. */
    private void knockApply(int victim, Vec3 away, double s, boolean hit) {
        Fighter x = f[victim];
        if (s < cfg.knockThrowFrom) {
            // a push: the hit's own small push is part of it, so a weapon's knockback and this never add up past the cap
            double k = cfg.knockThrowFrom <= 0 ? 1 : s / cfg.knockThrowFrom; // 0 .. 1
            double want = (cfg.knockPushMin + (cfg.knockPushMax - cfg.knockPushMin) * k) * x.mob.getBbHeight() / 1.8;
            double have = x.push.dot(away);
            if (want > have) x.push = x.push.add(away.scale(want - Math.max(0, have)));
            double cap = cfg.knockPushMax * x.mob.getBbHeight() / 1.8;
            if (x.push.length() > cap) x.push = x.push.normalize().scale(cap);
        } else {
            fling(victim, away, s);
            if (!hit || s < cfg.knockSmashFrom) x.softWall = true; // reaches the wall with a thump, no smash
            else x.smashBonus = cfg.knockSmashDamage * s;
        }
    }

    private int chainSeq;

    private void startChain(Fighter x, int id, double s, long t) {
        x.chainId = id;
        x.chainS = s;
        x.chainUntil = t + (x.fly != null ? 60 : 12);
    }

    /**
     * Knockback chains: a soldier being knocked back that runs into another hands it half its knockback
     * (no damage), and that one passes half on again, so a big hit rolls through a crowd like a wave. Everyone is moved
     * once per chain, and it stops once the push gets too small to see.
     */
    private void chainTick(long t) {
        if (cfg.knockChainShare <= 0) return;
        for (int i = 0; i < f.length; i++) {
            Fighter x = f[i];
            if (x.chainS <= 0) continue;
            Vec3 moving = x.fly != null ? x.fly : x.push;
            if (t > x.chainUntil || x.down || moving.lengthSqr() < 1e-6) {
                x.chainS = 0;
                x.knockPower = 0;
                continue;
            }
            double pass = x.chainS * cfg.knockChainShare;
            if (pass < cfg.knockChainMin) continue;
            Vec3 p = x.mob.position();
            // swept along this tick's path: a thrown soldier moves further per tick than it is wide
            double ox = x.mob.xo, oz = x.mob.zo, sx = p.x - ox, sz = p.z - oz, sl = sx * sx + sz * sz;
            for (int j = 0; j < f.length; j++) {
                Fighter y = f[j];
                if (j == i || y.down || y.chainId == x.chainId || !y.mob.isAlive()) continue;
                Vec3 q = y.mob.position();
                double u = sl < 1e-9 ? 1 : Math.max(0, Math.min(1, ((q.x - ox) * sx + (q.z - oz) * sz) / sl));
                double cx = ox + sx * u, cz = oz + sz * u;
                double dx = q.x - cx, dz = q.z - cz, touch = Math.max(0.3 * x.mob.getBbHeight(), (x.mob.getBbWidth() + y.mob.getBbWidth()) * 0.75);
                if (dx * dx + dz * dz > touch * touch || Math.abs(q.y - p.y) > Math.max(x.mob.getBbHeight(), y.mob.getBbHeight())) continue;
                Vec3 away = new Vec3(dx, 0, dz);
                Vec3 dir = moving.multiply(1, 0, 1).normalize().scale(0.7).add(away.lengthSqr() < 1e-8 ? Vec3.ZERO : away.normalize().scale(0.3));
                dir = dir.lengthSqr() < 1e-8 ? moving.multiply(1, 0, 1).normalize() : dir.normalize();
                knockApply(j, dir, pass, false);
                startChain(y, x.chainId, pass, t);
                y.knockPower = x.knockPower * cfg.knockChainShare;
                y.mob.playSound(SoundEvents.PLAYER_ATTACK_KNOCKBACK, 0.6f, 1.1f);
                ClayArena.LOGGER.info("Clay Arena: knockback wave {}: {} knocks {} back, strength {}", x.chainId, x.viewer.name, y.viewer.name, String.format("%.2f", pass));
            }
        }
    }

    /** How much further and wider a swing reaches other enemies with this much power behind it. */
    private double powerReach(Fighter me) {
        double min = Math.max(1e-3, cfg.knockLikes * Math.max(1e-3, cfg.strengthPerTap));
        if (me.spent <= min) return 0;
        return Math.min(Math.max(0, cfg.multiHitPowerMax), Math.max(0, cfg.multiHitPowerGrowth) * Math.log10(me.spent / min));
    }

    /** The wall bursts where a knocked-out body flies into it (the same look as a thrown fighter's smash, no damage). */
    private void wallBurst(Mob m, Vec3 dir, double power) {
        if (m.level() == null || center == null) return;
        ServerLevel level = (ServerLevel) m.level();
        Vec3 from = m.position().add(0, m.getBbHeight() * 0.5, 0);
        var hit = level.clip(new net.minecraft.world.level.ClipContext(from, from.add(dir.scale(radius * 2 + 4)),
                net.minecraft.world.level.ClipContext.Block.COLLIDER, net.minecraft.world.level.ClipContext.Fluid.NONE, m));
        if (hit.getType() == net.minecraft.world.phys.HitResult.Type.MISS) return;
        Vec3 at = hit.getLocation();
        FxNet.smash(m, at, dir, 1.5);
        if (at.subtract(center).horizontalDistance() > radius - 2) ripple(level, at, Math.max(0.45, PowerTerrain.shield(power)), 1); // not for a rock or a tree in the field
        if (at.subtract(center).horizontalDistance() > radius - 2) GodWand.mark(level, this, at, GodWand.MARK_BODY, Math.max(0.45, PowerTerrain.shield(power)), dir);
        PowerTerrain.hit(this, level, at.subtract(dir.scale(0.2)), dir, power, true);
        var mid = net.minecraft.core.BlockPos.containing(at.add(dir.scale(0.3)));
        if (!Cracks.hit(level, at, dir, 0.65, true)) {
        int id = 0x5D000000 + random.nextInt(1 << 20) * 32, n = 0;
        for (var p : net.minecraft.core.BlockPos.betweenClosed(mid.offset(-1, -1, -1), mid.offset(1, 1, 1))) {
            int off = p.distManhattan(mid);
            if (off <= 2 && !level.getBlockState(p).isAir()) level.destroyBlockProgress(id + n++, p.immutable(), Mth.clamp(9 - off * 3, 1, 9));
        }
        }
        level.playSound(null, at.x, at.y, at.z, SoundEvents.MACE_SMASH_GROUND_HEAVY, net.minecraft.sounds.SoundSource.HOSTILE, 1.4f, 0.7f);
        level.playSound(null, at.x, at.y, at.z, SoundEvents.GENERIC_EXPLODE.value(), net.minecraft.sounds.SoundSource.HOSTILE, 0.8f, 1.4f);
        ClayArena.LOGGER.info("Clay Arena: a knockout smashes the wall");
    }

    /** A clean hit for a huge amount: the impact frame on every screen, blown away from the attacker. */
    void impact(Fighter me, Fighter foe, Vec3 at, double dmg, Part part) {
        Vec3 away = foe.mob.position().subtract(me.mob.position()).multiply(1, 0, 1);
        // in a battle blows this big can come every second: the whole screen only flashes now and then
        long tick = foe.mob.level().getGameTime();
        if (!battle || tick - lastFrame >= cfg.rvbImpactEverySeconds * 20L) {
        lastFrame = tick;
        FxNet.impact(foe.mob, at, away.lengthSqr() < 1e-8 ? new Vec3(1, 0, 0) : away.normalize(), dmg,
                cfg.shatter ? part.ordinal() : -1, cfg.shatter && foe.down);
        }
        foe.mob.playSound(SoundEvents.MACE_SMASH_GROUND_HEAVY, 1f, 0.8f);
        double far = cfg.impactFling * (1 + 0.25 * Math.max(0, Math.log10(Math.max(1, dmg / Math.max(1, cfg.impactDamage)))));
        foe.blown = (away.lengthSqr() < 1e-8 ? new Vec3(1, 0, 0) : away.normalize()).scale(0.3 + 0.6 * far);
        if (!foe.down) fling(indexOf(foe), away, far);
        shock(me, foe, at, Math.max(dmg, me.spent));
        slowMoMs = cfg.impactSlowMotionMs;
        impact = true;
    }

    private long shockAt = -1000, ringAt = -1000;

    /**
     * The blast of a huge hit runs on past the victim and into the shield, harder with the damage and from 10,000 on all the way around. It does not need the body to get there:
     * such a hit mostly knocks out, and the ragdoll only exists on the clients.
     */
    private void shock(Fighter me, Fighter foe, Vec3 at, double power) {
        if (center == null || !cfg.godShield) return;
        ServerLevel level = (ServerLevel) foe.mob.level();
        long t = level.getGameTime();
        if (battle && t < shockAt + 4) return; // a crowd of strong soldiers: not a ring for every blow
        shockAt = t;
        Vec3 dir = foe.mob.position().subtract(me.mob.position()).multiply(1, 0, 1), p = at.subtract(center).multiply(1, 0, 1);
        dir = dir.lengthSqr() < 1e-8 ? new Vec3(1, 0, 0) : dir.normalize();
        double r = GodWand.wall(this), b = p.dot(dir), way = Math.max(0, -b + Math.sqrt(Math.max(0, b * b - p.lengthSqr() + r * r)));
        Vec3 there = at.add(dir.scale(way));
        double hard = Math.max(0.5, PowerTerrain.shield(power));
        boolean blade = me.weaponStack.is(net.minecraft.tags.ItemTags.SWORDS) || me.weaponStack.is(net.minecraft.tags.ItemTags.AXES);
        Vec3 slant = blade ? new Vec3(-dir.z, random.nextDouble() * 1.6 - 0.8, dir.x) : dir; // a cut runs across, a blunt blow goes straight in
        ClayArena.later(way > 8 ? 2 : 1, () -> {
            ripple(level, there, hard, 1.2);
            GodWand.mark(level, this, there.add(0, 1, 0), blade ? GodWand.MARK_CUT : GodWand.MARK_BLOW, hard, slant);
        });
        ClayArena.LOGGER.info("Clay Arena: the blast of a {} hit reaches the shield {} blocks on, strength {}", Math.round(power), String.format("%.1f", way), String.format("%.2f", hard));
    }

    /** What a soldier leaves on the shield who is thrown into it. */
    private void stain(Fighter x, Vec3 way, double hard) {
        if (center != null) GodWand.mark((ServerLevel) x.mob.level(), this, x.mob.position().add(0, x.mob.getBbHeight() * 0.5, 0), GodWand.MARK_BODY, hard, way);
    }

    /** Lights the shield; all the way around at most every two seconds, so that a blow's blast and the body it throws are one big ring and a small one. */
    private void ripple(ServerLevel level, Vec3 at, double hard, double speed) {
        if (center == null) return;
        long t = level.getGameTime();
        if (hard > 1) {
            if (t < ringAt + 40) hard = 0.6;
            else ringAt = t;
        }
        GodWand.shield(level, this, at, hard, speed);
    }

    /** An Epic Fight duel hardly rests between two exchanges; battles keep their own beat. */
    private int pace(Fighter me, int ticks) {
        return me.epic.isEmpty() || battle ? ticks : (int) Math.round(ticks * Math.max(0, cfg.epicPace));
    }

    /** An exchange is over (no combo step follows): back out of reach and wait a moment before stepping in again. */
    private void disengage(Fighter me, long t) {
        me.riposting = false;
        if (me.comboNext >= 0 || me.guaranteed) return;
        int lo = Math.max(0, cfg.neutralMinTicks), hi = Math.max(lo, cfg.neutralMaxTicks);
        me.neutralUntil = t + pace(me, lo + random.nextInt(hi - lo + 1));
        me.nextAttackAt = Math.max(me.nextAttackAt, me.neutralUntil);
        // YOMIM in and out: once the exchange is done, step straight back out instead of standing there to be countered
        if (random.nextDouble() < cfg.stepOutChance) me.stepOutUntil = Math.max(me.stepOutUntil, t + cfg.stepOutTicks);
    }

    /** Better Combat combos: after a swing (hit, block or whiff) the next step of the chain follows as the animation ends. */
    private void chain(Fighter me, long t) {
        if (me.comboStep < 0 || me.combo.length < 2 || me.guaranteed) {
            me.comboNext = -1;
            return;
        }
        if (me.comboLeft > 1 && random.nextDouble() < cfg.comboContinueChance) {
            me.comboLeft--;
            me.comboNext = (me.comboStep + 1) % me.combo.length;
            me.comboSteps++;
            long animEnd = me.impactAt + Math.max(1, me.bcLength - me.bcHitTick);
            if (me.state == State.RECOVERY) me.stateUntil = Math.min(me.stateUntil, animEnd);
            me.nextAttackAt = Math.max(me.stateUntil, animEnd) + cfg.comboGapTicks;
        } else {
            me.comboNext = -1;
        }
    }

    /** Both blows land on the same tick: the blades meet, nobody is hurt, and each side's power is halved. */
    private void clash(long t, Fighter a, Fighter b) {
        ServerLevel level = (ServerLevel) a.mob.level();
        Vec3 mid = a.mob.position().add(b.mob.position()).scale(0.5).add(0, a.mob.getBbHeight() * 0.7, 0);
        Fighter[] pair = {a, b};
        for (Fighter x : pair) {
            x.swings++;
            x.viewer.strength = x.viewer.strength * 0.5;
            x.clashStreak++;
            x.clashes++;
            FxNet.surge(x.mob, 1, 5, 0.9);
            x.state = State.STUN;
            x.stateUntil = t + cfg.clashStunTicks;
            x.plan = Plan.NONE;
            x.parryAt = -1;
            x.comboNext = -1;
            x.nextAttackAt = x.stateUntil + 2 + random.nextInt(6);
            disengage(x, t);
            BetterCombat.slash(level, x.mob, x.weaponStack, x.attackDir, x.kind == Kind.HEAVY, x.weapon.thrust, reach(x), cfg);
        }
        level.sendParticles(ParticleTypes.ELECTRIC_SPARK, mid.x, mid.y, mid.z, 20, 0.02, 0.02, 0.02, 0.1);
        level.sendParticles(ParticleTypes.CRIT, mid.x, mid.y, mid.z, 16, 0.02, 0.02, 0.02, 0.1);
        level.sendParticles(ParticleTypes.LAVA, mid.x, mid.y, mid.z, 4, 0.01, 0.01, 0.01, 0.0);
        level.sendParticles(ParticleTypes.END_ROD, mid.x, mid.y, mid.z, 4, 0.01, 0.01, 0.01, 0.015); // small white glint, not the big FLASH
        for (Fighter x : pair) x.hitStreak = 0;
        level.playSound(null, mid.x, mid.y, mid.z, SoundEvents.ANVIL_LAND, net.minecraft.sounds.SoundSource.HOSTILE, 0.6f, 1.6f);
        int streak = a.clashStreak;
        events.line("CLASH" + (streak > 1 ? " x" + streak : "") + "! Both blows meet - power halved", ChatFormatting.GOLD);
    }

    /** The blow landed: it uses up hitPowerSpend of the power it carried (they hold on to their power through their attacks; it was all of it). */
    private void spend(Fighter me) {
        double share = me.swingCall == Kind.HEAVY ? 1 : Math.max(0, Math.min(1, cfg.hitPowerSpend)); // a called heavy throws it all in
        me.viewer.strength = Math.max(0, me.viewer.strength - me.spent * share);
        if (me.swingCall != null) ClayArena.LOGGER.info("Clay Arena: {}'s called {} hits with {} power, keeps {}", me.viewer.name, me.swingCall.name().toLowerCase(java.util.Locale.ROOT), Math.round(me.spent), Math.round(me.viewer.strength));
    }

    private void guardBreak(int side, long t) {
        Fighter me = f[side]; int fi = foeOf(side); Fighter foe = f[fi];
        double h = me.mob.getBbHeight();
        int lo = Math.max(1, cfg.attackIntervalMinTicks);
        if (gap(me, foe) > cfg.guardBreakRange * h) {
            me.state = State.RECOVERY;
            me.stateUntil = t + 10;
            me.nextAttackAt = me.stateUntil + lo;
            return;
        }
        if (foe.gbCounter && foe.canDefend()) {
            foe.gbCounter = false;
            me.state = State.STUN;
            me.stateUntil = t + 12;
            me.nextAttackAt = me.stateUntil + lo;
            foe.mob.playSound(SoundEvents.SHIELD_BLOCK, 0.6f, 1.3f);
            events.line(foe.viewer.name + " counters the guard break", foe.color);
            return;
        }
        foe.gbCounter = false;
        foe.state = State.STAGGER;
        foe.stateUntil = t + cfg.guardBreakStaggerTicks;
        foe.plan = Plan.NONE;
        foe.feintAt = -1;
        Vec3 shove = foe.mob.position().subtract(me.mob.position()).multiply(1, 0, 1);
        if (shove.lengthSqr() > 1e-8) foe.push = foe.push.add(shove.normalize().scale(cfg.knockbackStrength * h / 1.8 * 1.3));
        me.state = State.IDLE;
        me.guaranteed = true;
        me.nextAttackAt = t + 3;
        me.mob.playSound(SoundEvents.PLAYER_ATTACK_KNOCKBACK, 0.6f, 1.0f);
        events.line(me.viewer.name + " GUARD BREAKS " + foe.viewer.name + "!", me.color);
    }

    // ---- the defender ---------------------------------------------------------------------------------

    private void react(Fighter me, Fighter foe, long t) {
        if (me.plan == Plan.CLASH && me.clashAt >= 0 && t >= me.clashAt) {
            me.clashAt = -1;
            me.plan = Plan.NONE;
            if (foe.state == State.WINDUP && foe.impactAt == me.clashTarget && foe.feintAt < 0
                    && (me.state == State.IDLE || me.state == State.RECOVERY)) {
                startAttack(indexOf(me), Kind.LIGHT, me.planDir, false, t, me.clashTarget);
            }
            return;
        }
        if (me.reactAt >= 0 && t >= me.reactAt) {
            me.reactAt = -1;
            boolean incoming = foe.state == State.WINDUP && t < foe.impactAt;
            if (incoming && me.canDefend()) {
                switch (me.plan) {
                    case PARRY -> {
                        me.guard = me.planDir;
                        // where the parry lands: in the window, or a little early (then it is just a block)
                        // the parry's timing (longer weapons are easier to time); a miss comes up early: then it is a block
                        double timing = cfg.parryTimingChance + cfg.readPerReach * (foe.reachH - 0.75);
                        long at = random.nextDouble() < timing ? foe.impactAt - random.nextInt(cfg.parryWindowTicks + 1)
                                : foe.impactAt - cfg.parryWindowTicks - 1 - random.nextInt(3);
                        me.parryAt = Math.max(t, at);
                        if (swordGuard(me)) {
                            // bring the sword across the body just before the blow, like the old sword block
                            final Fighter self = me;
                            int hold = (int) (foe.impactAt - me.parryAt) + 4;
                            final int gd = me.planDir.ordinal();
                            ClayArena.later((int) Math.max(0, me.parryAt - t - 2), () -> GuardNet.send(self.mob, hold, gd));
                        } else {
                            final Fighter self = me;
                            final Dir pd = me.planDir;
                            ClayArena.later((int) Math.max(0, me.parryAt - t - me.bcHitTick),
                                    () -> {
                                        if (self.epic.isEmpty()) BetterCombat.swing(self.mob, self.weaponStack, pd, true, false, cfg);
                                        else EpicFight.guard(self.mob, 8, pd.ordinal()); // the shield side parries with the weapon up
                                    });
                        }
                    }
                    case BLOCK -> {
                        me.guard = me.planDir;
                        if (swordGuard(me)) GuardNet.send(me.mob, (int) (foe.impactAt - t) + 3, me.planDir.ordinal());
                    }
                    case DODGE -> me.dodgeAt = Math.max(t, foe.epicStep == null || me.epic.isEmpty() ? foe.impactAt - 3 : Math.max(foe.bcAt, foe.impactAt - cfg.epicDodgeLead));
                    case WRONG -> me.guard = other(me.planDir);
                    default -> { }
                }
            }
        }
        if (me.dodgeAt >= 0 && t >= me.dodgeAt) {
            me.dodgeAt = -1;
            if (me.canDefend()) {
                me.dodges++;
                ((ServerLevel) me.mob.level()).sendParticles(ParticleTypes.POOF, me.mob.getX(), me.mob.getY() + 0.05, me.mob.getZ(), 4, 0.05, 0.01, 0.05, 0.01);
                me.sideStep = random.nextDouble() < cfg.sideStepShare;
                me.stepSide = random.nextBoolean() ? 1 : -1;
                if (stance(me, t) == Stance.DODGE && me.stanceEvade != null) { // "!dodge left|right|back"; +1 = its right
                    me.sideStep = me.stanceEvade != Evade.BACK;
                    me.stepSide = me.stanceEvade == Evade.LEFT ? -1 : 1;
                }
                me.state = State.DODGE;
                EpicFight.Act how = me.sideStep ? me.stepSide > 0 ? EpicFight.Act.STEP_RIGHT : EpicFight.Act.STEP_LEFT : random.nextDouble() < 0.35 ? EpicFight.Act.ROLL_BACK : EpicFight.Act.STEP_BACK;
                if (!me.epic.isEmpty() && foe.epicStep != null && foe.state == State.WINDUP && random.nextDouble() < cfg.epicDodgeRead) { // reads the swing: the way that leaves its path
                    boolean called = stance(me, t) == Stance.DODGE && me.stanceEvade != null;
                    EpicFight.Act[] back = {EpicFight.Act.STEP_BACK, EpicFight.Act.ROLL_BACK};
                    EpicFight.Act[] ways = called ? me.sideStep ? new EpicFight.Act[0] : back // the way the viewer called
                            : new EpicFight.Act[]{EpicFight.Act.STEP_LEFT, EpicFight.Act.STEP_RIGHT, EpicFight.Act.STEP_BACK, EpicFight.Act.ROLL_BACK};
                    long lead = foe.impactAt - t;
                    int least = ways.length == 0 ? 0 : EpicFight.touches(foe.mob, me.mob, foe.epicStep, foe.weapon.edge, how, lead);
                    for (int i = 0, from = random.nextInt(4); i < ways.length && least > 0; i++) {
                        EpicFight.Act w = ways[(from + i) % ways.length];
                        int n = EpicFight.touches(foe.mob, me.mob, foe.epicStep, foe.weapon.edge, w, lead);
                        if (n < least) { least = n; how = w; }
                    }
                    me.sideStep = how == EpicFight.Act.STEP_LEFT || how == EpicFight.Act.STEP_RIGHT;
                    if (me.sideStep) me.stepSide = how == EpicFight.Act.STEP_LEFT ? -1 : 1;
                }
                EpicFight.act(me.mob, how);
                me.dodgedAt = t;
                me.dodgedHow = how.name();
                // the i-frames cover the whole blow (its active ticks), like YOMIM's 6-tick dodge
                long blowEnd = foe.state == State.WINDUP ? foe.impactAt + activeTicks(foe) + 1 : t;
                me.stateUntil = Math.max(t + Math.max(3, cfg.dodgeTicks), blowEnd);
                if (!me.sideStep && random.nextDouble() < cfg.leapChance) {
                    me.leapPending = true;
                    if (stance(me, t) == Stance.DODGE) me.riposting = true; // "!dodge": the leap back in still comes
                    me.nextAttackAt = Math.min(me.nextAttackAt, me.stateUntil + 1);
                    me.neutralUntil = 0;
                } else {
                    // otherwise it ends out of reach: stay out a moment before stepping back in
                    me.stepOutUntil = Math.max(me.stepOutUntil, me.stateUntil + cfg.stepOutTicks / 2);
                }
                me.plan = Plan.NONE;
                FxNet.surge(me.mob, 2, me.stateUntil - t - 2, 0.55);
            }
        }
        if (me.parryAt >= 0 && t == me.parryAt && me.canDefend() && !BetterCombat.present()) {
            Soldiers.playAttack(me.mob, foe.mob, "sword_attack");
        }
        if (me.state == State.IDLE && foe.state != State.WINDUP && me.reactAt < 0 && t % 25 == (indexOf(me) * 12) % 25
                && random.nextDouble() < 0.35) {
            me.guard = Dir.values()[random.nextInt(3)]; // idle guard shuffle
        }
    }

    // ---- shared ---------------------------------------------------------------------------------------

    /** Damage from an attack or a gift (smite); sets the winner on a knockout. */
    public void hurt(int victim, int attacker, double dmg) {
        Fighter d = f[victim];
        if (!fighting || winner >= 0 || !(dmg > 0) || d.down || d.casting) return;
        dmg = Num.ok(dmg, 0);
        d.peakHealth = Math.max(d.peakHealth, d.maxHealth);
        d.health -= dmg;
        d.lastBy = attacker >= 0 ? f[attacker] : null;
        if (attacker >= 0 && attacker != victim) d.lastFoe = f[attacker];
        if (attacker >= 0 && attacker != victim) f[attacker].hardest = Math.max(f[attacker].hardest, dmg);
        loseOverheal(d);
        ServerLevel level = (ServerLevel) d.mob.level();
        level.broadcastDamageEvent(d.mob, attacker >= 0 ? d.mob.damageSources().mobAttack(f[attacker].mob) : d.mob.damageSources().magic());
        if (attacker >= 0) {
            Mob a = f[attacker].mob;
            // like YOMIM: every hit gives the same small vanilla push (0.4 for a player), scaled to the soldier's size
            double kb = cfg.knockbackStrength * d.mob.getBbHeight() / 1.8;
            Vec3 away = d.mob.position().subtract(a.position()).multiply(1, 0, 1);
            if (kb > 0 && away.lengthSqr() > 1e-8) d.push = d.push.add(away.normalize().scale(kb));
            if (away.lengthSqr() > 1e-8) d.blown = away.normalize().scale(0.3);
        }
        if (dmg >= 15) d.mob.playSound(SoundEvents.PLAYER_ATTACK_CRIT, 0.6f, 1.2f);
        if (d.order != null) disturbed(d);
        if (d.afraid != null && attacker >= 0 && f[attacker] == d.afraid) brave(d, level.getServer().getTickCount(), "is cornered by the blow and fights back");
        if (d.health <= 0) knockedOut(d);
    }

    /** Damage through a block: no flinch, flash or knockback; can still knock out. */
    private void chip(int victim, double dmg) {
        Fighter d = f[victim];
        if (!fighting || winner >= 0 || !(dmg > 0) || d.down || d.casting) return;
        dmg = Num.ok(dmg, 0);
        d.peakHealth = Math.max(d.peakHealth, d.maxHealth);
        d.health -= dmg;
        loseOverheal(d);
        if (d.health <= 0) knockedOut(d);
    }

    /** Out of the fight; the match is won once a whole team is down. */
    private void knockedOut(Fighter d) {
        d.health = 0;
        d.down = true;
        // beaten by a test soldier: a real viewer keeps everything
        Fighter by = d.lastFoe != null && d.lastFoe != d ? d.lastFoe : f.length == 2 ? f[f[0] == d ? 1 : 0] : null;
        if (by != null && by.viewer.id.startsWith("test:") && !d.viewer.id.startsWith("test:")) d.spared = true;
        // a fallen soldier's power is gone, the power from likes too, every mode, linked to Discord or not
        if (!d.spared && !(battle && ffa && cfg.extractionKeepPower)) { // hit by a test spell: a real viewer keeps it
            if (d.viewer.strength >= 1) ClayArena.LOGGER.info("Clay Arena: {} falls, {} power gone", d.viewer.name, Math.round(d.viewer.strength));
            d.viewer.strength = 0;
        }
        d.awe = 0;
        if (battle) return; // Rvb counts it and brings them back
        if (!ffa && standing(d.team) == 0 && !(castle && d.team == 1)) {
            winner = 1 - d.team;
            logStats();
        }
        else events.line(d.viewer.name + " is OUT!", d.color);
    }

    /** Spacing check: how far apart the leaders stand while both wait (in units of the longer reach), sampled every tick. */
    private double idleGapSum;
    private int idleGapN, idleInReach, allTicks, hugTicks;

    private void sampleSpacing() {
        Fighter a = f[0], b = f[1];
        if (!a.down && !b.down) {
            allTicks++;
            if (gap(a, b) < 0.55 * Math.min(tip(a, b), tip(b, a))) hugTicks++; // touching distance, any state
        }
        if (a.down || b.down || a.state != State.IDLE || b.state != State.IDLE || a.stepping || b.stepping) return;
        double longest = Math.max(tip(a, b), tip(b, a)), shortest = Math.min(tip(a, b), tip(b, a));
        if (longest <= 0) return;
        double g = gap(a, b) / longest;
        if (g > 2.5) return; // still walking in from the gates
        idleGapSum += g;
        idleGapN++;
        if (gap(a, b) < shortest) idleInReach++; // both could hit: no spacing
    }

    /** True while this fighter is in the step-out part of the in-and-out footwork. */
    public boolean steppingOut(int i, long t) {
        return t < f[i].stepOutUntil;
    }

    /** One log line per fighter at the end, for tuning: swings, hits, blocks, parries, dodges, whiffs, and the waiting gap. */
    public void logStats() {
        StringBuilder sb = new StringBuilder("Clay Arena duel stats:");
        for (Fighter x : f) sb.append(String.format(" [%s sw%d hit%d blk%d par%d dod%d whf%d]", x.viewer.name, x.swings, x.hits, x.blocks, x.parries, x.dodges, x.whiffs));
        if (idleGapN > 0) sb.append(String.format(" waiting gap %.2f x longer reach, both in reach %d%% of the time", idleGapSum / idleGapN, 100 * idleInReach / idleGapN));
        if (allTicks > 0) sb.append(String.format(", hugging %d%% of the fight", 100 * hugTicks / allTicks));
        for (Fighter x : f) if (caster(x)) sb.append(" [caster ").append(x.viewer.name).append("]");
        ClayArena.LOGGER.info(sb.toString());
    }

    /** Overheal that is lost is gone for good: only new roses add more. */
    private void loseOverheal(Fighter d) {
        double base = Math.max(1, cfg.fighterMaxHealth);
        if (d.maxHealth > base) d.maxHealth = Math.max(base, d.health);
    }

    /** Overheal from a picked-up piece: past full health, like a rose. */
    public void overheal(int side, double amount) {
        Fighter x = f[side];
        x.health += amount;
        x.maxHealth = Math.max(x.maxHealth, x.health);
        ServerLevel level = (ServerLevel) x.mob.level();
        level.sendParticles(ParticleTypes.HEART, x.mob.getX(), x.mob.getY() + x.mob.getBbHeight(), x.mob.getZ(), 3, 0.08, 0.05, 0.08, 0.01);
    }

    public void heal(int side, double amount) {
        Fighter x = f[side];
        x.health += amount;
        if (x.health > x.maxHealth) x.health = x.maxHealth;
        ServerLevel level = (ServerLevel) x.mob.level();
        level.sendParticles(ParticleTypes.HEART, x.mob.getX(), x.mob.getY() + x.mob.getBbHeight(), x.mob.getZ(), 5, 0.08, 0.05, 0.08, 0.01);
        level.sendParticles(ParticleTypes.HAPPY_VILLAGER, x.mob.getX(), x.mob.getY() + x.mob.getBbHeight() * 0.5, x.mob.getZ(), 6, 0.1, 0.15, 0.1, 0.0);
    }

    public void giant(int side, double mult, long until) {
        Fighter x = f[side];
        x.giantMult = Math.max(1, mult);
        x.giantUntil = until;
        Soldiers.attribute(x.mob, Attributes.SCALE, x.baseScale * x.giantMult);
    }

    private void expire(Fighter x, long t) {
        if (x.giantMult != 1 && t >= x.giantUntil) {
            x.giantMult = 1;
            Soldiers.attribute(x.mob, Attributes.SCALE, x.baseScale);
        }
    }

    private void mirror(Fighter x) {
        var attr = x.mob.getAttribute(Attributes.MAX_HEALTH);
        if (attr != null && Math.abs(attr.getBaseValue() - x.maxHealth) > 1e-3) attr.setBaseValue(x.maxHealth);
        if (x.health > 0) x.mob.setHealth((float) Math.max(0.01, Math.min(x.health, x.maxHealth)));
    }

    /** The attack indicator: sparks on the side the blow comes from; heavies burn; a flash marks the parry moment. */
    private void telegraph(Fighter me, long t) {
        Mob m = me.mob;
        ServerLevel level = (ServerLevel) m.level();
        float yawRad = m.getYRot() * Mth.DEG_TO_RAD;
        Vec3 fwd = new Vec3(-Mth.sin(yawRad), 0, Mth.cos(yawRad));
        Vec3 right = new Vec3(-fwd.z, 0, fwd.x);
        double w = m.getBbWidth() * 1.1, h = m.getBbHeight();
        Vec3 base = m.position().add(fwd.scale(m.getBbWidth() * 0.6));
        Vec3 p = switch (me.attackDir) {
            case LEFT -> base.add(right.scale(w)).add(0, h * 0.7, 0);
            case RIGHT -> base.add(right.scale(-w)).add(0, h * 0.7, 0);
            case TOP -> base.add(0, h * 1.15, 0);
        };
        level.sendParticles(ParticleTypes.ELECTRIC_SPARK, p.x, p.y, p.z, me.kind == Kind.HEAVY ? 3 : 2, 0.006, 0.006, 0.006, 0.0);
        if (me.kind == Kind.HEAVY) level.sendParticles(ParticleTypes.SMALL_FLAME, p.x, p.y, p.z, 1, 0.005, 0.005, 0.005, 0.0);
        if (me.impactAt - t <= cfg.parryWindowTicks) level.sendParticles(ParticleTypes.END_ROD, p.x, p.y, p.z, 1, 0, 0, 0, 0);
    }

    /** After the bell too: the winners' name tags keep counting power and the multiplier while they collect. */
    public void refreshLabels() {
        for (Fighter x : f) if (!x.down && x.mob.isAlive()) label(x);
    }

    /** Whose power number shows (null: everyone's). In Red vs Blue it comes and goes with the health bar. */
    java.util.function.Predicate<Fighter> power;

    /** Likes came in for this fighter: the number moves in the same tick. */
    void powerNow(int i) { if (i >= 0 && i < f.length && !f[i].down && f[i].mob.isAlive() && (power == null || power.test(f[i]))) label(f[i]); }

    private void label(Fighter x) {
        var name = Look.name(x.viewer, x.viewer.name, x.color, true);
        // the power number on the line under the bar, always shown (the guard/attack symbols were for testing)
        if (power != null && !power.test(x)) {
            x.mob.setCustomName(name);
            return;
        }
        name.append(Component.literal(" +" + Num.big(Math.max(0, x.viewer.strength))).withStyle(ChatFormatting.GOLD));
        if (x.viewer.tapBoost > 1) name.append(Component.literal(" x" + Match.times(x.viewer.tapBoost)).withStyle(ChatFormatting.YELLOW));
        x.mob.setCustomName(name);
    }

    private void move(Fighter me, Fighter foe, long t) {
        Mob m = me.mob;
        double h = m.getBbHeight();
        m.getNavigation().stop();
        m.getMoveControl().strafe(0f, 0f);
        Vec3 to = foe.mob.position().subtract(m.position()).multiply(1, 0, 1);
        double g = to.length();
        if (g < 1e-4) return;
        Vec3 fwd = to.scale(1 / g), side = new Vec3(-fwd.z, 0, fwd.x);
        if (!me.epic.isEmpty() && !(me.leap && !me.dash && me.state == State.WINDUP)) {
            Vec3 own = EpicFight.motion(m);
            if (own != null) { // in a move only the animation's own steps move the body, nothing glides on top
                double in = own.dot(fwd), room = g - Math.max(0.55 * EpicFight.height(m), 0.7 * tip(me, foe)); // at the weapon's reach, not chest to chest
                if (in > 0 && in > room) own = own.subtract(fwd.scale(in - Math.max(0, room))); // not through the foe
                if (own.lengthSqr() > 1e-10) m.move(MoverType.SELF, own);
                return;
            }
            if (me.state == State.WINDUP || me.state == State.ACTIVE) return;
        }
        if (me.state == State.DODGE) {
            if (!me.epic.isEmpty()) return; // over already: the step itself has carried it
            m.move(MoverType.SELF, me.sideStep ? side.scale(0.15 * h * me.stepSide).add(fwd.scale(-0.03 * h)) : fwd.scale(-0.13 * h));
            return;
        }
        double tip = tip(me, foe);
        if (me.state == State.WINDUP && me.leap) {
            int L = Math.max(1, me.leapTicks);
            double i0 = Math.min(L, t - me.leapStart), i1 = Math.min(L, i0 + 1);
            double hgt = me.dash ? 0 : cfg.leapHeight * h;
            double y0 = 4 * hgt * (i0 / L) * (1 - i0 / L), y1 = 4 * hgt * (i1 / L) * (1 - i1 / L);
            double fwdStep = i0 < L ? Math.min(me.leapDist / L, Math.max(0, g - (tip - 0.1 * h))) : 0;
            m.move(MoverType.SELF, fwd.scale(fwdStep).add(0, y1 - y0, 0));
            return;
        }
        if (me.state == State.WINDUP && g > tip - 0.04 * h) {
            // step into the blow, like a player does, so a swing started at full reach lands
            m.move(MoverType.SELF, fwd.scale(Math.min(footwork(me) * h * 1.8, g - (tip - 0.08 * h))));
            return;
        }
        double foeTip = tip(foe, me);
        me.stepping = false;
        if (t < me.holdUntil && !me.guaranteed && t >= me.gbUntil
                && (me.state == State.IDLE || me.state == State.RECOVERY || me.state == State.STUN || me.state == State.STAGGER)) {
            holdGround(me, t); // focusing: out of the crowd, even straight after being hit
            return;
        }
        if (me.afraid != null && !me.afraid.down && !me.guaranteed && t >= me.gbUntil && (me.state == State.IDLE || me.state == State.RECOVERY || me.state == State.STUN || me.state == State.STAGGER)) {
            // lost its nerve: drifts slowly out of the big power holder's reach, facing it the whole time
            Fighter from = me.afraid;
            Vec3 off = m.position().subtract(from.mob.position()).multiply(1, 0, 1);
            double d = off.length(), keep = tip(from, me) + cfg.resolveKeepH * h;
            boolean other = battle && foe != from; // in a battle it takes on somebody else, well away from that one
            if (!other) face(m, from.mob, true);
            if ((d >= keep || d < 1e-4) && !other) return; // out of its reach: watching it
            Vec3 back = d < 1e-4 ? Vec3.ZERO : off.scale(1 / d);
            if (d >= keep || d < 1e-4) { } // (other foe: the usual footwork below)
            else if (cornered(me, back)) { brave(me, t, "has nowhere left to go and fights"); }
            else {
                if (other) face(m, from.mob, true);
                m.move(MoverType.SELF, back.scale(Math.min(footwork(me) * h * cfg.resolveDriftSpeed, keep - d)));
                return;
            }
        }
        if ((me.state == State.RECOVERY || me.state == State.STUN) && g < Math.max(tip, foeTip) + cfg.spacingMargin * h
                && t >= me.gbUntil && !me.guaranteed && me.comboNext < 0 && !foe.guaranteed) {
            // after a blow: back-step out of the foe's reach again
            m.move(MoverType.SELF, fwd.scale(-footwork(me) * h * cfg.backStepSpeed));
            return;
        }
        if (me.state == State.WINDUP && g < tip * 0.8) {
            m.move(MoverType.SELF, fwd.scale(-footwork(me) * h * 1.2)); // never chest to chest
            return;
        }
        if (me.state != State.IDLE) return;
        double step = footwork(me) * h;
        if (battle && me.lootTarget == null && !me.guaranteed && t >= me.gbUntil && foe.afraid != me && (g > tip + 1.5 * h || Math.abs(foe.mob.getY() - m.getY()) > 0.6)) {
            // a group of friends: first to each other, from there they take on the same enemy
            Fighter with = me.mention != null && !foes(me.mention, me) && gap(me, me.mention) > 3.5 * h ? me.mention : foe;
            run(me, with.mob.position(), cfg.rvbRunSpeed * (me.mention != null ? 1.3 : 1), t); // across the field to them, up or down the slope
            return;
        }
        if (terrain && !battle && me.lootTarget == null && !me.guaranteed && t >= me.gbUntil && foe.afraid != me && (g > 0.5 * h && Math.abs(foe.mob.getY() - m.getY()) > 0.6 || hidden(me, foe, t))) {
            run(me, foe.mob.position(), cfg.rvbRunSpeed, t); // one of them is up on a hill, or something stands between them
            return;
        }
        if (me.lootTarget != null && !me.guaranteed && t >= me.gbUntil) {
            if (terrain) { // (up and down the slopes, round the rocks)
                run(me, me.lootTarget, cfg.rvbRunSpeed * 1.2, t);
                return;
            }
            // going for dropped gear: straight to it, faster than footwork
            Vec3 d = me.lootTarget.subtract(m.position()).multiply(1, 0, 1);
            double len = d.length();
            if (len > 1e-3) {
                m.move(MoverType.SELF, d.scale(Math.min(len, step * cfg.lootRunSpeed) / len));
                face(m, me.lootTarget);
            }
            return;
        }
        // spacing, from YOMIM's in-and-out footwork: wait out of reach, step in to strike, step back out.
        // know both reaches; wait outside the foe's reach AND barely outside your own until you attack
        double want = Math.max(tip + cfg.ownReachMargin * h, foeTip + cfg.spacingMargin * h);
        boolean caster = caster(me);
        boolean stepIn = me.guaranteed || me.nextAttackAt - t <= cfg.stepInTicks;
        Stance myStance = stance(me, t);
        if (myStance == Stance.ATTACK) stepIn = true; // "!attack": straight in
        else if (turtling(me, foe, t)) stepIn = false; // turtling: no walking in
        if (t < me.stareUntil) stepIn = false; // two big power holders: the stare-down first
        if (foe.afraid == me && myStance != Stance.ATTACK && !me.guaranteed && g > tip) {
            face(m, foe.mob, true);
            return; // a big power holder stands its ground and lets the one backing away go: it comes back or not
        }
        if (focusing(foe, t)) { // the foe just started to focus: a stare-down first, it gets its moment
            stepIn = false;
            want = Math.max(want, tip + (cfg.holdMarginH + 0.4) * foe.mob.getBbHeight());
        }
        if (caster) {
            // a spellcaster (scrolls or a spell book) keeps as far out of the foe's reach as it can, well inside its spell range
            want = Math.max(want, Math.min(cfg.casterRangeH * h * cfg.casterRangeShare, foeTip + cfg.casterGapH * h));
            if (!me.guaranteed && me.viewer.nextCast - t < cfg.casterHoldTicks + 20) stepIn = false; // a spell is coming: no walking in
        }
        if (!stepIn && t < me.stepOutUntil) {
            want = Math.max(tip, foeTip) + (cfg.spacingMargin + cfg.stepOutMargin) * h; // stepping out of both reaches
            step *= cfg.backStepSpeed;
        }
        if (t < me.gbUntil) {
            want = cfg.guardBreakRange * h * 0.85;
            stepIn = true;
        } else if (stepIn) {
            want = tip - 0.07 * h;
        }
        if (stepIn && g > want + 0.02 * h) {
            me.stepping = true;
            step *= cfg.stepInSpeed;
        }
        if (!me.epic.isEmpty() && !battle && !stepIn && t < me.neutralUntil && g < 0.8 * foeTip && foe.state != State.WINDUP && foe.state != State.ACTIVE) {
            me.state = State.DODGE; // the exchange is over and they stand too close: a real step back out
            me.sideStep = false;
            EpicFight.act(m, EpicFight.Act.STEP_BACK);
            me.stateUntil = t + 6;
            return;
        }
        if (!stepIn && t < me.neutralUntil && g > foeTip && random.nextDouble() < cfg.neutralSideStepChance) {
            me.state = State.DODGE; // a quick side step while sizing each other up
            me.sideStep = true;
            me.stepSide = random.nextBoolean() ? 1 : -1;
            EpicFight.act(m, me.stepSide > 0 ? EpicFight.Act.STEP_RIGHT : EpicFight.Act.STEP_LEFT);
            me.stateUntil = t + 5;
            return;
        }
        if (t >= me.circleFlip) {
            me.circle = random.nextBoolean() ? 1 : -1;
            me.circleFlip = t + 25 + random.nextInt(40);
        }
        Vec3 v;
        if (g > want + 0.05 * h) v = fwd.scale(Math.min(step * (g > tip + h ? 1.6 : 1) * (g > tip + 4 * h ? Math.max(1, 0.3 / Soldiers.size()) : 1), g - want)); // small soldiers take small steps: far apart they run, so a fight begins as soon as before
        else if (g < want - 0.07 * h && !stepIn && foe.state != State.WINDUP)
            // back out of reach; when the foe steps in it gives ground more slowly (YOMIM: make them reach for it), so the
            // attacker still gets there but has to come all the way
            v = fwd.scale(-step * (foe.stepping ? cfg.giveGroundSpeed : t < me.neutralUntil ? cfg.backStepSpeed : g < tip * 0.6 ? 1.4 : 1.0));
        else v = side.scale(step * 0.55 * me.circle);
        // team fights: stay out of the reach of the other enemies too, not just the one being fought (no swarming hugs)
        if (f.length > 2 && !stepIn) {
            int ti = indexOf(me) < 0 ? -1 : foeOf(indexOf(me));
            for (int k = 0; k < f.length; k++) {
                Fighter o = f[k];
                if (o.down || !foes(o, me) || k == ti) continue;
                Vec3 away = m.position().subtract(o.mob.position()).multiply(1, 0, 1);
                double d = away.length();
                double keep = tip(o, me) + cfg.spacingMargin * 0.5 * h;
                if (d < keep && d > 1e-4) v = v.add(away.scale(footwork(me) * h * 0.8 / d));
            }
        }
        m.move(MoverType.SELF, v);
    }

    /** Has scrolls or a spell book: fights from range. */
    private static boolean caster(Fighter x) {
        return x.viewer.scrollsUsed < x.viewer.scrolls.size() || !x.viewer.book.isEmpty();
    }

    /**
     * A good moment for this fighter to cast (use the spells intelligently): on its feet and not swinging,
     * not about to be hit, and either out of the foe's reach or the foe is stuck (recovering, stunned, staggered).
     */
    public boolean castMoment(int i) {
        Fighter me = f[i];
        if (me.down || me.state != State.IDLE) return false;
        Fighter foe = f[foeOf(i)];
        if (foe.state == State.WINDUP && foe.target == i) return false;
        boolean stuck = foe.state == State.RECOVERY || foe.state == State.STUN || foe.state == State.STAGGER || foe.state == State.GUARD_BREAK;
        return stuck || gap(me, foe) > tip(foe, me);
    }

    private Dir other(Dir d) {
        Dir[] v = Dir.values();
        Dir r;
        do r = v[random.nextInt(3)]; while (r == d);
        return r;
    }

    private static void face(Mob m, Vec3 at) {
        float yaw = (float) (Mth.atan2(at.z - m.getZ(), at.x - m.getX()) * Mth.RAD_TO_DEG) - 90f;
        m.setYRot(yaw);
        m.setYBodyRot(yaw);
        m.setYHeadRot(yaw);
    }

    /**
     * Free to run for loot (combat comes first): on its feet and idle, not about to swing, and no enemy
     * winding up at it or close enough to strike.
     */
    public boolean free(int i) {
        Fighter x = f[i];
        if (x.down || x.state != State.IDLE || x.guaranteed || x.fly != null) return false;
        long t = x.mob.getServer().getTickCount();
        boolean due = x.nextAttackAt - t <= cfg.stepInTicks && x.lootTarget == null;
        if (due && !battle) return false; // its own blow is due: fight first
        double h = x.mob.getBbHeight();
        for (Fighter o : f) {
            if (o.down || !foes(o, x)) continue;
            if (battle && o.mob.distanceToSqr(x.mob) > (due ? 4 : 2.25)) continue; // on the big field only those close by matter
            if (due) return false;
            if (o.state == State.WINDUP || o.state == State.ACTIVE) return false;
            if (gap(o, x) < tip(o, x) + cfg.spacingMargin * h) return false;
        }
        return true;
    }

    /** Able to run at all (for overheal pieces, which come before fighting): idle or recovering, on its feet. */
    public boolean canRun(int i) {
        Fighter x = f[i];
        return !x.down && (x.state == State.IDLE || x.state == State.RECOVERY) && x.fly == null;
    }

    /** How badly this fighter is losing: 0 = even or ahead, up to ~3 when far behind on health or outnumbered. */
    public double disadvantage(int i) {
        Fighter me = f[i];
        if (me.down) return 0;
        double mine = 0, theirs = 0;
        int us = 0, them = 0;
        if (battle) return 0;
        for (Fighter x : f) {
            if (x.down) continue;
            if (!foes(x, me)) { mine += x.health; us++; } else { theirs += x.health; them++; }
        }
        if (ffa && them > 0) { // against the others one by one, not all of them together
            theirs /= them;
            them = 1;
        }
        double hp = theirs / Math.max(1, mine), n = them / (double) Math.max(1, us);
        return Math.max(0, Math.min(3, Math.max(hp, n) - 1));
    }

    /** The part a fighter goes for with this blow: 0 head, 1 body, 2 arms, 3 legs; -1 = straight at the foe. */
    private int target() {
        double all = cfg.aimHead + cfg.aimTorso + cfg.aimArms + cfg.aimLegs;
        if (all <= 0 || cfg.aimTurn <= 0) return -1;
        double roll = random.nextDouble() * all;
        return roll < cfg.aimHead ? 0 : roll < cfg.aimHead + cfg.aimTorso ? 1 : roll < cfg.aimHead + cfg.aimTorso + cfg.aimArms ? 2 : 3;
    }

    /** The little turn that should bring this blow to that part first, {turn, how well: 2 = there, 1 = at least the body or a leg}; null = neither. */
    private float[] turnFor(Fighter me, Fighter foe, EpicFight.Step step, int want) {
        float[] second = null;
        for (int i = 0; i <= 8; i++) { // straight first, then more and more to either side
            float turn = (float) (cfg.aimTurn * ((i + 1) / 2) / 4 * (i % 2 == 0 ? 1 : -1));
            Part p = EpicFight.would(me.mob, foe.mob, step, turn, me.weapon.edge);
            if (p == null) continue;
            int kind = p == Part.HEAD ? 0 : p == Part.TORSO ? 1 : p.arm() ? 2 : 3;
            if (kind == want) return new float[]{turn, 2};
            if (kind == 1 || kind == 3 && second == null) second = new float[]{turn, 1}; // rather the body or a leg than an arm
        }
        return second;
    }

    private void aim(Fighter me, Fighter foe) {
        float[] a = me.epicStep == null || me.want < 0 ? null : turnFor(me, foe, me.epicStep, me.want);
        me.aim = a == null ? 0 : a[0];
    }

    private void face(Fighter me, Mob foe, boolean body) {
        float was = me.heldYaw;
        face(me.mob, foe, body);
        if (me.epicStep != null && me.bcSent && body && (me.state == State.WINDUP || me.state == State.ACTIVE)) { // committed to the swing: hardly turns any more
            boolean away = f[foeOf(indexOf(me))].state == State.DODGE; // only a dodge leaves it behind; a foe that merely walks is still followed
            me.heldYaw = Mth.approachDegrees(was, me.mob.getYHeadRot() + me.aim, away ? (float) (me.state == State.ACTIVE ? cfg.epicTurnLive : cfg.epicTurnSwing) : 180);
            me.mob.setYRot(me.heldYaw);
            me.mob.setYBodyRot(me.heldYaw);
            return;
        }
        if (me.aim == 0 || me.state != State.WINDUP && me.state != State.ACTIVE) return;
        me.mob.setYRot(me.mob.getYRot() + me.aim);
        if (body) me.mob.setYBodyRot(me.mob.yBodyRot + me.aim);
    }

    private static void face(Mob m, Mob foe, boolean body) {
        float yaw = (float) (Mth.atan2(foe.getZ() - m.getZ(), foe.getX() - m.getX()) * Mth.RAD_TO_DEG) - 90f;
        if (body && !m.getNavigation().isInProgress()) {
            m.setYRot(yaw);
            m.setYBodyRot(yaw);
        }
        m.setYHeadRot(yaw);
    }

    /** No shield: guards and parries are shown with the sword held across the body. */
    private boolean swordGuard(Fighter x) {
        return cfg.swordGuard && !x.shield;
    }

    private static void holdShield(Mob m) {
        if (m.getOffhandItem().is(Items.SHIELD) && !m.isUsingItem()) m.startUsingItem(InteractionHand.OFF_HAND);
    }

    // ---- Red vs Blue: running across the field, and the viewers' own commands -------------------------------------

    /** Something of the field stands between these two (looked at again every few ticks). */
    private boolean hidden(Fighter me, Fighter foe, long t) {
        if ((t + indexOf(me)) % 4 == 0) {
            Vec3 a = me.mob.position().add(0, me.mob.getBbHeight() * 0.5, 0), b = foe.mob.position().add(0, foe.mob.getBbHeight() * 0.5, 0);
            me.behind = me.mob.level().clip(new net.minecraft.world.level.ClipContext(a, b, net.minecraft.world.level.ClipContext.Block.COLLIDER,
                    net.minecraft.world.level.ClipContext.Fluid.NONE, me.mob)).getType() != net.minecraft.world.phys.HitResult.Type.MISS;
        }
        return me.behind;
    }

    /** Towards a point at this many body heights a tick; around trees and rocks, up and down steps. False once it is there. */
    private boolean run(Fighter me, Vec3 to, double speed, long t) {
        Mob m = me.mob;
        Vec3 d = to.subtract(m.position()).multiply(1, 0, 1);
        double len = d.length(), step = speed * Soldiers.pace() * footwork(me) / Math.max(1e-6, cfg.footworkSpeed);
        if (len < 0.25) return false;
        Vec3 dir = d.scale(1 / len);
        if (t < me.detourUntil) dir = dir.yRot((float) Math.toRadians(75 * me.detour));
        Vec3 from = m.position();
        step = Math.min(step, len);
        m.move(MoverType.SELF, dir.scale(step).add(0, -0.05, 0));
        Vec3 went = m.position().subtract(from);
        if (went.horizontalDistance() < step * 0.35) { // something is in the way: around it, the other way if that didn't help
            if (t < me.detourUntil) me.detour = -me.detour;
            me.detourUntil = t + 8 + random.nextInt(8);
        }
        face(m, m.position().add(dir));
        return true;
    }

    /** A viewer's command. It runs until its time is over; fighting comes back by itself. */
    void order(int i, Rvb.Order o, Vec3 to, long t) { order(i, o, to, t, -1); }

    /**
     * "!hold", "!meditate", "!focus": the soldier gets well away from the enemies, out of their reach, and
     * holds that spot so its viewer can tap up power; an enemy coming close makes it back off again. "!fight" ends it
     * (fight = false), so does running out of holdSeconds or another command.
     */
    public boolean hold(int i, long t, boolean on) {
        if (i < 0 || i >= f.length || !fighting || winner >= 0) return false;
        Fighter x = f[i];
        if (x.down) return false;
        if (!on) {
            boolean was = t < x.holdUntil;
            x.flag = null;
            x.order = null; // "!fight" also ends !run, !hide and the rest
            x.holdUntil = 0;
            x.holdCornered = false;
            if (was) events.line(x.viewer.name + " is done focusing and goes back in", x.color);
            return was;
        }
        if (t < x.nextHold || battle && resting) return false;
        x.flag = null;
        x.order = null;
        x.lootTarget = null;
        x.holdUntil = t + Math.round(cfg.holdSeconds * 20);
        x.nextHold = t + Math.round(cfg.holdCooldownSeconds * 20);
        // the stare-down (the foe waits outside reach) only once per holdGraceEverySeconds, so a fight always finishes
        if (t >= x.nextGrace) { x.holdFrom = t; x.nextGrace = t + Math.round(cfg.holdGraceEverySeconds * 20); }
        events.line(x.viewer.name + " backs off and focuses, gathering power", x.color);
        return true;
    }

    public enum Stance { BLOCK, DODGE, ATTACK }

    /**
     * "!block", "!dodge", "!attack": the soldier's next moves, for stanceSeconds after the message; every
     * new message adds to it. Held stanceMaxSeconds in a row it wears out (the guard tires, the legs need a breather):
     * then nothing for stanceRestSeconds, so two spammers' fight still finishes. "!attack" also ends a hold.
     */
    public boolean stance(int i, Stance s, long t) {
        return stance(i, s == null ? null : new MoveCall.Call(s, null, null, null), t);
    }

    /** The same with a side, dodge way or weight; a repeat replaces the waiting call, it doesn't add a blow. */
    public boolean stance(int i, MoveCall.Call c, long t) {
        Stance s = c == null ? null : c.stance();
        if (i < 0 || i >= f.length || !fighting || winner >= 0 || s == null) return false;
        Fighter x = f[i];
        if (x.down || t < x.stanceRest) return false;
        boolean fresh = stance(x, t) != s;
        boolean changed = fresh || x.stanceSide != c.side() || x.stanceEvade != c.evade() || x.stanceKind != c.kind();
        if (fresh) {
            x.stanceSince = t;
            x.stanceUntil = t;
            x.stanceDodges = 0;
        }
        if (changed) {
            String how = s == Stance.BLOCK ? " raises their guard" : s == Stance.DODGE ? " gets light on their feet" : " goes on the attack";
            if (c.kind() == Kind.HEAVY) how = " winds up a HEAVY";
            else if (c.kind() == Kind.LIGHT) how = " goes in light";
            if (c.side() != null) how += " " + c.side().arrow;
            if (c.evade() != null) how += " (" + c.evade().name().toLowerCase(java.util.Locale.ROOT) + ")";
            events.line(x.viewer.name + how, x.color);
        }
        x.stanceSide = c.side();
        x.stanceEvade = c.evade();
        x.stanceKind = c.kind();
        x.stance = s;
        x.stanceUntil = Math.min(Math.max(x.stanceUntil, t) + Math.round(cfg.stanceSeconds * 20), x.stanceSince + Math.round(cfg.stanceMaxSeconds * 20));
        x.order = null; // their next move: "!run", "!hide" and the rest are over
        if (x.flag != null) x.orderPause = Math.min(x.stanceUntil, t + 60); // that first, then on to its flag
        if (s == Stance.ATTACK) {
            x.holdUntil = 0;
            x.holdCornered = false;
            x.nextAttackAt = Math.min(x.nextAttackAt, t);
        }
        return true;
    }

    /**
     * Resolve, every half second: near an enemy holding resolvePower+ stored power and resolveRatio times its
     * own, a soldier's resolve wears down slowly (faster the bigger the gap); away from it, it comes back. Below resolveBreak it
     * loses its nerve and drifts out of that one's reach, so the big power holders end up with room around them. Two big
     * holders facing each other don't scare each other: they stare each other down first (stareSeconds), then fight.
     */
    private void resolveTick(long t) {
        if (cfg.resolvePower <= 0 && !cfg.resolveListen) return;
        ServerLevel level = null;
        double keep = Math.pow(0.5, 0.5 / Math.max(0.5, cfg.resolveAweHalfLife));
        for (Fighter x : f) x.awe = Math.max(x.viewer.strength, x.awe * keep); // a spammer stays scary while it keeps tapping, even right after spending it on a blow
        // a flare: power going up fast right now
        boolean[] flaring = new boolean[f.length];
        for (int k = 0; k < f.length; k++) {
            Fighter o = f[k];
            flaring[k] = !o.down && o.lastPower >= 0 && o.viewer.strength - o.lastPower >= cfg.resolveFlareLikes;
            if (cfg.tapCharge && !o.down) charge(o, o.lastPower >= 0 && o.viewer.strength > o.lastPower + 0.5, t);
            o.lastPower = o.viewer.strength;
        }
        for (Fighter x : f) {
            if (x.down) { x.afraid = null; continue; }
            double h = x.mob.getBbHeight(), mine = Math.max(1, x.awe), worst = 0;
            Fighter scary = null;
            boolean steady = t < x.braveUntil || t < x.holdUntil || stance(x, t) == Stance.ATTACK, shaken = false;
            if (cfg.resolveListen) { // listening: stronger than everyone near it rises, weaker falls, a big flare knocks it down
                double top = 0, charger = 0;
                Fighter flare = null;
                for (int k = 0; k < f.length; k++) {
                    Fighter o = f[k];
                    if (o.down || !foes(o, x) || gap(x, o) > cfg.resolveRangeH * h) continue;
                    top = Math.max(top, o.awe);
                    if (flaring[k] && o.awe >= mine * cfg.resolveRatio) flare = o;
                    if (o.charging && o.awe > mine * 1.2) charger = Math.max(charger, o.awe);
                }
                shaken = flare != null || top > mine * 1.2 || charger > 0;
                // watching a stronger one gather its aura: it wears down the whole time, the weaker the faster
                double chargeFloor = charger >= cfg.chargeFearFrom ? cfg.chargeFloor : Math.max(cfg.chargeFloor, cfg.chargeSafeFloor); // below the high thousands it never makes them hang back
                if (charger > 0 && x.resolve > chargeFloor) x.resolve = Math.max(chargeFloor, x.resolve - cfg.chargeDrain * Math.max(0.5, Math.min(3, Math.log10(charger / mine))));
                if (flare != null) {
                    double was = x.resolve;
                    x.resolve = Math.min(x.resolve, Math.max(cfg.resolveFlareFloor, x.resolve - cfg.resolveFlareDrop));
                    if (was - x.resolve > 0.01) ClayArena.LOGGER.info("Clay Arena: {} flares ({} power): {}'s resolve {} -> {}", flare.viewer.name, Math.round(flare.awe),
                            x.viewer.name, String.format("%.2f", was), String.format("%.2f", x.resolve));
                } else if (top > mine * 1.2) {
                    if (x.resolve > cfg.resolveFloor) x.resolve = Math.max(cfg.resolveFloor, x.resolve - cfg.resolveFall * Math.max(0.25, Math.min(2, Math.log10(top / mine))));
                } else if (top > 0 && mine > Math.max(1, top) * 1.2) x.resolve += cfg.resolveRise * Math.max(0.25, Math.min(2, Math.log10(mine / Math.max(1, top))));
            }
            if (cfg.resolvePower > 0 && !steady) for (Fighter o : f) {
                if (o.down || !foes(o, x)) continue;
                if (cfg.tapCharge && o.charging && !careful(x, o)) continue; // a charge below the high thousands is something to break, not to fear
                double p = o.awe;
                if (p < cfg.resolvePower || p < mine * cfg.resolveRatio || p <= worst) continue;
                if (gap(x, o) > cfg.resolveRangeH * h) continue;
                worst = p;
                scary = o;
            }
            if (scary != null) {
                x.resolve -= cfg.resolveDrain * Math.max(0.5, Math.min(3, Math.log10(worst / mine)));
                if (x.resolve < cfg.resolveBreak && x.afraid != scary) {
                    if (x.afraid == null) x.afraidSince = t;
                    x.afraid = scary;
                    if (battle) { int me = indexOf(x); if (me >= 0) x.target = nearestFoe(me); } // somebody else to fight, if there is anybody
                    events.line(x.viewer.name + " loses their nerve before " + scary.viewer.name, x.color);
                    ClayArena.LOGGER.info("Clay Arena: {} loses their nerve (resolve {}) before {} ({} power vs {}), {} blocks apart, backs off to {}", x.viewer.name,
                            String.format("%.2f", x.resolve), scary.viewer.name, Math.round(worst), Math.round(mine),
                            String.format("%.2f", gap(x, scary)), String.format("%.2f", tip(scary, x) + cfg.resolveKeepH * h));
                }
            } else if (!shaken) x.resolve += cfg.resolveRegen; // nobody stronger near: it comes back
            x.resolve = Math.max(0, Math.min(1, x.resolve));
            if (x.afraid != null && (x.afraid.down || steady || x.resolve >= cfg.resolveBreak + 0.2)) x.afraid = null;
            if (x.afraid != null) {
                // never afraid forever: it steels itself and goes back in (no fight stalls)
                if (t - x.afraidSince > cfg.resolveMaxSeconds * 20) brave(x, t, "steels themself and goes back in");
                else { // clearly visible: a nervous sweat over its head
                    if (level == null) level = (ServerLevel) x.mob.level();
                    level.sendParticles(ParticleTypes.SPLASH, x.mob.getX(), x.mob.getY() + h * 1.05, x.mob.getZ(), 3, 0.08 * h, 0.04 * h, 0.08 * h, 0.02);
                }
            }
            // two big holders meet: a stare-down before the first blow, once per pair
            Fighter foe = x.target >= 0 && x.target < f.length ? f[x.target] : null;
            if (foe != null && !foe.down && foes(x, foe) && x.stared != foe && foe.stared != x && cfg.stareSeconds > 0
                    && t >= x.stareUntil + 200 && t >= foe.stareUntil + 200 // one stare-down at a time, not one with every big one in turn
                    && bigPower(x) && bigPower(foe)
                    && gap(x, foe) < Math.max(tip(x, foe), tip(foe, x)) + 2.5 * h) {
                long until = t + Math.round(cfg.stareSeconds * 20);
                x.stared = foe; foe.stared = x;
                x.stareUntil = until; foe.stareUntil = until;
                events.line(x.viewer.name + " and " + foe.viewer.name + " stare each other down", x.color);
                ClayArena.LOGGER.info("Clay Arena: {} ({} power) and {} ({} power) stare each other down", x.viewer.name, Math.round(x.awe), foe.viewer.name, Math.round(foe.awe));
            }
        }
    }

    /** Lost its nerve and still inside the room it gives the big one: it backs off first, no swinging at anybody there. */
    private boolean tooClose(Fighter me, Fighter big) {
        if (big == null || big.down) return false;
        double d = me.mob.position().subtract(big.mob.position()).multiply(1, 0, 1).length();
        return d < tip(big, me) + cfg.resolveKeepH * me.mob.getBbHeight() - 0.05;
    }

    /** A big power holder: its power (or what it held a moment ago, before spending it on blows) is resolvePower+. */
    private boolean bigPower(Fighter x) { return cfg.resolvePower > 0 && x != null && !x.down && x.awe >= cfg.resolvePower; }

    /**
     * Does the soldier carry out its viewer's next fight or dance move? The higher its resolve, the likelier:
     * listenMin + (1 - listenMin) x resolve squared, and after listenMaxRefusals refusals in a row the next one always goes through.
     */
    /** Tap to charge, every half second: taps (power going up) start or keep a charge; a pause or the time limit ends it. */
    private void charge(Fighter x, boolean tapping, long t) {
        if (tapping) x.tapUntil = t + Math.round(cfg.chargePauseSeconds * 20);
        if (!x.charging) {
            if (tapping && t >= x.chargeCool && !faced(x)) { // one charge at a time in a face-off: the other keeps fighting
                x.charging = true;
                x.chargeSince = t;
                ClayArena.LOGGER.info("Clay Arena: {} is tapping: charges up ({} power)", x.viewer.name, Math.round(x.viewer.strength));
            }
            return;
        }
        Fighter foe = x.target >= 0 && x.target < f.length ? f[x.target] : null;
        double most = cfg.chargeMaxSeconds;
        boolean pause = t >= x.tapUntil;
        if (!pause && t - x.chargeSince < most * 20) return;
        x.charging = false;
        x.releaseUntil = t + Math.round(cfg.chargeReleaseSeconds * 20);
        x.chargeCool = t + Math.round(cfg.chargeCooldownSeconds * 20);
        x.nextAttackAt = Math.min(x.nextAttackAt, t);
        ClayArena.LOGGER.info("Clay Arena: {} lets go after {} s{} and attacks ({} power)", x.viewer.name, String.format("%.1f", (t - x.chargeSince) / 20.0),
                pause ? "" : ", time's up", Math.round(x.viewer.strength));
    }

    /** Somebody it faces (its target, or one fighting it) is charging already. */
    private boolean faced(Fighter x) {
        for (Fighter o : f) {
            if (o == x || o.down || !o.charging || !foes(o, x)) continue;
            Fighter ot = o.target >= 0 && o.target < f.length ? f[o.target] : null, xt = x.target >= 0 && x.target < f.length ? f[x.target] : null;
            if (ot == x || xt == o) return true;
        }
        return false;
    }

    /**
     * Facing a charge, does it keep its distance? Only against chargeFearFrom+ power and resolveRatio times its own:
     * the chance grows to certain at chargeFearFull and with a tenfold gap, decided once per charge (no dithering).
     */
    private boolean careful(Fighter me, Fighter charger) {
        double p = charger.awe, mine = Math.max(1, me.awe);
        if (p < cfg.chargeFearFrom || p < mine * cfg.resolveRatio) return false;
        double high = Math.min(1, (p - cfg.chargeFearFrom) / Math.max(1, cfg.chargeFearFull - cfg.chargeFearFrom));
        double gap = Math.min(1, Math.log10(p / mine));
        double chance = Math.max(0.1, high) * gap;
        long roll = Math.floorMod(charger.chargeSince * 31 + indexOf(me) * 17L, 100);
        return roll < chance * 100;
    }

    public boolean listens(Fighter x) {
        if (!cfg.resolveListen || x == null) return true;
        double r = Math.max(0, Math.min(1, x.resolve));
        double chance = cfg.listenMin + (1 - cfg.listenMin) * r * r;
        boolean ok = x.refusedRow >= cfg.listenMaxRefusals || x.mob.getRandom().nextDouble() < chance;
        x.refusedRow = ok ? 0 : x.refusedRow + 1;
        return ok;
    }

    private void brave(Fighter x, long t, String why) {
        if (x.afraid != null) {
            events.line(x.viewer.name + " " + why, x.color);
            ClayArena.LOGGER.info("Clay Arena: {} {}", x.viewer.name, why);
        }
        x.afraid = null;
        x.resolve = 1;
        x.braveUntil = t + Math.round(cfg.resolveBraveSeconds * 20);
    }

    /** Close to the arena's edge in this direction: no room to back away. */
    private boolean cornered(Fighter x, Vec3 dir) {
        if (center == null || radius <= 0) return false;
        Vec3 p = x.mob.position().add(dir.scale(x.mob.getBbHeight() * 1.2));
        double dx = p.x - center.x, dz = p.z - center.z;
        return dx * dx + dz * dz > (radius - 0.3) * (radius - 0.3);
    }

    /** Blocking/dodging and waiting for the foe to come: not when the foe turtles too (somebody has to swing, the calls still answer every blow). */
    private boolean turtling(Fighter me, Fighter foe, long t) {
        Stance s = stance(me, t), o = foe == null ? null : stance(foe, t);
        return (s == Stance.BLOCK || s == Stance.DODGE) && o != Stance.BLOCK && o != Stance.DODGE;
    }

    /** The stance in force now, or null; one that ran its full stanceMaxSeconds starts the rest. */
    private Stance stance(Fighter x, long t) {
        if (x.stance == null) return null;
        if (t < x.stanceUntil) return x.stance;
        if (x.stance != Stance.ATTACK && x.stanceUntil - x.stanceSince >= Math.round(cfg.stanceMaxSeconds * 20)) { // pressing never stalls a fight: no breather needed
            x.stanceRest = x.stanceUntil + Math.round(cfg.stanceRestSeconds * 20);
            ClayArena.LOGGER.info("Clay Arena: {}'s {} wears out", x.viewer.name, x.stance.name().toLowerCase(java.util.Locale.ROOT));
        }
        x.stance = null;
        return null;
    }

    /** Just started focusing (within holdGraceSeconds): the enemy facing it waits outside reach instead of walking in. */
    private boolean focusing(Fighter x, long t) {
        // in Red vs. Blue the whole hold (the rest of the battle goes on around it); in a 1v1 the first holdGraceSeconds
        return x != null && !x.down && t < x.holdUntil && x.holdFrom > 0 && (battle && others(x, t) || t - x.holdFrom < cfg.holdGraceSeconds * 20);
    }

    /** Somebody else of its side is there to fight: a whole team that focuses can't stop a battle. */
    private boolean others(Fighter x, long t) {
        for (Fighter o : f) if (o != x && !o.down && o.team == x.team && t >= o.holdUntil) return true;
        return false;
    }

    /** One tick of holding: away from every enemy within reach + holdMarginH heights, sliding along the wall; else stand and face the nearest. */
    private void holdGround(Fighter me, long t) {
        Mob m = me.mob;
        double h = m.getBbHeight();
        Vec3 p = m.position(), push = Vec3.ZERO;
        Fighter near = null;
        double nearD = Double.MAX_VALUE;
        for (Fighter o : f) {
            if (o == me || o.down || !foes(o, me)) continue;
            Vec3 off = p.subtract(o.mob.position()).multiply(1, 0, 1);
            double d = off.length(), keep = tip(o, me) + cfg.holdMarginH * h;
            if (d < nearD) { nearD = d; near = o; }
            if (d < keep) push = push.add(d < 1e-4 ? new Vec3(1, 0, 0) : off.scale((keep - d) / (d * keep) + 0.5 / d));
        }
        // an enemy already inside its own reach (caught): it swings back while it keeps trying to get away
        me.holdCornered = near != null && nearD < tip(me, near);
        if (near != null) face(m, near.mob, true);
        if (push.lengthSqr() < 1e-8) return; // safe: hold the spot (aura up, tapping)
        Vec3 dir = push.normalize();
        if (center != null && radius > 0) {
            // at the wall: run along it instead of into it, to the side away from the nearest enemy
            Vec3 out = p.subtract(center).multiply(1, 0, 1);
            double r = out.length();
            if (r > radius - 2 * h && r > 1e-4) {
                Vec3 n = out.scale(1 / r);
                double into = dir.dot(n);
                if (into > 0) dir = dir.subtract(n.scale(into));
                if (dir.lengthSqr() < 0.25) {
                    Vec3 tan = new Vec3(-n.z, 0, n.x);
                    double side = near == null ? me.circle : Math.signum(tan.dot(p.subtract(near.mob.position())));
                    dir = tan.scale(side == 0 ? 1 : side).add(n.scale(-0.3)); // along the wall, a little back towards the middle
                }
                dir = dir.normalize();
            }
        }
        m.move(MoverType.SELF, dir.scale(footwork(me) * h * cfg.holdRunSpeed));
    }

    /** dance: which one, if it is that (-1: any). */
    void order(int i, Rvb.Order o, Vec3 to, long t, int dance) {
        Fighter x = f[i];
        x.holdUntil = 0; // another command ends a hold
        if (!o.show()) x.flag = null; // (after a small one it goes on to its flag)
        x.atHome = false;
        x.order = o;
        x.orderAt = t;
        x.orderUntil = t + o.ticks(cfg);
        x.orderPause = 0;
        x.orderTo = to;
        x.lookAt = t;
        x.lootTarget = null;
        if (o != Rvb.Order.DANCE && !o.claps()) return;
        x.dance = o.dance(dance);
        x.danced = false;
    }

    private double fromFlag(Fighter x, Fighter who) { return who.mob.position().subtract(x.flag.at()).horizontalDistance(); }

    /** Its viewer sent it to a flag: that goes on after whatever else it did, and once it is there it fights whoever is near. */
    private void atFlag(Fighter me, Fighter foe, int i, boolean none, long t) {
        me.atHome = false;
        if (me.flag.gone()) { // taken away
            me.flag = null;
            me.atFlag = false;
            if (me.order == Rvb.Order.FLAG) me.order = null;
            return;
        }
        if (me.order == null) {
            me.order = Rvb.Order.FLAG;
            me.orderAt = t;
            me.orderUntil = Long.MAX_VALUE;
        }
        if (me.order != Rvb.Order.FLAG || !me.atFlag) return;
        double zone = Math.max(3, cfg.flagZone);
        if (none || fromFlag(me, foe) > zone) {
            int near = nearestFoe(i);
            if (me.state != State.IDLE || f[near].down || !foes(f[near], me) || fromFlag(me, f[near]) > zone) return;
            me.target = near;
        }
        me.atHome = fromFlag(me, me) < zone + 2;
    }

    /** At its flag a soldier only goes for things that lie there. */
    boolean reaches(Fighter x, Vec3 at) { return x.flag == null || x.order != Rvb.Order.FLAG || at.subtract(x.flag.at()).horizontalDistance() < cfg.flagZone; }

    private boolean obeying(Fighter me, long t) { return t < me.orderUntil; }

    /** Hit while busy with a command: the small ones are over, on the way somewhere they fight back for a moment first. */
    private void disturbed(Fighter x) {
        long t = x.mob.getServer().getTickCount();
        switch (x.order) {
            case RUN, HIDE -> x.lookAt = Math.min(x.lookAt, t); // off to somewhere better
            case FOLLOW, COME -> x.orderPause = t + 50;
            case GRAB -> x.orderPause = t + 20;
            case FLAG -> { // it defends itself, but isn't held up for good
                if (x.atFlag || t < x.marchUntil) return;
                x.orderPause = t + Math.round(cfg.flagFightBack * 20);
                x.marchUntil = x.orderPause + Math.round(cfg.flagMarch * 20);
            }
            case EXTRACT -> { if (t >= x.hurryUntil) x.orderPause = t + Math.round(cfg.extractionFightBack * 20); } // stopped on the way out: it has to defend itself first
            default -> x.order = null;
        }
    }

    private void obey(Fighter me, Fighter foe, long t) {
        Mob m = me.mob;
        long age = t - me.orderAt;
        switch (me.order) {
            case FOLLOW, COME -> {
                Vec3 to = me.order == Rvb.Order.FOLLOW && beacon != null ? beacon : me.orderTo;
                if (to == null) me.order = null;
                else if (m.position().subtract(to).horizontalDistance() > 1.2 + 0.1 * Math.sqrt(f.length)) run(me, to, cfg.rvbRunSpeed * 1.25, t);
                else if (me.order == Rvb.Order.COME && age > 40) me.order = null; // there: back to the fight
            }
            case RUN -> {
                if (t >= me.lookAt || me.orderTo == null || m.position().subtract(me.orderTo).horizontalDistance() < 0.6) {
                    me.orderTo = away(me);
                    me.lookAt = t + 8;
                }
                run(me, me.orderTo, cfg.rvbRunSpeed * 1.4, t);
            }
            case HIDE -> {
                if (t >= me.lookAt) { // the first time, and whenever somebody comes close
                    boolean first = me.orderTo == null;
                    if (first || nearestFoe(me, m.position()) < NEAR || nearestFoe(me, me.orderTo) < NEAR) {
                        Vec3 to = cover(me);
                        if (to != null) {
                            if (me.orderTo == null || to.distanceToSqr(me.orderTo) > 0.1) ClayArena.LOGGER.info(String.format(java.util.Locale.ROOT, "Clay Arena: %s hides at %.1f %.1f, nearest enemy there %.1f, here %.1f", me.viewer.name, to.x - center.x, to.z - center.z, nearestFoe(me, to), nearestFoe(me, m.position())));
                            me.orderTo = to;
                        }
                    }
                    me.lookAt = t + (first ? 20 : 10);
                }
                boolean going = me.orderTo != null && m.position().subtract(me.orderTo).horizontalDistance() > 0.4;
                m.setShiftKeyDown(!going);
                if (going) run(me, me.orderTo, cfg.rvbRunSpeed * 1.3, t);
            }
            case FLAG -> {
                Vec3 to = me.flag == null ? me.orderTo : me.flag.place(me.flagPlace);
                double far = to == null ? 0 : m.position().subtract(to).horizontalDistance(), speed = cfg.rvbRunSpeed * (me.flagRun ? cfg.flagRunSpeed : cfg.flagWalkSpeed);
                if (me.flag == null) { // in the ring: there, and back to the fight
                    if (far < 0.5 || !run(me, to, speed, t)) me.order = null;
                    return;
                }
                if (me.atFlag && me.lootTarget != null && reaches(me, me.lootTarget)) run(me, me.lootTarget, cfg.rvbRunSpeed, t);
                else if (far > (me.atFlag ? 1.6 : 0.8)) run(me, far < 2.5 ? to : me.flag.way(m.position(), to), speed, t);
                else {
                    me.atFlag = true;
                    if (foe != me && !foe.down) face(m, foe.mob, true);
                    holdShield(m);
                }
            }
            case EXTRACT -> run(me, me.orderTo, cfg.rvbRunSpeed * (t < me.hurryUntil ? 1.6 : 1.25), t);
            case GRAB -> { // where to: Match.grab
                if (me.lootTarget != null) run(me, me.lootTarget, cfg.rvbRunSpeed * 1.25, t);
            }
            case DANCE -> { // Dances moves the body
                if (me.danced) return;
                me.danced = true;
                if (beacon != null) face(m, beacon);
                Dances.start(m, me.dance, (int) (me.orderUntil - t), true, () -> me.order == Rvb.Order.DANCE && !me.down);
            }
            case CLAP, CHEER -> { // Dances moves the arms
                if (me.danced) return;
                me.danced = true;
                if (beacon != null) face(m, beacon);
                Rvb.Order now = me.order;
                Dances.start(m, me.dance, (int) (me.orderUntil - t), () -> me.order == now && !me.down);
            }
            case JUMP -> hop(m, age, 12, 0.55);
            case WAVE -> {
                if (beacon != null && age == 0) face(m, beacon);
                if (age % 7 == 0) m.swing(InteractionHand.MAIN_HAND, true);
            }
            case SIT -> { } // Rvb puts them on a seat
        }
    }

    // ---- where to hide and where to run (not all in one place, and not next to the others) ----------

    /** Places beside whatever stands on the field. */
    java.util.List<Vec3> covers = java.util.List.of();
    /** Closer than this somebody of the other side is too close to stay. */
    private static final double NEAR = 4;

    /** How far the nearest one of the other side is from here. */
    private double nearestFoe(Fighter me, Vec3 p) {
        double best = 99;
        for (Fighter x : f) if (!x.down && foes(x, me)) best = Math.min(best, x.mob.position().subtract(p).horizontalDistance());
        return best;
    }

    /** The best place to hide: far from the others, out of their sight, nobody else there, not past them on the way, and not at the other end of the field. */
    private Vec3 cover(Fighter me) {
        Vec3 at = me.mob.position();
        java.util.List<Object[]> l = new java.util.ArrayList<>();
        for (Vec3 p : covers) {
            double s = 1.6 * Math.min(12, nearestFoe(me, p)) - 0.45 * at.subtract(p).horizontalDistance() + random.nextDouble() * 1.5;
            for (Fighter x : f) {
                if (x == me || x.down || x.order != Rvb.Order.HIDE || foes(x, me)) continue;
                double d = (x.orderTo != null ? x.orderTo : x.mob.position()).subtract(p).horizontalDistance();
                if (d < 1) s -= 12; // taken
                else if (d < 4) s -= 4 - d;
            }
            Vec3 way = p.subtract(at).multiply(1, 0, 1);
            double len = way.length();
            if (len > 1.5) for (double k = 1.5; k < len; k += 2) if (nearestFoe(me, at.add(way.scale(k / len))) < 1.8) s -= 3;
            l.add(new Object[]{s, p});
        }
        l.sort((a, b) -> Double.compare((Double) b[0], (Double) a[0]));
        Vec3 best = null;
        double most = -1e9;
        for (Object[] o : l.subList(0, Math.min(10, l.size()))) { // the good ones: who could see me there?
            Vec3 p = (Vec3) o[1];
            double s = (Double) o[0];
            java.util.List<Fighter> close = new java.util.ArrayList<>();
            for (Fighter x : f) if (!x.down && foes(x, me)) close.add(x);
            close.sort(java.util.Comparator.comparingDouble(x -> x.mob.position().distanceToSqr(p)));
            double h = me.mob.getBbHeight() * 0.7;
            for (Fighter x : close.subList(0, Math.min(4, close.size())))
                if (x.mob.level().clip(new net.minecraft.world.level.ClipContext(x.mob.getEyePosition(), p.add(0, h, 0), net.minecraft.world.level.ClipContext.Block.COLLIDER, net.minecraft.world.level.ClipContext.Fluid.NONE, x.mob)).getType() == net.minecraft.world.phys.HitResult.Type.MISS) s -= 2;
            if (s > most) {
                most = s;
                best = p;
            }
        }
        return best;
    }

    /** The way out: of sixteen, the one that stays furthest from everybody of the other side, inside the field and without turning on the spot. */
    private Vec3 away(Fighter me) {
        Vec3 at = me.mob.position(), before = me.orderTo == null ? Vec3.ZERO : me.orderTo.subtract(at).multiply(1, 0, 1).normalize(), best = at;
        double most = -1e9;
        for (int k = 0; k < 16; k++) {
            Vec3 dir = new Vec3(Math.cos(k * Math.PI / 8), 0, Math.sin(k * Math.PI / 8));
            double s = dir.dot(before) * 0.8;
            for (int d = 2; d <= 8; d += 3) {
                Vec3 p = at.add(dir.scale(d));
                s += Math.min(10, nearestFoe(me, p));
                double out = p.subtract(center).horizontalDistance() - (radius - 1.5);
                if (out > 0) s -= 4 + 2 * out;
            }
            if (s > most) {
                most = s;
                best = at.add(dir.scale(4));
            }
        }
        return best;
    }

    /** A hop every so many ticks, this many body heights high. (Falling back is what the tick does anyway.) */
    static void hop(Mob m, long age, int every, double high) {
        long k = age % every;
        if (k < 4) m.move(MoverType.SELF, new Vec3(0, high * m.getBbHeight() / 4 + 0.15 * m.getBbHeight(), 0));
    }

    /** Pushed into the shield by a blow, however light: it gives a little glow there and sends the soldier back. Whatever threw it: a push, or simply moving faster than anybody runs. A step is no hit. */
    private void bounce(Fighter x, long t) {
        Vec3 now = x.mob.position(), moved = x.before == null ? Vec3.ZERO : now.subtract(x.before);
        x.before = now;
        if (center == null || !cfg.godShield || t < x.bounceAt) return;
        Vec3 out = x.mob.position().subtract(center).multiply(1, 0, 1);
        double far = out.length();
        if (far < radius - 0.55) return;
        Vec3 n = out.scale(1 / far);
        double pushed = x.push.dot(n), speed = moved.dot(n), into = speed > Math.max(0.15, cfg.rvbRunSpeed * 1.5) && speed < 3 ? Math.max(pushed, speed) : pushed;
        if (into < 0.004) return;
        x.bounceAt = t + 10;
        double h = x.mob.getBbHeight();
        x.push = x.push.subtract(n.scale(Math.max(0, pushed) + Math.max(into * 1.2, 0.2 * h)));
        stain(x, x.knockPower > 0 && moved.lengthSqr() > 1e-6 ? moved : n, Math.min(0.45, 0.05 + into * 0.6)); // a light push leaves none
        GodWand.shield((ServerLevel) x.mob.level(), this, x.mob.position().add(0, h * 0.5, 0), Math.max(Math.min(0.45, 0.05 + into * 0.6), Math.min(0.9, PowerTerrain.shield(x.knockPower) * 0.6)), into);
    }

    /** This soldier begins or ends one of the two big God Wand spells. */
    void casting(Fighter x, boolean on) {
        x.casting = on;
        x.state = State.IDLE;
        x.plan = Plan.NONE;
        x.comboNext = -1;
        x.leap = x.leapPending = false;
        x.push = Vec3.ZERO;
        x.fly = null;
    }

    private void keepInArena(Mob m) {
        double dx = m.getX() - center.x, dz = m.getZ() - center.z;
        double d = Math.sqrt(dx * dx + dz * dz), max = radius - 0.4;
        if (d > max && d > 0) m.teleportTo(center.x + dx / d * max, m.getY(), center.z + dz / d * max);
    }
}
