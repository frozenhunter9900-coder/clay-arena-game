package com.clayarena;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.mojang.serialization.JsonOps;
import net.minecraft.core.HolderLookup;
import net.minecraft.resources.RegistryOps;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import java.util.List;
import java.util.Locale;

/**
 * What a soldier owns, outside the fight: everything it has as JSON for ViewerStore, so it survives a
 * restart, and one line for each thing on what it does, for the Discord app. Server thread only.
 */
final class Goods {
    private Goods() {}

    private static final Gson GSON = new Gson();

    /** One thing a soldier has. id: stays the same as long as it is the same thing. take: it loses it. */
    record Thing(String id, String name, String about, boolean worn, ItemStack stack, Runnable take) {}

    static String id(String place, ItemStack s) { return place + "-" + Integer.toHexString(ItemStack.hashItemAndComponents(s)); }

    // ---- saved and back ---------------------------------------------------------------------------------------------

    private static void put(JsonObject o, String k, ItemStack s, RegistryOps<JsonElement> ops) {
        if (s.isEmpty()) return;
        ItemStack.CODEC.encodeStart(ops, s).resultOrPartial(e -> ClayArena.LOGGER.warn("Clay Arena: cannot save {}: {}", s, e)).ifPresent(j -> o.add(k, j));
    }

    private static final java.util.Set<String> LISTS = java.util.Set.of("scrolls", "bag");
    private static final java.util.Set<String> ITEMS = java.util.Set.of("weapon", "helmet", "chest", "legs", "boots", "shield", "book", "scrolls", "bag");
    /** Things that could not be read, kept beside the rest because the soldier has something else in that place by now. */
    private static final String UNREAD = "unread";
    /** In the bag from here on, so many: found on a run that was not over (Extraction). */
    private static final String FOUND = "foundInBag";

    /** Half an item (say, without an enchantment that no longer exists) counts as unreadable too: saving it would lose the rest. */
    private static ItemStack read(Viewers.Viewer v, String field, JsonElement j, RegistryOps<JsonElement> ops) {
        if (j == null || j.isJsonNull()) return ItemStack.EMPTY;
        var r = ItemStack.CODEC.parse(ops, j);
        ItemStack s = r.result().orElse(ItemStack.EMPTY);
        if (s.isEmpty()) unread(v, field, j, r.error().map(e -> e.message()).orElse("empty"));
        return s;
    }

    private static void unread(Viewers.Viewer v, String field, JsonElement j, String why) {
        JsonObject o = new JsonObject();
        o.add(field, j.deepCopy());
        v.unread.add(o);
        ClayArena.LOGGER.warn("Clay Arena: cannot read the saved {} of {}, it stays in the file as it is: {}", field, v.name, why);
    }

    /** One saved thing that is not an item: if it is not what it should be, it is kept as it was and the rest still comes back. */
    private static void field(Viewers.Viewer v, JsonObject o, String k, Runnable read) {
        if (!o.has(k)) return;
        try { read.run(); } catch (RuntimeException e) { unread(v, k, o.get(k), e.toString()); }
    }

    /** Puts what could not be read back where it was, or beside it. */
    private static void keepUnread(Viewers.Viewer v, JsonObject o) {
        for (JsonObject u : v.unread) for (var e : u.entrySet()) {
            JsonElement j = e.getValue().deepCopy();
            if (LISTS.contains(e.getKey())) {
                if (!o.has(e.getKey())) o.add(e.getKey(), new JsonArray());
                o.getAsJsonArray(e.getKey()).add(j);
            } else if (!o.has(e.getKey()) && !e.getKey().equals(UNREAD)) o.add(e.getKey(), j);
            else {
                if (!o.has(UNREAD)) o.add(UNREAD, new JsonArray());
                JsonObject one = new JsonObject();
                one.add(e.getKey(), j);
                o.getAsJsonArray(UNREAD).add(one);
            }
        }
    }

    private static JsonArray list(List<ItemStack> l, RegistryOps<JsonElement> ops) {
        JsonArray a = new JsonArray();
        for (ItemStack s : l) {
            JsonObject o = new JsonObject();
            put(o, "item", s, ops);
            if (o.has("item")) a.add(o.get("item"));
        }
        return a;
    }

    private static void number(JsonObject o, String k, double value, double normal) { if (Math.abs(value - normal) > 1e-9) o.addProperty(k, value); }

    private static double number(JsonObject o, String k, double normal) { return o.has(k) ? o.get(k).getAsDouble() : normal; }

    /** Everything the soldier has. health: what it carries out of its last fight, or has in this one (-1 = fresh). */
    static JsonObject write(Viewers.Viewer v, double health, HolderLookup.Provider reg) {
        RegistryOps<JsonElement> ops = reg.createSerializationContext(JsonOps.INSTANCE);
        JsonObject o = new JsonObject();
        if (!v.weapon.is(Items.STICK)) put(o, "weapon", v.weapon, ops);
        put(o, "helmet", v.helmet, ops);
        put(o, "chest", v.armor, ops);
        put(o, "legs", v.legs, ops);
        put(o, "boots", v.boots, ops);
        put(o, "shield", v.shield, ops);
        put(o, "book", v.book, ops);
        if (!v.scrolls.isEmpty()) o.add("scrolls", list(v.scrolls, ops));
        if (!v.bag.isEmpty() || !v.found.isEmpty()) {
            JsonArray bag = list(v.bag, ops), found = list(v.found, ops);
            if (!found.isEmpty()) o.add(FOUND, GSON.toJsonTree(new int[]{bag.size(), found.size()})); // which of them; an older version of the mod just finds them in the bag
            bag.addAll(found);
            o.add("bag", bag);
        }
        if (!v.kit.isEmpty()) o.add("abilities", GSON.toJsonTree(v.kit.values()));
        if (!v.bankedTiers.isEmpty()) o.add("waiting", GSON.toJsonTree(v.bankedTiers));
        if (v.galaxyAura) o.addProperty("galaxy", true);
        if (v.firstBoost) o.addProperty("firstBoost", true);
        number(o, "multiplier", v.tapBoost, 1);
        number(o, "power", v.strength, 0);
        number(o, "sticks", v.sticks, 1);
        number(o, "health", health, -1);
        number(o, "bankedHealth", v.bankedHealth, 0);
        number(o, "giftHealth", v.giftHealth, 0);
        number(o, "roseHealth", v.roseHealth, 0);
        number(o, "smallCoins", v.smallCoins, 0);
        keepUnread(v, o);
        return o;
    }

    static void restore(Viewers.Viewer v, JsonObject o, HolderLookup.Provider reg) {
        RegistryOps<JsonElement> ops = reg.createSerializationContext(JsonOps.INSTANCE);
        v.unread.clear();
        ItemStack w = read(v, "weapon", o.get("weapon"), ops);
        if (!w.isEmpty()) v.weapon = w;
        v.helmet = read(v, "helmet", o.get("helmet"), ops);
        v.armor = read(v, "chest", o.get("chest"), ops);
        v.legs = read(v, "legs", o.get("legs"), ops);
        v.boots = read(v, "boots", o.get("boots"), ops);
        v.shield = read(v, "shield", o.get("shield"), ops);
        v.book = read(v, "book", o.get("book"), ops);
        v.scrolls.clear();
        v.bag.clear();
        v.found.clear();
        v.kit.clear();
        int[] found = found(o);
        v.bankedTiers.clear();
        for (String k : List.of("scrolls", "bag")) {
            List<ItemStack> to = k.equals("bag") ? v.bag : v.scrolls;
            if (o.has(k) && !o.get(k).isJsonArray()) {
                unread(v, UNREAD, o.get(k), "not a list");
            } else if (o.has(k)) {
                int i = 0;
                for (JsonElement e : o.getAsJsonArray(k)) {
                    ItemStack s = read(v, k, e, ops);
                    boolean run = to == v.bag && i >= found[0] && i < found[0] + found[1];
                    i++;
                    if (!s.isEmpty()) (run ? v.found : to).add(s);
                }
            }
        }
        field(v, o, "abilities", () -> { for (ArenaConfig.Effect fx : List.of(GSON.fromJson(o.get("abilities"), ArenaConfig.Effect[].class))) v.kit.put(fx.type, fx); });
        field(v, o, "waiting", () -> v.bankedTiers.addAll(List.of(GSON.fromJson(o.get("waiting"), ArenaConfig.Tier[].class))));
        v.galaxyAura = o.has("galaxy");
        v.firstBoost = o.has("firstBoost");
        v.tapBoost = 1;
        v.strength = v.bankedHealth = v.giftHealth = v.roseHealth = 0;
        v.carriedHealth = -1;
        v.smallCoins = 0;
        v.sticks = 1;
        field(v, o, "multiplier", () -> v.tapBoost = Math.max(1, Num.ok(number(o, "multiplier", 1), 1)));
        field(v, o, "power", () -> v.strength = Num.ok(number(o, "power", 0), 0));
        field(v, o, "health", () -> v.carriedHealth = Num.ok(number(o, "health", -1), -1));
        field(v, o, "bankedHealth", () -> v.bankedHealth = Num.ok(number(o, "bankedHealth", 0), 0));
        field(v, o, "giftHealth", () -> v.giftHealth = Num.ok(number(o, "giftHealth", 0), 0));
        field(v, o, "roseHealth", () -> v.roseHealth = Num.ok(number(o, "roseHealth", 0), 0));
        field(v, o, "smallCoins", () -> v.smallCoins = (long) number(o, "smallCoins", 0));
        field(v, o, "sticks", () -> v.sticks = Math.max(1, (int) number(o, "sticks", 1)));
        // from an earlier time without its mod: back in its place, or in the bag if something else is there by now
        if (o.has(UNREAD) && !o.get(UNREAD).isJsonArray()) unread(v, UNREAD, o.get(UNREAD), "not a list");
        else if (o.has(UNREAD)) for (JsonElement x : o.getAsJsonArray(UNREAD)) {
            if (!x.isJsonObject()) { unread(v, UNREAD, x, "not a thing"); continue; }
            for (var e : x.getAsJsonObject().entrySet()) {
                if (!ITEMS.contains(e.getKey())) { unread(v, e.getKey(), e.getValue(), "still not readable"); continue; }
                ItemStack s = read(v, e.getKey(), e.getValue(), ops);
                if (!s.isEmpty() && !place(v, e.getKey(), s)) v.bag.add(s);
            }
        }
        Gear.holdStick(v, ClayArena.config());
    }

    private static int[] found(JsonObject o) {
        try {
            int[] f = o.has(FOUND) ? GSON.fromJson(o.get(FOUND), int[].class) : null;
            return f == null || f.length != 2 ? new int[2] : f;
        } catch (RuntimeException e) { // then it all stays in the bag
            return new int[2];
        }
    }

    /** Into its own place if that is free. */
    private static boolean place(Viewers.Viewer v, String field, ItemStack s) {
        switch (field) {
            case "weapon" -> { if (!v.weapon.isEmpty() && !v.weapon.is(Items.STICK)) return false; v.weapon = s; }
            case "helmet" -> { if (!v.helmet.isEmpty()) return false; v.helmet = s; }
            case "chest" -> { if (!v.armor.isEmpty()) return false; v.armor = s; }
            case "legs" -> { if (!v.legs.isEmpty()) return false; v.legs = s; }
            case "boots" -> { if (!v.boots.isEmpty()) return false; v.boots = s; }
            case "shield" -> { if (!v.shield.isEmpty()) return false; v.shield = s; }
            case "book" -> { if (!v.book.isEmpty()) return false; v.book = s; }
            case "scrolls" -> v.scrolls.add(s);
            default -> { return false; }
        }
        return true;
    }

    // ---- what things do ---------------------------------------------------------------------------------------------

    private static String n(double x) { return Match.times(x); }

    private static String percent(double x) { return Math.round(x * 100) + "%"; }

    static String weapon(ItemStack s, ArenaConfig cfg) {
        StringBuilder b = new StringBuilder(n(Gear.attackDamage(s))).append(" attack damage, ").append(n(Gear.attackSpeed(s, cfg.defaultAttackSpeed))).append(" swings a second.");
        for (var e : s.getEnchantments().entrySet()) b.append(' ').append(net.minecraft.world.item.enchantment.Enchantment.getFullname(e.getKey(), e.getIntValue()).getString()).append('.');
        int magic = Gear.sticksIn(s, cfg) > 0 ? MagicGuard.stick(Gear.sticksIn(s, cfg), cfg) : s.isEnchanted() ? cfg.enchantedGearMagic : 0;
        if (magic > 0) b.append(' ').append(MagicGuard.about(magic, cfg));
        return b.toString();
    }

    static String armor(ItemStack s, ArenaConfig cfg) {
        Viewers.Viewer only = new Viewers.Viewer("", "", "");
        Gear.setPiece(only, Gear.slot(s), s);
        return "Takes " + percent(1 - Gear.armorMultiplier(only, cfg)) + " off every hit." + (MagicGuard.tag(s) > 0 ? " " + MagicGuard.aboutWorn(MagicGuard.tag(s), cfg) : "");
    }

    static String shield(ArenaConfig cfg) {
        return percent(cfg.shieldBlockBonus) + " more chance to block, and a blocked hit does " + percent(cfg.shieldBlockDamage) + " of its damage instead of " + percent(cfg.weaponBlockDamage) + ".";
    }

    static String shield(ItemStack s, ArenaConfig cfg) {
        int magic = Math.min(MagicGuard.MAX, MagicGuard.tag(s) + (s.isEnchanted() ? cfg.enchantedGearMagic : 0));
        return shield(cfg) + (magic > 0 ? " " + MagicGuard.about(magic, cfg) : "");
    }

    /** An ability token (Match.token), by its type. */
    static String ability(String type, double amount, double seconds, ArenaConfig cfg) {
        return switch (type) {
            case "damage_buff" -> "x" + n(amount) + " damage for " + n(seconds) + " seconds, once every fight.";
            case "guard_buff" -> percent(amount) + " more chance to block for " + n(seconds) + " seconds, once every fight.";
            case "unblockable" -> (amount >= 2 ? n(amount) + " swings" : "One swing") + " every fight that goes right through a block.";
            case "giant" -> "Grows to x" + n(amount) + " size for " + n(seconds) + " seconds, once every fight.";
            case "tap_boost" -> "Every like counts x" + n(amount) + ". Whoever gets it adds it to their own.";
            case "max_health" -> n(amount) + " health.";
            case "overheal" -> n(amount) + " health on top of the normal " + n(cfg.fighterMaxHealth) + ".";
            case "galaxy" -> "More damage and " + percent(cfg.galaxySpeedLevel * cfg.galaxySpeedPerLevel) + " faster footwork until the soldier falls.";
            default -> "Drops when the soldier falls.";
        };
    }

    static String about(ItemStack s, ArenaConfig cfg) {
        switch (Gear.kind(s)) {
            case WEAPON -> { return weapon(s, cfg); }
            case ARMOR -> { return armor(s, cfg); }
            case SHIELD -> { return shield(s, cfg); }
            default -> { }
        }
        if (MagicGuard.isBook(s) && MagicGuard.tag(s) > 0) return MagicGuard.about(MagicGuard.tag(s), cfg) + " Goes on the soldier's shield. With a full shield or none it goes on the armor: more dodged spells and a small barrier.";
        var cd = s.get(net.minecraft.core.component.DataComponents.CUSTOM_DATA);
        if (cd == null || !cd.copyTag().contains("clayarena_fx")) return "Drops when the soldier falls.";
        var t = cd.copyTag();
        return ability(t.getString("clayarena_fx").toLowerCase(Locale.ROOT), t.getDouble("amount"), t.getDouble("seconds"), cfg);
    }

    /** The gift settings the Discord shop is worked out from: prices are never written down twice. */
    static JsonObject shop(ArenaConfig c) {
        JsonObject o = new JsonObject();
        o.add("tiers", GSON.toJsonTree(c.tiers));
        o.add("giftPowers", GSON.toJsonTree(c.giftPowers));
        o.add("gifts", GSON.toJsonTree(GiftBarrels.catalog()));
        o.add("scrollGifts", GSON.toJsonTree(c.scrollGifts));
        o.add("galaxyWords", GSON.toJsonTree(c.galaxyWords));
        o.addProperty("bookGift", c.bookGift);
        o.addProperty("scrollFromCoins", c.scrollFromCoins);
        o.addProperty("smallGiftArmorCoins", c.smallGiftArmorCoins);
        o.addProperty("healthPerRose", c.healthPerRose);
        o.addProperty("fighterMaxHealth", c.fighterMaxHealth);
        o.addProperty("boostFirstCoin", c.boostFirstCoin);
        o.addProperty("boostPerCoin", c.boostPerCoin);
        if (c.boostMost > 0) o.addProperty("boostCap", c.boostMost);
        o.addProperty("galaxySpeedLevel", c.galaxySpeedLevel);
        o.addProperty("galaxySpeedPerLevel", c.galaxySpeedPerLevel);
        return o;
    }
}
