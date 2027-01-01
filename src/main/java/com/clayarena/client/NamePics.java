package com.clayarena.client;

import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.FormattedText;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;
import net.minecraft.network.chat.TextColor;
import net.minecraft.resources.ResourceLocation;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

/**
 * Pictures instead of plain font signs on the name tags. Only pictures that exist already: Minecraft's own (team
 * wool, strength, heart) and the emoji the chat bubbles use. A picture is two spaces (8 pixels wide) whose style names it, so every
 * width stays right; BakedText paints it into the same sheet as the letters, so a tag costs no draw call more than before.
 */
final class NamePics {
    private NamePics() {}

    static final String PIC = "clayarena:pic:";
    /** As wide as the two spaces, a little higher than the letters. */
    static final float SIZE = 8, TOP = -0.5f;

    record Image(int[] argb, int w, int h) {}

    private static final Map<String, Optional<Image>> GAME = new HashMap<>();
    /** Signs that are no emoji themselves, but have one that means the same. */
    private static final Map<Integer, String> LIKE = Map.of(0x2605, "\u2B50", 0x2606, "\u2B50", 0x2661, "\uD83E\uDD0D", 0x2726, "\u2728", 0x2727, "\u2728");

    /** Tags already done: the same ones come back every frame, once for every TV. */
    private static final Map<Component, MutableComponent> DONE = new HashMap<>();
    /** A picture was still on its way: this tag is looked at again. */
    private static boolean waiting;

    /** The live switch: "nametags = off" in clayarena-emote-pics.txt, read again within seconds. And off by itself after an error. */
    private static volatile boolean on = true, broken;

    /** The file was read (again): a saved file also gives the pictures another try after an error. */
    static void set(boolean pictures) {
        on = pictures;
        broken = false;
    }

    /** Something went wrong: the old tags from the next frame on, the game goes on. */
    static void fail(Throwable t) {
        if (!broken) com.clayarena.ClayArena.LOGGER.warn("Clay Arena name tag pictures: switched off after an error", t);
        broken = true;
    }

    static void clear() {
        GAME.clear();
        DONE.clear();
    }

    private static MutableComponent keep(MutableComponent c, java.util.function.UnaryOperator<MutableComponent> make) {
        MutableComponent old = DONE.get(c);
        if (old != null) return old;
        waiting = false;
        MutableComponent out;
        try {
            out = make.apply(c);
        } catch (RuntimeException e) {
            fail(e);
            return c;
        }
        if (DONE.size() > 3000) DONE.clear();
        if (!waiting) DONE.put(c, out);
        return out;
    }

    /** The picture of this name, or null. Render thread. */
    static Image image(String id) {
        if (id.startsWith("emoji:")) return EmotePics.STILL.get(id);
        return GAME.computeIfAbsent(id, k -> {
            var res = Minecraft.getInstance().getResourceManager().getResource(ResourceLocation.withDefaultNamespace(k));
            if (res.isEmpty()) return Optional.empty();
            try (var in = res.get().open(); NativeImage img = NativeImage.read(in)) {
                int w = img.getWidth(), h = Math.min(img.getHeight(), w); // a moving one: its first frame
                int[] out = new int[w * h];
                for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) {
                    int c = img.getPixelRGBA(x, y);
                    out[y * w + x] = c & 0xFF00FF00 | c >> 16 & 0xFF | (c & 0xFF) << 16;
                }
                if (k.endsWith("_wool.png")) bright(out);
                return Optional.of(new Image(out, w, h));
            } catch (Exception e) {
                return Optional.empty();
            }
        }).orElse(null);
    }

    /** Wool is dark beside bright letters: as light as they are. */
    private static void bright(int[] p) {
        long r = 0, g = 0, b = 0;
        for (int c : p) {
            r += c >> 16 & 255;
            g += c >> 8 & 255;
            b += c & 255;
        }
        double k = 240.0 * p.length / Math.max(1, Math.max(r, Math.max(g, b)));
        for (int i = 0; i < p.length; i++) p[i] = p[i] & 0xFF000000 | (int) Math.min(255, (p[i] >> 16 & 255) * k) << 16
                | (int) Math.min(255, (p[i] >> 8 & 255) * k) << 8 | (int) Math.min(255, (p[i] & 255) * k);
    }

    private static Component pic(String id) {
        return Component.literal("  ").withStyle(Style.EMPTY.withColor(0xFFFFFF).withInsertion(PIC + id));
    }

    /** The name: the team square as a piece of the team's wool, emoji and signs as their pictures. Nothing to change = the same one back. */
    static MutableComponent name(MutableComponent c) {
        if (!on || broken || c.visit(s -> s.codePoints().anyMatch(NamePics::sign) ? FormattedText.STOP_ITERATION : Optional.empty()).isEmpty()) return c;
        return keep(c, NamePics::nameNow);
    }

    private static MutableComponent nameNow(MutableComponent c) {
        MutableComponent out = Component.empty();
        c.visit((style, s) -> {
            TextColor team = style.getColor();
            if (s.equals("\u25A0 ") && team != null) {
                String id = "textures/block/" + (team.getValue() == 0x5555FF ? "light_blue" : team.serialize()) + "_wool.png";
                if (image(id) != null) {
                    out.append(pic(id)).append(Component.literal(" ").withStyle(style));
                    return Optional.empty();
                }
            }
            if (s.codePoints().noneMatch(NamePics::sign)) {
                out.append(Component.literal(s).withStyle(style));
                return Optional.empty();
            }
            StringBuilder text = new StringBuilder();
            for (String g : EmotePics.clusters(s)) {
                String id = emoji(g);
                if (id == null) {
                    g.codePoints().filter(p -> p != 0xFE0F && p != 0xFE0E).forEach(text::appendCodePoint); // alone these two are only a box
                    continue;
                }
                if (!text.isEmpty()) out.append(Component.literal(text.toString()).withStyle(style));
                text.setLength(0);
                out.append(pic(id));
            }
            if (!text.isEmpty()) out.append(Component.literal(text.toString()).withStyle(style));
            return Optional.empty();
        }, Style.EMPTY);
        return out;
    }

    /** The line under the bar: strength before the power (the gold part), a heart before the likes' multiplier (the yellow part). */
    static MutableComponent numbers(MutableComponent c) { return !on || broken || c.getSiblings().isEmpty() ? c : keep(c, NamePics::numbersNow); }

    private static MutableComponent numbersNow(MutableComponent c) {
        MutableComponent out = Component.empty();
        c.visit((style, s) -> {
            int col = style.getColor() == null ? 0 : style.getColor().getValue();
            String id = col == 0xFFAA00 ? "textures/mob_effect/strength.png" : col == 0xFFFF55 ? "textures/gui/sprites/hud/heart/full.png" : null;
            if (id == null || s.isBlank() || image(id) == null) {
                out.append(Component.literal(s).withStyle(style));
                return Optional.empty();
            }
            if (s.startsWith(" ")) out.append(" ");
            s = s.stripLeading();
            out.append(pic(id)).append(Component.literal(s.startsWith("+") ? s.substring(1) : s).withStyle(style));
            return Optional.empty();
        }, Style.EMPTY);
        return out;
    }

    private static boolean sign(int c) {
        return c > 0x2000 && (c == 0x25A0 || c == 0xFE0F || c == 0xFE0E || Character.isEmoji(c) || LIKE.containsKey(c));
    }

    /** The picture's name for what looks like one letter; null = none, or not here yet (then it is on its way). */
    private static String emoji(String g) {
        int a = g.codePointAt(0);
        if (a < 0x2000 || !Character.isEmoji(a) && !LIKE.containsKey(a)) return null;
        String e = LIKE.getOrDefault(a, g).replace("\uFE0E", "");
        if (!EmotePics.isPicture(e)) e += "\uFE0F"; // a plain heart or star sign: the coloured one
        EmotePics.find(e);
        String id = EmotePics.emoji(e);
        if (EmotePics.STILL.containsKey(id)) return id;
        waiting = true;
        return null;
    }
}
