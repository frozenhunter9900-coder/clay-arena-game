package com.clayarena.client;

import com.clayarena.ClayArena;
import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import net.neoforged.neoforge.common.NeoForge;
import org.joml.Matrix4f;

import java.io.ByteArrayInputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Arena TVs: any Vista TV (one block or a connected wall of them) with a lapis block touching it shows
 * the round clock and, as gifts come in, the gift's picture with the sender's name under it. Drawn just in front of
 * the TV's screen, over whatever the TV itself shows.
 */
public final class ArenaTvClient {
    private static final ResourceLocation TV = ResourceLocation.fromNamespaceAndPath("vista", "television");
    private static final String[] PHASES = {"IDLE", "INTRO", "FIGHT", "RESULTS"};

    /** arena: lapis touching it (clock + gifts); queue: a diamond block touching it (the fight card and the pool); board: a gold block touching it (the leaderboard, only that); ads, howto: an iron or a coal block touching it and no other job (announcements; commands and how to play: TvAds); likes: pink concrete touching it and no lapis, diamond or gold (the like tracker: LikeTv). */
    private record Screen(Vec3 center, Direction facing, double width, double height, boolean arena, boolean queue, boolean board, boolean ads, boolean howto, boolean likes, boolean deep, List<BlockPos> vcrs) {
        int jobs() { return (arena ? CLOCK : 0) | (queue ? CARD : 0) | (board ? BOARD : 0) | (ads ? ADS : 0) | (howto ? HOWTO : 0) | (likes ? LIKES : 0); }
    }
    /** What lies over a TV: from the blocks touching it, or from the tapes in its VCR and the control panel (TapeLink), which go first. */
    static final int CLOCK = 1, CARD = 2, BOARD = 4, ADS = 8, HOWTO = 16, LIKES = 32, DESK = 64;
    private static final Set<ResourceLocation> VCRS = Set.of(ResourceLocation.fromNamespaceAndPath("curator_media", "vcr"), ResourceLocation.fromNamespaceAndPath("curator_media", "hollow_vcr"));

    /** The fight card from the server: two names per fight, who won ('0' red, '1' blue, '-' not yet), and if its fight is on. */
    static List<String> card = List.of();
    static String won = "";
    /** The game mode of the card's last fight, its special event ("" = none). */
    static String event = "";
    /** Per fight of the card: '1' = the two had banter going in the chat. */
    private static String grudges = "";
    static boolean live;
    /** The pool in order, and where each name is drawn right now (it slides to its place): place, last place, when it moved. */
    static List<String> pool = List.of();
    private static final Map<String, double[]> SLIDE = new HashMap<>();
    private static long slideAt;
    /** What moved a name up lately: bits, when (ms). */
    private static final Map<String, long[]> DID = new HashMap<>();
    /** Likes, shares, messages, gifts. */
    private static final String[] DID_SIGNS = {"\u2764", "\u27A4", "\u2709", "\u2666"};
    private static final int[] DID_COLORS = {0xFFFF5C9A, 0xFF4FD8FF, 0xFFFFFFFF, 0xFFFFC928};

    public static void queue(List<String> fights, boolean on, String w, String special, String rivals, List<String> names) {
        event = special;
        grudges = rivals;
        card = List.copyOf(fights);
        live = on;
        won = w;
        List<String> only = new ArrayList<>();
        for (String n : names) { // the first character says what they did just now (bits: like, share, chat, gift)
            String name = n.substring(1);
            only.add(name);
            int did = n.charAt(0) - '0';
            if (did != 0) DID.merge(name, new long[]{did, System.currentTimeMillis()}, (old, now) -> now[1] - old[1] < 4000 ? new long[]{old[0] | now[0], now[1]} : now);
        }
        pool = List.copyOf(only);
        DID.keySet().retainAll(new HashSet<>(pool));
        SLIDE.keySet().retainAll(new HashSet<>(pool));
    }

    /** The stream's leaderboard: name, wins, losses per place; title, leader, amount per fun stat. */
    static List<String> boardWins = List.of(), boardStats = List.of();

    public static void board(List<String> wins, List<String> stats) {
        boardWins = List.copyOf(wins);
        boardStats = List.copyOf(stats);
    }

    private record Gift(String name, String gift, int count, String image, int coins) {}

    /** One gift picture on screen: pops in, hangs (longer for pricier gifts), then drops out of the frame. */
    private record Drop(Gift gift, float rx, float ry, float scale, long born, long hang) {}

    /** One sender's name in the ticker along the bottom; it starts at the right edge at `start`. */
    private record Tick(String text, int color, long start, float width) {}

    private static List<Screen> screens = List.of();
    static int phase;
    private static int seconds;
    private static long clockAt;
    private static long phaseSince;
    static String red = "", blue = "", winner = "", mode = "";
    /** The streamer's gift pictures shipped in the mod (assets/clayarena/textures/gift/<key>.png), found or not, by key. */
    private static final Map<String, ResourceLocation> LOCAL = new HashMap<>();
    /**
     * Everything lies on one plane just in front of the TV's own picture. What goes over what is decided by pulling it a few steps
     * straight towards the eye (ArenaText.pulled), so nothing shifts when you walk up to a TV or look at it from the side.
     */
    private static final float Z = 0.02f;
    private static final double STRIPS = 4, GIFTS = 5, WORDS = 15;
    private static final ArrayDeque<Gift> QUEUE = new ArrayDeque<>();
    private static final List<Drop> DROPS = new ArrayList<>();
    private static long lastDrop;
    private static int dropSlot;
    private static final ArrayDeque<Tick> TICKER = new ArrayDeque<>();
    /** Ticker speed and spacing in font pixels (the names are half the old size). */
    private static final float TICK_SPEED = 60f, TICK_GAP = 24f;
    private static final java.util.Random random = new java.util.Random();
    /** Gift pictures by link: a texture once loaded, null while loading or if it failed. */
    private static final Map<String, ResourceLocation> PICTURES = new LinkedHashMap<>();
    private static final Set<String> LOADING = new HashSet<>();
    private static HttpClient http;
    private static int texCount;

    private ArenaTvClient() {}

    public static void init() {
        NeoForge.EVENT_BUS.addListener(ArenaTvClient::onTick);
        NeoForge.EVENT_BUS.addListener(ArenaTvClient::onRender);
        NeoForge.EVENT_BUS.addListener(FightDeskTv::onClick);
        if (net.neoforged.fml.ModList.get().isLoaded("curator_media") && TapeLink.there()) TapeLink.panel();
    }

    public static void clock(int p, int s, String r, String b, String w, String m) {
        long now = System.currentTimeMillis();
        if (p != phase) phaseSince = now;
        phase = p;
        seconds = s;
        clockAt = now;
        red = r == null ? "" : r;
        blue = b == null ? "" : b;
        winner = w == null ? "" : w;
        mode = m == null ? "" : m;
    }

    /** The split screen: the names under its halves; it ends by itself when nothing more is heard of it. */
    private static String splitLeft = "", splitRight = "", splitSaid = "";
    private static List<String> splitLines = List.of();
    private static double splitLinesFor;
    private static long splitFrom, splitUntil;
    /** One above the other: whoever chats on top, the fight below. */
    private static boolean splitStacked;
    /** The TV being drawn has one picture, whatever the others show. */
    private static boolean whole;
    /** The two pictures come on and go this much later than the word from the server (Curator Media waits until they are live). */
    private static final long SPLIT_LAG = 250;

    public static void split(boolean on, boolean stacked, String left, String right) {
        long now = System.currentTimeMillis();
        if (!on) {
            splitUntil = Math.min(splitUntil, now + SPLIT_LAG);
            return;
        }
        if (now > splitUntil) splitFrom = now + SPLIT_LAG;
        splitUntil = now + 4000;
        splitStacked = stacked;
        int cut = stacked ? left.indexOf('\n') : -1; // name, then what they said
        String words = cut < 0 ? "" : left.substring(cut + 1);
        if (!words.equals(splitSaid)) {
            splitSaid = words;
            splitLinesFor = 0;
        }
        splitLeft = cut < 0 ? left : left.substring(0, cut);
        splitRight = right;
    }

    /** The strip between the chatter above and the fight below: who it is and the clock (Red vs Blue: the score), so neither half has the clock over it. */
    private static void seam(PoseStack ps, MultiBufferSource buf, Font font, double w, double h, long now) {
        if (whole || now < splitFrom || now >= splitUntil || !splitStacked) return;
        double in = Math.min(1, (now - splitFrom) / 350.0), size = h * 0.055;
        in = in * in * (3 - 2 * in);
        fade(ps, buf, -w / 2 * in, w / 2 * in, 0, h * 0.075, 0xD0FF4A00, 0xD0C000FF);
        if (in < 0.6) return;
        boolean battle = mode.equals(BATTLE);
        int time = Math.max(0, seconds - (now - clockAt) / 1000) <= 10 ? pulse(0xFFFF4040, now) : 0xFFFFFFFF;
        text(ps, buf, font, clockText(now), battle ? 0 : w * 0.47, 0, size, w * 0.3, battle ? 0 : 1, time);
        text(ps, buf, font, battle ? red : splitLeft, -w * 0.47, 0, size, w * (battle ? 0.3 : 0.6), -1, battle ? 0xFFFF6A6A : 0xFFFFE27A);
        if (battle) text(ps, buf, font, blue, w * 0.47, 0, size, w * 0.3, 1, 0xFF6AB4FF);
        if (splitSaid.isEmpty()) return;
        // what the chatter says, just over the strip
        double line = h * 0.06, room = w * 0.92 / (line * 0.88 / 9);
        if (Math.abs(room - splitLinesFor) > 0.5) {
            splitLines = wrap(font, battle ? splitLeft + ": " + splitSaid : splitSaid, room, 3);
            splitLinesFor = room;
        }
        int n = splitLines.size();
        double low = h * 0.0375;
        fade(ps, buf, -w / 2, w / 2, low + line * n / 2 + h * 0.006, line * n + h * 0.012, 0xA0000000, 0xA0000000);
        for (int i = 0; i < n; i++) text(ps, buf, font, splitLines.get(i), 0, low + h * 0.006 + line * (n - i - 0.5), line * 0.88, w * 0.95, 0, 0xFFFFFFFF);
    }

    /** At most so many lines; what doesn't fit ends in dots. room: font pixels in a line. */
    private static List<String> wrap(Font font, String s, double room, int most) {
        List<String> out = new ArrayList<>();
        String now = "";
        for (String word : s.split("\\s+")) {
            String more = now.isEmpty() ? word : now + " " + word;
            if (now.isEmpty() || wide(font, more) <= room) {
                now = more;
                continue;
            }
            if (out.size() == most - 1) {
                now += "...";
                break;
            }
            out.add(now);
            now = word;
        }
        if (!now.isEmpty()) out.add(now);
        return out;
    }

    /** The line between the halves, and whose half is whose. */
    private static void halves(PoseStack ps, MultiBufferSource buf, Font font, double w, double h, long now) {
        double in = Math.min(1, (now - splitFrom) / 350.0), y = -h * 0.35, tall = h * 0.12;
        in = in * in * (3 - 2 * in);
        fade(ps, buf, -w * 0.004, w * 0.004, 0, h * in, 0xFFFFC928, 0xFFFF7A00);
        if (splitLeft.isEmpty() && splitRight.isEmpty()) return;
        // the names slide in from the outer edges
        fade(ps, buf, -w / 2, -w / 2 + w * 0.495 * in, y, tall, 0xC0E01030, 0x60500010);
        fade(ps, buf, w / 2 - w * 0.495 * in, w / 2, y, tall, 0x60001050, 0xC01050FF);
        if (in < 0.6) return;
        text(ps, buf, font, splitLeft, -w * 0.25, y, h * 0.085, w * 0.44, 0, 0xFFFFB0B0);
        text(ps, buf, font, splitRight, w * 0.25, y, h * 0.085, w * 0.44, 0, 0xFFB0D8FF);
    }

    public static void gift(String name, String gift, int count, String image, int coins) {
        GiftCards.add(name, gift, count);
        Gift g = new Gift(name, gift, count, image == null ? "" : image, coins);
        // a combo of N shows N pictures (up to 5), one after another
        for (int i = 0; i < Math.min(5, Math.max(1, count)) && QUEUE.size() < 40; i++) QUEUE.addLast(g);
        String text = name + (count > 1 ? " x" + count : "");
        Font font = Minecraft.getInstance().font;
        long now = System.currentTimeMillis();
        long start = now;
        if (!TICKER.isEmpty()) { // queue up behind the last name
            Tick last = TICKER.getLast();
            start = Math.max(now, last.start + (long) ((last.width + TICK_GAP) / TICK_SPEED * 1000));
        }
        if (TICKER.size() < 60) TICKER.addLast(new Tick(text, 0xFFFFFFFF, start, font.width(text)));
        if (image != null && !image.isEmpty() && local(gift) == null) load(image);
    }

    /** Who gave something lately, the newest first. */
    static List<String> givers() {
        List<String> l = new ArrayList<>();
        for (var it = TICKER.descendingIterator(); it.hasNext() && l.size() < 12; ) {
            String n = it.next().text;
            if (!l.contains(n)) l.add(n);
        }
        return l;
    }

    /** The streamer's own picture for this gift, matched by name ("Lion's Mane" = lionsmane.png), or null. */
    private static ResourceLocation local(String gift) {
        if (gift == null) return null;
        String key = gift.toLowerCase(java.util.Locale.ROOT).replaceAll("[^a-z0-9]", "");
        if (key.isEmpty()) return null;
        if (LOCAL.containsKey(key)) return LOCAL.get(key);
        // the folder's own name, then without a plural "s" ("Hand Hearts" = handheart), then a stand-in for gifts it lacks
        String alias = switch (key) {
            case "bouquet" -> "rose";
            default -> key;
        };
        ResourceLocation found = null;
        for (String k : new String[]{key, key.endsWith("s") ? key.substring(0, key.length() - 1) : key, alias}) {
            ResourceLocation loc = ResourceLocation.fromNamespaceAndPath(ClayArena.MODID, "textures/gift/" + k + ".png");
            if (Minecraft.getInstance().getResourceManager().getResource(loc).isPresent()) {
                found = loc;
                break;
            }
        }
        LOCAL.put(key, found);
        return found;
    }

    // ---- finding the TVs ------------------------------------------------------------------------------

    private static void onTick(ClientTickEvent.Post e) {
        Minecraft mc = Minecraft.getInstance();
        TvSaver.tick(mc);
        if (mc.level == null || mc.player == null) {
            screens = List.of();
            return;
        }
        if (mc.level.getGameTime() % 60 == 7) screens = scan(mc.level, mc);
    }

    /** The mode's name on the clock while Red vs Blue is on. */
    private static final String BATTLE = "RED VS BLUE", EXTRACT = "EXTRACTION";

    /** One of the two big modes that never stop. */
    /** The crew's intermission: a longer break, with its own words (Match.PAUSE). */
    static boolean pause() { return mode.equals("INTERMISSION"); }

    static boolean battle() { return mode.equals(BATTLE) || mode.equals(EXTRACT); }

    private static boolean isTv(BlockState s) { return !s.isAir() && TV.equals(BuiltInRegistries.BLOCK.getKey(s.getBlock())); }

    private static List<Screen> scan(Level level, Minecraft mc) {
        var cfg = ClayArena.config();
        BlockPos c = cfg != null && cfg.center != null && cfg.center.length == 3
                ? new BlockPos(cfg.center[0], cfg.center[1], cfg.center[2]) : mc.player.blockPosition();
        if (cfg != null && cfg.versusBuilt > 0 && cfg.versusCenter != null && cfg.versusCenter.length == 3) { // the new versus arena, when that is the nearer one
            BlockPos ring = new BlockPos(cfg.versusCenter[0], cfg.versusCenter[1], cfg.versusCenter[2]);
            if (ring.distSqr(mc.player.blockPosition()) < c.distSqr(mc.player.blockPosition())) c = ring;
        }
        // the big Red vs Blue stadium stands somewhere else
        boolean battle = battle(), giant = false, away = mc.player.blockPosition().distManhattan(c) > 150;
        if (away) c = cfg != null && cfg.rvbCenter != null && cfg.rvbCenter.length == 3 ? new BlockPos(cfg.rvbCenter[0], cfg.rvbCenter[1], cfg.rvbCenter[2]) : c.east(400);
        if (away && cfg != null && cfg.extractionArenaBuilt > 0 && cfg.extractionCenter != null && cfg.extractionCenter.length == 3) { // and the extraction arena elsewhere again
            BlockPos far = new BlockPos(cfg.extractionCenter[0], cfg.extractionCenter[1], cfg.extractionCenter[2]), me = mc.player.blockPosition();
            giant = me.distSqr(far) < me.distSqr(c);
            if (giant) c = far;
        }
        int r = giant ? 84 : away || battle ? 60 : 40;
        Map<BlockPos, Direction> tvs = new HashMap<>();
        int low = c.getY() - 40, high = c.getY() + (r > 40 ? 60 : 25);
        for (int cx = c.getX() - r >> 4; cx <= c.getX() + r >> 4; cx++) for (int cz = c.getZ() - r >> 4; cz <= c.getZ() + r >> 4; cz++) {
            if (!level.hasChunk(cx, cz)) continue;
            var ch = level.getChunk(cx, cz);
            for (int i = 0; i < ch.getSectionsCount(); i++) {
                var sec = ch.getSection(i);
                int y0 = ch.getSectionYFromSectionIndex(i) << 4;
                if (y0 + 15 < low || y0 > high || sec.hasOnlyAir() || !sec.maybeHas(ArenaTvClient::isTv)) continue;
                for (int y = 0; y < 16; y++) for (int x = 0; x < 16; x++) for (int z = 0; z < 16; z++) {
                    BlockState s = sec.getBlockState(x, y, z);
                    if (!isTv(s)) continue;
                    BlockPos p = new BlockPos((cx << 4) + x, y0 + y, (cz << 4) + z);
                    if (p.getY() < low || p.getY() > high || Math.abs(p.getX() - c.getX()) > r || Math.abs(p.getZ() - c.getZ()) > r) continue;
                    tvs.put(p, s.hasProperty(BlockStateProperties.HORIZONTAL_FACING) ? s.getValue(BlockStateProperties.HORIZONTAL_FACING) : Direction.NORTH);
                }
            }
        }
        List<Screen> out = new ArrayList<>();
        Set<BlockPos> done = new HashSet<>();
        for (var en : tvs.entrySet()) {
            if (done.contains(en.getKey())) continue;
            Direction f = en.getValue();
            Direction right = f.getCounterClockWise();
            // one screen = the TVs joined side by side / on top of each other, facing the same way
            List<BlockPos> group = new ArrayList<>();
            ArrayDeque<BlockPos> todo = new ArrayDeque<>();
            todo.add(en.getKey());
            done.add(en.getKey());
            while (!todo.isEmpty()) {
                BlockPos q = todo.poll();
                group.add(q);
                for (BlockPos n : new BlockPos[]{q.relative(right), q.relative(right.getOpposite()), q.above(), q.below()}) {
                    if (!done.contains(n) && tvs.get(n) == f) {
                        done.add(n);
                        todo.add(n);
                    }
                }
            }
            boolean lapis = false, diamond = false, gold = false, iron = false, coal = false, pink = false;
            List<BlockPos> vcrs = new ArrayList<>();
            for (BlockPos q : group) {
                for (Direction d : Direction.values()) {
                    BlockState nb = level.getBlockState(q.relative(d));
                    if (nb.hasBlockEntity() && VCRS.contains(BuiltInRegistries.BLOCK.getKey(nb.getBlock())) && !vcrs.contains(q.relative(d))) vcrs.add(q.relative(d));
                    if (nb.is(Blocks.LAPIS_BLOCK)) lapis = true;
                    if (nb.is(Blocks.DIAMOND_BLOCK)) diamond = true;
                    if (nb.is(Blocks.GOLD_BLOCK)) gold = true;
                    if (nb.is(Blocks.IRON_BLOCK)) iron = true;
                    if (nb.is(Blocks.COAL_BLOCK)) coal = true;
                    if (nb.is(Blocks.PINK_CONCRETE)) pink = true;
                }
            }
            // under the arena: a control room's TV, only what its VCR says goes on it (the panel's overlays never showed there)
            boolean deep = group.get(0).getY() < c.getY() - 10;
            if (deep) lapis = diamond = gold = iron = coal = pink = false;
            boolean free = !lapis && !diamond && !gold; // a TV that has another job keeps it
            int minX = Integer.MAX_VALUE, minY = Integer.MAX_VALUE, minZ = Integer.MAX_VALUE;
            int maxX = Integer.MIN_VALUE, maxY = Integer.MIN_VALUE, maxZ = Integer.MIN_VALUE;
            for (BlockPos q : group) {
                minX = Math.min(minX, q.getX());
                minY = Math.min(minY, q.getY());
                minZ = Math.min(minZ, q.getZ());
                maxX = Math.max(maxX, q.getX());
                maxY = Math.max(maxY, q.getY());
                maxZ = Math.max(maxZ, q.getZ());
            }
            Vec3 mid = new Vec3((minX + maxX + 1) / 2.0, (minY + maxY + 1) / 2.0, (minZ + maxZ + 1) / 2.0);
            Vec3 face = mid.add(f.getStepX() * 0.5, 0, f.getStepZ() * 0.5);
            double w = right.getAxis() == Direction.Axis.X ? maxX - minX + 1 : maxZ - minZ + 1;
            double h = maxY - minY + 1;
            out.add(new Screen(face, f, w, h, lapis, diamond, gold, free && !pink && iron, free && !pink && coal, free && pink, deep, vcrs));
        }
        return out;
    }

    // ---- gift pictures ----------------------------------------------------------------------------------

    /** PNG straight in; anything else (TikTok often serves webp) goes through ImageIO and is re-encoded as PNG. */
    private static NativeImage readImage(byte[] body) throws java.io.IOException {
        try {
            return NativeImage.read(new ByteArrayInputStream(body));
        } catch (Exception notPng) {
            javax.imageio.ImageIO.scanForPlugins(); // the webp reader ships inside another mod's jar
            java.awt.image.BufferedImage bi = javax.imageio.ImageIO.read(new ByteArrayInputStream(body));
            if (bi == null) throw new java.io.IOException("no image reader for this format");
            java.io.ByteArrayOutputStream png = new java.io.ByteArrayOutputStream();
            javax.imageio.ImageIO.write(bi, "png", png);
            return NativeImage.read(new ByteArrayInputStream(png.toByteArray()));
        }
    }

    private static void load(String url) {
        if (PICTURES.containsKey(url) || LOADING.contains(url)) return;
        LOADING.add(url);
        try {
            if (http == null) http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).followRedirects(HttpClient.Redirect.NORMAL).build();
            HttpRequest req = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(8)).GET().build();
            http.sendAsync(req, HttpResponse.BodyHandlers.ofByteArray()).whenComplete((res, err) -> {
                byte[] body = err == null && res != null && res.statusCode() == 200 ? res.body() : null;
                Minecraft.getInstance().execute(() -> {
                    LOADING.remove(url);
                    ResourceLocation loc = null;
                    if (body != null && body.length < 4_000_000) {
                        try {
                            NativeImage img = readImage(body); // owned by the texture from here on
                            loc = ResourceLocation.fromNamespaceAndPath(ClayArena.MODID, "tv_gift/" + (texCount++));
                            Minecraft.getInstance().getTextureManager().register(loc, new DynamicTexture(img));
                        } catch (Exception ex) {
                            loc = null; // unreadable picture: the gift's name is shown instead
                            ClayArena.LOGGER.info("Clay Arena TV: gift picture unreadable ({}): {}", ex.toString(), url);
                        }
                    } else {
                        ClayArena.LOGGER.info("Clay Arena TV: gift picture not downloaded ({}): {}", err != null ? err.toString() : res == null ? "no reply" : "HTTP " + res.statusCode(), url);
                    }
                    PICTURES.put(url, loc);
                    if (PICTURES.size() > 80) { // forget the oldest
                        var it = PICTURES.entrySet().iterator();
                        var old = it.next();
                        if (old.getValue() != null) Minecraft.getInstance().getTextureManager().release(old.getValue());
                        it.remove();
                    }
                });
            });
        } catch (Exception ex) {
            LOADING.remove(url);
            PICTURES.put(url, null);
        }
    }

    // ---- drawing ----------------------------------------------------------------------------------------

    /** The one page the TV being drawn keeps to, "" = all in turn. */
    static String onlyPage = "";

    /** A TV that is black for a moment, while the control panel changes its picture. */
    private record Dark(Matrix4f at, double w, double h, float dark) {}

    /** For the control panel: these overlays as they look on a TV of w x h blocks, the eye at 0, 0, 0 (Curator Media's OverlayPainters). */
    static void preview(PoseStack ps, MultiBufferSource.BufferSource raw, int jobs, String page, boolean alone, double w, double h) {
        onlyPage = page;
        whole = true;
        var cfg = ClayArena.config();
        double inset = cfg == null ? 0.125 : cfg.tvScreenInset;
        Font font = Minecraft.getInstance().font;
        Glow.Source buf = Glow.wrap(raw);
        long now = System.currentTimeMillis();
        if ((jobs & DESK) != 0) FightDeskTv.draw(ps, buf, font, w - 2 * inset, h - 2 * inset, now, null, null, null);
        else words(ps, buf, font, w - 2 * inset, h - 2 * inset, now, jobs, true, alone);
        onlyPage = "";
        whole = false;
        buf.finish();
        raw.endBatch();
        letters(raw, font);
    }

    /** Everything over one TV's picture. taped: its VCR says what (no jobs then: nothing at all); alone: no camera behind it. */
    private static void words(PoseStack ps, Glow.Source buf, Font font, double sw, double sh, long now, int jobs, boolean taped, boolean alone) {
        boolean battle = battle(), arena = (jobs & CLOCK) != 0, queue = (jobs & CARD) != 0, board = (jobs & BOARD) != 0, ads = (jobs & ADS) != 0, howto = (jobs & HOWTO) != 0, likes = (jobs & LIKES) != 0;
        boolean wide = sw >= sh * WideTv.FROM; // a long line of TVs
        if (taped && jobs == 0 || wide) { // (the crew took everything off it: not even the drop party)
            if (jobs == LIKES) LikeTv.draw(ps, buf, font, sw, sh, now);
            else if (!taped || jobs != 0) WideTv.draw(ps, buf, font, sw, sh, now, jobs, alone);
            return;
        }
        if (taped && jobs != LIKES && sh >= sw * WideTv.TALL) {
            WideTv.tall(ps, buf, font, sw, sh, now, jobs, alone);
            return;
        }
        boolean plain = !arena && !queue && !board && !ads && !howto && !likes; // a TV without a job only shows the drop party
        if (plain || PartyTv.on(now) && (ads || howto)) {
            PartyTv.draw(ps, buf, font, sw, sh, now, !plain, false);
        } else if (likes) {
            LikeTv.draw(ps, buf, font, sw, sh, now);
        } else if ((ads || howto) && alone) { // no fight behind it: big words that run through
            WideTv.pages(ps, buf, font, sw, sh, now, TvAds.pages(ads, howto, now, onlyPage));
        } else if (ads || howto) {
            ads(ps, buf, font, sw, sh, now, TvAds.pages(ads, howto, now, onlyPage));
        } else if (battle && queue) {
            teams(ps, buf, font, sw, sh, now);
        } else if (board) {
            leaderboard(ps, buf, font, sw, sh, now);
        } else if (queue && arena) {
            // the fight card at the top, the pool at the bottom, the clock and gifts in between
            fightCard(ps, buf, font, sw, sh, now);
            poolList(ps, buf, font, sw, sh, now);
            ps.pushPose();
            ps.translate(0, sh * -0.04, 0);
            draw(ps, buf, font, sw, sh * 0.4, now);
            ps.popPose();
            seam(ps, buf, font, sw, sh, now);
        } else if (queue) {
            fightCard(ps, buf, font, sw, sh, now);
            poolList(ps, buf, font, sw, sh, now);
        } else {
            draw(ps, buf, font, sw, sh, now);
            seam(ps, buf, font, sw, sh, now);
        }
        if (!plain && !ads && !howto) PartyTv.draw(ps, buf, font, sw, sh, now, false, queue && arena);
    }

    private static void onRender(RenderLevelStageEvent e) {
        if (e.getStage() != RenderLevelStageEvent.Stage.AFTER_TRANSLUCENT_BLOCKS || screens.isEmpty()) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null) return;
        long now = System.currentTimeMillis();
        // gift pictures: a new one every 0.12 s while any are waiting, at most 9 on screen
        if (!QUEUE.isEmpty() && now - lastDrop >= 120 && DROPS.size() < 16) {
            Gift g = QUEUE.pollFirst();
            double lc = Math.log10(Math.max(1, g.coins) + 1);
            // 0 for a rose (1 coin), 1 for a Galaxy (1,000 coins)
            double r = Math.max(0, (lc - Math.log10(2)) / (3 - Math.log10(2)));
            // size: a rose 0.15 (70% smaller than before), 5 coins ~0.30, 100 ~0.69, Galaxy 1.0; above that it keeps growing
            double scale = 1.2 * (lc <= 3 ? 0.15 + 0.85 * r : 1 + 0.45 * (lc - 3)); // +20% across the board
            // hang: a rose drops at once, 5 coins ~0.4 s, 100 ~1.45 s, Galaxy 2.3 s, then much longer (10k ~5.3 s, max 9 s)
            double hangS = lc <= 3 ? 2.3 * r : 2.3 + 3.0 * (lc - 3);
            long hang = (long) ((1 + Math.min(9, hangS)) * 1000); // one more second before every drop
            // anywhere on the screen
            DROPS.add(new Drop(g, (float) (random.nextDouble() * 2 - 1), (float) (random.nextDouble() * 2 - 1), (float) scale, now, hang));
            lastDrop = now;
        }
        DROPS.removeIf(d -> now - d.born > d.hang + 2500);
        while (!TICKER.isEmpty() && (now - TICKER.peekFirst().start) / 1000f * TICK_SPEED > 4000 + TICKER.peekFirst().width) TICKER.pollFirst();
        var cfg = ClayArena.config();
        double inset = cfg == null ? 0.125 : cfg.tvScreenInset;
        Vec3 cam = e.getCamera().getPosition();
        PoseStack ps = e.getPoseStack();
        MultiBufferSource.BufferSource raw = mc.renderBuffers().bufferSource();
        Glow.Source buf = Glow.wrap(raw); // a little emission, so shaders don't dull the screens
        List<Dark> darks = new ArrayList<>();
        for (Screen s : screens) {
            if (s.center.distanceToSqr(cam) > 130 * 130 || !TvSaver.wordsSeen(s.center, s.facing, s.width, s.height, cam, e.getFrustum())) continue;
            if (s.deep && (s.vcrs.isEmpty() || !TapeLink.there() || TapeLink.jobs(mc.level, s.vcrs) < 0)) continue;
            ps.pushPose();
            ps.translate(s.center.x - cam.x, s.center.y - cam.y, s.center.z - cam.z);
            ps.mulPose(Axis.YP.rotationDegrees(-s.facing.toYRot()));
            ps.translate(0, 0, Math.min(0.4, 0.00012 * s.center.distanceToSqr(cam))); // far away the text would sink into the picture
            double sw = s.width - 2 * inset, sh = s.height - 2 * inset;
            int tapes = s.vcrs.isEmpty() || !TapeLink.there() ? -1 : TapeLink.jobs(mc.level, s.vcrs), jobs = tapes < 0 ? s.jobs() : tapes;
            BlockPos desk = tapes > 0 && (jobs & DESK) != 0 ? TapeLink.desk(mc.level, s.vcrs) : null;
            if (desk != null) FightDeskTv.draw(ps, buf, mc.font, sw, sh, now, desk, s.center, s.facing);
            else {
                onlyPage = tapes > 0 ? TapeLink.page(mc.level, s.vcrs) : "";
                whole = !s.vcrs.isEmpty() && TapeLink.there() && !TapeLink.split(mc.level, s.vcrs);
                words(ps, buf, mc.font, sw, sh, now, jobs, tapes >= 0, tapes > 0 && TapeLink.alone(mc.level, s.vcrs));
                onlyPage = "";
                whole = false;
            }
            float dark = s.vcrs.isEmpty() || !TapeLink.there() ? 0 : TapeLink.dark(mc.level, s.vcrs);
            if (dark > 0) darks.add(new Dark(new Matrix4f(ps.last().pose()), sw, sh, dark));
            ps.popPose();
        }
        buf.finish();
        raw.endBatch();
        letters(raw, mc.font);
        if (darks.isEmpty()) return;
        for (Dark d : darks) { // the panel fades to another picture: over the words too
            VertexConsumer vc = raw.getBuffer(RenderType.textBackground());
            Matrix4f m = ArenaText.pulled(d.at, WORDS + 12);
            float x = (float) (d.w / 2), y = (float) (d.h / 2);
            int black = (int) (d.dark * 255) << 24;
            vc.addVertex(m, -x, -y, Z).setColor(black).setLight(0xF000F0);
            vc.addVertex(m, x, -y, Z).setColor(black).setLight(0xF000F0);
            vc.addVertex(m, x, y, Z).setColor(black).setLight(0xF000F0);
            vc.addVertex(m, -x, y, Z).setColor(black).setLight(0xF000F0);
        }
        raw.endBatch();
    }

    private static void draw(PoseStack ps, MultiBufferSource buf, Font font, double w, double h, long now) {
        if (w <= 0.05 || h <= 0.05) return;
        String clock = clockText(now);
        String p = phase >= 0 && phase < PHASES.length ? PHASES[phase] : "IDLE";
        boolean between = p.equals("IDLE") || p.equals("RESULTS"), split = !whole && now >= splitFrom && now < splitUntil;
        if (split && !splitStacked) halves(ps, buf, font, w, h, now);
        if (split) phaseSince = Math.min(phaseSince, now - 2500); // both sides on the screen: the clock stays small at the top, off their faces
        if (split && splitStacked) {
            // (the clock is on the strip in the middle)
        } else if (p.equals("RESULTS") && winner.length() > 1) {
            // first the winner: the words at the edges, so the cameras' picture of them stays free
            boolean r = winner.charAt(0) == '0';
            fade(ps, buf, -w / 2, w / 2, h * 0.38, h * 0.17, 0xB0FF6A00, 0xB0FF0080);
            rainbow(ps, buf, font, "\u2605 WINNER \u2605", 0, h * 0.38, h * 0.13, w * 0.94, now, 0.10f, 0.10f);
            fade(ps, buf, -w / 2, w / 2, -h * 0.28, h * 0.17, r ? 0xB0FF1030 : 0xB01050FF, r ? 0xB0FF7A00 : 0xB000C8FF);
            text(ps, buf, font, winner.substring(1), 0, -h * 0.28, h * 0.13, w * 0.94, 0, pulse(r ? 0xFFFF7A7A : 0xFF7AC0FF, now));
        } else if (between && (!red.isEmpty() || !blue.isEmpty())) {
            // then the next pair, red above blue, with the game mode underneath and the time until they walk out
            long left = Math.max(0, seconds - (now - clockAt) / 1000);
            fade(ps, buf, -w / 2, w / 2, h * 0.40, h * 0.13, 0xA0FF4A00, 0xA0C000FF);
            rainbow(ps, buf, font, left > 0 ? String.format(pause() ? "INTERMISSION  %d:%02d" : "NEXT MATCH  %d:%02d", left / 60, left % 60) : "NEXT MATCH", 0, h * 0.40, h * 0.10, w * 0.94, now, 0.10f, 0.10f);
            if (!red.isEmpty()) {
                fade(ps, buf, -w / 2, w / 2, h * 0.21, h * 0.15, 0xA0E01030, 0x20500010);
                text(ps, buf, font, red, 0, h * 0.21, h * 0.12, w * 0.92, 0, 0xFFFF7A7A);
            }
            text(ps, buf, font, "VS", 0, h * 0.085, h * 0.07, w * 0.9, 0, pulse(0xFFFFE040, now));
            if (!blue.isEmpty()) {
                fade(ps, buf, -w / 2, w / 2, -h * 0.04, h * 0.15, 0x20001050, 0xA01050FF);
                text(ps, buf, font, blue, 0, -h * 0.04, h * 0.12, w * 0.92, 0, 0xFF7AC0FF);
            }
            if (!mode.isEmpty() && !pause()) {
                fade(ps, buf, -w / 2, w / 2, -h * 0.26, h * 0.12, 0xB08A00FF, 0xB0FF0090);
                rainbow(ps, buf, font, "\u2605 " + mode + " \u2605", 0, -h * 0.26, h * 0.09, w * 0.94, now, 0.11f, 0.12f);
            }
        } else {
            // the clock: big in the middle for 2 s, then it slides to the top, out of the way
            double a = Math.max(0, Math.min(1, (now - phaseSince - 2000) / 450.0));
            a = a * a * (3 - 2 * a);
            double y = a * h * 0.41, size = h * 0.26 + (h * 0.10 - h * 0.26) * a;
            fade(ps, buf, -w / 2, w / 2, y, size * 1.3, 0xA0FF4A00, 0xA0C000FF);
            long left = Math.max(0, seconds - (now - clockAt) / 1000);
            if (p.equals("FIGHT") && left <= 10 && !mode.equals(EXTRACT)) text(ps, buf, font, clock, 0, y, size, w * 0.94, 0, pulse(0xFFFF4040, now)); // the last seconds
            else rainbow(ps, buf, font, clock, 0, y, size, w * (battle() ? 0.3 : 0.94), now, 0.11f, 0.08f);
            if (battle()) { // the score on both sides of the clock, the next wave under it
                double small = size * 0.5, under = y - size * 0.65 - small * 0.65;
                fade(ps, buf, -w / 2, w / 2, under, small * 1.3, 0x90300050, 0x90002060);
                text(ps, buf, font, winner, 0, under, small, w * 0.9, 0, 0xFFFFE27A);
                text(ps, buf, font, red, -w * 0.47, y, size * 0.95, w * 0.3, -1, 0xFFFF6A6A);
                text(ps, buf, font, blue, w * 0.47, y, size * 0.95, w * 0.3, 1, 0xFF6AB4FF);
            }
        }
        drops(ps, buf, font, w, h, now);
        ticker(ps, buf, font, w, h, now);
    }

    /** The fight card across the top, see-through over the live picture: the fight that is on or next glows, done ones show who won. */
    private static void fightCard(PoseStack ps, MultiBufferSource buf, Font font, double w, double h, long now) {
        double line = h * 0.045, y = h / 2 - h * 0.027;
        int fights = card.size() / 2, at = Math.max(0, won.indexOf('-'));
        if (!won.contains("-")) at = fights;
        fade(ps, buf, -w / 2, w / 2, y, h * 0.052, 0xA0FF4A00, 0xA0C000FF);
        rainbow(ps, buf, font, pause() ? clockText(now) : fights == 0 ? "WAITING FOR FIGHTERS" : "\u2694 " + (event.startsWith("=") ? event.substring(1) + " " : "") + "FIGHT CARD \u2694", 0, y, h * 0.042, w * 0.9, now, 0.08f, 0.10f);
        y -= h * 0.004;
        for (int i = 0; i < fights; i++) {
            y -= line;
            boolean on = i == at, done = i < at, special = i == fights - 1 && !event.isEmpty() && !event.startsWith("=");
            double th = h * 0.036;
            if (special) { // its own banner above the names
                fade(ps, buf, -w / 2, w / 2, y, line, 0xB08A00FF, 0xB0FF0090);
                rainbow(ps, buf, font, "\u2605 " + event.toUpperCase(java.util.Locale.ROOT) + " \u2605", 0, y, th * 1.05, w * 0.96, now, 0.11f, 0.12f);
                y -= line;
            }
            int a = on ? 0xA0 : done ? 0x30 : 0x60;
            // a big team has its names in lines of two; the row grows with it
            String[] reds = card.get(i * 2).split("\n"), blues = card.get(i * 2 + 1).split("\n");
            int rows = Math.max(reds.length, blues.length);
            double top = y, tall = line * (rows - 0.06);
            y -= line * (rows - 1) / 2;
            fade(ps, buf, -w / 2, 0, y, tall, a << 24 | 0xE01030, a / 3 << 24 | 0x500010);
            fade(ps, buf, 0, w / 2, y, tall, a / 3 << 24 | 0x001050, a << 24 | 0x1050FF);
            char r = i < won.length() ? won.charAt(i) : '-';
            text(ps, buf, font, on ? (live ? "NOW" : "NEXT") : done ? "\u2714" : String.valueOf(i + 1), -w * 0.485, y, th * 0.8, w * 0.1, -1, on ? pulse(0xFFFFE040, now) : 0xFFFFD080);
            for (int k = 0; k < reds.length; k++) text(ps, buf, font, reds[k], -w * 0.045, top - line * (k + (rows - reds.length) / 2.0), th, w * 0.33, 1, done && r != '0' ? 0xFF9A6A6A : 0xFFFF7A7A);
            boolean grudge = i < grudges.length() && grudges.charAt(i) == '1';
            text(ps, buf, font, grudge ? "\u2694" : "vs", 0, y, th * (grudge ? 1.05 : 0.7), w * 0.06, 0, grudge ? pulse(0xFFFF7A00, now) : 0xFFFFFFFF); // crossed swords: these two asked for it
            for (int k = 0; k < blues.length; k++) text(ps, buf, font, blues[k], w * 0.045, top - line * (k + (rows - blues.length) / 2.0), th, w * 0.33, -1, done && r != '1' ? 0xFF6A7A9A : 0xFF7AC0FF);
            if (done) text(ps, buf, font, "WON", r == '0' ? -w * 0.385 : w * 0.485, y, th * 0.7, w * 0.08, r == '0' ? -1 : 1, 0xFF5CFF90);
            y = top - line * (rows - 1);
        }
    }

    /** Red vs Blue: the score, the clock, and the best ten of each team down the sides, over the live picture. */
    private static void teams(PoseStack ps, MultiBufferSource buf, Font font, double w, double h, long now) {
        double head = h * 0.085, y = h / 2 - head / 2;
        fade(ps, buf, -w / 2, 0, y, head, 0xC0E01030, 0x60500010);
        fade(ps, buf, 0, w / 2, y, head, 0x60001050, 0xC01050FF);
        text(ps, buf, font, red, -w * 0.47, y, head * 0.75, w * 0.32, -1, 0xFFFFB0B0);
        text(ps, buf, font, blue, w * 0.47, y, head * 0.75, w * 0.32, 1, 0xFFB0D8FF);
        rainbow(ps, buf, font, clockText(now), 0, y, head * 0.7, w * 0.26, now, 0.11f, 0.08f);
        double line = h * 0.033; // five of each side: with the score that is the top quarter of the screen
        for (int i = 0; i < card.size() && i < 20; i++) {
            String n = card.get(i);
            if (n.isEmpty() || i % 10 >= 5) continue;
            boolean r = i < 10;
            double at = y - head / 2 - line * (i % 10 + 0.65);
            fade(ps, buf, r ? -w / 2 : w * 0.18, r ? -w * 0.18 : w / 2, at, line * 0.92, r ? 0x90C01030 : 0x08001050, r ? 0x08500010 : 0x901050E0);
            text(ps, buf, font, n, r ? -w * 0.485 : w * 0.485, at, line * 0.78, w * 0.29, r ? -1 : 1, i % 10 == 0 ? pulse(r ? 0xFFFFA0A0 : 0xFFA0D0FF, now) : 0xFFFFFFFF);
        }
    }

    /** The pool across the bottom: five columns of six, the names slide up and down as they gain or lose places. */
    private static void poolList(PoseStack ps, MultiBufferSource buf, Font font, double w, double h, long now) {
        if (pool.isEmpty()) return;
        int cols = 5, rows = Math.max(6, (pool.size() + cols - 1) / cols);
        double band = h * 0.25, top = -h / 2 + band, line = band / (rows + 1.1), cw = w / cols;
        fade(ps, buf, -w / 2, w / 2, top - line * 0.5, line, 0xA000A0A0, 0xA06000FF);
        rainbow(ps, buf, font, "THE POOL: gifts, likes, shares and chat move you up", 0, top - line * 0.5, line * 0.82, w * 0.96, now, 0.45f, 0.04f);
        fade(ps, buf, -w / 2, w / 2, top - line - (band - line) / 2, band - line, 0x60003040, 0x60200050);
        double step = slideAt == 0 ? 1 : 1 - Math.exp(-Math.min(500, now - slideAt) / 220.0);
        slideAt = now;
        for (int i = 0; i < pool.size(); i++) {
            String n = pool.get(i);
            final int place = i;
            double[] s = SLIDE.computeIfAbsent(n, k -> new double[]{place + 3, place, 0, 0});
            if (s[1] != i) { // {where it is drawn, its place, when it moved, up or down}
                s[3] = i < s[1] ? 1 : -1;
                s[2] = now;
                s[1] = i;
            }
            s[0] += (i - s[0]) * step;
            if (Math.abs(i - s[0]) < 0.01) s[0] = i;
            // the way between two columns goes over the edge: out at the bottom of one, in at the top of the next
            int col = Math.min(cols - 1, Math.max(0, (int) Math.floor((s[0] + 0.5) / rows)));
            double y = top - line * (1.6 + s[0] - col * rows), x = -w / 2 + cw * col;
            boolean moved = s[2] > 0 && now - s[2] < 4000, up = s[3] > 0;
            // going up lights the whole name; the next ten in (they make the next card's fights) are gold, then it cools down
            int color = moved && up ? pulse(0xFF50FF80, now) : i < 8 ? 0xFFFFE27A : i < 16 ? 0xFFFFFFFF : 0xFFBFD8FF;
            text(ps, buf, font, moved ? up ? "\u25B2" : "\u25BC" : String.valueOf(i + 1), x + cw * 0.15, y, line * 0.72, cw * 0.12, 1, moved ? up ? 0xFF50FF80 : 0xFFFF7060 : 0xFF9FE8E8);
            long[] did = moved && up ? DID.get(n) : null;
            int signs = did == null || now - did[1] > 6000 ? 0 : (int) did[0];
            int many = Integer.bitCount(signs), at = 0; // one behind the name, more of them two high
            double room = cw * (many == 0 ? 0.78 : many < 3 ? 0.69 : 0.62), size = line * 0.88;
            text(ps, buf, font, n, x + cw * 0.19, y, size, room, -1, color);
            // what got them up there, small, behind the name
            double sx = x + cw * 0.215 + Math.min(room, font.width(n) * size / 9);
            for (int b = 0; b < 4; b++) {
                if ((signs >> b & 1) == 0) continue;
                text(ps, buf, font, DID_SIGNS[b], sx + cw * 0.075 * (at / 2), many == 1 ? y : y + line * (at % 2 == 0 ? 0.24 : -0.24), line * (many == 1 ? 0.62 : 0.46), cw * 0.09, -1, DID_COLORS[b]);
                at++;
            }
        }
    }

    private static final int[] STAT_COLORS = {0xFF3D8B, 0xFFC400, 0xFF5A1F, 0xFF8A00, 0xB04CFF, 0x22D3FF, 0x3DFF8B, 0x5C8CFF};
    private static final String[] STAT_ICONS = {"\u2764", "\u2666", "\u2694", "\u26A1", "\u2620", "\u2726", "\u270E", "\u231B"};

    /**
     * The stream's leaderboard: the top 10 by wins in the top quarter, the leaders of the fun stats along the
     * bottom. It lies over the live picture, so the middle stays free and everything is see-through.
     */
    private static void leaderboard(PoseStack ps, MultiBufferSource buf, Font font, double w, double h, long now) {
        if (w <= 0.05 || h <= 0.05) return;
        double top = h / 2, head = h * 0.05, row = h * 0.0395;
        fade(ps, buf, -w / 2, w / 2, top - head / 2, head, 0xB0FF6A00, 0xB0FF0080);
        rainbow(ps, buf, font, battle() ? mode.equals(EXTRACT) ? "\u2605 MOST KNOCKOUTS \u2605" : "\u2605 MOST KNOCKOUTS THIS MATCH \u2605" : "\u2605 TOP 10 WINS \u2605", 0, top - head / 2, head * 0.8, w * 0.94, now, 0.10f, 0.10f);
        for (int i = 0; i < 10; i++) { // 1 to 5 on the left, 6 to 10 on the right
            double x = i < 5 ? -w / 2 : 0, y = top - head - row * (i % 5 + 0.55);
            boolean there = boardWins.size() > i * 3 + 2;
            int glow = i == 0 ? 0xFFB400 : i == 1 ? 0x9FC4E8 : i == 2 ? 0xE0702A : i < 5 ? 0x9020FF : 0x0080FF;
            fade(ps, buf, x, x + w / 2, y, row * 0.92, (i == 0 ? 0xB0 : i < 3 ? 0x90 : 0x68) << 24 | glow, 0x08 << 24 | glow);
            text(ps, buf, font, String.valueOf(i + 1), x + w * 0.05, y, row * 0.82, w * 0.04, 1, i == 0 ? pulse(0xFFFFE040, now) : 0xFF000000 | mix(glow, 0xFFFFFF, 0.55));
            if (!there) {
                text(ps, buf, font, i == 0 ? battle() ? "nobody yet" : "no wins yet" : "...", x + w * 0.065, y, row * 0.7, w * 0.3, -1, 0xFFB0B0C8);
                continue;
            }
            if (i == 0) rainbow(ps, buf, font, boardWins.get(0), x + w * 0.065, y, row * 0.84, w * 0.28, now, 0.11f, 0.05f, -1);
            else text(ps, buf, font, boardWins.get(i * 3), x + w * 0.065, y, row * 0.82, w * 0.28, -1, i == 1 ? 0xFFE8F4FF : i == 2 ? 0xFFFFB27A : 0xFFFFFFFF);
            String wins = boardWins.get(i * 3 + 1);
            text(ps, buf, font, wins + (battle() ? " KO" : wins.equals("1") ? " win" : " wins"), x + w * 0.485, y, row * 0.78, w * 0.13, 1, 0xFF6CFF8C);
        }
        // the fun stats: four lines of two, each in its own color
        double line = h * 0.047, from = -h / 2 + line * 4.05;
        for (int i = 0; i * 3 + 2 < boardStats.size() && i < 8; i++) {
            double x = i % 2 == 0 ? -w / 2 : 0, y = from - line * (i / 2 + 0.5);
            int c = STAT_COLORS[i];
            fade(ps, buf, x, x + w / 2, y, line * 0.92, 0xA0 << 24 | c, 0x18 << 24 | c);
            String who = boardStats.get(i * 3 + 1);
            text(ps, buf, font, STAT_ICONS[i] + " " + boardStats.get(i * 3), x + w * 0.012, y, line * 0.6, w * 0.17, -1, 0xFF000000 | mix(c, 0xFFFFFF, 0.65));
            text(ps, buf, font, who.isEmpty() ? "nobody yet" : who, x + w * 0.2, y, line * (who.isEmpty() ? 0.55 : 0.68), w * 0.165, -1, who.isEmpty() ? 0xFFB0B0C8 : 0xFFFFFFFF);
            text(ps, buf, font, boardStats.get(i * 3 + 2), x + w * 0.488, y, line * 0.6, w * 0.115, 1, 0xFFFFE860);
        }
    }

    /** The colors of an advertising page (left, right), its lines' own colors, the hue its headline runs around. */
    static final int[][] AD_COLORS = {{0x5865F2, 0xC000FF}, {0xFF4A00, 0xFF0080}, {0xE01030, 0x1050FF}, {0x00A878, 0x0080FF}, {0x8A00FF, 0xFF0090}};
    static final float[] AD_HUES = {0.75f, 0.10f, 0.95f, 0.45f, 0.85f};
    static final long AD_MS = 9000;

    /** The advertising: the Discord, the commands, the day's news, one page after another, see-through over the live picture. */
    private static void ads(PoseStack ps, MultiBufferSource buf, Font font, double w, double h, long now, List<TvAds.Page> pages) {
        if (w <= 0.05 || h <= 0.05 || pages.isEmpty()) return;
        int at = (int) (now / AD_MS % pages.size());
        long age = pages.size() == 1 ? AD_MS : now % AD_MS; // (one that stays does not start over)
        TvAds.Page page = pages.get(at);
        int[] c = AD_COLORS[at % AD_COLORS.length];
        double head = h * 0.17, y = h / 2 - head / 2;
        fade(ps, buf, -w / 2, w / 2, y, head, 0xB0 << 24 | c[0], 0xB0 << 24 | c[1]);
        double beat = 1 + 0.03 * Math.sin(now / 260.0);
        rainbow(ps, buf, font, "\u2605 " + page.title() + " \u2605", 0, y, head * 0.62 * beat * pop(age), w * 0.9 * beat * pop(age), now, AD_HUES[at % AD_HUES.length], 0.12f);
        // the lines pop in one after another; a short page has bigger ones
        int n = page.lines().size();
        double foot = h * 0.08, room = h - head - foot, line = Math.min(room / n, h * 0.2), y0 = h / 2 - head - (room - line * n) / 2;
        for (int i = 0; i < n; i++) {
            TvAds.Line l = page.lines().get(i);
            double k = pop(age - 350 - i * 260L), ly = y0 - line * (i + 0.5);
            if (k <= 0) continue;
            int left = mix(c[0], c[1], n < 2 ? 0 : i / (n - 1.0)), right = mix(c[1], c[0], n < 2 ? 0 : i / (n - 1.0));
            fade(ps, buf, -w / 2 * Math.min(1, k), w / 2 * Math.min(1, k), ly, line * 0.88, 0x90 << 24 | left, 0x38 << 24 | right);
            double size = line * 0.56 * k;
            boolean lit = (now / 900) % n == i; // the light walks down the lines
            if (l.cmd().isEmpty()) text(ps, buf, font, l.text(), 0, ly, size, w * 0.92 * k, 0, lit ? pulse(0xFFFFE27A, now) : 0xFFFFFFFF);
            else {
                text(ps, buf, font, l.cmd(), -w * 0.47, ly, size, w * 0.36 * k, -1, lit ? pulse(0xFFFFE040, now) : 0xFFFFE27A);
                text(ps, buf, font, l.text(), w * 0.47, ly, size * 0.9, w * 0.54 * k, 1, 0xFFFFFFFF);
            }
        }
        // which page this is
        for (int i = 0; i < pages.size(); i++) text(ps, buf, font, "\u2666", (i - (pages.size() - 1) / 2.0) * h * 0.07, -h / 2 + foot / 2, h * (i == at ? 0.06 : 0.04), w, 0, i == at ? pulse(0xFFFFE040, now) : 0xFFB0B0C8);
    }

    /** 0 before its time, then up to full size with a small overshoot. */
    private static double pop(long ms) {
        double t = Math.max(0, Math.min(1, ms / 260.0));
        return t < 0.7 ? 1.08 * t / 0.7 : 1.08 - 0.08 * (t - 0.7) / 0.3;
    }

    // ---- colors that move: these screens lie over the live picture, so the color sits in fades, outlines and moving light --------

    static int mix(int a, int b, double k) {
        int r = 0;
        for (int s = 0; s <= 16; s += 8) r |= (int) ((a >> s & 255) * (1 - k) + (b >> s & 255) * k) << s;
        return r;
    }

    /** A color that breathes towards white. */
    private static int pulse(int argb, long now) { return argb & 0xFF000000 | mix(argb, 0xFFFFFF, 0.35 + 0.35 * Math.sin(now / 160.0)); }

    /** A see-through strip that fades from one color (left) to the other (right). */
    static void fade(PoseStack ps, MultiBufferSource buf, double x0, double x1, double cy, double height, int left, int right) {
        VertexConsumer vc = buf.getBuffer(RenderType.textBackground());
        Matrix4f m = ArenaText.pulled(ps.last().pose(), STRIPS);
        float y0 = (float) (cy - height / 2), y1 = (float) (cy + height / 2);
        vc.addVertex(m, (float) x0, y0, Z).setColor(left).setLight(0xF000F0);
        vc.addVertex(m, (float) x1, y0, Z).setColor(right).setLight(0xF000F0);
        vc.addVertex(m, (float) x1, y1, Z).setColor(right).setLight(0xF000F0);
        vc.addVertex(m, (float) x0, y1, Z).setColor(left).setLight(0xF000F0);
    }

    /** Words whose letters run through the colors around a hue (0..1), moving. */
    static void rainbow(PoseStack ps, MultiBufferSource buf, Font font, String s, double x, double cy, double height, double maxWidth, long now, float hue, float reach) {
        rainbow(ps, buf, font, s, x, cy, height, maxWidth, now, hue, reach, 0);
    }

    private static void rainbow(PoseStack ps, MultiBufferSource buf, Font font, String s, double x, double cy, double height, double maxWidth, long now, float hue, float reach, int align) {
        var words = ArenaText.rainbow(s, now, hue, reach);
        outlined(ps, buf, font, words.getVisualOrderText(), x, cy, height, maxWidth, align, 0xFFFFFFFF);
    }

    /** Text without a backing strip, at (x, cy): align -1 starts there, 0 is centred, 1 ends there. Shrunk to fit the width. */
    static void text(PoseStack ps, MultiBufferSource buf, Font font, String s, double x, double cy, double height, double maxWidth, int align, int argb) {
        Said t = said(font, s);
        List<EmotePics.Piece> parts = t.parts;
        if (parts != null) {
            pictured(ps, font, parts, x, cy, height, maxWidth, align, argb);
            return;
        }
        outlined(ps, t.words, t.wide, x, cy, height, maxWidth, align, argb);
    }

    /** How long it is in font pixels, emotes as the pictures they are drawn as. */
    static float wide(Font font, String s) {
        Said t = said(font, s);
        if (t.parts == null) return t.wide;
        float w = 0;
        for (var p : t.parts) w += p.picture() ? p.pic().wide() * EMOTE : font.width(p.text());
        return w;
    }

    /** A line as it goes on a screen, worked out once: the same words come back in every picture. The emotes in it are asked for again twice a second (they may just have arrived). */
    private static final class Said {
        net.minecraft.util.FormattedCharSequence words;
        float wide;
        List<EmotePics.Piece> parts;
        long asked;
    }

    private static final java.util.Map<String, Said> SAID = new java.util.HashMap<>();
    private static Font saidIn;

    /** New resources can bring another font. */
    static void clear() {
        SAID.clear();
        BakedText.forgetPlain();
    }

    private static Said said(Font font, String s) {
        if (SAID.size() > 1500 || saidIn != font) clear();
        saidIn = font;
        Said t = SAID.get(s);
        long now = System.currentTimeMillis();
        if (t == null) {
            SAID.put(s, t = new Said());
            t.words = net.minecraft.network.chat.Component.literal(s).getVisualOrderText();
            t.wide = font.width(t.words);
            StringBuilder shown = new StringBuilder();
            t.words.accept((n, style, cp) -> {
                shown.appendCodePoint(cp);
                return true;
            });
            if (s.indexOf('\u00A7') < 0) BakedText.plain(t.words, shown.toString());
        }
        if (now - t.asked >= 500) {
            t.asked = now;
            t.parts = EmotePics.line(s);
        }
        return t;
    }

    /** Words waiting to be drawn over the strips: where (the baseline's place on the screen, and how big), and their color. */
    private record Letters(net.minecraft.util.FormattedCharSequence s, float left, int argb, Matrix4f at) {}
    private static final List<Letters> LETTERS = new ArrayList<>();
    /** The emotes among them, as high as the letters. */
    private record Emote(EmotePics.Pic pic, float left, int argb, Matrix4f at) {}
    private static final List<Emote> EMOTES = new ArrayList<>();
    private static final float EMOTE = 8;

    /** A line with emotes in it: words and pictures one after another, placed and shrunk like any other line. */
    private static void pictured(PoseStack ps, Font font, List<EmotePics.Piece> parts, double x, double cy, double height, double maxWidth, int align, int argb) {
        float tw = 0;
        for (var p : parts) tw += p.picture() ? p.pic().wide() * EMOTE : font.width(p.text());
        double k = Math.min(height / 9.0, maxWidth / tw);
        float left = align < 0 ? 0 : align > 0 ? -tw : -tw / 2f;
        ps.pushPose();
        ps.translate(x, cy + 4 * k, Z);
        Matrix4f at = ArenaText.pulled(ps.last().pose(), WORDS).scale((float) k, (float) -k, (float) k);
        for (var p : parts) {
            if (p.picture()) {
                EMOTES.add(new Emote(p.pic(), left, argb & 0xFF000000 | 0xFFFFFF, at));
                left += p.pic().wide() * EMOTE;
            } else {
                LETTERS.add(new Letters(net.minecraft.network.chat.Component.literal(p.text()).getVisualOrderText(), left, argb, at));
                left += font.width(p.text());
            }
        }
        ps.popPose();
    }

    /** The words go over the strips and the pictures, letters and outline in one flat piece. */
    private static void letters(MultiBufferSource.BufferSource raw, Font font) {
        Glow.Source glow = Glow.wrap(raw);
        for (Letters l : LETTERS) BakedText.draw(font, l.s, l.left, 0, l.at, raw, glow, l.argb);
        glow.finish();
        if (!EMOTES.isEmpty()) {
            Glow.Source dim = Glow.wrap(raw, 0.4f); // as in the chat bubbles
            long ms = System.currentTimeMillis();
            for (Emote e : EMOTES) ChatBubbles.quad(dim.getBuffer(e.pic.seen()), e.at, e.pic, e.left, -0.5f, EMOTE, e.argb, ms);
            dim.finish();
            EMOTES.clear();
        }
        raw.endBatch();
        LETTERS.clear();
    }

    /** Drawn with a dark outline, so it reads over any picture. */
    private static void outlined(PoseStack ps, MultiBufferSource buf, Font font, net.minecraft.util.FormattedCharSequence s, double x, double cy, double height, double maxWidth, int align, int argb) {
        outlined(ps, s, font.width(s), x, cy, height, maxWidth, align, argb);
    }

    private static void outlined(PoseStack ps, net.minecraft.util.FormattedCharSequence s, float tw, double x, double cy, double height, double maxWidth, int align, int argb) {
        if (tw <= 0) return;
        double k = height / 9.0;
        if (tw * k > maxWidth) k = maxWidth / tw;
        float left = align < 0 ? 0 : align > 0 ? -tw : -tw / 2f;
        ps.pushPose();
        ps.translate(x, cy + 4 * k, Z);
        LETTERS.add(new Letters(s, left, argb, ArenaText.pulled(ps.last().pose(), WORDS).scale((float) k, (float) -k, (float) k)));
        ps.popPose();
    }

    /** Gift pictures: pop in, hang, then fall out through the bottom edge (cut off at the frame). */
    static void drops(PoseStack ps, MultiBufferSource buf, Font font, double w, double h, long now) {
        float X0 = (float) (-w / 2), X1 = (float) (w / 2), Y0 = (float) (-h / 2), Y1 = (float) (h / 2);
        double base = Math.min(w * 0.3, h * 0.36);
        int layer = 0;
        for (Drop d : DROPS) {
            Matrix4f m = ArenaText.pulled(ps.last().pose(), GIFTS + 0.5 * Math.min(19, layer++)); // each picture over the one before
            double age = (now - d.born) / 1000.0;
            double pop = Math.min(1, age / 0.16);
            double scale = pop < 1 ? 0.4 + 0.7 * pop : 1.1 - 0.1 * Math.min(1, (age - 0.16) / 0.12); // small overshoot, settle
            double hang = d.hang / 1000.0;
            double size0 = Math.min(base * d.scale, Math.min(w, h) * 0.8);
            double cy = d.ry * Math.max(0, (h - size0) / 2 - h * 0.06) + h * 0.03 + Math.sin(age * 6) * h * 0.01; // clear of the name ticker
            if (age > hang) {
                double ft = age - hang;
                cy += (d.hang > 0 ? h * 0.06 * Math.min(1, ft / 0.08) : 0) - 0.5 * 9.0 * h * ft * ft; // a little hop, then down it goes
            }
            double size = size0 * scale;
            double cx = d.rx * Math.max(0, (w - size0) / 2);
            float a0 = (float) (cx - size / 2), a1 = (float) (cx + size / 2), b0 = (float) (cy - size / 2), b1 = (float) (cy + size / 2);
            if (b1 <= Y0) continue; // gone through the bottom
            ResourceLocation pic = local(d.gift.gift);
            if (pic == null && !d.gift.image.isEmpty()) pic = PICTURES.get(d.gift.image);
            if (pic != null) {
                // cut to the frame, with the texture cut to match
                float na0 = Math.max(a0, X0), na1 = Math.min(a1, X1), nb0 = Math.max(b0, Y0), nb1 = Math.min(b1, Y1);
                if (na1 <= na0 || nb1 <= nb0) continue;
                float u0 = (na0 - a0) / (a1 - a0), u1 = (na1 - a0) / (a1 - a0);
                float vb = 1 - (nb0 - b0) / (b1 - b0), vt = 1 - (nb1 - b0) / (b1 - b0);
                VertexConsumer vc = buf.getBuffer(RenderType.text(pic));
                vc.addVertex(m, na0, nb0, Z).setColor(0xFFFFFFFF).setUv(u0, vb).setLight(0xF000F0);
                vc.addVertex(m, na1, nb0, Z).setColor(0xFFFFFFFF).setUv(u1, vb).setLight(0xF000F0);
                vc.addVertex(m, na1, nb1, Z).setColor(0xFFFFFFFF).setUv(u1, vt).setLight(0xF000F0);
                vc.addVertex(m, na0, nb1, Z).setColor(0xFFFFFFFF).setUv(u0, vt).setLight(0xF000F0);
            } else if (b0 >= Y0) {
                text(ps, buf, font, d.gift.gift, cx, cy, size * 0.3, size * 1.6, 0, 0xFFFF8AD8);
            }
        }
    }

    /** Senders' names scrolling right to left along the bottom, one after another (half the old name size). */
    private static void ticker(PoseStack ps, MultiBufferSource buf, Font font, double w, double h, long now) {
        if (TICKER.isEmpty()) return;
        double size = h * 0.055, k = size / 9.0;
        float W = (float) (w / k);
        double y = -h / 2 + h * 0.055;
        boolean any = false;
        for (Tick tk : TICKER) {
            float x = W - (now - tk.start) / 1000f * TICK_SPEED; // left end, in font pixels from the left edge
            if (x >= W) break; // the rest are still waiting off the right edge
            if (x + tk.width <= 0) continue;
            any = true;
            // only the letters inside the frame, so the names slide in and out at its edges
            StringBuilder in = new StringBuilder();
            float cx = x, from = 0;
            for (int cp : tk.text.codePoints().toArray()) {
                String ch = Character.toString(cp);
                float cw = font.width(ch);
                if (cx >= 0 && cx + cw <= W) {
                    if (in.isEmpty()) from = cx;
                    in.append(ch);
                }
                cx += cw;
            }
            if (!in.isEmpty()) text(ps, buf, font, in.toString(), -w / 2 + from * k, y, size, w * 2, -1, tk.color);
        }
        if (any) fade(ps, buf, -w / 2, w / 2, y, h * 0.08, 0xA0FF0080, 0xA0FFB400);
    }

    static String clockText(long now) {
        long left = Math.max(0, seconds - (now - clockAt) / 1000);
        String p = phase >= 0 && phase < PHASES.length ? PHASES[phase] : "IDLE";
        return switch (p) {
            case "FIGHT" -> mode.equals(EXTRACT) ? EXTRACT : String.format("%d:%02d", left / 60, left % 60);
            case "INTRO" -> "GET READY " + left;
            case "RESULTS" -> "ROUND OVER";
            default -> left > 0 ? String.format(pause() ? "INTERMISSION  %d:%02d" : "NEXT MATCH  %d:%02d", left / 60, left % 60) : "NEXT MATCH";
        };
    }
}
