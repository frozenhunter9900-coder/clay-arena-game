package com.clayarena;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import net.neoforged.fml.ModList;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Stadium cameras: "/stadium camera", the "Stadium camera" button or its key switches the arena's
 * TVs to an automatic broadcast. It is filmed from the camcorders the streamer put on tripods around the arena: they stay
 * where they stand and only turn, zoom and pull focus, like real stadium cameras. The broadcast cuts to whoever chats
 * or sends a gift, but the fight is the main shot: it is always back on between two people, and nothing takes the
 * cameras off it while a fighter is low on health or high on power. Between fights they look along the crowd.
 * A camcorder selected on a player's hotbar goes first on the TVs whose VCR it is linked to, until it is put away.
 * Gifts go before chats; shot lengths run on real time, so slow motion doesn't stretch them. Server thread only.
 */
final class Stadium {
    private static final UUID FEED = UUID.nameUUIDFromBytes("clayarena:stadium".getBytes(StandardCharsets.UTF_8));
    /** The two cameras of the split screen: red's half (left) and blue's. */
    private static final UUID[] HALVES = {UUID.nameUUIDFromBytes("clayarena:stadium/left".getBytes(StandardCharsets.UTF_8)), UUID.nameUUIDFromBytes("clayarena:stadium/right".getBytes(StandardCharsets.UTF_8))};
    /** The two cameras of the chat split: whoever chats on top, the fight below. */
    private static final UUID[] STACK = {UUID.nameUUIDFromBytes("clayarena:stadium/top".getBytes(StandardCharsets.UTF_8)), UUID.nameUUIDFromBytes("clayarena:stadium/bottom".getBytes(StandardCharsets.UTF_8))};
    private static final int SCREEN_RANGE = 48, SCREENS_BELOW = 40; // the control room under the arena too
    /** A chat older than this is skipped; a gift waits much longer for its turn. */
    private static final long CHAT_STALE_MS = 15_000, GIFT_STALE_MS = 60_000, BIG_GIFT_STALE_MS = 180_000;
    private static final int BIG_GIFT = 100;
    /** During a fight only fresh chats are worth a cut: their bubble is still up. */
    private static final long CHAT_FRESH_MS = 6000;
    /** The fight gets tense: a look at someone else ends after this long, and the cameras stay on this long after it is over. */
    private static final long BREAK_OFF_MS = 1500, TENSE_MS = 3000;
    /** Two blows within EXCHANGE_MS are an exchange; after a hit or an exchange the cameras stay for BUSY_MS. Waiting for the first hit ends after FIRST_HIT_MS. */
    private static final long EXCHANGE_MS = 2500, BUSY_MS = 2000, FIRST_HIT_MS = 20_000;
    /** Blocks over a soldier's head: its name and health bar, and how high a chat bubble floats. */
    private static final double TAG = 0.9, BUBBLE = 3.0;
    /** The fight fills the picture (the streamer's drawing 12-23): how far a health bar reaches out from its fighter (blocks), and the empty edge beside it and above and below (parts of the picture). */
    private static final double BAR = 0.64, EDGE_X = 0.055, EDGE_Y = 0.1;

    /** The name over a fighter's head and the bar beside it, as big as they are drawn for this size. */
    private static double tag() { return TAG * Soldiers.pace(); }

    private static double bar() { return BAR * Soldiers.pace(); }
    /** How much the cameras up high are preferred: for people in the stands, and for the fight. */
    private static final double HIGH_CROWD = 1.0, HIGH_FIGHT = 0.3;
    private static final int MAX_CHATS = 6;
    /** Ticks a wall may hide the subject before another camera takes over. */
    private static final int BLOCKED_TICKS = 8;
    private static final long CROWD_MS = 6000;
    /** How long the lens takes to find focus after a cut, and when the same camera swings to someone else. */
    private static final long FOCUS_MS = 220, REFOCUS_MS = 300;
    private static final float WIDEST = 65;
    /** Seconds the operator's hand lags behind: while following, and while swinging to a new subject. */
    private static final double FOLLOW = 0.5, SWING = 0.65;
    /** The same for the zoom (slow and human): opening up, closing in, and at its quickest, when a health bar is about to leave the picture. */
    private static final double ZOOM_OUT = 0.9, ZOOM_IN = 1.8, ZOOM_SAVE = 0.18;
    /** The zoom stays as wide as the fight needed in the last moments, so it doesn't pump with every step in and out. */
    private static final long WIDE_MS = 2500;

    private enum Kind { CHAT, GIFT, FIGHT, CROWD, DROP, FOCUS }

    private record Want(String id, long at, int coins) {}

    /** What a shot wants: the point to look at, a point that must not be hidden, how many blocks high the picture is, and where the subject faces (degrees, NaN: no matter). */
    private record View(Vec3 look, Vec3 clear, double frame, double front, boolean sideways, boolean fit) {
        View(Vec3 look, Vec3 clear, double frame, double front, boolean sideways) { this(look, clear, frame, front, sideways, false); }
    }

    /** One fixed camera. tripod null: a made-up one, for an arena with no camcorders on tripods. */
    private static final class Rig {
        final Entity tripod;
        final Vec3 feet, eye;
        final float homeYaw, homePitch;
        boolean telescope;

        Rig(Entity tripod, Vec3 eye) {
            this.tripod = tripod;
            feet = tripod == null ? eye : home(tripod);
            this.eye = tripod == null ? eye : feet.add(0, tripod.getEyeHeight(), 0);
            homeYaw = tripod == null ? 0 : tripod.getYRot();
            homePitch = tripod == null ? 0 : tripod.getXRot();
            telescope = true;
        }
    }

    /** Where a tripod belongs, kept with it: something pushing it can't move it a little further each time the world opens. */
    static final String HOME = "clayarena_home";

    private static Vec3 home(Entity e) {
        net.minecraft.nbt.CompoundTag t = e.getPersistentData();
        if (t.contains(HOME)) {
            net.minecraft.nbt.CompoundTag h = t.getCompound(HOME);
            return new Vec3(h.getDouble("x"), h.getDouble("y"), h.getDouble("z"));
        }
        if (ClayArena.config().stadiumProtect) home(e, e.position());
        return e.position();
    }

    private static void home(Entity e, Vec3 at) {
        net.minecraft.nbt.CompoundTag h = new net.minecraft.nbt.CompoundTag();
        h.putDouble("x", at.x);
        h.putDouble("y", at.y);
        h.putDouble("z", at.z);
        e.getPersistentData().put(HOME, h);
    }

    /** A tripod gets another place for good. */
    void put(Entity e, Vec3 at, float yaw, float pitch) {
        if (rig != null && rig.tripod == e) rig = null;
        home(e, at);
        e.setDeltaMovement(Vec3.ZERO);
        e.setPos(at);
        StadiumLink.aim(e, yaw, pitch);
        rigs.remove(e.getUUID());
        findCameras();
    }

    private final Match match;
    private final Map<String, Want> gifts = new LinkedHashMap<>(), chats = new LinkedHashMap<>();
    private final Map<UUID, Rig> rigs = new LinkedHashMap<>();
    private final List<Rig> cameras = new ArrayList<>();
    private boolean running;
    private Boolean present;
    private int screens;
    /** What the TVs show instead of their own picture right now (null: nothing). */
    private UUID onScreens;

    // the shot on air
    private Kind kind;
    private String subject;
    private long shotStart, shotEnd;
    private boolean fresh;
    private int blocked;
    /** Since when the fight has been on air without a break, and when it was last tense. */
    private long fightSince, tenseAt;
    private boolean fighting;
    /** Until when blows are being traded: nobody else gets a shot meanwhile. */
    private long busyUntil, bellAt, lastStrikeAt;
    private int strikes;
    private double health;
    private boolean drawn;
    private long lastCut, focusFrom, focusFor;
    private boolean refocus;
    private View last;
    // the camera on air: where it points and how fast it is turning (degrees, and the logarithm of the zoom angle)
    private Rig rig;
    private double yaw, pitch, zoom, yawV, pitchV, zoomV;
    private double hand = FOLLOW;
    /** The widest angles the fight needed lately: {time, angle}. */
    private final java.util.ArrayDeque<double[]> needed = new java.util.ArrayDeque<>();

    Stadium(Match match) { this.match = match; }

    /** One half of the split screen: its camera, where that points, and how fast it turns. */
    private static final class Half {
        Rig rig;
        double yaw, pitch, zoom, yawV, pitchV, zoomV;
        long cutAt;
        int blocked;
        /** Who this camera has seen come in: from then on they are its subject. */
        /** The way its side walks in (empty: not known yet), and the first point of it this camera can see: there it waits for them. */
        List<Vec3> route = List.of();
        Vec3 door;
        long seenAt;
        /** How fast they walk, blocks a tick: the camera turns a little ahead, or its slow hand would trail behind them. */
        Vec3 pace = Vec3.ZERO;
        /** Nobody could be seen here since when (0: they are). */
        long lostSince;
        final java.util.Set<Duel.Fighter> seen = new java.util.HashSet<>();
    }

    /** The split screen (null: one picture), since when, when it was last wanted, and when it ended (0: still on). */
    private Half[] halves;
    private long splitSince, splitWanted, splitEnded;
    /** What was struck and the health when the split began, and since when the two sides stand so close that both halves show the same. */
    private int splitStrikes;
    private double splitHealth;
    private long splitClose;
    /** The two pictures are on the TVs; no split for this walkout (no two cameras for it); choosing a camera for a half: not this one. */
    private boolean splitScreens, noSplit, halfPick;
    private Boolean canSplit;
    private Rig taken;

    /** The chat split (null: off): the camera of the top half, who it is on, since when, until when, and when it ended (0: still on). */
    private Half talk;
    private String talker, talkName = "", shownName = "", talkText = "";
    private long talkFrom, talkUntil, talkEnded, talkOver, talkFocus;
    private boolean stackScreens, talkSwing;
    private Boolean canStack;
    private View talkView;
    /** The bottom half: the fight's own camera, zoomed for a picture twice as wide as high. */
    private Rig lowRig;
    private double lowTall;
    private Vec3 lowAt;
    private float lowYaw, lowPitch, lowFov;
    /** The way in that the camera of a half must see as much of as it can. */
    private List<Vec3> wayIn = List.of();
    /** Where the one picture was last filmed from: that camera stays on air behind the split. */
    private Vec3 lensAt;
    private float lensYaw, lensPitch, lensFov = 40;

    private int range() { return match.ex.on() ? 88 : match.rvb.on() ? 62 : SCREEN_RANGE; }

    /** Red vs Blue: the two the cameras are on now; everyone else fights around them. */
    private Duel.Fighter[] pair = new Duel.Fighter[0];
    private boolean battle;

    /** Who the fight shot is about: everyone in a match, two of them in a battle. Nobody once the match is cleared away: the camera may still be on its last shot (crash of 12-27). */
    private Duel.Fighter[] stars() { return match.big() ? pair : match.duel == null ? new Duel.Fighter[0] : match.duel.f; }

    /** Two foes this close to each other are a fight worth filming; further apart than APART they no longer share a picture (blocks). */
    private static final double CLOSE = 6, APART = 7;
    /** In the big arenas somebody can be 100 blocks away: their cameras may zoom in further. */
    private static final double BIG_FOV = 2.5;
    /** The battle: since when nobody of the pair is up any more (0: somebody is), since when it is about one soldier only, when it was last looked over. */
    private long lostAt, aloneAt, lookedAt;

    /**
     * Who to film in a battle: two foes trading blows, with whoever stands right beside them; nobody that close to a foe: one
     * soldier, rather than two at both ends of a field 96 blocks wide (hard to see people).
     */
    private void pick() {
        Duel d = match.duel;
        List<Duel.Fighter> old = List.of(pair);
        Map<Duel.Fighter, Duel.Fighter> foes = new HashMap<>();
        Map<Duel.Fighter, Double> scores = new HashMap<>();
        for (int i = 0; i < d.f.length; i++) {
            Duel.Fighter x = d.f[i];
            if (gone(x)) continue;
            Duel.Fighter y = closeFoe(d, i);
            double score = Math.min(3, Math.log10(1 + x.viewer.strength + (y == null ? 0 : y.viewer.strength)))
                    + 1.5 * (1 - Math.min(1, x.health / Math.max(1, x.maxHealth))) + Math.min(2, x.hits * 0.2) + match.level().random.nextDouble() * 1.5;
            if (y != null) score += 6 - x.mob.distanceTo(y.mob) * 0.6;
            if (System.currentTimeMillis() - x.viewer.lastSeen < 10_000) score += 1; // here for it right now
            if (old.contains(x)) score -= 2; // somebody else's turn
            if (grass(x.mob.position())) score -= 2; // hardly to be seen in there
            if (y != null && grass(y.mob.position())) score -= 1;
            if (y != null) foes.put(x, y);
            scores.put(x, score);
        }
        List<Duel.Fighter> best = new ArrayList<>(scores.keySet());
        best.sort(java.util.Comparator.comparingDouble(x -> -scores.get(x)));
        pair = new Duel.Fighter[0];
        lostAt = aloneAt = 0;
        for (Duel.Fighter x : best.subList(0, Math.min(10, best.size()))) {
            Duel.Fighter y = foes.get(x);
            if (y == null ? !visible(head(x.mob)) : !visible(head(x.mob), head(y.mob))) continue; // one camera must see both
            List<Duel.Fighter> all = new ArrayList<>(List.of(x));
            if (y != null) {
                for (Duel.Fighter z : best) if (z != x && z != y && all.size() < 3 && z.mob.distanceTo(x.mob) < 3 && z.mob.distanceTo(y.mob) < 3) all.add(z);
                all.add(y); // (the two foes first and last: fight() films from their side)
            }
            pair = all.toArray(new Duel.Fighter[0]);
            break;
        }
        if (pair.length == 0 && !best.isEmpty()) pair = new Duel.Fighter[]{best.get(0)}; // hidden from everywhere right now
    }

    /** Grass there: it is higher than a soldier. */
    private boolean grass(Vec3 at) {
        BlockState b = match.level().getBlockState(BlockPos.containing(at));
        return b.is(net.minecraft.world.level.block.Blocks.SHORT_GRASS) || b.is(net.minecraft.world.level.block.Blocks.TALL_GRASS) || b.is(net.minecraft.world.level.block.Blocks.FERN);
    }

    /** The foe a fighter is close enough to trade blows with, or null. */
    private static Duel.Fighter closeFoe(Duel d, int i) {
        Duel.Fighter x = d.f[i], pick = null;
        if (gone(x)) return null;
        double best = CLOSE;
        for (Duel.Fighter y : d.f) {
            if (gone(y) || !d.foes(x, y)) continue;
            double far = x.mob.distanceTo(y.mob);
            if (far < best) {
                best = far;
                pick = y;
            }
        }
        return pick;
    }

    /** Keeps the battle's shot on somebody worth watching, without hopping about: whoever is left stays in the picture for a while. */
    private void battle(long ms) {
        int up = 0;
        Duel.Fighter left = null;
        double wide = 0;
        for (Duel.Fighter x : pair) {
            if (gone(x)) continue;
            for (Duel.Fighter y : pair) if (!gone(y)) wide = Math.max(wide, x.mob.distanceTo(y.mob));
            if (left == null || x.viewer.strength > left.viewer.strength) left = x;
            up++;
        }
        boolean on = kind == Kind.FIGHT;
        if (up == 0) {
            if (lostAt == 0) lostAt = ms;
            if (on ? ms - lostAt < 1500 || ms - shotStart < 3000 : ms - lookedAt < 500) return; // the knockout stays on air
        } else {
            lostAt = 0;
            if (up > 1 && wide > APART) { // they ran apart: the camera stays with one of them, no cut
                List<Duel.Fighter> stay = new ArrayList<>(List.of(left));
                for (Duel.Fighter x : pair) if (x != left && !gone(x) && x.mob.distanceTo(left.mob) < 4) stay.add(x);
                pair = stay.toArray(new Duel.Fighter[0]);
                up = stay.size();
            }
            if (up > 1) {
                aloneAt = 0;
                return;
            }
            if (aloneAt == 0) aloneAt = ms;
            if (ms - lookedAt < 1000 || on && (ms - aloneAt < 2500 || ms - shotStart < holdMs())) return;
            lookedAt = ms;
            boolean fight = false; // is there one anywhere?
            for (int i = 0; i < match.duel.f.length && !fight; i++) fight = closeFoe(match.duel, i) != null;
            if (!fight) return;
        }
        lookedAt = ms;
        pick();
        if (on && pair.length > 0) begin(Kind.FIGHT, null, ms, (long) (match.config().stadiumCutSeconds * 1000));
    }

    /** Curator Media 0.7.4 or newer (older ones can't turn tripods or pull focus). */
    boolean present() {
        if (present == null) {
            present = false;
            if (ModList.get().isLoaded("curator_media")) {
                try {
                    Class.forName("com.thecurator.media.api.CuratorMediaApi").getMethod("onTripod", Entity.class);
                    present = true;
                } catch (ReflectiveOperationException | LinkageError e) {
                    ClayArena.LOGGER.warn("Clay Arena: the stadium cameras need Curator Media 0.7.4 or newer");
                }
            }
        }
        return present;
    }

    /** on null: toggle. */
    String set(Boolean on) {
        ArenaConfig cfg = match.config();
        boolean want = on == null ? !cfg.stadiumCamera : on;
        if (want && !present()) return "The stadium cameras need the Curator Media mod, 0.7.4 or newer";
        if (want && cfg.center == null) return "Build the arena first";
        cfg.stadiumCamera = want;
        ConfigIO.save(cfg);
        if (!want) {
            stop();
            return "Stadium cameras OFF: the TVs show your own camera again";
        }
        start();
        String from = rigs.isEmpty() ? ", from made-up spots: put camcorders on tripods to film from there" : ", filmed by " + rigs.size() + " tripod cameras";
        return screens == 0 ? "Stadium cameras ON, but no TV with a VCR was found around the arena"
                : "Stadium cameras ON: " + screens + " TVs follow chatters and gifts" + from;
    }

    /** Two pictures on one TV need Curator Media 0.7.5. */
    private boolean canSplit() {
        if (canSplit == null) {
            canSplit = false;
            if (present()) try {
                Class.forName("com.thecurator.media.api.CuratorMediaApi").getMethod("splitOnVcr", ServerLevel.class, BlockPos.class, UUID.class, UUID.class);
                canSplit = true;
            } catch (ReflectiveOperationException | LinkageError e) {
                ClayArena.LOGGER.warn("Clay Arena: the split screen needs Curator Media 0.7.5 or newer");
            }
        }
        return canSplit;
    }

    /** on null: toggle. */
    String split(Boolean on) {
        ArenaConfig cfg = match.config();
        cfg.stadiumSplit = on == null ? !cfg.stadiumSplit : on;
        ConfigIO.save(cfg);
        if (!cfg.stadiumSplit) return "Split screen OFF: one picture from the walk in on";
        return canSplit() ? "Split screen ON: the TVs show both sides at once until the first clash" : "The split screen needs the Curator Media mod, 0.7.5 or newer";
    }

    /** Two pictures one above the other need Curator Media 0.7.6. */
    private boolean canStack() {
        if (canStack == null) {
            canStack = false;
            if (present()) try {
                Class.forName("com.thecurator.media.api.CuratorMediaApi").getMethod("stackOnVcr", ServerLevel.class, BlockPos.class, UUID.class, UUID.class);
                canStack = true;
            } catch (ReflectiveOperationException | LinkageError e) {
                ClayArena.LOGGER.warn("Clay Arena: the chat split needs Curator Media 0.7.6 or newer");
            }
        }
        return canStack;
    }

    /** on null: toggle. */
    String chatSplit(Boolean on) {
        ArenaConfig cfg = match.config();
        cfg.stadiumChatSplit = on == null ? !cfg.stadiumChatSplit : on;
        ConfigIO.save(cfg);
        if (!cfg.stadiumChatSplit) return "Chat split OFF: the TVs cut to a chatter and back to the fight";
        return canStack() ? "Chat split ON: whoever chats during a fight is on the top half of the TVs, the fight on the bottom half" : "The chat split needs the Curator Media mod, 0.7.6 or newer";
    }

    /** How far the TVs' pictures reach. on null: toggle. */
    String far(Boolean on) {
        ArenaConfig cfg = match.config();
        cfg.stadiumFar = on == null ? !cfg.stadiumFar : on;
        ConfigIO.save(cfg);
        return cfg.stadiumFar ? "The TVs show the whole arena, 128 blocks deep" : "The TVs show 64 blocks, as before; everybody further from the camera is hidden in the fog";
    }

    /** on null: toggle. */
    String protect(Boolean on) {
        ArenaConfig cfg = match.config();
        cfg.stadiumProtect = on == null ? !cfg.stadiumProtect : on;
        ConfigIO.save(cfg);
        return cfg.stadiumProtect ? "The cameras on tripods can't be broken, moved or taken off" : "The cameras on tripods can be moved and taken off now (/stadium protect on when you are done)";
    }

    /** What the last few chatters said, as in their bubbles: it stands on the TV under them in the chat split. */
    private record Said(String text, long at) {}
    private final Map<String, Said> said = new LinkedHashMap<>();

    void said(Viewers.Viewer v, String text) {
        if (!running) return;
        said.remove(v.id);
        said.put(v.id, new Said(text.replace('\n', ' ').strip(), System.currentTimeMillis()));
        if (said.size() > 4 * MAX_CHATS) said.remove(said.keySet().iterator().next());
    }

    /** Nothing when their newest message was only a command. */
    private String words(String id, long ms) {
        Said s = said.get(id);
        return s == null || ms - s.at > CHAT_FRESH_MS + 1000 ? "" : s.text;
    }

    /** Is this one on the screens right now, picked by the crew or for what they wrote? */
    boolean shows(Viewers.Viewer v) {
        return running && (v.id.equals(focusId) && focusOn != 0 || talk != null && v.id.equals(talker) || (kind == Kind.CHAT || kind == Kind.GIFT) && v.id.equals(subject));
    }

    void chat(Viewers.Viewer v) {
        if (!running) return;
        chats.remove(v.id); // back of the line with their newest message
        chats.put(v.id, new Want(v.id, System.currentTimeMillis(), 0));
        if (chats.size() > MAX_CHATS) chats.remove(chats.keySet().iterator().next());
    }

    void gift(Viewers.Viewer v, int coins) {
        if (!running) return;
        chats.remove(v.id);
        Want old = gifts.get(v.id); // a combo keeps its place in line
        gifts.put(v.id, new Want(v.id, old == null ? System.currentTimeMillis() : old.at, coins + (old == null ? 0 : old.coins)));
    }

    void tick(long now) {
        if (match.center() == null || !present()) return;
        if (battle != match.big()) { // from one stadium to the other
            battle = match.big();
            endSplit();
            endTalk();
            lensAt = null;
            release();
            kind = null;
            subject = null;
            last = null;
            onScreens = null;
            pair = new Duel.Fighter[0];
            dropAsked = dropNext = 0;
            cameras.clear();
            findCameras();
        }
        if (now % 40 == 0) findCameras();
        for (Rig r : rigs.values()) {
            if (match.config().stadiumProtect) hold(r);
            else {
                r.tripod.setNoGravity(false);
                r.tripod.getPersistentData().remove(HOME); // it may be moved now
            }
        }
        if (match.config().stadiumCamera != running) {
            if (running) stop();
            else start();
        }
        if (running) {
            boolean wand = spell();
            if (wand && focusOn != 0) { // a God Wand spell goes ahead; the time in focus waits for it
                focusUntil += 50;
                focusSeen = System.currentTimeMillis();
            }
            boolean focus = focusReady();
            if (!split(!wand && !focus) && !wand) direct();
            talk(!wand && !focus);
        }
        // the camera on the hotbar is the main one on the TVs it is linked to, stadium cameras or not
        UUID held = StadiumLink.inHand(match.level()), show = running ? FEED : null;
        boolean two = running && halves != null && splitEnded == 0;
        boolean stack = running && !two && talk != null && talkEnded == 0;
        if (!java.util.Objects.equals(show, onScreens) || !java.util.Objects.equals(held, inHand) || two != splitScreens || stack != stackScreens || stack && !(talkName + "\n" + talkText).equals(shownName) || ((show != null || held != null) && now % 40 == 0)) { // also TVs whose chunks loaded since
            if (two || splitScreens || stack || stackScreens) GuardNet.tvSplit(two || stack, stack, stack ? talkName + "\n" + talkText : two ? match.sideName(0) : "", two ? match.sideName(1) : "");
            splitScreens = two;
            stackScreens = stack;
            shownName = talkName + "\n" + talkText;
            inHand = held;
            refreshScreens(show);
        }
    }

    /** The world is closing or the arena resets: the TVs go back (the setting stays as it is). */
    void stop() {
        if (splitScreens || stackScreens) GuardNet.tvSplit(false, false, "", "");
        splitScreens = stackScreens = false;
        boolean any = onScreens != null || inHand != null;
        inHand = null;
        if (any && present()) refreshScreens(null);
        endSplit();
        endTalk();
        release();
        running = false;
        kind = null;
        subject = null;
        last = null;
        focusId = null;
        focusOn = 0;
        gifts.clear();
        chats.clear();
    }

    private void start() {
        running = true;
        kind = null;
        findCameras();
        refreshScreens(FEED);
    }

    private UUID inHand; // the camcorder in a player's hand

    private void refreshScreens(UUID feed) {
        onScreens = feed;
        screens = StadiumLink.screens(match.level(), BlockPos.containing(match.center()), range(), SCREENS_BELOW, feed, inHand, canSplit(), stackScreens, stackScreens ? STACK[0] : splitScreens ? HALVES[0] : null, stackScreens ? STACK[1] : splitScreens ? HALVES[1] : null);
    }

    // =====================================================================================================
    // the cameras

    /** A camcorder on a tripod near the arena: as unbreakable as the arena itself. */
    boolean isCamera(Entity e) {
        return match.center() != null && present() && e.level() == match.level()
                && e.position().closerThan(match.center(), range()) && StadiumLink.isTripod(e);
    }

    /** A big arena's own cameras, and the middle of the arena they are for. */
    private final List<Rig> own = new ArrayList<>();
    private Vec3 ownAt;

    private void findCameras() {
        Map<UUID, Rig> old = new HashMap<>(rigs);
        rigs.clear();
        for (Entity e : StadiumLink.tripods(match.level(), match.center(), range())) {
            Rig r = old.get(e.getUUID());
            if (r == null || r.tripod != e || (!match.config().stadiumProtect && !r.feet.equals(e.position()))) r = new Rig(e, e.getEyePosition());
            r.telescope = StadiumLink.telescope(e);
            rigs.put(e.getUUID(), r);
        }
        if (match.big()) { // its own cameras, and every tripod somebody puts up there besides
            Vec3 middle = match.center();
            if (!middle.equals(ownAt)) {
                own.clear();
                for (Vec3 at : match.ex.on() ? match.ex.cameras() : match.rvb.arena().cameras()) own.add(new Rig(null, at));
                ownAt = middle;
            }
            cameras.clear();
            cameras.addAll(rigs.values());
            cameras.addAll(own);
            if (rig != null && !cameras.contains(rig)) rig = null;
            return;
        }
        if (!rigs.isEmpty()) {
            cameras.clear();
            cameras.addAll(rigs.values());
        } else if (cameras.isEmpty() || cameras.get(0).tripod != null) {
            cameras.clear();
            double far = match.config().ringRadius() + 4;
            for (int i = 0; i < 4; i++) {
                double a = Math.PI / 4 + i * Math.PI / 2;
                cameras.add(new Rig(null, match.center().add(Math.cos(a) * far, 10, Math.sin(a) * far)));
            }
        }
        if (rig != null && !cameras.contains(rig)) rig = null;
    }

    /** A camera for the crew's panel. id: the same one after a restart. */
    record Lens(String id, String name, Vec3 eye, Rig rig) {}
    /** Where the action is from there: what to look at and how wide. */
    record Aim(Vec3 look, double angle) {}

    private static final String[] WINDS = {"East", "South-east", "South", "South-west", "West", "North-west", "North", "North-east"};

    List<Lens> lenses() {
        Vec3 c = match.center();
        List<Rig> all = new ArrayList<>(cameras);
        all.sort(java.util.Comparator.comparingDouble((Rig r) -> Math.atan2(r.eye.z - c.z, r.eye.x - c.x)).thenComparingDouble(r -> r.eye.y));
        List<Lens> l = new ArrayList<>();
        for (Rig r : all) {
            int wind = Math.floorMod((int) Math.round(Math.atan2(r.eye.z - c.z, r.eye.x - c.x) / (Math.PI / 4)), 8);
            String id = r.tripod != null ? r.tripod.getUUID().toString() : BlockPos.containing(r.eye).toShortString().replace(" ", "");
            l.add(new Lens(id, "Camera " + (l.size() + 1) + ", " + WINDS[wind] + (r.eye.y > c.y + 10 ? ", high" : ""), r.eye, r));
        }
        return l;
    }

    /** null: nobody is fighting. */
    Aim action(Lens l) {
        View v = fight();
        return v == null ? null : new Aim(v.look, Mth.clamp(angleFor(v.frame, v.look.distanceTo(l.eye)), narrowest(l.rig), WIDEST));
    }

    /** Nothing may push a camera off its spot, and it doesn't fall when its floor goes. */
    private void hold(Rig r) {
        r.tripod.setNoGravity(true);
        if (r.tripod.isRemoved() || r.tripod.position().distanceToSqr(r.feet) < 1e-4) return;
        r.tripod.setDeltaMovement(Vec3.ZERO);
        r.tripod.setPos(r.feet);
    }

    /** The camera goes off air: it turns back to where the streamer aimed it. */
    private void release() {
        if (rig != null && rig.tripod != null && !rig.tripod.isRemoved()) StadiumLink.aim(rig.tripod, rig.homeYaw, rig.homePitch);
        rig = null;
    }

    /** While a camera is looked for who films a chatter: they may zoom in closer, one small soldier is all there is to see. */
    private boolean close;

    private double narrowest(Rig r) {
        if (close) return r.telescope ? 1.5 : 6;
        double fov = r.telescope ? match.config().stadiumTelescopeFov : match.config().stadiumLensFov;
        return match.big() && r.tripod == null ? Math.min(BIG_FOV, fov) : fov;
    }

    private static double angleFor(double frame, double dist) {
        return Math.toDegrees(2 * Math.atan(frame / 2 / Math.max(0.5, dist)));
    }

    /** The camera with the best view, or null if none sees the subject. avoid: not this one again unless it is much better. */
    private Rig best(View v, Rig avoid) {
        Rig pick = null;
        double top = Double.NEGATIVE_INFINITY;
        for (Rig r : cameras) {
            if (r == taken) continue;
            double open = open(v, r.eye);
            if (open <= 0) continue;
            Vec3 d = r.eye.subtract(v.look);
            double dist = d.length(), flat = Math.sqrt(d.x * d.x + d.z * d.z), score = 0;
            if (!Double.isNaN(v.front)) {
                double a = Math.toRadians(v.front);
                double cos = (d.x * Math.cos(a) + d.z * Math.sin(a)) / Math.max(0.1, flat);
                score += v.sideways ? 0.8 * Math.abs(cos) : cos;
            }
            // too far away for its lens, or looking down on heads
            score -= 0.7 * Math.max(0, frameAt(narrowest(r), dist) / v.frame - 1);
            score -= Math.max(0, Math.toDegrees(Math.atan2(d.y, flat)) - 45) / 40;
            if (!halfPick && r.eye.y > match.center().y + 10) score += v.sideways ? HIGH_FIGHT : HIGH_CROWD;
            if (match.big()) {
                score -= dist / 45; // from close by, there are enough of them
                if (grass(v.clear.add(d.normalize().scale(1)))) score -= 0.8; // grass right in front of them
            }
            if (open < 1) score -= 3 + 3 * (1 - open); // half behind a tree: only when nobody has a free view
            if (r == avoid) score -= 0.8;
            if (v.fit) score -= Math.max(0, angleFor(v.frame, dist) - 48) / 4; // so close by that it couldn't get them both in
            if (score > top) {
                top = score;
                pick = r;
            }
        }
        return pick;
    }

    private static double frameAt(double fov, double dist) { return 2 * dist * Math.tan(Math.toRadians(fov / 2)); }

    /** How much of what a shot is about a camera there really sees (0-1): both fighters, or one person, each from the head to the legs. */
    private double open(View v, Vec3 cam) {
        int n = 0, free = 0;
        if (!wayIn.isEmpty()) {
            for (Vec3 p : wayIn) if (sees(p, cam)) free++;
            return sees(v.clear, cam) ? free / (double) wayIn.size() : 0;
        }
        if (v.fit) for (Duel.Fighter x : stars()) {
            if (gone(x)) continue;
            n += 2;
            if (sees(head(x.mob), cam)) free++;
            if (sees(x.mob.position().add(0, x.mob.getBbHeight() * 0.35, 0), cam)) free++;
        }
        if (n == 0) return sees(v.clear, cam) ? 1 : 0;
        return free / (double) n;
    }

    /** Nothing in between that hides somebody, the leaves of a tree neither. Barriers and glass don't count, and the old arena's gratings. */
    private boolean sees(Vec3 from, Vec3 cam) {
        if (match.ex.on() && match.ex.letters(from, cam)) return false;
        ServerLevel level = match.level();
        return BlockGetter.traverseBlocks(from, cam, level, (l, pos) -> {
            BlockState b = l.getBlockState(pos);
            return (b.canOcclude() || b.is(net.minecraft.tags.BlockTags.LEAVES) || match.big() && b.is(net.minecraft.world.level.block.Blocks.WAXED_OXIDIZED_COPPER_GRATE)) && b.getShape(l, pos).clip(from, cam, pos) != null ? Boolean.FALSE : null;
        }, l -> Boolean.TRUE);
    }

    private boolean visible(Vec3 at) {
        for (Rig r : cameras) if (sees(at, r.eye)) return true;
        return false;
    }

    private boolean visible(Vec3 a, Vec3 b) {
        for (Rig r : cameras) if (sees(a, r.eye) && sees(b, r.eye)) return true;
        return false;
    }

    private static Vec3 head(Mob m) { return m.position().add(0, m.getBbHeight() * 0.8, 0); }

    // =====================================================================================================
    // choosing the shot

    /** Where somebody is to be filmed: feet, height, and where they face (degrees). */
    record Spot(Vec3 feet, double height, float yaw) {
        Vec3 head() { return feet.add(0, height * 0.8, 0); }
    }

    /** What came of {@link #focus}: ok, and one line for whoever asked. */
    record Focus(boolean ok, String text) {}

    /** Before somebody else's picture may be cut away for a focus, and before a focus may be cut away for the next (no whiplash). */
    private static final long FOCUS_CUT_MS = 1200, FOCUS_LEAST_MS = 2500;
    /** Nobody could see them for so long: that focus is dropped. Once on air the cameras wait this long on their spot for them. */
    private static final long FOCUS_WAIT_MS = 10_000, FOCUS_GONE_MS = 3000;
    /** Who the cameras were sent to (null: nobody), by whom, for how long; when they were asked, came on air (0: not yet), are off again, and were last there. */
    private String focusId, focusBy = "";
    private long focusLength, focusAsked, focusOn, focusUntil, focusSeen;

    /** A real soldier, or a figure of the drawn crowd; null: neither is here now. */
    private Spot spot(String id) {
        Mob m = soldier(id);
        if (m != null) return new Spot(m.position(), m.getBbHeight(), m.getYRot());
        Viewers.Viewer v = id == null ? null : match.viewers.get(id);
        return v == null ? null : match.figure(v);
    }

    /**
     * Puts the TV cameras on somebody's soldier, over the fight, chats and gifts; then the automatic cameras go on.
     * The newest one counts. A camcorder on the hotbar and screens the crew switched by hand keep their picture. Server thread only.
     */
    Focus focus(Viewers.Viewer v, String by, double seconds) {
        if (!running) return new Focus(false, "The stadium cameras are off (/stadium camera on)");
        if (v == null || spot(v.id) == null) return new Focus(false, (v == null ? "Nobody" : v.name) + " has no soldier here right now");
        long ms = System.currentTimeMillis();
        focusLength = (long) (Mth.clamp(seconds, 2, 600) * 1000);
        if (v.id.equals(focusId) && focusOn != 0) focusUntil = ms + focusLength; // on them already: longer
        else {
            focusId = v.id;
            focusOn = 0;
        }
        focusBy = by;
        focusAsked = focusSeen = ms;
        ClayArena.LOGGER.info("Clay Arena stadium camera: {} sends the cameras to {} for {} s", by, v.name, focusLength / 1000);
        return new Focus(true, "Cameras on " + v.name + " for " + focusLength / 1000 + " s (!cam auto ends it)" + (StadiumLink.inHand(match.level()) == null ? "" : "; TVs linked to the camcorder in a player's hand show that one until it is put away"));
    }

    /** Back to the automatic cameras now. */
    String focusAuto(String by) {
        if (focusId == null) return "The cameras are automatic already";
        ClayArena.LOGGER.info("Clay Arena stadium camera: {} sends the cameras back to automatic", by);
        endFocus();
        return "The cameras are automatic again";
    }

    /** Who the automatic TVs are on by order. onAir false: about to be, no camera can see them yet. */
    record Now(String id, String name, String by, boolean onAir, double secondsLeft) {}

    /** null: the cameras are automatic. */
    Now focusNow() {
        if (focusId == null) return null;
        Viewers.Viewer v = match.viewers.get(focusId);
        return new Now(focusId, v == null ? focusId : v.name, focusBy, focusOn != 0, (focusOn == 0 ? focusLength : Math.max(0, focusUntil - System.currentTimeMillis())) / 1000.0);
    }

    /** Somebody who can be filmed now. */
    record Found(String id, String name, boolean fighting) {}

    /** Viewers with a soldier or a figure here whose name has this in it ("": anybody): fighters first, then names that begin with it, then whoever was active last. */
    List<Found> findPeople(String part, int limit) {
        String p = part == null ? "" : part.strip().replaceFirst("^@", "").toLowerCase(java.util.Locale.ROOT);
        java.util.Set<String> up = new java.util.HashSet<>();
        if (match.duel != null) for (Duel.Fighter x : match.duel.f) if (x.viewer != null && !gone(x)) up.add(x.viewer.id);
        List<Viewers.Viewer> l = new ArrayList<>();
        for (Viewers.Viewer v : match.viewers.all()) if (named(v, p) > 0) l.add(v);
        l.sort(java.util.Comparator.comparing((Viewers.Viewer v) -> !up.contains(v.id)).thenComparing(v -> -named(v, p)).thenComparing(v -> -v.lastSeen));
        List<Found> out = new ArrayList<>();
        for (Viewers.Viewer v : l) {
            if (out.size() >= limit) break;
            if (spot(v.id) != null) out.add(new Found(v.id, v.name, up.contains(v.id)));
        }
        return out;
    }

    /** 2: a name begins with it, 1: it is somewhere in there, 0: no. */
    private static int named(Viewers.Viewer v, String p) {
        String n = v.name.toLowerCase(java.util.Locale.ROOT), id = v.elsewhere().isEmpty() ? v.id.toLowerCase(java.util.Locale.ROOT) : "";
        return n.startsWith(p) || id.startsWith(p) ? 2 : n.contains(p) || id.contains(p) ? 1 : 0;
    }

    /** One tick of a camera on one person: ready to be driven (yaw, pitch and fov with a steady hand), and what it aims for. cut: it jumped to another camera. */
    record Shot(Vec3 eye, float yaw, float pitch, float fov, boolean cut, Vec3 look, double angle) {}

    /** A picture of one viewer for one screen; the automatic cameras know nothing of it. Keep one for as long as that screen shows them. */
    final class Solo {
        final String id;
        private final long since = System.currentTimeMillis();
        private Rig on;
        private View view;
        private long cutAt;
        private int hidden;
        private double yaw, pitch, zoom, yawV, pitchV, zoomV;

        private Solo(String id) { this.id = id; }

        /** Once every tick. null: they have never been here since this began, or there is no arena. Gone: their last spot. */
        Shot tick() {
            Spot s = spot(id);
            if (match.center() == null || cameras.isEmpty()) return null;
            if (s != null) view = soloView(id, s, since);
            if (view == null) return null;
            long ms = System.currentTimeMillis();
            boolean cut = false;
            if (!cameras.contains(on)) on = null; // taken away, or another arena
            hidden = on != null && sees(view.clear, on.eye) ? 0 : hidden + 1;
            if (on == null || hidden > BLOCKED_TICKS && ms - cutAt > FOCUS_LEAST_MS) {
                Rig next = best(view, null);
                if (next == null && on == null) next = cameras.get(0);
                if (next != null && next != on) {
                    on = next;
                    cut = true;
                    cutAt = ms;
                }
                hidden = 0;
            }
            Vec3 d = view.look.subtract(on.eye);
            double toYaw = Mth.atan2(d.z, d.x) * Mth.RAD_TO_DEG - 90, toPitch = -Mth.atan2(d.y, d.horizontalDistance()) * Mth.RAD_TO_DEG;
            double angle = Mth.clamp(angleFor(view.frame, d.length()), narrowest(on), WIDEST), toZoom = Math.log(angle);
            if (cut) {
                yaw = toYaw;
                pitch = toPitch;
                zoom = toZoom;
                yawV = pitchV = zoomV = 0;
            } else {
                double[] r = follow(yaw, yaw + Mth.wrapDegrees(toYaw - yaw), yawV, FOLLOW);
                yaw = Mth.wrapDegrees(r[0]);
                yawV = r[1];
                r = follow(pitch, toPitch, pitchV, FOLLOW);
                pitch = r[0];
                pitchV = r[1];
                r = follow(zoom, toZoom, zoomV, ZOOM_OUT);
                zoom = r[0];
                zoomV = r[1];
            }
            return new Shot(on.eye, (float) yaw, (float) pitch, (float) Math.exp(zoom), cut, view.look, angle);
        }
    }

    /** For the crew's panel: one viewer on one screen, for as long as they like. */
    Solo solo(String viewerId) { return new Solo(viewerId); }

    /** Nothing is to hold the TVs up any more: the focus is on air, or a camera can see them. */
    private boolean focusReady() {
        if (focusId == null || focusOn != 0) return focusId != null;
        Spot s = spot(focusId);
        return s != null && visible(s.head());
    }

    private void endFocus() {
        focusId = null;
        focusOn = 0;
        if (kind == Kind.FOCUS) kind = null; // the next shot starts with a cut
    }

    /** Films whoever the cameras were sent to. False: nobody, or not yet. */
    private boolean filmFocus(long ms) {
        if (focusId == null) return false;
        Spot s = spot(focusId);
        if (s != null && (focusOn != 0 || visible(s.head()))) focusSeen = ms;
        if (focusOn != 0 ? ms >= focusUntil || ms - focusSeen > FOCUS_GONE_MS : ms - focusAsked > FOCUS_WAIT_MS) {
            endFocus();
            return false;
        }
        boolean there = kind == Kind.FOCUS && focusId.equals(subject);
        if (!there) {
            if (s == null || !visible(s.head())) return kind == Kind.FOCUS && last != null && hold(ms); // under the stands: once a camera can see them
            if (kind != null && ms - shotStart < (kind == Kind.FOCUS ? FOCUS_LEAST_MS : FOCUS_CUT_MS)) return kind == Kind.FOCUS && last != null && hold(ms);
            begin(Kind.FOCUS, focusId, ms, focusLength);
            if (focusOn == 0) {
                focusOn = ms;
                focusUntil = ms + focusLength;
            }
        }
        View v = s == null ? last : soloView(subject, s, focusOn); // gone for a moment: it stays on their spot
        if (v == null) return false;
        last = v;
        film(v, ms);
        return true;
    }

    /** The one in focus before this keeps the picture until the next may come on. */
    private boolean hold(long ms) {
        Spot s = spot(subject);
        if (s != null) last = soloView(subject, s, focusOn);
        film(last, ms);
        return true;
    }

    /** From the feet to over the name, closing in a little at first, from the front. */
    private View soloView(String who, Spot s, long since) {
        double top = s.height() + TAG + 0.6;
        boolean fighter = false;
        if (match.duel != null && match.duel.bodiesValid()) for (Duel.Fighter x : match.duel.f) fighter |= x.viewer != null && x.viewer.id.equals(who) && !gone(x);
        double frame = top * (fighter ? 2 : 1.6); // room for whoever they are fighting
        double front = s.yaw() + (fighter ? 180 : 90);
        return new View(s.feet().add(0, top * 0.5, 0), s.head(), frame * Mth.lerp(smooth((System.currentTimeMillis() - since) / 1800.0), 1.3, 1), front, fighter);
    }

    private Mob soldier(String id) {
        Viewers.Viewer v = id == null ? null : match.viewers.get(id);
        Mob m = v == null ? null : match.soldierOf(v);
        return m != null && m.isAlive() && !m.isRemoved() ? m : null;
    }

    /** The God Wand spell on air (its scene), -1 = none. */
    private int spellScene = -1;

    /** A God Wand spell goes ahead of every other shot, once the one on air has had its time. False: nothing of that now. */
    private boolean spell() {
        GodCam.Shot s = match.god.shot();
        long ms = System.currentTimeMillis();
        if (s == null || spellScene < 0 && kind != null && ms - shotStart < Math.min(holdMs(), 1200)) {
            if (s == null && spellScene >= 0) { // over: the fight comes back with a cut
                spellScene = -1;
                kind = null;
                last = null;
            }
            return false;
        }
        boolean cut = s.scene() != spellScene;
        if (spellScene < 0) {
            release();
            rig = null;
        }
        gifts.remove(match.god.caster()); // that gift is being shown
        if (cut) pull(ms, FOCUS_MS, false);
        spellScene = s.scene();
        Vec3 d = s.look().subtract(s.at());
        StadiumLink.drive(match.level(), FEED, s.at(), (float) (Mth.atan2(d.z, d.x) * Mth.RAD_TO_DEG - 90), (float) (-Mth.atan2(d.y, d.horizontalDistance()) * Mth.RAD_TO_DEG), (float) s.fov(), focus(ms), cut);
        return true;
    }

    /** Things coming down in Extraction: where, asked when (0: shown or over), and not again before this. */
    private Vec3 dropAt;
    private long dropAsked, dropNext;
    private static final long DROP_MS = 5000;

    /** Something falls here: the camera swings over if it can. True: it will, so wait a moment with the falling. */
    boolean drop(Vec3 at) {
        long ms = System.currentTimeMillis();
        double every = match.config().extractionDropFilmSeconds;
        if (!running || every <= 0 || ms < dropNext || kind == Kind.GIFT || !visible(at.add(0, 0.5, 0))) return false;
        dropAt = at;
        dropAsked = ms;
        dropNext = ms + (long) (every * 1000);
        return true;
    }

    /** From above the place down to what lies there, closing in. */
    private View dropView(long ms) {
        double k = smooth(((ms - shotStart) / 1000.0 - 1.2) / 1.6);
        return new View(dropAt.add(0, Mth.lerp(k, 2.2, 0.35), 0), dropAt.add(0, 0.5, 0), Mth.lerp(k, 5.5, 2.6), Double.NaN, false);
    }

    private void direct() {
        long ms = System.currentTimeMillis();
        if (match.big() && match.duel != null) battle(ms);
        View f = fight();
        boolean low = tense(ms), finish = kind == Kind.FIGHT && !fighting && ms - tenseAt < TENSE_MS; // the knockout stays on air
        boolean action = finish || (f != null && visible(f.clear)), tense = action && ms - tenseAt < TENSE_MS;
        if (dropAsked > 0 && ms - dropAsked > 4000) dropAsked = 0; // too late, it is down
        if (filmFocus(ms)) return; // a moderator or the crew sent the cameras to somebody
        if (dropAsked > 0 && match.ex.on() && kind != Kind.GIFT && (kind == null || ms - shotStart >= Math.min(holdMs(), 1500))) {
            dropAsked = 0;
            begin(Kind.DROP, null, ms, DROP_MS);
        } else if (tense && kind != Kind.FIGHT && (kind == null || ms - shotStart >= BREAK_OFF_MS)) {
            beginFight(ms); // someone is about to go down, or to hit very hard: back to the fight, whoever is on
        } else if (kind == null || ms - shotStart >= holdMs()) { // no whiplash: after a switch the shot stays for a while
            boolean person = kind == Kind.CHAT || kind == Kind.GIFT;
            boolean over = !person || ms >= shotEnd || spot(subject) == null || (kind == Kind.CHAT && !gifts.isEmpty());
            if (over && (tense || (action && ms < busyUntil) || !nextPerson(ms, action))) {
                if (action) {
                    if (kind != Kind.FIGHT || (ms >= shotEnd && !low)) beginFight(ms); // no other angle right before a knockout
                } else if (kind != Kind.CROWD || ms >= shotEnd) begin(Kind.CROWD, someone(), ms, CROWD_MS);
            }
        }
        View v = kind == Kind.CROWD ? crowd(ms) : kind == Kind.FIGHT ? fight() : kind == Kind.DROP ? dropView(ms) : person(ms);
        if (v == null) v = last; // they left before the camera may switch: it stays on their spot
        last = v;
        film(v, ms);
    }

    /** The least time a shot stays on air: during a fight a look at someone else is a quick one. */
    private long holdMs() {
        ArenaConfig cfg = match.config();
        if (kind == Kind.DROP) return DROP_MS;
        double s = cfg.stadiumHoldSeconds;
        if (kind == Kind.FOCUS) return FOCUS_LEAST_MS; // following somebody who walks: another camera takes over sooner
        if (kind == Kind.CHAT && fight() != null) s = Math.min(s, cfg.stadiumChatCutSeconds);
        if (kind == Kind.GIFT && fight() != null) s = Math.min(s, cfg.stadiumGiftSeconds);
        return (long) (s * 1000);
    }

    /** Watches the blows: the fight has the cameras until the first hit, whenever someone takes damage, and while blows are traded. */
    private void blows(long ms) {
        int n = 0;
        double hp = 0;
        for (Duel.Fighter x : match.duel.f) {
            n += x.hits + x.blocks + x.parries + x.clashes;
            if (!x.down) hp += x.health;
        }
        if (!fighting) { // the bell
            bellAt = ms;
            drawn = false;
            strikes = n;
            health = hp;
            busyUntil = lastStrikeAt = 0;
        }
        boolean hurt = hp < health - 0.5;
        if (hurt) busyUntil = ms + BUSY_MS;
        if (n != strikes) {
            if (ms - lastStrikeAt <= EXCHANGE_MS) busyUntil = ms + BUSY_MS;
            lastStrikeAt = ms;
        }
        if (!drawn && ms - bellAt < FIRST_HIT_MS) tenseAt = ms;
        drawn |= hurt;
        strikes = n;
        health = hp;
    }

    private void beginFight(long ms) {
        if (kind != Kind.FIGHT) fightSince = ms;
        else if (match.big() && ms >= shotEnd) pick(); // the next two
        begin(Kind.FIGHT, null, ms, (long) (match.config().stadiumCutSeconds * 1000));
    }

    /** Notes when a fighter is low on health or high on power (and the bell: the end of a fight is worth watching). Returns whether this is no time for another angle: one is low on health, or just went down. */
    private boolean tense(long ms) {
        if (match.big()) { // there is always somebody nearly down in a battle: gifts and chats get their turn all the same
            fighting = false;
            busyUntil = 0;
            return false;
        }
        boolean on = match.phase == Match.Phase.FIGHT && match.duel != null, low = false;
        if (match.duel != null && (match.phase == Match.Phase.INTRO || match.phase == Match.Phase.RESULTS)) tenseAt = ms; // the walkout, and the winner's moment
        if (on) blows(ms);
        if (on) {
            for (Duel.Fighter x : match.duel.f) {
                if (x.down) continue;
                low |= x.health <= x.maxHealth * match.config().stadiumLowHealth;
                if (x.viewer.strength >= match.config().stadiumHighPower) tenseAt = ms;
            }
        }
        if (low || (fighting && !on)) tenseAt = ms;
        fighting = on;
        return low || (!on && ms - tenseAt < TENSE_MS); // nor right after it
    }

    /** Starts the next gift or chat shot; false if nobody is waiting. */
    private boolean nextPerson(long ms, boolean action) {
        ArenaConfig cfg = match.config();
        // the fight comes back between two people
        if (action && kind != Kind.FIGHT) return false;
        if (talk != null && talkEnded == 0 && ms - talkFrom < TALK_LEAST_MS) return false; // whoever just came on over the fight has their moment
        Want w = take(gifts, ms, GIFT_STALE_MS, false);
        if (w != null) {
            // pricier gifts stay on longer: 1 coin = the base, 1,000 coins = twice that
            double k = 1 + Math.min(1, Math.log10(Math.max(1, w.coins)) / 3);
            show(Kind.GIFT, w.id, ms, (long) (cfg.stadiumGiftSeconds * 1000 * k));
            return true;
        }
        if (action && chatSplit()) return false; // they come on over the fight instead: talk()
        // ... and stays on for longer before a chat
        if (action && (ms - fightSince < cfg.stadiumActionSeconds * 1000)) return false;
        w = take(chats, ms, action ? CHAT_FRESH_MS : CHAT_STALE_MS, action);
        if (w == null) return false;
        show(Kind.CHAT, w.id, ms, (long) ((action ? cfg.stadiumChatCutSeconds : cfg.stadiumChatSeconds) * 1000));
        return true;
    }

    private Want take(Map<String, Want> from, long ms, long stale, boolean newest) {
        Want pick = null;
        for (Iterator<Want> it = from.values().iterator(); it.hasNext(); ) {
            Want w = it.next();
            Spot s = spot(w.id); // a figure of the drawn crowd too
            if (s == null || ms - w.at > (w.coins >= BIG_GIFT ? BIG_GIFT_STALE_MS : stale)) it.remove();
            else if (visible(s.head()) && (newest || pick == null)) pick = w; // else in a tunnel: maybe in a moment
        }
        if (pick != null) from.remove(pick.id);
        return pick;
    }

    private void show(Kind k, String id, long ms, long length) {
        if (kind != Kind.CROWD && id.equals(subject) && spot(id) != null) { // the same person again: stay on them, no cut
            kind = k;
            shotEnd = ms + length;
            return;
        }
        begin(k, id, ms, length);
    }

    private void begin(Kind k, String id, long ms, long length) {
        kind = k;
        subject = id;
        if (k == Kind.CHAT && id != null) match.onScreen(match.viewers.get(id), words(id, ms));
        shotStart = ms;
        shotEnd = ms + length;
        fresh = true;
    }

    /** Anyone a camera can see, for a look along the crowd. */
    private String someone() {
        List<Mob> crowd = new ArrayList<>();
        Map<Mob, String> ids = new HashMap<>();
        for (Viewers.Viewer v : match.viewers.all()) {
            Mob m = v.id.equals(subject) ? null : soldier(v.id);
            if (m == null) continue;
            crowd.add(m);
            ids.put(m, v.id);
        }
        while (!crowd.isEmpty()) {
            Mob m = crowd.remove(match.level().random.nextInt(crowd.size()));
            if (visible(head(m))) return ids.get(m);
        }
        return null;
    }

    // =====================================================================================================
    // framing

    private View person(long ms) {
        Spot s = spot(subject);
        if (s == null) return null;
        Mob m = soldier(subject);
        double h = s.height();
        Vec3 feet = s.feet();
        double t = (ms - shotStart) / 1000.0;
        // never tight: from the feet to the name over the head, or to where the chat bubble floats away.
        // A chat opens a little closer and zooms out as the bubble rises.
        boolean chat = kind == Kind.CHAT;
        double top = h + (chat ? BUBBLE : TAG + 0.6), wide = top * (chat ? 1.25 : 1.6);
        double frame = Mth.lerp(smooth(t / 1.8), wide * (chat ? 0.75 : 1.3), wide);
        double front = s.yaw() + 90;
        boolean fighter = false;
        if (m != null && match.duel != null && match.duel.bodiesValid()) for (Duel.Fighter x : match.duel.f) fighter |= x.mob == m;
        return new View(feet.add(0, top * 0.5, 0), s.head(), frame,
                fighter ? front + 90 : front, fighter);
    }

    /** The fight, and after it the winners. null: nobody is fighting. */
    private View fight() {
        if (match.duel == null || match.phase == Match.Phase.IDLE) return null;
        if (match.big() && pair.length == 0) return null;
        Vec3 c = match.center();
        boolean intro = match.phase == Match.Phase.INTRO;
        Vec3 sum = Vec3.ZERO, first = null, last = null;
        int n = 0;
        double h = 0.3;
        for (Duel.Fighter x : stars()) {
            if (gone(x) || (intro && below(x, c))) continue;
            Vec3 p = x.mob.position();
            sum = sum.add(p);
            if (first == null) first = p;
            last = p;
            h = Math.max(h, x.mob.getBbHeight());
            n++;
        }
        if (n == 0 && !intro) return null;
        if (match.big() && n == 1) // one soldier: from the feet to the name, with the ground around, from the front
            return new View(first.add(0, (h + tag()) / 2, 0), first.add(0, h, 0), Math.max(3.2 * Soldiers.pace(), (h + tag()) * 1.9), facing(), false);
        if (n < stars().length && intro) { // the walkout: some are still on their way up, so the whole floor with its gates
            return new View(c.add(0, 1, 0), c.add(0, 2, 0), match.radius() * 2.4, Double.NaN, true);
        }
        Vec3 mid = sum.scale(1.0 / n);
        double far = 0;
        for (Duel.Fighter x : stars()) if (!gone(x)) far = Math.max(far, x.mob.position().distanceTo(mid));
        // everyone from head to toe, with the names and health bars over (and out to the sides of) their heads
        // (film() works out the exact picture for the camera that is on)
        boolean results = match.phase == Match.Phase.RESULTS; // the winner stands free between the words on the TV
        double frame = Mth.clamp((far * 2 + bar() * 2) / (1 - 2 * EDGE_X), (results ? 2.8 : 1.4) * Soldiers.pace(), match.radius() * 2.4);
        // from the side of the fight, so both are in profile
        double side = n < 2 ? Double.NaN : Math.toDegrees(Math.atan2(last.z - first.z, last.x - first.x)) + 90;
        return new View(mid.add(0, (h + tag()) / 2, 0), intro ? c.add(0, 2, 0) : mid.add(0, h, 0), frame, side, true, !results);
    }

    /** Where the first of the pair still up looks. */
    private double facing() {
        for (Duel.Fighter x : pair) if (!gone(x)) return x.mob.getYRot() + 90;
        return Double.NaN;
    }

    /** Still under the stands, on the way up to its gate. */
    private static boolean below(Duel.Fighter x, Vec3 c) { return x.mob.getY() < c.y - 1.5 || x.mob.getY() > c.y + 4; }

    /**
     * Where the fighters are in the picture of a camera at eye that looks along yaw and pitch: left, right, bottom, top of
     * everything that must be seen (their bodies, names and health bars), as tangents from the middle. null: one is beside or behind it.
     */
    private double[] extents(Vec3 eye, double yaw, double pitch) { return extents(eye, yaw, pitch, List.of(stars())); }

    private static double[] extents(Vec3 eye, double yaw, double pitch, List<Duel.Fighter> who) {
        Vec3 f = Vec3.directionFromRotation((float) pitch, (float) yaw), right = f.cross(new Vec3(0, 1, 0)).normalize(), up = right.cross(f);
        double[] e = {1e9, -1e9, 1e9, -1e9};
        for (Duel.Fighter x : who) {
            if (gone(x)) continue;
            Vec3 feet = x.mob.position().subtract(eye), top = feet.add(0, x.mob.getBbHeight() + tag(), 0);
            double z = feet.dot(f), zt = top.dot(f);
            if (z < 1 || zt < 1) return null;
            e[0] = Math.min(e[0], top.dot(right) / zt - bar() / zt);
            e[1] = Math.max(e[1], top.dot(right) / zt + bar() / zt);
            e[2] = Math.min(e[2], feet.dot(up) / z);
            e[3] = Math.max(e[3], top.dot(up) / zt);
        }
        return e[1] < e[0] ? null : e;
    }

    private static boolean gone(Duel.Fighter x) { return x.down || x.mob == null || x.mob.isRemoved() || !x.mob.isAlive(); }

    /** Between fights: people in the stands, closing in slowly. */
    private View crowd(long ms) {
        Mob m = soldier(subject);
        if (m == null) {
            Vec3 c = match.center().add(0, 1, 0);
            return new View(c, c, match.radius() * (match.big() ? 0.8 : 2.2), Double.NaN, false);
        }
        Vec3 p = m.position().add(0, m.getBbHeight() * 0.6, 0);
        return new View(p, head(m), Mth.lerp(smooth((ms - shotStart) / (double) CROWD_MS), 7, 5), m.getYRot() + 90, false);
    }

    private static double smooth(double t) {
        t = Mth.clamp(t, 0, 1);
        return t * t * (3 - 2 * t);
    }

    // =====================================================================================================
    // the operator

    private void film(View v, long ms) {
        if (v == null) return;
        boolean cut = rig == null;
        if (fresh || rig == null) {
            boolean pan = kind == Kind.DROP && rig != null && open(v, rig.eye) >= 1 && frameAt(narrowest(rig), v.look.distanceTo(rig.eye)) <= v.frame * 1.2; // it swings over, no cut
            Rig next = pan ? rig : best(v, rig);
            if (next == null) next = rig != null ? rig : cameras.get(0); // hidden from everywhere: whoever is on it stays on it
            if (next != rig) {
                take(next);
                cut = true;
            } else {
                pull(ms, REFOCUS_MS, true); // the same camera swings over and finds focus again
                hand = SWING;
            }
            blocked = 0;
            lastCut = ms;
        } else {
            double open = open(v, rig.eye);
            blocked = open >= 1 ? 0 : blocked + 1;
            if (blocked > BLOCKED_TICKS && ms - shotStart >= holdMs()) {
                Rig next = best(v, null);
                if (next != null && next != rig && open(v, next.eye) > open) {
                    take(next);
                    cut = true;
                    shotEnd += Math.max(0, holdMs() - (shotEnd - ms));
                }
                else if (match.big() && open < 0.5 && kind == Kind.FIGHT) pair = new Duel.Fighter[0]; // nobody sees these two: on to others
                shotStart = lastCut = ms; // also when no camera sees them: don't try again every tick
                blocked = 0;
            }
            if (ms - lastCut > 1500) hand = FOLLOW;
        }
        Vec3 d = v.look.subtract(rig.eye);
        double toYaw = Mth.atan2(d.z, d.x) * Mth.RAD_TO_DEG - 90, toPitch = -Mth.atan2(d.y, Math.sqrt(d.x * d.x + d.z * d.z)) * Mth.RAD_TO_DEG;
        double angle = angleFor(v.frame, d.length());
        double[] e = v.fit ? extents(rig.eye, toYaw, toPitch) : null;
        if (e != null) { // the names and health bars right up to the edges, and in the middle
            toYaw += Math.toDegrees(Math.atan((e[0] + e[1]) / 2));
            toPitch -= Math.toDegrees(Math.atan((e[2] + e[3]) / 2));
            angle = 2 * Math.toDegrees(Math.atan(Math.max((e[1] - e[0]) / 2 / (1 - 2 * EDGE_X), (e[3] - e[2]) / 2 / (1 - 2 * EDGE_Y))));
        }
        if (cut || e == null) needed.clear();
        if (e != null) {
            while (!needed.isEmpty() && needed.peekLast()[1] <= angle) needed.pollLast();
            needed.addLast(new double[]{ms, angle});
            while (ms - needed.peekFirst()[0] > WIDE_MS) needed.pollFirst();
            angle = Math.min(needed.peekFirst()[1], angle * 1.35);
        }
        double toZoom = Math.log(Mth.clamp(angle, narrowest(rig), WIDEST));
        if (cut) {
            yaw = toYaw;
            pitch = toPitch;
            zoom = toZoom;
            yawV = pitchV = zoomV = 0;
            hand = FOLLOW;
            pull(ms, FOCUS_MS, false);
        } else {
            double[] s = follow(yaw, yaw + Mth.wrapDegrees(toYaw - yaw), yawV, hand);
            yaw = Mth.wrapDegrees(s[0]);
            yawV = s[1];
            s = follow(pitch, toPitch, pitchV, hand);
            pitch = s[0];
            pitchV = s[1];
            // a sudden dash: the closer a health bar comes to the edge, the quicker the lens opens, so none is ever cut off
            e = v.fit && hand == FOLLOW ? extents(rig.eye, yaw, pitch) : null;
            double lag = toZoom > zoom ? ZOOM_OUT : Mth.lerp(smooth((zoom - toZoom - 0.2) / 0.8), ZOOM_IN, ZOOM_OUT), least = -1e9;
            if (e != null) {
                double reach = Math.max(Math.max(-e[0], e[1]), Math.max(-e[2], e[3]));
                least = Math.log(Mth.clamp(2 * Math.toDegrees(Math.atan(reach)), narrowest(rig), WIDEST));
                double hurry = smooth(1 - (zoom - least) / 0.10); // 0: 10% of room left, 1: at the edge
                if (hurry > 0) {
                    toZoom = Math.max(toZoom, least + 0.10);
                    lag = Mth.lerp(hurry, ZOOM_OUT, ZOOM_SAVE);
                }
            }
            s = follow(zoom, toZoom, zoomV, lag);
            zoom = Math.max(s[0], least);
            zoomV = s[1];
        }
        float y = (float) yaw, p = (float) pitch, fov = (float) Math.exp(zoom);
        if (rig.tripod != null && (cut || match.level().getGameTime() % 2 == 0)) StadiumLink.aim(rig.tripod, y, p);
        Vec3 lens = rig.eye.add(Vec3.directionFromRotation(p, y).scale(0.3));
        StadiumLink.drive(match.level(), FEED, lens, y, p, fov, focus(ms), cut);
        lensAt = lens;
        lensYaw = y;
        lensPitch = p;
        lensFov = fov;
        if (match.config().stadiumDebug && (cut || fresh)) {
            ClayArena.LOGGER.info("Clay Arena stadium camera: {} {} {} at {} to {} (yaw {}, pitch {}, zoom {})", cut ? "cut" : "swing", kind,
                    subject == null ? "" : subject, BlockPos.containing(rig.eye).toShortString(), BlockPos.containing(v.look).toShortString(),
                    Math.round(y), Math.round(p), Math.round(fov * 10) / 10.0);
        }
        fresh = false;
    }

    // =====================================================================================================
    // the split screen: both sides at once while they walk in, each half filmed by its own camera

    /** A TV is as high as it is wide, so a half is half as wide as high; the empty edge beside a half's subject (part of the half). */
    private static final double HALF = 0.5, HALF_EDGE = 0.07;
    /** The split stays at least this long, stays this long after the first blow, and its cameras stay on air this long after it (the TVs change over when the next picture is live). */
    private static final long SPLIT_LEAST_MS = 2500, SPLIT_AFTER_MS = 200, SPLIT_TAIL_MS = 600;
    /** A half changes to another camera when its subject is hidden, but not before this. */
    private static final long HALF_HOLD_MS = 2000;

    /** The moment for it: the fighters are on their way from the gates, or a Red vs Blue match begins. */
    private boolean entrance() {
        ArenaConfig cfg = match.config();
        if (!cfg.stadiumSplit || match.duel == null || !canSplit()) return false;
        if (match.ex.on()) return false; // they come in one by one, all the time
        if (match.rvb.on()) return match.rvb.viewers().size() <= cfg.stadiumSplitRvbMax && match.rvb.entrance(cfg.stadiumSplitRvbSeconds);
        return match.walkingIn() && match.gate(0) != null && match.gate(1) != null;
    }

    private double[] struck() {
        double[] r = new double[2];
        for (Duel.Fighter x : match.duel.f) {
            r[0] += x.hits + x.blocks + x.parries + x.clashes;
            if (!x.down) r[1] += x.health;
        }
        return r;
    }

    /** Once it is on it stays until they clash: the first blow that lands or is blocked. Or sooner when it shows nothing more. */
    private boolean beforeClash(long ms) {
        if (match.duel == null || ms - splitSince > match.config().stadiumSplitMaxSeconds * 1000) return false;
        if (match.rvb.on() ? !match.rvb.entrance(1e6) : match.phase != Match.Phase.INTRO && match.phase != Match.Phase.FIGHT) return false;
        double[] s = struck();
        if (s[0] < splitStrikes) splitStrikes = (int) s[0]; // (counted from the start again at the bell)
        if (s[0] > splitStrikes || !match.rvb.on() && match.phase == Match.Phase.FIGHT && s[1] < splitHealth - 0.5) return false;
        splitHealth = s[1]; // (gifts add to it on the way)
        for (Half h : halves) if (h.lostSince != 0 && ms - h.lostSince > 3000) return false; // no camera sees one of them
        if (gap() > (match.rvb.on() ? 2.5 : 1)) splitClose = 0;
        else if (splitClose == 0) splitClose = ms;
        return splitClose == 0 || ms - splitClose < (match.rvb.on() ? 0 : 1000);
    }

    /** How far apart the two sides are: the closest two of them (Red vs Blue: the front of both teams, along the field). */
    private double gap() {
        Duel.Fighter[] f = match.duel.f;
        double best = 1e9;
        if (match.rvb.on()) {
            double red = -1e9, blue = 1e9;
            for (Duel.Fighter x : f) {
                if (gone(x)) continue;
                if (x.team == 0) red = Math.max(red, x.mob.getX());
                else blue = Math.min(blue, x.mob.getX());
            }
            return blue - red;
        }
        for (Duel.Fighter a : f) if (a.team == 0 && !gone(a)) for (Duel.Fighter b : f) if (b.team != 0 && !gone(b)) best = Math.min(best, a.mob.distanceTo(b.mob));
        return best;
    }

    /** Runs the split screen. may: nothing more important is on. True while it has the TVs. */
    private boolean split(boolean may) {
        long ms = System.currentTimeMillis();
        boolean now = halves != null && splitEnded == 0 ? match.config().stadiumSplit && beforeClash(ms) : entrance();
        if (!now) noSplit = false;
        if (halves != null && splitEnded != 0 && ms - splitEnded > SPLIT_TAIL_MS) endSplit();
        if (halves == null) {
            if (!now || !may || noSplit) return false;
            Half[] two = {new Half(), new Half()};
            for (int i = 0; i < 2; i++) {
                two[i].route = route(i);
                two[i].rig = pick(half(i, List.of(), null), i == 0 ? null : two[0].rig, two[i].route);
                if (two[i].rig == null) { // no two cameras for this
                    noSplit = true;
                    return false;
                }
            }
            release(); // the one picture stays where it was, behind the split
            halves = two;
            splitSince = splitWanted = ms;
            splitClose = 0;
            double[] s = struck();
            splitStrikes = (int) s[0];
            splitHealth = s[1];
            splitEnded = 0;
            if (match.config().stadiumDebug) ClayArena.LOGGER.info("Clay Arena stadium camera: split screen from {} and {}", BlockPos.containing(two[0].rig.eye).toShortString(), BlockPos.containing(two[1].rig.eye).toShortString());
        }
        if (now) splitWanted = ms;
        if (splitEnded == 0 && (!may || !match.config().stadiumSplit || match.duel == null || ms - splitWanted > SPLIT_AFTER_MS && ms - splitSince > SPLIT_LEAST_MS)) {
            splitEnded = talkOver = ms;
            noSplit = true; // once per entrance
            if (match.config().stadiumDebug) ClayArena.LOGGER.info("Clay Arena stadium camera: split screen over after {} s, struck {}, {} blocks apart", (ms - splitSince) / 100 / 10.0, match.duel == null ? "-" : struck()[0] - splitStrikes, match.duel == null ? "-" : Math.round(gap() * 10) / 10.0);
            if (may) { // one picture again, with a cut
                release();
                kind = null;
                last = null;
            }
        }
        for (int i = 0; i < 2; i++) film(halves[i], i, ms);
        if (splitEnded != 0) return false;
        if (lensAt != null) StadiumLink.drive(match.level(), FEED, lensAt, lensYaw, lensPitch, lensFov, 1, false);
        return true;
    }

    private void endSplit() {
        if (halves == null) return;
        for (Half h : halves) home(h);
        halves = null;
        splitEnded = 0;
    }

    /** A half lets go of its camera: it turns back, unless the one picture is filmed with it now. */
    private void home(Half h) {
        Rig r = h.rig;
        if (r != null && r != rig && r.tripod != null && !r.tripod.isRemoved()) StadiumLink.aim(r.tripod, r.homeYaw, r.homePitch);
    }

    /** The camera for a half: never the other half's, and rather one that looks them in the face than one high up. */
    private Rig pick(View v, Rig other, List<Vec3> route) {
        taken = other;
        wayIn = route;
        halfPick = true;
        try {
            return best(v, null);
        } finally {
            taken = null;
            wayIn = List.of();
            halfPick = false;
        }
    }

    /** The way a side's first fighter is walking now, at the height of its head; before it has set out: roughly through its gate. */
    private List<Vec3> route(int side) {
        if (match.rvb.on() || match.duel == null) return List.of();
        for (Duel.Fighter x : match.duel.f) {
            if (x.team != side || gone(x)) continue;
            net.minecraft.world.level.pathfinder.Path p = x.mob.getNavigation().getPath();
            if (p == null || p.getNodeCount() < 2) break;
            List<Vec3> out = new ArrayList<>();
            for (int i = 0; i < p.getNodeCount(); i++) out.add(p.getNode(i).asVec3().add(0.5, 0.5, 0.5));
            return out;
        }
        return match.wayIn(side);
    }

    /** Everyone of a side who is up from under the stands. */
    private List<Duel.Fighter> up(int side) {
        List<Duel.Fighter> out = new ArrayList<>();
        if (match.duel == null || match.rvb.on()) return out; // (Red vs Blue: the whole gate, whoever runs through)
        Vec3 c = match.center();
        for (Duel.Fighter x : match.duel.f) if (x.team == side && !gone(x) && !below(x, c)) out.add(x);
        return out;
    }

    /** Where this half's camera will see them first (they come round a corner or out of the dark). */
    private Vec3 door(Half h, int side) {
        if (h.door == null && h.rig != null) for (Vec3 p : h.route) {
            if (!sees(p, h.rig.eye)) continue;
            h.door = p.add(0, 0.2, 0);
            break;
        }
        return h.door;
    }

    /** What a half shows: its gate, and then whoever comes out of it. */
    private View half(int side, List<Duel.Fighter> who, Vec3 door) {
        Vec3 c = match.center();
        if (match.rvb.on()) {
            int f = side == 0 ? -1 : 1;
            Vec3 at = front(side);
            if (at != null) return new View(at.add(0, 0.6, 0), at.add(0, 0.9, 0), 7, side == 0 ? 0 : 180, false);
            at = c.add(f * 23, 1.4, 0);
            return new View(at, c.add(f * 21, 2.2, 0), 7, side == 0 ? 0 : 180, false);
        }
        Vec3 gate = match.gate(side), in = c.subtract(gate);
        double front = Math.toDegrees(Math.atan2(in.z, in.x));
        if (who.isEmpty()) return new View(door == null ? gate.add(0, 0.7, 0) : door, gate.add(0, 0.6, 0), 4.4, front, false);
        Vec3 sum = Vec3.ZERO;
        double h = 0.3;
        for (Duel.Fighter x : who) {
            sum = sum.add(x.mob.position());
            h = Math.max(h, x.mob.getBbHeight());
        }
        Vec3 mid = sum.scale(1.0 / who.size());
        double far = 0;
        for (Duel.Fighter x : who) far = Math.max(far, x.mob.position().distanceTo(mid));
        return new View(mid.add(0, (h + tag()) / 2, 0), mid.add(0, h * 0.8, 0), (far * 2 + bar() * 2) / HALF / (1 - 2 * HALF_EDGE), front, false);
    }

    /** Red vs Blue: the middle of the team's front, the eight who are furthest on; null while nobody is out. */
    private Vec3 front(int side) {
        java.util.PriorityQueue<Duel.Fighter> lead = new java.util.PriorityQueue<>(java.util.Comparator.comparingDouble(x -> side == 0 ? x.mob.getX() : -x.mob.getX()));
        for (Duel.Fighter x : match.duel.f) {
            if (x.team != side || gone(x)) continue;
            lead.add(x);
            if (lead.size() > 8) lead.poll();
        }
        if (lead.isEmpty()) return null;
        Vec3 sum = Vec3.ZERO;
        for (Duel.Fighter x : lead) sum = sum.add(x.mob.position());
        return sum.scale(1.0 / lead.size());
    }

    /** How wide a half waits for so many of them. */
    private static double room(int n) { return 4.4 + Math.min(4, n - 1) * 1.1; }

    /** One tick of a half's camera: a slow, steady hand like the one picture's, with the names and health bars always inside. */
    private void film(Half h, int side, long ms) {
        if (match.center() == null) return;
        if (!cameras.contains(h.rig)) h.rig = null; // it was taken away
        List<Duel.Fighter> who = up(side);
        if (h.rig != null) for (Duel.Fighter x : who) if (!h.seen.contains(x) && sees(head(x.mob), h.rig.eye)) {
            h.seen.add(x);
            h.seenAt = ms;
        }
        List<Duel.Fighter> hidden = who.stream().filter(x -> !h.seen.contains(x)).toList();
        who.retainAll(h.seen); // until then: the gate they come out of
        View v = splitEnded != 0 && match.duel == null ? null : half(side, who, door(h, side));
        if (v == null) return;
        if (who.isEmpty() && !hidden.isEmpty() && !match.rvb.on()) { // nearly there: already turning to where they step out
            Vec3 look = v.look;
            Vec3 at = hidden.stream().map(x -> head(x.mob)).min(java.util.Comparator.comparingDouble(look::distanceToSqr)).get();
            v = new View(look.lerp(at, smooth((7 - at.distanceTo(look)) / 5)), v.clear, room(hidden.size()), v.front, false);
        }
        Vec3 step = Vec3.ZERO;
        List<Duel.Fighter> walk = who.isEmpty() ? hidden : who;
        for (Duel.Fighter x : walk) step = step.add(new Vec3(x.mob.getX() - x.mob.xo, 0, x.mob.getZ() - x.mob.zo).scale(1.0 / walk.size()));
        if (!match.walkingIn() && !match.rvb.on()) step = Vec3.ZERO; // stepping in and out before the first blow: no swaying along
        h.pace = step.lengthSqr() > 1 ? h.pace : h.pace.lerp(step, 0.2); // a hop is no walk
        boolean cut = h.cutAt == 0;
        h.blocked = h.rig != null && sees(v.clear, h.rig.eye) ? 0 : h.blocked + 1;
        h.lostSince = h.blocked == 0 ? 0 : h.lostSince == 0 ? ms : h.lostSince;
        if (splitEnded == 0 && (h.rig == null || h.blocked > BLOCKED_TICKS && ms - h.cutAt > HALF_HOLD_MS)) {
            Rig next = pick(v, halves[1 - side].rig, h.route);
            if (next != null && next != h.rig) {
                home(h);
                h.rig = next;
                h.door = null;
                cut = true;
            }
            h.blocked = 0;
        }
        if (h.rig == null) return;
        Vec3 eye = h.rig.eye, d = v.look.subtract(eye);
        double toYaw = Mth.atan2(d.z, d.x) * Mth.RAD_TO_DEG - 90, toPitch = -Mth.atan2(d.y, Math.sqrt(d.x * d.x + d.z * d.z)) * Mth.RAD_TO_DEG;
        double angle = angleFor(v.frame, d.length());
        double[] e = who.isEmpty() ? null : extents(eye, toYaw, toPitch, who);
        if (e != null) {
            toYaw += Math.toDegrees(Math.atan((e[0] + e[1]) / 2));
            toPitch -= Math.toDegrees(Math.atan((e[2] + e[3]) / 2));
            angle = 2 * Math.toDegrees(Math.atan(Math.max((e[1] - e[0]) / 2 / HALF / (1 - 2 * HALF_EDGE), (e[3] - e[2]) / 2 / (1 - 2 * EDGE_Y))));
        }
        if (!who.isEmpty() && !hidden.isEmpty() && !match.rvb.on()) angle = Math.max(angle, angleFor(room(who.size() + hidden.size()), d.length())); // more of them on the way
        if (!who.isEmpty()) {
            Vec3 a = d.add(h.pace.scale(FOLLOW * 20));
            toYaw += Mth.wrapDegrees((Mth.atan2(a.z, a.x) - Mth.atan2(d.z, d.x)) * Mth.RAD_TO_DEG);
            toPitch -= (Mth.atan2(a.y, Math.sqrt(a.x * a.x + a.z * a.z)) - Mth.atan2(d.y, Math.sqrt(d.x * d.x + d.z * d.z))) * Mth.RAD_TO_DEG;
        }
        double toZoom = Math.log(Mth.clamp(angle, narrowest(h.rig), WIDEST));
        if (cut) {
            h.yaw = toYaw;
            h.pitch = toPitch;
            h.zoom = toZoom;
            h.yawV = h.pitchV = h.zoomV = 0;
            h.cutAt = ms;
        } else {
            double[] s = follow(h.yaw, h.yaw + Mth.wrapDegrees(toYaw - h.yaw), h.yawV, FOLLOW);
            h.yaw = Mth.wrapDegrees(s[0]);
            h.yawV = s[1];
            s = follow(h.pitch, toPitch, h.pitchV, FOLLOW);
            h.pitch = s[0];
            h.pitchV = s[1];
            e = who.isEmpty() ? null : extents(eye, h.yaw, h.pitch, who);
            double lag = toZoom > h.zoom ? ZOOM_OUT : ZOOM_IN, least = -1e9;
            if (e != null) { // the closer a health bar comes to the edge, the quicker the lens opens
                double reach = Math.max(Math.max(-e[0], e[1]) / HALF, Math.max(-e[2], e[3]));
                least = Math.log(Mth.clamp(2 * Math.toDegrees(Math.atan(reach)), narrowest(h.rig), WIDEST));
                double hurry = smooth(1 - (h.zoom - least) / 0.10);
                if (hurry > 0) {
                    toZoom = Math.max(toZoom, least + 0.10);
                    lag = Mth.lerp(hurry, ZOOM_OUT, ZOOM_SAVE);
                }
                if (ms - h.seenAt < 1000) { // just stepped out: turn to them, don't throw the lens open
                    toZoom = Math.log(Mth.clamp(angle, narrowest(h.rig), WIDEST));
                    lag = 0.5;
                    least = -1e9;
                }
            }
            s = follow(h.zoom, toZoom, h.zoomV, lag);
            h.zoom = e != null && s[0] < least && least - s[0] < 0.12 ? least : s[0]; // never cut off; somebody new still outside comes in smoothly
            h.zoomV = s[1];
        }
        float y = (float) h.yaw, p = (float) h.pitch;
        if (h.rig.tripod != null && h.rig != rig && (cut || match.level().getGameTime() % 2 == 0)) StadiumLink.aim(h.rig.tripod, y, p);
        if (match.config().stadiumDebug && (cut || match.level().getGameTime() % 10 == 0)) {
            e = who.isEmpty() ? null : extents(eye, h.yaw, h.pitch, who);
            double half = Math.tan(h.zoom == 0 ? 0.5 : Math.toRadians(Math.exp(h.zoom) / 2)); // 1 = right at the edge
            ClayArena.LOGGER.info("Clay Arena split screen: {} half{} from {} door {}, {} up at {}, zoom {}, edge x {} y {}, sees {}", side == 0 ? "left" : "right", cut ? " CUT" : "", BlockPos.containing(eye).toShortString(), h.door == null ? "-" : BlockPos.containing(h.door).toShortString() + (h.route.size() > 5 ? " path" : ""), who.size(), up(side).stream().map(x -> x.mob.blockPosition().toShortString()).limit(1).toList(),
                    Math.round(Math.exp(h.zoom) * 10) / 10.0, e == null ? "-" : Math.round(Math.max(-e[0], e[1]) / HALF / half * 100) / 100.0, e == null ? "-" : Math.round(Math.max(-e[2], e[3]) / half * 100) / 100.0, sees(v.clear, eye));
        }
        StadiumLink.drive(match.level(), HALVES[side], eye.add(Vec3.directionFromRotation(p, y).scale(0.3)), y, p, (float) Math.exp(h.zoom), 1, cut);
    }

    // =====================================================================================================
    // the chat split: whoever chats during a fight on the top half, the fight below, so it never leaves the screen

    /** A chatter has the top half at least this long before the next one (or a gift) gets a turn; the fight has the whole TV at least this long before the next split. */
    private static final long TALK_LEAST_MS = 4000, TALK_GAP_MS = 2500;
    /** The half's width over its height, and the part of it above and below that the strip in the middle or the TV's edge may cover. */
    private static final double STACK_WIDE = 2, STACK_EDGE = 0.12;

    private boolean chatSplit() {
        ArenaConfig cfg = match.config();
        return cfg.stadiumChatSplit && canStack() && !match.ex.on() && (!match.rvb.on() || match.rvb.viewers().size() <= cfg.stadiumSplitRvbMax);
    }

    /** Since when the top half has been somebody's without a break, and whether the last time was a long one. */
    private long talkSince;
    private boolean talkLong;

    /** Somebody in a 1v1 or team fight is low on health: the fight has the whole TV. */
    private boolean nearlyDown() {
        if (match.big()) return false;
        for (Duel.Fighter x : match.duel.f) if (!x.down && x.health <= x.maxHealth * match.config().stadiumLowHealth) return true;
        return false;
    }

    /** Runs the chat split. may: nothing more important is on. */
    private void talk(boolean may) {
        long ms = System.currentTimeMillis(), stay = (long) (Math.max(1, match.config().stadiumChatSplitSeconds) * 1000);
        if (talk != null && talkEnded != 0 && ms - talkEnded > SPLIT_TAIL_MS) endTalk();
        boolean on = may && (halves == null || splitEnded != 0) && kind == Kind.FIGHT && rig != null && match.duel != null && chatSplit()
                && (match.rvb.on() ? pair.length > 0 : match.phase == Match.Phase.FIGHT);
        boolean up = talk != null && talkEnded == 0;
        // a busy chat: the fight has the whole TV again after a while, and always when somebody is about to go down
        long most = (long) (match.config().stadiumChatSplitMaxSeconds * 1000), rest = talkLong ? Math.max(TALK_GAP_MS, (long) (match.config().stadiumActionSeconds * 1000)) : TALK_GAP_MS;
        boolean low = on && nearlyDown(), more = !up || ms + stay - talkSince <= most;
        if (on) {
            for (Duel.Fighter x : stars()) if (x.viewer != null) chats.remove(x.viewer.id); // on the screen already
            if (up && more && spot(talker) != null && chats.remove(talker) != null) { // they go on writing
                talkUntil = Math.max(talkUntil, ms + stay);
                talkText = words(talker, ms);
            }
            if (!low && more && (up ? ms - talkFrom >= TALK_LEAST_MS : talk == null && ms - talkOver >= rest)) {
                Want w = take(chats, ms, CHAT_FRESH_MS, true);
                if (w != null) beginTalk(w.id, ms, stay);
            }
        }
        if (up && (!on || ms >= talkUntil || low && ms - talkFrom >= TALK_LEAST_MS)) {
            talkEnded = ms;
            talkLong = talkEnded - talkSince >= most - stay;
        }
        if (talk == null) return;
        filmTalk(ms);
        filmLow(ms);
    }

    private void beginTalk(String id, long ms, long stay) {
        Spot s = spot(id);
        if (s == null) return;
        View v = talkView(s);
        Rig next = pickTalk(v);
        if (next == null) return;
        if (talk == null) {
            talk = new Half();
            talkSince = ms;
            lowRig = null;
        } else if (talk.rig != next) home(talk);
        talkSwing = talk.rig == next; // the same camera swings over and finds focus again
        if (!talkSwing) talk.cutAt = 0;
        talk.rig = next;
        talk.blocked = 0;
        talkView = v;
        talker = id;
        talkName = match.viewers.get(id).name;
        talkText = words(id, ms);
        match.onScreen(match.viewers.get(id), talkText);
        talkFrom = talkFocus = ms;
        talkUntil = ms + stay;
        talkEnded = 0;
        if (match.config().stadiumDebug) ClayArena.LOGGER.info("Clay Arena chat split: {} on top from {}{}, the fight below from {}", talkName, BlockPos.containing(next.eye).toShortString(), talkSwing ? " (swing)" : "", BlockPos.containing(rig.eye).toShortString());
    }

    private void endTalk() {
        if (talk == null) return;
        home(talk);
        talk = null;
        talkOver = talkEnded == 0 ? System.currentTimeMillis() : talkEnded;
        talkEnded = 0;
        talker = null;
        talkView = null;
        lowRig = null;
    }

    /** Rather not the camera that films the fight; its tripod can only point one way. */
    private Rig pickTalk(View v) {
        close = true;
        try {
            return pickTalker(v);
        } finally {
            close = false;
        }
    }

    private Rig pickTalker(View v) {
        taken = rig;
        try {
            Rig r = best(v, null);
            if (r != null) return r;
        } finally {
            taken = null;
        }
        return best(v, null);
    }

    /** Close: the chatter is a third of the half's height. */
    private static View talkView(Spot s) {
        double h = s.height(), frame = h * 3; // what they say is written over the lower edge, so they sit a little higher
        return new View(s.feet().add(0, h * 0.5 - frame * 0.1, 0), s.head(), frame, s.yaw() + 90, false);
    }

    private void filmTalk(long ms) {
        Half h = talk;
        Spot at = spot(talker);
        if (at != null) talkView = talkView(at); // gone: it stays on their spot until the time is up
        View v = talkView;
        boolean cut = h.cutAt == 0;
        if (!cameras.contains(h.rig)) h.rig = null; // it was taken away
        h.blocked = h.rig != null && sees(v.clear, h.rig.eye) ? 0 : h.blocked + 1;
        if (h.rig == null || h.blocked > BLOCKED_TICKS && ms - h.cutAt > HALF_HOLD_MS) {
            Rig next = pickTalk(v);
            if (next != null && next != h.rig) {
                home(h);
                h.rig = next;
                talkSwing = false;
                talkFocus = ms;
                cut = true;
            }
            h.blocked = 0;
        }
        if (h.rig == null) return;
        Vec3 d = v.look.subtract(h.rig.eye);
        double toYaw = Mth.atan2(d.z, d.x) * Mth.RAD_TO_DEG - 90, toPitch = -Mth.atan2(d.y, Math.sqrt(d.x * d.x + d.z * d.z)) * Mth.RAD_TO_DEG;
        double toZoom = Math.log(Mth.clamp(angleFor(v.frame, d.length()), h.rig.telescope ? 1.5 : 6, WIDEST));
        if (cut) {
            h.yaw = toYaw;
            h.pitch = toPitch;
            h.zoom = toZoom;
            h.yawV = h.pitchV = h.zoomV = 0;
            h.cutAt = ms;
        } else {
            double lag = talkSwing && ms - talkFocus < 1500 ? SWING : FOLLOW;
            double[] s = follow(h.yaw, h.yaw + Mth.wrapDegrees(toYaw - h.yaw), h.yawV, lag);
            h.yaw = Mth.wrapDegrees(s[0]);
            h.yawV = s[1];
            s = follow(h.pitch, toPitch, h.pitchV, lag);
            h.pitch = s[0];
            h.pitchV = s[1];
            s = follow(h.zoom, toZoom, h.zoomV, ZOOM_OUT);
            h.zoom = s[0];
            h.zoomV = s[1];
        }
        float y = (float) h.yaw, p = (float) h.pitch;
        if (h.rig.tripod != null && h.rig != rig && (cut || match.level().getGameTime() % 2 == 0)) StadiumLink.aim(h.rig.tripod, y, p);
        StadiumLink.drive(match.level(), STACK[0], h.rig.eye.add(Vec3.directionFromRotation(p, y).scale(0.3)), y, p, (float) Math.exp(h.zoom), focus(ms, talkFocus, talkSwing ? REFOCUS_MS : FOCUS_MS, talkSwing), cut);
        if (match.config().stadiumDebug && match.level().getGameTime() % 20 == 0) debugStack(h);
    }

    /** The fight in the bottom half: as wide as in the whole picture, and never so tight that a head or a name is cut off. */
    private void filmLow(long ms) {
        boolean cut = false;
        if (kind == Kind.FIGHT && rig != null && lensAt != null && match.duel != null && talkEnded == 0) {
            cut = lowRig != rig;
            lowRig = rig;
            lowAt = lensAt;
            lowYaw = lensYaw;
            lowPitch = lensPitch;
            double[] e = extents(rig.eye, yaw, pitch);
            double tall = e == null ? 0 : Math.max(-e[2], e[3]), roomy = tall / (1 - 2 * STACK_EDGE);
            lowTall = cut ? roomy : Math.max(tall, Mth.lerp(roomy > lowTall ? 0.3 : 0.04, lowTall, roomy)); // opens quickly, closes slowly
            lowFov = (float) Math.min(WIDEST, 2 * Math.toDegrees(Math.atan(Math.max(Math.tan(Math.toRadians(lensFov / 2)) / STACK_WIDE, lowTall))));
        }
        if (lowAt != null) StadiumLink.drive(match.level(), STACK[1], lowAt, lowYaw, lowPitch, lowFov, kind == Kind.FIGHT ? focus(ms) : 1, cut);
    }

    /** How far out what must be seen is in both halves: 1 = right at the edge. */
    private void debugStack(Half h) {
        double[] e = lowRig == null || match.duel == null ? null : extents(lowRig.eye, lowYaw, lowPitch);
        double low = Math.tan(Math.toRadians(lowFov / 2));
        Spot s = spot(talker);
        ClayArena.LOGGER.info("Clay Arena chat split: {} zoom {}, seen {}; fight zoom {}, edge x {} y {}, waiting {}", talkName, Math.round(Math.exp(h.zoom) * 10) / 10.0, s != null && sees(s.head(), h.rig.eye),
                Math.round(lowFov * 10) / 10.0, e == null ? "-" : Math.round(Math.max(-e[0], e[1]) / STACK_WIDE / low * 100) / 100.0, e == null ? "-" : Math.round(Math.max(-e[2], e[3]) / low * 100) / 100.0, chats.size());
    }

    private void take(Rig next) {
        release();
        rig = next;
    }

    private void pull(long ms, long length, boolean swing) {
        focusFrom = ms;
        focusFor = length;
        refocus = swing;
    }

    /** 0 out of focus, 1 sharp. A cut starts soft and finds the subject; a swing loses it halfway and finds it again. */
    private float focus(long ms) { return focus(ms, focusFrom, focusFor, refocus); }

    private float focus(long ms, long from, long length, boolean refocus) {
        double t = (ms - from) / (double) Math.max(1, length);
        if (t >= 1 || !match.config().stadiumFocusPull) return 1;
        return (float) (refocus ? 1 - 0.8 * Math.sin(Math.PI * Mth.clamp(t, 0, 1)) : 0.15 + 0.85 * smooth(t));
    }

    /** One tick of a smooth hand: a spring that never overshoots. Returns the new value and its speed. */
    static double[] follow(double at, double to, double speed, double lag) {
        double dt = 0.05, w = 2 / lag, x = w * dt, e = 1 / (1 + x + 0.48 * x * x + 0.235 * x * x * x);
        double off = at - to, k = (speed + w * off) * dt;
        return new double[]{to + (off + k) * e, (speed - w * k) * e};
    }

    String status() {
        if (!match.config().stadiumCamera) return "stadium cameras off";
        return "stadium cameras on " + screens + " TVs from " + rigs.size() + " tripods, showing "
                + (onScreens != null && !onScreens.equals(FEED) ? "the camera in your hand; next " : "")
                + (halves != null && splitEnded == 0 ? "both sides walking in (split screen); next " : "")
                + (talk != null && talkEnded == 0 ? talkName + " over the fight (chat split); next " : "")
                + (focusId == null ? "" : "sent to " + focusId + "; ")
                + (kind == null ? "nothing yet" : kind.name().toLowerCase(java.util.Locale.ROOT))
                + (subject == null ? "" : " " + subject) + (kind == Kind.FIGHT && System.currentTimeMillis() - tenseAt < TENSE_MS ? ", staying on it" : "") + ", waiting: " + gifts.size() + " gifts, " + chats.size() + " chats";
    }
}
