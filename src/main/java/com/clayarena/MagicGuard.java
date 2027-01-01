package com.clayarena;

import net.minecraft.ChatFormatting;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.component.ItemLore;

import java.util.List;
import java.util.Random;

/**
 * Magic Resistance, 1 to 10: each level takes a tenth off every spell, level 10 stops all of it, and only level 10
 * stops a God Wand spell. It comes from enchanted books (put on the shield, they add up), from the Enchanted Stick, and a
 * little from any other enchanted gear. Kept as the arena's own note on the item, not as a real enchantment: an older
 * version of the mod can still load such a shield, where an unknown enchantment would cost the viewer the item.
 */
final class MagicGuard {
    private MagicGuard() {}

    static final int MAX = 10;
    private static final String TAG = "clayarena_magic";

    /** The level written on a shield or book; 0 = none. */
    static int tag(ItemStack s) {
        var cd = s.get(DataComponents.CUSTOM_DATA);
        if (cd == null) return 0;
        CompoundTag t = cd.copyTag();
        return t.contains(TAG) ? Math.max(0, Math.min(MAX, t.getInt(TAG))) : 0;
    }

    static boolean isBook(ItemStack s) { return s.is(Items.ENCHANTED_BOOK); }

    /** A plain Minecraft book (from a barrel) counts as its best enchantment's level. */
    static int bookLevel(ItemStack s) {
        if (tag(s) > 0) return tag(s);
        int best = 1;
        var in = s.get(DataComponents.STORED_ENCHANTMENTS);
        if (in != null) for (var e : in.entrySet()) best = Math.max(best, e.getIntValue());
        return Math.min(MAX, best);
    }

    private static ItemStack write(ItemStack s, int level) {
        ItemStack out = s.copy();
        CustomData.update(DataComponents.CUSTOM_DATA, out, t -> t.putInt(TAG, level));
        out.set(DataComponents.ENCHANTMENT_GLINT_OVERRIDE, true);
        out.set(DataComponents.LORE, new ItemLore(List.of(Component.literal((Gear.kind(s) == Gear.Kind.ARMOR ? "Magic Dodge " : "Magic Resistance ") + level + " of " + MAX).withStyle(ChatFormatting.LIGHT_PURPLE))));
        return out;
    }

    /** The same shield or armor after its books went to another one. */
    static ItemStack bare(ItemStack s) {
        if (tag(s) == 0) return s;
        ItemStack out = s.copy();
        CustomData.update(DataComponents.CUSTOM_DATA, out, t -> t.remove(TAG));
        out.remove(DataComponents.ENCHANTMENT_GLINT_OVERRIDE);
        out.remove(DataComponents.LORE);
        return out;
    }

    static ItemStack book(int level) {
        ItemStack s = write(new ItemStack(Items.ENCHANTED_BOOK), Math.max(1, Math.min(MAX, level)));
        s.set(DataComponents.CUSTOM_NAME, Component.literal("Magic Resistance " + tag(s) + " Book").withStyle(ChatFormatting.LIGHT_PURPLE));
        return s;
    }

    /** Half of the books are level 1, a quarter level 2, and so on. */
    static ItemStack randomBook(Random r) {
        int lv = 1;
        while (lv < MAX && r.nextBoolean()) lv++;
        return book(lv);
    }

    /** What the Enchanted Stick gives: 3, and one more each time the sticks in it double. */
    static int stick(int sticks, ArenaConfig cfg) {
        if (cfg.enchantedStick <= 0 || sticks < cfg.enchantedStick) return 0;
        int lv = 3;
        for (long n = 2L * cfg.enchantedStick; n <= sticks && lv < MAX; n *= 2) lv++;
        return lv;
    }

    /** Everything a soldier wears and holds together. */
    static int level(Viewers.Viewer v, ArenaConfig cfg) {
        v = Gear.on(v);
        int lv = tag(v.shield);
        if (Gear.sticksIn(v.weapon, cfg) > 0) lv += stick(v.sticks, cfg);
        for (ItemStack s : new ItemStack[]{v.weapon, v.helmet, v.armor, v.legs, v.boots, v.shield}) if (s.isEnchanted()) lv += Math.max(0, cfg.enchantedGearMagic);
        return Math.min(MAX, lv);
    }

    private static final net.minecraft.world.entity.EquipmentSlot[] WORN = {net.minecraft.world.entity.EquipmentSlot.CHEST, net.minecraft.world.entity.EquipmentSlot.HEAD,
            net.minecraft.world.entity.EquipmentSlot.LEGS, net.minecraft.world.entity.EquipmentSlot.FEET};

    /** The books on the armor, all pieces together: they make it dodge spells more often and give it a small barrier. */
    static int worn(Viewers.Viewer v) {
        int lv = 0;
        for (var slot : WORN) lv += tag(Gear.piece(v, slot));
        return Math.min(MAX, lv);
    }

    /** The piece the next book goes on: the first one worn, from the chestplate down. */
    private static net.minecraft.world.entity.EquipmentSlot next(Viewers.Viewer v) {
        if (worn(v) < MAX) for (var slot : WORN) if (!Gear.piece(v, slot).isEmpty()) return slot;
        return null;
    }

    private static boolean room(Viewers.Viewer v) { return !v.shield.isEmpty() && tag(v.shield) < MAX || next(v) != null; }

    /** The chance to dodge a spell. */
    static double dodge(int worn, ArenaConfig cfg) { return Math.min(cfg.magicDodgeMost, cfg.magicDodgeChance + worn * cfg.magicDodgePerLevel); }

    /** A new piece of armor takes over the books of the one it replaces; what is over 10 becomes a book again. */
    static ItemStack taken(Viewers.Viewer v, ItemStack old, ItemStack now) {
        int sum = tag(old) + tag(now);
        if (now.isEmpty() || old == now || tag(old) == 0) return now;
        if (sum > MAX) v.bag.add(book(sum - MAX));
        return write(now, Math.min(MAX, sum));
    }

    static String aboutWorn(int level, ArenaConfig cfg) {
        return "Magic Dodge " + level + " of " + MAX + ": " + Math.round(dodge(level, cfg) * 100) + "% chance to dodge a spell, and a small barrier that takes " + Math.round(level * cfg.wardPerLevel) + " spell damage before it breaks.";
    }

    /** The share of a spell's damage that still gets through. */
    static double through(int level, ArenaConfig cfg) {
        return level >= MAX ? 0 : Math.max(0, Math.min(1, 1 - level * cfg.magicBlockPerLevel));
    }

    /** Would another book or enchanted shield do this soldier any good? */
    static boolean wants(Viewers.Viewer v) {
        if (room(v)) return true;
        if (!v.shield.isEmpty()) return false;
        for (ItemStack b : v.bag) if (isBook(b) && tag(b) >= MAX) return false;
        return true;
    }

    /** Levels for this soldier: onto its shield, then its armor, or into the book it carries until it has either. What is over 10 becomes a book of its own. */
    static void add(Viewers.Viewer v, int levels) {
        while (levels > 0) {
            if (!v.shield.isEmpty() && tag(v.shield) < MAX) {
                int put = Math.min(levels, MAX - tag(v.shield));
                v.shield = write(v.shield, tag(v.shield) + put);
                levels -= put;
                continue;
            }
            var slot = next(v);
            if (slot != null) {
                ItemStack piece = Gear.piece(v, slot);
                int put = Math.min(levels, MAX - worn(v));
                Gear.setPiece(v, slot, ItemStack.EMPTY); // else setPiece would count its books twice
                Gear.setPiece(v, slot, write(piece, tag(piece) + put));
                levels -= put;
                continue;
            }
            int at = -1;
            for (int i = 0; i < v.bag.size(); i++) if (isBook(v.bag.get(i)) && tag(v.bag.get(i)) > 0 && tag(v.bag.get(i)) < MAX) at = i;
            int have = at < 0 ? 0 : tag(v.bag.get(at)), put = Math.min(levels, MAX - have);
            if (at < 0) v.bag.add(book(put)); // also into a full bag: it was paid for
            else v.bag.set(at, book(have + put));
            levels -= put;
        }
    }

    /** It has a shield or armor now: the books it carried go on it. */
    static void settle(Viewers.Viewer v) {
        for (int i = 0; i < v.bag.size() && room(v); ) {
            int lv = isBook(v.bag.get(i)) ? tag(v.bag.get(i)) : 0;
            if (lv == 0) {
                i++;
                continue;
            }
            v.bag.remove(i);
            add(v, lv);
        }
    }

    /** A better shield takes over what the old one could do. */
    static ItemStack moved(ItemStack from, ItemStack to) { return tag(from) > tag(to) ? write(to, tag(from)) : to; }

    static String about(int level, ArenaConfig cfg) {
        return "Magic Resistance " + level + " of " + MAX + ": spells do " + Math.round((1 - through(level, cfg)) * 100) + "% less damage"
                + (level >= MAX ? ", God Wand spells too." : ".");
    }
}
