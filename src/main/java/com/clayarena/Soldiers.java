package com.clayarena;

import net.minecraft.ChatFormatting;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.attributes.Attribute;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

/**
 * Everything that touches Tiny Soldiers' own entity. Looked up at runtime (resource location and reflection on its
 * public methods), so this mod has no compile-time dependency on Tiny Soldiers and copies none of its code.
 * All visuals are Tiny Soldiers' own: its model, its weapon animations, its shield-block effect, its hurt and death.
 */
public final class Soldiers {
    public static final ResourceLocation SOLDIER_ID = ResourceLocation.fromNamespaceAndPath("tinysoldiers", "tiny_soldier");
    public static final String TAG = "clayarena_fighter";
    public static final String AUDIENCE_TAG = "clayarena_audience";
    /** Somebody in the stands: they never bump into anyone (see the Crowd mixins), so a full house stays cheap. */
    public static boolean crowd(Object e) { return e instanceof Mob m && m.getTags().contains(AUDIENCE_TAG); }

    /** How big a soldier is, everywhere and in every mode (1 = a player). Nothing else may set a size of its own; only the giant gift changes it for a while. */
    public static double size() {
        ArenaConfig c = ClayArena.config();
        return Math.max(0.05, c == null ? 0.18 : c.fighterScale);
    }

    /**
     * Minecraft's leg speed for a body that went this far (blocks) in a tick, at this scale: the foot under the body goes back as fast as the
     * body goes forward (fast legs must cover a good bit of distance). The leg is 0.75 long and swings 1.4 rad, less below a speed
     * of 1, so the foot's speed grows with the square there. Minecraft's own rule (4 a block) takes more than twice as many steps.
     */
    public static float legs(double way, double scale) {
        double x = 1.82 * way / Math.max(0.05, scale);
        return (float) Math.min(2, x < 1 ? Math.sqrt(x) : x);
    }

    /** Against the size every distance was tried out with (0.3): for what lies around a body, spells, sparks. */
    public static double small() { return Math.min(1, size() / 0.3); }

    /** How fast they walk and run against that size, and how big their names and bars are: half way (square root), as small animals run, so nobody crawls and names stay readable. */
    public static double pace() { return Math.sqrt(small()); }

    private static List<String> materials;
    /** Tiny Soldiers' client effect for a shield block (particles), sent by its own hurt() on a block. */
    private static final byte SHIELD_BLOCK_EVENT = 13;

    private static Method playAttackAnimation;
    private static boolean resolved;

    private Soldiers() {}

    public static boolean installed() {
        return BuiltInRegistries.ENTITY_TYPE.containsKey(SOLDIER_ID);
    }

    public static Mob spawn(ServerLevel level, Vec3 pos, float yaw, String material, ArenaConfig cfg, String name,
                            ChatFormatting color, Viewers.Viewer gear) {
        EntityType<?> type = BuiltInRegistries.ENTITY_TYPE.getOptional(SOLDIER_ID)
                .orElseThrow(() -> new IllegalStateException("Tiny Soldiers is not installed"));
        Entity entity = type.create(level);
        if (!(entity instanceof Mob mob)) throw new IllegalStateException("tinysoldiers:tiny_soldier is not a mob");
        mob.moveTo(pos.x, pos.y, pos.z, yaw, 0);
        mob.setYHeadRot(yaw);
        mob.setYBodyRot(yaw);
        setMaterial(mob, material);
        attribute(mob, Attributes.MAX_HEALTH, cfg.fighterMaxHealth);
        attribute(mob, Attributes.SCALE, size());
        attribute(mob, Attributes.MOVEMENT_SPEED, cfg.fighterSpeed);
        attribute(mob, Attributes.KNOCKBACK_RESISTANCE, 0);
        attribute(mob, Attributes.FOLLOW_RANGE, 48);
        mob.setHealth((float) cfg.fighterMaxHealth);

        equip(mob, gear, cfg);
        for (EquipmentSlot slot : EquipmentSlot.values()) mob.setDropChance(slot, 0f);

        mob.setPersistenceRequired();
        mob.setCustomName(Look.name(gear, name, color, true));
        mob.setCustomNameVisible(true);
        mob.addTag(TAG);
        level.addFreshEntity(mob);
        stripAi(mob);
        return mob;
    }

    /** The configured weapon as an item (for Better Combat's weapon attributes). */
    public static ItemStack weaponStack(ArenaConfig cfg) { return stack(cfg.weapon); }

    /** A viewer's soldier in the stands: no AI, cannot be hurt, just watches the floor. */
    /** Puts a viewer's gear on their soldier (a stick when they have no weapon yet). */
    public static void equip(Mob mob, Viewers.Viewer v, ArenaConfig cfg) {
        ItemStack weapon = v == null || v.weapon.isEmpty() ? stack(cfg.weapon) : v.weapon.copy();
        ItemStack armor = v == null ? ItemStack.EMPTY : v.armor.copy();
        ItemStack shield = v == null ? ItemStack.EMPTY : v.shield.copy();
        if (!call(mob, "setWeaponHeld", weapon)) mob.setItemSlot(EquipmentSlot.MAINHAND, weapon);
        if (!ItemStack.matches(mob.getMainHandItem(), weapon)) mob.setItemSlot(EquipmentSlot.MAINHAND, weapon.copy());
        if (!call(mob, "setShieldHeld", shield)) mob.setItemSlot(EquipmentSlot.OFFHAND, shield);
        if (shield.isEmpty() && v != null && !v.book.isEmpty()) mob.setItemSlot(EquipmentSlot.OFFHAND, v.book.copy()); // the spell book, when the hand is free
        if (!call(mob, "setArmorWorn", GearPool.worn(armor))) mob.setItemSlot(EquipmentSlot.CHEST, GearPool.worn(armor));
        // helmet, leggings, boots: vanilla slots (drawn by the arena's armor layer; Tiny Soldiers draws the chest)
        mob.setItemSlot(EquipmentSlot.HEAD, v == null ? ItemStack.EMPTY : GearPool.worn(v.helmet));
        mob.setItemSlot(EquipmentSlot.LEGS, v == null ? ItemStack.EMPTY : GearPool.worn(v.legs));
        mob.setItemSlot(EquipmentSlot.FEET, v == null ? ItemStack.EMPTY : GearPool.worn(v.boots));
    }

    public static Mob spawnAudience(ServerLevel level, Vec3 pos, float yaw, String material, ArenaConfig cfg, String name, Viewers.Viewer gear) {
        EntityType<?> type = BuiltInRegistries.ENTITY_TYPE.getOptional(SOLDIER_ID)
                .orElseThrow(() -> new IllegalStateException("Tiny Soldiers is not installed"));
        Entity entity = type.create(level);
        if (!(entity instanceof Mob mob)) throw new IllegalStateException("tinysoldiers:tiny_soldier is not a mob");
        mob.moveTo(pos.x, pos.y, pos.z, yaw, 0);
        mob.setYHeadRot(yaw);
        mob.setYBodyRot(yaw);
        setMaterial(mob, material);
        attribute(mob, Attributes.SCALE, size()); // one size for everybody
        mob.setNoAi(true);
        mob.setInvulnerable(true);
        mob.setSilent(true);
        mob.setPersistenceRequired();
        for (EquipmentSlot slot : EquipmentSlot.values()) mob.setDropChance(slot, 0f);
        if (name != null) {
            mob.setCustomName(Look.name(gear, name, ChatFormatting.WHITE, false));
            mob.setCustomNameVisible(false); // shown on hover (client side)
        }
        equip(mob, gear, cfg);
        mob.addTag(AUDIENCE_TAG);
        level.addFreshEntity(mob);
        stripAi(mob);
        return mob;
    }

    /** Every material Tiny Soldiers knows (its own registry, read by reflection), minus the excluded ones. */
    public static List<String> materials(ArenaConfig cfg) {
        if (materials == null || materials.isEmpty()) {
            List<String> found = new ArrayList<>();
            try {
                Class<?> reg = Class.forName("com.tinysoldiers.registry.SoldierMaterialRegistry");
                Object names = reg.getMethod("getAllMaterialNames").invoke(null);
                if (names instanceof java.util.Collection<?> col) for (Object o : col) found.add(String.valueOf(o));
            } catch (ReflectiveOperationException | RuntimeException e) {
                ClayArena.LOGGER.warn("Clay Arena: could not read Tiny Soldiers' material list ({})", e.toString());
            }
            List<String> skins = skins();
            if (found.isEmpty()) found.addAll(skins); // a server without a screen never scans them: its list stays empty
            else if (!skins.isEmpty()) found.removeIf(n -> !skins.contains(n) && !painted(n)); // no picture: it would be black and purple
            if (found.isEmpty()) found.addAll(List.of("stone", "red_concrete", "blue_concrete", "gold_block", "diamond_block"));
            materials = found;
        }
        List<String> out = new ArrayList<>(materials);
        if (cfg.excludedMaterials != null) out.removeAll(cfg.excludedMaterials);
        return out.isEmpty() ? materials : out;
    }

    /** The materials Tiny Soldiers brings a picture for, read from the files of the installed mod. */
    private static List<String> skins() {
        var file = net.neoforged.fml.ModList.get().getModFileById(SOLDIER_ID.getNamespace());
        if (file == null) return List.of();
        try (var l = java.nio.file.Files.list(file.getFile().findResource("assets", SOLDIER_ID.getNamespace(), "textures", "skins"))) {
            return l.map(p -> p.getFileName().toString()).filter(n -> n.endsWith("_skin.png")).map(n -> n.substring(0, n.length() - 9)).sorted().toList();
        } catch (java.io.IOException | RuntimeException e) {
            ClayArena.LOGGER.warn("Clay Arena: could not list Tiny Soldiers' skins ({})", e.toString());
            return List.of();
        }
    }

    /** A picture for this material from a resource pack (only where the game has a screen). */
    private static boolean painted(String name) {
        return net.neoforged.fml.loading.FMLEnvironment.dist.isClient() && com.clayarena.client.ClayArenaClient.hasSkin(name);
    }

    /** The arena decides every move: Tiny Soldiers' own target-and-charge goals are removed from the two fighters. */
    public static void stripAi(Mob mob) {
        mob.goalSelector.getAvailableGoals().removeIf(g -> true);
        mob.targetSelector.getAvailableGoals().removeIf(g -> true);
        mob.setTarget(null);
    }

    /** Tiny Soldiers re-adds its attack goal when equipment changes; checked every tick. */
    public static boolean hasGoals(Mob mob) {
        return !mob.goalSelector.getAvailableGoals().isEmpty() || !mob.targetSelector.getAvailableGoals().isEmpty();
    }

    /** Tiny Soldiers' own attack animation for the given type (sword_attack, spear_thrust), with the vanilla arm swing. */
    public static void playAttack(Mob mob, Entity target, String animation) {
        mob.swing(InteractionHand.MAIN_HAND, true);
        if (!(mob.level() instanceof ServerLevel level)) return;
        if (!resolved) {
            resolved = true;
            try {
                Class<?> soldier = Class.forName("com.tinysoldiers.entity.TinySoldierEntity");
                Class<?> handler = Class.forName("com.tinysoldiers.weapon.WeaponAnimationHandler");
                playAttackAnimation = handler.getMethod("playAttackAnimation", soldier, Entity.class, String.class, ServerLevel.class);
            } catch (ReflectiveOperationException e) {
                ClayArena.LOGGER.warn("Clay Arena: Tiny Soldiers attack animations not found, using the arm swing only ({})", e.toString());
            }
        }
        if (playAttackAnimation != null && animation != null && !animation.isEmpty() && !animation.equals("bow_attack")) {
            try {
                playAttackAnimation.invoke(null, mob, target, animation, level);
            } catch (ReflectiveOperationException | IllegalArgumentException e) {
                playAttackAnimation = null;
            }
        }
    }

    /** Tiny Soldiers' own shield-block particles plus the vanilla shield sound. */
    public static void shieldBlock(Mob mob) {
        mob.level().broadcastEntityEvent(mob, SHIELD_BLOCK_EVENT);
        mob.playSound(SoundEvents.SHIELD_BLOCK, 0.6f, 1.2f);
    }

    public static void attribute(Mob mob, Holder<Attribute> attr, double value) {
        AttributeInstance inst = mob.getAttribute(attr);
        if (inst != null) inst.setBaseValue(value);
    }

    /** A soldier that is only drawn (ArmyClient): never in the world, but it looks like any other. gear as in ArmyNet.Look; null = the game has no soldiers. */
    public static Mob figure(net.minecraft.world.level.Level level, String material, List<ItemStack> gear, double scale) {
        EntityType<?> type = BuiltInRegistries.ENTITY_TYPE.getOptional(SOLDIER_ID).orElse(null);
        if (type == null || !(type.create(level) instanceof Mob mob)) return null;
        dress(mob, material, gear, scale);
        return mob;
    }

    public static void dress(Mob mob, String material, List<ItemStack> gear, double scale) {
        call(mob, "setSoldierMaterial", material);
        attribute(mob, Attributes.SCALE, scale);
        if (!call(mob, "setWeaponHeld", gear.get(0))) mob.setItemSlot(EquipmentSlot.MAINHAND, gear.get(0));
        if (!ItemStack.matches(mob.getMainHandItem(), gear.get(0))) mob.setItemSlot(EquipmentSlot.MAINHAND, gear.get(0).copy());
        if (!(gear.get(1).getItem() instanceof net.minecraft.world.item.ShieldItem) || !call(mob, "setShieldHeld", gear.get(1))) mob.setItemSlot(EquipmentSlot.OFFHAND, gear.get(1));
        if (!call(mob, "setArmorWorn", gear.get(2))) mob.setItemSlot(EquipmentSlot.CHEST, gear.get(2));
        mob.setItemSlot(EquipmentSlot.HEAD, gear.get(3));
        mob.setItemSlot(EquipmentSlot.LEGS, gear.get(4));
        mob.setItemSlot(EquipmentSlot.FEET, gear.get(5));
        mob.refreshDimensions();
    }

    static void setMaterial(Mob mob, String material) {
        List<String> all = materials(ClayArena.config());
        if (!materials.contains(material)) { // an old or mistyped one: any other, but the same every time
            ClayArena.LOGGER.warn("Clay Arena: no soldier can be made of {}", material);
            material = all.get(Math.floorMod(String.valueOf(material).hashCode(), all.size()));
        }
        if (!call(mob, "setSoldierMaterial", material))
            ClayArena.LOGGER.warn("Clay Arena: could not set the soldier material to {}", material);
    }

    private static boolean call(Object target, String name, Object arg) {
        try {
            Class<?> argType = arg instanceof ItemStack ? ItemStack.class : arg.getClass();
            target.getClass().getMethod(name, argType).invoke(target, arg);
            return true;
        } catch (ReflectiveOperationException | RuntimeException e) {
            return false;
        }
    }

    private static ItemStack stack(String id) {
        if (id == null || id.isBlank()) return ItemStack.EMPTY;
        ResourceLocation rl = ResourceLocation.tryParse(id);
        if (rl == null || !BuiltInRegistries.ITEM.containsKey(rl)) return ItemStack.EMPTY;
        Item item = BuiltInRegistries.ITEM.get(rl);
        return new ItemStack(item);
    }
}
