package com.clayarena;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.item.ArmorItem;
import net.minecraft.world.item.ArmorMaterials;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ShieldItem;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

/**
 * Armor and shields from every mod in the pack, sorted by how strong they are (gifts should give plenty of
 * different mods' gear, drawn at random from a pool such as iron, diamond or netherite). Every piece of a tier protects
 * the same in the arena, so what a gift draws changes the looks, never the value of the gift. Server thread only.
 */
@net.neoforged.fml.common.EventBusSubscriber(modid = "clayarena")
final class GearPool {
    private GearPool() {}

    /** Weakest first, like cfg.armorLadder. */
    enum Tier {
        LEATHER, GOLD, CHAIN, IRON, DIAMOND, NETHERITE;

        static Tier at(int i) { return values()[Math.max(0, Math.min(values().length - 1, i))]; }
    }

    private static final EquipmentSlot[] SLOTS = {EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET};
    private static final String[] PARTS = {"helmet", "chestplate", "leggings", "boots"};
    private static final String[] VANILLA = {"leather", "golden", "chainmail", "iron", "diamond", "netherite"};

    private static final Map<Item, Tier> TIERS = new IdentityHashMap<>();
    private static final Map<EquipmentSlot, Map<Tier, List<Item>>> ARMOR = new HashMap<>();
    private static final Map<Tier, List<Item>> SHIELDS = new HashMap<>();
    private static List<String> builtFor;
    private static Map<String, String> sortedFor;

    private static String path(Item it) { return BuiltInRegistries.ITEM.getKey(it).getPath(); }

    static String mod(Item it) { return BuiltInRegistries.ITEM.getKey(it).getNamespace(); }

    /** The plain Minecraft piece of a tier: what every other piece of that tier counts as. */
    static ItemStack plain(Tier t, EquipmentSlot slot) {
        for (int i = 0; i < SLOTS.length; i++) if (SLOTS[i] == slot) return Gear.stack("minecraft:" + VANILLA[t.ordinal()] + "_" + PARTS[i]);
        return ItemStack.EMPTY;
    }

    static double points(ItemStack s) {
        if (s.isEmpty() || !(s.getItem() instanceof ArmorItem a)) return 0;
        return a.getDefense() + a.getToughness() * 0.5;
    }

    /**
     * The piece as a soldier wears it: any mod's looks, with the attributes of the plain piece of its tier. Else a suit's own
     * extra health, speed or attack would come with a cheap gift.
     */
    static ItemStack worn(ItemStack s) {
        ItemStack c = s.copy();
        if (!c.isEmpty() && c.getItem() instanceof ArmorItem && !mod(c.getItem()).equals("minecraft"))
            net.minecraft.world.item.component.CustomData.update(net.minecraft.core.component.DataComponents.CUSTOM_DATA, c, t -> t.putInt(WORN, tier(s).ordinal()));
        return c;
    }

    private static final String WORN = "clayarena_tier";

    /** When the game asks what a worn piece does. Setting it on the item isn't enough: Fantasy Armor writes its own back on every change. */
    @net.neoforged.bus.api.SubscribeEvent(priority = net.neoforged.bus.api.EventPriority.LOWEST)
    static void attributes(net.neoforged.neoforge.event.ItemAttributeModifierEvent e) {
        var data = e.getItemStack().get(net.minecraft.core.component.DataComponents.CUSTOM_DATA);
        if (data == null || !data.contains(WORN) || !(e.getItemStack().getItem() instanceof ArmorItem a)) return;
        e.clearModifiers();
        for (var m : plain(Tier.at(data.copyTag().getInt(WORN)), a.getEquipmentSlot()).getAttributeModifiers().modifiers()) e.addModifier(m.attribute(), m.modifier(), m.slot());
    }

    /** The tier of an armor piece or a shield: by its material, or for a mod's own material by what it protects like. */
    static Tier tier(ItemStack s) {
        fresh();
        Tier t = TIERS.get(s.getItem());
        if (t == null) TIERS.put(s.getItem(), t = find(s.getItem()));
        return t;
    }

    /** Changed settings (/arena reload): everything is sorted again. */
    private static void fresh() {
        ArenaConfig cfg = ClayArena.config();
        if (cfg.gearTiers.equals(sortedFor)) return;
        sortedFor = Map.copyOf(cfg.gearTiers);
        TIERS.clear();
        builtFor = null;
    }

    private static Tier find(Item it) {
        if (it instanceof ArmorItem a) {
            String named = ClayArena.config().gearTiers.get(set(it));
            if (named != null) try {
                return Tier.valueOf(named.toUpperCase(java.util.Locale.ROOT));
            } catch (IllegalArgumentException e) {
                ClayArena.LOGGER.warn("Clay Arena: gearTiers {}: no tier called {}", set(it), named);
            }
            var m = a.getMaterial();
            if (m.is(ArmorMaterials.NETHERITE)) return Tier.NETHERITE;
            if (m.is(ArmorMaterials.DIAMOND)) return Tier.DIAMOND;
            if (m.is(ArmorMaterials.IRON)) return Tier.IRON;
            if (m.is(ArmorMaterials.CHAIN)) return Tier.CHAIN;
            if (m.is(ArmorMaterials.GOLD)) return Tier.GOLD;
            if (m.is(ArmorMaterials.LEATHER) || m.is(ArmorMaterials.TURTLE)) return Tier.LEATHER;
            // a suit is one tier as a whole, or its pieces could never be worn together
            List<Item> suit = suits().getOrDefault(set(it), List.of(it));
            double best = 1e9;
            Tier t = Tier.LEATHER;
            for (Tier x : Tier.values()) {
                double d = 0;
                for (Item p : suit) d += Math.abs(points(plain(x, ((ArmorItem) p).getEquipmentSlot())) - points(new ItemStack(p)));
                if (d < best) { // equally close: the lower one, so a piece is never worth more than it says
                    best = d;
                    t = x;
                }
            }
            return t;
        }
        String p = path(it);
        return p.contains("netherite") ? Tier.NETHERITE : p.contains("diamond") ? Tier.DIAMOND
                : p.contains("gold") ? Tier.GOLD : p.contains("wood") || p.contains("stone") ? Tier.LEATHER
                : p.contains("copper") || p.contains("tin_") || p.contains("bronze") || p.contains("silver") ? Tier.CHAIN : Tier.IRON;
    }

    private static Map<String, List<Item>> suits;

    private static Map<String, List<Item>> suits() {
        if (suits != null) return suits;
        Map<String, List<Item>> m = new HashMap<>();
        for (Item it : BuiltInRegistries.ITEM) if (it instanceof ArmorItem a && a.getEquipmentSlot().getType() == EquipmentSlot.Type.HUMANOID_ARMOR)
            m.computeIfAbsent(set(it), k -> new ArrayList<>()).add(it);
        return suits = m;
    }

    private static boolean left(Item it, List<String> out) {
        String id = BuiltInRegistries.ITEM.getKey(it).toString();
        for (String o : out) if (!o.isBlank() && (o.endsWith("*") ? id.startsWith(o.substring(0, o.length() - 1)) : id.equals(o))) return true;
        return false;
    }

    private static void build(ArenaConfig cfg) {
        fresh();
        if (cfg.gearLeftOut.equals(builtFor)) return;
        ARMOR.clear();
        SHIELDS.clear();
        Map<String, Integer> count = new java.util.TreeMap<>();
        for (Item it : BuiltInRegistries.ITEM) {
            boolean shield = it instanceof ShieldItem;
            if (!shield && !(it instanceof ArmorItem) || left(it, cfg.gearLeftOut)) continue;
            ItemStack s = new ItemStack(it);
            Tier t = tier(s);
            if (shield) SHIELDS.computeIfAbsent(t, k -> new ArrayList<>()).add(it);
            else {
                EquipmentSlot slot = ((ArmorItem) it).getEquipmentSlot();
                if (slot.getType() != EquipmentSlot.Type.HUMANOID_ARMOR || points(s) <= 0) continue; // horse armor, plain hats
                ARMOR.computeIfAbsent(slot, k -> new HashMap<>()).computeIfAbsent(t, k -> new ArrayList<>()).add(it);
            }
            count.merge((shield ? "shields " : "armor ") + t.name().toLowerCase() + " " + mod(it), 1, Integer::sum);
        }
        builtFor = List.copyOf(cfg.gearLeftOut);
        ClayArena.LOGGER.info("Clay Arena gift gear: {}", count);
    }

    /** One of these at random: first the mod, then the item, so a mod with hundreds of items doesn't crowd out the others. */
    static Item draw(List<Item> from, ArenaConfig cfg, Random r) {
        if (from == null || from.isEmpty()) return null;
        Map<String, List<Item>> by = new LinkedHashMap<>();
        for (Item it : from) by.computeIfAbsent(mod(it), k -> new ArrayList<>()).add(it);
        List<Item> plain = by.get("minecraft");
        if (plain != null && by.size() > 1) {
            if (r.nextDouble() < cfg.gearPlainChance) return plain.get(r.nextInt(plain.size()));
            by.remove("minecraft");
        }
        // a mod with more to show comes up more often, but far less than by its number of items
        double sum = 0;
        for (List<Item> l : by.values()) sum += Math.sqrt(l.size());
        double roll = r.nextDouble() * sum;
        List<Item> pick = null;
        for (List<Item> l : by.values()) {
            pick = l;
            if ((roll -= Math.sqrt(l.size())) < 0) break;
        }
        return pick.get(r.nextInt(pick.size()));
    }

    /** What belongs together: "x:dragonslayer_helmet" and "x:dragonslayer_boots" are both "x:dragonslayer". */
    private static String set(Item it) {
        String p = path(it);
        int cut = p.lastIndexOf('_');
        return mod(it) + ":" + (cut < 0 ? p : p.substring(0, cut));
    }

    /** An armor piece of this tier for the slot. Often the one that goes with what the soldier already wears. */
    static ItemStack armor(Viewers.Viewer v, Tier t, EquipmentSlot slot, ArenaConfig cfg, Random r) {
        build(cfg);
        List<Item> from = ARMOR.getOrDefault(slot, Map.of()).get(t);
        if (from == null) return plain(t, slot);
        if (v != null && r.nextDouble() < cfg.gearSetChance) {
            List<Item> fits = new ArrayList<>();
            for (EquipmentSlot other : SLOTS) {
                ItemStack worn = Gear.piece(v, other);
                if (other == slot || worn.isEmpty() || mod(worn.getItem()).equals("minecraft")) continue;
                for (Item it : from) if (set(it).equals(set(worn.getItem()))) fits.add(it);
            }
            if (!fits.isEmpty()) return new ItemStack(fits.get(r.nextInt(fits.size())));
        }
        return new ItemStack(draw(from, cfg, r));
    }

    /** A shield of this tier, or of the nearest lower one there is. */
    static ItemStack shield(Tier t, ArenaConfig cfg, Random r) {
        build(cfg);
        for (int i = t.ordinal(); i >= 0; i--) {
            Item it = draw(SHIELDS.get(Tier.at(i)), cfg, r);
            if (it != null) return new ItemStack(it);
        }
        return Gear.stack(cfg.shieldItem);
    }

    private static final String[][] METALS = {{"wood", "gold", "copper_", "tin_"}, {"stone_", "silver_"}, {"iron_", "bronze_"}};

    /** A weapon made of iron or less, from any mod: the lighter materials a bit less often. */
    static ItemStack weapon(ArenaConfig cfg, Random r) {
        int best = Math.max(r.nextInt(3), r.nextInt(3));
        for (int k = best; k >= 0; k--) {
            List<Item> from = new ArrayList<>();
            for (Item it : Gear.weapons()) {
                if (left(it, cfg.gearLeftOut) || mod(it).equals("godwand")) continue;
                for (String m : METALS[k]) if (path(it).startsWith(m)) {
                    from.add(it);
                    break;
                }
            }
            Item it = draw(from, cfg, r);
            if (it != null) return new ItemStack(it);
        }
        return Gear.stack("minecraft:iron_sword");
    }

    /** Everything in the pools, one line each (/arena gear): for checking what gifts can give. */
    static List<String> list(ArenaConfig cfg) {
        build(cfg);
        List<String> out = new ArrayList<>();
        for (EquipmentSlot slot : SLOTS) for (Tier t : Tier.values()) for (Item it : ARMOR.getOrDefault(slot, Map.of()).getOrDefault(t, List.of()))
            out.add(line(slot.getName(), t, it, points(new ItemStack(it))));
        for (Tier t : Tier.values()) for (Item it : SHIELDS.getOrDefault(t, List.of())) out.add(line("shield", t, it, 0));
        for (Item it : Gear.weapons()) out.add(line("weapon", null, it, Gear.attackDamage(new ItemStack(it))));
        return out;
    }

    private static String line(String place, Tier t, Item it, double value) {
        return place + "\t" + (t == null ? "-" : t.name().toLowerCase()) + "\t" + BuiltInRegistries.ITEM.getKey(it) + "\t" + Gear.name(new ItemStack(it)) + "\t" + value;
    }
}
