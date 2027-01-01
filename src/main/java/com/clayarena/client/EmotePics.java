package com.clayarena.client;

import com.clayarena.ClayArena;
import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.fml.loading.FMLPaths;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Emotes as pictures in the chat bubbles. BetterTTV, 7TV, FrankerFaceZ and Twitch emotes come from the mod Streamotes,
 * unchanged, next to this one ({@link StreamotesLink}). This adds what it doesn't have: emoji in colour (Twemoji, CC-BY 4.0, by Twitter
 * and contributors), TikTok's typed ones ("[smile]", as the emoji closest to them), and single well-known emotes from the file.
 * A picture is fetched the first time somebody uses it and kept in the folder clayarena-emote-pics. Until it is there, and without
 * internet, the word stays a word. Client only.
 */
public final class EmotePics {
    /** One emote, ready to draw: its frames lie under each other in one texture. */
    record Pic(RenderType seen, RenderType through, int frames, int[] ends, float wide, float right, float step, float tall) {
        int frame(long ms) {
            int at = (int) Math.floorMod(ms, (long) ends[ends.length - 1]);
            for (int i = 0; i < ends.length; i++) if (at < ends[i]) return i;
            return 0;
        }
    }

    private static final String FILE = "clayarena-emote-pics.txt";
    private static final int BIG = 5_000_000;
    private static final long MOST_ON_CARD = 200L << 20;

    static final String DEFAULT = """
            # EMOTE PICTURES: a word in chat that is an emote's name is shown as its picture over the soldier.
            # The emotes of Twitch, BetterTTV, FrankerFaceZ and 7TV come from the mod Streamotes (channels: its own settings).
            # Here are single ones on top of those.
            # Save this file and it counts with the next chat. No restart needed.
            #
            # hide = Name, Name      never show these as pictures
            # nametags = off         the soldiers' name tags without pictures, as before
            # Name = 7tv:<id>        one more emote. The id is the last part of its page's address:
            #                        7tv.app/emotes/<id>  or  betterttv.com/emotes/<id>  (then bttv:<id>)
            # The name counts exactly as it is written here (catJAM), names like that also without the capitals.
            # [smile] = emoji:<emoji>  what TikTok's own typed ones look like
            # What an emote does (attack, block, dance) is in clayarena-emotes.txt.
            hide = TwaT, gachiGASM, gachiBASS

            # well-known ones
            AlienPls = 7tv:01FA5X897G0007FCCDBQ9R010G
            Aware = 7tv:01FFWH9WV80000JT8GHDKHJNZC
            Bedge = 7tv:01F6MXJD8R000F76KNAAV5HDGD
            blobDance = 7tv:01F6MWBB8R000255K4X1KDFFY5
            catJAM = 7tv:01F6MQ33FG000FFJ97ZB8MWV52
            catKISS = 7tv:01F5VW2TKR0003RCV2Z6JBHCST
            Clueless = 7tv:01F6T8NM9R0007M5BTFWSP1YSJ
            COPIUM = 7tv:01F6ME7ADR0000WDA7ERT9H30R
            GIGACHAD = 7tv:01F6MZGCNG000255K4X1K7NTHR
            HYPERCLAP = 7tv:01F6MCJ5880009K1N00D4MGFX3
            HYPERS = 7tv:01F6NMD520000AAS5FM9QEF9ZJ
            KEKW = 7tv:01F61B1440000991F7SWQNMVX7
            KEKWait = 7tv:01FM6P58X00001FS6N1BY0SWAR
            LULW = 7tv:01F22WE74G000F9Q0G00A2DE8N
            Madge = 7tv:01F6ASPNM00009TPCEMWQTT4XX
            modCheck = 7tv:01F6FTE8B80008E39HFFQJ7MWS
            monkaGIGA = 7tv:01F6P9FQZ80009HVYB9XMM22RQ
            monkaW = 7tv:01F6NPHCN0000BEKN8ZXWQNSDC
            NODDERS = 7tv:01F6MDFCSR0000WDA7ERT623YT
            NOPERS = 7tv:01EZY51MDR000CYST6006V20T4
            OMEGALUL = 7tv:01F00Z3A9G0007E4VV006YKSK9
            PauseChamp = 7tv:01F6N2GFVR000F76KNAAVCSDGX
            peepoClap = 7tv:01F6NET6G00009JYTB75QDKV1S
            peepoHey = 7tv:01F6NMMEER00015NVG2J8ZH77N
            peepoLeave = 7tv:01G4ZGET1R0003SYTMXJ2SQCGP
            pepeD = 7tv:01F2ZWD6CR000DSBG200DM9SGM
            Pepega = 7tv:01EZTD6KQ800012PTN006Q50PV
            PepeHands = 7tv:01F010G3WG0007E4VV006YKSKP
            pepeJAM = 7tv:01EZY967K0000CYST6006V20T8
            PepeLaugh = 7tv:01F6Q76NN80005589X3BDK9CN1
            Pog = 7tv:01EZTCN91800012PTN006Q50PR
            POGCRAZY = 7tv:01F90W4ATG00030TA5GZWSA383
            POGGERS = 7tv:01F6P0803G000898NRWSAKGYXT
            PogTasty = 7tv:01F6T6GJB0000DDVB8PWZQ53NQ
            PogU = 7tv:01F6M3N17G000B5V5G2M2RYJN7
            Prayge = 7tv:01F6NACCD80006SZ7ZW5FMWKWK
            ratJAM = 7tv:01F6QV6G8R0000TEKRM6BFG0Z3
            Sadge = 7tv:01EZPG1FN80001SNAW00ADK2DY
            WeirdChamp = 7tv:01F6N782EG0008MBBZ0JRK1FEV
            widepeepoHappy = 7tv:01GF1Y2Q5G0000BGNJSP34TQRD

            # TikTok's typed ones
            [smile] = emoji:😊
            [happy] = emoji:😄
            [angry] = emoji:😡
            [cry] = emoji:😢
            [embarrassed] = emoji:😳
            [surprised] = emoji:😲
            [wronged] = emoji:🥺
            [shout] = emoji:😫
            [flushed] = emoji:😳
            [yummy] = emoji:😋
            [complacent] = emoji:😌
            [drool] = emoji:🤤
            [scream] = emoji:😱
            [weep] = emoji:😭
            [speechless] = emoji:😶
            [funnyface] = emoji:🤪
            [laughwithtears] = emoji:😂
            [laughcry] = emoji:😂
            [wicked] = emoji:😈
            [facewithrollingeyes] = emoji:🙄
            [sulk] = emoji:😤
            [thinking] = emoji:🤔
            [lovely] = emoji:🥰
            [greedy] = emoji:🤑
            [wow] = emoji:🤩
            [joyful] = emoji:😆
            [hehe] = emoji:😁
            [slap] = emoji:👋
            [tears] = emoji:😿
            [stun] = emoji:😵
            [cute] = emoji:🥹
            [blink] = emoji:😉
            [disdain] = emoji:😒
            [astonish] = emoji:😮
            [rage] = emoji:🤬
            [cool] = emoji:😎
            [excited] = emoji:🥳
            [proud] = emoji:😏
            [smileface] = emoji:🙂
            [evil] = emoji:👿
            [angel] = emoji:😇
            [laugh] = emoji:😆
            [pride] = emoji:😤
            [nap] = emoji:😴
            [loveface] = emoji:😍
            [awkward] = emoji:😅
            [shock] = emoji:😨
            [heart] = emoji:❤️
            [thumb] = emoji:👍

            # Twitch
            Kappa = twitch:25
            LUL = twitch:425618
            PogChamp = twitch:305954156
            ResidentSleeper = twitch:245
            NotLikeThis = twitch:58765
            HeyGuys = twitch:30259
            SeemsGood = twitch:64138
            PJSalt = twitch:36
            DansGame = twitch:33
            4Head = twitch:354
            WutFace = twitch:28087
            BabyRage = twitch:22639
            SwiftRage = twitch:34
            CoolStoryBob = twitch:123171
            VoHiYo = twitch:81274
            """;

    /** Name -> "site:id". Whole new maps are put here, so the drawing never waits. */
    private static volatile Map<String, String> names = Map.of(), loose = Map.of();
    private static volatile Set<String> hidden = Set.of();
    private static final Map<String, Pic> PICS = new ConcurrentHashMap<>();
    /** The emoji as they are, for the name tags (NamePics). */
    static final Map<String, NamePics.Image> STILL = new ConcurrentHashMap<>();
    private static final Set<String> ASKED = ConcurrentHashMap.newKeySet();
    private static final ExecutorService WORK = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "Clay Arena emote pictures");
        t.setDaemon(true);
        return t;
    });
    private static HttpClient http;
    private static long looked, stamp = -1, onCard;

    private EmotePics() {}

    /** The game starts: read the file, beside the game. */
    public static void start() { look(); }

    static void look() {
        long now = System.currentTimeMillis();
        if (now - looked < 3000) return;
        looked = now;
        WORK.execute(() -> {
            Path f = FMLPaths.CONFIGDIR.get().resolve(FILE);
            try {
                if (!Files.exists(f)) Files.writeString(f, DEFAULT);
                long s = Files.getLastModifiedTime(f).toMillis();
                if (s == stamp) return;
                stamp = s;
                load(new String(Files.readAllBytes(f), StandardCharsets.UTF_8));
            } catch (Exception e) {
                ClayArena.LOGGER.warn("Clay Arena emote pictures: can't read {}: {}", f, e.toString());
            }
        });
    }

    private static void load(String file) {
        Map<String, String> all = new HashMap<>();
        Set<String> hide = new HashSet<>();
        boolean tags = true;
        for (String raw : file.split("\\R")) {
            String l = raw.replace("\uFEFF", "").strip();
            int eq = l.indexOf('=');
            if (l.startsWith("#") || eq < 1) continue;
            String k = l.substring(0, eq).strip(), v = l.substring(eq + 1).strip();
            if (v.startsWith("emoji:")) v = emoji(v.substring(6).strip());
            if (k.equalsIgnoreCase("nametags")) tags = !v.equalsIgnoreCase("off");
            else if (k.equals("hide")) {
                for (String n : v.split("[,\\s]+")) hide.add(n.toLowerCase(Locale.ROOT));
            } else if (good(v) && !k.contains(" ")) all.put(k, v);
            else ClayArena.LOGGER.warn("Clay Arena emote pictures: this line does nothing: {}", l);
        }
        all.keySet().removeIf(n -> hide.contains(n.toLowerCase(Locale.ROOT)));
        Map<String, String> low = new HashMap<>();
        // "catjam" too, but not "clap" or "stare": only names with a capital after a small letter can't be ordinary words
        all.forEach((n, id) -> { if (camel(n) || n.startsWith("[")) low.putIfAbsent(n.toLowerCase(Locale.ROOT), id); });
        hidden = Set.copyOf(hide);
        NamePics.set(tags);
        names = Map.copyOf(all);
        loose = Map.copyOf(low);
        ClayArena.LOGGER.info("Clay Arena emote pictures: {} of its own, Streamotes {}", all.size(), StreamotesLink.here() ? "is there" : "is missing");
    }

    static boolean camel(String n) { return n.matches(".*[a-z][A-Z].*"); }

    static boolean good(String id) { return id.matches("bttv:[0-9a-f]{24}|7tv:[0-9A-Za-z]{24,26}|twitch:[0-9]{1,12}|emoji:[0-9a-f]{2,6}(-[0-9a-f]{2,6}){0,9}"); }

    /** The picture's name of an emoji: its letters in hex, without the "in colour, please" mark (unless it is made of several). */
    static String emoji(String e) {
        boolean joined = e.indexOf(0x200D) >= 0;
        return "emoji:" + e.codePoints().filter(c -> joined || c != 0xFE0F).mapToObj(Integer::toHexString).collect(Collectors.joining("-"));
    }

    /** One thing to draw: words, or a picture of this mod, or one of Streamotes. space: a gap before it. */
    record Piece(String text, Pic pic, Component glyph, boolean space) {
        boolean picture() { return text == null; }
    }

    /** Cuts a chat into words and pictures; null = no picture in it. */
    static List<Piece> cut(String chat) {
        List<Piece> out = new ArrayList<>();
        boolean any = false;
        for (String w : chat.strip().split("\\s+")) {
            Pic p = find(w);
            Component g = p != null || hidden.contains(w.toLowerCase(Locale.ROOT)) ? null : StreamotesLink.glyph(w);
            if (p != null || g != null) {
                out.add(new Piece(null, p, g, true));
                any = true;
                continue;
            }
            boolean space = true;
            StringBuilder text = new StringBuilder();
            for (String c : clusters(w)) {
                Pic e = isPicture(c) ? find(c) : null;
                if (e == null) {
                    text.append(c);
                    continue;
                }
                if (!text.isEmpty()) {
                    out.add(new Piece(text.toString(), null, null, space));
                    space = false;
                    text.setLength(0);
                }
                out.add(new Piece(null, e, null, space));
                space = false;
                any = true;
            }
            if (!text.isEmpty()) out.add(new Piece(text.toString(), null, null, space));
        }
        return any ? out : null;
    }

    /** A TV's line with its emoji as the same pictures as in the chat, its spaces as they are; null = no picture in it, or not here yet. */
    static List<Piece> line(String s) {
        if (s.codePoints().noneMatch(c -> c > 0x20FF)) return null;
        List<Piece> out = new ArrayList<>();
        StringBuilder text = new StringBuilder();
        boolean any = false;
        for (String c : clusters(s)) {
            Pic p = c.charAt(0) != '[' && isPicture(c) ? find(c) : null;
            if (p == null) {
                text.append(c);
                continue;
            }
            if (!text.isEmpty()) out.add(new Piece(text.toString(), null, null, false));
            text.setLength(0);
            out.add(new Piece(null, p, null, false));
            any = true;
        }
        if (!text.isEmpty()) out.add(new Piece(text.toString(), null, null, false));
        return any ? out : null;
    }

    private static final Pattern PART = Pattern.compile("\\[[A-Za-z]{2,24}]|\\X");

    /** What looks like one letter to people, and "[smile]" as one. */
    static List<String> clusters(String w) { return PART.matcher(w).results().map(java.util.regex.MatchResult::group).toList(); }

    /** An emoji that is meant to be a coloured picture, or "[smile]". */
    static boolean isPicture(String c) {
        int a = c.codePointAt(0);
        return c.length() > 2 && a == '[' || Character.isEmojiPresentation(a) || c.length() > 1 && Character.isEmoji(a) && (c.indexOf(0xFE0F) > 0 || c.indexOf(0x20E3) > 0);
    }

    /** The picture for this word; null = not an emote, or not here yet (it is fetched then). Render thread. */
    static Pic find(String word) {
        String id = names.get(word);
        if (id == null) id = loose.get(word.toLowerCase(Locale.ROOT));
        if (id == null && isPicture(word) && clusters(word).size() == 1 && word.charAt(0) != '[') id = emoji(word);
        if (id == null || !good(id)) return null;
        Pic p = PICS.get(id);
        if (p == null && ASKED.add(id)) fetch(id);
        return p;
    }

    /** A chat has come: whatever pictures it needs are fetched already. */
    static void said(String text) {
        look();
        cut(text);
    }

    private static Path folder() { return FMLPaths.GAMEDIR.get().resolve("clayarena-emote-pics"); }

    private static void fetch(String id) {
        WORK.execute(() -> {
            try {
                Path keep = folder().resolve(id.replace(':', '-') + ".img");
                byte[] b = Files.exists(keep) ? Files.readAllBytes(keep) : null;
                EmoteFrames f;
                if (b == null) {
                    b = download(id);
                    f = EmoteFrames.read(b);
                    Files.createDirectories(folder());
                    Files.write(keep, b);
                } else f = EmoteFrames.read(b);
                Minecraft.getInstance().execute(() -> show(id, f));
            } catch (Exception e) { // the word stays a word until the next start
                ClayArena.LOGGER.warn("Clay Arena emote pictures: no picture for {}: {}", id, e.toString());
            }
        });
    }

    private static byte[] download(String id) throws Exception {
        String n = id.substring(id.indexOf(':') + 1);
        if (id.startsWith("bttv:")) return get("https://cdn.betterttv.net/emote/" + n + "/2x");
        if (id.startsWith("emoji:")) return get("https://cdn.jsdelivr.net/gh/jdecked/twemoji@15.1.0/assets/72x72/" + n + ".png");
        if (id.startsWith("twitch:")) return get("https://static-cdn.jtvnw.net/emoticons/v2/" + n + "/default/dark/2.0");
        try {
            return get("https://cdn.7tv.app/emote/" + n + "/2x.gif");
        } catch (IOException e) { // one that doesn't move
            return get("https://cdn.7tv.app/emote/" + n + "/2x.png");
        }
    }

    private static byte[] get(String url) throws Exception {
        if (http == null) http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(8)).build();
        var r = http.send(HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(20)).header("User-Agent", "minecraft-emote-pictures").build(), HttpResponse.BodyHandlers.ofInputStream());
        try (var in = r.body()) {
            if (r.statusCode() != 200) throw new IOException("answer " + r.statusCode());
            byte[] b = in.readNBytes(BIG + 1);
            if (b.length > BIG) throw new IOException("too big");
            return b;
        }
    }

    /** Emoji that are only a dark drawn sign (back, end, on, soon, top, plus, minus, times, divided by, check mark): dark on the dark TV pages, so they are white like the words. */
    private static final Pattern SIGN = Pattern.compile("emoji:(1f519|1f51[a-d]|2795|2796|2797|2716|2714)");

    private static void show(String id, EmoteFrames f) {
        if (SIGN.matcher(id).matches()) for (BufferedImage b : f.frames) for (int y = 0; y < b.getHeight(); y++) for (int x = 0; x < b.getWidth(); x++) b.setRGB(x, y, b.getRGB(x, y) | 0xFFFFFF);
        int n = f.frames.size(), w = f.frames.get(0).getWidth(), h = EmoteFrames.H, row = h + 2;
        if (id.startsWith("emoji:")) STILL.put(id, new NamePics.Image(f.frames.get(0).getRGB(0, 0, w, h, null, 0, w), w, h));
        if (onCard + (long) w * row * n * 4 > MOST_ON_CARD) return; // plenty already: this one stays a word
        onCard += (long) w * row * n * 4;
        NativeImage img = new NativeImage(w + 2, row * n, true);
        for (int i = 0; i < n; i++) {
            BufferedImage b = f.frames.get(i);
            for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) {
                int c = b.getRGB(x, y);
                img.setPixelRGBA(x + 1, i * row + y + 1, c & 0xFF00FF00 | (c & 0xFF) << 16 | c >> 16 & 0xFF);
            }
        }
        DynamicTexture t = new DynamicTexture(img);
        t.setFilter(true, false);
        t.setPixels(null); // on the card now, no second copy in memory
        img.close();
        ResourceLocation loc = ResourceLocation.fromNamespaceAndPath(ClayArena.MODID, "emote/" + id.replace(':', '_').toLowerCase(Locale.ROOT));
        Minecraft.getInstance().getTextureManager().register(loc, t);
        float tall = row * n;
        PICS.put(id, new Pic(RenderType.text(loc), RenderType.textSeeThrough(loc), n, f.ends.stream().mapToInt(Integer::intValue).toArray(),
                w / (float) h, 1f / (w + 2), row / tall, 1 / tall));
    }
}
