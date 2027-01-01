package com.clayarena;

import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.event.BuildCreativeModeTabContentsEvent;
import net.neoforged.neoforge.registries.DeferredItem;
import net.neoforged.neoforge.registries.DeferredRegister;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/** The four hammers: kick or ban the viewer behind a soldier, in the arena only or on all platforms. What a hit does: {@link Hands}. */
public final class Hammers {
    private Hammers() {}

    public enum Kind {
        KICK("kick_hammer", "Kick Hammer", ChatFormatting.YELLOW, false, false),
        KICK_ALL("kick_hammer_all", "Kick Hammer, All Platforms", ChatFormatting.GOLD, false, true),
        BAN("ban_hammer", "Ban Hammer", ChatFormatting.RED, true, false),
        BAN_ALL("ban_hammer_all", "Ban Hammer, All Platforms", ChatFormatting.LIGHT_PURPLE, true, true);

        public final String id, title;
        public final ChatFormatting color;
        public final boolean ban, all;

        Kind(String id, String title, ChatFormatting color, boolean ban, boolean all) {
            this.id = id;
            this.title = title;
            this.color = color;
            this.ban = ban;
            this.all = all;
        }

        String verb() { return ban ? "BAN" : "KICK"; }
    }

    static final class Hammer extends Item {
        final Kind kind;

        Hammer(Kind kind) {
            super(new Item.Properties().stacksTo(1));
            this.kind = kind;
        }

        @Override
        public Component getName(ItemStack s) { return Component.literal(kind.title).withStyle(kind.color); }

        @Override
        public void appendHoverText(ItemStack s, TooltipContext c, List<Component> l, TooltipFlag f) {
            l.add(Component.literal(kind.ban ? "Out until an unban" : "Out for a few minutes").withStyle(ChatFormatting.GRAY));
            l.add(Component.literal(kind.all ? "The arena and their linked platforms" : "Only the arena").withStyle(ChatFormatting.GRAY));
            l.add(Component.literal("First hit: shows who it is. Second hit: does it").withStyle(ChatFormatting.DARK_GRAY));
        }
    }

    private static final DeferredRegister.Items ITEMS = DeferredRegister.createItems(ClayArena.MODID);
    private static final Map<Kind, DeferredItem<Hammer>> ALL = new EnumMap<>(Kind.class);

    static {
        for (Kind k : Kind.values()) ALL.put(k, ITEMS.register(k.id, () -> new Hammer(k)));
    }

    static void register(IEventBus modBus) {
        ITEMS.register(modBus);
        modBus.addListener((BuildCreativeModeTabContentsEvent e) -> {
            if (e.getTabKey() == CreativeModeTabs.TOOLS_AND_UTILITIES) for (Kind k : Kind.values()) e.accept(ALL.get(k).get());
        });
    }

    static ItemStack stack(Kind k) { return new ItemStack(ALL.get(k).get()); }

    /** Null = not a hammer. */
    public static Kind of(ItemStack s) { return s.getItem() instanceof Hammer h ? h.kind : null; }
}
