package com.clayarena;

import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;
import net.minecraft.resources.ResourceLocation;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * What a viewer can choose for their soldier (set through the Discord app): name tag color and font, block
 * material, aura color and particle shape. This is the one list of choices; the Discord app asks for it (ViewerStore).
 */
public final class Look {
    private Look() {}

    /** Unlocked for everyone; white is the default. More come later. */
    public static final Map<String, Integer> AURA_COLORS = map("White", 0xFFFFFF, "Yellow", 0xFFD21A, "Blue", 0x3C8CFF, "Green", 0x3BE060);
    /** Particle shapes, in the order AuraFx knows them; the first is the default. */
    public static final List<String> SHAPES = List.of("Spark", "Square", "Star", "Heart", "Bubble");
    /** No red or blue: those are the teams. "Default" = the team color in a fight, white in the stands. */
    public static final String DEFAULT = "Default";
    public static final Map<String, Integer> NAME_COLORS = map("White", 0xFFFFFF, "Yellow", 0xFFE860, "Green", 0x5CFF90, "Cyan", 0x55FFFF,
            "Orange", 0xFF9A3C, "Pink", 0xFF8AD8, "Purple", 0xC58CFF);
    public static final List<String> FONTS = List.of("Classic", "Smooth", "Slanted", "Underlined");

    /** How their soldier mumbles; "Random" = one of the ten, always the same one. The names of client.voice.Throat.Style, saved with the viewers: never rename one. */
    public static final List<String> VOICES = List.of("Random", "Warm", "Cute", "Plush", "Grumbly", "Squeaky", "Honey", "Airy", "Bubbly", "Sassy", "Sweet");

    /** Red vs. Blue: "Random" = a new side after every death. */
    public static final List<String> TEAMS = List.of("Random", "Red", "Blue");

    /** On the part of a name tag that is the name itself, so the client keeps it on the top line. */
    public static final String NAME = "clayarena:name";

    private static Map<String, Integer> map(Object... kv) {
        Map<String, Integer> m = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) m.put((String) kv[i], (Integer) kv[i + 1]);
        return java.util.Collections.unmodifiableMap(m);
    }

    /**
     * A viewer's name as they chose it. A chosen color takes the place of the team color, so in a fight a small square in the
     * team color stands in front of the name.
     */
    public static MutableComponent name(Viewers.Viewer v, String name, ChatFormatting team, boolean bold) {
        Style s = Style.EMPTY.withColor(team).withBold(bold ? true : null);
        if (v == null) return Component.literal(name).withStyle(s);
        if (v.nameColor != null) s = s.withColor(v.nameColor);
        if ("Smooth".equals(v.nameFont)) s = s.withFont(ResourceLocation.withDefaultNamespace("uniform"));
        else if ("Slanted".equals(v.nameFont)) s = s.withItalic(true);
        else if ("Underlined".equals(v.nameFont)) s = s.withUnderlined(true);
        if (v.nameColor == null || team == ChatFormatting.WHITE) return Component.literal(name).withStyle(s);
        return Component.literal("\u25A0 ").withStyle(team).append(Component.literal(name).withStyle(s.withInsertion(NAME)));
    }
}
