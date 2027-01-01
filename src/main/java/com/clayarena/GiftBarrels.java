package com.clayarena;

import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.component.ItemLore;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.chunk.LevelChunk;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;

/**
 * Gift barrels: every barrel in the barrel room is named after one TikTok gift and its coin price,
 * and what is inside is what that gift gives the viewer's soldier.
 *   rows 1-2 (slots 0-17): the items. Each row works on its own.
 *   row 3 (slots 18-26): the 9 numbered wool modifiers, parked. Put one into a row and that row uses its rule.
 * With no wool in a row: each gift gives the row's first item, so a combo of 5 gives 5 of it.
 */
public final class GiftBarrels {
    private GiftBarrels() {}

    /** The 9 modifiers: wool colour, number, name, what it does. */
    public record Mod(int n, Item wool, String name, String rule) {}

    public static final List<Mod> MODS = List.of(
            new Mod(1, Items.WHITE_WOOL, "Whole Row", "Every gift gives every item in this row"),
            new Mod(2, Items.ORANGE_WOOL, "One In Order", "Every gift gives the next item in this row, left to right"),
            new Mod(3, Items.MAGENTA_WOOL, "Random One", "Every gift gives one random item from this row"),
            new Mod(4, Items.LIGHT_BLUE_WOOL, "Random Three", "Every gift gives three random items from this row"),
            new Mod(5, Items.YELLOW_WOOL, "Row Once", "The whole row once, however big the combo"),
            new Mod(6, Items.LIME_WOOL, "First Once", "The first item once, however big the combo"),
            new Mod(7, Items.PINK_WOOL, "Random Once", "One random item once, however big the combo"),
            new Mod(8, Items.GRAY_WOOL, "Row Per 5", "The whole row once for every 5 gifts in a combo (at least once)"),
            new Mod(9, Items.CYAN_WOOL, "Row Per 10", "The whole row once for every 10 gifts in a combo (at least once)"));

    private static final String TAG = "clayarena_gift_mod";
    /** Most items one gift event can hand out (a 999 combo must not flood the arena). */
    private static final int MAX_ITEMS = 64;
    private static final String SEP = " \u2014 "; // "Rose — 1 coin"

    public record Gift(int coins, String name) {}

    private static List<Gift> catalog;
    private static final Map<String, BlockPos> byGift = new LinkedHashMap<>();
    private static final List<BlockPos> spare = new ArrayList<>();
    private static final Random random = new Random();

    public static String norm(String s) { return s == null ? "" : s.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", ""); }

    static List<Gift> catalog() {
        if (catalog != null) return catalog;
        List<Gift> l = new ArrayList<>();
        try (InputStream in = GiftBarrels.class.getResourceAsStream("/assets/clayarena/gift_list.txt")) {
            if (in != null) {
                BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
                for (String line; (line = r.readLine()) != null; ) {
                    int bar = line.indexOf('|');
                    if (bar <= 0) continue;
                    l.add(new Gift(Integer.parseInt(line.substring(0, bar).trim()), line.substring(bar + 1).trim()));
                }
            }
        } catch (Exception e) {
            ClayArena.LOGGER.warn("Clay Arena: gift list unreadable", e);
        }
        return catalog = l;
    }

    public static String label(String name, int coins) {
        return name + SEP + (coins < 0 ? "? coins" : coins + (coins == 1 ? " coin" : " coins"));
    }

    /** Gift name written on a barrel, or null if it isn't one of ours. */
    private static String giftOf(BarrelBlockEntity b) {
        Component n = b.getCustomName();
        if (n == null) return null;
        String s = n.getString();
        int i = s.indexOf(SEP);
        return i > 0 ? s.substring(0, i) : null;
    }

    public static ItemStack modItem(Mod m) {
        ItemStack s = new ItemStack(m.wool());
        s.set(DataComponents.CUSTOM_NAME, Component.literal(m.n() + " \u00b7 " + m.name()).withStyle(ChatFormatting.AQUA));
        s.set(DataComponents.LORE, new ItemLore(List.of(
                Component.literal(m.rule()).withStyle(ChatFormatting.GRAY),
                Component.literal("Put me in row 1 or 2 to use me on that row").withStyle(ChatFormatting.DARK_GRAY))));
        CompoundTag t = new CompoundTag();
        t.putInt(TAG, m.n());
        s.set(DataComponents.CUSTOM_DATA, CustomData.of(t));
        s.set(DataComponents.ENCHANTMENT_GLINT_OVERRIDE, true);
        return s;
    }

    static int modOf(ItemStack s) {
        if (s.isEmpty()) return 0;
        CustomData cd = s.get(DataComponents.CUSTOM_DATA);
        if (cd == null) return 0;
        CompoundTag t = cd.copyTag();
        return t.contains(TAG) ? t.getInt(TAG) : 0;
    }

    /** Finds the barrels near the arena, names the unnamed ones after the next gift (cheapest first) and parks the wool. */
    public static String calibrate(ServerLevel level, BlockPos c) {
        byGift.clear();
        spare.clear();
        int range = 64;
        List<BarrelBlockEntity> barrels = new ArrayList<>();
        for (int cx = (c.getX() - range) >> 4; cx <= (c.getX() + range) >> 4; cx++) {
            for (int cz = (c.getZ() - range) >> 4; cz <= (c.getZ() + range) >> 4; cz++) {
                LevelChunk ch = level.getChunk(cx, cz);
                for (BlockEntity be : ch.getBlockEntities().values()) {
                    if (be instanceof BarrelBlockEntity b && Math.abs(be.getBlockPos().getY() - c.getY()) <= 48) barrels.add(b);
                }
            }
        }
        // reading order: row by row (north first), along each row west to east, each stack top to bottom
        barrels.sort(Comparator.comparingInt((BarrelBlockEntity b) -> b.getBlockPos().getZ())
                .thenComparingInt(b -> b.getBlockPos().getX())
                .thenComparingInt(b -> -b.getBlockPos().getY()));
        List<BarrelBlockEntity> free = new ArrayList<>();
        for (BarrelBlockEntity b : barrels) {
            String g = giftOf(b);
            if (g != null && !byGift.containsKey(norm(g))) byGift.put(norm(g), b.getBlockPos().immutable());
            else if (g == null && b.getCustomName() == null && empty(b)) free.add(b);
        }
        int named = 0;
        for (Gift g : catalog()) {
            if (byGift.containsKey(norm(g.name())) || free.isEmpty()) continue;
            BarrelBlockEntity b = free.remove(0);
            setUp(b, g.name(), g.coins());
            byGift.put(norm(g.name()), b.getBlockPos().immutable());
            named++;
        }
        for (BarrelBlockEntity b : free) spare.add(b.getBlockPos().immutable());
        String r = byGift.size() + " gift barrels (" + named + " newly labelled), " + spare.size() + " spare, of " + barrels.size() + " barrels";
        ClayArena.LOGGER.info("Clay Arena: {}", r);
        return r;
    }

    private static boolean empty(BarrelBlockEntity b) {
        for (int i = 0; i < b.getContainerSize(); i++) if (!b.getItem(i).isEmpty()) return false;
        return true;
    }

    private static void setUp(BarrelBlockEntity b, String gift, int coins) {
        setName(b, label(gift, coins));
        for (int i = 0; i < MODS.size(); i++) if (b.getItem(18 + i).isEmpty()) b.setItem(18 + i, modItem(MODS.get(i)));
        b.setChanged();
    }

    private static void setName(BarrelBlockEntity b, String text) {
        CompoundTag tag = b.saveWithoutMetadata(b.getLevel().registryAccess());
        tag.putString("CustomName", Component.Serializer.toJson(Component.literal(text).withStyle(ChatFormatting.GOLD), b.getLevel().registryAccess()));
        b.loadWithComponents(tag, b.getLevel().registryAccess());
        b.setChanged();
    }

    /**
     * What a gift gives: the items from its barrel, by each row's rule. A gift with no barrel yet takes a spare one
     * (named after it, with the wool parked) so the streamer can fill it later. Empty list = nothing set up.
     */
    public static List<ItemStack> redeem(ServerLevel level, String gift, int coins, int count, boolean test) {
        List<ItemStack> out = new ArrayList<>();
        if (gift == null || gift.isBlank()) return out;
        BlockPos p = byGift.get(norm(gift));
        if (p == null) {
            if (spare.isEmpty() || test) return out; // a test takes no barrel
            p = spare.remove(0);
            if (level.getBlockEntity(p) instanceof BarrelBlockEntity b && b.getCustomName() == null) {
                setUp(b, gift, coins);
                byGift.put(norm(gift), p);
                ClayArena.LOGGER.info("Clay Arena: new gift {} got the spare barrel at {}", gift, p.toShortString());
            }
            return out;
        }
        if (!(level.getBlockEntity(p) instanceof BarrelBlockEntity b)) {
            byGift.remove(norm(gift));
            return out;
        }
        count = Math.max(1, count);
        for (int row = 0; row < 2; row++) {
            int mod = 0;
            List<ItemStack> items = new ArrayList<>();
            for (int i = row * 9; i < row * 9 + 9; i++) {
                ItemStack s = b.getItem(i);
                int m = modOf(s);
                if (m > 0) mod = mod == 0 ? m : mod;
                else if (!s.isEmpty()) items.add(s);
            }
            if (items.isEmpty()) continue;
            switch (mod) {
                case 1 -> { for (int k = 0; k < count; k++) items.forEach(s -> out.add(s.copy())); }
                case 2 -> { for (int k = 0; k < count; k++) out.add(items.get(k % items.size()).copy()); }
                case 3 -> { for (int k = 0; k < count; k++) out.add(pick(items)); }
                case 4 -> { for (int k = 0; k < count * 3; k++) out.add(pick(items)); }
                case 5 -> items.forEach(s -> out.add(s.copy()));
                case 6 -> out.add(items.get(0).copy());
                case 7 -> out.add(pick(items));
                case 8, 9 -> {
                    int times = Math.max(1, count / (mod == 8 ? 5 : 10));
                    for (int k = 0; k < times; k++) items.forEach(s -> out.add(s.copy()));
                }
                default -> { for (int k = 0; k < count; k++) out.add(items.get(0).copy()); }
            }
            if (out.size() >= MAX_ITEMS) break;
        }
        return out.size() > MAX_ITEMS ? new ArrayList<>(out.subList(0, MAX_ITEMS)) : out;
    }

    private static ItemStack pick(List<ItemStack> l) { return l.get(random.nextInt(l.size())).copy(); }

    public static int count() { return byGift.size(); }
}
