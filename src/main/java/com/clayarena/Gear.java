package com.clayarena;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.item.ArmorItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.ShieldItem;

import java.util.List;

/**
 * A viewer's gear: one weapon (everyone starts with a wooden stick), one armor piece, an optional shield.
 * "Better" means more attack damage for weapons and more armor for armor, read from the items' own attributes,
 * so modded weapons (Epic Knights halberds, ...) rank correctly without a list.
 */
public final class Gear {
    private Gear() {}

    public enum Kind { WEAPON, ARMOR, SHIELD, OTHER }

    /** What this viewer's soldier has on right now: on a run in Extraction the finds count too. */
    static Viewers.Viewer on(Viewers.Viewer v) { return v.run == null ? v : v.run; }

    /**
     * Extraction: finds are put on and used at once. Their own things and the list of finds stay as they are (one is
     * theirs, the other is lost at a knockout); this only works out what the soldier looks and fights like with both.
     */
    static void outfit(Viewers.Viewer v, ArenaConfig cfg) {
        v.run = null;
        if (v.found.isEmpty()) return;
        Viewers.Viewer w = new Viewers.Viewer(v.id, v.name, v.material);
        w.weapon = v.weapon.copy();
        w.helmet = v.helmet.copy();
        w.armor = v.armor.copy();
        w.legs = v.legs.copy();
        w.boots = v.boots.copy();
        w.shield = v.shield.copy();
        w.book = v.book.copy();
        w.sticks = v.sticks;
        w.tapBoost = v.tapBoost;
        int books = 0;
        for (ItemStack f : v.found) {
            ItemStack s = f.copy();
            double more = Match.powerIn(s);
            if (more > 0) w.tapBoost = Num.ok(Math.max(1, w.tapBoost) + more, w.tapBoost);
            else if (MagicGuard.isBook(s)) books += MagicGuard.bookLevel(s) * s.getCount();
            else if (sticksIn(s, cfg) > 0) {
                w.sticks = (int) Math.min(1_000_000L, (long) w.sticks + sticksIn(s, cfg));
                holdStick(w, cfg);
            } else if (kind(s) != Kind.OTHER) offer(w, s, cfg);
        }
        if (cfg.boostMost > 0) w.tapBoost = Math.max(v.tapBoost, Math.min(cfg.boostMost, w.tapBoost));
        if (books > 0) MagicGuard.add(w, books);
        v.run = w;
    }

    /** What is worn where this item would go. */
    static ItemStack inPlace(Viewers.Viewer v, ItemStack s) {
        return switch (kind(s)) {
            case WEAPON -> v.weapon;
            case ARMOR -> piece(v, slot(s));
            case SHIELD -> v.shield;
            default -> ItemStack.EMPTY;
        };
    }

    public static Kind kind(ItemStack s) {
        if (s.isEmpty()) return Kind.OTHER;
        if (s.getItem() instanceof ShieldItem) return Kind.SHIELD;
        if (s.getItem() instanceof ArmorItem) return Kind.ARMOR;
        if (attackDamage(s) > 0 || s.is(Items.STICK)) return Kind.WEAPON;
        return Kind.OTHER;
    }

    /** Attack damage the item adds in the main hand. */
    public static double attackDamage(ItemStack s) {
        if (s == null || s.isEmpty()) return 0;
        double[] sum = {0};
        s.forEachModifier(EquipmentSlot.MAINHAND, (attr, mod) -> {
            if (attr.is(Attributes.ATTACK_DAMAGE)) sum[0] += mod.amount();
        });
        return sum[0];
    }

    /** Player-style attack speed of the item (4 + its modifier); items without one use the arena default. */
    public static double attackSpeed(ItemStack s, double fallback) {
        if (s == null || s.isEmpty()) return fallback;
        double[] sum = {0};
        boolean[] any = {false};
        s.forEachModifier(EquipmentSlot.MAINHAND, (attr, mod) -> {
            if (attr.is(Attributes.ATTACK_SPEED)) {
                sum[0] += mod.amount();
                any[0] = true;
            }
        });
        return any[0] ? Math.max(0.3, 4.0 + sum[0]) : fallback;
    }

    /** What an armor piece is worth: as much as the plain Minecraft piece of its tier, so every mod's pieces of a tier are alike. */
    public static double armorValue(ItemStack s) {
        if (s == null || s.isEmpty() || !(s.getItem() instanceof ArmorItem a)) return 0;
        return GearPool.points(GearPool.plain(GearPool.tier(s), a.getEquipmentSlot()));
    }

    /** An item's name, also when its mod forgot to give it one ("x:iron_kiteshield" -> "Iron Kiteshield"). */
    public static String name(ItemStack s) {
        String n = s.getHoverName().getString().strip();
        if (!n.isEmpty() && !n.equals(s.getDescriptionId())) return n;
        StringBuilder b = new StringBuilder();
        for (String w : BuiltInRegistries.ITEM.getKey(s.getItem()).getPath().split("_")) if (!w.isEmpty())
            b.append(b.isEmpty() ? "" : " ").append(Character.toUpperCase(w.charAt(0))).append(w.substring(1));
        return b.toString();
    }

    /** Damage multiplier from the weapon: stick 0.6, iron sword 1.0, netherite sword ~1.16. */
    public static double weaponMultiplier(ItemStack s) {
        return 0.6 + 0.08 * Math.max(0, attackDamage(s));
    }

    /**
     * Balanced weapon damage (big modded weapons hit far too hard next to the stick): a curve from the
     * stick's multiplier up toward a cap, so every upgrade still helps but nothing runs away. Iron sword ~0.9x,
     * netherite ~1.0x, a 15-damage halberd ~1.2x, never more than weaponMultMax.
     */
    public static double weaponMultiplier(ItemStack s, ArenaConfig cfg) {
        double d = Math.max(0, attackDamage(s));
        double lo = cfg.weaponMultMin, hi = Math.max(lo, cfg.weaponMultMax);
        return lo + (hi - lo) * (1 - Math.exp(-d / Math.max(0.5, cfg.weaponMultCurve)));
    }

    /**
     * Damage taken through the armor, with Tiny Soldier Strategies' ladder (TssArmor): a full set cuts leather 25%,
     * gold 38%, chainmail 42%, iron 55%, diamond 76%, netherite 84%; chest counts 35% of a set, legs 30%,
     * helmet 20%, boots 15%. A mod's own material counts as the tier it is closest to (GearPool).
     */
    public static double armorMultiplier(Viewers.Viewer v) {
        v = on(v);
        double cut = tssCut(v.helmet, EquipmentSlot.HEAD, 0.20) + tssCut(v.armor, EquipmentSlot.CHEST, 0.35)
                + tssCut(v.legs, EquipmentSlot.LEGS, 0.30) + tssCut(v.boots, EquipmentSlot.FEET, 0.15);
        return 1.0 - Math.min(0.84, cut);
    }

    private static double tssCut(ItemStack s, EquipmentSlot slot, double share) {
        if (s == null || s.isEmpty() || !(s.getItem() instanceof ArmorItem)) return 0;
        return share * switch (GearPool.tier(s)) {
            case NETHERITE -> 0.84;
            case DIAMOND -> 0.76;
            case IRON -> 0.55;
            case CHAIN -> 0.42;
            case GOLD -> 0.38;
            case LEATHER -> 0.25;
        };
    }

    /** The same ladder squeezed so a full netherite set cuts cfg.armorMaxCut instead of 84% (armor is cheap now). */
    public static double armorMultiplier(Viewers.Viewer v, ArenaConfig cfg) {
        return 1.0 - (1.0 - armorMultiplier(v)) * Math.max(0, Math.min(0.95, cfg.armorMaxCut)) / 0.84;
    }

    /** Enchantments count in the arena: +6% damage per Sharpness level, +5% per Fire Aspect level. */
    public static double enchantMultiplier(ItemStack s) {
        if (s == null || s.isEmpty()) return 1;
        double m = 1;
        for (var e : s.getEnchantments().entrySet()) {
            if (e.getKey().is(net.minecraft.world.item.enchantment.Enchantments.SHARPNESS)) m += 0.06 * e.getIntValue();
            else if (e.getKey().is(net.minecraft.world.item.enchantment.Enchantments.FIRE_ASPECT)) m += 0.05 * e.getIntValue();
        }
        return m;
    }

    /** How good a weapon is, enchantments included (so a plain weapon doesn't replace a better enchanted one). */
    static double weaponPower(ItemStack s) { return attackDamage(s) * enchantMultiplier(s); }

    /** The Galaxy's weapon: a random netherite weapon with Sharpness III-V and two or three more enchantments. */
    public static ItemStack galaxyWeapon(net.minecraft.core.RegistryAccess access, java.util.Random r) {
        List<Item> pool = new java.util.ArrayList<>();
        for (Item it : weapons()) if (BuiltInRegistries.ITEM.getKey(it).getPath().contains("netherite")) pool.add(it);
        ItemStack s = new ItemStack(pool.isEmpty() ? Items.NETHERITE_SWORD : GearPool.draw(pool, ClayArena.config(), r));
        var reg = access.lookupOrThrow(net.minecraft.core.registries.Registries.ENCHANTMENT);
        s.enchant(reg.getOrThrow(net.minecraft.world.item.enchantment.Enchantments.SHARPNESS), 3 + r.nextInt(3));
        var extra = new java.util.ArrayList<>(List.of(net.minecraft.world.item.enchantment.Enchantments.FIRE_ASPECT,
                net.minecraft.world.item.enchantment.Enchantments.KNOCKBACK, net.minecraft.world.item.enchantment.Enchantments.LOOTING,
                net.minecraft.world.item.enchantment.Enchantments.SWEEPING_EDGE, net.minecraft.world.item.enchantment.Enchantments.UNBREAKING));
        java.util.Collections.shuffle(extra, r);
        int n = 2 + r.nextInt(2);
        for (int i = 0; i < n; i++) {
            var h = reg.getOrThrow(extra.get(i));
            s.enchant(h, 1 + r.nextInt(h.value().getMaxLevel()));
        }
        return s;
    }

    /** The armor slot an armor item goes in (chest when unknown). */
    public static EquipmentSlot slot(ItemStack s) {
        return s.getItem() instanceof ArmorItem a ? a.getEquipmentSlot() : EquipmentSlot.CHEST;
    }

    public static ItemStack piece(Viewers.Viewer v, EquipmentSlot slot) {
        return switch (slot) {
            case HEAD -> v.helmet;
            case LEGS -> v.legs;
            case FEET -> v.boots;
            default -> v.armor;
        };
    }

    public static void setPiece(Viewers.Viewer v, EquipmentSlot slot, ItemStack s) {
        ItemStack old = piece(v, slot);
        s = MagicGuard.taken(v, old, s);
        if (!s.isEmpty() && !old.isEmpty()) v.keep(MagicGuard.bare(old)); // its books are on the new one
        switch (slot) {
            case HEAD -> v.helmet = s;
            case LEGS -> v.legs = s;
            case FEET -> v.boots = s;
            default -> v.armor = s;
        }
    }

    /** The helmet, leggings and boots that go with a chestplate id ("x:iron_chestplate" -> "x:iron_helmet", ...). */
    static void matchingSet(Viewers.Viewer v, String chestId) {
        if (chestId == null || !chestId.endsWith("_chestplate")) return;
        String base = chestId.substring(0, chestId.length() - "_chestplate".length());
        String[][] parts = {{"_helmet", "HEAD"}, {"_leggings", "LEGS"}, {"_boots", "FEET"}};
        for (String[] p : parts) {
            ItemStack s = stack(base + p[0]);
            EquipmentSlot slot = EquipmentSlot.valueOf(p[1]);
            if (!s.isEmpty() && armorValue(s) > armorValue(piece(v, slot))) setPiece(v, slot, s);
        }
    }

    // ---- stick tiers: sticks combine into build wands, each tier simply hits harder ----

    private static final String STICKS = "clayarena_sticks";

    /** The tier this many sticks make (0 = the plain stick). */
    static int stickTier(int sticks, ArenaConfig cfg) {
        int t = 0;
        for (int n = sticks, need = Math.max(2, cfg.sticksToCombine); n >= need && t < cfg.stickTiers.size(); n /= need) t++;
        return t;
    }

    /** This many sticks as one item: the tier they make, which remembers how many went into it. */
    static ItemStack stickFor(int sticks, ArenaConfig cfg) {
        int t = stickTier(sticks, cfg);
        if (t == 0 && sticks <= 1) return new ItemStack(Items.STICK);
        ItemStack s = t == 0 ? new ItemStack(Items.STICK) : stack(cfg.stickTiers.get(t - 1).item);
        if (s.isEmpty()) s = new ItemStack(Items.STICK); // the wand mod is missing: a plain stick that hits as hard
        net.minecraft.nbt.CompoundTag tag = new net.minecraft.nbt.CompoundTag();
        tag.putInt(STICKS, sticks);
        s.set(net.minecraft.core.component.DataComponents.CUSTOM_DATA, net.minecraft.world.item.component.CustomData.of(tag));
        if (t > 0) s.set(net.minecraft.core.component.DataComponents.ATTRIBUTE_MODIFIERS, net.minecraft.world.item.component.ItemAttributeModifiers.builder()
                .add(Attributes.ATTACK_DAMAGE, new net.minecraft.world.entity.ai.attributes.AttributeModifier(Item.BASE_ATTACK_DAMAGE_ID,
                        cfg.stickTiers.get(t - 1).damage, net.minecraft.world.entity.ai.attributes.AttributeModifier.Operation.ADD_VALUE),
                        net.minecraft.world.entity.EquipmentSlotGroup.MAINHAND).build());
        if (MagicGuard.stick(sticks, cfg) > 0) {
            s.set(net.minecraft.core.component.DataComponents.ENCHANTMENT_GLINT_OVERRIDE, true);
            s.set(net.minecraft.core.component.DataComponents.CUSTOM_NAME, net.minecraft.network.chat.Component.literal("Enchanted Stick").withStyle(net.minecraft.ChatFormatting.LIGHT_PURPLE));
        }
        return s;
    }

    /** How many sticks an item is worth; 0 = not a stick. */
    static int sticksIn(ItemStack s, ArenaConfig cfg) {
        if (s == null || s.isEmpty()) return 0;
        var cd = s.get(net.minecraft.core.component.DataComponents.CUSTOM_DATA);
        if (cd != null && cd.copyTag().contains(STICKS)) return cd.copyTag().getInt(STICKS) * s.getCount();
        if (s.is(Items.STICK)) return s.getCount();
        String id = BuiltInRegistries.ITEM.getKey(s.getItem()).toString();
        int worth = 1;
        for (ArenaConfig.StickTier t : cfg.stickTiers) {
            worth *= Math.max(2, cfg.sticksToCombine);
            if (id.equals(t.item)) return worth * s.getCount(); // a wand from a gift barrel or creative
        }
        return 0;
    }

    /** What a weapon really does in a fight. */
    static double damage(ItemStack s, ArenaConfig cfg) {
        return weaponMultiplier(s, cfg) * enchantMultiplier(s) * cfg.weaponProfile(BuiltInRegistries.ITEM.getKey(s.getItem()).toString()).damageMultiplier;
    }

    /** A new weapon in the hand; a real one it held before goes in the bag (sticks are counted, not carried). */
    static void hold(Viewers.Viewer v, ItemStack s) {
        if (!v.weapon.isEmpty() && sticksIn(v.weapon, ClayArena.config()) == 0) v.keep(v.weapon);
        v.weapon = s;
    }

    /** Puts the viewer's stick in their hand, unless they hold a real weapon that hits harder. */
    static void holdStick(Viewers.Viewer v, ArenaConfig cfg) {
        ItemStack s = stickFor(v.sticks, cfg);
        if (v.weapon.isEmpty() || sticksIn(v.weapon, cfg) > 0 || damage(s, cfg) > damage(v.weapon, cfg)) hold(v, s);
    }

    /** Offers an item to a viewer: put on if it beats what they have. Whatever is not worn goes in the bag. Returns true if it was an upgrade. */
    public static boolean offer(Viewers.Viewer v, ItemStack s, ArenaConfig cfg) {
        boolean up = wear(v, s, cfg);
        if (!up) v.keep(s);
        else if (s.getCount() > 1) v.keep(s.copyWithCount(s.getCount() - 1));
        return up;
    }

    private static boolean wear(Viewers.Viewer v, ItemStack s, ArenaConfig cfg) {
        switch (kind(s)) {
            case WEAPON -> {
                if (sticksIn(v.weapon, cfg) > 0 ? damage(s, cfg) > damage(v.weapon, cfg) : weaponPower(s) > weaponPower(v.weapon)) {
                    hold(v, s.copyWithCount(1));
                    return true;
                }
            }
            case ARMOR -> {
                EquipmentSlot slot = slot(s);
                if (armorValue(s) > armorValue(piece(v, slot))) {
                    setPiece(v, slot, s.copyWithCount(1));
                    return true;
                }
            }
            case SHIELD -> {
                if (v.shield.isEmpty()) {
                    v.shield = s.copyWithCount(1);
                    return true;
                }
            }
            default -> { }
        }
        return false;
    }

    /** Moves a viewer up a ladder of items (gift gear). Only items that exist are used. */
    public static boolean up(Viewers.Viewer v, Kind kind, int levels, List<String> ladder) {
        if (ladder == null || ladder.isEmpty() || levels <= 0) return false;
        ItemStack current = kind == Kind.WEAPON ? v.weapon : v.armor;
        double have = kind == Kind.WEAPON ? attackDamage(current) : armorValue(current);
        // where they stand on the ladder: the last rung that is not better than what they have
        int at = -1;
        for (int i = 0; i < ladder.size(); i++) {
            ItemStack rung = stack(ladder.get(i));
            if (rung.isEmpty()) continue;
            double val = kind == Kind.WEAPON ? attackDamage(rung) : armorValue(rung);
            if (val <= have + 1e-6) at = i;
        }
        int target = Math.min(ladder.size() - 1, at + levels);
        for (int i = target; i > at; i--) {
            ItemStack rung = stack(ladder.get(i));
            if (rung.isEmpty()) continue;
            if (kind == Kind.WEAPON) hold(v, rung);
            else {
                setPiece(v, EquipmentSlot.CHEST, rung);
                matchingSet(v, ladder.get(i)); // a full suit of that material, not just the chestplate
            }
            return true;
        }
        return false;
    }

    private static List<Item> weaponPool;

    /** Every weapon in the pack (vanilla, Epic Knights, ...): items that deal attack damage, minus digging tools. */
    public static List<Item> weapons() {
        if (weaponPool != null) return weaponPool;
        java.util.List<Item> l = new java.util.ArrayList<>();
        for (Item it : BuiltInRegistries.ITEM) {
            if (BuiltInRegistries.ITEM.getKey(it).getNamespace().equals("epicfight")) continue; // gone for good if that mod ever goes: never a viewer's gift
            String p = BuiltInRegistries.ITEM.getKey(it).getPath();
            if (p.contains("pickaxe") || p.contains("shovel") || p.endsWith("_hoe") || p.contains("spawn_egg")) continue;
            ItemStack s = new ItemStack(it);
            if (it instanceof ArmorItem || it instanceof ShieldItem || attackDamage(s) <= 0) continue;
            if (BetterCombat.present() && BetterCombat.range(s) <= 0) {
                ClayArena.LOGGER.info("Clay Arena: not a gift weapon: {} (no Better Combat reach)", BuiltInRegistries.ITEM.getKey(it));
                continue;
            }
            l.add(it);
        }
        l.sort(java.util.Comparator.comparingDouble(i -> attackDamage(new ItemStack(i))));
        if (!l.isEmpty()) weaponPool = l;
        return l;
    }

    /** A gift weapon: a random weapon from the whole pack that beats the current one by about this many steps. */
    public static boolean randomWeapon(Viewers.Viewer v, int levels, java.util.Random r) {
        List<Item> pool = weapons();
        double have = weaponPower(v.weapon);
        double top = have + 1.5 * Math.max(1, levels) + 0.5;
        java.util.List<Item> fit = new java.util.ArrayList<>();
        for (Item it : pool) {
            double d = attackDamage(new ItemStack(it));
            if (d > have + 1e-6 && d <= top && it != v.weapon.getItem()) fit.add(it);
        }
        if (fit.isEmpty()) {
            for (Item it : pool) {
                if (attackDamage(new ItemStack(it)) > have + 1e-6) fit.add(it);
                if (fit.size() >= 8) break;
            }
        }
        if (fit.isEmpty()) return false;
        hold(v, new ItemStack(GearPool.draw(fit, ClayArena.config(), r)));
        return true;
    }

    /** A gift armor piece: ONE piece (helmet, chest, legs or boots) moved up the material ladder, from any mod's gear of that tier. */
    public static boolean armorPiece(Viewers.Viewer v, int levels, List<String> ladder, java.util.Random r) {
        if (ladder == null || ladder.isEmpty()) return false;
        ArenaConfig cfg = ClayArena.config();
        java.util.List<EquipmentSlot> slots = new java.util.ArrayList<>(List.of(EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET));
        java.util.Collections.shuffle(slots, r);
        for (EquipmentSlot slot : slots) {
            java.util.List<ItemStack> rungs = new java.util.ArrayList<>();
            for (String id : ladder) {
                ItemStack s = stack(forSlot(id, slot));
                if (!s.isEmpty()) rungs.add(s);
            }
            if (rungs.isEmpty()) continue;
            double have = armorValue(piece(v, slot));
            int at = -1;
            for (int i = 0; i < rungs.size(); i++) if (armorValue(rungs.get(i)) <= have + 1e-6) at = i;
            int target = Math.min(rungs.size() - 1, at + Math.max(1, levels));
            if (target > at) {
                // tiers worth the same for this slot (gold, chain and iron helmets) take turns, else some would never be given
                java.util.List<ItemStack> same = new java.util.ArrayList<>();
                for (ItemStack s : rungs) if (Math.abs(armorValue(s) - armorValue(rungs.get(target))) < 1e-6) same.add(s);
                setPiece(v, slot, GearPool.armor(v, GearPool.tier(same.get(r.nextInt(same.size()))), slot, cfg, r));
                return true;
            }
        }
        return false;
    }

    /** A gift shield as good as the best armor on this ladder: from any mod. Replaces one of a lower tier. */
    public static boolean shield(Viewers.Viewer v, List<String> ladder, java.util.Random r) {
        ArenaConfig cfg = ClayArena.config();
        GearPool.Tier t = ladder == null || ladder.isEmpty() ? GearPool.Tier.IRON : GearPool.tier(stack(ladder.get(ladder.size() - 1)));
        ItemStack s = GearPool.shield(t, cfg, r);
        if (s.isEmpty() || !v.shield.isEmpty() && GearPool.tier(s).ordinal() <= GearPool.tier(v.shield).ordinal()) return false;
        ItemStack old = v.shield;
        v.shield = MagicGuard.moved(old, s);
        if (!old.isEmpty()) v.keep(MagicGuard.tag(old) > MagicGuard.tag(s) ? MagicGuard.bare(old) : old);
        return true;
    }

    /** "x:iron_chestplate" for the slot: x:iron_helmet / _leggings / _boots. */
    private static String forSlot(String chestId, EquipmentSlot slot) {
        if (chestId == null || !chestId.endsWith("_chestplate")) return slot == EquipmentSlot.CHEST ? chestId : null;
        String base = chestId.substring(0, chestId.length() - "_chestplate".length());
        return switch (slot) {
            case HEAD -> base + "_helmet";
            case LEGS -> base + "_leggings";
            case FEET -> base + "_boots";
            default -> chestId;
        };
    }

    public static ItemStack stack(String id) {
        if (id == null || id.isBlank()) return ItemStack.EMPTY;
        ResourceLocation rl = ResourceLocation.tryParse(id);
        if (rl == null || !BuiltInRegistries.ITEM.containsKey(rl)) return ItemStack.EMPTY;
        Item item = BuiltInRegistries.ITEM.get(rl);
        return new ItemStack(item);
    }
}
