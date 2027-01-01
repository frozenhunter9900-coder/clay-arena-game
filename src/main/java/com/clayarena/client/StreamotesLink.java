package com.clayarena.client;

import com.clayarena.ClayArena;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.Style;
import net.neoforged.fml.ModList;

import java.lang.reflect.Method;
import java.util.Collection;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Asks the mod Streamotes (by Xspeed, all rights reserved, used unchanged) for an emote: text with the style it returns is drawn by
 * that mod as the emote's picture, wherever Minecraft draws text. Without the mod, or if its insides change, there are only words.
 */
final class StreamotesLink {
    private static Method byName, allNames, style;
    private static boolean tried, broken;
    /** Its names without capitals, only for names that can't be ordinary words. */
    private static Map<String, String> loose = Map.of();
    private static long counted;

    private StreamotesLink() {}

    static boolean here() { return ModList.get().isLoaded("streamotes"); }

    /** The text that is drawn as this emote's picture, or null. Render thread. */
    static Component glyph(String word) {
        if (broken || !word.matches("[A-Za-z0-9_]{2,40}")) return null;
        // channels have emotes called "hi", "gg", "fight": only names with a capital letter in them, words stay words (seen 12-29)
        boolean plain = word.equals(word.toLowerCase(Locale.ROOT));
        try {
            if (!tried) {
                tried = true;
                if (broken = !here()) return null;
                Class<?> reg = Class.forName("xeed.mc.streamotes.emoticon.EmoticonRegistry"), emote = Class.forName("xeed.mc.streamotes.emoticon.Emoticon");
                byName = reg.getMethod("fromName", String.class);
                allNames = reg.getMethod("getEmoteNames");
                style = Class.forName("xeed.mc.streamotes.Compat").getMethod("makeEmoteStyle", emote);
            }
            Object e = plain ? null : byName.invoke(null, word);
            if (e == null) {
                String real = loose().get(word.toLowerCase(Locale.ROOT));
                if (real == null || (e = byName.invoke(null, real)) == null) return null;
                word = real;
            }
            return Component.literal(word).withStyle((Style) style.invoke(null, e));
        } catch (Exception | LinkageError x) {
            broken = true;
            ClayArena.LOGGER.warn("Clay Arena emote pictures: Streamotes doesn't answer as it used to, its emotes stay words: {}", x.toString());
            return null;
        }
    }

    private static Map<String, String> loose() throws Exception {
        long now = System.currentTimeMillis();
        if (now - counted > 30_000) {
            counted = now;
            Map<String, String> m = new HashMap<>();
            for (Object n : (Collection<?>) allNames.invoke(null)) if (EmotePics.camel((String) n)) m.putIfAbsent(((String) n).toLowerCase(Locale.ROOT), (String) n);
            loose = m;
        }
        return loose;
    }
}
