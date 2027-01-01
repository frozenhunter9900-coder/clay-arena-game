package com.clayarena;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Everything tunable, saved as config/clayarena.json (edit, then /arena reload).
 *
 * Versus rules:
 *  - every viewer who joins (or chats, taps, gifts) gets a random Tiny Soldiers material and a seat in the stands
 *  - the queue puts donors first (biggest total on top), then everyone else in join order
 *  - after a match both fighters rest for {@link #restMatches} matches, then go to the back of the queue
 *  - a viewer's taps add strength to their next attack only; any attack (hit or blocked) spends it
 *  - rose-type gifts only heal; every other gift triggers the effects of its diamond tier
 */
public final class ArenaConfig {
    // ---- bridge ----
    public int port = 4570;

    // ---- arena (set by /arena setup) ----
    public int[] center = null;
    public String dimension = "minecraft:overworld";
    /** Radius of the fighting floor in blocks. */
    public int radius = 7;
    /** Arena blocks cannot be broken or blown up while this is on (/arena protect on|off). */
    public boolean protect = true;
    /** Cancel every mob spawn except the arena's own soldiers (natural spawns, spawners, eggs, raids...). */
    public boolean blockMobSpawns = true;

    // ---- soldiers ----
    public double fighterMaxHealth = 100;
    /** The one size of every soldier, fighting, walking, sitting or far away (the size they had in the stands, across the board). Ask Soldiers.size(). */
    public double fighterScale = 0.18;
    public double fighterSpeed = 0.25;
    public int maxAudience = 1000;
    public boolean audienceNames = true;
    /** Everyone starts with this; better weapons, armor and shields come from gifts or items dropped for them. */
    public String weapon = "minecraft:stick";
    public String armor = "";
    public boolean shields = false;
    /** Gift gear: each "weapon_up"/"armor_up" level moves one rung up these lists (missing items are skipped). */
    public List<String> weaponLadder = new ArrayList<>(List.of("minecraft:stick", "minecraft:wooden_sword", "minecraft:stone_sword",
            "minecraft:iron_sword", "magistuarmory:iron_concavehalberd", "minecraft:diamond_sword", "magistuarmory:diamond_concavehalberd",
            "minecraft:netherite_sword"));
    public List<String> armorLadder = new ArrayList<>(List.of("minecraft:leather_chestplate", "minecraft:golden_chestplate",
            "minecraft:chainmail_chestplate", "minecraft:iron_chestplate", "minecraft:diamond_chestplate", "minecraft:netherite_chestplate"));
    public String shieldItem = "minecraft:shield";
    // ---- gift gear from every mod: a gift picks the tier (armorLadder), the item is drawn from all mods' gear of that tier ----
    /** How often plain Minecraft gear is drawn when mods have gear of that tier too. */
    public double gearPlainChance = 0.1;
    /** How often an armor piece goes with what the soldier already wears (if there is a matching one of that tier). */
    public double gearSetChance = 0.6;
    /**
     * Suits of armor that count as another tier than their mod says. All of Fantasy Armor is as strong as netherite there, which
     * only the biggest gifts reach, so it is spread out; a suit protects like the tier it is in.
     */
    public Map<String, String> gearTiers = gearTiers();

    private static Map<String, String> gearTiers() {
        Map<String, String> m = new java.util.LinkedHashMap<>();
        String[][] fantasy = {{"leather", "thief", "wandering_wizard", "forgotten_trace"}, {"gold", "golden_horns", "golden_execution", "gilded_hunt"},
                {"chain", "ronin", "old_knight", "fog_guard"}, {"iron", "chess_board_knight", "hero", "wind_worshipper", "dead_gladiator", "silver_knight", "grave_sentinel"},
                {"diamond", "eclipse_soldier", "crucible_knight", "dark_cover", "evening_ghost", "lady_maria", "redeemer", "spark_of_dawn"}};
        for (String[] t : fantasy) for (int i = 1; i < t.length; i++) m.put("fantasy_armor:" + t[i], t[0]);
        for (String s : List.of("pumpkin", "pyromancer", "cryomancer", "electromancer", "cultist")) m.put("irons_spellbooks:" + s, "iron");
        return m;
    }
    /** Items gifts never give (they look broken on a small soldier); "mod:name*" = everything that starts like that. */
    public List<String> gearLeftOut = new ArrayList<>(List.of("irons_spellbooks:speed_boots"));
    /** Stick tiers: this many sticks of one tier combine into one of the next. */
    public int sticksToCombine = 2;
    /** The tiers above the starting stick: the build wands (Construction Sticks), and their attack damage (an iron sword has 5). */
    public List<StickTier> stickTiers = new ArrayList<>(List.of(new StickTier("constructionstick:wooden_stick", 2),
            new StickTier("constructionstick:copper_stick", 4), new StickTier("constructionstick:iron_stick", 6),
            new StickTier("constructionstick:diamond_stick", 8), new StickTier("constructionstick:netherite_stick", 10)));

    public static final class StickTier {
        public String item = "minecraft:stick";
        public double damage;

        public StickTier() {}

        StickTier(String item, double damage) {
            this.item = item;
            this.damage = damage;
        }
    }
    /** The stands: soldiers sit on an invisible seat, this share of their height lower and this many blocks toward the floor. */
    public boolean sit = true;
    /** Soldiers walk in and out of the stands through the corridor doors; fighters go through the waiting rooms and gates. */
    public boolean walkIn = true;
    public double walkSpeed = 1.0;
    /** A walker that hasn't moved at all for this long hops to its spot (before that it keeps looking for a way round). */
    public int walkStuckTicks = 300;
    /** Whatever happens, a walk ends after this long. */
    public int walkMaxSeconds = 90;
    public int prepMaxSeconds = 40;
    public int entryMaxSeconds = 15;
    /** A viewer quiet for this long gets up and leaves (0 = never). TikTok sends no "left the stream" event. */
    public double leaveAfterIdleMinutes = 15;
    /** The gates' iron bars (found by the venue scan; kept so an open gate can be closed again after a restart). */
    public List<int[]> gateBars = new ArrayList<>();
    /** What the gates are made of (found by the venue scan): iron bars or copper grates. */
    public String gateBlock = "minecraft:iron_bars";
    public double sitDrop = 0.36;
    public double sitForward = 0.3;
    /** Items dropped for the stands are fetched by the nearest seated soldier (blocks per tick). */
    public double collectSpeed = 0.12;
    /** Teleport to the target when a walker makes no progress for this long. */
    public int collectStuckTicks = 300;
    /** After a fight the winner gathers every item on the floor; whatever is left after this is pulled to them. */
    public int winnerCollectMaxSeconds = 45;
    /** A soldier whose bag holds this many stacks leaves further gear and scrolls on the floor for others. What a gift gives always goes in. */
    public int bagMost = 300;
    /** The pink test button: this many fake viewers, then random gifts and like spam for this long. */
    public int stressViewers = 50;
    public int stressSeconds = 30;
    /** Attack speed for items that have none (the stick), like a sword's 1.6. */
    public double defaultAttackSpeed = 1.6;
    /** Materials never handed out (empty = every material Tiny Soldiers has). */
    public List<String> excludedMaterials = new ArrayList<>();

    // ---- combat: For Honor style (three directions, light/heavy, block, parry, guard break, feint, dodge) ----
    /** Damage of a light / heavy attack before taps and body-part multipliers. */
    public double lightDamage = 8;
    public double heavyDamage = 16;
    /** Strength added to the next attack per tap (like). Spent by the next light or heavy, hit or not. */
    public double strengthPerTap = 1.0;
    /** 0 = no cap (likes are never capped). */
    public double strengthCap = 0;
    /** Telegraph (wind-up) before the blade reaches the target, in ticks (20 = 1 s). For Honor: ~500 ms / ~900 ms. */
    public int lightWindupTicks = 10;
    public int heavyWindupTicks = 18;
    /** Ticks the blade sweeps through its arc (the YOMIM "active frames"): only then can it touch a body part. */
    /** Swing with Epic Fight when it is installed: real weapon hitboxes, no luck about hit or miss. false = Better Combat. */
    public boolean epicFight = true;
    /** With Epic Fight: how often a fresh heavy is the weapon's big finisher (always when the foe is nearly done). */
    public double epicPace = 0.4; // pauses between exchanges in a 1v1 with Epic Fight: 1 = as long as before
    public double epicFinisherChance = 0.35;
    /** Chance per tick to dash in from a step or two outside of reach instead of walking in; how far that is, in body heights. */
    public double epicDashChance = 0.12, epicDashRange = 2.4;
    /** How far a dodge carries the body, per tick, in body heights: the only thing that makes a blow miss. */
    public double epicDodgeSpeed = 0.15;
    /** A finisher that lands throws the foe (0 = not). */
    public double epicLaunch = 0.2;
    public int lightActiveTicks = 2;
    public int heavyActiveTicks = 3;
    public int lightRecoveryTicks = 8;
    public int heavyRecoveryTicks = 14;
    /** Attacker frozen after its blow is blocked. */
    public int lightBlockStunTicks = 2;
    public int heavyBlockStunTicks = 4;
    /** Victim of a clean hit is interrupted for this long. */
    public int lightHitStunTicks = 8;
    public int heavyHitStunTicks = 12;
    /** How long a hit stuns, by the body part (arms shouldn't be as bad as a head); times the ticks above. */
    public double headStun = 1.4;
    public double torsoStun = 1.0;
    public double legsStun = 0.75;
    public double armsStun = 0.4;
    /** Every further hit within stunMemoryTicks of the last one stuns this much shorter, so head hits never chain without end. */
    public double stunDecay = 0.75;
    public int stunMemoryTicks = 30;
    /**
     * Where a fighter aims (Epic Fight only): it turns a little to that side at the start of a blow, so that its weapon should reach
     * this part first. Shares; what a touch counts for never changes. All 0 = straight at the foe.
     */
    public double aimHead = 0.12, aimTorso = 0.73, aimArms = 0.05, aimLegs = 0.1;
    /** The most it turns for it, in degrees to either side. */
    public double aimTurn = 36;
    /**
     * Epic Fight: once a swing has started, the attacker turns after a foe that dodges at most this many degrees a tick, and this many while the
     * blade is out: whoever steps aside in time is really out of its path. 180 = it follows every step, as before.
     */
    public double epicTurnSwing = 6, epicTurnLive = 2;
    /** Epic Fight: a dodge starts this many ticks before the blade is out (never before the swing starts), and its crouch before the step goes this much faster. */
    public int epicDodgeLead = 5;
    public double epicDodgeQuick = 2.2;
    /** How often a dodging soldier reads the swing and takes the way that leaves its path (left, right, back or a roll); else any way. A way the viewer called is always taken. */
    public double epicDodgeRead = 0.8;
    /** With more Epic Fight fighters than epicDrawAll in the picture, only those this close to the camera (blocks) are drawn its way, the others simply: it costs a lot of the frame rate. */
    public int epicDrawAll = 12;
    public double epicDrawBlocks = 10;
    /** How far the hit body part gives way (Epic Fight only; 0 = not at all, 1 = as designed). */
    public double hitPose = 1.0;
    /** A parry only works if the defender's parry lands in the last N ticks before impact (200 ms). */
    public int parryWindowTicks = 4;
    /** Heavies hold their wind-up this long before the (player-speed) Better Combat swing starts. */
    public int heavyChargeTicks = 8;
    /** A blocked blow that carried tap power still does this share of its damage. Parries stop it all. */
    public double blockChip = 0.5;
    /** Holding a shield makes blocks more likely. */
    public double shieldBlockBonus = 0.25;
    /** A shield holder blocks the first blow of the fight this often (almost always). */
    public double shieldFirstBlockChance = 0.95;
    /** Extra block chance while the foe's longer weapon reaches and yours doesn't (block to get in close). */
    public double outreachedBlockBonus = 0.3;
    /** Attacker staggered after being parried: long enough for a guaranteed light. */
    public int parryStaggerTicks = 3;
    /** A parry gives a guaranteed punish (For Honor). Off: the parrier ripostes at once, and that can still be defended. */
    public boolean parryPunish = false;
    /** Guard break: wind-up, range (body heights, centre to centre) and the stagger it causes. */
    public int guardBreakWindupTicks = 5;
    public double guardBreakRange = 0.7;
    public int guardBreakStaggerTicks = 26;
    public int attackIntervalMinTicks = 6;
    public int attackIntervalMaxTicks = 22;
    /** Attacker AI: share of heavies, how often a heavy is feinted, how often it tries a guard break. */
    public double heavyChance = 0.35;
    public double feintChance = 0.25;
    public double guardBreakChance = 0.08;
    /** Defender AI, rolled once per incoming attack (what is left over = guessing the wrong side). */
    public double parryChance = 0.3;
    public double blockChance = 0.42;
    /** A block on the wrong side (fumble the block and you get hit, full damage). */
    public double blockMistakeChance = 0.15;
    /** YOMIM in-and-out: chance to step back out of both reaches once an exchange is over, for how long, how far past the longer reach (body heights). */
    public double stepOutChance = 0.75;
    public int stepOutTicks = 14;
    public double stepOutMargin = 0.2;
    /** How fast a waiting fighter backs away while the foe steps in (share of its footwork; the stepper is stepInSpeed). */
    public double giveGroundSpeed = 0.6;
    /** Waiting spot: this far past your own reach (body heights), and never inside the foe's reach + spacingMargin. */
    public double ownReachMargin = 0.08;
    /** Spellcasters: spell range in body heights, the share of it they fight from at most, how far past the foe's reach they like to stand, and how long a cast may wait for a good moment (ticks). */
    public double casterRangeH = 12.0;
    public double casterRangeShare = 0.6;
    public double casterGapH = 3.0;
    public int casterHoldTicks = 60;
    /** Mid-fight loot: fighters run for dropped gear that beats theirs (the one losing badly, most of all). Speed = share of footwork; it goes when the item's worth x (1 + disadvantage) / (1 + distance in blocks) reaches lootDesire. */
    public boolean fightLoot = true;
    /**
     * Power knockback: a clean hit carrying more than knockLikes likes of power pushes the soldier back,
     * harder the more power: throw strength = knockGrowth per tenfold of power over the threshold, at most knockMax
     * (1 = clear across the arena). Below knockThrowFrom it is a push (knockPushMin..knockPushMax vanilla knockback
     * units, the hit's own small push included, never more); from there it flies; from knockSmashFrom it smashes the
     * wall for bonus damage knockSmashDamage x strength. Blocks and parries never knock anybody back.
     */
    public double knockLikes = 10, knockGrowth = 0.35, knockMax = 1.5;
    public double knockPushMin = 0.25, knockPushMax = 1.4, knockThrowFrom = 0.4, knockSmashFrom = 1.0, knockSmashDamage = 25;
    /** Knockback chains: a knocked-back soldier hands this share of its knockback to whoever it runs into (no damage), down to knockChainMin. */
    public double knockChainShare = 0.5, knockChainMin = 0.08;
    /**
     * "!hold" / "!meditate" / "!focus": the soldier keeps out of every enemy's reach plus holdMarginH of its
     * heights (running at holdRunSpeed x footwork) and holds there for holdSeconds so its viewer can tap; "!fight" (holdEndWords)
     * or another command ends it; again holdCooldownSeconds after starting one.
     */
    public List<String> holdWords = new ArrayList<>(List.of("hold", "meditate", "focus"));
    public List<String> holdEndWords = new ArrayList<>(List.of("fight"));
    public double holdSeconds = 60, holdCooldownSeconds = 5, holdMarginH = 2.5, holdRunSpeed = 1.6;
    /** The enemies facing a holder wait outside its reach: in a 1v1 for its first holdGraceSeconds (a stare-down, so the holder gets to tap, then the fight goes on), in Red vs. Blue for the whole hold; at most once per holdGraceEverySeconds. */
    public double holdGraceSeconds = 8, holdGraceEverySeconds = 30;
    /**
     * "!block" / "!dodge" / "!attack": every message makes it the soldier's answer to every blow (block, dodge)
     * or has it attack at once and keep pressing, for stanceSeconds more; held stanceMaxSeconds in a row it wears out, then
     * none for stanceRestSeconds. No wait between messages (unlike the other orders).
     */
    public List<String> blockWords = new ArrayList<>(List.of("block", "guard", "defend"));
    public List<String> dodgeWords = new ArrayList<>(List.of("dodge", "evade", "roll"));
    public List<String> attackWords = new ArrayList<>(List.of("attack", "strike", "charge"));
    public double stanceSeconds = 2.5, stanceMaxSeconds = 6, stanceRestSeconds = 3;
    /**
     * Side orders, with "!" or ".": attack/hit left|right|top, block left|right|top, dodge left|right|back, and
     * "light" / "heavy" attack (with or without a side). A heavy throws all the soldier's power into the blow and loses it all
     * even if it is blocked, parried or dodged; a light keeps its power when it hits a guard. A block called on the side the
     * blow comes from is a perfect block; on the wrong side the blow gets through. The typo lists are words that count too.
     */
    public List<String> hitWords = new ArrayList<>(List.of("hit", "swing", "slash", "hitt"));
    public List<String> attackTypos = new ArrayList<>(List.of("atack", "attak", "attck", "attac", "atak", "atk", "attk", "atttack", "attakc", "attcak", "heavyattack", "lightattack"));
    public List<String> blockTypos = new ArrayList<>(List.of("blok", "blck", "blcok", "bloc", "blokc", "bock", "blook", "bllock", "blocc"));
    public List<String> dodgeTypos = new ArrayList<>(List.of("dodg", "doge", "dogde", "dodje", "doddge", "dode", "dodgee", "ddoge", "dosge"));
    public List<String> lightWords = new ArrayList<>(List.of("light", "lite", "ligth", "lght", "lightt", "lightattack", "quick"));
    public List<String> heavyWords = new ArrayList<>(List.of("heavy", "hevy", "heavey", "haevy", "heavvy", "hvy", "heav", "heavyattack", "strong"));
    public List<String> leftWords = new ArrayList<>(List.of("left", "l", "lft", "leftt", "lef", "letf", "lfet"));
    public List<String> rightWords = new ArrayList<>(List.of("right", "r", "rigth", "rght", "rite", "righ", "rihgt", "riht"));
    public List<String> topWords = new ArrayList<>(List.of("top", "up", "overhead", "high", "tp", "topp", "tpo", "head"));
    public List<String> backWords = new ArrayList<>(List.of("back", "backward", "backwards", "bak", "bck", "bakc", "away"));
    /** "!dodge" makes the soldier dodge at most this many blows in a row (then it reads the blows as usual until the next rest), so dodge spam can't stall a fight. */
    public int stanceDodgeMax = 3;
    /**
     * Resolve: within resolveRangeH soldier heights of an enemy holding resolvePower+ stored power and resolveRatio
     * times its own, a soldier's resolve (0..1) drops by resolveDrain per half second (x the tenfolds between them, 0.5x to 3x),
     * else it comes back by resolveRegen. Below resolveBreak it drifts (resolveDriftSpeed x footwork) out of that enemy's reach
     * + resolveKeepH heights and doesn't attack; cornered, hit by that enemy, or after resolveMaxSeconds it steels itself (nothing
     * scares it for resolveBraveSeconds). Two holders of resolvePower+ facing each other stare each other down for stareSeconds
     * first. resolvePower 0 turns it off.
     */
    public double resolvePower = 1000, resolveRatio = 3, resolveRangeH = 10, resolveDrain = 0.03, resolveRegen = 0.05, resolveBreak = 0.5;
    public double resolveDriftSpeed = 0.9, resolveKeepH = 6.0, resolveMaxSeconds = 15, resolveBraveSeconds = 10, stareSeconds = 3;
    /** Power spent on a blow still counts for resolve for a while: what a soldier held halves every resolveAweHalfLife seconds, so a spammer who keeps tapping stays scary between blows. */
    public double resolveAweHalfLife = 10;
    /**
     * Listening: the higher a fighting soldier's resolve, the more of its viewer's fight and dance moves it carries out.
     * Every half second: an enemy within resolveRangeH heights with more power wears it down by resolveFall (x the tenfolds between them,
     * 0.25x to 2x), but that alone never below resolveFloor; having more power than every enemy near raises it by resolveRise (same scale);
     * nobody near or even, it comes back by resolveRegen. An enemy with resolveRatio times its power who gains resolveFlareLikes+ power in
     * that half second (a flare) knocks off resolveFlareDrop at once, down to resolveFlareFloor. A move goes through with the chance
     * listenMin + (1 - listenMin) x resolve squared, and never more than listenMaxRefusals in a row are refused, so weak viewers still play.
     * !join, !sitout, !give, !hold and the like always work. resolveListen false: every move goes through, as before.
     */
    public boolean resolveListen = true;
    public double resolveFall = 0.04, resolveRise = 0.06, resolveFloor = 0.55, resolveFlareLikes = 30, resolveFlareDrop = 0.2, resolveFlareFloor = 0.15;
    public double listenMin = 0.3;
    public int listenMaxRefusals = 2;
    /**
     * Tap to charge: while a fighter's viewer keeps tapping (power went up in the last chargePauseSeconds), the soldier
     * only defends and gathers its aura; when the taps stop it attacks with what it gathered for chargeReleaseSeconds. A charge lasts
     * at most chargeMaxSeconds, then chargeCooldownSeconds before the next one, so a
     * constant tapper still fights. The viewer's own move orders come first. Enemies within resolveRangeH who watch a stronger one
     * charge lose chargeDrain resolve per half second (x the tenfolds between them, 0.5x to 3x), down to chargeFloor.
     */
    public boolean tapCharge = true;
    public double chargePauseSeconds = 1.5, chargeMaxSeconds = 6, chargeCooldownSeconds = 3, chargeReleaseSeconds = 3;
    /**
     * Pressing a charge: only one of two soldiers facing each other charges at a time (the other keeps fighting, its
     * power still grows). Whoever fights a charging soldier presses in and attacks to break it, its resolve or nerve notwithstanding,
     * unless the charger holds chargeFearFrom+ power and resolveRatio times its own: then it hangs back with a chance that grows to
     * certain at chargeFearFull (and with a tenfold gap). Below chargeFearFrom, watching a charge never takes resolve below chargeSafeFloor.
     */
    public double chargeFearFrom = 7000, chargeFearFull = 10000, chargeSafeFloor = 0.55;
    public double chargeDrain = 0.03, chargeFloor = 0.35;
    /** More power, more of a crowd caught by one swing: against the other enemies the blade reaches multiHitPowerGrowth further per tenfold of power past knockLikes, at most multiHitPowerMax (0.5 = half again). */
    public double multiHitPowerGrowth = 0.12, multiHitPowerMax = 0.5;
    /** One swing hits every enemy its blade passes through; the ones it wasn't aimed at take this share. */
    public boolean multiHit = true;
    public double multiHitShare = 1.0;
    public double lootRunSpeed = 1.8;
    public double lootDesire = 0.6;
    /** Overheal drop (replaces the overheal for winning): a fallen soldier bursts this share of its total health into red dye (one, or dozens with roses: Match.dyes) anyone can grab, mid-fight too, ahead of fighting. Roses still overheal as before. */
    public double deathHealDrop = 0.10;
    /** Share of the attacker's power knocked off: normal block, perfect block (a parry just off the timing), parry. */
    public double blockPowerLoss = 0.10;
    public double perfectBlockPowerLoss = 0.50;
    public double parryPowerLoss = 1.0;
    /** Share of its power a landed blow uses up (soldiers hold on to their power through their attacks; it was all of it). The blow still hits with all of it. A fallen soldier loses all its power. */
    public double hitPowerSpend = 0.25;
    /** Shortest dodge; it always lasts through the whole blow and is invulnerable (YOMIM's dodge i-frames). */
    public int dodgeTicks = 6;
    /** Weapon damage (balanced against the starting stick): stick = min, the best weapons approach max; curve = attack damage for 63% of the way. */
    public double weaponMultMin = 0.6;
    public double weaponMultMax = 1.25;
    public double weaponMultCurve = 7.0;
    /** Chance to answer right away after blocking a blow. */
    public double riposteChance = 0.5;
    /** Chance to drop your own windup (before the swing starts) to defend a blow that lands first. */
    public double cancelToDefendChance = 0.85;
    /** Footwork speed in body heights per tick. */
    public double footworkSpeed = 0.05;
    public double dodgeChance = 0.45;
    /** Share of dodges that are a side step instead of a step back. */
    public double sideStepShare = 0.35;
    /** Chance to counter (tech) a guard break. */
    public double guardBreakCounterChance = 0.4;
    /** How long the defender needs to see the attack before it can react (lights are harder to read than heavies). */
    public int reactionMinTicks = 2;
    public int reactionMaxTicks = 5;
    /** Config layout version (older files get the new combat defaults once). */
    public int configVersion = 0;
    /** Damage multiplier by the body part the blade touches first. */
    public double headMultiplier = 1.35;
    public double torsoMultiplier = 1.0;
    public double legsMultiplier = 0.75;
    public double armsMultiplier = 0.8;
    /** Headshots are always critical hits: this much extra on top of the head multiplier. */
    public double headCritMultiplier = 1.5;
    /** Spacing: fighters wait this far (body heights) outside the longer weapon's reach and step in to strike. */
    public double spacingMargin = 0.3;
    public int stepInTicks = 6;
    public double stepInSpeed = 2.2;
    public double backStepSpeed = 1.5;
    /** The neutral game: ticks a fighter waits out of reach after an exchange before stepping in again. */
    public int neutralMinTicks = 18;
    public int neutralMaxTicks = 40;
    /** Match end (knockout or time): a surviving fighter takes this share of its opponent's starting health. */
    public double lifestealShare = 0.10;
    /** Fighter name and power line size (x vanilla name tag), drawn beside the health bar. */
    public double fighterNameScale = 0.49;
    /** Seats per smooth sandstone block, side by side. */
    public int seatsPerBlock = 3;
    /** Test buttons (stress / full test): likes each soldier gets per second. */
    public int testLikesPerSecond = 15;
    /** Fights on one fight card: set in stone once they are up; the next card is picked when they are done. */
    public int cardFights = 5;
    /** The last fight of every card is a special event, drawn by modeOdds: 2v2, 1v2, everyone vs 1 or King of the Castle. */
    public boolean cardEvent = true;
    /** The first card of a stream waits up to this long for enough viewers to fill it. */
    public int cardWaitSeconds = 20;
    // ---- banter: viewers who @ each other get matched up ----
    /** The one a viewer mentioned most is their grudge, from this many mentions on (or a challenge that was answered); a single one pulls nobody. */
    public int rivalLeastMentions = 2;
    /** After two viewers met, their count starts over and they get other opponents for this long. */
    public double rivalRestMinutes = 20;
    /** Two who don't mention each other for this long are forgotten. */
    public double rivalForgetMinutes = 120;
    /** At most this many grudge fights per card. */
    public int cardRivalFights = 3;
    // ---- who meets whom (Matchmaker) ----
    /** What two get for having both paid this stream, for both having overheal, for both hitting hard, and for a grudge. Paid counts first, then overheal, then damage; the grudge more than the three together. */
    public double matchPaidWeight = 100, matchOverhealWeight = 30, matchDamageWeight = 10, matchGrudgeWeight = 300;
    /** From this many coins, this much overheal and this much damage a blow on, somebody counts in full (the first bit counts half). */
    public double matchPaidFull = 1000, matchOverhealFull = 1000, matchDamageFull = 100_000;
    /** This many 1v1s of every card (never more than half) go to whoever is first in line, paid or not. */
    public int matchLineFights = 2;
    /** Their opponent is picked by the weights from this many behind them in line. */
    public int matchLineLook = 6;
    /** What counts as a challenge (any case, "vs", "v" and "versus" are the same, so are "u" and "you"). */
    public List<String> challengeWords = new ArrayList<>(List.of("1v1", "one v one", "one on one", "fight me", "fight you", "lets fight", "wanna fight", "want to fight",
            "scared to fight", "box me", "square up", "run it", "rematch", "duel", "me v you", "you v me", "me v @", "@ v me", "come at me", "catch these hands",
            "catch hands", "these hands", "throw hands", "want smoke", "the smoke", "smoke you", "beat you", "beat your", "destroy you", "cook you", "end you",
            "kill you", "take you on", "youre next", "meet me in the arena", "get in the ring"));
    /** Names of the pool shown on the diamond block TVs. */
    public int poolShown = 30;
    /** Every match someone waits counts as this many likes in the pool. */
    public int waitWorthLikes = 500;
    /** Someone who leaves and comes back within this many minutes keeps what they waited. */
    public double placeKeptMinutes = 5;
    /** Arena TVs (a lapis block touching the TV): the TV frame around the screen, in blocks, left uncovered. */
    public double tvScreenInset = 0.125;
    /** Logs the fighters' distance and reach twice a second (for tuning the spacing). */
    public boolean spacingDebug = false;
    /** Side steps while out of reach (chance per tick), and the back-dodge into a leaping heavy. */
    public double neutralSideStepChance = 0.05;
    public double leapChance = 0.4;
    /** How far past its reach (body heights) the leap can cover, how high it goes, and its damage (it always crits). */
    public double leapRange = 0.9;
    public double leapHeight = 0.45;
    public double leapCritMultiplier = 1.5;
    /** Share of a blow's damage that gets through a block: with a weapon, with a shield (a parry stops it all). */
    public double weaponBlockDamage = 0.3;
    public double shieldBlockDamage = 0.1;
    /** Armor stands holding a Curator Media camcorder near the arena turn to follow the fighters (and zoom to frame them). */
    public boolean cameraFollow = true;
    public boolean cameraAutoZoom = true;
    public double cameraMinFov = 15;
    public double cameraMaxFov = 70;
    /** Stadium cameras (/stadium camera): the arena TVs cut to whoever chats or sends a gift. */
    public boolean stadiumCamera = false;
    public double stadiumChatSeconds = 4;
    /** How long the TV cameras stay on the soldier of "!cam focus @name". */
    public double stadiumFocusSeconds = 15;
    /** For a 1-coin gift; pricier gifts stay on up to twice as long. */
    public double stadiumGiftSeconds = 5;
    /** How far the tripod cameras zoom in (degrees, smaller = closer): with a spyglass in the lens slot, and without. */
    public double stadiumTelescopeFov = 4;
    public double stadiumLensFov = 12;
    /** After a switch a shot stays at least this long, whoever is waiting (no whiplash). */
    public double stadiumHoldSeconds = 6;
    /** During a fight another camera takes over this often. */
    public double stadiumCutSeconds = 9;
    /** The fight is the main shot: a look at a chatter is this short, and the fight is back on for at least stadiumActionSeconds before the next one. */
    public double stadiumChatCutSeconds = 3;
    public double stadiumActionSeconds = 8;
    /** The cameras stay on the fight, also for gifts, while a fighter is at this share of its health or less, or has this much power. */
    public double stadiumLowHealth = 0.3;
    public double stadiumHighPower = 1000;
    /** A new shot starts out of focus and sharpens. */
    public boolean stadiumFocusPull = true;
    /** Split screen: the TVs show both sides at once, each filmed by its own camera, from the walk in until the first blow lands or is blocked (/stadium split on|off). */
    public boolean stadiumSplit = true; // The streamer has seen it and likes it
    /** The longest it lasts when nobody strikes. */
    public double stadiumSplitMaxSeconds = 60;
    /** Red vs Blue: both teams from the start of each match until they meet; it can begin in the first seconds of one (0 = never), and not with more viewers than this in the stadium: every camera costs frames there. */
    public double stadiumSplitRvbSeconds = 8;
    public int stadiumSplitRvbMax = 150;
    /** Chat split: during a fight whoever chats gets the top half of the TVs and the fight stays on the bottom half, instead of a cut away from it (/stadium chatsplit on|off). On since 0.13.88. */
    public boolean stadiumChatSplit = true;
    /** How long a chatter keeps the top half; writing again keeps it longer, and somebody else who writes gets it after 4 seconds. */
    public double stadiumChatSplitSeconds = 5;
    /** With a busy chat, one after another: after so long the fight has the whole TV again, for stadiumActionSeconds. */
    public double stadiumChatSplitMaxSeconds = 15;
    /** The camcorders on tripods around the arena can't be broken, pushed or taken off, also while protect is off (/stadium protect on|off). */
    public boolean stadiumProtect = true;
    /** Who else may sit at the media control panel, besides operators (/arena crew add|remove|list <name>). */
    public java.util.List<String> panelCrew = new java.util.ArrayList<>();
    /** Logs every new shot. */
    public boolean stadiumDebug = false;
    /** Set once the button has been written on one of the blank signs. */
    public boolean stadiumButtonPlaced = false;
    /** The auras' amount of particles: more power = more of them, and a flare while likes come in. 0 = off. */
    public double auraFlare = 1;
    /** The stored power as a flame-like envelope around the body, higher with more power, and columns far away in the crowd. false = only particles, as before. */
    public boolean auraEnvelope = true;
    /** Impact frames break the body part that was hit into blocks; a survivor's grows back after this many ticks. */
    public boolean shatter = true;
    public int shatterRegrowTicks = 40;
    /** The crew can pick soldiers up, throw and smash them with an empty hand. The hammers work either way. */
    public boolean hands = true;
    /** How fast a thrown one starts, in blocks a tick. */
    public double handThrowSpeed = 1.3;
    /** How long a kick hammer keeps somebody out (Twitch and YouTube: the timeout). */
    public int kickMinutes = 10;
    /** Impact frames (the obsidian button, /arena impact): a clean hit of at least this much damage. */
    public boolean impactFrames = true;
    public double impactDamage = 1000;
    /** Impact frames: amount of particles, camera shake, and the slow motion (tick rate, real ms). */
    public double impactParticles = 1;
    public double impactShake = 1;
    /** Who watches the hit gets the ink: from this many blocks away at most, times the zoom (35 = about 50 blocks for a player), and with no wall between. */
    public double impactSight = 35;
    /** The arena's lines go into everybody's chat, wherever they are. Off: only to the host and whoever is at the arena or in its control rooms. */
    public boolean feedEverywhere = false;
    /** No slow motion while somebody on the server is away from the arena: it slows the whole server. Off: always slow motion. */
    public boolean slowMotionAlone = true;
    public float impactSlowMotion = 4f;
    public int impactSlowMotionMs = 700;
    public boolean impactButtonPlaced = false;
    /** Big hits, some gifts and the Galaxy throw a soldier across the arena; hitting the wall hurts (at full speed this much). */
    public boolean fling = true;
    public double smashDamage = 15;
    public int smashStaggerTicks = 30;
    public double galaxyFling = 1.0, rocketFling = 0.55, punchFling = 0.8, impactFling = 0.8;
    /** Knocked out soldiers fall as Physics Mod ragdolls instead of crumbling to blocks. */
    public boolean ragdollKnockouts = true;
    public double knockbackPerDamage = 0.03;
    public double knockbackMax = 0.6;
    /** Knockback per hit (vanilla mob hit = 0.4 for a player-sized body), scaled to the soldier: same push every hit, like YOMIM. */
    public double knockbackStrength = 0.4;
    /** Draw the blade's path with tiny particles (to check the hitbox by eye). */
    public boolean showSwingPath = true;
    /**
     * Weapon reach, all in the attacker's body heights. The first profile whose key appears in the weapon id wins.
     * "thrust" makes the top attack a straight stab (Tiny Soldiers' spear_thrust animation).
     */
    public List<WeaponProfile> weapons = defaultWeapons();

    public static final class WeaponProfile {
        public String match;
        /** Where the grip sits from the shoulder, and blade length past the grip. */
        public double arm = 0.3;
        public double blade = 0.55;
        /** Half-width of the blade's edge (how forgiving the hitbox is). */
        public double edge = 0.03;
        public boolean thrust;
        public double damageMultiplier = 1;
        /** Extra wind-up ticks (heavy weapons are slower). */
        public int extraWindup;

        public WeaponProfile() {}

        WeaponProfile(String match, double arm, double blade, double edge, boolean thrust, double dmg, int extraWindup) {
            this.match = match;
            this.arm = arm;
            this.blade = blade;
            this.edge = edge;
            this.thrust = thrust;
            this.damageMultiplier = dmg;
            this.extraWindup = extraWindup;
        }
    }

    static List<WeaponProfile> defaultWeapons() {
        List<WeaponProfile> l = new ArrayList<>();
        l.add(new WeaponProfile("halberd", 0.3, 1.05, 0.04, true, 1.25, 4));
        l.add(new WeaponProfile("spear", 0.3, 0.95, 0.03, true, 1.1, 2));
        l.add(new WeaponProfile("axe", 0.3, 0.5, 0.04, false, 1.15, 2));
        l.add(new WeaponProfile("sword", 0.3, 0.55, 0.03, false, 1.0, 0));
        l.add(new WeaponProfile("stick", 0.3, 0.45, 0.03, false, 1.0, 0));
        l.add(new WeaponProfile("", 0.3, 0.5, 0.03, false, 1.0, 0));
        return l;
    }

    public WeaponProfile weaponProfile() { return weaponProfile(weapon); }

    public WeaponProfile weaponProfile(String id) {
        String w = id == null ? "" : id.toLowerCase(java.util.Locale.ROOT);
        if (weapons != null) for (WeaponProfile p : weapons) if (p.match != null && w.contains(p.match.toLowerCase(java.util.Locale.ROOT))) return p;
        return new WeaponProfile("", 0.3, 0.55, 0.03, false, 1.0, 0);
    }

    // ---- Better Combat (Better Mob Combat Reimagined must be installed) ----
    /** Better Combat's slash trails on every blow. */
    public boolean betterCombatTrails = true;
    /** Better Combat animation per weapon grip and attack side (side as the defender sees it). */
    public Map<String, String> betterCombatAnimations = defaultAnimations();
    /** Slash trail size (body heights), height on the body, distance in front, and roll per side (degrees). */
    public double slashScale = 0.5625;
    public double slashHeight = 0.62;
    public double slashForward = 0.35;
    public float slashRollLeft = 0f;
    public float slashRollRight = 180f;
    public float slashRollTop = 90f;

    // ---- looks ----
    /** Particles next to a soldier are drawn this big (client side). */
    public double particleScale = 0.255;
    /** Iron's Spellbooks' spells and lightning bolts are drawn this big (looks only, 1 = as made; 60% smaller). */
    public double spellScale = 0.4, lightningScale = 0.4;
    /** The same for spells made of many big pieces (tentacles, fangs, thrown-up ground), which walled the fighters in even at 0.4. */
    public double spellPieceScale = 0.12;
    /** Audience soldiers in the stands are drawn see-through at this opacity, solid while you look at one. */
    public double audienceOpacity = 0.25;
    /** Spectator name tags: always shown, at this opacity (full while hovered). */
    public double audienceNameOpacity = 0.25;
    /** Better Combat also leans/moves the whole body; off keeps the feet planted (arms and torso still animate). */
    public boolean wholeBodyLean = false;
    /** Better Combat's body twist/lean/step, shrunk to soldier size (player-sized it tips the whole soldier over). */
    public boolean bodyMotion = true;
    public double bodyTwist = 1.0;
    /** Whole-body pitch/roll from the animation (0 = never lean; the streamer does not want the lean). */
    public double bodyLean = 1.0;
    public double bodyShift = 1.0;
    /** Parrying or blocking without a shield: the sword is brought across the body (old sword block). */
    public boolean swordGuard = true;
    /** Name tags of all soldiers at this size (1 = vanilla). */
    public double nameTagScale = 0.7;
    /** Fighters stand at Better Combat's weapon reach (player range / 1.8 body heights) times this. */
    public double bcReachScale = 0.55;
    /** TikTok chat shows in a bubble over the viewer's own soldier (stands or mid-fight). */
    public boolean chatBubbles = true;
    /** Soldiers mumble the chats they say; how loud is the slider "Soldier Voices" in Music & Sounds. voiceReach: blocks a talking voice carries (a yell further). */
    public boolean voices = true;
    public double voiceReach = 10;
    /**
     * Who is heard goes by distance (a hundred people were too crowded). Up to voiceNear blocks from the camera soldiers speak clearly, voiceNearMost
     * of them at once; up to voiceMiddle one now and then, softer (voiceMiddleMost at once, voiceMiddleGap seconds between two); further away they are only part of
     * the murmur, which grows with how many chat (voiceMurmur: 0 = none, 1 = normal). Fighters of a 1v1 or team fight and whoever is on the screens are heard first,
     * from anywhere. A camera that zooms in brings everybody closer. Read again with /arena reload.
     */
    public double voiceNear = 10, voiceMiddle = 30, voiceMiddleGap = 0.8, voiceMurmur = 1;
    public int voiceNearMost = 2, voiceMiddleMost = 1;
    /** Better Combat combos: chance to chain the next step after each swing, and the gap between steps. */
    public double comboContinueChance = 0.8;
    public int comboGapTicks = 1;
    /** Chance a defender answers a blow with its own, timed to land on the same tick (a clash: power halved). */
    public double clashChance = 0.15;
    public int clashStunTicks = 4;
    /** Orange "full test" button: viewers (max), minutes it runs, chat lines per second. */
    public int fullTestViewers = 100;
    public int fullTestMinutes = 10;
    public double fullTestChatsPerSecond = 1.5;
    /** The three buttons with 100 made-up chatters: each writes about every so many seconds, and they leave by themselves after this many minutes. */
    public double testCrowdChatSeconds = 10;
    public int testCrowdMinutes = 30;
    /** Rebuilds the test station once when its buttons change. */
    public int stationVersion = 0;
    /** The streamer's own test buttons ("x,y,z" -> action), found from the signs next to them on every start (/arena buttons). */
    public Map<String, String> testButtons = new java.util.LinkedHashMap<>();
    /** Chats Flotantes 3D test chats (F7) become arena viewers with bubbles over their soldier. */
    public boolean floatingTestToArena = true;
    public double chatBubbleSeconds = 5;
    /**
     * Jump as a fight move: "!jump" / ".jump" makes a fighter hop jumpHeight body heights straight up (no sideways
     * move, so it never leaves the field). An attack started within jumpAttackSeconds after it is a jump attack: it hops into the
     * blow if it has landed already, hits jumpAttackDamage times as hard (light, heavy and sides as called), and a miss leaves it
     * open jumpMissTicks longer. In the air, a light blow from the left or right passes under it with the chance jumpOverChance
     * (a dodge slips every blow; a jump only some). jumpCombat false: "!jump" is the old hopping order.
     */
    public boolean jumpCombat = true;
    public double jumpHeight = 0.6, jumpAttackSeconds = 2.0, jumpAttackDamage = 1.3, jumpOverChance = 0.35;
    public int jumpMissTicks = 10;
    /** A command's emote that went through: drops like something heavy in emoteDropSeconds (speeding up), then fades out on the ground in emoteFadeSeconds. */
    public double emoteDropSeconds = 0.6, emoteFadeSeconds = 0.3;
    public int chatBubbleMaxChars = 120;
    /** Bubble width in name tag pixels before the text wraps. */
    public int chatBubbleWidth = 110;
    public boolean revealOnLook = true;
    /** Health bar (no numbers) above each fighter's name tag. */
    public boolean healthBars = true;
    public double healthBarOpacity = 0.75;
    public double healthBarScale = 0.35;
    /** Blocks above the name tag. */
    public double healthBarOffset = 0.38;
    /** Fighter name tags (and the power line under them) sit this many blocks higher, clear of the head. */
    public double nameTagLift = 0.27;
    /** Heart particles near soldiers: this much of their (already shrunk) size. */
    public double heartScale = 0.75;
    /** Firework sparks: this much of their size and spread (smaller bursts). */
    public double fireworkScale = 0.28;
    /** Slow motion on a critical hit or a combo (tick rate, real ms) and the ticks between two such moments. */
    public float momentSlowMotion = 8f;
    public int momentSlowMotionMs = 650;
    public int momentCooldownTicks = 100;
    /** Power a blow must carry to count as a critical hit (head hits and counter hits always do). */
    public double critPower = 25;
    /** The punish after a parry can still be blocked this often (a quick reaction). */
    public double quickRecoverChance = 0.35;
    /** Parries that are timed right (the rest come up early and are blocks). */
    public double parryTimingChance = 0.6;
    /** Reading: parry chance and timing per body height of the attacker's reach above a sword's (longer = easier). */
    public double readPerReach = 0.25;
    /** Most health one rose-type gift event can give. */
    public double healMaxPerGift = 0; // 0 = no cap: roses overheal without limit

    static Map<String, String> defaultAnimations() {
        Map<String, String> m = new java.util.LinkedHashMap<>();
        m.put("one_handed.LEFT", "bettercombat:one_handed_slash_horizontal_right");
        m.put("one_handed.RIGHT", "bettercombat:one_handed_slash_horizontal_left");
        m.put("one_handed.TOP", "bettercombat:one_handed_slam");
        m.put("one_handed.TOP.thrust", "bettercombat:one_handed_stab");
        m.put("two_handed.LEFT", "bettercombat:two_handed_slash_horizontal_right");
        m.put("two_handed.RIGHT", "bettercombat:two_handed_slash_horizontal_left");
        m.put("two_handed.TOP", "bettercombat:two_handed_slam");
        m.put("two_handed.TOP.thrust", "bettercombat:two_handed_stab_right");
        return m;
    }

    // ---- match flow ----
    public int introSeconds = 4;
    public int matchSeconds = 120;
    public int resultsSeconds = 6;
    /** The break between two matches, from the knockout until the next fighters walk out (30 seconds flat), and how much of it is the winner's. */
    public int intermissionSeconds = 30;
    public int winnerScreenSeconds = 10;
    public int restMatches = 3;
    /** In the queue order one chat (at most one per 5 s) counts as this many likes. */
    public int chatWorthLikes = 100;
    /** In the pool one share of the LIVE (at most one per 10 s) counts as this many likes. */
    public int shareWorthLikes = 300;
    /** Most soldiers on the crowd side of everyone-vs-one (keeps the server running smoothly). */
    public int allVsOneMax = 40;
    // ---- King of the Castle: the top gifter against the whole chat until the king dies ----
    /** The gate opens this often: one challenger first, then two, then three... */
    public int kingWaveSeconds = 30;
    /** Most challengers on the floor at once (keeps the server running smoothly). */
    public int kingMaxFoes = 40;
    /** Starts by itself after this many matches (0 = only with the button or /arena king). */
    public int kingEvery = 0;
    /** The card's event and the random mode button: each mode's share of the draw (0 = never). Team fights up to 5v5 are the usual ones, everything else is rare. */
    public Map<String, Double> modeOdds = new java.util.LinkedHashMap<>(Map.of("mode_1v2", 20.0, "mode_2v2", 20.0, "mode_3v3", 18.0, "mode_4v4", 17.0, "mode_5v5", 17.0,
            "mode_all", 4.0, "king", 1.5, "ffa_5", 1.0, "ffa_gates", 1.0, "ffa_15", 0.5));
    // ---- free-for-all: everyone against everyone ----
    /** The two on a clock: whoever falls comes back in, most knockouts when the time is up wins. */
    public double ffaShortMinutes = 5, ffaLongMinutes = 15;
    /** Those two: the gates let the fallen (and newcomers) back in this often. */
    public int ffaBackSeconds = 8;
    /** The one with the gates: two start, every so many seconds one more comes in, then two, then three... One life each, the last one standing wins. */
    public int ffaGateSeconds = 30;
    /** After this long its gates stay shut, so it ends on a busy stream too. */
    public int ffaGatesMaxMinutes = 15;
    /** Most fighters on the floor at once, and most dropped items on it (the oldest go first), so the server keeps up. */
    public int ffaMaxFighters = 30, ffaMaxItems = 150;
    /** The white glazed terracotta button: fight cards are 1v1s only, without a special event. */
    public boolean onlyOneVsOne = false;
    /** The game mode every fight is (its button stays on), "" = mixed cards. */
    public String cardMode = "";
    /** Game mode buttons that were put on the button wall once (never again if they are taken down). */
    public List<String> modeButtonsPlaced = new ArrayList<>();
    /** Newer test buttons, by room (0 = old arena, 1 = stadium): each is put up once. */
    public List<String> roomButtonsPlaced = new ArrayList<>();
    /** What the RESTART button runs. Empty: nothing. */
    public String restartScript = "";
    /** Ghosts: the stands never hold more soldiers than the LIVE's viewer count (sent by the bridge). */
    public boolean trimToLiveViewers = true;
    /** Extra soldiers allowed over the viewer count (the host's own soldier). */
    public int liveViewerSlack = 1;
    /** Anyone who chatted, liked or gifted this recently is never removed by the viewer count. */
    public double keepActiveMinutes = 3.0;
    /** YouTube and Twitch don't say who left: a viewer from there gets up after this long without a chat. 0 = never. */
    public double otherQuietMinutes = 60;
    /** YouTube and Twitch don't say who liked: one chat gives as much power as this many likes, at most once every otherChatSeconds. 0 = off. */
    public int otherChatLikes = 15;
    public double otherChatSeconds = 5;
    /** Whoever walks to the black gate to leave drops everything first, for the others. */
    public boolean dropOnLeave = true;
    // ---- the chat's personality: talkers to the front, lurkers drift back, friends sit together ----
    public boolean crowdMoods = true;
    /** Words that mean a chat is talking to the host (counts as asking for attention). */
    public List<String> hostNames = new ArrayList<>(List.of("streamer"));
    /** How many talkers the front row is for: the 12th loudest still counts as front row. */
    public int crowdFrontRow = 12;
    /** Talking wears off: attention halves in this many minutes. */
    public double crowdHeatHalfMinutes = 4;
    public double crowdMaxHeat = 12;
    /** Quiet this long = lurking; then a step further back about every crowdDriftSeconds. */
    public double crowdLurkMinutes = 4;
    public double crowdDriftSeconds = 100;
    /** Repeated @s between two viewers are half forgotten after this long. */
    public double crowdFriendHalfMinutes = 20;
    /** Seat changes: how often they are looked at, how many at once, the least gain, and the rest between two moves. */
    public double crowdStepSeconds = 4;
    public int crowdMovesPerStep = 4;
    public double crowdMoveMinGain = 2.5;
    public double crowdMoveCooldownSeconds = 40;
    /** Logs every seat change. */
    public boolean crowdDebug = false;
    /** How much talking decides where they sit (a weight, not a strict order): 1 = only that, 0 = pure chance. */
    public double crowdTalkWeight = 0.6;
    /** How much they like a free seat next to them (0 = packed side by side). */
    public double crowdGapWeight = 0.6;
    /**
     * Thousands in the stands: whoever has no real soldier belongs to a group of about crowdGroupSize places,
     * always the same one. crowdStepTalk is how much talk brings them a step closer (an ordinary chat is about 1), after
     * crowdStepsToFront steps they are at the front, and one more is a soldier of their own; quiet for crowdStepBackMinutes is a
     * step back towards their own place. crowdPlaceBlocks: how far apart the places are (0 = only the seats there are).
     * crowdWalkers: how many change places at once. crowdFlatFrom: from this many blocks away a group is flat pictures (0 = never).
     * crowdFlatPixels: and only while somebody is not taller than this on the screen.
     */
    public boolean crowdGroups = true;
    /** From this many viewers on, those in the stands of the versus and extraction arenas are light figures (always); only who talks a lot sits there as a soldier of their own. */
    public int crowdFrom = 0;
    /** The same crowd in the Red vs Blue stadium and the extraction arena too. (Off: not tried in a game yet.) */
    public boolean crowdBattles = false;
    /** So many people can be seen in the versus arena's stands at once. When every seat is taken, the others stand and bunch up; 0 = only seats, the others wait behind the doors. */
    public int crowdMost = 10_000;
    public int crowdGroupSize = 96, crowdStepsToFront = 3, crowdWalkers = 40, versusRealSeats = 40;
    /** How strongly quiet viewers want their own seat, the same in every stream (a friend pulls with up to 10); at least so many seats are open, and so many for each viewer. */
    public double crowdHomePull = 4, crowdSeatsPerViewer = 2.5;
    public int crowdLeastSeats = 400; // (so many that the places stay the same from 40 to about 200 viewers: HomesTest numbers in HANDOFF.md)
    /** How much the seated crowd moves like water (CrowdWater): 0 = not at all, 1 = as made. */
    public double crowdWater = 1;
    /** Single people near the top bob up by themselves in it: 0 = never (idle people sit still), 1 = as made. */
    public double crowdSpray = 0;
    /** Those of one group sit close together (false: spread over the group's places). */
    public boolean crowdClumps = true;
    public double crowdStepTalk = 3, crowdStepBackMinutes = 6, crowdPlaceBlocks = 0.4, crowdFlatFrom = 0, crowdFlatPixels = 9;
    /** "!walk" and shadow boxing in the stands: how many at once (frame rate), and how fast they stroll in Red vs. Blue (blocks a tick). */
    public int standWalkersMax = 24;
    public int standBoxersMax = 24;
    /** So many of the light figures wave, clap, cheer, jump or dance at once at most (frame rate; the client draws them as a flipbook, see client/Flipbook). */
    public int crowdActsMax = 600;
    public double standWalkSpeed = 0.12;
    public float knockoutSlowMotion = 6f;
    public int knockoutSlowMotionMs = 1500;

    // ---- gifts ----
    /** A gift whose name contains one of these is a rose-type gift: it only heals. */
    public List<String> roseWords = new ArrayList<>(List.of("rose", "rosa", "bouquet", "flower", "tulip", "sunflower", "lily"));
    /** Chat commands: what viewers type to give things away. Typos, spaces and capitals don't matter. A word with "!" here always needs a mark in front (! / . #). */
    public List<String> giveCommands = new ArrayList<>(List.of("give", "!drop"));
    public List<String> giveAllWords = new ArrayList<>(List.of("all", "everything", "stuff"));
    public List<String> giveArenaWords = new ArrayList<>(List.of("arena", "middle", "center"));
    // ---------- Galaxy ----------
    /** Gift names that count as a Galaxy: the floor turns to stained glass and the gifter's soldier gets the aura. */
    public List<String> galaxyWords = new ArrayList<>(List.of("galaxy"));
    /** How long the glass floor stays after the last colour change. */
    public double galaxyFloorSeconds = 120;
    /** Strength III and Speed III for a Galaxy fighter, for the rest of its soldier's life. */
    public int galaxyStrengthLevel = 3, galaxySpeedLevel = 3;
    /** What those mean in the arena's own combat: damage x (1 + 0.3 per Strength level), footwork x (1 + 0.2 per Speed level). */
    public double galaxyDamagePerLevel = 0.3, galaxySpeedPerLevel = 0.2;
    /** Floor tiles currently glass (so a restart puts them back). */
    public List<int[]> galaxyTiles = new ArrayList<>();
    /** Health per rose (times the gift's diamond value when it is above 1). */
    public double healthPerRose = 6;
    /** For gifts the bridge sends without a diamond value. */
    public int unknownGiftDiamonds = 5;
    /** Repeated low-tier gifts in one streak apply at most this many times. */
    public int maxRepeatsPerGift = 20;
    // ---- magic: Iron's Spells 'n Spellbooks ----
    public boolean magic = true;
    /** A gift whose name contains this holds a spell book (empty: none does). */
    public String bookGift = "";
    public String bookItem = "irons_spellbooks:gold_spell_book";
    /** Gifts of this many coins or more bring a scroll (1000+: three, 5000+: five) ... */
    public int scrollFromCoins = 99;
    /** ... and so do these cheaper ones, by name. */
    public List<String> scrollGifts = new ArrayList<>(List.of("scroll", "magic feather", "courage potion", "perfume", "mushroom"));
    /** Arena damage of one scroll / one cast from a book: lowest to highest spell level (a fresh soldier has 100). */
    public double scrollDamageMin = 12, scrollDamageMax = 40;
    public double bookDamageMin = 6, bookDamageMax = 16;
    /** Seconds between two scrolls, and between casts from a book. */
    public double scrollCastSeconds = 1.5, bookCastSeconds = 8;
    /** Arena damage per point of the mod's own damage (up to the cast's limit above). A spell that misses does nothing. */
    public double magicDamageScale = 2;
    /** Spells must really touch the soldier: how far from its body still counts, in blocks, for a missile or beam, and for things that come out of the ground. */
    public double magicTouch = 0.05, magicGroundTouch = 0.25;
    /** A missile's flight in ticks, so that it can be seen: at least, at most, and blocks a tick in between. */
    public int spellFlightMin = 6, spellFlightMax = 9;
    public double spellFlightSpeed = 0.5;
    /** The first touch of a spell interrupts this many ticks. */
    public int spellStunTicks = 6;
    /** A blade that lands stops in the body this many ticks (0: it swings on): light, heavy, and against a guard. */
    public int hitHoldLight = 2, hitHoldHeavy = 4, hitHoldBlock = 2;
    /** Sparks of blows and spells against the other particles round the soldiers (particleScale). */
    public double hitSparkScale = 2;
    /** The caster raises its hand this many ticks before the spell leaves: time to dodge. */
    public int magicWindupTicks = 6;
    /** Dodging a spell: the chance, more per level of the books on the armor, more while "!dodge" is called, never above the last one; how many ticks a dodge lasts. */
    public double magicDodgeChance = 0.15, magicDodgePerLevel = 0.05, magicDodgeCalled = 0.35, magicDodgeMost = 0.9;
    public int magicDodgeTicks = 7;
    /** The small barrier of books on armor: spell damage it takes per level before it breaks, seconds without a spell until it is whole again, how hard it pushes (1 = like a hit) at level 10, and what pushing off a missile costs it. */
    public double wardPerLevel = 1.5, wardBackSeconds = 12, wardPush = 1, wardPushCost = 2;
    /** Magic Resistance (MagicGuard): what each level takes off a spell (level 10 always stops all of it), the chance per level to parry it, and the share of the spell that then hits its caster. */
    public double magicBlockPerLevel = 0.1, magicParryPerLevel = 0.03, magicParryReturn = 0.5;
    /** This many sticks make the Enchanted Stick (two Netherite ones); levels for each other enchanted thing worn or held. */
    public int enchantedStick = 64, enchantedGearMagic = 2;
    /** Free enchanted books in the middle, off since a book is a paid gift ("book" in clayarena-gifts.txt), a level per this many coins. */
    public int bookCoinsPerLevel = 100;
    /** Enchanted books in the middle: the chance at the start of a fight, and with each wave in Red vs Blue; this many lie there at most. */
    public double bookChance = 0, rvbBookChance = 0;
    public int booksOnFloor = 3;
    // ---- God Wand spells for the really big gifts ----
    public boolean godWand = true;
    /** Dollars a gift (or one combo of it) must be worth for spell level 1, 2, 3, and what a dollar is in coins: an estimate, US app price in 2026 (700 coins = $9.99). */
    public List<Double> godDollars = new ArrayList<>(List.of(10.0, 50.0, 100.0));
    public double godCoinsPerDollar = 70;
    /** Taps of the same gift this close together are one combo. */
    public double godComboSeconds = 8;
    /** Arena damage to every enemy a spell passes over, per level (a fresh soldier has 100). */
    public List<Double> godDamage = new ArrayList<>(List.of(80.0, 200.0, 500.0));
    /** Every spell is drawn at this share of its size in the mod, in both arenas. */
    public double godSize = 0.2;
    /** How much of the fight shows through Fuga and I am Atomic, 0 to 0.95; 0 = only for whoever stands inside the blast. */
    public double godSeeThrough = 0.6;
    /** How wide a spell digs, 1 = as in the mod; 0 = the caster's height against a player's; never wider than it looks. Who it hits goes by its looks (godSize) alone. */
    public double godSpellScale = 0;
    /** How often a spell bounces off the barrier before it is gone. */
    public int godBounces = 2;
    /** Spells tear up the Red vs Blue battlefield; it heals in the break. */
    public boolean godCraters = true;
    /** The shield bulges and ripples while it holds a spell in, with a bigger one around the arena in the TVs' wide shots. */
    public boolean godStrain = true;
    /** One of the TVs' wide shots of Fuga and I am Atomic is from outside the arena, so the bigger shield is seen around it. */
    public boolean godOutsideShot = true;
    /** The shield in front of the stands lights up where a spell or a thrown soldier hits it. */
    public boolean godShield = true;
    /**
     * What hits the shield leaves a stain on it: how hard, from which side and with what. Read again with /arena reload:
     * on or off, how large (1 = as drawn), how long one stays, how vague it is (0 = clear shapes, 1 = as drawn, 2 = hardly to be made out),
     * and how hard a hit has to be, 0 to 1.
     */
    public boolean shieldMarks = true;
    /** Ripples and marks are one surface and flow into each other; false = as in 0.13.77, one on top of the other. Counts from the next hit on. */
    public boolean shieldBlend = true;
    public double shieldMarkSize = 1, shieldMarkSeconds = 7, shieldMarkVague = 1, shieldMarkFrom = 0.15;
    /**
     * Cracks are one break that runs on from block to block: the block that is hit gets the base crack, those around it only the lines
     *. false = the game's own cracks, the same on every block, as before. Read again with /arena reload: how far they run
     * (1 = as drawn), how long they stay, how many there are at most, and whether the ground cracks around a God spell's holes too.
     */
    public boolean crackLines = true, crackSpells = true;
    public double crackSize = 1, crackSeconds = 20;
    public int crackMost = 40;
    /** A blow's power goes into the terrain too: from this much it cracks, above that it shatters; so many blocks a second at most (huge blows always may). */
    public boolean powerTerrain = true;
    public double powerCracksFrom = 100, powerBlocksPerSecond = 12;
    /** The spells scrolls can hold: the ones that hurt and land on soldiers this small (tested; nothing that teleports, summons or pulls them around). */
    public List<String> magicSpells = new ArrayList<>(List.of("acupuncture", "blood_slash", "wither_skull", "devour",
            "eldritch_blast", "sculk_tentacles", "magic_arrow", "magic_missile", "arrow_volley", "chain_creeper", "lob_creeper",
            "fang_strike", "fang_swirl", "firecracker", "firebolt", "flaming_strike",
            "raise_hell", "scorch", "divine_smite", "guiding_bolt", "sunbeam",
            "icicle", "ray_of_frost", "chain_lightning", "lightning_bolt", "lightning_lance", "shockwave",
            "thunderstorm", "earthquake", "poison_arrow", "poison_splash", "firefly_swarm"));

    /** Damage a full netherite set takes off (iron ~43%, leather ~19%). */
    public double armorMaxCut = 0.65;
    /** Every this many coins of 1-4 coin gifts (not roses) is an armor piece; 0 = off. */
    public int smallGiftArmorCoins = 5;
    /** Power per tap: a soldier's first gift coin adds this many x... */
    public double boostFirstCoin = 1;
    /** ...and every coin after it this much. All gifts stack until the soldier dies. */
    public double boostPerCoin = 0.01;
    /** The most x a stack can reach, 0 = no cap (no caps on anything). A new name, so a saved boostCap of 1000 no longer counts. */
    public double boostMost = 0;
    /** Gifts with their own attack, by name (first match wins), on top of their tier. */
    public List<GiftPower> giftPowers = defaultGiftPowers();

    public static final class GiftPower {
        /** The gift's name contains this. */
        public String word;
        public String name;
        /** smite | burn | rocket | punch | slip | barrage */
        public String kind;
        /** Damage per gift (a fresh soldier has 100 health). */
        public double damage;
        public double seconds;

        public GiftPower() {}

        public GiftPower(String word, String name, String kind, double damage, double seconds) {
            this.word = word;
            this.name = name;
            this.kind = kind;
            this.damage = damage;
            this.seconds = seconds;
        }
    }

    static List<GiftPower> defaultGiftPowers() {
        return new ArrayList<>(List.of(
                new GiftPower("lightning", "LIGHTNING", "smite", 3, 0),
                new GiftPower("flame heart", "FLAMES", "burn", 4, 3),
                new GiftPower("rocket", "a ROCKET", "rocket", 6, 0),
                new GiftPower("wave firework", "a ROCKET", "rocket", 6, 0),
                new GiftPower("banana", "a BANANA PEEL", "slip", 5, 1.2),
                new GiftPower("gold boxing", "a GOLDEN PUNCH", "punch", 9, 0),
                new GiftPower("mushroom", "POISON", "burn", 12, 5),
                new GiftPower("traffic cone", "a TRAFFIC CONE", "slip", 10, 1.0),
                new GiftPower("energy", "an ENERGY BLAST", "smite", 12, 0),
                new GiftPower("power chip", "a POWER SURGE", "smite", 20, 0),
                new GiftPower("wooden rod", "a BEATING", "punch", 20, 0),
                new GiftPower("bell", "a BELL TO THE HEAD", "slip", 30, 2.0),
                new GiftPower("boxing gloves", "a KNOCKOUT PUNCH", "punch", 35, 0),
                new GiftPower("corgi", "a CORGI ATTACK", "barrage", 35, 2.5),
                new GiftPower("gem gun", "the GEM GUN", "barrage", 45, 3),
                new GiftPower("money gun", "the MONEY GUN", "barrage", 45, 3),
                new GiftPower("fireworks", "a FIREWORK BARRAGE", "barrage", 50, 3),
                new GiftPower("dragon", "DRAGON FIRE", "burn", 80, 6),
                new GiftPower("phoenix", "PHOENIX FIRE", "burn", 80, 6)));
    }

    public GiftPower powerFor(String gift) {
        String g = gift.toLowerCase(java.util.Locale.ROOT);
        for (GiftPower p : giftPowers) if (p.word != null && !p.word.isBlank() && g.contains(p.word.toLowerCase(java.util.Locale.ROOT))) return p;
        return null;
    }

    // ---- Red vs Blue: everybody fights in two teams, all the time, in the big stadium ----
    /** Middle of the stadium's field (null: 400 blocks east of the arena), and which version of it stands there (0: not built). */
    public int[] rvbCenter;
    public int rvbArenaBuilt;
    /** A round's length; it is also over at this many knockouts (0: only the clock). */
    public int rvbRoundSeconds = 300, rvbScoreToWin = 0;
    /** The break between matches, everybody in the stands; and how often a wave of those who wait runs in (matches of 5 minutes, waves every 30 seconds; 12-26: every 90). */
    public double rvbBreakSeconds = 90, rvbWaveSeconds = 90;
    /** After a match the winners stay and collect what lies on the field until this long before the next one. */
    public double rvbLeaveSeconds = 15;
    /** The fallen drop all they have, as many things as lie on the field at most, and how far "!grab" looks (blocks). */
    public boolean rvbDrops = true;
    public int rvbMaxItems = 300;
    public double rvbGrabBlocks = 18, rvbGrabSeconds = 60;
    /** Red vs Blue: how much of a name is left far from where the streamer looks, and seen from above the ring. Whoever is looked at keeps all of it. */
    public double nameFadeFar = 0.2, nameFadeAbove = 0.1;
    /** That faint from this many blocks away, or this many degrees beside the middle of the view. */
    public double nameFadeBlocks = 24, nameFadeDegrees = 30;
    /** How much they want what lies on the ground while a battle goes on: lower = they run further for it (0.18: about 9 blocks for a stick). */
    public double rvbLootDesire = 0.18;
    /**
     * Up to rvbRealSoldiers viewers everybody has a real soldier. With more, whoever fights and rvbRealSeats of those in the stands
     * have one, and the others are figures without an entity in the stands (50 against 50 on the field, everybody
     * else sits). Above 0, up to rvbSquadSoldiers of them also fight, in squads of rvbSquadSize, and a full squad knocks somebody
     * out about every rvbSquadKnockoutSeconds (off: the streamer wants the stands).
     */
    public int rvbRealSoldiers = 200, rvbRealSeats = 20, rvbSquadSoldiers = 0, rvbSquadSize = 18;
    public double rvbSquadKnockoutSeconds = 5;
    /** Figures are drawn as finely as real soldiers up to this far away and this many at a time (whoever speaks always is), the others simpler. */
    public double rvbFigureNear = 14;
    public int rvbFiguresNear = 60;
    /** This many of each team fight at once (50, up to 100); anyone over it watches from the stands until there is room. */
    public int rvbTeamSize = 50;
    /** The game draws at least this many chunks far in the Red vs Blue stadium and at the old arena, whatever the video settings say; 0 = as set there. Never above 8: from 9 on no soldier is drawn at all and the TVs have no signal (seen with the whole mod pack, 12-25). */
    public int rvbViewChunks = 8, viewChunks = 5;
    /** The TVs' pictures reach as far as the game draws, not only the 64 blocks set in Vista (/stadium far on|off). */
    public boolean stadiumFar = true;
    /** The TVs' pictures cost less (see TvSaver); tvSaverOff names the parts that are off, for comparing (no clouds gained nothing, measured 12-30, so they stay in): view, clouds, sort, words, share, sky. */
    public boolean tvSaver = true;
    public String tvSaverOff = "clouds";
    /** The buttons were moved into the room under the arena, and the stadium got its copy of that room: once each, 0 = still to do. */
    public int controlRoom = 0, rvbControlRoom = 0;
    /** The banners that were hung in the stadium once; one that is taken down there stays down. */
    public List<String> rvbBannersHung = new ArrayList<>();
    /** How far they run a tick, in blocks. (They are as big as in the other modes: fighterScale.) */
    public double rvbRunSpeed = 0.12;
    /** A Galaxy blows open its sender's gate only, or both. */
    public boolean rvbGalaxyBothGates = false;
    /** Blocks that look red or blue. A soldier with a random block never wears the other side's colour; one picked in Discord stays. */
    public List<String> rvbRedBlocks = new ArrayList<>(List.of("red_concrete", "red_concrete_powder", "red_glazed_terracotta", "red_mushroom_block", "red_nether_bricks", "red_terracotta",
            "red_wool", "redstone_block", "nether_gold_ore", "nether_quartz_ore")),
            rvbBlueBlocks = new ArrayList<>(List.of("blue_concrete", "blue_concrete_powder", "blue_glazed_terracotta", "blue_ice", "blue_wool", "ice", "packed_ice", "lapis_block",
            "light_blue_concrete", "light_blue_concrete_powder", "light_blue_glazed_terracotta", "light_blue_wool"));
    /** false: the other way round, nobody wears their own side's colour. */
    public boolean rvbOwnColorBlocks = true;
    /** "!follow" lasts this long; and how long before a viewer's next command counts. */
    public double rvbFollowSeconds = 15, rvbOrderSeconds = 4;
    /** How long a "!dance" goes on, if nobody hits the dancer and no wave runs in. */
    public double rvbDanceSeconds = 8;
    /** Health bars only for the soldier the streamer looks at and those within this many blocks of it; how far away, and how near the middle of the view. */
    public double rvbFocusRadius = 1.4, rvbFocusDistance = 12, rvbFocusDegrees = 8;
    /** How long an @mention keeps two soldiers after each other (or together, on the same side). */
    public double rvbMentionSeconds = 25;
    /** At most one full-screen impact frame every so many seconds in a battle. */
    public int rvbImpactEverySeconds = 20;

    /** The gifts that change the battlefield's biome: a name with one of these words in it, or this many coins or more for one (0 = only by name). */
    public List<String> rvbBiomeWords = new ArrayList<>(List.of("universe"));
    public int rvbBiomeCoins = 34999;
    /** The biomes, in the order they come (after the last one: the first again), and how long a change takes to cross the field. */
    public List<String> rvbBiomes = new ArrayList<>(List.of("plains", "desert", "snow", "cherry", "badlands", "warped"));
    public double rvbBiomeSeconds = 6;
    /** How hard everybody around the sender is thrown back (0 = not at all; a Galaxy's blast is 1). */
    public double rvbBiomeFling = 0.8;

    // ---- Extraction: in and out of the giant arena. The numbers and rules are first proposals: change them here. ----
    /**
     * The bigger versus arena: is it the one in use, where is its middle (null: 400 blocks north of the old one), how
     * many rows its quarters are pulled apart (4: 25 blocks across instead of 17; counts when it is built), and what stands there (0: nothing).
     */
    /** The new versus arena is built and used by itself once; after that /arena versus new and old decide. */
    public boolean versusFirst = true;
    public boolean versusNew;
    public int[] versusCenter;
    public int versusGrow = 4, versusBuilt;
    /** The four low tripods of the new versus arena stand in the corners of its wall (done once, false: do it again). */
    public boolean versusTripods;

    /** The versus arena in use: is it the new one, its middle, its radius. (center and radius stay the old arena's, where the barrels are.) */
    boolean ringNew() { return versusNew && versusBuilt > 0 && versusCenter != null && versusCenter.length == 3; }
    public int[] ring() { return ringNew() ? versusCenter : center; }
    public int ringRadius() { return radius + (ringNew() ? versusBuilt : 0); }

    /**
     * May the versus arena's floor break open? the streamer: no, at most the big drawn crack, so the final blow can be seen. No craters,
     * no pieces flying up, from blows, spells or Epic Fight. true = as before. Read again with /arena reload. The big fields are not touched.
     */
    public boolean versusFloorBreaks;

    /** This place is in the versus arena, and its floor stays whole. */
    public boolean wholeFloor(double x, double y, double z) {
        int[] c = ring();
        return !versusFloorBreaks && c != null && Math.abs(y - c[1]) < 12 && Math.hypot(x - c[0] - 0.5, z - c[2] - 0.5) < ringRadius() + 6;
    }

    /** Middle of its field (null: 800 blocks east of the arena), and which version of the arena stands there (0: not built). */
    public int[] extractionCenter;
    public int extractionArenaBuilt;
    /** This many are on the field at once; more wait in line. And this many are seen sitting in the stands. */
    public int extractionFighters = 100, extractionSeated = 150;
    /** A knockout costs only what was found on that run. true: everything, as in Red vs Blue. */
    public boolean extractionDropAll = false;
    /** The power from likes is gone after a knockout, as in every mode. true: it stays. */
    public boolean extractionKeepPower = false;
    /** A supply drop (nobody has to send a gift for it) every so many seconds (0 = never), with so many things and one more for every five soldiers inside, unless this many things of the mode lie there already. */
    public double extractionDropSeconds = 15;
    public int extractionDropItems = 3, extractionDropMost = 60;
    /** What falls, as shares of 1: weapons, armor and shields up to iron, extra health, multipliers for the taps, enchanted books. The rest is sticks. */
    public double extractionDropWeapons = 0.22, extractionDropArmor = 0.25, extractionDropShields = 0.08, extractionDropHealth = 0.18, extractionDropPower = 0.12, extractionDropBooks = 0.03;
    /** The stadium cameras swing over to a drop at most every so many seconds (0 = never). */
    public double extractionDropFilmSeconds = 25;
    /** Hit on the way to the extraction gate, a soldier fights back for this long before it runs on (seconds). */
    public double extractionFightBack = 2;
    /** The holes in the battlefield close every so many seconds. */
    public int extractionHealSeconds = 180;
    /** This share of the drops falls beside one of the flags (0 = none of it, 1 = all). */
    public double extractionFlagLoot = 0.6;

    // ---- Flags: a banner with a name on a battlefield; its name in chat sends a soldier there. ----
    public boolean flags = true;
    /** At a flag soldiers fight and pick things up this many blocks around it; and how fast they get there (1 = the usual run). */
    public double flagZone = 7, flagWalkSpeed = 0.75, flagRunSpeed = 1.3;
    /** Hit on the way, a soldier fights back for this long, then it walks on for at least this long (seconds). */
    public double flagFightBack = 2, flagMarch = 1.5;
    /** The name over a flag (half as big again in the giant arena). */
    public double flagNameSize = 5.5;

    /** Its control room was made, and the banners that were hung there once. */
    public int extractionControlRoom = 0;
    public List<String> extractionBannersHung = new ArrayList<>();

    // ---- The like tracker: a TV touching pink concrete. ----
    /** The record to beat in likes, and if that number is only known rounded (the screen then says "1.3 BILLION", without the digits). No like record is officially confirmed: 1.3 billion is what NNN Nurdaylet's own team says (August 2026). */
    public long likeGoal = 1_300_000_000L;
    public boolean likeGoalAbout = true;
    /** All LIVEs since likeGoalFrom (year-month-day, from midnight on this PC's clock) added up; off: only the LIVE that is on. */
    public boolean likeGoalWholeMarathon = true;
    public String likeGoalFrom = "2027-01-01";

    // ---- The drop party: every 500,000 likes, okay things but a lot of them. The other numbers are first proposals. ----
    /** One by itself every so many likes of the LIVE, by TikTok's own total (0: never by itself). */
    public long dropPartyEvery = 500_000;
    /** The likes left over at the end of a LIVE count for the next one's first party. Off: every LIVE starts at 0, like TikTok's own total. */
    public boolean dropPartyCarryOver = false;
    /** Things by command or button; by likes: this many for every hour the likes took, at least and at most this many. Most also limits the others (frame rate). */
    public int dropPartyItems = 100;
    public double dropPartyItemsPerHour = 25;
    public int dropPartyFewestItems = 40, dropPartyMostItems = 200;
    /** The countdown in the arena, how long it lasts, and the part of that in which things fall: a wave every so many seconds. */
    public int dropPartyCountdown = 60, dropPartySeconds = 180;
    public double dropPartyFallShare = 0.6, dropPartyWaveSeconds = 6;
    /** How far around a point of interest things land (blocks). */
    public double dropPartySpread = 5;
    /** Shares of armor, shields and books, the rest are 2 to so many sticks in one; the best tier of armor and shields (the two below it come too). */
    public double dropPartyArmor = 0.4, dropPartyShields = 0.12, dropPartyBooks = 0.08;
    public int dropPartyMostSticks = 5;
    public String dropPartyTopTier = "iron";
    /** Afterwards the mode that was on before comes back. */
    public boolean dropPartyGoBack = true;
    /** Closed in the middle of one: the rest of it still comes if the game is back within this time. */
    public int dropPartyResumeMinutes = 60;


    /** Tiers by the gift's diamond value (one gift), checked from the top. */
    public List<Tier> tiers = defaultTiers();

    public static final class Tier {
        public int minDiamonds;
        public String name;
        /** Shown on screen when the tier fires. */
        public String shout;
        public List<Effect> effects = new ArrayList<>();

        public Tier() {}

        public Tier(int min, String name, String shout, Effect... fx) {
            this.minDiamonds = min;
            this.name = name;
            this.shout = shout;
            this.effects = new ArrayList<>(List.of(fx));
        }
    }

    /**
     * type: strength | heal | max_health | damage_buff | guard_buff | unblockable | smite | giant | fireworks |
     *       lightning | slowmo | title | smite_all | burn | rocket | punch | slip | barrage
     * amount: strength / health / damage / multiplier / extra block chance / attack count / scale / rocket count
     * seconds: how long a buff lasts
     */
    public static final class Effect {
        public String type;
        public double amount;
        public double seconds;

        public Effect() {}

        public Effect(String type, double amount, double seconds) {
            this.type = type;
            this.amount = amount;
            this.seconds = seconds;
        }
    }

    private static Effect fx(String type, double amount) { return new Effect(type, amount, 0); }

    private static Effect fx(String type, double amount, double seconds) { return new Effect(type, amount, seconds); }

    static List<Tier> defaultTiers() {
        List<Tier> t = new ArrayList<>();
        t.add(new Tier(1, "Spark", "", fx("strength", 6)));
        // armor from the cheap gifts too: 5 coins = an armor piece, 10 coins = a weapon OR an armor piece
        t.add(new Tier(5, "Tough Skin", "gets a piece of ARMOR!", fx("strength", 10), fx("armor_up", 1)));
        t.add(new Tier(10, "Fired Up", "gets a BETTER WEAPON or ARMOR!", fx("strength", 20), fx("weapon_up", 1), fx("armor_up", 1)));
        t.add(new Tier(20, "Zap", "gears up and ZAPS their foe!", fx("strength", 25), fx("weapon_up", 1), fx("armor_up", 1), fx("smite", 6)));
        t.add(new Tier(50, "Iron Guard", "gears up with ARMOR and a SHIELD!", fx("armor_up", 2), fx("shield", 1), fx("guard_buff", 0.35, 20), fx("heal", 10)));
        t.add(new Tier(99, "Storm Caller", "calls a STORM!", fx("strength", 40), fx("armor_up", 2), fx("shield", 1), fx("guard_buff", 0.35, 20), fx("smite", 15), fx("lightning", 1), fx("fireworks", 1)));
        t.add(new Tier(199, "Berserker", "goes BERSERK!", fx("weapon_up", 1), fx("armor_up", 2), fx("unblockable", 1), fx("damage_buff", 1.5, 20), fx("smite", 20), fx("fireworks", 3)));
        t.add(new Tier(500, "Meteor", "drops a METEOR!", fx("weapon_up", 2), fx("armor_up", 2), fx("unblockable", 1), fx("damage_buff", 1.5, 25), fx("rocket", 35), fx("fireworks", 5)));
        t.add(new Tier(1000, "Thunder Strike", "calls down THUNDER!", fx("weapon_up", 2), fx("armor_up", 2), fx("shield", 1), fx("lightning", 3), fx("smite", 50), fx("heal", 25), fx("fireworks", 8),
                fx("title", 1)));
        t.add(new Tier(5000, "God of the Arena", "BECOMES A GOD OF THE ARENA!!!", fx("weapon_up", 99), fx("armor_up", 99), fx("shield", 1), fx("title", 1), fx("slowmo", 1), fx("lightning", 3),
                fx("giant", 1.8, 30), fx("heal", 999), fx("smite_all", 90), fx("unblockable", 2),
                fx("damage_buff", 2.0, 30), fx("fireworks", 30)));
        t.add(new Tier(20000, "WIPEOUT", "WIPES OUT THE OTHER SIDE!!!", fx("weapon_up", 99), fx("armor_up", 99), fx("shield", 1), fx("title", 1), fx("slowmo", 1), fx("lightning", 5),
                fx("giant", 2.0, 60), fx("heal", 999), fx("smite_all", 500), fx("unblockable", 3),
                fx("damage_buff", 2.5, 60), fx("fireworks", 60)));
        return t;
    }

    /** On a server: the Minecraft name of whoever films the stream ("/arena camera me"). In a world of one's own it is always its owner. */
    public String cameraPlayer = "";

    public Tier tierFor(int diamonds) {
        Tier best = null;
        for (Tier t : tiers) if (diamonds >= t.minDiamonds && (best == null || t.minDiamonds > best.minDiamonds)) best = t;
        return best;
    }
}
