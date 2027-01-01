package com.clayarena;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.PathfinderMob;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.event.entity.EntityAttributeModificationEvent;
import yesman.epicfight.api.animation.LivingMotions;
import yesman.epicfight.api.asset.AssetAccessor;
import yesman.epicfight.api.animation.AnimationManager.AnimationAccessor;
import yesman.epicfight.api.animation.Animator;
import yesman.epicfight.api.animation.Joint;
import yesman.epicfight.api.animation.property.AnimationProperty.AttackAnimationProperty;
import yesman.epicfight.api.animation.property.AnimationProperty.StaticAnimationProperty;
import yesman.epicfight.api.animation.types.StaticAnimation;
import yesman.epicfight.api.animation.types.ActionAnimation;
import yesman.epicfight.api.animation.types.AttackAnimation;
import yesman.epicfight.api.collider.Collider;
import yesman.epicfight.api.event.EpicFightEventHooks;
import yesman.epicfight.api.ex_cap.data.Moveset;
import yesman.epicfight.api.animation.JointTransform;
import yesman.epicfight.api.utils.math.OpenMatrix4f;
import yesman.epicfight.api.utils.math.Vec3f;
import yesman.epicfight.gameasset.Animations;
import yesman.epicfight.gameasset.Armatures;
import yesman.epicfight.model.armature.HumanoidArmature;
import yesman.epicfight.registry.entries.EpicFightAttributes;
import yesman.epicfight.world.capabilities.EpicFightCapabilities;
import yesman.epicfight.world.capabilities.entitypatch.Factions;
import yesman.epicfight.world.capabilities.entitypatch.HumanoidMobPatch;
import yesman.epicfight.world.capabilities.item.CapabilityItem;
import yesman.epicfight.world.capabilities.item.WeaponCapability;

import java.util.ArrayList;
import java.util.List;

/** Only loaded when Epic Fight is there (see {@link EpicFight}). Written against its public API; none of its code is copied. */
public final class EpicFightImpl {
    private static final float TICK = 0.05f;

    /** Client: soldiers the arena poses itself right now. */
    public static java.util.function.Predicate<Mob> ownLook = m -> false;

    /** Client: how far a soldier's guard is up (0..1) and which side it covers: 0 its left, 1 its right, 2 above. */
    public static java.util.function.BiFunction<Mob, Float, Float> guardUp = (m, pt) -> 0f;
    /** Client: close enough to the camera for Epic Fight's drawing, or few enough of them. */
    public static java.util.function.Predicate<Mob> near = m -> true;
    public static java.util.function.ToIntFunction<Mob> guardSide = m -> 0;

    private EpicFightImpl() {}

    public static EntityType<?> type() { return BuiltInRegistries.ENTITY_TYPE.get(Soldiers.SOLDIER_ID); }

    /** Our own upright jog and run (Epic Fight's own, bent 30 degrees and low in the knees, looked weird). _HOLD: both hands at the grip. Made by jog.py. */
    private static yesman.epicfight.api.animation.AnimationManager.AnimationAccessor<yesman.epicfight.api.animation.types.MovementAnimation> JOG, SPRINT, JOG_HOLD, SPRINT_HOLD;

    private static yesman.epicfight.api.animation.AnimationManager.AnimationAccessor<yesman.epicfight.api.animation.types.MovementAnimation> gait(yesman.epicfight.api.animation.AnimationManager.AnimationBuilder b, String name) {
        return b.nextAccessor("biped/" + name, a -> new yesman.epicfight.api.animation.types.MovementAnimation(true, a, Armatures.BIPED));
    }

    @SuppressWarnings("unchecked")
    static void init(IEventBus modBus) {
        modBus.addListener((yesman.epicfight.api.animation.AnimationManager.AnimationRegistryEvent e) -> e.newBuilder(ClayArena.MODID, b -> {
            JOG = gait(b, "jog");
            SPRINT = gait(b, "run");
            JOG_HOLD = gait(b, "jog_hold");
            SPRINT_HOLD = gait(b, "run_hold");
        }));
        modBus.addListener((EntityAttributeModificationEvent e) -> {
            var t = (EntityType<? extends net.minecraft.world.entity.LivingEntity>) type();
            for (var a : List.of(EpicFightAttributes.WEIGHT, EpicFightAttributes.ARMOR_NEGATION, EpicFightAttributes.IMPACT, EpicFightAttributes.MAX_STRIKES,
                    EpicFightAttributes.STUN_ARMOR, EpicFightAttributes.OFFHAND_ATTACK_SPEED, EpicFightAttributes.OFFHAND_MAX_STRIKES,
                    EpicFightAttributes.OFFHAND_ARMOR_NEGATION, EpicFightAttributes.OFFHAND_IMPACT)) if (!e.has(t, a)) e.add(t, a);
        });
        // The streamer's own hands, camera and screen stay plain Minecraft: Epic Fight is only for the soldiers
        net.neoforged.neoforge.common.NeoForge.EVENT_BUS.addListener((net.neoforged.neoforge.event.server.ServerStartedEvent e) -> {
            var level = e.getServer().overworld();
            yesman.epicfight.world.gamerule.EpicFightGameRules.CAN_SWITCH_PLAYER_MODE.setRuleValue(level, false);
            yesman.epicfight.world.gamerule.EpicFightGameRules.DISABLE_ENTITY_UI.setRuleValue(level, true);
            yesman.epicfight.world.gamerule.EpicFightGameRules.HAS_FALL_ANIMATION.setRuleValue(level, false);
            yesman.epicfight.world.gamerule.EpicFightGameRules.GLOBAL_STUN.setRuleValue(level, false);
            yesman.epicfight.world.gamerule.EpicFightGameRules.WEIGHT_PENALTY.setRuleValue(level, 0);
        });
        net.neoforged.neoforge.common.NeoForge.EVENT_BUS.addListener((net.neoforged.neoforge.event.tick.PlayerTickEvent.Post e) -> {
            if (e.getEntity().level().isClientSide || e.getEntity().tickCount % 20 != 1) return;
            var pp = EpicFightCapabilities.getEntityPatch(e.getEntity(), yesman.epicfight.world.capabilities.entitypatch.player.ServerPlayerPatch.class);
            if (pp != null && !pp.isVanillaMode()) pp.toVanillaMode(true);
        });
        // a dodge leaves a stand-in behind that waits for blows: not for soldiers, the arena looks at the body itself
        net.neoforged.neoforge.common.NeoForge.EVENT_BUS.addListener((net.neoforged.neoforge.event.entity.EntityJoinLevelEvent e) -> {
            if (e.getEntity() instanceof yesman.epicfight.world.entity.DodgeLocationIndicator d
                    && !d.level().getEntities(d, new net.minecraft.world.phys.AABB(d.position(), d.position()).inflate(0.01), x -> x.getType() == type()).isEmpty()) e.setCanceled(true);
        });
        EpicFightEventHooks.Registry.ENTITY_PATCH.registerEvent(e -> {
            Armatures.registerEntityTypeArmature(type(), Armatures.BIPED);
            e.registerEntityPatchUnsafe((EntityType<PathfinderMob>) type(), SoldierPatch::new);
        });
    }

    /** A soldier as Epic Fight sees it: it plays the animations, everything else stays with the arena. */
    public static final class SoldierPatch extends HumanoidMobPatch<PathfinderMob> {
        public SoldierPatch(PathfinderMob m) { super(m, Factions.NEUTRAL); }

        @Override protected void initAI() {}
        @Override public void setAIAsInfantry(boolean ranged) {}
        @Override public void setAIAsMounted(Entity on) {}
        /** Client: where it went, how fast (blocks a tick) and which way its legs point, against the way it faces. */
        private Vec3 was, went = Vec3.ZERO;
        private int measured = -1;
        private float going, legs, pace = 1;
        private boolean back, runs, sprints;

        /** The legs go exactly as fast as the body does, and the way it goes (no sliding). */
        @Override public void updateMotion(boolean considerInaction) {
            boolean fresh = measured != original.tickCount; // Epic Fight asks again when a move ends: that is no standing still
            if (fresh) {
                measured = original.tickCount;
                Vec3 now = original.position();
                went = was == null ? Vec3.ZERO : now.subtract(was).multiply(1, 0, 1);
                was = now;
            }
            Vec3 d = went;
            float v = (float) d.length();
            if (v > 0.5f) v = 0; // put somewhere else, not walked
            if (fresh) going += (v - going) * 0.6f;
            double full = going * 20 / Math.max(0.05f, original.getScale()); // as if it were full size, a second
            original.walkAnimation.setSpeed(full < 0.25 ? 0 : Math.max(0.1f, original.walkAnimation.speed())); // how fast: LivingLerpMixin, for those drawn the plain way
            commonAggressiveMobUpdateMotion(considerInaction);
            runs = full > (runs ? 1.9 : 2.4); // not to and fro at the edge
            sprints = full > (sprints ? 4.6 : 5.4);
            // motions no weapon has a move of its own for, or a heavy one would walk three times too fast instead of running
            if ((currentLivingMotion == LivingMotions.WALK || currentLivingMotion == LivingMotions.CHASE) && runs) currentLivingMotion = currentCompositeMotion = bothHands()
                    ? sprints ? LivingMotions.CELEBRATE : LivingMotions.SPELLCAST : sprints ? LivingMotions.CONFRONT : LivingMotions.ANGRY;
            if (!original.level().isClientSide) return;
            var layer = getClientAnimator().baseLayer.animationPlayer;
            if (layer.getRealAnimation().get() instanceof yesman.epicfight.api.animation.types.MovementAnimation m) pace = (float) Math.min(3, full / stride(this, m)); // the entrance is a sprint no legs could keep up with
            float way = v < 1e-4 ? legs : Mth.wrapDegrees((float) Math.toDegrees(Math.atan2(-d.x, d.z)) - original.yBodyRot) - (back ? 180 : 0);
            way = Mth.wrapDegrees(way);
            if (Math.abs(way) > 105) { // the other way round is shorter: the same steps backwards
                back = !back;
                way = Mth.wrapDegrees(way + 180);
            }
            legs += Mth.wrapDegrees(way - legs) * 0.5f;
            layer.setReversed(back);
        }
        /** One weapon held with both hands (not one in each). */
        private boolean bothHands() {
            var cap = getHoldingItemCapability(InteractionHand.MAIN_HAND);
            if (cap == null || cap.isEmpty() || cap.getStyle(this) != CapabilityItem.Styles.TWO_HAND) return false;
            return cap.getWeaponCategory() instanceof CapabilityItem.WeaponCategories c && switch (c) {
                case GREATSWORD, LONGSWORD, TACHI, SPEAR, UCHIGATANA -> true;
                default -> false;
            };
        }
        /** The arena moves the soldiers. */
        @Override public boolean shouldMoveOnCurrentSide(ActionAnimation a) { return false; }
        /** The arena decides what a touch does: nothing is hurt by Epic Fight itself. */
        @Override public boolean isTargetInvulnerable(Entity target) { return true; }
        /** The same swing speed as for a player holding it (a soldier's own attack speed attribute is far lower). */
        @Override public float getAttackSpeed(InteractionHand hand) { return speed(original.getItemInHand(hand)); }

        /** Only fighters: the stands (no AI) are neither ticked nor drawn by Epic Fight. */
        boolean fights() { return !original.isNoAi() && ClayArena.config().epicFight; }
        @Override public void preTick() { if (fights()) { quickSteps(); super.preTick(); stay(); } }

        /** The swing whose blade has landed, when in it, and for how many more ticks it stays there. */
        private Object heldIn;
        private float heldAt;
        private int heldFor;

        void hold(float at, int ticks) {
            var pl = getAnimator().getPlayerFor(null);
            heldIn = pl.isEmpty() ? null : pl.getRealAnimation();
            heldAt = at;
            heldFor = heldIn == null ? 0 : ticks;
            if (heldFor > 0 && !pl.getAnimation().get().isLinkAnimation() && pl.getElapsedTime() > at) pl.setElapsedTime(Math.min(pl.getPrevElapsedTime(), at), at);
        }

        private void stay() {
            if (heldFor <= 0) return;
            var pl = getAnimator().getPlayerFor(null);
            if (pl.isEmpty() || !pl.getRealAnimation().equals(heldIn)) { // it does something else by now
                heldFor = 0;
                return;
            }
            if (pl.getAnimation().get().isLinkAnimation() || pl.getElapsedTime() < heldAt) return; // the picture is a moment behind: not there yet
            pl.setElapsedTime(Math.min(pl.getPrevElapsedTime(), heldAt), heldAt);
            heldFor--;
        }

        /** Client: until when the hand is up for a spell. */
        private int castFrom = -99, castTo = -99;

        void casts(int ticks) {
            castFrom = original.tickCount;
            castTo = castFrom + ticks;
        }

        private void casting(yesman.epicfight.api.animation.Pose pose, float pt) {
            float age = original.tickCount + pt - castFrom, left = castTo - original.tickCount - pt;
            if (age < 0 || left <= 0) return;
            float f = Math.min(1, age / 4) * Math.min(1, left / 5);
            turn(pose, "Arm_L", -85 * f, Vec3f.X_AXIS); // the free hand points at the foe
            turn(pose, "Chest", 12 * f, Vec3f.Y_AXIS);
        }
        /** A dance, a bite of bread and a broken body are drawn the arena's own way. */
        @Override public boolean overrideRender() { return fights() && !ownLook.test(original) && (!original.level().isClientSide || near.test(original)); }

        /** A dodge must not blow the soldier's box up to a player's. */
        @Override public void resetSize(net.minecraft.world.entity.EntityDimensions size) {}

        /** The guard covers a side: the same pose, turned or raised, on the server too (what is drawn is what gets hit). */
        @Override public void poseTick(yesman.epicfight.api.animation.types.DynamicAnimation a, yesman.epicfight.api.animation.Pose pose, float time, float pt) {
            super.poseTick(a, pose, time, pt);
            if (original.level().isClientSide && a.getRealAnimation().get() instanceof yesman.epicfight.api.animation.types.MovementAnimation && Math.abs(legs) > 1) {
                turn(pose, "Root", -legs, Vec3f.Y_AXIS); // the legs walk the way it goes, the chest stays on the foe
                turn(pose, "Torso", legs, Vec3f.Y_AXIS);
            }
            float f;
            int side;
            if (original.level().isClientSide) {
                f = guardUp.apply(original, pt);
                side = guardSide.applyAsInt(original);
            } else {
                Object[] up = GUARDS.get(original);
                f = up == null ? 0 : 1;
                side = up == null ? 0 : (int) up[1];
            }
            if (f <= 0) return;
            if (side < 2) turn(pose, "Chest", (side == 0 ? 38 : -38) * f, Vec3f.Y_AXIS);
            else for (String arm : new String[]{"Arm_R", "Arm_L"}) turn(pose, arm, -48 * f, Vec3f.X_AXIS);
        }

        /** Turns a joint about an axis of the whole body. */
        /** The part that was hit gives way, the way the blow went: a head snaps, a body bends, an arm is thrown aside, a leg is knocked back. */
        private void flinch(yesman.epicfight.api.animation.Pose pose, float pt) {
            Flinch x = FLINCHES.get(original);
            if (x == null) return;
            float age = original.tickCount + pt - x.from;
            if (age < 0 || age >= x.ticks) return;
            float f = Math.min(1, age / 1.5f) * Math.min(1, (x.ticks - age) / (x.ticks * 0.6f)) * x.strength;
            float yaw = original.yBodyRot * Mth.DEG_TO_RAD, px = Mth.cos(x.way), pz = Mth.sin(x.way);
            float ahead = -px * Mth.sin(yaw) + pz * Mth.cos(yaw), aside = -px * Mth.cos(yaw) - pz * Mth.sin(yaw); // to its front, to its right
            switch (x.part) {
                case HEAD -> { push(pose, "Head", 42 * f, ahead, aside); push(pose, "Chest", 14 * f, ahead, aside); turn(pose, "Head", 25 * f * aside, Vec3f.Y_AXIS); }
                case TORSO -> { push(pose, "Torso", 12 * f, ahead, aside); push(pose, "Chest", 20 * f, ahead, aside); }
                case LEFT_ARM, RIGHT_ARM -> {
                    push(pose, x.part == Duel.Part.LEFT_ARM ? "Arm_L" : "Arm_R", 55 * f, ahead, aside);
                    turn(pose, "Chest", (x.part == Duel.Part.LEFT_ARM ? 14 : -14) * f, Vec3f.Y_AXIS);
                }
                case LEFT_LEG, RIGHT_LEG -> { push(pose, x.part == Duel.Part.LEFT_LEG ? "Thigh_L" : "Thigh_R", 32 * f, ahead, aside); push(pose, "Chest", -12 * f, ahead, aside); }
            }
        }

        /** Swings a limb's far end the way the blow went, wherever the limb is just now (Epic Fight's model looks along +z, its right side is at -x). */
        private void push(yesman.epicfight.api.animation.Pose pose, String joint, float degrees, float ahead, float aside) {
            Vec3f along = new Vec3f(0, 1, 0);
            String end = switch (joint) { case "Arm_L" -> "Hand_L"; case "Arm_R" -> "Hand_R"; case "Thigh_L" -> "Leg_L"; case "Thigh_R" -> "Leg_R"; default -> null; };
            if (end != null) {
                Vec3f a = getArmature().getBoundTransformFor(pose, getArmature().searchJointByName(joint)).toTranslationVector(), b = getArmature().getBoundTransformFor(pose, getArmature().searchJointByName(end)).toTranslationVector();
                along.set(b.x - a.x, b.y - a.y, b.z - a.z);
                float l = (float) Math.sqrt(along.x * along.x + along.y * along.y + along.z * along.z);
                if (l < 1e-4f) return;
                along.set(along.x / l, along.y / l, along.z / l);
            }
            float x = -aside, z = ahead; // axis = the limb crossed with the push
            Vec3f axis = new Vec3f(along.y * z, along.z * x - along.x * z, -along.y * x);
            float n = (float) Math.sqrt(axis.x * axis.x + axis.y * axis.y + axis.z * axis.z);
            if (n > 0.05f) turn(pose, joint, degrees * Math.min(1, n), new Vec3f(axis.x / n, axis.y / n, axis.z / n));
        }

        private void turn(yesman.epicfight.api.animation.Pose pose, String joint, float degrees, Vec3f axis) {
            OpenMatrix4f back = new OpenMatrix4f(getArmature().getBoundTransformFor(pose, getArmature().searchJointByName(joint))).removeScale().removeTranslation().invert();
            Vec3f own = OpenMatrix4f.transform3v(back, axis, null);
            pose.orElseEmpty(joint).frontResult(JointTransform.fromMatrix(OpenMatrix4f.createRotatorDeg(degrees, own)), OpenMatrix4f::mul);
        }

        @Override protected void initAnimator(Animator a) {
            super.initAnimator(a);
            commonAggresiveMobAnimatorInit(a);
            a.addLivingAnimation(LivingMotions.ANGRY, JOG);
            a.addLivingAnimation(LivingMotions.CONFRONT, SPRINT);
            a.addLivingAnimation(LivingMotions.SPELLCAST, JOG_HOLD);
            a.addLivingAnimation(LivingMotions.CELEBRATE, SPRINT_HOLD);
        }

        @Override public OpenMatrix4f getModelMatrix(float pt) {
            if (original.level().isClientSide) return super.getModelMatrix(pt); // the renderer brings it to size itself: twice made fighters far too small
            float s = original.getScale();
            return super.getModelMatrix(pt).scale(s, s, s);
        }
    }

    static float speed(ItemStack s) { return (float) Gear.attackSpeed(s, ClayArena.config().defaultAttackSpeed); }

    static SoldierPatch patch(Mob mob) { return EpicFightCapabilities.getEntityPatch(mob, SoldierPatch.class); }

    static void play(Mob mob, EpicFight.Step s) {
        SoldierPatch p = patch(mob);
        if (p != null) p.playAnimationSynchronized(anim(s), 0);
    }

    /** way: where the blow pushed, as an angle in the world (cos = x, sin = z). */
    private record Flinch(Duel.Part part, int from, int ticks, float way, float strength) {}

    /** Both sides' soldiers (the server poses them for the hitboxes, the client draws them). */
    private static final java.util.Map<Mob, Flinch> FLINCHES = java.util.Collections.synchronizedMap(new java.util.WeakHashMap<>());

    public static void flinch(Mob mob, int part, int ticks, float way, float strength) {
        if (ticks > 0 && strength > 0) FLINCHES.put(mob, new Flinch(Duel.Part.values()[Mth.clamp(part, 0, 5)], mob.tickCount, ticks, way, strength));
        else FLINCHES.remove(mob);
    }

    /** Both sides: see GuardNet.Pose. */
    public static void pose(Mob mob, float at, int ticks) {
        SoldierPatch p = patch(mob);
        if (p == null || !p.fights()) return;
        if (at < 0) p.casts(ticks);
        else p.hold(at, ticks);
    }

    static void struck(Mob mob, Duel.Part part, boolean hard, Vec3 push, int ticks, float strength) {
        SoldierPatch p = patch(mob);
        if (p == null || !p.fights()) return;
        boolean big = part == Duel.Part.HEAD || hard && part == Duel.Part.TORSO; // arms and legs never throw the whole body back
        act(mob, big ? EpicFight.Act.HARD_HIT : EpicFight.Act.HIT);
        float way = (float) Mth.atan2(push.z, push.x), by = strength * (hard ? 1 : 0.75f);
        int seen = Math.max(8, ticks + 2); // a short stun still shows; it may fight on meanwhile
        flinch(mob, part.ordinal(), seen, way, by);
        GuardNet.flinch(mob, part.ordinal(), seen, way, by);
        Flinch mine = FLINCHES.get(mob);
        if (EpicFight.log) ClayArena.later(1, () -> { // the test: does the part really go where the blade went?
            if (FLINCHES.get(mob) != mine) return;
            Vec3 with = middle(mob, part);
            FLINCHES.remove(mob);
            Vec3 moved = with.subtract(middle(mob, part));
            FLINCHES.put(mob, mine);
            ClayArena.LOGGER.info(String.format(java.util.Locale.ROOT, "[flinch] %s with the blade %.3f, across it %.3f, up %.3f heights", part, moved.x * Math.cos(way) + moved.z * Math.sin(way),
                    moved.z * Math.cos(way) - moved.x * Math.sin(way), moved.y));
        });
        var a = big ? Animations.BIPED_HIT_LONG : Animations.BIPED_HIT_SHORT;
        ClayArena.later(ticks, () -> { // the stun is over: it stands again, unless something else has begun
            if (!mob.isRemoved() && FLINCHES.get(mob) == mine && p.getAnimator().getPlayerFor(null).getRealAnimation().equals(a)) p.stopPlaying(a);
        });
    }

    private static final java.util.Map<Mob, Object[]> GUARDS = new java.util.WeakHashMap<>();

    static void guard(Mob mob, int ticks, int dir) {
        SoldierPatch p = patch(mob);
        if (p == null || !p.fights()) return;
        Object[] up = GUARDS.remove(mob);
        if (up != null) p.stopPlaying(guardOf(up));
        if (ticks <= 0) return;
        CapabilityItem c = EpicFightCapabilities.getItemStackCapability(mob.getMainHandItem());
        var cat = c.getWeaponCategory();
        var a = cat == CapabilityItem.WeaponCategories.GREATSWORD ? Animations.GREATSWORD_GUARD
                : cat == CapabilityItem.WeaponCategories.LONGSWORD || cat == CapabilityItem.WeaponCategories.TACHI ? Animations.LONGSWORD_GUARD
                : cat == CapabilityItem.WeaponCategories.SPEAR || cat == CapabilityItem.WeaponCategories.TRIDENT ? Animations.SPEAR_GUARD
                : Animations.SWORD_GUARD;
        Object[] mine = {a, dir};
        GUARDS.put(mob, mine);
        p.playAnimationSynchronized(a, 0);
        ClayArena.later(ticks, () -> { // unless it swings or guards anew by then
            if (GUARDS.get(mob) == mine && !mob.isRemoved()) guard(mob, 0, 0);
        });
    }

    @SuppressWarnings("unchecked")
    private static AnimationAccessor<? extends yesman.epicfight.api.animation.types.StaticAnimation> guardOf(Object[] up) {
        return (AnimationAccessor<? extends yesman.epicfight.api.animation.types.StaticAnimation>) up[0];
    }

    @SuppressWarnings("unchecked")
    private static AnimationAccessor<? extends AttackAnimation> anim(EpicFight.Step s) { return (AnimationAccessor<? extends AttackAnimation>) s.anim(); }

    /** Worked out once per kind of weapon and swing speed. */
    private static final java.util.Map<String, EpicFight.Moves> MOVES = new java.util.HashMap<>();

    static EpicFight.Moves moves(Mob mob, ItemStack weapon) {
        if (patch(mob) == null) return EpicFight.Moves.NONE;
        return MOVES.computeIfAbsent(BuiltInRegistries.ITEM.getKey(weapon.getItem()) + "|" + speed(weapon) + "|" + mob.getScale() + "|"
                + EpicFightCapabilities.getItemStackCapability(mob.getOffhandItem()).getWeaponCategory(), k -> work(mob, weapon));
    }

    private static EpicFight.Moves work(Mob mob, ItemStack weapon) {
        SoldierPatch p = patch(mob);
        List<EpicFight.Step> combo = combo(mob, weapon);
        if (combo.isEmpty()) return EpicFight.Moves.NONE;
        var c = EpicFightCapabilities.getItemStackCapability(weapon);
        var cat = c.isEmpty() ? CapabilityItem.WeaponCategories.SWORD : c.getWeaponCategory();
        AnimationAccessor<? extends AttackAnimation> dash = Animations.SWORD_DASH, air = Animations.SWORD_AIR_SLASH, last = Animations.SWEEPING_EDGE;
        if (cat instanceof CapabilityItem.WeaponCategories w) switch (w) {
            case GREATSWORD -> { dash = Animations.GREATSWORD_DASH; air = Animations.GREATSWORD_AIR_SLASH; last = Animations.STEEL_WHIRLWIND; }
            case LONGSWORD -> { dash = Animations.LONGSWORD_DASH; air = Animations.LONGSWORD_AIR_SLASH; last = Animations.LONGSWORD_LIECHTENAUER_AUTO3; }
            case TACHI -> { dash = Animations.TACHI_DASH; air = Animations.LONGSWORD_AIR_SLASH; last = Animations.RUSHING_TEMPO3; }
            case SPEAR, TRIDENT -> { dash = Animations.SPEAR_DASH; air = Animations.SPEAR_TWOHAND_AIR_SLASH; last = Animations.HEARTPIERCER; }
            case AXE, PICKAXE, SHOVEL, HOE -> { dash = Animations.AXE_DASH; air = Animations.AXE_AIRSLASH; last = Animations.THE_GUILLOTINE; }
            case DAGGER -> { dash = Animations.DAGGER_DASH; air = Animations.DAGGER_AIR_SLASH; last = Animations.EVISCERATE_FIRST; }
            default -> { }
        }
        boolean hasTop = combo.stream().anyMatch(s -> s.dir() == Duel.Dir.TOP);
        return new EpicFight.Moves(combo, one(mob, p, dash), one(mob, p, air), one(mob, p, last), hasTop ? null : one(mob, p, Animations.LONGSWORD_AUTO3));
    }

    /** One blow besides the combo; null when it doesn't work out for this weapon. */
    private static EpicFight.Step one(Mob mob, SoldierPatch p, AnimationAccessor<? extends AttackAnimation> a) {
        try {
            return a == null ? null : step(mob, p, a);
        } catch (RuntimeException e) {
            ClayArena.LOGGER.warn("Clay Arena: {} can't be used", a.registryName(), e);
            return null;
        }
    }

    static void act(Mob mob, EpicFight.Act what) {
        SoldierPatch p = patch(mob);
        if (p == null || !p.fights()) return;
        if (GUARDS.containsKey(mob) && what != EpicFight.Act.BLOCKED && what != EpicFight.Act.PARRIES) guard(mob, 0, 0);
        p.playAnimationSynchronized(switch (what) {
            case STEP_LEFT -> Animations.BIPED_STEP_LEFT;
            case STEP_RIGHT -> Animations.BIPED_STEP_RIGHT;
            case STEP_BACK -> Animations.BIPED_STEP_BACKWARD;
            case ROLL_BACK -> Animations.BIPED_ROLL_BACKWARD;
            case HIT -> Animations.BIPED_HIT_SHORT;
            case HARD_HIT, PARRIED -> Animations.BIPED_HIT_LONG;
            case THROWN -> Animations.BIPED_KNOCKDOWN;
            case BLOCKED -> Animations.SWORD_GUARD_HIT;
            case PARRIES -> mob.getRandom().nextBoolean() ? Animations.SWORD_GUARD_ACTIVE_HIT1 : Animations.SWORD_GUARD_ACTIVE_HIT2;
        }, 0);
    }

    /** A box of the player model (blocks, upright, unscaled) that moves with one joint; side: 1 right, -1 left, 0 both. */
    private record Limb(Duel.Part part, String joint, int side, double x0, double x1, double y0, double y1, double z) {}
    private static final Limb[] LIMBS = {
            new Limb(Duel.Part.HEAD, "Head", 0, -0.25, 0.25, 1.5, 2.0, 0.25),
            new Limb(Duel.Part.TORSO, "Chest", 0, -0.25, 0.25, 1.125, 1.5, 0.125), new Limb(Duel.Part.TORSO, "Torso", 0, -0.25, 0.25, 0.75, 1.125, 0.125),
            new Limb(Duel.Part.RIGHT_ARM, "Arm_R", 1, 0.25, 0.5, 1.125, 1.5, 0.125), new Limb(Duel.Part.RIGHT_ARM, "Hand_R", 1, 0.25, 0.5, 0.75, 1.125, 0.125),
            new Limb(Duel.Part.LEFT_ARM, "Arm_L", -1, 0.25, 0.5, 1.125, 1.5, 0.125), new Limb(Duel.Part.LEFT_ARM, "Hand_L", -1, 0.25, 0.5, 0.75, 1.125, 0.125),
            new Limb(Duel.Part.RIGHT_LEG, "Thigh_R", 1, 0, 0.25, 0.375, 0.75, 0.125), new Limb(Duel.Part.RIGHT_LEG, "Leg_R", 1, 0, 0.25, 0, 0.375, 0.125),
            new Limb(Duel.Part.LEFT_LEG, "Thigh_L", -1, 0, 0.25, 0.375, 0.75, 0.125), new Limb(Duel.Part.LEFT_LEG, "Leg_L", -1, 0, 0.25, 0, 0.375, 0.125)};
    private static OpenMatrix4f[] rest;
    private static double right; // which way the model's right is along x

    /** Where the far end of a posed part is in the world, in body heights (for the test above). */
    private static Vec3 middle(Mob mob, Duel.Part part) {
        SoldierPatch p = patch(mob);
        body(mob, 1); // makes sure the resting pose is known
        for (int i = LIMBS.length - 1; i >= 0; i--) if (LIMBS[i].part == part) {
            Limb l = LIMBS[i];
            HumanoidArmature arm = p.getArmature();
            OpenMatrix4f m = new OpenMatrix4f(arm.getBoundTransformFor(pose(p, 1), arm.searchJointByName(l.joint))).mulBack(OpenMatrix4f.invert(rest[i], null)).mulFront(p.getModelMatrix(1));
            boolean hangs = part.arm() || part.leg();
            Vec3 v = OpenMatrix4f.transform(m, new Vec3(l.side * right * (l.x0 + l.x1) / 2, hangs ? l.y0 : l.y1, 0));
            return new Vec3(-v.x, v.y, -v.z).scale(1 / EpicFight.height(mob));
        }
        return Vec3.ZERO;
    }

    /** The pose it is drawn in. Between two moves Epic Fight's server knows none: then the way it stands with this weapon. */
    private static yesman.epicfight.api.animation.Pose pose(SoldierPatch p, float part) {
        var pl = p.getAnimator().getPlayerFor(null);
        if (!pl.isEmpty() && !pl.isEnd()) return flinched(p, p.getAnimator().getPose(part), part);
        AssetAccessor<? extends yesman.epicfight.api.animation.types.StaticAnimation> stand = Animations.BIPED_IDLE;
        var own = EpicFightCapabilities.getItemStackCapability(p.getOriginal().getMainHandItem()).getLivingMotionModifier(p, InteractionHand.MAIN_HAND);
        if (own != null && own.get(LivingMotions.IDLE) != null) stand = own.get(LivingMotions.IDLE);
        var a = stand.get();
        return flinched(p, a.getPoseByTime(p, (p.getOriginal().tickCount * TICK) % Math.max(TICK, a.getTotalTime()), part), part);
    }

    /** On top of the finished pose: Epic Fight's own hit animations are played as a transition, which no pose tick sees. Also for the renderer. */
    public static yesman.epicfight.api.animation.Pose flinched(Object patch, yesman.epicfight.api.animation.Pose pose, float pt) {
        if (patch instanceof SoldierPatch p) {
            if (p.getOriginal().level().isClientSide) p.casting(pose, pt);
            p.flinch(pose, pt);
        }
        return pose;
    }

    static EpicFight.Shape body(Mob mob, float part) {
        SoldierPatch p = patch(mob);
        if (p == null) return null;
        HumanoidArmature arm = p.getArmature();
        if (rest == null) {
            var still = new yesman.epicfight.api.animation.Pose();
            OpenMatrix4f[] r = new OpenMatrix4f[LIMBS.length];
            for (int i = 0; i < r.length; i++) r[i] = new OpenMatrix4f(arm.getBoundTransformFor(still, arm.searchJointByName(LIMBS[i].joint)));
            right = Math.signum(arm.getBoundTransformFor(still, arm.armR).toTranslationVector().x);
            rest = r;
        }
        var pose = pose(p, part);
        OpenMatrix4f model = p.getModelMatrix(1);
        OpenMatrix4f[] back = new OpenMatrix4f[LIMBS.length]; // from the soldier's middle back into the upright model
        for (int i = 0; i < back.length; i++)
            back[i] = OpenMatrix4f.mul(rest[i], new OpenMatrix4f(arm.getBoundTransformFor(pose, arm.searchJointByName(LIMBS[i].joint))).mulFront(model).invert(), null);
        Vec3 at = mob.position();
        return new EpicFight.Shape() {
            /** How far outside of a box, unscaled blocks. */
            private double out(int i, Vec3 p) {
                Vec3 q = OpenMatrix4f.transform(back[i], new Vec3(-(p.x - at.x), p.y - at.y, -(p.z - at.z)));
                Limb l = LIMBS[i];
                double x = l.side == 0 ? q.x : q.x * right * l.side;
                double gx = Math.max(0, Math.max(l.x0 - x, x - l.x1)), gy = Math.max(0, Math.max(l.y0 - q.y, q.y - l.y1)), gz = Math.max(0, Math.abs(q.z) - l.z);
                return Math.sqrt(gx * gx + gy * gy + gz * gz);
            }

            @Override public Duel.Part part(Vec3 p, double edge) {
                double best = edge * 2 + 1e-6;
                Duel.Part hit = null;
                for (int i = 0; i < LIMBS.length; i++) {
                    double d = out(i, p);
                    if (d < best) { best = d; hit = LIMBS[i].part; }
                    if (d == 0) break;
                }
                return hit;
            }

            @Override public double gap(Vec3 p) {
                double d = 99;
                for (int i = 0; i < LIMBS.length; i++) d = Math.min(d, out(i, p));
                return d / 2;
            }
        };
    }

    private static Object quick;

    /** The soldiers' dodges get off the ground sooner: only the way into the step is faster, the step itself stays as it is. */
    private static void quickSteps() {
        if (quick == Animations.BIPED_STEP_LEFT.get()) return; // (again after the animations were reloaded)
        quick = Animations.BIPED_STEP_LEFT.get();
        for (EpicFight.Act w : new EpicFight.Act[]{EpicFight.Act.STEP_LEFT, EpicFight.Act.STEP_RIGHT, EpicFight.Act.STEP_BACK, EpicFight.Act.ROLL_BACK}) {
            StaticAnimation a = dodge(w).get();
            var before = a.getProperty(StaticAnimationProperty.PLAY_SPEED_MODIFIER).orElse(null);
            a.addProperty(StaticAnimationProperty.PLAY_SPEED_MODIFIER, (self, who, speed, prev, now) -> who instanceof SoldierPatch && self.isLinkAnimation()
                    ? (float) Math.max(1, ClayArena.config().epicDodgeQuick) : before == null ? speed : before.modify(self, who, speed, prev, now));
        }
    }

    private static AnimationAccessor<? extends StaticAnimation> dodge(EpicFight.Act w) {
        return switch (w) {
            case STEP_LEFT -> Animations.BIPED_STEP_LEFT;
            case STEP_RIGHT -> Animations.BIPED_STEP_RIGHT;
            case ROLL_BACK -> Animations.BIPED_ROLL_BACKWARD;
            default -> Animations.BIPED_STEP_BACKWARD;
        };
    }

    static int touches(Mob mob, Mob foe, EpicFight.Step s, double edge, EpicFight.Act how, long lead) {
        SoldierPatch p = patch(mob), q = patch(foe);
        EpicFight.Shape shape = body(foe, 1);
        if (p == null || q == null || shape == null) return 0;
        AttackAnimation a = anim(s).get();
        StaticAnimation step = dodge(how).get();
        float[] now = playing(mob, s);
        float done = now == null ? 0 : Math.max(0, now[1]);
        int crouch = (int) Math.ceil(step.getTransitionTime() / (TICK * Math.max(1, ClayArena.config().epicDodgeQuick)) - 1e-3), n = 0;
        double room = Math.max(0, mob.position().distanceTo(foe.position()) - 0.55 * EpicFight.height(mob));
        for (int i = 0; i <= 14; i++) {
            float time = s.from() + (s.to() - s.from()) * i / 14f;
            double ticks = lead + s.active() * i / 14.0 - crouch;
            Vec3 off = travel(p, a, Math.min(done, time), time);
            if (off.length() > room) off = off.normalize().scale(room);
            off = off.subtract(travel(q, step, 0, (float) Math.min(step.getTotalTime(), Math.max(0, ticks) * TICK)));
            boolean hit = false;
            for (EpicFight.Blade b : blades(mob, s, time)) for (int k = 0; k <= 12 && !hit; k++) hit = shape.part(b.grip().lerp(b.tip(), k / 12.0).add(off), edge) != null;
            if (hit) n++;
        }
        return n;
    }

    static Duel.Part would(Mob mob, Mob foe, EpicFight.Step s, float turned, double edge) {
        float yaw = mob.getYRot(), body = mob.yBodyRot, rad = -turned * Mth.DEG_TO_RAD;
        EpicFight.Shape shape = body(foe, 1);
        if (shape == null) return null;
        Vec3 at = mob.position(), to = foe.position().subtract(at).multiply(1, 0, 1).normalize();
        double step = Math.min(s.travel(), Math.max(0, at.distanceTo(foe.position()) - 0.55 * EpicFight.height(mob)));
        float c = Mth.cos(-rad), n = Mth.sin(-rad); // turning the soldier by so much = turning its weapon round it
        for (int i = 0; i <= 14; i++) for (EpicFight.Blade b : blades(mob, s, s.from() + (s.to() - s.from()) * i / 14f)) {
            int[] count = new int[6];
            int best = -1;
            for (int k = 0; k <= 12; k++) {
                Vec3 p = b.grip().lerp(b.tip(), k / 12.0).subtract(at);
                p = new Vec3(p.x * c - p.z * n, p.y, p.x * n + p.z * c).add(at).add(to.scale(step));
                Duel.Part t = shape.part(p, edge);
                if (t != null && ++count[t.ordinal()] > (best < 0 ? 0 : count[best])) best = t.ordinal();
            }
            if (best >= 0) return Duel.Part.values()[best];
        }
        return null;
    }

    private static List<EpicFight.Step> combo(Mob mob, ItemStack weapon) {
        SoldierPatch p = patch(mob);
        if (p == null) return List.of();
        List<AnimationAccessor<? extends AttackAnimation>> l = null;
        if (EpicFightCapabilities.getItemStackCapability(weapon) instanceof WeaponCapability w) {
            Moveset set = w.getCurrentSet(p);
            if (set != null) l = set.getComboAttackAnimations();
        }
        if (l == null || l.isEmpty()) l = List.of(Animations.SWORD_AUTO1, Animations.SWORD_AUTO2, Animations.SWORD_AUTO3); // the starting stick
        else if (l.size() > 2) l = l.subList(0, l.size() - 2); // the last two are the dash and the jump attack
        List<EpicFight.Step> out = new ArrayList<>();
        for (var a : l) {
            EpicFight.Step s = step(mob, p, a);
            if (s != null) out.add(s);
        }
        return out;
    }

    /** Times, side and reach of one blow, from the animation itself. */
    private static EpicFight.Step step(Mob mob, SoldierPatch p, AnimationAccessor<? extends AttackAnimation> acc) {
        AttackAnimation a = acc.get();
        float v = speed(mob.getMainHandItem()), factor = a.getProperty(AttackAnimationProperty.ATTACK_SPEED_FACTOR).orElse(1f);
        float c = a.getProperty(AttackAnimationProperty.BASIS_ATTACK_SPEED).map(b -> v / b).orElse(a.getTotalTime() * v);
        float play = 1 + (c - 1) * factor;
        var mod = a.getProperty(StaticAnimationProperty.PLAY_SPEED_MODIFIER).orElse(null);
        if (mod != null) play = mod.modify(a, p, play, 0, 0);
        float per = Math.max(0.005f, Math.abs(play) * TICK);
        float from = a.phases[0].preDelay, to = a.phases[a.phases.length - 1].contact;
        int link = (int) Math.ceil(a.getTransitionTime() / per);
        float start = link * per - a.getTransitionTime();
        int hit = link + (int) Math.max(0, Math.ceil((from - start) / per - 1e-3)), active = (int) Math.max(1, Math.ceil((to - from) / per));
        int length = link + (int) Math.ceil((a.phases[a.phases.length - 1].recovery - start) / per);
        EpicFight.Step s = new EpicFight.Step(acc, acc.registryName().getPath(), Duel.Dir.TOP, Math.max(2, hit), active, Math.max(hit + active, length), 0, from, to, 0);
        float yaw = mob.getYRot() * Mth.DEG_TO_RAD;
        Vec3 fwd = new Vec3(-Mth.sin(yaw), 0, Mth.cos(yaw)), right = new Vec3(-fwd.z, 0, fwd.x), first = null, last = null;
        double reach = 0;
        for (int i = 0; i <= active * 4; i++) for (EpicFight.Blade b : blades(mob, s, from + (to - from) * i / (active * 4f))) {
            Vec3 d = b.tip().subtract(mob.position());
            if (first == null) first = d;
            last = d;
            reach = Math.max(reach, d.dot(fwd));
        }
        if (first == null) return null;
        Vec3 way = last.subtract(first);
        double across = way.dot(right);
        Duel.Dir dir = Math.abs(across) < Math.max(Math.abs(way.y), 0.25 * EpicFight.height(mob)) ? Duel.Dir.TOP : across < 0 ? Duel.Dir.LEFT : Duel.Dir.RIGHT;
        return new EpicFight.Step(acc, s.name(), dir, s.hitTick(), active, s.length(), reach, from, to, Math.max(0, travel(p, a, 0, from + (to - from) * 0.4f).dot(fwd)));
    }

    /** What the animation's own root does between two moments: the way the drawn feet carry the body. */
    private static Vec3 travel(SoldierPatch p, yesman.epicfight.api.animation.types.DynamicAnimation a, float from, float to) {
        var sheet = a.getCoord();
        if (sheet == null || sheet.getKeyframes().length == 0) return Vec3.ZERO;
        Vec3f v = yesman.epicfight.api.animation.property.MoveCoordFunctions.MODEL_COORD.get(a, p, sheet, from, to);
        return new Vec3(v.x, 0, v.z).scale(p.getOriginal().getScale());
    }

    /** See {@link EpicFight#motion}. */
    static Vec3 motion(Mob mob) {
        SoldierPatch p = patch(mob);
        if (p == null || !p.fights()) return null;
        var pl = p.getAnimator().getPlayerFor(null);
        var real = pl.getRealAnimation();
        if (!(real.get() instanceof yesman.epicfight.api.animation.types.MainFrameAnimation m)) return null;
        if (pl.getAnimation().get().isLinkAnimation()) return Vec3.ZERO; // still getting into it: planted
        if (pl.isEnd()) return null;
        if (!p.getEntityState().inaction()) { // the move is over, only its tail is left: back on the feet before walking
            p.stopPlaying(real);
            return null;
        }
        return m instanceof ActionAnimation a ? travel(p, a, pl.getPrevElapsedTime(), pl.getElapsedTime()) : Vec3.ZERO;
    }

    /** Blocks a second the feet of a walk cover at normal speed for a full-size body: measured on the animation, so that a planted foot stays put. */
    private static final java.util.Map<Object, Float> STRIDES = new java.util.HashMap<>();

    private static float stride(SoldierPatch p, yesman.epicfight.api.animation.types.StaticAnimation a) {
        return STRIDES.computeIfAbsent(a.getAccessor(), k -> {
            HumanoidArmature arm = p.getArmature();
            int n = 48;
            float dt = a.getTotalTime() / n;
            double sum = 0, under = 0, underTime = 0;
            Vec3[] was = null;
            double floor = 99, time = 0;
            for (int i = 0; i <= n; i++) for (Joint leg : new Joint[]{arm.legL, arm.legR}) floor = Math.min(floor, OpenMatrix4f.transform(arm.getBoundTransformFor(a.getRawPose(i * dt), leg).mulBack(OpenMatrix4f.invert(foot(arm, leg), null)), new Vec3(0, 0, 0)).y);
            for (int i = 0; i <= n; i++) { // the foot that is lower carries it: how far that one goes back
                var pose = a.getRawPose(i * dt);
                Vec3[] at = new Vec3[2];
                for (int k2 = 0; k2 < 2; k2++) {
                    Joint leg = k2 == 0 ? arm.legL : arm.legR;
                    at[k2] = OpenMatrix4f.transform(arm.getBoundTransformFor(pose, leg).mulBack(OpenMatrix4f.invert(foot(arm, leg), null)), new Vec3(0, 0, 0));
                }
                if (was != null) {
                    int low = at[0].y + was[0].y < at[1].y + was[1].y ? 0 : 1;
                    if (Math.max(at[low].y, was[low].y) < floor + 0.06) { // on the ground, not in the air of a run
                        sum += at[low].z - was[low].z;
                        time += dt;
                        if (Math.abs(at[low].z + was[low].z) < 0.36) { // the foot passes under the body: that is the moment the eye holds on to
                            under += at[low].z - was[low].z;
                            underTime += dt;
                        }
                    }
                }
                was = at;
            }
            if (underTime >= 2 * dt && Math.abs(under) / underTime > Math.abs(sum) / Math.max(dt, time)) { // where it lands and lifts it is slower: counted in, a run took twice the steps
                sum = under;
                time = underTime;
            }
            float s = (float) Math.max(0.5, Math.abs(sum) / Math.max(dt, time));
            var before = a.getProperty(StaticAnimationProperty.PLAY_SPEED_MODIFIER).orElse(null);
            a.addProperty(StaticAnimationProperty.PLAY_SPEED_MODIFIER, (self, who, speed, prev, now) -> who instanceof SoldierPatch q ? q.pace : before == null ? speed : before.modify(self, who, speed, prev, now));
            ClayArena.LOGGER.info("Clay Arena: the feet of {} go {} blocks a second", a.getAccessor().registryName(), s);
            return s;
        });
    }

    /** Test game: where the drawn soles are in the world right now {left, right}, and what it is playing. */
    public static Object[] soles(Mob mob) {
        SoldierPatch p = patch(mob);
        if (p == null || !p.overrideRender()) return null;
        HumanoidArmature arm = p.getArmature();
        var pose = p.getAnimator().getPose(1);
        Object[] out = new Object[4];
        double s = mob.getScale();
        for (int i = 0; i < 2; i++) {
            Joint leg = i == 0 ? arm.legL : arm.legR;
            OpenMatrix4f m = arm.getBoundTransformFor(pose, leg).mulBack(OpenMatrix4f.invert(foot(arm, leg), null)).mulFront(p.getModelMatrix(1));
            Vec3 v = OpenMatrix4f.transform(m, new Vec3(0, 0, 0));
            out[i] = mob.position().add(-v.x * s, v.y * s, -v.z * s);
        }
        out[2] = p.getAnimator().getPlayerFor(null).getRealAnimation().registryName().getPath();
        out[3] = p.currentLivingMotion + " speed " + (p instanceof SoldierPatch w ? w.pace : 0) + " state " + p.getEntityState().getLevel() + (p.getAnimator().getPlayerFor(null).getAnimation().get().isLinkAnimation() ? " link" : "") + " went " + (p instanceof SoldierPatch q ? q.going : 0);
        return out;
    }

    /** The leg joint of the upright model: undoing it leaves the point on the floor under that leg. */
    private static OpenMatrix4f foot(HumanoidArmature arm, Joint leg) {
        Vec3f at = arm.getBoundTransformFor(new yesman.epicfight.api.animation.Pose(), leg).toTranslationVector();
        OpenMatrix4f m = new OpenMatrix4f(arm.getBoundTransformFor(new yesman.epicfight.api.animation.Pose(), leg));
        return OpenMatrix4f.createTranslation(-at.x, 0, 0).mulBack(m);
    }

    static List<EpicFight.Blade> blades(Mob mob, EpicFight.Step s, float time) {
        SoldierPatch p = patch(mob);
        if (p == null) return List.of();
        AttackAnimation a = anim(s).get();
        AttackAnimation.Phase ph = a.getPhaseByTime(time);
        if (time < ph.preDelay - 1e-4 || time > ph.contact + 1e-4) return List.of();
        HumanoidArmature arm = p.getArmature();
        var pose = a.getPoseByTime(p, time, 1);
        OpenMatrix4f world = OpenMatrix4f.createTranslation((float) -mob.getX(), (float) mob.getY(), (float) -mob.getZ()).mulBack(p.getModelMatrix(1));
        List<EpicFight.Blade> out = new ArrayList<>();
        for (var pair : ph.colliders) {
            Joint j = pair.getFirst();
            if (j.equals(arm.rootJoint)) { // a zone round the body, not a weapon: the weapons in both hands instead
                blade(out, arm, pose, arm.toolR, world, weapon(p, InteractionHand.MAIN_HAND));
                if (p.isOffhandItemValid()) blade(out, arm, pose, arm.toolL, world, weapon(p, InteractionHand.OFF_HAND));
            } else blade(out, arm, pose, j, world, pair.getSecond() == null ? weapon(p, ph.hand) : pair.getSecond());
        }
        return out;
    }

    private static void blade(List<EpicFight.Blade> out, HumanoidArmature arm, yesman.epicfight.api.animation.Pose pose, Joint j, OpenMatrix4f world, Collider c) {
        OpenMatrix4f m = arm.getBoundTransformFor(pose, j).mulFront(world);
        out.add(new EpicFight.Blade(at(m, 0), at(m, -length(c))));
    }

    private static Vec3 at(OpenMatrix4f m, double z) {
        Vec3 v = OpenMatrix4f.transform(m, new Vec3(0, 0, z));
        return new Vec3(-v.x, v.y, -v.z);
    }

    /** The weapon's own hitbox; null for something Epic Fight has no moves for (the starting stick, staffs): it would take the fist's. */
    private static Collider weapon(SoldierPatch p, InteractionHand hand) {
        return EpicFightCapabilities.getItemStackCapability(p.getOriginal().getItemInHand(hand)).isEmpty() ? null : p.getColliderMatching(hand);
    }

    /** From the hand to the far end of the weapon's hitbox, player-sized blocks. */
    static double length(Collider c) {
        CompoundTag t = c == null ? null : c.serialize(new CompoundTag());
        ListTag mid = t == null ? new ListTag() : t.getList("center", 6), size = t == null ? new ListTag() : t.getList("size", 6);
        return mid.size() < 3 || size.size() < 3 ? 0.8 : Math.abs(mid.getDouble(2)) + size.getDouble(2);
    }

    static String about(ItemStack s) {
        CapabilityItem c = EpicFightCapabilities.getItemStackCapability(s);
        return c.isEmpty() ? "NONE" : c.getWeaponCategory() + " len " + String.format(java.util.Locale.ROOT, "%.2f", length(c.getWeaponCollider()));
    }

    static float[] playing(Mob mob, EpicFight.Step s) {
        SoldierPatch p = patch(mob);
        if (p == null) return null;
        var pl = p.getAnimator().getPlayerFor(null);
        var now = pl.getAnimation().get();
        if (now.isLinkAnimation()) return pl.getRealAnimation().equals(anim(s)) ? new float[]{-1, -1} : null; // still getting there
        return pl.getAnimation().equals(anim(s)) ? new float[]{pl.getPrevElapsedTime(), pl.getElapsedTime()} : null;
    }

    /** For the tests: what a soldier is playing on the server, and its weapon. */
    static String trace(Mob mob) {
        SoldierPatch p = patch(mob);
        if (p == null) return "no patch";
        CapabilityItem c = EpicFightCapabilities.getItemStackCapability(mob.getMainHandItem());
        var pl = p.getAnimator().getPlayerFor(null);
        return String.format(java.util.Locale.ROOT, "%s at %.3f state %d, %s %s", pl.getRealAnimation().registryName(), pl.getElapsedTime(), p.getEntityState().getLevel(),
                c.getWeaponCategory(), c.isEmpty() ? "no moves of its own" : "");
    }
}
