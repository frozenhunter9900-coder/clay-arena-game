package com.clayarena;

import it.unimi.dsi.fastutil.ints.IntList;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Display;
import net.minecraft.world.entity.LightningBolt;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.ai.navigation.PathNavigation;
import net.minecraft.world.level.pathfinder.Path;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.projectile.FireworkRocketEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.FireworkExplosion;
import net.minecraft.world.item.component.Fireworks;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.UUID;

/**
 * The versus loop: viewers join and sit in the stands, the top two of the queue fight, both rest for a few matches,
 * the next two step in. Runs on the server thread only.
 */
public final class Match {
    public enum Phase { IDLE, INTRO, FIGHT, RESULTS }

    public static final String[] SIDE_NAMES = {"RED", "BLUE"};
    private static final ChatFormatting[] COLORS = {ChatFormatting.RED, ChatFormatting.BLUE};

    private final MinecraftServer server;
    private ArenaConfig cfg;
    public final Hud hud;
    public final Feed feed = new Feed();
    public final Viewers viewers = new Viewers();
    private final HealthBars bars = new HealthBars();
    /** The automatic TV cameras (/stadium camera). */
    final Stadium stadium = new Stadium(this);
    /** Stream records and the banners that show them. */
    final Mvp mvp = new Mvp();
    final Banners banners = new Banners(this, mvp);
    /** Red vs Blue: everybody fights in their own stadium. While it is on, the arena's own matches wait. */
    final Rvb rvb = new Rvb(this);
    /** Extraction: in and out of the giant arena. */
    final Extraction ex = new Extraction(this);
    /** The bigger versus arena and its field. */
    final Versus versus = new Versus(this);
    /** Lots of loot at every point of interest. */
    final DropParty party = new DropParty(this);

    /** One of the big nonstop modes is on, in its own arena: Red vs Blue or Extraction. */
    boolean big() { return rvb.on() || ex.on(); }

    /** The viewers of the big mode that is on. */
    private java.util.Collection<Viewers.Viewer> bigViewers() { return ex.on() ? ex.viewers() : rvb.viewers(); }
    /** Chat commands in the smaller arena. */
    final RingOrders ring = new RingOrders(this);
    /** Named banners on the battlefields that viewers send their soldiers to. */
    final Flags flags = new Flags(this);
    private final Emotes emotes;
    /** Counts the commands carried out outside a fight, so Emotes can tell a refused one. */
    int standOrders;
    public Phase phase = Phase.IDLE;
    /** Matches finished so far (drives resting). */
    public int finished;
    public Duel duel;
    public final Viewers.Viewer[] fighters = new Viewers.Viewer[2];
    public int winner = -1;
    private long phaseStart = System.currentTimeMillis();
    private long slowMoUntil;
    private ArenaBuilder.Layout layout;
    private final Map<String, Integer> seatOf = new HashMap<>();
    private final Map<Integer, UUID> seatEntity = new HashMap<>();
    public static final String SEAT_TAG = "clayarena_seat";
    private final Map<Integer, UUID> seatVehicle = new HashMap<>();
    private final Map<String, Viewers.Viewer> seatedViewer = new HashMap<>();
    private final Map<String, Trip> trips = new HashMap<>();
    private final java.util.Set<UUID> claimed = new java.util.HashSet<>();
    // walking: soldiers in and out through the corridors; the next fighters on their way to the wool; gates
    private Venue venue;
    /** The Galaxy gift's stained glass floor. */
    public final GalaxyFloor galaxyFloor = new GalaxyFloor();
    /** Scrolls and spell books. */
    public final Magic magic = new Magic(this);
    public final GodWand god = new GodWand(this);
    private final TestPress press = new TestPress(this);
    final TestCrowd testCrowd = new TestCrowd(this);
    private boolean venueScanned;
    private final Map<UUID, Walk> walks = new HashMap<>();
    private final Viewers.Viewer[] next = new Viewers.Viewer[2];
    private final Mob[] nextMob = new Mob[2];
    private final Mob[] nextWalker = new Mob[2];
    private long prepStart;
    private final Map<UUID, Long> outgoing = new HashMap<>();
    /** viewer id -> their soldier walking out after a fight (so a chat doesn't seat a second one). */
    private final Map<String, Mob> outgoingBy = new HashMap<>();
    private boolean entering;
    private boolean[] inPlace = new boolean[2];
    /** Team matches: the extra soldiers on each side of the next match (the leaders are next[0], next[1]). */
    private final List<List<Viewers.Viewer>> nextCrew = List.of(new ArrayList<>(), new ArrayList<>());
    /** viewer id -> an extra's soldier waiting on its wool / walking down to it. */
    private final Map<String, Mob> crewMob = new HashMap<>(), crewWalker = new HashMap<>();
    // the winner's sweep of the floor
    private UUID winTarget;
    private double winBest;
    private long winStuckSince;
    private Stuck winStuck;
    // the pink stress button
    private long stressUntil;
    private final List<String[]> stressCrowd = new ArrayList<>();
    private final Random random = new Random();

    Random random() { return random; }
    private final List<Runnable> later = new ArrayList<>();
    private int pendingFireworks;
    public long eventsHandled;

    public Match(MinecraftServer server, ArenaConfig cfg) {
        this.server = server;
        this.cfg = cfg;
        this.hud = new Hud();
        viewers.waitWorth = cfg.waitWorthLikes;
        viewers.chatWorth = cfg.chatWorthLikes;
        viewers.shareWorth = cfg.shareWorthLikes;
        relayout();
        this.emotes = new Emotes(this);
    }

    public ArenaConfig config() { return cfg; }

    public void reconfigure(ArenaConfig cfg) {
        this.cfg = cfg;
        viewers.waitWorth = cfg.waitWorthLikes;
        viewers.chatWorth = cfg.chatWorthLikes;
        viewers.shareWorth = cfg.shareWorthLikes;
        relayout();
    }

    public void relayout() {
        layout = cfg.center == null ? null : ArenaBuilder.layout(ringPos(), cfg.ringRadius(), Station.list());
        if (layout != null && cfg.testButtons != null && !cfg.testButtons.isEmpty()) {
            Map<BlockPos, String> b = new java.util.LinkedHashMap<>();
            for (var e : cfg.testButtons.entrySet()) {
                try { b.put(StationMap.parse(e.getKey()), e.getValue()); } catch (RuntimeException ignored) {}
            }
            layout = new ArenaBuilder.Layout(layout.seats(), b, layout.min(), layout.max(), layout.redGate(), layout.blueGate());
        }
    }

    /** Finds the streamer's test buttons from their signs (and moves old station signs onto blank ones). */
    public String calibrateBarrels() {
        if (cfg.center == null) return "no arena yet";
        return GiftBarrels.calibrate(level(), base());
    }

    public String calibrateButtons() {
        if (cfg.center == null) return "Build the arena first";
        List<String> report = new ArrayList<>();
        Map<String, String> m = StationMap.calibrate(level(), base(), report);
        for (String r : report) ClayArena.LOGGER.info("Clay Arena buttons: {}", r);
        if (m.isEmpty()) return "No test buttons found (a sign naming the action, with a button right above or below it)";
        cfg.testButtons = m;
        if (m.containsValue("stadium")) cfg.stadiumButtonPlaced = true;
        if (m.containsValue("impact")) cfg.impactButtonPlaced = true;
        for (String id : Station.MODES) if (m.containsValue(id) && !cfg.modeButtonsPlaced.contains(id)) cfg.modeButtonsPlaced.add(id);
        cfg.stationVersion = Math.max(cfg.stationVersion, Station.VERSION); // never rebuild the old station
        ConfigIO.save(cfg);
        relayout();
        ClayArena.LOGGER.info("Clay Arena: {} test buttons {}", m.size(), m);
        return m.size() + " test buttons found";
    }

    public ArenaBuilder.Layout layout() { return layout; }

    public ServerLevel level() {
        ResourceLocation id = ResourceLocation.tryParse(cfg.dimension);
        ServerLevel l = id == null ? null : server.getLevel(ResourceKey.create(Registries.DIMENSION, id));
        return l != null ? l : server.overworld();
    }

    /** The old arena's middle: the gift barrels, the first control room and its buttons are around it, whichever arena is in use. */
    BlockPos base() { return new BlockPos(cfg.center[0], cfg.center[1], cfg.center[2]); }

    /** The middle of the versus arena in use. */
    BlockPos ringPos() { return new BlockPos(cfg.ring()[0], cfg.ring()[1], cfg.ring()[2]); }

    /** The ground has hills and can be dug up here. */
    boolean hills() { return big() || cfg.ringNew(); }

    /** Tears a hole into the field in use; the old arena's floor is left alone. */
    List<BlockPos> dig(Vec3 at, double radius, int deep, List<net.minecraft.world.level.block.state.BlockState> states) {
        return ex.on() ? ex.dig(at, radius, deep, states) : rvb.on() ? rvb.dig(at, radius, deep, states) : versus.dig(at, radius, deep, states);
    }

    void gatesShut() { if (venue != null) venue.setOpen(level(), false); }

    /** The middle of the floor people fight on now: the arena's, or the Red vs Blue field's. */
    public Vec3 center() { return ex.on() ? ex.center() : rvb.on() ? rvb.center() : home(); }

    /** Its radius. */
    public double radius() { return ex.on() ? ExtractionArena.FIELD : rvb.on() ? RvbArena.FIELD : cfg.ringRadius(); }

    /** The gladiator arena, whatever is being played. */
    Vec3 home() {
        return cfg.center == null ? null : new Vec3(cfg.ring()[0] + 0.5, cfg.ring()[1], cfg.ring()[2] + 0.5);
    }

    public long secondsLeft() {
        if (ex.on()) return 0; // it never ends by itself
        if (rvb.on()) return rvb.secondsLeft();
        long el = (System.currentTimeMillis() - phaseStart) / 1000;
        return switch (phase) {
            case INTRO -> Math.max(0, cfg.introSeconds - el);
            case FIGHT -> ffaTimed() ? Math.max(0, (ffaEndsAt - System.currentTimeMillis() + 999) / 1000) : waves() ? Math.max(0, (kingGateAt - System.currentTimeMillis() + 999) / 1000) : Math.max(0, cfg.matchSeconds - el);
            case RESULTS -> Math.max(0, resultsLength() - el);
            default -> breakLeft();
        };
    }

    private long phaseMs() { return System.currentTimeMillis() - phaseStart; }

    /** When the last fight was decided (0: no break running). */
    private long breakStart;

    private int resultsLength() { return Math.max(cfg.resultsSeconds, cfg.winnerScreenSeconds); }

    // ---- an intermission: longer than the break between two fights, set by the crew

    static final String PAUSE = "INTERMISSION";
    /** Before these fights of the card (by their id), how many seconds; the one asked for as soon as the floor is empty; the end of the one that is on (ms). 0 = none. */
    private final Map<Long, Integer> pauses = new java.util.HashMap<>();
    private int pauseWanted;
    private long pauseEnds;

    /** Seconds before that fight, 0 = none. */
    int pauseBefore(long fight) { return pauses.getOrDefault(fight, 0); }

    void pauseBefore(long fight, int seconds) {
        if (seconds <= 0) pauses.remove(fight);
        else pauses.put(fight, seconds);
    }

    int pauseWanted() { return pauseWanted; }

    /** As soon as no fight is on; 0 = not after all. */
    void wantPause(int seconds) { pauseWanted = Math.max(0, seconds); }

    long pauseLeft() { return pauseEnds == 0 || big() ? 0 : Math.max(0, (pauseEnds - System.currentTimeMillis() + 999) / 1000); }

    /** More or less of the one that is on. */
    void movePause(int seconds) { pauseEnds = Math.max(System.currentTimeMillis(), pauseEnds + seconds * 1000L); }

    /** Between two fights only: starts the one that is due, and is done with the one that is over. */
    private void tickPause() {
        if (pauseEnds != 0) {
            if (pauseLeft() > 0) return;
            pauseEnds = 0;
            feed.add("The intermission is over: here comes the next fight!", Feed.GOLD);
        }
        int s = pauseWanted;
        pauseWanted = 0;
        if (cardAt < card.size()) {
            Integer before = pauses.remove(card.get(cardAt).id);
            if (before != null) s = Math.max(s, before);
        }
        if (s <= 0) return;
        pauses.keySet().removeIf(id -> card.stream().noneMatch(b -> b.id == id));
        pauseEnds = System.currentTimeMillis() + s * 1000L;
        feed.add("INTERMISSION: the next fight is in " + (s % 60 == 0 ? s / 60 + (s == 60 ? " minute" : " minutes") : s + " seconds") + ". Likes and gifts still count!", Feed.GOLD);
        ClayArena.LOGGER.info("Clay Arena: an intermission of {} s", s);
    }

    /** Seconds until the next fighters may walk out. */
    public long breakLeft() { return Math.max(pauseLeft(), shortBreak()); }

    private long shortBreak() {
        return breakStart == 0 ? 0 : Math.max(0, (breakStart + cfg.intermissionSeconds * 1000L - System.currentTimeMillis() + 999) / 1000);
    }

    /** The fighters are walking in, before the countdown. */
    boolean walkingIn() { return phase == Phase.INTRO && entering; }

    /** Where a side (0 red, 1 blue) walks onto the floor, just past its gate; null without gates. */
    Vec3 gate(int side) { return venue == null ? null : venue.entry[side]; }

    /** Points along a side's way in, from behind its gate onto the floor, at the height of a soldier's head. */
    List<Vec3> wayIn(int side) {
        List<Vec3> out = new ArrayList<>();
        Vec3 e = venue.entry[side], pad = venue.pads[side], bars = Vec3.ZERO;
        int n = venue.gates[side].size();
        for (BlockPos b : venue.gates[side]) bars = bars.add(b.getX() + 0.5, 0, b.getZ() + 0.5);
        Vec3 g = n == 0 ? e : new Vec3(bars.x / n, e.y, bars.z / n);
        if (pad != null) out.add(pad.lerp(g, 0.6));
        for (double t : new double[]{0, 0.5, 1}) out.add(g.lerp(e, t));
        out.replaceAll(p -> p.add(0, 0.5, 0));
        return out;
    }

    /** A side's name for its half of the split screen; empty when there are no sides. */
    String sideName(int side) { return rvb.on() ? Rvb.TEAM[side] : ffa != null ? "" : teamName(side); }

    /** The winners for the TVs: their side and name, empty outside the winner screen. */
    private String winnerLine() { return ex.on() ? ex.waitLine() : rvb.on() ? rvb.waitLine() : phase == Phase.RESULTS && winner >= 0 ? winner + teamName(winner) : ""; }

    /** The game mode of the match that is up next, empty while nobody is called down. */
    public String nextMode() {
        if (ex.on()) return Extraction.NAME;
        if (rvb.on()) return "RED VS BLUE";
        if (phase == Phase.IDLE && pauseLeft() > 0) return PAUSE;
        if (next[0] == null || next[1] == null) return "";
        if (nextKing) return "KING OF THE CASTLE";
        if (nextFfa != null) return modeName(nextFfa);
        if (nextAllVsOne) return "EVERYONE VS 1";
        return (nextCrew.get(0).size() + 1) + "v" + (nextCrew.get(1).size() + 1);
    }

    private void setPhase(Phase p) {
        phase = p;
        if (duel != null) duel.live(p == Phase.FIGHT);
        phaseStart = System.currentTimeMillis();
    }

    // =====================================================================================================
    // events from TikTok (or the test station / commands)

    public void handle(ViewerEvent e) {
        eventsHandled++;
        String type = e.type() == null ? "" : e.type().toLowerCase(Locale.ROOT);
        if (type.equals("leave")) {
            Viewers.Viewer lv = viewers.get(e.userId());
            if (lv != null) leave(lv);
            return;
        }
        if (type.equals("viewers")) { // the bridge's live viewer count (TikTok room info), not a viewer
            liveViewers(e.count(), e.text());
            return;
        }
        if (bans.stops(e)) return; // kicked or banned with a hammer (after a linked account was turned into its TikTok soldier)
        Viewers.Viewer v = viewers.join(e.userId(), e.nickname(), Soldiers.materials(cfg));
        remember(v, e);
        v.lastSeen = System.currentTimeMillis();
        if (v.away && v.lastSeen - v.leftAt > (long) (cfg.placeKeptMinutes * 60_000)) v.waitFrom = -1; // gone for too long: the wait starts over
        v.away = false;
        if (v.weapon.isEmpty()) v.weapon = Gear.stack(cfg.weapon);
        seat(v);
        if (rvb.on()) rvb.active(v);
        mvp.event(v, type, e.count());
        switch (type) {
            case "like" -> {
                int taps = Math.max(0, e.count()); // no cap on likes
                v.addLikes(finished, taps);
                party.counted(e, taps);
                double before = v.strength;
                v.strength = capped(v.strength + taps * cfg.strengthPerTap * Math.max(1, Gear.on(v).tapBoost));
                v.building(taps, server.getTickCount());
                if (duel != null) duel.powerNow(fighting(v));
                if (fighting(v) >= 0 && before < 20 && v.strength >= 20) feed.add(v.name + " is charging a big hit!", side(v));
            }
            case "gift" -> {
                gift(v, e);
                mood.gift(v.mood, cfg, System.currentTimeMillis());
                crowd().heard(v);
                stadium.gift(v, (int) Math.min(1_000_000L, (long) Math.max(1, e.count()) * Math.max(1, e.diamonds())));
            }
            case "chat" -> {
                if (cfg.otherChatLikes > 0 && !v.elsewhere().isEmpty() && v.lastSeen - v.chatPowerAt >= (long) (cfg.otherChatSeconds * 1000)) {
                    v.chatPowerAt = v.lastSeen;
                    v.strength = capped(v.strength + cfg.otherChatLikes * cfg.strengthPerTap * Math.max(1, Gear.on(v).tapBoost));
                    v.building(cfg.otherChatLikes, server.getTickCount());
                    if (duel != null) duel.powerNow(fighting(v));
                }
                v.addChat(finished);
                v.chatsTotal++;
                if (ClayArena.viewerStore().codeLike(e.text())) { // a Discord link code, also a mistyped one: never shown on stream
                    ClayArena.LOGGER.info("Clay Arena: {} typed a link code, not shown", v.name);
                    break;
                }
                if (CamFocus.chat(this, v, e)) break; // "!cam focus @name" from a moderator or the streamer
                Boolean out = SitOut.asked(e.text(), big() || fighting(v) >= 0);
                if (out == null && v.sitOut && bang(e.text(), cfg.holdEndWords)) out = false; // "!fight" from somebody who sits out: back in, like "!join"
                if (SitOut.afk(e.text())) {
                    said(v, e.text());
                    afk(v);
                    break;
                }
                if (out != null) {
                    said(v, e.text());
                    if (!out) {
                        joinIn(v);
                        flags.chat(v, e.text()); // "!join quarry"
                    }
                    else if (!ex.on() || !ex.wantOut(v)) sitOut(v, true); // on a run it means: out through the gate, with everything
                    break;
                }
                noteCallout(v, e.text());
                said(v, e.text());
                Emotes.Heard heard = emotes.chat(v, e);
                if (heard != Emotes.Heard.CHAT) { // nothing but emotes that stand for commands: it went through, they fall; refused, they float up like any chat
                    if (heard != Emotes.Heard.QUEUED) bubble(v, e.text(), heard == Emotes.Heard.DONE, true); // a fighter's combo: each move falls or floats up as it comes (Emotes.tick)
                    ClayArena.LOGGER.info("Clay Arena emotes: {} {}", v.name, heard == Emotes.Heard.DONE ? "went through, falls" : heard == Emotes.Heard.QUEUED ? "move by move" : "refused, floats up");
                    stadium.chat(v);
                    break;
                }
                boolean sent = flags.chat(v, e.text()); // a flag's name: its soldier goes there, whatever its resolve
                if (!flags.only()) bubble(v, e.text());
                stadium.chat(v);
                if (sent) break;
                if (emotes.line(v, e.text())) break; // "!attack left right dodge back block": one after another
                // a fighter's typed fight or dance move joins its queue of next moves: resolve decides, its emote falls when it happens
                if ((moveOf(e.text()) != null || Emotes.show(e.text()) || cfg.jumpCombat && isJump(e.text()) || isGrab(e.text())) && emotes.typed(v, e.text(), emotes.emoteFor(e.text()))) break;
                obey(v, e.text());
            }
            case "share" -> v.addShare();
            default -> { } // join, follow: being here is enough
        }
    }

    private static final java.util.regex.Pattern JUMP = java.util.regex.Pattern.compile("(?<![^\\s])[!.]\\s?(jump|jumps|jumpp|jummp|jum|jmp|jupm|jumo|junp|hop)(?![a-z])");

    private static final java.util.regex.Pattern GRAB = java.util.regex.Pattern.compile("(?<![^\\s])[!.]\\s?(grab|graball|grabs|grabb|grav|gran|grb|garb|grap|grabe|loot|pickup|pick up)(?![a-z])");

    /** "!grab", ".grab" and near misses: run for the items on the ground. */
    boolean isGrab(String text) {
        return text != null && (Rvb.order(text) == Rvb.Order.GRAB || GRAB.matcher(text.toLowerCase(java.util.Locale.ROOT)).find());
    }

    /** Which of the commands without a fight stance this is, for its emote: jump, grab, hold, fight, or null. */
    String kindOf(String text) {
        if (text == null) return null;
        if (isJump(text)) return "jump";
        if (isGrab(text)) return "grab";
        if (bang(text, cfg.holdWords)) return "hold";
        if (bang(text, cfg.holdEndWords)) return "fight";
        return null;
    }

    /** "!jump", ".jump" and near misses. */
    boolean isJump(String text) {
        return text != null && (Rvb.order(text) == Rvb.Order.JUMP || JUMP.matcher(text.toLowerCase(java.util.Locale.ROOT)).find());
    }

    /** The moves of a chat with a fight order in it, each as a command of its own. */
    List<String> moves(String text) {
        return MoveCall.moves(text, cfg, c -> Emotes.show(c) || cfg.jumpCombat && isJump(c) || isGrab(c));
    }

    /** The fight move this command asks for, or null. */
    Duel.Stance moveOf(String text) {
        MoveCall.Call c = MoveCall.parse(text, cfg);
        return c == null ? null : c.stance();
    }

    /** Can an emote stand for this command? Not for those that give things away or change where somebody belongs. */
    boolean playable(String text) {
        if (text == null || giveOrder(text) != null || Boolean.TRUE.equals(SitOut.asked(text, true)) || SitOut.afk(text) || Rvb.switching(text)) return false;
        if (SitOut.asked(text, true) != null || Extraction.leaving(text)) return true; // "!join" and "!extract"
        return moveOf(text) != null || bang(text, cfg.holdWords) || bang(text, cfg.holdEndWords) || Rvb.word(text) != null || StandMove.asked(text);
    }

    /** "!give" and the like. */
    boolean gives(String text) { return GiveWords.order(text, cfg.giveCommands, cfg.giveAllWords, cfg.giveArenaWords) != null; }

    /** Out, the back row, another team, giving away: an emote for one of these has to stand alone (Emotes.personal). */
    boolean personal(String text) {
        return text != null && (gives(text) || Boolean.TRUE.equals(SitOut.asked(text, true)) || SitOut.afk(text) || Rvb.switching(text));
    }

    /** These, "!join" and "!extract": as an emote only with nothing else in the message. */
    boolean alone(String text) { return personal(text) || text != null && (Boolean.FALSE.equals(SitOut.asked(text, true)) || Extraction.leaving(text)); }

    /** Such a command by emote, done as if it was typed. False: nothing came of it. */
    boolean personalOrder(Viewers.Viewer v, String text) {
        if (SitOut.afk(text)) {
            afk(v);
            return true;
        }
        if (Boolean.TRUE.equals(SitOut.asked(text, true))) {
            if (v.sitOut) return false;
            if (!ex.on() || !ex.wantOut(v)) sitOut(v, true); // on a run: out through the gate, with everything
            return true;
        }
        boolean no = gives(text) && ex.on();
        obey(v, text);
        return !no;
    }

    /** Does what a chat command says, typed or by emote. */
    void obey(Viewers.Viewer v, String text) {
        if (isGrab(text) && Rvb.order(text) != Rvb.Order.GRAB) text = "!grab"; // ".grab" and near misses
        if (Boolean.FALSE.equals(SitOut.asked(text, true)) || v.sitOut && bang(text, cfg.holdEndWords)) { // by emote; typed ones never get here ("!fight" from somebody who sits out: back in)
            if (joinIn(v)) standOrders++;
            return;
        }
        if (Extraction.leaving(text)) {
            if (ex.on()) ex.chat(v, text);
            return;
        }
        Bread.chat(this, v, text);
        String order = giveOrder(text);
        if (cfg.jumpCombat && isJump(text)) { // "!jump" / ".jump" in a fight: a hop, and an attack soon after is a jump attack
            int i = fighting(v);
            if (i >= 0) {
                duel.jump(i, level().getServer().getTickCount());
                return;
            }
        }
        MoveCall.Call stanceCall = MoveCall.parse(text, cfg); // "!block", ".attack heavy left", "!dodge back"
        boolean watching = fighting(v) < 0;
        if (watching && (stanceCall != null || !bang(text, cfg.holdWords) && bang(text, cfg.holdEndWords))) { // from the stands: shadow boxing
            if (ex.on()) ex.box(v, stanceCall);
            else if (rvb.on()) rvb.box(v, stanceCall);
            else stands.box(v, stanceCall);
        } else if (watching && StandMove.asked(text)) {
            if (rvb.on()) rvb.roam(v);
            else if (!ex.on()) roam(v); // no walks in that arena yet: other stairs
        } else if (stanceCall != null) stance(v, stanceCall); // no wait between these (spamming is the point)
        else if (bang(text, cfg.holdWords)) hold(v, true);
        else if (bang(text, cfg.holdEndWords)) hold(v, false);
        else if (order != null && ex.on()) feed.quiet(v.name + ": !give doesn't work in Extraction", Feed.NEUTRAL); // nobody loses their own things in here
        else if (order != null) give(v, order);
        else if (ex.on() && !Rvb.switching(text)) ex.chat(v, text);
        else if (rvb.on() || Rvb.switching(text)) rvb.chat(v, text);
        else if (ring.chat(v, text, duel)) { } // fighting in the smaller arena
        else stands.chat(v, text); // everybody else there
    }

    /** "!join": back in for whoever sits out; in Extraction also down from the stands and through a gate. False: nothing to do. */
    private boolean joinIn(Viewers.Viewer v) {
        boolean out = v.sitOut;
        if (out || !ex.on()) sitOut(v, false);
        return ex.on() && ex.wantIn(v) || out;
    }

    /** One of these words as a "!" command anywhere in a chat ("!hold", "! hold", "ok !meditate now"; not "!holding"). */
    static boolean bang(String text, List<String> words) {
        if (text == null || words == null) return false;
        String s = text.toLowerCase(java.util.Locale.ROOT);
        for (String w : words) {
            if (w == null || w.isBlank()) continue;
            if (java.util.regex.Pattern.compile("(?<![^\\s])!\\s?" + java.util.regex.Pattern.quote(w.toLowerCase(java.util.Locale.ROOT)) + "(?![a-z])").matcher(s).find()) return true;
        }
        return false;
    }

    /** "!block" / "!dodge" / "!attack" for the viewer's soldier, if it is fighting now. */
    public String stance(Viewers.Viewer v, Duel.Stance s) {
        return s == null ? "No call" : stance(v, new MoveCall.Call(s, null, null, null));
    }

    /** The same with a side, dodge way or weight: ".attack heavy left", "!block top", "!dodge back". */
    public String stance(Viewers.Viewer v, MoveCall.Call c) {
        if (duel == null) return "No fight";
        if (c == null) return "No call";
        for (int i = 0; i < duel.f.length; i++) {
            if (duel.f[i].viewer != v || duel.f[i].down) continue;
            boolean ok = duel.stance(i, c, level().getServer().getTickCount());
            ClayArena.LOGGER.info("Clay Arena: {} calls {}: {}", v.name, c.describe(), ok ? "yes" : "worn out");
            return ok ? v.name + " " + c.describe() : v.name + " needs a breather";
        }
        return v.name + " isn't fighting";
    }

    /** "!hold" / "!meditate" / "!focus" (on) or "!fight" (off) for the viewer's soldier, if it is fighting now. */
    public String hold(Viewers.Viewer v, boolean on) {
        if (duel == null) return "No fight";
        for (int i = 0; i < duel.f.length; i++) {
            if (duel.f[i].viewer != v) continue;
            boolean ok = duel.hold(i, level().getServer().getTickCount(), on);
            if (ok) { String pic = emotes.emoteFor(on ? "!hold" : "!fight"); if (pic != null) bubble(v, pic, true, true); } // its emote falls as it does it
            ClayArena.LOGGER.info("Clay Arena: {} {}: {}", v.name, on ? "holds to tap up power" : "stops holding", ok ? "yes" : "not now");
            return ok ? v.name + (on ? " holds" : " fights again") : v.name + " can't do that right now";
        }
        return v.name + " isn't fighting";
    }

    private int storeVersion;

    /** Fills in what is saved about this viewer, and takes their Discord link code if this chat is one. */
    private void remember(Viewers.Viewer v, ViewerEvent e) {
        String key = e.saveKey();
        if (key == null) return;
        ViewerStore store = ClayArena.viewerStore();
        if (!key.equals(v.saveKey)) {
            for (Viewers.Viewer o : viewers.all()) if (key.equals(o.saveKey)) { // the same person under their old @name
                saveGoods(o);
                o.saveKey = null;
            }
            if (v.saveKey != null) saveGoods(v); // somebody else had this @name before
            v.saveKey = key;
            com.google.gson.JsonObject had = store.gear(key);
            if (had != null && carries(v)) store.keep(key, had); // they have things already: the saved ones are not thrown away
            else if (had != null) {
                try {
                    Goods.restore(v, had, level().registryAccess());
                    ClayArena.LOGGER.info("Clay Arena: {} is back with what they had: {}", v.name, had.keySet());
                    bringHome(v, "the game was closed in the middle of a run"); // nobody loses anything by that
                } catch (RuntimeException ex) {
                    ClayArena.LOGGER.warn("Clay Arena: could not give {} their saved gear back, it stays in the file", v.name, ex);
                    store.keep(key, had);
                }
            }
            look(v);
        }
        store.seen(key, v.handle(), v.name);
        if ("chat".equalsIgnoreCase(e.type()) && store.link(key, v.handle(), v.name, e.text())) {
            look(v);
            feed.add(v.name + " linked their soldier to Discord", Feed.GOLD);
        }
    }

    /** A colour was changed in Discord: it shows at once. */
    private void refreshSaved() {
        ViewerStore store = ClayArena.viewerStore();
        int now = store.version();
        if (now == storeVersion) return;
        storeVersion = now;
        for (Viewers.Viewer v : viewers.all()) if (v.saveKey != null) look(v);
    }

    /** What this viewer chose, also on the soldier they have right now. */
    private void look(Viewers.Viewer v) {
        if (!ClayArena.viewerStore().fill(v)) return;
        Mob m = soldierOf(v);
        if (m == null || !m.isAlive()) return;
        Soldiers.setMaterial(m, rvb.on() ? rvb.block(v) : v.material);
        if (m.getTags().contains(Soldiers.AUDIENCE_TAG)) m.setCustomName(Look.name(v, v.name, ChatFormatting.WHITE, false));
        else if (duel != null) duel.refreshLabels();
    }

    private void gift(Viewers.Viewer v, ViewerEvent e) {
        int count = Math.max(1, e.count());
        int each = e.diamonds() > 0 ? e.diamonds() : cfg.unknownGiftDiamonds;
        GuardNet.tvGift(v.name, e.giftName(), e.count(), e.image(), isRose(e.giftName() == null ? "" : e.giftName()) ? 1 : each); // the arena TVs show the gift and who sent it
        // a sparkle on the sender's soldier so you can see at a glance who sent it (longer for pricier gifts)
        long tNow = server.getTickCount();
        v.giftGlowCoins = Math.max(tNow < v.giftGlowUntil ? v.giftGlowCoins : 0, (int) Math.min(1_000_000_000L, (long) each * count));
        v.giftGlowUntil = Math.max(v.giftGlowUntil, tNow + 60 + Math.min(200, (long) (20 * Math.log10(1 + each * (double) count) * 2)));
        v.diamonds += (long) each * count;
        v.addCoins(finished, (long) each * count);
        mvp.coins(v, (long) each * count);
        String gift = e.giftName() == null ? "a gift" : e.giftName();
        int side = fighting(v);
        // every gift on its own line, to count them against the bridge log ([gift] lines)
        ClayArena.LOGGER.info("Clay Arena gift: {} {} x{} ({} coins each){}", v.id, gift, count, each, side >= 0 ? " while fighting" : "");
        // the gift's barrel decides the items; a filled barrel replaces the tier's gear, effects still apply
        boolean fromBarrel = false;
        try {
            List<ItemStack> items = GiftBarrels.redeem(level(), e.giftName(), e.diamonds() > 0 ? e.diamonds() : -1, count, v.id.startsWith("test:"));
            if (!items.isEmpty()) {
                fromBarrel = true;
                giveItems(v, items, gift, count);
            }
        } catch (RuntimeException ex) {
            ClayArena.LOGGER.warn("Clay Arena: gift barrel for {} failed: {}", gift, ex.toString());
        }
        boolean galaxy = isGalaxy(gift);
        if (galaxy) {
            galaxy(v, side, count, gift);
            side = fighting(v); // they may just have taken the losing fighter's place
            fromBarrel = true;  // its gear is the netherite weapon and armor given above
        }
        if (big() && GiftTable.game().has(gift, "universe")) {
            if (ex.on()) ex.biome(v, count);
            else rvb.biome(v, count);
            side = fighting(v); // it may just have landed in the fight
        } else if (!big() && GiftTable.game().has(gift, "universe")) versus.biome(v, count);
        // every gift, roses and filled barrels too: the first coin of this soldier's life counts most
        double coins = Math.max(1, each) * (double) count;
        boost(v, v.firstBoost ? coins * cfg.boostPerCoin : cfg.boostFirstCoin + (coins - 1) * cfg.boostPerCoin);
        v.firstBoost = true;
        if (GiftTable.game().has(gift, "book")) giftBook(v, Math.max(1, Math.round(each / (float) Math.max(1, cfg.bookCoinsPerLevel))) * Math.min(count, 100));
        int god = this.god.gift(v, gift, (long) each * count, tNow);
        if (god > 0) { // a God Wand spell on top of what the gift does anyway
            ArenaConfig.Tier spell = GodWand.tier(god);
            if (side >= 0 && duel != null) apply(side, spell, 1, gift, true);
            else {
                v.bankedTiers.add(spell);
                feed.add(v.name + " saves " + spell.name + (ex.on() ? " for their next run!" : rvb.on() ? " for their next wave!" : " for their fight!"), Feed.GOLD);
            }
        }
        if (isRose(gift)) {
            double hp = cfg.healthPerRose * Math.max(1, each) * count;
            if (cfg.healMaxPerGift > 0) hp = Math.min(cfg.healMaxPerGift, hp);
            v.roseHealth += hp;
            if (side >= 0 && duel != null) {
                Duel.Fighter f = duel.f[side];
                double overflow = Math.max(0, f.health + hp - f.maxHealth);
                f.maxHealth += overflow;
                duel.heal(side, hp);
                healed.merge(f, hp, Double::sum);
                feed.add(v.name + " sends " + count + "x " + gift + " and heals up!", side(v));
            } else {
                v.bankedHealth += hp;
                feed.add(v.name + " sends " + count + "x " + gift + ": extra health saved for their fight", Feed.GOLD);
            }
            return;
        }
        if (!fromBarrel && each < 5 && cfg.smallGiftArmorCoins > 0) { // small gifts add up to armor too
            v.smallCoins += (long) each * count;
            int pieces = (int) Math.min(20, v.smallCoins / cfg.smallGiftArmorCoins);
            v.smallCoins %= cfg.smallGiftArmorCoins;
            int got = 0;
            for (int i = 0; i < pieces; i++) if (Gear.armorPiece(v, 1, armorUpTo(each), random)) got++;
            if (got > 0) {
                refreshGear(v);
                feed.add(v.name + " earns " + (got == 1 ? "an armor piece" : got + " armor upgrades") + "!", side(v));
            }
        }
        if (!fromBarrel || galaxy) magic.gift(v, gift, each, count);
        ArenaConfig.GiftPower pw = cfg.powerFor(gift);
        if (pw != null) attackGift(v, side, new ArenaConfig.Tier(0, pw.name, "hits with " + pw.name + "!",
                new ArenaConfig.Effect(pw.kind, pw.damage * Math.max(1, count / (double) Math.max(1, cfg.maxRepeatsPerGift)), pw.seconds)), Math.max(1, Math.min(count, cfg.maxRepeatsPerGift)), gift);
        ArenaConfig.Tier tier = cfg.tierFor(each);
        if (tier == null) return;
        int repeats = Math.max(1, Math.min(count, tier.minDiamonds >= 200 ? 3 : cfg.maxRepeatsPerGift));
        if (count > repeats) tier = grown(tier, count / (double) repeats);
        if (side >= 0 && duel != null) {
            apply(side, tier, repeats, gift, fromBarrel);
        } else {
            if (!fromBarrel && applyGear(v, tier, repeats)) feed.add(v.name + " gears up in the stands!", Feed.GOLD);
            ArenaConfig.Tier keep = tier;
            if (canStrike() && hasDamage(tier)) { // the damage lands now, the rest waits for their fight
                attackGift(v, side, only(tier, true), repeats, gift);
                keep = only(tier, false);
            }
            for (int i = 0; i < repeats; i++) saveTier(v, keep);
            feed.add(v.name + " sends " + gift + " (" + tier.name + ") - saved for their " + (ex.on() ? "next run!" : rvb.on() ? "next wave!" : "fight, and they move up in the pool!"), Feed.GOLD);
            if (tier.minDiamonds >= 1000) spectacle(v.name + " sent " + gift + "!", tier.name + " is waiting for their fight", 10);
        }
    }

    /** Adds to a viewer's power per tap: every boost stacks, without a cap. */
    private void boost(Viewers.Viewer v, double add) {
        double was = Math.max(1, v.tapBoost), now = Math.max(was, Num.ok(was + add, was));
        if (cfg.boostMost > 0) now = Math.max(was, Math.min(cfg.boostMost, now));
        if (now - was < 1e-6) return;
        v.tapBoost = now;
        long tick = server.getTickCount();
        if (tick - v.boostSaid < 40) return; // picking up a pile: the name tag keeps counting
        v.boostSaid = tick;
        feed.add(v.name + " POWERS UP: every tap now gives x" + times(now) + "!", Feed.GOLD);
        ClayArena.LOGGER.info("Clay Arena: {} has a x{} power boost per tap", v.name, times(now));
    }

    /** 1.01, 2.5, 52, 1000: two decimals below 100, none above. */
    static String times(double x) {
        if (!(x < 100)) return Num.big(Math.floor(Num.ok(x, 1))); // 1,234, 12.3K, 4.56M ...
        double r = x >= 100 ? Math.floor(x) : Math.round(x * 100) / 100.0;
        return r == Math.rint(r) ? String.valueOf((long) r) : String.valueOf(r);
    }

    private double capped(double s) { return Num.ok(cfg.strengthCap > 0 ? Math.min(cfg.strengthCap, s) : s, 0); }

    private boolean isGalaxy(String gift) {
        return GiftTable.game().has(gift, "galaxy");
    }

    /**
     * A Galaxy: the floor turns to stained glass for 2 minutes, every Galaxy changes its colour (a combo
     * cycles once a second), and the gifter's soldier gets the Galaxy aura with Strength III + Speed III until it dies.
     */
    private void galaxy(Viewers.Viewer v, int side, int count, String gift) {
        Mob giver = big() || !cfg.ringNew() ? null : soldierOf(v);
        if (!big()) if (cfg.ringNew()) versus.glass(giver == null ? center() : giver.position(), count); else galaxyFloor.add(count);
        boolean first = !v.galaxyAura;
        v.galaxyAura = true;
        // stupid on purpose: a random enchanted netherite weapon, armor, a shield, full health, and if they
        // aren't fighting they teleport in and take the losing fighter's place
        for (int i = 0; i < 4; i++) Gear.armorPiece(v, 2, cfg.armorLadder, random);
        Gear.shield(v, cfg.armorLadder, random);
        Gear.hold(v, Gear.galaxyWeapon(level().registryAccess(), random));
        if (side < 0 && !v.sitOut && duel != null && duel.winner < 0) {
            if (ex.on()) side = ex.enterNow(v);
            else if (rvb.on()) side = rvb.enterNow(v);
            else if (phase == Phase.FIGHT) side = galaxySwap(v);
            else if (phase == Phase.INTRO && galaxiesAtBell.add(v)) {
                feed.add(v.name + "'s GALAXY is ready: they teleport in when the gates close!", Feed.GOLD);
                ClayArena.LOGGER.info("Clay Arena: Galaxy of {} waits for the gates to close", v.name);
            }
        }
        refreshGear(v);
        if (side >= 0 && duel != null) galaxyArrived(v, side);
        if (ex.on()) ex.galaxy(v, count);
        else if (rvb.on()) rvb.galaxy(v, count);
        ClayArena.LOGGER.info("Clay Arena: Galaxy from {}: {} {}, {}", v.name, v.weapon.getHoverName().getString(),
                v.weapon.getEnchantments().entrySet().stream().map(e -> e.getKey().getRegisteredName() + " " + e.getIntValue()).toList(),
                side >= 0 ? "fighting at full health" : "waiting for their fight");
        if (first) feed.add(v.name + " sent a " + gift + "! The GALAXY AURA is theirs: Strength III + Speed III"
                + (side >= 0 ? "" : " for their next fight"), side >= 0 && duel != null ? feedColor(duel.f[side].team) : Feed.GOLD);
    }

    /** A Galaxy sender is on the floor: full health, the new gear and the aura. */
    private void galaxyArrived(Viewers.Viewer v, int side) {
        refreshGear(v);
        Duel.Fighter x = duel.f[side];
        x.maxHealth = Math.max(x.maxHealth, cfg.fighterMaxHealth);
        duel.heal(side, x.maxHealth);
        if (!x.galaxy) duel.galaxy(side);
    }

    /** The sender's soldier teleports onto the floor in place of the fighter with the least health left. Returns its side, or -1. */
    private int galaxySwap(Viewers.Viewer v) {
        if (kingIn.containsKey(v)) return -1; // walking in through the gate right now
        int lose = -1, own = -1; // knocked out earlier in this team match: back in on their own side
        for (Duel.Fighter x : duel.f) if (x.viewer == v) own = x.team;
        for (int i = 0; i < duel.f.length; i++) {
            Duel.Fighter x = duel.f[i];
            if (x.down || (ffa == null && own >= 0 && x.team != own)) continue;
            if (king && x.team == 0) continue; // nobody takes the king's place: the king has to be beaten
            if (lose < 0 || share(x) < share(duel.f[lose]) - 1e-9) lose = i;
        }
        if (lose < 0) return -1;
        Duel.Fighter old = duel.f[lose];
        Viewers.Viewer out = old.viewer;
        ServerLevel level = level();
        Vec3 at = entering && lose < inPlace.length && !inPlace[lose] ? entrySpot(lose) : old.mob.position();
        Mob mob;
        try {
            mob = Soldiers.spawn(level, at, old.mob.getYRot(), v.material, cfg, v.name, old.color, v);
        } catch (RuntimeException ex) {
            ClayArena.LOGGER.warn("Clay Arena: Galaxy could not bring {} in: {}", v.name, ex.toString());
            return -1;
        }
        mob.setCanPickUpLoot(false);
        Crowd.fighter(mob);
        // the sender's other soldier (seat, walking out, or on its way to the next match) is gone; whoever they push out
        // of this fight takes their spot in the next one
        unseat(v);
        Mob walking = outgoingBy.remove(v.id);
        if (walking != null) {
            outgoing.remove(walking.getUUID());
            dropWalker(walking);
        }
        for (int i = 0; i < 2; i++) {
            if (next[i] == v) {
                dropWalker(nextMob[i]);
                dropWalker(nextWalker[i]);
                nextMob[i] = nextWalker[i] = null; // tickPrep brings the new one to the wool
                next[i] = out;
            }
            int k = nextCrew.get(i).indexOf(v);
            if (k >= 0) {
                dropWalker(crewMob.remove(v.id));
                dropWalker(crewWalker.remove(v.id));
                nextCrew.get(i).set(k, out);
            }
        }
        for (int i = 0; i < 20; i++) level.sendParticles(ParticleTypes.REVERSE_PORTAL, at.x, at.y + 0.1 * i, at.z, 6, 0.25, 0.05, 0.25, 0.05);
        level.playSound(null, BlockPos.containing(at), SoundEvents.ENDERMAN_TELEPORT, SoundSource.PLAYERS, 1.2f, 0.7f);
        for (int i = 0; i < 4; i++) {
            Vec3 p = at.add(random.nextGaussian() * 1.2, 0, random.nextGaussian() * 1.2);
            later.add(() -> lightning(level, p));
        }
        out.carriedHealth = Math.max(old.health, cfg.fighterMaxHealth);
        GuardNet.health(old.mob, -1, -1, 0);
        dropWalker(old.mob);
        duel.replace(lose, mob, v, Math.max(startHealth(v), cfg.fighterMaxHealth), server.getTickCount());
        v.bankedHealth = 0;
        v.fights++;
        if (lose < 2) fighters[lose] = v;
        boolean onFloor = !entering;
        if (lose < inPlace.length) inPlace[lose] = true;
        if (onFloor) galaxyBlast(lose, at);
        useKit(lose);
        applySaved(lose);
        seat(out);
        hud.title(server, v.name + " TELEPORTS IN!", "GALAXY: takes " + out.name + "'s place at full health");
        feed.add(v.name + " TELEPORTS INTO THE FIGHT and takes " + out.name + "'s place!", feedColor(duel.f[lose].team));
        ClayArena.LOGGER.info("Clay Arena: Galaxy: {} takes the place of {} ({} health left)", v.name, out.name, Math.round(old.health));
        return lose;
    }

    private void dropWalker(Mob m) {
        if (m == null) return;
        walks.remove(m.getUUID());
        Crowd.forget(m);
        m.discard();
    }

    private double share(Duel.Fighter x) { return x.health / Math.max(1, cfg.fighterMaxHealth); }

    /** The armor materials a gift of this price can reach: up to iron below 50 coins, diamond below 1000, then netherite. */
    private List<String> armorUpTo(int coins) {
        int top = coins >= 1000 || coins <= 0 ? 99 : coins >= 50 ? 5 : 4;
        return cfg.armorLadder.subList(0, Math.min(cfg.armorLadder.size(), top));
    }

    // ---- gifts that do damage by themselves ------------------------------------------------------

    private static final java.util.Set<String> DAMAGE = java.util.Set.of("smite", "smite_all", "burn", "rocket", "punch", "slip", "barrage");

    private static String kind(ArenaConfig.Effect fx) { return fx.type == null ? "" : fx.type.toLowerCase(Locale.ROOT); }

    private static boolean hasDamage(ArenaConfig.Tier t) {
        for (ArenaConfig.Effect fx : t.effects) if (DAMAGE.contains(kind(fx))) return true;
        return false;
    }

    /** A copy of a tier with only its damage, or only everything else. */
    private static ArenaConfig.Tier only(ArenaConfig.Tier t, boolean damage) {
        ArenaConfig.Tier c = new ArenaConfig.Tier(t.minDiamonds, t.name, t.shout);
        for (ArenaConfig.Effect fx : t.effects) if (DAMAGE.contains(kind(fx)) == damage) c.effects.add(fx);
        return c;
    }

    /** The effects that don't touch the opponent or the fight: these count at once, everything else waits for the gates to close. */
    private static final java.util.Set<String> QUIET = java.util.Set.of("strength", "heal", "max_health", "fireworks", "");
    /** Galaxies sent while the fighters walk in or count down: their soldiers teleport in once the gates are closed. */
    private final java.util.Set<Viewers.Viewer> galaxiesAtBell = new java.util.LinkedHashSet<>();
    /** Saved gifts are landing: they never knock out by themselves. */
    private boolean savedLanding;

    private static ArenaConfig.Tier quiet(ArenaConfig.Tier t, boolean quiet) {
        ArenaConfig.Tier c = new ArenaConfig.Tier(t.minDiamonds, t.name, t.shout);
        for (ArenaConfig.Effect fx : t.effects) if (QUIET.contains(kind(fx)) == quiet) c.effects.add(fx);
        return c;
    }

    /** What a fighter's viewer saved up; before the gates close the abilities in it go straight back to being saved. */
    private void applySaved(int side) {
        Viewers.Viewer v = duel.f[side].viewer;
        List<ArenaConfig.Tier> saved = new ArrayList<>(v.bankedTiers);
        v.bankedTiers.clear();
        savedLanding = true;
        try {
            for (ArenaConfig.Tier t : saved) apply(side, t, 1, "saved gift", true);
        } finally {
            savedLanding = false;
        }
    }

    /** The gates are closed and the fight is on (no ability does anything before that): what was held lands now. */
    private void bell() {
        List<Integer> order = new ArrayList<>();
        for (int i = 0; i < duel.f.length; i++) order.add(i);
        java.util.Collections.shuffle(order, random); // no side is always first
        for (int i : order) {
            useKit(i);
            int n = duel.f[i].viewer.bankedTiers.size();
            if (n > 0) ClayArena.LOGGER.info("Clay Arena: the gates are closed, {} saved gifts of {} land", n, duel.f[i].viewer.name);
            applySaved(i);
        }
        List<Viewers.Viewer> late = new ArrayList<>(galaxiesAtBell);
        galaxiesAtBell.clear();
        for (Viewers.Viewer v : late) {
            if (fighting(v) >= 0 || v.sitOut || !viewers.all().contains(v)) continue;
            int side = galaxySwap(v);
            if (side >= 0) galaxyArrived(v, side);
        }
    }

    boolean canStrike() { return duel != null && phase == Phase.FIGHT && duel.winner < 0; }

    /**
     * A damage gift. A fighter's hits their foe. From the stands it lands right away on whoever the sender last @'d if
     * they are fighting, else on the fighter who is ahead. With no fight on, it is saved for the sender's next one.
     */
    private void attackGift(Viewers.Viewer v, int side, ArenaConfig.Tier t, int repeats, String gift) {
        int target = -1;
        if (side >= 0 && canStrike()) {
            target = duel.foeOf(side);
            if (!duel.hasFoe(side)) target = -1; // the king between two waves: kept for the next one
        } else if (canStrike()) {
            for (int i = 0; i < duel.f.length; i++) {
                Duel.Fighter x = duel.f[i];
                if (x.down || x.viewer == v && ex.on() || (rvb.on() && x.team == rvb.team(v))) continue; // (Red vs Blue: never their own team)
                if (x.viewer.id.equals(v.calloutId)) {
                    target = i;
                    break;
                }
                if (target < 0 || share(x) > share(duel.f[target])) target = i;
            }
        }
        if (target < 0) {
            for (int i = 0; i < repeats; i++) saveTier(v, t);
            feed.add(v.name + " saves " + t.name + (side >= 0 && phase == Phase.INTRO ? " for when the gates close!" : " for their fight!"), Feed.GOLD);
            ClayArena.LOGGER.info("Clay Arena: {} from {} is saved, no fight is on", t.name, v.name);
            return;
        }
        Duel.Fighter foe = duel.f[target];
        if (side >= 0) foe.lastFoe = duel.f[side];
        giftFrom = side;
        double before = foe.health;
        landed(v, t, repeats);
        for (ArenaConfig.Effect fx : t.effects) damage(fx, target, repeats, side >= 0 ? duel.f[side].mob.position() : null);
        feed.add(v.name + " hits " + foe.viewer.name + " with " + t.name + (repeats > 1 ? " x" + repeats : "") + "!",
                side >= 0 ? feedColor(duel.f[side].team) : Feed.GOLD);
        ClayArena.LOGGER.info("Clay Arena: {} from {} hits {}: {} -> {} health", t.name, v.name, foe.viewer.name, Math.round(before), Math.round(foe.health));
    }

    /** What gifts did in the match that is on, by sender, and the health they gave a fighter: a cancelled match gives it back. */
    private final Map<Viewers.Viewer, List<ArenaConfig.Tier>> landed = new java.util.LinkedHashMap<>();
    private final Map<Duel.Fighter, Double> healed = new java.util.IdentityHashMap<>();
    private static final java.util.Set<String> SHOW = java.util.Set.of("title", "lightning", "slowmo");

    /** Only its hits (and what is seen of them): gear, power and abilities stay with the soldier anyway, a God Wand spell looks after itself. */
    private void landed(Viewers.Viewer v, ArenaConfig.Tier t, int repeats) {
        if (big() || !hasDamage(t)) return;
        ArenaConfig.Tier c = new ArenaConfig.Tier(t.minDiamonds, t.name, t.shout);
        for (ArenaConfig.Effect fx : t.effects) if (DAMAGE.contains(kind(fx)) || SHOW.contains(kind(fx))) c.effects.add(fx);
        landed.computeIfAbsent(v, k -> new ArrayList<>()).add(grown(c, Math.max(1, repeats)));
    }

    /** The match on the floor ends without a result: every gift that landed in it waits for its sender's next one, once, and the health from gifts comes back. */
    void cancelled() {
        boolean match = !big() && duel != null && winner < 0 && (phase == Phase.INTRO || phase == Phase.FIGHT);
        god.giveBack(match ? duel : null);
        if (match) {
            for (Duel.Fighter x : duel.f) {
                if (x.down && x.downHandled) { // it fell and dropped its things before: that stays so
                    if (waves() || fighting(x.viewer) >= 0) continue;
                    x.viewer.carriedHealth = -1;
                    x.viewer.galaxyAura = false;
                    x.viewer.streak = 0;
                    continue;
                }
                x.health = Math.max(x.health, x.startHealth + healed.getOrDefault(x, 0.0));
                x.viewer.carriedHealth = x.health;
            }
            for (var e : landed.entrySet()) {
                for (ArenaConfig.Tier t : e.getValue()) saveTier(e.getKey(), t);
                ClayArena.LOGGER.info("Clay Arena: match cancelled, saved again for {}: {}", e.getKey().name, e.getValue().stream().map(t -> t.name).toList());
                feed.add(e.getKey().name + "'s " + e.getValue().get(0).name + " is saved for their next fight!", Feed.GOLD);
            }
            for (Viewers.Viewer v : landed.keySet()) if (v.saveKey != null && fighting(v) < 0) saveGoods(v);
        }
        landed.clear();
        healed.clear();
    }

    /** The fighter whose damage gift is landing, -1 = from the stands. */
    private int giftFrom = -1;

    /** One damage effect on one fighter (smite_all: on its whole team). */
    private void damage(ArenaConfig.Effect fx, int target, int repeats, Vec3 from) {
        ServerLevel level = level();
        Duel.Fighter foe = duel.f[target];
        Mob m = foe.mob;
        double dmg = fx.amount * Math.max(1, repeats), h = m.getBbHeight();
        Vec3 p = m.position().add(0, h * 0.5, 0);
        Vec3 away = from == null ? new Vec3(random.nextGaussian(), 0, random.nextGaussian()) : m.position().subtract(from);
        switch (kind(fx)) {
            case "smite" -> {
                lightning(level, m.position());
                strike(target, dmg);
            }
            case "smite_all" -> {
                for (int i = 0; i < duel.f.length; i++) {
                    if ((ffa != null || ex.on() ? i == giftFrom : duel.f[i].team != foe.team) || duel.f[i].down) continue;
                    if ((ffa != null || ex.on()) && giftFrom >= 0) duel.f[i].lastFoe = duel.f[giftFrom];
                    lightning(level, duel.f[i].mob.position());
                    strike(i, dmg);
                }
            }
            case "rocket" -> {
                level.sendParticles(ParticleTypes.EXPLOSION, p.x, p.y, p.z, 2, 0.1, 0.1, 0.1, 0);
                level.sendParticles(ParticleTypes.FLAME, p.x, p.y, p.z, 20, 0.1, 0.1, 0.1, 0.05);
                level.playSound(null, m.blockPosition(), SoundEvents.GENERIC_EXPLODE.value(), SoundSource.PLAYERS, 0.7f, 1.3f);
                throwOrShove(target, away, cfg.rocketFling, 0.5);
                strike(target, dmg);
            }
            case "punch" -> {
                level.sendParticles(ParticleTypes.SWEEP_ATTACK, p.x, p.y, p.z, 1, 0, 0, 0, 0);
                level.sendParticles(ParticleTypes.CRIT, p.x, p.y, p.z, 15, 0.05, 0.05, 0.05, 0.2);
                m.playSound(SoundEvents.PLAYER_ATTACK_KNOCKBACK, 1f, 0.8f);
                throwOrShove(target, away, cfg.punchFling, 1.0);
                strike(target, dmg);
            }
            case "slip" -> {
                level.sendParticles(ParticleTypes.CLOUD, p.x, p.y, p.z, 10, 0.1, 0.05, 0.1, 0.02);
                m.playSound(SoundEvents.SLIME_BLOCK_FALL, 1f, 1.4f);
                duel.trip(target, (int) Math.round(Math.max(0.3, fx.seconds) * 20), server.getTickCount());
                strike(target, dmg);
            }
            case "burn", "barrage" -> {
                int hits = (int) Math.max(1, Math.round(Math.max(0.5, fx.seconds) * 20 / DOT_TICKS));
                dots.add(new Dot(foe, dmg / hits, hits, kind(fx).equals("burn")));
            }
            default -> { }
        }
    }

    /** Gifts throw a fighter through the air during the fight, before the bell they only push. */
    private void throwOrShove(int target, Vec3 away, double fling, double shove) {
        if (phase == Phase.FIGHT && cfg.fling) duel.fling(target, away, fling);
        else duel.shove(target, away, shove);
    }

    /** The Galaxy arrives: the blast throws every enemy across the arena, the nearest the hardest. */
    private void galaxyBlast(int side, Vec3 at) {
        if (entering || cfg.galaxyFling <= 0) return; // still walking in
        ServerLevel level = level();
        level.sendParticles(ParticleTypes.EXPLOSION_EMITTER, at.x, at.y + 0.3, at.z, 1, 0, 0, 0, 0);
        level.sendParticles(ParticleTypes.SONIC_BOOM, at.x, at.y + 0.3, at.z, 1, 0, 0, 0, 0);
        level.playSound(null, BlockPos.containing(at), SoundEvents.WARDEN_SONIC_BOOM, SoundSource.PLAYERS, 1f, 0.9f);
        for (int i = 0; i < duel.f.length; i++) {
            Duel.Fighter x = duel.f[i];
            if (x.down || !duel.foes(x, duel.f[side])) continue;
            Vec3 away = x.mob.position().subtract(at).multiply(1, 0, 1);
            duel.fling(i, away, cfg.galaxyFling * Mth.clamp(1.25 - away.length() / 16, 0.6, 1.2));
        }
    }

    /** Gift damage; saved gifts that land as the gates close leave a quarter of a fresh soldier's health, so nobody is out at the bell. */
    void godStrike(int target, double dmg, boolean saved) {
        boolean was = savedLanding;
        savedLanding = saved;
        strike(target, dmg);
        savedLanding = was;
    }

    private void strike(int target, double dmg) {
        if (savedLanding) dmg = Math.min(dmg, duel.f[target].health - cfg.fighterMaxHealth * 0.25);
        duel.hurt(target, -1, dmg);
    }

    /** Most saved gifts per viewer (what was paid for shouldn't be lost). */
    private static final int SAVED_MOST = 500;

    /** What adds up when a gift comes many times. */
    private static final java.util.Set<String> GROWS = java.util.Set.of("strength", "heal", "max_health", "smite", "smite_all", "burn", "rocket", "punch", "slip", "barrage");

    /** A copy of a tier whose power, health and damage count this many times. */
    private static ArenaConfig.Tier grown(ArenaConfig.Tier t, double times) {
        ArenaConfig.Tier c = new ArenaConfig.Tier(t.minDiamonds, t.name, t.shout);
        for (ArenaConfig.Effect fx : t.effects) c.effects.add(new ArenaConfig.Effect(fx.type, GROWS.contains(kind(fx)) ? Num.ok(fx.amount * times, fx.amount) : fx.amount, fx.seconds));
        return c;
    }

    /** Keeps a gift for the next fight. With the list full its power, health and damage join one of the same kind. */
    private static void saveTier(Viewers.Viewer v, ArenaConfig.Tier t) {
        if (v.bankedTiers.size() >= SAVED_MOST) for (int i = v.bankedTiers.size() - 1; i >= 0; i--) {
            ArenaConfig.Tier old = v.bankedTiers.get(i);
            if (!java.util.Objects.equals(old.name, t.name) || old.effects.size() != t.effects.size()) continue;
            boolean same = true;
            for (int k = 0; k < t.effects.size(); k++) same &= kind(old.effects.get(k)).equals(kind(t.effects.get(k)));
            if (!same) continue;
            ArenaConfig.Tier sum = grown(old, 1);
            for (int k = 0; k < t.effects.size(); k++) if (GROWS.contains(kind(t.effects.get(k)))) sum.effects.get(k).amount = Num.ok(sum.effects.get(k).amount + t.effects.get(k).amount, sum.effects.get(k).amount);
            v.bankedTiers.set(i, sum);
            return;
        }
        v.bankedTiers.add(t);
    }

    private static final int DOT_TICKS = 5;

    /** Damage spread over a few seconds (fire, poison, a barrage). */
    private static final class Dot {
        final Duel.Fighter on;
        final double each;
        int left;
        final boolean fire;

        Dot(Duel.Fighter on, double each, int left, boolean fire) {
            this.on = on;
            this.each = each;
            this.left = left;
            this.fire = fire;
        }
    }

    private final List<Dot> dots = new ArrayList<>();

    private void tickDots(long now) {
        if (dots.isEmpty()) return;
        if (duel == null || phase == Phase.RESULTS || phase == Phase.IDLE) {
            dots.clear();
            return;
        }
        if (phase != Phase.FIGHT || now % DOT_TICKS != 0) return; // starts at the bell
        ServerLevel level = level();
        for (Dot d : new ArrayList<>(dots)) {
            int side = -1;
            for (int i = 0; i < duel.f.length; i++) if (duel.f[i] == d.on) side = i;
            if (side < 0 || d.on.down || d.left-- <= 0) { // swapped out, out of the fight, or done
                dots.remove(d);
                continue;
            }
            Vec3 p = d.on.mob.position().add(0, d.on.mob.getBbHeight() * 0.5, 0);
            level.sendParticles(d.fire ? ParticleTypes.FLAME : ParticleTypes.FIREWORK, p.x, p.y, p.z, 8, 0.1, 0.15, 0.1, 0.02);
            duel.hurt(side, -1, d.each);
        }
    }

    private boolean isRose(String gift) {
        return GiftTable.game().has(gift, "rose");
    }

    /** A new fight: every scroll and one-use ability the soldier carries is good for one more use. */
    private void useKit(int side) {
        Duel.Fighter f = duel.f[side];
        f.viewer.scrollsUsed = 0;
        long now = server.getTickCount();
        for (ArenaConfig.Effect fx : f.viewer.kit.values()) {
            long until = now + Math.round(fx.seconds * 20);
            switch (fx.type) {
                case "damage_buff" -> {
                    f.damageMult = fx.amount;
                    f.damageUntil = until;
                }
                case "guard_buff" -> {
                    f.guardBonus = fx.amount;
                    f.guardUntil = until;
                }
                case "unblockable" -> f.unblockable = (int) Math.round(fx.amount);
                case "giant" -> duel.giant(side, fx.amount, until);
                default -> { }
            }
        }
        if (!f.viewer.kit.isEmpty() || !f.viewer.scrolls.isEmpty()) ClayArena.LOGGER.info("Clay Arena: {} starts the fight with {} and {} scrolls",
                f.viewer.name, f.viewer.kit.keySet(), f.viewer.scrolls.size());
    }

    /** A gift tier's effects on a fighting viewer. */
    private void apply(int side, ArenaConfig.Tier tier, int repeats, String gift) { apply(side, tier, repeats, gift, false); }

    private void apply(int side, ArenaConfig.Tier tier, int repeats, String gift, boolean banked) {
        Duel.Fighter f = duel.f[side];
        if (!banked) applyGear(f.viewer, tier, repeats);
        if (!canStrike() || !duel.hasFoe(side)) { // walking in, the king between two waves, counting down or already over: abilities are kept, only gear, health and power count now
            ArenaConfig.Tier hold = quiet(tier, false);
            if (!hold.effects.isEmpty()) {
                for (int i = 0; i < repeats; i++) saveTier(f.viewer, hold);
                if (!savedLanding) feed.add(f.viewer.name + " saves " + gift + (repeats > 1 ? " x" + repeats : "") + (phase == Phase.INTRO ? " for when the gates close!" : " for their next fight!"), Feed.GOLD);
                tier = quiet(tier, true);
                if (tier.effects.isEmpty()) return;
            }
        }
        ServerLevel level = level();
        long now = server.getTickCount();
        int foeIdx = duel.foeOf(side);
        Mob foe = duel.f[foeIdx].mob;
        landed(f.viewer, tier, repeats);
        for (ArenaConfig.Effect fx : tier.effects) {
            double a = fx.amount;
            long until = now + Math.round(fx.seconds * 20);
            switch (fx.type == null ? "" : fx.type.toLowerCase(Locale.ROOT)) {
                case "strength" -> f.viewer.strength = capped(f.viewer.strength + a * repeats);
                case "heal" -> duel.heal(side, a * repeats);
                // only roses (and the red dye of the fallen) go past full health: this just heals
                case "max_health" -> duel.heal(side, a * repeats);
                case "damage_buff" -> {
                    f.viewer.addKit("damage_buff", a, fx.seconds);
                    f.damageMult = now < f.damageUntil ? Math.max(f.damageMult, a) : a;
                    f.damageUntil = Math.max(f.damageUntil, until);
                }
                case "guard_buff" -> {
                    f.viewer.addKit("guard_buff", a, fx.seconds);
                    f.guardBonus = a;
                    f.guardUntil = Math.max(f.guardUntil, until);
                }
                case "unblockable" -> {
                    f.viewer.addKit("unblockable", a, 0);
                    f.unblockable = (int) Math.min(1_000_000L, f.unblockable + Math.round(a));
                }
                case "smite", "smite_all", "burn", "rocket", "punch", "slip", "barrage" -> damage(fx, foeIdx, repeats, f.mob.position());
                case "god" -> god.cast(side, (int) Math.round(a), savedLanding);
                case "giant" -> {
                    f.viewer.addKit("giant", a, fx.seconds);
                    duel.giant(side, a, until);
                }
                case "fireworks" -> pendingFireworks = (int) Math.min(60, pendingFireworks + a);
                case "lightning" -> {
                    for (int i = 0; i < Math.min(5, Math.round(a)); i++) {
                        Vec3 p = foe.position().add(random.nextGaussian() * 1.5, 0, random.nextGaussian() * 1.5);
                        later.add(() -> lightning(level, p));
                    }
                }
                case "slowmo" -> slowMo(cfg.knockoutSlowMotion, cfg.knockoutSlowMotionMs * 2L);
                case "title" -> hud.title(server, f.viewer.name + " " + (tier.shout == null || tier.shout.isEmpty() ? tier.name : tier.shout), gift + "!");
                default -> { }
            }
        }
        String shout = tier.shout == null || tier.shout.isEmpty() ? "gets " + tier.name : tier.shout;
        feed.add(f.viewer.name + " sends " + gift + (repeats > 1 ? " x" + repeats : "") + " and " + shout, feedColor(f.team));
        level.sendParticles(ParticleTypes.TOTEM_OF_UNDYING, f.mob.getX(), f.mob.getY() + 0.3, f.mob.getZ(), 15 + tier.minDiamonds / 100, 0.3, 0.4, 0.3, 0.3);
    }

    /** The gear part of a gift tier (weapon_up, armor_up, shield). True if anything changed. */
    private boolean applyGear(Viewers.Viewer v, ArenaConfig.Tier tier, int repeats) {
        boolean changed = false;
        List<ArenaConfig.Effect> gear = new java.util.ArrayList<>();
        for (ArenaConfig.Effect fx : tier.effects) {
            switch (fx.type == null ? "" : fx.type.toLowerCase(Locale.ROOT)) {
                case "weapon_up", "armor_up", "shield" -> gear.add(fx);
                default -> { }
            }
        }
        // one gift = one item: a single weapon, armor piece or shield, never a whole set
        java.util.Collections.shuffle(gear, random);
        for (ArenaConfig.Effect fx : gear) {
            int lv = (int) Math.max(1, Math.min(99, Math.round(fx.amount) * (long) repeats));
            boolean got = switch (fx.type.toLowerCase(Locale.ROOT)) {
                case "weapon_up" -> Gear.randomWeapon(v, lv, random);
                case "armor_up" -> { // every gift of a combo is its own piece
                    boolean any = false;
                    for (int i = 0; i < Math.min(20, repeats); i++) any |= Gear.armorPiece(v, (int) Math.max(1, Math.round(fx.amount)), armorUpTo(tier.minDiamonds), random);
                    yield any;
                }
                default -> Gear.shield(v, armorUpTo(tier.minDiamonds), random);
            };
            if (got) {
                changed = true;
                break;
            }
        }
        if (changed) refreshGear(v);
        return changed;
    }

    /** Test server only: every fighter gets one of these weapons, in turn. */
    String epicHold(String items) {
        String[] ids = items.split(" ");
        int n = 0;
        for (Duel.Fighter x : duel == null ? new Duel.Fighter[0] : duel.f) {
            Gear.hold(x.viewer, new ItemStack(net.minecraft.core.registries.BuiltInRegistries.ITEM.get(net.minecraft.resources.ResourceLocation.parse(ids[n++ % ids.length]))));
            refreshGear(x.viewer);
        }
        return n + " fighters armed";
    }

    /** Dresses a viewer's soldier (fighting or in the stands) in their current gear. */
    void regear(Viewers.Viewer v) { refreshGear(v); }

    private void refreshGear(Viewers.Viewer v) {
        MagicGuard.settle(v);
        int side = fighting(v);
        if (side >= 0) {
            duel.regear(side);
            return;
        }
        if (v.seat != null && level().getEntity(v.seat) instanceof Mob m) {
            Soldiers.equip(m, v, cfg);
            Soldiers.stripAi(m);
        }
    }

    private void spectacle(String main, String sub, int rockets) {
        hud.title(server, main, sub);
        pendingFireworks = Math.min(60, pendingFireworks + rockets);
    }

    /** A chat bubble over the viewer's own soldier: their fighter mid-fight, else their seat in the stands. */
    private void bubble(Viewers.Viewer v, String text) { bubble(v, text, false); }

    private final java.util.Map<Viewers.Viewer, Long> toldWhy = new java.util.WeakHashMap<>();
    private long toldWhyAt;

    /** "!run" or "!grab" that can't be done right now: the feed says why (12-31: over half of them seemed to do nothing). One line every 2 s, one per viewer every 20 s. */
    void notNow(Viewers.Viewer v, Rvb.Order o, String why) {
        if (o != Rvb.Order.RUN && o != Rvb.Order.GRAB) return;
        long t = System.currentTimeMillis();
        if (t - toldWhyAt < 2000 || t - toldWhy.getOrDefault(v, 0L) < 20000) return;
        toldWhyAt = t;
        toldWhy.put(v, t);
        String word = "!" + o.name().toLowerCase(java.util.Locale.ROOT);
        feed.add(v.name + " " + why.replace("%", word), Feed.NEUTRAL);
        ClayArena.LOGGER.info("Clay Arena order: {} {} not now ({})", v.name, o, why.replace("%", word));
    }

    /** first: everybody is looking at them, so they are heard before the others. */
    private void voice(Viewers.Viewer v, Mob mob, String t, boolean first) {
        boolean real = mob != null && mob.isAlive();
        GuardNet.voice(real ? mob : null, real ? mob.getId() : gallery.has(v) ? gallery.number(v) : rvb.figure(v), v.saveKey == null ? v.id : v.saveKey, v.voice, t, first);
    }

    /** The screens show somebody for what they just wrote: now it is heard, if it wasn't already. */
    void onScreen(Viewers.Viewer v, String t) {
        if (v == null || t == null || t.isBlank() || !cfg.chatBubbles || !cfg.voices) return;
        int side = fighting(v);
        voice(v, side >= 0 && duel != null ? duel.f[side].mob : soldierOf(v), t, true);
    }

    /** One move of an emote combo: carried out, its emote falls; refused, it floats up. */
    void moveBubble(Viewers.Viewer v, String emote, boolean done) { bubble(v, emote, done, true); }

    /** falls: it was a command by emote and went through, so it drops from under the health bar. */
    private void bubble(Viewers.Viewer v, String text, boolean falls) { bubble(v, text, falls, falls); }

    private void bubble(Viewers.Viewer v, String text, boolean falls, boolean edge) {
        if (!cfg.chatBubbles || text == null || text.isBlank()) return;
        String raw = text;
        Mob mob = null;
        int side = fighting(v);
        if (side >= 0 && duel != null) mob = duel.f[side].mob;
        else mob = soldierOf(v);
        if (!rvb.on() && (mob == null || !mob.isAlive()) && !gallery.has(v)) return;
        text = MoveCall.strip(text, cfg); // first: the others take only the "!attack" away and leave its sides
        String t = StandMove.strip(Rvb.spoken(ex.on() ? Extraction.strip(text) : text)); // ".attack left" and the like: done, not said
        for (List<String> ws : List.of(cfg.holdWords, cfg.holdEndWords, cfg.blockWords, cfg.dodgeWords, cfg.attackWords)) for (String w : ws) // "!hold", "!block"...: done, not said
            if (w != null && !w.isBlank()) t = t.replaceAll("(?i)(?<![^\\s])!\\s?" + java.util.regex.Pattern.quote(w) + "(?![a-z])", "").replaceAll("\\s+", " ").strip();
        if (t.isEmpty()) return; // only a command: they do it, they don't say it
        if (!falls && !edge && cfg.voices && !raw.strip().matches("(?s)[!.]\\s?\\p{L}.*")) { // and they mumble it; commands are done, not said
            voice(v, mob, t, side >= 0 && !big() || stadium.shows(v));
        }
        if (t.length() > cfg.chatBubbleMaxChars) t = t.substring(0, cfg.chatBubbleMaxChars) + "...";
        stadium.said(v, t);
        int ticks = (int) Math.round(cfg.chatBubbleSeconds * 20 + t.length() * 1.5);
        if (mob != null && mob.isAlive()) GuardNet.bubble(mob, t, ticks, falls, edge);
        else if (!gallery.bubble(v, t, ticks, falls, edge)) rvb.bubble(v, t, ticks, falls, edge);
    }

    /** Viewers without a real soldier in versus and extraction. */
    final Gallery gallery = new Gallery(this);

    /** The figures of the mode that is on. */
    private Figures crowd() { return rvb.on() ? rvb.extras : gallery; }

    /** One chat: how loud they are, and what it brings them in the crowd. */
    private void said(Viewers.Viewer v, String text) {
        long ms = System.currentTimeMillis();
        crowd().talked(v, CrowdMood.weight(v.mood, text, cfg, ms));
        mood.chat(v.mood, text, cfg, ms);
        gallery.active(v);
    }

    int fighting(Viewers.Viewer v) {
        if (duel == null || rvb.on() && !rvb.inFight(v)) return -1;
        for (int i = 0; i < duel.f.length; i++) if (duel.f[i].viewer == v && !duel.f[i].down) return i;
        return -1;
    }

    private int side(Viewers.Viewer v) {
        int s = fighting(v);
        return s < 0 ? Feed.NEUTRAL : feedColor(duel.f[s].team);
    }

    // =====================================================================================================
    // the stands

    /** The seats: the smooth sandstone of the streamer's stands when found, else the built arena's rings. */
    private List<Vec3> seats() {
        return venue != null && !venue.seats.isEmpty() ? venue.seats : layout.seats();
    }

    private boolean walkMode() {
        return cfg.walkIn && venue != null && venue.walkable() && layout != null;
    }

    /** A fighter's health going in: what it kept from its last fight (else fresh), plus roses saved up. No cap. */
    private double startHealth(Viewers.Viewer v) {
        double base = v.carriedHealth > 0 ? v.carriedHealth : cfg.fighterMaxHealth;
        return base + v.bankedHealth;
    }

    /** The banter between viewers: it matches up the fight card. */
    private final Rivals rivals = new Rivals();

    Map<String, List<Rivals.Count>> mentionsOf(java.util.Set<String> who, int many) {
        return rivals.most(who, id -> {
            Viewers.Viewer v = viewers.get(id);
            return v != null && !v.away;
        }, many);
    }

    /** In a fight what is left of it, else what they would go in with. */
    double healthNow(Viewers.Viewer v) {
        if (duel != null) for (Duel.Fighter x : duel.f) if (x.viewer == v && !x.down) return Math.max(0, x.health);
        return startHealth(v);
    }

    private void banter(Viewers.Viewer v, String text) {
        if (gives(text)) return; // "!give @x": a present is no grudge
        List<String> to = new ArrayList<>();
        for (Viewers.Viewer o : mentioned(v, text)) to.add(o.id);
        String dared = rivals.chat(v.id, to, text, cfg, System.currentTimeMillis());
        Viewers.Viewer foe = dared == null ? null : viewers.get(dared);
        if (foe == null) return;
        feed.add(v.name + " challenges " + foe.name + " to a fight!", Feed.GOLD);
        ClayArena.LOGGER.info("Clay Arena rivals: {} challenges {}, mentioned them {} times", v.name, foe.name, rivals.mentions(v.id, foe.id));
    }

    /** "@name" in a chat: remember the latest viewer they called out (matched by id or display name, any case). */
    private void noteCallout(Viewers.Viewer v, String text) {
        if (text == null) return;
        banter(v, text);
        if (text.indexOf('@') < 0) return;
        for (Viewers.Viewer o : mentioned(v, text)) {
            mood.mention(v.mood, o.id, cfg, System.currentTimeMillis());
            if (ex.on()) ex.mention(v, o);
            else if (rvb.on()) rvb.mention(v, o);
        }
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("@([\\p{L}\\p{N}._]{2,40})").matcher(text);
        while (m.find()) {
            String key = simple(m.group(1));
            if (key.isEmpty()) continue;
            Viewers.Viewer hit = null;
            for (Viewers.Viewer o : viewers.near(v)) {
                if (o == v) continue;
                if (simple(o.id).equals(key) || simple(o.name).equals(key)) { hit = o; break; }
            }
            if (hit != null) {
                hit.mentionsReceived++;
                v.calloutId = hit.id;
                v.calloutAt = System.currentTimeMillis();
                ClayArena.LOGGER.info("Clay Arena: {} called out {}", v.name, hit.name);
            }
        }
    }

    /** Everyone @'d in a chat, each once. Also finds display names with spaces ("@Kai cenat"), the longest that fits. */
    private java.util.Set<Viewers.Viewer> mentioned(Viewers.Viewer from, String text) {
        java.util.Set<Viewers.Viewer> out = new java.util.LinkedHashSet<>();
        for (int i = text.indexOf('@'); i >= 0; i = text.indexOf('@', i + 1)) {
            String rest = text.substring(i + 1);
            String word = simple(rest.split("\\s", 2)[0]), line = simple(rest);
            Viewers.Viewer hit = null;
            int len = 0;
            for (Viewers.Viewer o : viewers.near(from)) {
                if (o == from) continue;
                for (String raw : new String[]{o.id, o.name}) {
                    String n = simple(raw);
                    if (n.length() <= len) continue;
                    if (n.equals(word) || (raw.strip().indexOf(' ') > 0 && n.length() >= 4 && line.startsWith(n))) {
                        hit = o;
                        len = n.length();
                    }
                }
            }
            if (hit != null) out.add(hit);
        }
        return out;
    }

    private static String simple(String s) {
        return s == null ? "" : s.toLowerCase(java.util.Locale.ROOT).replaceAll("[^\\p{L}\\p{N}]", "");
    }

    /**
     * The fight card: cardFights fights picked from the pool at once. Once it is up it is set in stone: these
     * fights happen, in this order; a game mode button's match comes in between. When all are done the next card is picked.
     * The last fight is the special event: four 1v1s, then a 2v2, 1v2, everyone vs 1 or King of the Castle.
     */
    final List<Bout> card = new ArrayList<>();

    /** A fight of the card. mode: "" = 1v1, else the event's id. Everyone vs 1 and the king only name the one; the crowd is whoever is here then. */
    record Bout(long id, String mode, List<Viewers.Viewer> red, List<Viewers.Viewer> blue, boolean grudge) {
        /** Starts at the clock, so a page from before a restart never means another fight. */
        private static long lastId = System.currentTimeMillis();

        static long newId() { return ++lastId; }

        Bout(String mode, List<Viewers.Viewer> red, List<Viewers.Viewer> blue, boolean grudge) { this(newId(), mode, red, blue, grudge); }

        /** The same fight with somebody else in it. */
        Bout with(Viewers.Viewer out, Viewers.Viewer in) {
            List<Viewers.Viewer> r = new ArrayList<>(red), b = new ArrayList<>(blue);
            r.replaceAll(x -> x == out ? in : x);
            b.replaceAll(x -> x == out ? in : x);
            return new Bout(id, mode, r, b, false);
        }

        boolean crowd() { return blue.isEmpty(); }

        List<Viewers.Viewer> all() {
            List<Viewers.Viewer> l = new ArrayList<>(red);
            l.addAll(blue);
            return l;
        }

        String side(int team) {
            if (mode.startsWith("ffa")) return team == 0 && !red.isEmpty() ? red.get(0).name : "EVERYONE"; // the winner's name once it is over
            if (crowd()) return team == 1 ? (mode.equals("king") ? "CHAT" : "EVERYONE") : (mode.equals("king") ? "KING " : "") + red.get(0).name;
            return names(team, 99);
        }

        /** The names of a side, so many to a line. */
        String names(int team, int perLine) {
            StringBuilder b = new StringBuilder();
            int n = 0;
            for (Viewers.Viewer v : team == 0 ? red : blue) {
                b.append(n == 0 ? "" : n % perLine == 0 ? "\n" : " + ").append(v.name.length() > 40 ? v.name.substring(0, 40) : v.name);
                n++;
            }
            return b.toString();
        }

        /** For the TVs: a big team in lines of two. */
        String tv(int team) { return !crowd() && red.size() + blue.size() > 4 ? names(team, 2) : side(team); }

        /** For the status bar: a big team by its first name. */
        String brief(int team) {
            List<Viewers.Viewer> l = team == 0 ? red : blue;
            return l.size() > 2 ? l.get(0).name + " + " + (l.size() - 1) : side(team);
        }

        String text() { return side(0) + " vs " + side(1); }
    }
    /** The last card's event: never the same one twice in a row if another is possible. */
    private String lastEvent = "";
    /** Since when the very first card waits for more viewers (ms), 0 = it doesn't. */
    private long cardWaitFrom;
    /** Who won each fight of the card: '0' red, '1' blue, '-' not fought yet. */
    final StringBuilder cardWon = new StringBuilder();
    /** The fight of the card that is on or next. */
    int cardAt;
    /** The pair on its way down / the match on the floor is the card's fight. */
    boolean nextIsCard, onFloorIsCard;

    /** Stays in the stands from now on, or is back in. A fight that is on, or that they are already walking down to, is still theirs. */
    String sitOut(Viewers.Viewer v, boolean out) {
        if (v.sitOut == out) return v.name + (out ? " sits out already" : " is in already");
        ClayArena.viewerStore().sitOut(v, out);
        galaxiesAtBell.remove(v);
        boolean later = false;
        if (big()) {
            if (ex.on()) ex.sitOut(v);
            else rvb.sitOut(v);
            if (out) offCard(v); // the card that waits for the smaller arena
        } else if (out) {
            later = fighting(v) >= 0 || isNext(v);
            offCard(v);
        }
        if (!out) {
            v.waitFrom = finished; // their wait starts now
            ClayArena.viewerStore().afk(v, false);
        }
        String said = v.name + (out ? " sits out" + (later ? " after this fight" : "") + ". !join to fight again" : " is back in and fights again!");
        feed.add(said, Feed.GOLD);
        ClayArena.LOGGER.info("Clay Arena: {} {}", v.name, out ? later ? "sits out after this fight" : "sits out" : "joins in again");
        return said;
    }

    /** /arena extraction join | out: as if this viewer had written it. */
    String run(String who, boolean in) {
        Viewers.Viewer v = own(who);
        for (Viewers.Viewer o : viewers.all()) if (v == null && o.name.equalsIgnoreCase(who)) v = o;
        if (v == null) return "No viewer " + who;
        if (!ex.on()) return "Extraction is not on";
        return v.name + (in ? joinIn(v) ? " goes in" : " is in already, or in line" : ex.wantOut(v) ? " runs for the gate" : " is not on the field");
    }

    /** "!afk" / "!lurk": sits out, on a seat in the very back row, until "!join" or "!fight". Drops nothing. */
    String afk(Viewers.Viewer v) {
        if (v.afk) return v.name + " is in the back row already";
        if (!v.sitOut) sitOut(v, true);
        ClayArena.viewerStore().afk(v, true);
        v.mood.movedAt = 0; // gets up at the next look round
        if (ex.on()) ex.toTheBack(v);
        else if (rvb.on()) rvb.toTheBack(v);
        feed.add(v.name + " goes to the back row (AFK)", Feed.GOLD);
        ClayArena.LOGGER.info("Clay Arena: {} is afk, back row", v.name);
        return v.name + " is afk";
    }

    /** The streamer's own soldier, for Minecraft's chat and /arena sitout: the viewer with their Minecraft name, else one of cfg.hostNames. */
    Viewers.Viewer own(String player) {
        for (Viewers.Viewer v : viewers.all()) if (v.id.equalsIgnoreCase(player)) return v;
        if (cfg.hostNames != null) for (String h : cfg.hostNames) for (Viewers.Viewer v : viewers.all()) if (v.id.equalsIgnoreCase(h) || v.elsewhere().isEmpty() && v.name.equalsIgnoreCase(h)) return v;
        return null;
    }

    /** out: null = the other way round. */
    String sitOut(String who, Boolean out) {
        Viewers.Viewer v = own(who);
        return v == null ? "No soldier called " + who + " has been here yet: chat or like once in the LIVE first" : sitOut(v, out == null ? !v.sitOut : out);
    }

    /** Somebody else takes their fights on the card, or the fight goes. */
    private void offCard(Viewers.Viewer v) {
        for (int i = card.size() - 1; i >= cardAt; i--) {
            Bout p = card.get(i);
            if (i == cardAt && (nextIsCard || onFloorIsCard) || !p.all().contains(v)) continue;
            List<Viewers.Viewer> free = pool();
            if (free.isEmpty()) {
                card.remove(i);
                if (i < cardWon.length()) cardWon.deleteCharAt(i);
                continue;
            }
            if (p.mode.isEmpty() && p.red.size() == 1 && p.blue.size() == 1) { // a 1v1: whoever fits the one who stays best
                boolean first = p.red.get(0) == v;
                Viewers.Viewer stays = (first ? p.blue : p.red).get(0);
                Matchmaker.Pick with = matchmaker().opponent(soldier(stays), soldiers(free), true);
                Viewers.Viewer in = viewers.get(with.b().id());
                boolean grudge = met(with, stays, in);
                card.set(i, new Bout(p.id, p.mode, List.of(first ? in : stays), List.of(first ? stays : in), grudge));
                continue;
            }
            List<Viewers.Viewer> red = new ArrayList<>(p.red), blue = new ArrayList<>(p.blue);
            red.replaceAll(x -> x == v ? free.get(0) : x);
            blue.replaceAll(x -> x == v ? free.get(0) : x);
            card.set(i, new Bout(p.id, p.mode, red, blue, false));
        }
    }

    /** Still has a fight on the card. */
    private boolean onCard(Viewers.Viewer v) {
        for (int i = cardAt; i < card.size(); i++) if (card.get(i).all().contains(v)) return true;
        return false;
    }

    /** Everyone who can be picked, best first: without the card, anyone fighting or on the way down. */
    private List<Viewers.Viewer> pool() {
        List<String> ex = new ArrayList<>();
        // the crowd of a crowd fight stays in the pool, also while it is on the floor or on its way down
        if (!allVsOne && !waves()) ex.addAll(List.of(inMatchIds()));
        else if (duel != null && ffa == null) ex.add(duel.f[0].viewer.id);
        if (next[0] != null && nextFfa == null) ex.add(next[0].id);
        if (!nextAllVsOne && !nextKing && nextFfa == null) {
            if (next[1] != null) ex.add(next[1].id);
            for (List<Viewers.Viewer> c : nextCrew) for (Viewers.Viewer v : c) ex.add(v.id);
        }
        for (int i = cardAt; i < card.size(); i++) for (Viewers.Viewer v : card.get(i).all()) ex.add(v.id);
        return viewers.queue(finished, ex.toArray(new String[0]));
    }

    // ---- for the crew (Backstage)

    List<Viewers.Viewer> poolNow() { return pool(); }

    /** The crew moves somebody in the pool: the audience's TV shows it like any other climb. */
    void push(Viewers.Viewer v, int place) {
        if (v.restUntilMatch > finished) v.restUntilMatch = finished; // resting: back in the pool now
        viewers.push(v, place);
        sendCard();
    }

    void unpush(Viewers.Viewer v) {
        v.pushed = -1;
        sendCard();
    }

    String floorTitle() {
        if (duel == null) return "";
        if (ffa != null) return modeName(ffa);
        return (king ? "KING OF THE CASTLE: " : "") + teamName(0) + " vs " + (king ? "CHAT" : allVsOne ? "EVERYONE" : teamName(1));
    }

    /** Whoever is on the way down for the next fight goes back to a seat, with everything they have. */
    void sendBack() {
        if (next[0] == null) return;
        List<Viewers.Viewer> all = new ArrayList<>();
        for (int i = 0; i < 2; i++) {
            if (next[i] != null) all.add(next[i]);
            dropWalker(nextMob[i]);
            dropWalker(nextWalker[i]);
            nextMob[i] = nextWalker[i] = null;
            next[i] = null;
            for (Viewers.Viewer v : nextCrew.get(i)) {
                all.add(v);
                dropWalker(crewMob.remove(v.id));
                dropWalker(crewWalker.remove(v.id));
            }
            nextCrew.get(i).clear();
        }
        nextAllVsOne = nextKing = nextIsCard = false;
        nextFfa = null;
        for (Viewers.Viewer v : all) seat(v, true);
    }

    /** The fight on the floor ends without a winner. Whoever still stands keeps their health for the next one, everybody what they have. */
    void callOff() {
        if (duel != null) for (Duel.Fighter x : duel.f) if (!x.down) x.viewer.carriedHealth = x.health;
        if (walkMode()) venue.setOpen(level(), false);
        allVsOne = false;
        galaxiesAtBell.clear();
        abort("Called off");
    }

    /** Everyone waiting in the order they can expect: the rest of the card, then the pool. */
    private List<Viewers.Viewer> line() {
        List<Viewers.Viewer> out = new ArrayList<>();
        for (int i = cardAt; i < card.size(); i++) {
            if (i == cardAt && (nextIsCard || onFloorIsCard)) continue;
            out.addAll(card.get(i).all());
        }
        out.addAll(pool());
        return out;
    }

    /** The sides of the card's next fight; a new card when all its fights are done and the floor is empty. Null = not yet. */
    private List<List<Viewers.Viewer>> cardFight() {
        if (cardAt >= card.size()) {
            if (duel != null || !newCard()) return null;
        }
        Bout p = card.get(cardAt);
        List<Viewers.Viewer> busy = inMatch(); // a Galaxy or a game mode can have one of them on the floor: a moment later
        for (Viewers.Viewer v : p.all()) if (busy.contains(v)) return null;
        if (!p.crowd()) return List.of(p.red, p.blue);
        if (duel != null) return null; // the last fight's two belong to the crowd as well: once the floor is empty
        if (p.mode.startsWith("ffa")) return ffaTeams(p.mode, 2);
        Viewers.Viewer one = p.red.get(0);
        boolean castle = p.mode.equals("king");
        List<Viewers.Viewer> foes = castle ? challengers(one) : cfg.cardMode.isEmpty() ? pool() : new ArrayList<>(new java.util.LinkedHashSet<>(line())); // (the others who are the one later on are in this crowd too)
        foes.remove(one);
        if (foes.isEmpty()) return null;
        if (castle) nextKing = true;
        else nextAllVsOne = true;
        return List.of(p.red, new ArrayList<>(foes.subList(0, castle ? 1 : Math.min(foes.size(), Math.max(2, cfg.allVsOneMax)))));
    }

    /** Picks the next card from the pool: the 1v1s from its top, then the event. False = nobody to fight yet. */
    private boolean newCard() {
        List<Viewers.Viewer> q = pool();
        if (q.size() < 2) return false;
        if (card.isEmpty() && q.size() < 2 * cfg.cardFights + (cfg.cardEvent ? 2 : 0)) { // the stream just started: viewers are still coming in
            long now = System.currentTimeMillis();
            if (cardWaitFrom == 0) cardWaitFrom = now;
            if (now - cardWaitFrom < cfg.cardWaitSeconds * 1000L) return false;
        }
        cardWaitFrom = 0;
        card.clear();
        List<Viewers.Viewer> before = List.copyOf(q);
        if (!cfg.cardMode.isEmpty()) {
            modeBouts(q);
            if (card.isEmpty()) return false;
            comeUp(before);
            cardIsUp("");
            return true;
        }
        int singles = Math.max(1, cfg.cardFights);
        String event = cfg.cardEvent && !cfg.onlyOneVsOne && singles > 1 ? pickEvent(q.size()) : "";
        Viewers.Viewer one = null;
        if (!event.isEmpty()) {
            singles = Math.min(singles - 1, (q.size() - eventTakes(event)) / 2);
            if (eventTakes(event) == 1) { // the one against everybody: the king is the top gifter of the stream, else the head of the pool (the biggest gifter since their last fight)
                one = q.get(0);
                if (event.equals("king")) for (Viewers.Viewer v : q) if (mvp.coins(v) > mvp.coins(one)) one = v;
                q.remove(one);
            }
        }
        singles = Math.max(1, Math.min(singles, q.size() / 2));
        // grudges, payers and the strong first, then whoever is first in line
        for (Matchmaker.Pick p : matchmaker().singles(soldiers(q), singles, sure(q, singles))) pair(p, q);
        // whoever fought just now gets a breather: their fight comes later on the card
        card.sort(java.util.Comparator.comparingInt((Bout p) -> Math.max(tired(p.red.get(0)), tired(p.blue.get(0)))));
        if (one != null || event.startsWith("ffa")) card.add(new Bout(event, one == null ? List.of() : List.of(one), List.of(), false));
        else if (!event.isEmpty()) {
            List<List<Viewers.Viewer>> s = sides(q.subList(0, eventTakes(event)));
            card.add(new Bout(event, s.get(0), s.get(1), false));
        }
        lastEvent = event;
        comeUp(before);
        cardIsUp(event);
        return true;
    }

    private void cardIsUp(String event) {
        cardAt = 0;
        cardWon.setLength(0);
        cardWon.append("-".repeat(card.size()));
        StringBuilder b = new StringBuilder();
        for (Bout p : card) b.append(b.isEmpty() ? "" : " | ").append(p.mode.isEmpty() ? "" : (event.isEmpty() ? "" : "EVENT ") + modeName(p.mode) + ": ").append(p.text());
        ClayArena.LOGGER.info("Clay Arena fight card: {} ({} more in the pool)", b, pool().size());
        feed.add("The next fight card is up" + (event.isEmpty() ? "!" : ", and its special event is " + modeName(event) + "!"), Feed.GOLD);
    }

    /** How many places of the card an event needs: everyone vs 1 and the king only the one, a free-for-all nobody (everybody is in it). */
    private static int eventTakes(String mode) { return mode.startsWith("ffa") ? 0 : Math.max(1, teamSize(mode)); }

    /** How many fight in a team mode (mode_1v2 = 3 ... mode_5v5 = 10), 0 = not one. */
    private static int teamSize(String mode) {
        return mode.matches("mode_[1-9]v[1-9]") && !mode.equals("mode_1v1") ? mode.charAt(5) - '0' + mode.charAt(7) - '0' : 0;
    }

    /** Draws the card's event by cfg.modeOdds from those there are enough people for (at least one 1v1 comes before it). */
    private String pickEvent(int here) {
        Map<String, Double> odds = new java.util.LinkedHashMap<>();
        int least = 0; // the smallest team fight: with fewer people than that only the rare ones would be left, so then it is all 1v1s
        for (String id : Station.MODES) {
            Double w = cfg.modeOdds.get(id);
            if (w == null || w <= 0) continue;
            int takes = eventTakes(id), before = teamSize(id) > 4 ? 2 * (cfg.cardFights - 1) : 2; // a big team fight doesn't eat the card's 1v1s
            if (teamSize(id) > 0) least = least == 0 ? takes + 2 : Math.min(least, takes + 2);
            if (here >= Math.max(3, takes + before)) odds.put(id, w);
        }
        if (here < least) return "";
        if (odds.size() > 1) odds.remove(lastEvent);
        double roll = 0;
        for (double w : odds.values()) roll += w;
        roll *= random.nextDouble();
        String pick = "";
        for (var e : odds.entrySet()) {
            pick = e.getKey();
            if ((roll -= e.getValue()) < 0) break;
        }
        return pick;
    }

    /** Even teams: the strongest with the weakest, by turns down the list; 1v2: the strongest alone. */
    private List<List<Viewers.Viewer>> sides(List<Viewers.Viewer> from) {
        List<Viewers.Viewer> pick = new ArrayList<>(from), red = new ArrayList<>(), blue = new ArrayList<>();
        pick.sort(java.util.Comparator.comparingDouble((Viewers.Viewer v) -> -startHealth(v)));
        for (int i = 0; i < pick.size(); i++) (i % 4 == 0 || i % 4 == 3 ? red : blue).add(pick.get(i));
        return List.of(red, blue);
    }

    /** 0 = rested, more = fought more recently. */
    private int tired(Viewers.Viewer v) { return Math.max(0, 3 - (finished - v.lastFoughtAt)); }

    /** Who gets one of these fights in any case: those the crew moved into that many first places. */
    private static java.util.Set<String> sure(List<Viewers.Viewer> q, int fights) {
        java.util.Set<String> ids = new java.util.HashSet<>();
        for (Viewers.Viewer v : q.subList(0, Math.max(0, Math.min(fights, q.size())))) if (v.pushed >= 0) ids.add(v.id);
        return ids;
    }

    /** Some of the pool went on the card: whoever the crew moved comes up by those who were before them, as everybody does. */
    private void comeUp(List<Viewers.Viewer> before) {
        java.util.Set<Viewers.Viewer> gone = new java.util.HashSet<>();
        for (Bout b : card) gone.addAll(b.all());
        int ahead = 0;
        for (Viewers.Viewer v : before) {
            if (gone.contains(v)) ahead++;
            else if (v.pushed > 0) v.pushed = Math.max(0, v.pushed - ahead);
        }
    }

    private Matchmaker matchmaker() { return new Matchmaker(rivals, cfg, System.currentTimeMillis()); }

    /** What the matchmaking looks at: gifts of this stream, health above a fresh soldier's, and what the next blow would do. */
    private Matchmaker.Soldier soldier(Viewers.Viewer v) {
        return new Matchmaker.Soldier(v.id, mvp.coins(v), Math.max(0, startHealth(v) - cfg.fighterMaxHealth),
                (cfg.heavyDamage + v.strength) * Gear.damage(v.weapon, cfg), v.lastOpponent);
    }

    private List<Matchmaker.Soldier> soldiers(List<Viewers.Viewer> from) {
        List<Matchmaker.Soldier> out = new ArrayList<>(from.size());
        for (Viewers.Viewer v : from) out.add(soldier(v));
        return out;
    }

    /** A 1v1 of the card; what they had going is settled there. */
    private void pair(Matchmaker.Pick p, List<Viewers.Viewer> from) {
        Viewers.Viewer a = viewers.get(p.a().id()), b = viewers.get(p.b().id());
        from.remove(a);
        from.remove(b);
        card.add(new Bout("", List.of(a), List.of(b), met(p, a, b)));
    }

    /** Writes down why these two meet, and lets them rest from each other. Is it a grudge? */
    private boolean met(Matchmaker.Pick p, Viewers.Viewer a, Viewers.Viewer b) {
        ClayArena.LOGGER.info("Clay Arena match: {} vs {}, {} (paid {}, overheal {}, damage {}, grudge {}; mentions {} and {}, coins {} and {})", a.name, b.name,
                p.fromLine() ? "first in line" : p.grudge() > 0 ? "grudge" : "by weight", Math.round(p.paid()), Math.round(p.overheal()), Math.round(p.damage()), Math.round(p.grudge()),
                rivals.mentions(a.id, b.id), rivals.mentions(b.id, a.id), p.a().coins(), p.b().coins());
        rivals.settle(a.id, b.id, cfg, System.currentTimeMillis());
        return p.grudge() > 0;
    }

    /** The card's fight on the floor is over. */
    private void cardDone(int win) {
        if (!onFloorIsCard) return;
        onFloorIsCard = false;
        if (ffa != null && cardAt < card.size() && duel != null) card.set(cardAt, new Bout(card.get(cardAt).id, card.get(cardAt).mode, List.of(duel.f[0].viewer), List.of(), false));
        if (cardAt < cardWon.length()) cardWon.setCharAt(cardAt, win == 1 ? '1' : '0');
        cardAt++;
    }

    // ---- camera armor stands (Curator Media: an armor stand holding a camcorder feeds the TVs) ----------------

    private final List<net.minecraft.world.entity.decoration.ArmorStand> cameras = new ArrayList<>();
    private static net.minecraft.core.component.DataComponentType<Float> fovType;
    private static boolean fovLooked;

    private static boolean camcorder(net.minecraft.world.item.ItemStack s) {
        if (s.isEmpty()) return false;
        var id = net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(s.getItem());
        return "curator_media".equals(id.getNamespace()) && id.getPath().startsWith("camcorder");
    }

    /** Every camera stand turns (body yaw) and tilts (head pose X) toward the fighters, or the arena when none fight. */
    private void aimCameras() {
        Vec3 c = center();
        ServerLevel level = level();
        if (c == null || level == null) return;
        if (server.getTickCount() % 40 == 0) {
            cameras.clear();
            var box = new net.minecraft.world.phys.AABB(c, c).inflate(cfg.ringRadius() + 40, 30, cfg.ringRadius() + 40);
            for (var st : level.getEntitiesOfClass(net.minecraft.world.entity.decoration.ArmorStand.class, box)) {
                if (camcorder(st.getMainHandItem()) || camcorder(st.getOffhandItem())) cameras.add(st);
            }
        }
        if (cameras.isEmpty()) return;
        Vec3 target;
        double spread;
        if (duel != null && duel.bodiesValid()) {
            // the middle of everyone still standing, and how far apart they are
            Vec3 sum = Vec3.ZERO;
            int n = 0;
            double h = 0.5;
            for (Duel.Fighter x : duel.f) {
                if (x.down) continue;
                sum = sum.add(x.mob.position());
                n++;
                h = Math.max(h, x.mob.getBbHeight());
            }
            Vec3 mid = n == 0 ? c : sum.scale(1.0 / n);
            double far = 0;
            for (Duel.Fighter x : duel.f) if (!x.down) far = Math.max(far, x.mob.position().distanceTo(mid));
            target = mid.add(0, h * 0.6, 0);
            spread = far * 2 + h * 3;
        } else {
            target = c.add(0, 0.5, 0);
            spread = cfg.ringRadius() * 1.6;
        }
        for (var st : cameras) {
            if (st.isRemoved()) continue;
            Vec3 d = target.subtract(st.getEyePosition());
            double horiz = Math.sqrt(d.x * d.x + d.z * d.z);
            float yaw = (float) (Math.atan2(d.z, d.x) * 180 / Math.PI) - 90f;
            float pitch = (float) net.minecraft.util.Mth.clamp(-Math.atan2(d.y, horiz) * 180 / Math.PI, -90, 90);
            float y = net.minecraft.util.Mth.rotLerp(0.3f, st.getYRot(), yaw); // a smooth pan
            float p = net.minecraft.util.Mth.lerp(0.3f, st.getHeadPose().getX(), pitch);
            st.setYRot(y);
            st.setYBodyRot(y);
            st.setYHeadRot(y);
            st.setHeadPose(new net.minecraft.core.Rotations(p, 0, 0));
            if (cfg.cameraAutoZoom && server.getTickCount() % 10 == 0) zoom(st, Math.max(1, d.length()), spread);
        }
    }

    /** Narrows the camcorder's field of view (curator_media:feed_fov) so the fighters fill the picture. */
    @SuppressWarnings("unchecked")
    private void zoom(net.minecraft.world.entity.decoration.ArmorStand st, double dist, double spread) {
        if (!fovLooked) {
            fovLooked = true;
            var t = net.minecraft.core.registries.BuiltInRegistries.DATA_COMPONENT_TYPE.get(
                    net.minecraft.resources.ResourceLocation.fromNamespaceAndPath("curator_media", "feed_fov"));
            if (t != null) fovType = (net.minecraft.core.component.DataComponentType<Float>) t;
        }
        if (fovType == null) return;
        float fov = (float) net.minecraft.util.Mth.clamp(2 * Math.toDegrees(Math.atan(spread / 2 / dist)), cfg.cameraMinFov, cfg.cameraMaxFov);
        for (var stack : new net.minecraft.world.item.ItemStack[]{st.getMainHandItem(), st.getOffhandItem()}) {
            if (!camcorder(stack)) continue;
            Float cur = stack.get(fovType);
            if (cur == null || Math.abs(cur - fov) > 1.5f) stack.set(fovType, fov);
        }
    }

    /** The corridor door closest to a spot. */
    private Vec3 nearestDoor(Vec3 p) {
        Vec3 best = venue.doors.get(0);
        for (Vec3 d : venue.doors) if (d.distanceToSqr(p) < best.distanceToSqr(p)) best = d;
        return best;
    }

    private boolean isNext(Viewers.Viewer v) {
        return v != null && (kingIn.containsKey(v) || next[0] == v || next[1] == v || nextCrew.get(0).contains(v) || nextCrew.get(1).contains(v));
    }

    /** Everyone in the match on the floor (leaders and extras, knocked out or not). */
    private List<Viewers.Viewer> inMatch() {
        List<Viewers.Viewer> out = new ArrayList<>();
        if (duel != null) for (Duel.Fighter x : duel.f) out.add(x.viewer);
        else for (Viewers.Viewer v : fighters) if (v != null) out.add(v);
        return out;
    }

    private String[] inMatchIds() {
        List<String> ids = new ArrayList<>();
        for (Viewers.Viewer v : inMatch()) ids.add(v.id);
        return ids.toArray(new String[0]);
    }

    /** "Sam" in a 1v1, "Sam + 2" for a team (on the TVs and titles). */
    private String teamName(int team) {
        if (ex.on()) return ex.side(team);
        if (rvb.on()) return Rvb.TEAM[team] + " " + rvb.score[team];
        if (duel == null) return fighters[team] == null ? "?" : fighters[team].name;
        if (king) return team == 0 ? "KING " + duel.f[0].viewer.name : "CHAT";
        if (ffa != null) return team == 0 && winner >= 0 ? duel.f[0].viewer.name : "EVERYONE";
        int n = 0;
        for (Duel.Fighter x : duel.f) if (x.team == team) n++;
        String lead = duel.f[team].viewer.name;
        return n <= 1 ? lead : lead + " + " + (n - 1);
    }

    private String nextTeamName(int team) {
        if (next[team] == null) return "";
        if (nextKing) return team == 0 ? "KING " + next[0].name : "CHAT";
        if (nextFfa != null) return "EVERYONE";
        int n = nextCrew.get(team).size();
        return n == 0 ? next[team].name : next[team].name + " + " + n;
    }

    private int feedColor(int team) { return ffa != null || ex.on() ? Feed.NEUTRAL : team == 0 ? Feed.RED : Feed.BLUE; }

    private void seat(Viewers.Viewer v) { seat(v, false); }

    /** Seats a viewer: walking in from a black concrete door, or from a white one when coming back from a fight. */
    /** A fighter on its way out after the match: it is still that viewer's soldier (no second one in the stands). */
    private Mob walkingOut(Viewers.Viewer v) {
        Mob m = outgoingBy.get(v.id);
        if (m == null) return null;
        if (m.isAlive() && !m.isRemoved() && outgoing.containsKey(m.getUUID())) return m;
        outgoingBy.remove(v.id);
        return null;
    }

    private void seat(Viewers.Viewer v, boolean fromFight) {
        if (ex.on()) {
            ex.join(v);
            return;
        }
        if (rvb.on()) { // no stands to wait in: straight into the battle
            rvb.join(v);
            return;
        }
        if (layout == null || fighting(v) >= 0 || isNext(v) || seatOf.containsKey(v.id) || v.away) return;
        if (walkingOut(v) != null || gallery.has(v)) return; // it comes back to a seat by itself once it has walked out
        if (figures()) {
            gallery.here(v);
            if (seatOf.size() >= realSeats() || seatOf.size() + gallery.count() >= cfg.crowdFrom && !gallery.earned(v)) {
                gallery.add(v);
                return;
            }
        }
        seat(v, fromFight, null);
    }

    /** from: where it stands already (it was a figure), null = in through a door. */
    private void seat(Viewers.Viewer v, boolean fromFight, Vec3 from) {
        List<Vec3> seats = seats();
        int max = Math.min(cfg.maxAudience, seats.size());
        if (seatOf.size() >= max) return;
        // where they like to sit (talkers at the front, friends together); with crowdMoods off:
        // the front row first (lowest seats; slab seats count as their own half row), then the free seat nearest a door
        gallery.home(v);
        int index = cfg.crowdMoods ? mood.pick(v.id, v.mood, sitters(), seatGrid(), cfg, System.currentTimeMillis()) : -1;
        int n = seats.size();
        double bestRow = Double.MAX_VALUE, bestDoor = Double.MAX_VALUE;
        boolean doors = walkMode() && !venue.doors.isEmpty();
        for (int i = 0; i < n && !cfg.crowdMoods; i++) {
            if (seatEntity.containsKey(i)) continue;
            Vec3 s = seats.get(i);
            double row = Math.round(s.y * 2) / 2.0;
            double d = doors ? nearestDoor(s).distanceToSqr(s) : 0;
            if (row < bestRow - 1e-3 || (Math.abs(row - bestRow) < 1e-3 && d < bestDoor)) {
                bestRow = row;
                bestDoor = d;
                index = i;
            }
        }
        if (index < 0) return;
        Vec3 pos = seats.get(index);
        Vec3 c = center();
        float yaw = (float) (Math.atan2(c.z - pos.z, c.x - pos.x) * 180 / Math.PI) - 90f;
        boolean walkIn = walkMode();
        Vec3 door = from != null ? from : !walkIn ? pos : fromFight ? venue.fighterDoor(pos) : nearestDoor(pos);
        try {
            Mob m = Soldiers.spawnAudience(level(), door, yaw, v.material, cfg, v.name, v);
            m.setCanPickUpLoot(false);
            Crowd.audience(m);
            seatOf.put(v.id, index);
            seatEntity.put(index, m.getUUID());
            gallery.makeRoom(index);
            seatedViewer.put(v.id, v);
            v.seat = m.getUUID();
            if (walkIn) {
                // in through a corridor door, up to a free seat, and sit
                final int idx = index;
                walkTo(m, pos, 0.35, () -> sitAt(m, idx, pos, yaw));
            } else {
                Entity chair = sitDown(level(), m, pos);
                if (chair != null) seatVehicle.put(index, chair.getUUID());
            }
        } catch (RuntimeException ex) {
            ClayArena.LOGGER.warn("Clay Arena: could not seat {}: {}", v.name, ex.toString());
        }
    }

    // ---- more viewers than real soldiers: see Gallery ----------------------------------------------

    private List<Vec3> gallerySeats;

    /** Are there figures in the smaller arena? Opens the stands for them the first time. */
    private boolean figures() {
        if (!cfg.crowdGroups || big() || layout == null || cfg.center == null) return false;
        List<Vec3> seats = seats();
        if (gallery.on() && gallerySeats == seats) return true;
        gallerySeats = seats;
        Vec3 c = center();
        double low = seats.stream().mapToDouble(s -> s.y).min().orElse(0);
        Vec3 f = venue != null && venue.frontMid != null ? venue.frontMid : seats.isEmpty() ? c : seats.get(0);
        List<Vec3> places = Figures.dense(level(), seats, c, cfg);
        StandWays ways = new StandWays((x, z, y) -> Gallery.ground(level(), x, z, y), places, walkMode() ? venue.doors : List.of());
        if (walkMode()) ClayArena.LOGGER.info("Clay Arena: ways through the stands: {} spots, no way to {} of {} places", ways.size(), places.stream().filter(s -> ways.in(s) == null).count(), places.size());
        java.util.function.ToDoubleFunction<Vec3> depth = s -> Math.hypot(s.x - f.x, s.z - f.z) * 0.8 + (s.y - low) * 2;
        List<Vec3> stand = !walkMode() ? List.of() : Figures.standing(level(), ways.floors(), places, StadiumLink.tripods(level(), c, 80).stream().map(Entity::getEyePosition).toList(), depth, 12_000, cfg);
        ClayArena.LOGGER.info("Clay Arena: {} places to sit and {} to stand in the stands", places.size(), stand.size());
        List<Vec3> both = new ArrayList<>(places);
        both.addAll(stand);
        gallery.begin(new Gallery.Place() {
            @Override public Vec3 middle() { return c; }
            @Override public List<Vec3> way(Vec3 seat) {
                if (!walkMode()) return List.of(seat, seat);
                List<Vec3> way = ways.in(seat);
                return way != null ? way : List.of(seat, seat); // no way there on foot: it simply sits there
            }
            @Override public List<Vec3> across(Vec3 from, Vec3 to) { return walkMode() ? ways.across(from, to) : List.of(to); }
        }, both, seats.size(), stand.size(), false, depth, seatEntity::containsKey);
        return true;
    }

    /** How many sit here as real soldiers; everybody else is a figure. */
    private int realSeats() { return seatOf.size() + gallery.count() < cfg.crowdFrom ? Integer.MAX_VALUE / 2 : cfg.versusRealSeats; }

    /** Everybody in the smaller arena's stands. */
    private List<Viewers.Viewer> inStands() {
        List<Viewers.Viewer> all = new ArrayList<>(seatedViewer.values());
        all.addAll(gallery.viewers());
        return all;
    }

    /** Who has been quiet the longest of the real ones becomes a figure when there are too many, or when somebody talked their way to the front. */
    private void tickFigures(long t) {
        if (gallery.count() == 0 && seatOf.size() < cfg.crowdFrom || t % 5 != 0 || !figures()) return;
        for (int k = Math.min(10, 1 + Math.max(seatOf.size(), gallery.count()) / 10); k > 0 && swapFigure(); k--) {} // (far too many or too few: faster)
    }

    /** /arena crowd (name): where they sit. */
    String whereIs(String name) {
        for (Viewers.Viewer v : viewers.all()) {
            if (!v.name.equalsIgnoreCase(name)) continue;
            Mob m = soldierOf(v);
            Figures c = crowd();
            Army.Body b = c.army == null ? null : c.body(v);
            Vec3 p = m != null ? m.position() : b != null && b.visible() ? c.at(b) : null;
            return p == null ? name + " is not to be seen" : String.format(Locale.ROOT, "%s (%s) sits at %.2f %.2f %.2f", name, m != null ? "real" : "figure", p.x, p.y, p.z);
        }
        return "No viewer " + name;
    }

    private boolean swapFigure() {
        int most = realSeats(), here = seatOf.size();
        Viewers.Viewer up = gallery.next();
        boolean everybody = here + gallery.count() < cfg.crowdFrom; // switched off: all of them soldiers again
        if (everybody && up == null) for (Viewers.Viewer v : gallery.viewers()) if (up == null || v.lastSeen > up.lastSeen) up = v;
        if (everybody && up == null) return false;
        if (here < most && up != null) {
            seat(up, false, gallery.out(up));
            return true;
        }
        Viewers.Viewer quiet = null;
        for (Viewers.Viewer v : seatedViewer.values()) {
            if (quiet != null && v.lastSeen >= quiet.lastSeen || stands.up(v) || trips.containsKey(v.id) || isNext(v) || fighting(v) >= 0 || onCard(v)) continue;
            if (seatHome(v, soldierOf(v)) != null) quiet = v;
        }
        if (quiet == null || here <= most && gallery.earned(quiet) && (up == null || quiet.lastSeen >= up.lastSeen)) return false; // only who talked a lot is a soldier of their own
        int seat = seatOf.get(quiet.id);
        float yaw = soldierOf(quiet).getYRot();
        unseat(quiet);
        gallery.sit(quiet, seat, yaw);
        if (here == most && up != null) seat(up, false, gallery.out(up));
        return true;
    }

    // ---- the chat's personality: see CrowdMood ----------------------------------------------------

    final CrowdMood mood = new CrowdMood(new Random());
    /** Soldiers on a walk round the stands. */
    private final java.util.Set<UUID> roaming = new java.util.HashSet<>();

    /** "!get up", "!stand", "!walk": up, round the stands for a little while, and down on some other free seat. */
    private void roam(Viewers.Viewer v) {
        Mob m = soldierOf(v);
        if (m == null && gallery.has(v)) { // in the crowd: a soldier of its own walks from there to another seat, and is a light figure again later
            if (walks.size() >= cfg.standWalkersMax || seatOf.size() >= cfg.versusRealSeats + cfg.standWalkersMax) return;
            seat(v, false, gallery.out(v));
            standOrders++;
            ClayArena.LOGGER.info("Clay Arena order: {} gets up in the crowd and walks", v.name);
            return;
        }
        if (m == null || isNext(v) || hands.has(v) || seatHome(v, m) == null) return;
        roaming.removeIf(id -> !walks.containsKey(id));
        if (roaming.size() >= cfg.standWalkersMax || !stands.free(v)) return;
        double[][] g = seatGrid();
        int old = seatOf.get(v.id), to = mood.wander(v.id, v.mood, sitters().stream().filter(s -> !s.id().equals(v.id)).toList(), g, cfg, System.currentTimeMillis());
        if (to < 0) to = old;
        UUID chair = seatVehicle.remove(old);
        if (chair != null && level().getEntity(chair) instanceof Entity ce) ce.discard();
        m.stopRiding();
        Vec3 from = seats().get(old);
        m.teleportTo(from.x, from.y, from.z);
        seatEntity.remove(old);
        seatOf.put(v.id, to);
        seatEntity.put(to, m.getUUID());
        gallery.makeRoom(to);
        gallery.settle(v, to);
        // by way of a few free places not too far off
        List<Vec3> way = new ArrayList<>();
        Vec3 at = from;
        for (int k = 0; k < 40 && way.size() < 3; k++) {
            int i = random.nextInt(g.length);
            Vec3 p = seats().get(i);
            double d = p.distanceTo(at);
            if (seatEntity.containsKey(i) || d < 3 || d > 9) continue;
            way.add(p);
            at = p;
        }
        standOrders++;
        ClayArena.LOGGER.info("Clay Arena order: {} walks round the stands, from {} to {} (from the front)", v.name, Math.round(g[old][3] * 10) / 10.0, Math.round(g[to][3] * 10) / 10.0);
        if (!walkMode()) way.clear();
        roam(m, to, way);
    }

    private void roam(Mob m, int to, List<Vec3> way) {
        if (m.isRemoved() || !m.getUUID().equals(seatEntity.get(to))) return;
        Vec3 pos = seats().get(to), c = center();
        float yaw = (float) (Math.atan2(c.z - pos.z, c.x - pos.x) * 180 / Math.PI) - 90f;
        if (!way.isEmpty()) walkTo(m, way.remove(0), 0.5, () -> roam(m, to, way));
        else if (walkMode()) walkTo(m, pos, 0.35, () -> sitAt(m, to, pos, yaw));
        else sitAt(m, to, pos, yaw);
        if (walks.containsKey(m.getUUID())) roaming.add(m.getUUID());
    }

    private double[][] seatGrid;
    private List<Vec3> seatGridOf;

    private double[][] seatGrid() {
        List<Vec3> seats = seats();
        if (seatGrid == null || seatGridOf != seats || seatGrid.length != seats.size()) {
            boolean own = venue != null && seats == venue.seats;
            Vec3 door = own && !venue.doors.isEmpty() ? venue.doors.get(0) : seats.get(0);
            seatGrid = Venue.grid(seats, own ? venue.frontMid : null, own ? venue.front.size() : 0, door);
            seatGridOf = seats;
        }
        return seatGrid;
    }

    /** Everyone with a seat. Those still walking or fetching something keep theirs for now. */
    private List<CrowdMood.Sitter> sitters() {
        List<CrowdMood.Sitter> out = new ArrayList<>();
        for (Map.Entry<String, Integer> e : seatOf.entrySet()) {
            Viewers.Viewer v = seatedViewer.get(e.getKey());
            UUID id = seatEntity.get(e.getValue());
            if (v == null || id == null) continue;
            boolean busy = stands.up(v) || walks.containsKey(id) || trips.containsKey(v.id) || isNext(v) || fighting(v) >= 0;
            gallery.home(v);
            out.add(new CrowdMood.Sitter(v.id, v.mood, e.getValue(), busy));
        }
        return out;
    }

    private void tickMoods(long t) {
        if (!cfg.crowdMoods || layout == null || t % Math.max(20, Math.round(cfg.crowdStepSeconds * 20)) != 7) return;
        List<CrowdMood.Move> moves = mood.step(sitters(), seatGrid(), cfg, System.currentTimeMillis());
        if (moves.isEmpty()) return;
        // everyone up first (two may be trading seats), then each to their new one
        List<Mob> mobs = new ArrayList<>();
        for (CrowdMood.Move mv : moves) {
            int old = seatOf.remove(mv.id());
            UUID chair = seatVehicle.remove(old);
            if (chair != null && level().getEntity(chair) instanceof Entity ce) ce.discard();
            UUID id = seatEntity.remove(old);
            Mob m = id != null && level().getEntity(id) instanceof Mob x && x.isAlive() ? x : null;
            if (m != null) {
                Vec3 p = seats().get(old);
                m.stopRiding();
                m.teleportTo(p.x, p.y, p.z);
            }
            mobs.add(m);
            if (cfg.crowdDebug) ClayArena.LOGGER.info("Clay Arena crowd: {} moves from {} to {} (from the front)", mv.id(),
                    Math.round(seatGrid()[old][3] * 10) / 10.0, Math.round(seatGrid()[mv.seat()][3] * 10) / 10.0);
        }
        Vec3 c = center();
        for (int i = 0; i < mobs.size(); i++) {
            CrowdMood.Move mv = moves.get(i);
            Mob m = mobs.get(i);
            if (m == null) { // their soldier is gone: they get a new one with their next chat, like or gift
                Viewers.Viewer v = seatedViewer.remove(mv.id());
                if (v != null) v.seat = null;
                continue;
            }
            Vec3 pos = seats().get(mv.seat());
            float yaw = (float) (Math.atan2(c.z - pos.z, c.x - pos.x) * 180 / Math.PI) - 90f;
            seatOf.put(mv.id(), mv.seat());
            seatEntity.put(mv.seat(), m.getUUID());
            gallery.makeRoom(mv.seat());
            if (walkMode()) walkTo(m, pos, 0.35, () -> sitAt(m, mv.seat(), pos, yaw));
            else sitAt(m, mv.seat(), pos, yaw);
        }
    }

    /** /arena crowd: who sits closest to the front, how loud they are, and who is lurking. */
    public String crowdLine() {
        long now = System.currentTimeMillis();
        List<CrowdMood.Sitter> all = sitters();
        if (gallery.on() && gallery.count() > 0) return "Real " + seatOf.size() + gallery.status() + ": " + gallery.check();
        if (all.isEmpty()) return "Nobody in the stands";
        double[][] g = seatGrid();
        all.sort(java.util.Comparator.comparingDouble(s -> g[s.seat()][3]));
        StringBuilder b = new StringBuilder((cfg.crowdMoods ? "" : "(crowdMoods is off) ") + "Front to back:");
        for (CrowdMood.Sitter s : all) {
            b.append(String.format(Locale.ROOT, " %s[%.1f heat %.1f back %.0f]", viewers.get(s.id()).name, g[s.seat()][3],
                    CrowdMood.heat(s.mood(), cfg, now), s.mood().drift));
        }
        return b.toString();
    }

    /** An invisible seat (an empty block display) the soldier rides, so it sits like a rider. */
    Entity sitDown(ServerLevel level, Mob m, Vec3 seat) {
        if (!cfg.sit) return null;
        Display.BlockDisplay d = EntityType.BLOCK_DISPLAY.create(level);
        if (d == null) return null;
        Vec3 c = center();
        Vec3 toC = new Vec3(c.x - seat.x, 0, c.z - seat.z);
        double len = toC.length();
        Vec3 fwd = len < 1e-4 ? Vec3.ZERO : toC.scale(1 / len);
        m.refreshDimensions();
        Vec3 p = seat.add(fwd.scale(cfg.sitForward)).add(0, -cfg.sitDrop * m.getBbHeight(), 0);
        d.moveTo(p.x, p.y, p.z, m.getYRot(), 0);
        d.addTag(SEAT_TAG);
        level.addFreshEntity(d);
        m.startRiding(d, true);
        return d;
    }

    private final StandOrders stands = new StandOrders(this);

    /** Soldiers the crew holds, throws and smashes, and the hammers. */
    final Hands hands = new Hands(this);
    final Bans bans = new Bans(this);

    /** Whose soldier this is; null = nobody's. */
    Viewers.Viewer viewerOf(Mob m) {
        for (Viewers.Viewer v : viewers.all()) if (soldierOf(v) == m) return v;
        return null;
    }

    boolean isHost(Viewers.Viewer v) { return mvp.data.skip.contains(v.id); }

    /** A figure of the crowd gets its real soldier, right where it sits; the crowd turns it back into a figure later. null = no such figure. */
    Mob figure(int number, Vec3 eye) {
        if (number >= 0 || big() || !gallery.on()) return null;
        for (Army.Body b : gallery.army.seen()) {
            if (b.id != -number) continue;
            Viewers.Viewer v = gallery.viewer(b);
            int idx = b.seat;
            if (gallery.body(v) != b || !b.seated() || idx < 0 || seatEntity.containsKey(idx) || seatOf.containsKey(v.id) || gallery.at(b).distanceToSqr(eye) > 10 * 10) return null;
            Vec3 c = center(), own = null;
            if (idx >= seats().size()) { // one of the places only figures have: it stays right there, its seat is the nearest one no soldier has
                own = gallery.seats.get(idx);
                idx = -1;
                for (int i = 0; i < seats().size(); i++)
                    if (!seatEntity.containsKey(i) && (idx < 0 || seats().get(i).distanceToSqr(own) < seats().get(idx).distanceToSqr(own))) idx = i;
                if (idx < 0) return null;
            }
            Vec3 pos = own != null ? own : seats().get(idx);
            Mob m = Soldiers.spawnAudience(level(), pos, (float) (Math.atan2(c.z - pos.z, c.x - pos.x) * 180 / Math.PI) - 90f, v.material, cfg, v.name, v);
            gallery.out(v);
            m.setCanPickUpLoot(false);
            Crowd.audience(m);
            seatOf.put(v.id, idx);
            seatEntity.put(idx, m.getUUID());
            seatedViewer.put(v.id, v);
            v.seat = m.getUUID();
            if (own == null) sitAgain(v, m);
            else {
                Entity chair = sitDown(level(), m, own);
                if (chair != null) seatVehicle.put(idx, chair.getUUID());
                gallery.makeRoom(idx);
            }
            return m;
        }
        return null;
    }

    /** Off its seat and into a hand; the seat stays its own. Returns why not, or null. */
    String pickUp(Viewers.Viewer v, Mob m) {
        String busy = v.name + " is busy fighting: only a hammer works now";
        if (fighting(v) >= 0 || isNext(v) || walkingOut(v) != null) return busy;
        if (big()) return (ex.on() ? ex.hold(v, m) : rvb.hold(v, m)) ? null : busy;
        Integer idx = seatOf.get(v.id);
        if (idx == null || !m.getUUID().equals(seatEntity.get(idx)) || trips.containsKey(v.id)) return v.name + " is on the way somewhere";
        stands.stop(v);
        if (walks.remove(m.getUUID()) != null) m.getNavigation().stop(); // on the way to its seat: it lands on it later
        roaming.remove(m.getUUID());
        m.stopRiding();
        m.setNoAi(true);
        m.setDeltaMovement(Vec3.ZERO);
        return null;
    }

    /** Still ours: nobody called it away, it isn't gone, and the mode is the same. */
    boolean holds(Viewers.Viewer v, Mob m) {
        if (m.isRemoved() || !m.isAlive()) return false;
        return ex.on() ? ex.held(v, m) : rvb.on() ? rvb.held(v, m) : seatHome(v, m) != null;
    }

    void putBack(Viewers.Viewer v, Mob m) {
        if (ex.on()) ex.sitBack(v);
        else if (rvb.on()) rvb.sitBack(v);
        else {
            Vec3 p = seatHome(v, m), c = center();
            if (p == null) return;
            m.stopRiding();
            float yaw = (float) (Math.atan2(c.z - p.z, c.x - p.x) * 180 / Math.PI) - 90f;
            m.setYRot(yaw);
            m.setYBodyRot(yaw);
            m.setYHeadRot(yaw);
            sitAgain(v, m);
        }
    }

    /**
     * A hammer: this viewer's soldier is gone at once, from wherever it is. Nothing is dropped or lost, everything is saved. A fight it
     * is in is called off, everybody in it keeps what they have and gets the gifts of that fight back; the card's fight starts over with somebody else.
     */
    void expel(Viewers.Viewer v) {
        hands.back(v);
        v.away = true; // first: nothing below gives it a seat again
        v.leftAt = System.currentTimeMillis();
        if (ex.on()) ex.vanish(v);
        else if (rvb.on()) rvb.vanish(v);
        else {
            if (fighting(v) >= 0 || kingIn.containsKey(v)) {
                if (phase == Phase.INTRO || phase == Phase.FIGHT) callOff();
                else if (phase == Phase.RESULTS) { // the winner, still collecting: it gets the rest and is done
                    if (duel.f[winIdx].viewer == v) magnet();
                    finishMatch();
                }
            }
            if (isNext(v)) sendBack();
            offCard(v);
            Mob out = walkingOut(v);
            if (out != null) {
                outgoing.remove(out.getUUID());
                outgoingBy.remove(v.id);
                dropWalker(out);
            }
            unseat(v);
            gallery.out(v); // at once
            gallery.leave(v); // and the groups forget them
        }
        if (v.saveKey != null) saveGoods(v);
    }

    /** Where this soldier sits, or null if it has no seat or is on its way somewhere. */
    Vec3 seatHome(Viewers.Viewer v, Mob m) {
        Integer idx = seatOf.get(v.id);
        if (idx == null || idx >= seats().size() || !m.getUUID().equals(seatEntity.get(idx)) || walks.containsKey(m.getUUID()) || trips.containsKey(v.id)) return null;
        return seats().get(idx);
    }

    /** Down on its own seat again after a dance. */
    void sitAgain(Viewers.Viewer v, Mob m) {
        Integer idx = seatOf.get(v.id);
        Vec3 pos = seatHome(v, m);
        if (pos == null) return;
        m.setPos(pos.x, pos.y, pos.z);
        m.setDeltaMovement(Vec3.ZERO);
        UUID chair = seatVehicle.get(idx);
        if (chair != null && level().getEntity(chair) instanceof Entity ce && m.startRiding(ce, true)) return;
        Entity ce = sitDown(level(), m, pos);
        if (ce != null) seatVehicle.put(idx, ce.getUUID());
    }

    private void sitAt(Mob m, int idx, Vec3 pos, float yaw) {
        if (m.isRemoved() || !m.getUUID().equals(seatEntity.get(idx))) return;
        m.getNavigation().stop();
        m.teleportTo(pos.x, pos.y, pos.z);
        m.setDeltaMovement(Vec3.ZERO);
        m.setNoAi(true);
        m.setYRot(yaw);
        m.setYBodyRot(yaw);
        m.setYHeadRot(yaw);
        Entity chair = sitDown(level(), m, pos);
        if (chair != null) seatVehicle.put(idx, chair.getUUID());
    }

    /** Gets a viewer's soldier up from its seat (the seat is free again). Returns the soldier, if there is one. */
    private Mob standUp(Viewers.Viewer v) {
        Vec3 figure = gallery.out(v);
        if (figure != null) { // up from its place as a real soldier
            Mob m = Soldiers.spawnAudience(level(), figure, 0, v.material, cfg, v.name, v);
            m.setCanPickUpLoot(false);
            Crowd.audience(m);
            return m;
        }
        hands.back(v); // out of the hand, onto its seat, and up from there
        Trip trip = trips.remove(v.id);
        if (trip != null && trip.item != null) claimed.remove(trip.item.getUUID());
        seatedViewer.remove(v.id);
        Integer idx = seatOf.remove(v.id);
        v.seat = null;
        if (idx == null) return null;
        UUID chair = seatVehicle.remove(idx);
        if (chair != null && level().getEntity(chair) instanceof Entity ce) ce.discard();
        UUID id = seatEntity.remove(idx);
        if (id != null && level().getEntity(id) instanceof Mob m && m.isAlive()) {
            m.stopRiding();
            return m;
        }
        return null;
    }

    // ---- ghosts: the stands hold no more soldiers than people watching the LIVE -----------------

    /** Recent live viewer counts from the bridge: time (ms) -> count. */
    private final java.util.ArrayDeque<long[]> liveCounts = new java.util.ArrayDeque<>();
    /** Viewer ids the bridge says are watching right now (TikTok's top viewers, and the host). */
    private final java.util.Set<String> liveSure = new java.util.HashSet<>();
    private long liveSureAt;

    private void liveViewers(int count, String ids) {
        long now = System.currentTimeMillis();
        if (count > 0) {
            if (liveCounts.isEmpty() || now - liveCounts.peekLast()[0] > 60_000) liveSteadySince = now; // the bridge was gone
            liveCounts.addLast(new long[]{now, count});
        }
        while (!liveCounts.isEmpty() && now - liveCounts.peekFirst()[0] > 60_000) liveCounts.removeFirst();
        if (ids != null && !ids.isBlank()) {
            liveSure.clear();
            for (String s : ids.split("\n")) if (!s.isBlank()) liveSure.add(s.strip());
            liveSureAt = now;
        }
    }

    /** The live viewer count (the highest in the last minute, so a dip doesn't empty seats); -1 = unknown. */
    public int liveViewerCount() {
        long now = System.currentTimeMillis();
        long best = -1;
        for (long[] c : liveCounts) if (now - c[0] <= 60_000) best = Math.max(best, c[1]);
        return (int) best;
    }

    /**
     * More soldiers in the stands than people watching: the ones quiet the longest get up and leave (they come back
     * with their next chat, like or gift). Never TikTok's listed top viewers, the host, or anyone active in the last
     * few minutes.
     */
    private void trimGhosts() {
        if (cfg.otherQuietMinutes > 0) for (Viewers.Viewer v : new ArrayList<>(big() ? bigViewers() : inStands())) {
            if (v.elsewhere().isEmpty() || v.lastSeen <= 0 || System.currentTimeMillis() - v.lastSeen < (long) (cfg.otherQuietMinutes * 60_000)) continue;
            if (ex.running(v) || !big() && (fighting(v) >= 0 || isNext(v) || onCard(v))) continue;
            leave(v);
        }
        if (!cfg.trimToLiveViewers || bridgeGap()) return;
        int live = liveViewerCount();
        if (live <= 0) return;
        int allowed = live + Math.max(0, cfg.liveViewerSlack);
        List<Viewers.Viewer> seated = new ArrayList<>(big() ? bigViewers() : inStands());
        seated.removeIf(v -> !v.elsewhere().isEmpty());
        int extra = seated.size() - allowed;
        if (extra <= 0) return;
        long now = System.currentTimeMillis();
        long keep = (long) (cfg.keepActiveMinutes * 60_000);
        boolean sureFresh = now - liveSureAt < 120_000;
        List<Viewers.Viewer> quiet = new ArrayList<>();
        for (Viewers.Viewer v : seated) {
            if (sureFresh && liveSure.contains(v.id)) continue;
            if (v.lastSeen > 0 && now - v.lastSeen < keep) continue;
            if (ex.running(v) || !big() && (fighting(v) >= 0 || isNext(v) || onCard(v))) continue;
            quiet.add(v);
        }
        quiet.sort(java.util.Comparator.<Viewers.Viewer>comparingInt(v -> v.afk ? 1 : 0).thenComparingLong(v -> v.lastSeen)); // who said they lurk goes last
        int n = Math.min(extra, Math.min(quiet.size(), 25));
        for (int i = 0; i < n; i++) leave(quiet.get(i));
        if (n > 0) ClayArena.LOGGER.info("Clay Arena: {} watching, {} in the stands: {} quiet soldiers left", live, seated.size(), n);
    }

    /** Since when the bridge has been sending viewer counts without a gap (0 = never). */
    private long liveSteadySince;

    /** While the bridge is gone, and just after, silence says nothing about who left. */
    private boolean bridgeGap() {
        long now = System.currentTimeMillis();
        return liveSteadySince > 0 && (liveCounts.isEmpty() || now - liveCounts.peekLast()[0] > 60_000
                || now - liveSteadySince < (long) (cfg.keepActiveMinutes * 60_000));
    }

    /** Has it anything the others could use? */
    private boolean carries(Viewers.Viewer v) {
        return (!v.weapon.isEmpty() && Gear.sticksIn(v.weapon, cfg) == 0) || v.sticks > 1 || !v.helmet.isEmpty() || !v.armor.isEmpty() || !v.legs.isEmpty()
                || !v.boots.isEmpty() || !v.shield.isEmpty() || v.tapBoost > 1 || v.giftHealth >= 1 || !v.kit.isEmpty() || v.galaxyAura
                || !v.scrolls.isEmpty() || !v.book.isEmpty() || !v.bag.isEmpty() || !v.found.isEmpty()
                || Math.max(0, v.carriedHealth - cfg.fighterMaxHealth) + v.bankedHealth >= 1;
    }

    /** A viewer leaves: their soldier gets up and walks out through the nearest door. */
    private void leave(Viewers.Viewer v) {
        if (ex.on()) { // nobody loses anything by leaving: it walks out with all it has, and that is saved
            ex.leave(v);
            if (v.saveKey != null) saveGoods(v);
            v.away = true;
            v.leftAt = System.currentTimeMillis();
            return;
        }
        // only who linked their soldier to Discord keeps everything; it is saved and waits for them
        boolean drops = cfg.dropOnLeave && carries(v) && !ClayArena.viewerStore().linked(v.saveKey);
        boolean keeps = carries(v) && !drops;
        if (rvb.on()) {
            int side = fighting(v);
            boolean onField = side >= 0 && duel != null && !duel.f[side].down;
            if (drops && rvb.viewers().contains(v)) give(v, onField ? "all" : "all arena", true); // from the stands it flies onto the field: nobody fetches things up there
            if (keeps && rvb.viewers().contains(v)) ClayArena.LOGGER.info("Clay Arena: {} leaves and keeps their gear (linked to Discord)", v.name);
            rvb.leave(v);
            v.away = true;
            v.leftAt = System.currentTimeMillis();
            return;
        }
        if (fighting(v) >= 0 || isNext(v) || onCard(v)) return; // the fights on the card will happen
        // whoever walks to the black gate leaves everything behind first, or it would go with them
        if (drops && (soldierOf(v) != null || gallery.has(v))) give(v, "all", true);
        if (keeps && soldierOf(v) != null) ClayArena.LOGGER.info("Clay Arena: {} leaves and keeps their gear (linked to Discord)", v.name);
        v.away = true;
        v.leftAt = System.currentTimeMillis();
        boolean figure = gallery.has(v);
        gallery.leave(v); // (a figure walks out by itself)
        if (figure) return;
        Mob m = standUp(v);
        if (m == null) return;
        if (walkMode()) walkTo(m, venue.nearestDoor(m.position()), 0.5, m::discard);
        else m.discard();
    }

    private void unseat(Viewers.Viewer v) {
        gallery.out(v);
        hands.back(v);
        Trip trip = trips.remove(v.id);
        if (trip != null && trip.item != null) claimed.remove(trip.item.getUUID());
        seatedViewer.remove(v.id);
        Integer idx = seatOf.remove(v.id);
        if (idx == null) return;
        UUID chair = seatVehicle.remove(idx);
        if (chair != null && level().getEntity(chair) instanceof Entity ce) ce.discard();
        UUID id = seatEntity.remove(idx);
        if (id != null) {
            Entity e = level().getEntity(id);
            if (e != null) {
                Crowd.forget(e);
                e.discard();
            }
        }
        v.seat = null;
    }

    private void clearStands() {
        if (!ex.on()) gallery.close();
        for (UUID id : seatEntity.values()) {
            Entity e = level().getEntity(id);
            if (e != null) {
                Crowd.forget(e);
                e.discard();
            }
        }
        for (UUID id : seatVehicle.values()) {
            Entity e = level().getEntity(id);
            if (e != null) e.discard();
        }
        seatVehicle.clear();
        seatedViewer.clear();
        trips.clear();
        claimed.clear();
        seatEntity.clear();
        seatOf.clear();
        for (Viewers.Viewer v : viewers.all()) v.seat = null;
        if (layout != null) {
            AABB box = new AABB(Vec3.atLowerCornerOf(layout.min()), Vec3.atLowerCornerOf(layout.max()).add(1, 1, 1));
            for (Entity e : level().getEntities((Entity) null, box, e -> e.getTags().contains(Soldiers.AUDIENCE_TAG) || e.getTags().contains(SEAT_TAG))) e.discard();
        }
    }

    // =====================================================================================================
    // what Red vs Blue needs from here

    private static final String[] RVB_CHATS = {"!follow", "!come", "!run", "!sit", "!hide", "!grab", "!dance", "!jump", "!wave", "!follow", "!dance", "!walk", "!get up", "!stand", "!clap", "!cheer"};

    /** The arena's own match and stands go away; everybody keeps what they have. */
    void clearFloor() {
        showcase.stop();
        card.clear();
        cardWon.setLength(0);
        cardAt = 0;
        nextIsCard = onFloorIsCard = false;
        nextAllVsOne = allVsOne = false;
        bars.remove();
        cancelled();
        clearWalking();
        if (duel != null) for (Duel.Fighter x : duel.f) x.mob.discard();
        duel = null;
        kingWanted = false;
        fighters[0] = fighters[1] = null;
        galaxiesAtBell.clear();
        clearStands();
        winner = -1;
        breakStart = 0;
        if (slowMoUntil > 0) server.tickRateManager().setTickRate(20f);
        slowMoUntil = 0;
        setPhase(Phase.IDLE);
    }

    /** The battle begins (or, with null, is over). */
    void battle(Duel d) {
        bars.remove();
        if (duel != null && d == null) for (Duel.Fighter x : duel.f) x.mob.discard();
        dots.clear();
        healed.clear();
        duel = d;
        winner = -1;
        setPhase(d == null ? Phase.IDLE : Phase.FIGHT);
        if (d != null) {
            d.live(true);
            bars.create(level(), d, cfg);
            bars.only(ex.on() ? ex::focused : rvb::focused);
            d.power = ex.on() ? ex::focused : rvb::focused;
        }
    }

    /** Somebody comes onto the field. first: scrolls and one-use abilities are good again. */
    Duel.Fighter enterBattle(Mob mob, Viewers.Viewer v, ChatFormatting color, int team, boolean first) {
        long now = server.getTickCount();
        Duel.Fighter x = Duel.fighter(mob, v, color, startHealth(v));
        x.team = team;
        v.carriedHealth = -1;
        v.bankedHealth = 0;
        v.nextCast = now + 20 + random.nextInt(60);
        int i = duel.join(x, now);
        if (first) {
            if (first) v.fights++;
            useKit(i);
        }
        if (v.galaxyAura) duel.galaxy(i);
        if (!v.bankedTiers.isEmpty() && duel.hasFoe(i)) applySaved(i);
        return x;
    }

    /** A new round: every scroll and one-use ability works once more. */
    void battleLoot(long t) {
        tickFightLoot(t);
        if (t % 40 == 3) battleTidy();
    }

    void celebrate(int rockets) { pendingFireworks = Math.min(60, pendingFireworks + rockets); }

    /** A soldier falls in the battle: all it has lies on the field, for whoever gets there, linked to Discord or not. */
    void collapse(Duel.Fighter x, Duel.Fighter by) {
        if (ex.on()) dropFound(x); // only what it found on this run
        else if (cfg.rvbDrops) {
            dropAll(x);
            Gear.holdStick(x.viewer, cfg);
        }
        x.mob.setHealth(0);
        Vec3 fall = x.blown.add(0, 0.12 + 0.25 * x.blown.length(), 0);
        level().getChunkSource().broadcastAndSend(x.mob, new net.minecraft.network.protocol.game.ClientboundSetEntityMotionPacket(x.mob.getId(), fall));
        x.mob.die(by == null ? x.mob.damageSources().magic() : x.mob.damageSources().mobAttack(by.mob));
        GuardNet.health(x.mob, -1, -1, 0);
        if (!ex.on() && !cfg.rvbDrops && floorItems().size() < Math.min(40, cfg.ffaMaxItems)) { // one loose stick to pick up: they make better ones (Gear.stickFor)
            ItemEntity stick = new ItemEntity(level(), x.mob.getX(), x.mob.getY() + 0.3, x.mob.getZ(), Gear.stickFor(1, cfg));
            stick.setPickUpDelay(10);
            level().addFreshEntity(stick);
        }
        x.viewer.carriedHealth = -1;
        if (!ex.on() || cfg.extractionDropAll) x.viewer.galaxyAura = false;
        x.viewer.streak = 0;
        if (x.viewer.saveKey != null) saveGoods(x.viewer); // what lies on the field is not theirs any more, not even after a crash
    }

    /** Extraction: a knockout costs what was found on this run, and nothing the soldier came in with. */
    private void dropFound(Duel.Fighter x) {
        Viewers.Viewer v = x.viewer;
        if (x.spared) { // hit by a test spell: a real viewer loses nothing by it
            x.spared = false;
            bringHome(v, "was hit by a test spell");
            return;
        }
        List<ItemStack> drops = new ArrayList<>(v.found);
        v.found.clear();
        v.run = null;
        Vec3 p = x.mob.position().add(0, x.mob.getBbHeight() * 0.6, 0);
        for (ItemStack s : drops) {
            ItemEntity it = new ItemEntity(level(), p.x, p.y, p.z, s);
            it.setDeltaMovement(random.nextGaussian() * 0.08, 0.18 + random.nextDouble() * 0.1, random.nextGaussian() * 0.08);
            it.setUnlimitedLifetime();
            it.setPickUpDelay(10);
            if (!v.id.startsWith("test:")) it.addTag(Extraction.REAL);
            level().addFreshEntity(it);
        }
        if (!drops.isEmpty()) ClayArena.LOGGER.info("Clay Arena extraction: {} is knocked out and drops {}", v.name, drops.stream().map(s -> s.getCount() + " " + s.getHoverName().getString()).toList());
        if (cfg.extractionDropAll) {
            dropAll(x);
            Gear.holdStick(v, cfg);
            return;
        }
        // nobody falls and leaves nothing: some of its health and a loose stick, as in the other modes (its own stays its own)
        double full = Math.max(x.maxHealth, x.peakHealth);
        List<ItemStack> pieces = new ArrayList<>(dyePile(Math.max(1, Math.max(0, cfg.deathHealDrop) * full), Math.min(3, dyes(v.roseHealth, full - cfg.fighterMaxHealth, cfg.fighterMaxHealth))));
        pieces.add(Gear.stickFor(1, cfg));
        burst(level(), p, pieces, false);
    }

    /** What was found on a run is theirs now: put on, used or kept. Nothing is lost, neither what they find no use for nor what it takes the place of. */
    void bringHome(Viewers.Viewer v, String why) {
        if (v.found.isEmpty()) return;
        List<ItemStack> all = new ArrayList<>(v.found);
        v.found.clear();
        v.run = null;
        for (ItemStack s : all) {
            if (s.isEmpty()) continue;
            if (v.bankedTiers.size() + s.getCount() > SAVED_MOST) {
                v.bag.add(s);
                continue;
            }
            if (!applyToken(v, s) && !takeSticks(v, s)) {
                if (Gear.kind(s) == Gear.Kind.OTHER) v.keep(s);
                else Gear.offer(v, s, cfg);
            }
        }
        refreshGear(v);
        if (v.saveKey != null) saveGoods(v);
        ClayArena.LOGGER.info("Clay Arena extraction: {} {} and keeps {}", v.name, why, all.stream().map(s -> s.getCount() + " " + s.getHoverName().getString()).toList());
    }

    /** Something for the field of Extraction: weapons, armor and shields up to iron, health, multipliers, sticks, now and then a book. Gifts stay the way to the really good things. */
    ItemStack find() {
        double k = random.nextDouble();
        GearPool.Tier tier = GearPool.Tier.at(Math.max(random.nextInt(4), random.nextInt(4))); // up to iron
        var slots = List.of(net.minecraft.world.entity.EquipmentSlot.HEAD, net.minecraft.world.entity.EquipmentSlot.CHEST, net.minecraft.world.entity.EquipmentSlot.LEGS, net.minecraft.world.entity.EquipmentSlot.FEET);
        if ((k -= cfg.extractionDropWeapons) < 0) return GearPool.weapon(cfg, random);
        if ((k -= cfg.extractionDropArmor) < 0) return GearPool.armor(null, tier, slots.get(random.nextInt(4)), cfg, random);
        if ((k -= cfg.extractionDropShields) < 0) return GearPool.shield(tier, cfg, random);
        double luck = random.nextDouble();
        if ((k -= cfg.extractionDropHealth) < 0) return token("overheal", luck < 0.6 ? 25 : luck < 0.9 ? 50 : 100, 0);
        if ((k -= cfg.extractionDropPower) < 0) return token("tap_boost", luck < 0.6 ? 1.1 : luck < 0.9 ? 1.25 : 1.5, 0);
        if ((k -= cfg.extractionDropBooks) < 0) return MagicGuard.randomBook(random);
        return Gear.stickFor(2 + random.nextInt(4), cfg);
    }

    /** How much a power piece adds to every tap, 0 = none. */
    static double powerIn(ItemStack s) {
        var cd = s.get(DataComponents.CUSTOM_DATA);
        if (cd == null) return 0;
        var tag = cd.copyTag();
        return tag.getString("clayarena_fx").equals("tap_boost") ? Math.max(0, Num.ok(tag.getDouble("amount"), 1) - 1) * s.getCount() : 0;
    }

    /** What lies on the field and wasn't lost by a real viewer: that much the mode has thrown in. */
    int looseFinds() {
        int n = 0;
        for (ItemEntity it : floorItems()) if (!it.getTags().contains(Extraction.REAL)) n++;
        return n;
    }

    /** It falls out of the sky onto this spot of the field. Whoever is on a run and picks it up has found it (pickUp). */
    ItemEntity dropFind(Vec3 p, ItemStack s) {
        ItemEntity it = new ItemEntity(level(), p.x, p.y + 7, p.z, s);
        it.setDeltaMovement(Vec3.ZERO);
        it.setUnlimitedLifetime();
        it.setPickUpDelay(10);
        level().addFreshEntity(it);
        level().sendParticles(ParticleTypes.FIREWORK, p.x, p.y + 7, p.z, 20, 0.2, 0.2, 0.2, 0.08);
        return it;
    }

    /** The battlefield never fills up with health and lone sticks. */
    void battleTidy() { tidyFloor(Math.max(20, cfg.rvbMaxItems), ex.on() ? "Extraction" : "Red vs Blue"); }

    /** Health and a single plain stick: the only things that may ever be cleared from the floor. Gear, power, abilities, scrolls and combined sticks came from gifts and always stay. */
    boolean clutter(ItemStack s) { return isOverheal(s) || s.is(Items.STICK) && Gear.sticksIn(s, cfg) == 1; }

    /** More than max things on the floor: the oldest clutter goes, whatever else lies there stays, however much it is. */
    private void tidyFloor(int max, String where) {
        List<ItemEntity> items = floorItems();
        for (ItemEntity it : items) it.setInvulnerable(true); // no fire, lava or blast burns what lies there
        int over = items.size() - max;
        if (over <= 0) return;
        List<ItemEntity> old = new ArrayList<>(items);
        old.removeIf(it -> !clutter(it.getItem()));
        old.sort(java.util.Comparator.comparingInt(it -> -it.tickCount));
        clearAway(old.subList(0, Math.min(over, old.size())), where + ", " + items.size() + " things on the floor");
    }

    /** Whatever the arena removes from a floor is in the log. */
    void clearAway(List<? extends Entity> gone, String why) {
        if (gone.isEmpty()) return;
        Map<String, Integer> what = new java.util.TreeMap<>();
        for (Entity e : gone) {
            if (e instanceof ItemEntity it) what.merge(it.getItem().getHoverName().getString(), it.getItem().getCount(), Integer::sum);
            e.discard();
        }
        ClayArena.LOGGER.info("Clay Arena: cleared from the floor ({}): {}", why, what);
    }

    /** Back in the gladiator arena: everybody who is still here takes a seat. */
    void seatEveryone() { for (Viewers.Viewer v : viewers.all()) seat(v); }

    // =====================================================================================================
    // the loop

    public void tick() {
        refreshSaved();
        if (big() && duel != null) duel.slowMoMs = 0; // somebody is always landing a big one: no slow motion for everyone
        if (duel != null && duel.slowMoMs > 0) {
            if (duel.impact) {
                slowMo(cfg.impactSlowMotion, duel.slowMoMs);
                impactSlow = true;
            } else if (slowMoUntil == 0 && (ffa == null || duel.standing() <= 4)) slowMo(cfg.momentSlowMotion, duel.slowMoMs); // critical hit / combo
            duel.slowMoMs = 0;
            duel.impact = false;
        }
        if (slowMoUntil > 0 && System.currentTimeMillis() >= slowMoUntil) {
            slowMoUntil = 0;
            server.tickRateManager().setTickRate(20f);
        }
        if (server.getTickCount() % 10 == 0) { // arena TVs: the clock, and who fights (the pair on the floor, or the next pair between rounds)
            boolean on = phase == Phase.INTRO || phase == Phase.FIGHT;
            String r = on && duel != null ? teamName(0) : nextTeamName(0), b = on && duel != null ? teamName(1) : nextTeamName(1);
            GuardNet.tvClock(phase.ordinal(), (int) secondsLeft(), r, b, winnerLine(), nextMode());
        }
        if (server.getTickCount() % 20 == 10) if (ex.on()) ex.tv(); else if (rvb.on()) rvb.tv(); else sendCard(); // queue TVs (diamond block)
        if (server.getTickCount() % 40 == 30) GuardNet.tvBoard(ex.on() ? ex.board() : rvb.on() ? rvb.board() : mvp.topWins(10), mvp.funStats()); // leaderboard TVs (gold block)
        if (server.getTickCount() % 20 == 15) LikeRecord.tick(cfg, party); // like tracker TVs (pink concrete)
        if (server.getTickCount() % 1200 == 50) rivals.tidy(cfg, System.currentTimeMillis());
        if (cfg.cameraFollow && !big()) aimCameras();
        stadium.tick(server.getTickCount());
        mvp.tick(viewers);
        banners.tick(server.getTickCount());
        if (server.getTickCount() % 600 == 11) mvp.save();
        if (!later.isEmpty() && server.getTickCount() % 4 == 0) later.remove(0).run();
        if (pendingFireworks > 0 && server.getTickCount() % 3 == 0 && center() != null) {
            pendingFireworks--;
            firework(level());
        }
        long now = server.getTickCount();
        if (!venueScanned && cfg.center != null) {
            venueScanned = true;
            if (cfg.rvbArenaBuilt > 0) rvb.floor.restore(level());
            if (cfg.extractionArenaBuilt > 0) ex.floor.restore(level());
            galaxyFloor.recover(level(), cfg); // a floor left as Galaxy glass by a restart goes back to terracotta
            rescan();
        }
        if (cfg.center != null) {
            galaxyFloor.tick(level(), cfg, now);
            versus.tick(now, phase == Phase.INTRO || phase == Phase.FIGHT);
        }
        if (now % 5 == 0) tickAuras(now);
        showcase.tick();
        stands.tick();
        bans.tick(now);
        emotes.tick();
        Dances.tick();
        tickDots(now);
        magic.tick(now);
        if (duel != null && !big() && phase == Phase.FIGHT && duel != bookFor) {
            bookFor = duel;
            if (random.nextDouble() < cfg.bookChance) dropBook();
        }
        god.tick();
        if (!big()) {
            tickWalks(now);
            tickPrep(now);
        }
        if (now % 200 == 100) trimGhosts();
        if (cfg.leaveAfterIdleMinutes > 0 && now % 200 == 0 && !bridgeGap()) {
            long cutoff = System.currentTimeMillis() - (long) (cfg.leaveAfterIdleMinutes * 60000);
            for (Viewers.Viewer v : new ArrayList<>(big() ? bigViewers() : inStands())) if (v.lastSeen > 0 && Math.max(v.lastSeen, liveSteadySince) < cutoff) leave(v);
        }
        if (!big()) {
            tickStands(now);
            tickMoods(now);
            tickFigures(now);
        }
        gallery.tick();
        tickStress(now);
        tickFullTest(now);
        rvb.tick();
        ex.tick();
        party.tick();
        hands.tick();
        if (big()) {
            bars.tick(duel, cfg);
            Crowd.tick(server, this);
            hud.update(this);
            return;
        }
        switch (phase) {
            case IDLE -> {
                if (rvb.building() || ex.building() || versus.building()) break;
                if (layout == null) break;
                tickPause();
                if (walkMode()) {
                    if (next[0] == null) {
                        if (kingWanted || viewers.queue(finished).size() >= 2) prepNext();
                    } else if (nextMob[0] != null && nextMob[1] != null && outgoing.isEmpty() && crewReady() && breakLeft() == 0) beginMatch();
                } else if (breakLeft() == 0 && viewers.queue(finished).size() >= 2) startNext();
            }
            case INTRO -> {
                if (!fightersValid()) abort("A fighter went missing");
                else if (entering) {
                    // the fighters walk in through the open gates
                    boolean all = true;
                    for (boolean b : inPlace) all &= b;
                    if (all || phaseMs() > cfg.entryMaxSeconds * 1000L) {
                        for (int i = 0; i < duel.f.length && i < inPlace.length; i++) {
                            if (inPlace[i]) continue;
                            Mob m = duel.f[i].mob;
                            walks.remove(m.getUUID());
                            Vec3 e = entrySpot(i);
                            m.teleportTo(e.x, e.y, e.z);
                        }
                        entering = false;
                        setPhase(Phase.INTRO); // the countdown starts once both are on the floor
                    }
                } else if (phaseMs() >= cfg.introSeconds * 1000L) {
                    if (walkMode()) venue.setOpen(level(), false); // the gates close behind them, before anything can happen
                    setPhase(Phase.FIGHT);
                    bell();
                    if (waves()) startWaves();
                    hud.title(server, "FIGHT!", ffa != null ? ffaTimed() ? "Most knockouts wins" : "The last one standing wins" : teamName(0) + " vs " + teamName(1));
                    level().playSound(null, BlockPos.containing(center()), SoundEvents.RAID_HORN.value(), SoundSource.AMBIENT, 1f, 1.2f);
                } else {
                    duel.tickIdle();
                }
            }
            case FIGHT -> {
                if (waves()) tickWaves(now);
                if (!fightersValid()) {
                    for (Duel.Fighter x : duel.f) if (!x.down && (!x.mob.isAlive() || x.mob.isRemoved()))
                        ClayArena.LOGGER.warn("Clay Arena: {} went missing at {}: health {}, alive {}, removed {}, by {}; the match is cancelled", x.viewer.name, x.mob.position(), x.mob.getHealth(), x.mob.isAlive(), x.mob.getRemovalReason(), x.mob.getLastDamageSource());
                    abort("A fighter went missing");
                    break;
                }
                duel.tick(server.getTickCount());
                if (!big()) ring.tick(duel, server.getTickCount());
                tickFightLoot(server.getTickCount());
                downed();
                if (ffa != null) {
                    ffaEnd(now);
                    break;
                }
                if (duel.winner >= 0) knockout(duel.winner);
                else if (!king && phaseMs() >= cfg.matchSeconds * 1000L) timeUp();
            }
            case RESULTS -> {
                if (waves()) seatFallen(false);
                if (winner >= 0 && duel != null && phaseMs() % 1000 < 60 && duel.f[winIdx].mob.isAlive()) {
                    pendingFireworks = Math.max(pendingFireworks, 1);
                }
                boolean swept = sweepFloor(now);
                if (duel != null && now % 4 == 0) duel.refreshLabels(); // picked-up Power Boosts show at once
                long ms = phaseMs();
                if (swept && ms >= resultsLength() * 1000L) finishMatch();
                else if (ms >= Math.max(resultsLength(), cfg.winnerCollectMaxSeconds) * 1000L) {
                    magnet();
                    finishMatch();
                }
            }
        }
        if (duel != null) bars.tick(duel, cfg);
        Crowd.tick(server, this);
        hud.update(this);
    }

    boolean idle() { return phase == Phase.IDLE; }

    private boolean fightersValid() { return duel != null && duel.bodiesValid(); }

    /** Takes the top two of the queue to the floor. */
    public String startNext() {
        if (rvb.on() || rvb.building()) return "Red vs Blue is on: press its button again to go back to the arena first";
        if (ex.on() || ex.building()) return "Extraction is on: press its button again to go back to the arena first";
        if (layout == null) return "Build the arena first: /arena setup";
        if (phase != Phase.IDLE) return "A match is already running";
        List<Viewers.Viewer> q = line();
        if (q.size() < 2 && next[0] == null) return "Need two viewers in the queue (have " + q.size() + ")";
        if (walkMode()) {
            if (next[0] != null && nextMob[0] != null && nextMob[1] != null && outgoing.isEmpty()) {
                beginMatch();
                return "Match " + finished + " starting";
            }
            prepNext();
            return next[0] == null ? "Need two viewers in the queue" : "Next fighters are on their way down: " + next[0].name + " vs " + next[1].name;
        }
        ServerLevel level = level();
        Duel.Fighter[] f = new Duel.Fighter[2];
        for (int i = 0; i < 2; i++) {
            Viewers.Viewer v = q.get(i);
            fighters[i] = v;
            unseat(v);
            Vec3 gate = i == 0 ? layout.redGate() : layout.blueGate();
            float yaw = i == 0 ? -90f : 90f;
            Mob mob = Soldiers.spawn(level, gate, yaw, v.material, cfg, v.name, COLORS[i], v);
            mob.setCanPickUpLoot(false);
            Crowd.fighter(mob);
            f[i] = Duel.fighter(mob, v, COLORS[i], startHealth(v));
            v.bankedHealth = 0;
        }
        duel = new Duel(cfg, center(), f[0], f[1], (text, color) -> feed.add(text, color == ChatFormatting.RED ? Feed.RED : Feed.BLUE),
                server.getTickCount());
        for (int i = 0; i < 2; i++) {
            Viewers.Viewer v = fighters[i];
            applySaved(i);
            if (v.galaxyAura) duel.galaxy(i);
            v.fights++;
        }
        winner = -1;
        bars.create(level, duel, cfg);
        setPhase(Phase.INTRO);
        hud.title(server, fighters[0].name + "  vs  " + fighters[1].name, fighters[0].material.replace('_', ' ') + " vs " + fighters[1].material.replace('_', ' '));
        feed.add("Match " + (finished + 1) + ": " + fighters[0].name + " (RED) vs " + fighters[1].name + " (BLUE)", Feed.GOLD);
        return "Match " + (finished + 1) + ": " + fighters[0].name + " vs " + fighters[1].name;
    }

    /** Team matches: a soldier knocked out while its team fights on drops its gear and falls. */
    private void downed() {
        if (duel == null) return;
        for (Duel.Fighter x : duel.f) {
            if (!x.down || x.downHandled) continue;
            x.downHandled = true;
            dropAll(x);
            if (x.viewer.saveKey != null) saveGoods(x.viewer); // its power is gone: not back after a crash either
            x.mob.setHealth(0);
            Duel.Fighter by = duel.f[duel.foeOf(duel.indexOf(x))];
            Duel.Fighter killer = x.lastFoe != null ? x.lastFoe : duel.f.length == 2 ? by : null;
            if (killer != null && killer != x) mvp.kill(killer.viewer);
            // the Physics Mod's ragdoll starts with the body's own speed on each screen: thrown the way of the last blow
            Vec3 fall = x.blown.add(0, 0.12 + 0.25 * x.blown.length(), 0);
            level().getChunkSource().broadcastAndSend(x.mob, new net.minecraft.network.protocol.game.ClientboundSetEntityMotionPacket(x.mob.getId(), fall));
            x.mob.die(x.mob.damageSources().mobAttack(by.mob));
            GuardNet.health(x.mob, -1, -1, 0);
            x.viewer.carriedHealth = -1;
            x.viewer.galaxyAura = false;
            x.viewer.streak = 0;
            if (ffa != null || (king && x.team == 1)) fell(x);
            // (King of the Castle: only the last of a wave, or it would be slow motion all the way)
            if (ffa == null && duel.winner < 0 && (!king || duel.standing(1) == 0)) slowMo(cfg.knockoutSlowMotion, cfg.knockoutSlowMotionMs / 2);
        }
    }

    /** The winning team's first soldier still standing (it sweeps the floor). */
    private int winIdx;

    private void knockout(int win) {
        winner = win;
        for (Duel.Fighter x : duel.f) if (x.team != win) x.down = true;
        downed();
        slowMo(cfg.knockoutSlowMotion, cfg.knockoutSlowMotionMs);
        declare(win, "KNOCKOUT!");
    }

    private void timeUp() {
        if (ffa != null) {
            ffaOver(ffaLeader());
            return;
        }
        double[] hp = new double[2], max = new double[2];
        for (Duel.Fighter x : duel.f) {
            if (x.down) continue;
            hp[x.team] += x.health;
            max[x.team] += x.maxHealth;
        }
        double r = max[0] > 0 ? hp[0] / max[0] : 0, b = max[1] > 0 ? hp[1] / max[1] : 0;
        int win = king && !duel.f[0].down ? 0 : r == b ? random.nextInt(2) : (r > b ? 0 : 1);
        winner = win;
        declare(win, "TIME! Decision:");
    }

    private void declare(int win, String how) {
        winIdx = win;
        for (int i = 0; i < duel.f.length; i++) {
            if (duel.f[i].team == win && !duel.f[i].down) {
                winIdx = i;
                break;
            }
        }
        int hits = 0, blocks = 0;
        for (Duel.Fighter x : duel.f) {
            if (king && x.team == 1 && x.down) continue; // beaten earlier: the win is for the challengers still standing
            if (x.team == win) {
                hits += x.hits;
                x.viewer.wins++;
                if (!x.down) x.viewer.streak++; // the victory aura grows with every win this soldier survives
            } else {
                blocks += x.blocks;
            }
        }
        // the winners are back at full health at once, so the red dye they pick up next is all overheal
        for (Duel.Fighter x : duel.f) {
            if (x.team != win || x.down || x.health >= x.maxHealth) continue;
            ClayArena.LOGGER.info("Clay Arena: {} wins with {} health, healed to {}", x.viewer.name, Math.round(x.health), Math.round(x.maxHealth));
            x.health = x.maxHealth;
        }
        mvp.matchDone(duel, win);
        // the rest counts from the end of the fight: a challenge right after losing doesn't put the same two on the next card
        if (duel.f.length == 2) rivals.settle(duel.f[0].viewer.id, duel.f[1].viewer.id, cfg, System.currentTimeMillis());
        Viewers.Viewer w = duel.f[winIdx].viewer;
        boolean team = duel.teamMatch();
        String who = team ? teamName(win) : w.name;
        if (king) kingOver(win);
        else if (ffa != null) ffaDeclared();
        else hud.title(server, how + " " + who + (team && !teamName(win).equals(w.name) ? " WIN" : " WINS"),
                teamName(1 - win) + " goes back to the stands");
        if (!waves()) feed.add(who + " win" + (who.equals(w.name) ? "s" : "") + " match " + (finished + 1) + "!" + (hits == 0 ? "" : " (" + hits + (hits == 1 ? " hit, " : " hits, ") + blocks + " blocked)"), feedColor(win)); // (won through a guard, by magic or a gift: "0 hits" looked wrong, 12-31)
        pendingFireworks = Math.min(60, pendingFireworks + 6);
        winTarget = null;
        winStuckSince = server.getTickCount();
        winBest = 1e9;
        if (pendingFloorItems() > 0) feed.add(w.name + " collects the loot from the floor...", Feed.GOLD);
        setPhase(Phase.RESULTS);
        breakStart = System.currentTimeMillis();
        if (waves()) dismissWave();
        cardDone(win);
        if (walkMode()) {
            venue.setOpen(level(), true); // the gates open for the way out and the next pair
            if (!allVsOne && !waves()) prepNext(); // after a crowd fight the next two may still be on the floor: a moment later
        }
    }

    private void finishMatch() {
        bars.remove();
        List<Viewers.Viewer> all = inMatch();
        Viewers.Viewer[] back = all.toArray(new Viewers.Viewer[0]);
        if (duel != null) {
            for (Duel.Fighter x : duel.f) {
                Viewers.Viewer lead = duel.f[1 - x.team].viewer; // the other side's leader
                x.viewer.lastOpponent = lead.id;
                // a callout is settled once they've fought
                for (Duel.Fighter y : duel.f) if (y.team != x.team && y.viewer.id.equals(x.viewer.calloutId)) x.viewer.calloutId = null;
            }
        }
        boolean walkOut = walkMode();
        if (waves()) seatFallen(true);
        for (int i = 0; duel != null && i < duel.f.length; i++) {
            Duel.Fighter me = duel.f[i];
            Mob m = me.mob;
            Crowd.forget(m);
            // nothing resets while the soldier lives: its health (overheal too) goes with it into the next fight
            if (back[i] != null) {
                if (m.isAlive() && me.health > 0 && !me.down) {
                    // healed back to full (overheal kept), plus lifesteal: a share of the other side's starting health
                    // (shared out over the team, so a 1v5 winner takes a share of all five)
                    double foes = 0, mates = 0;
                    String foeName = "";
                    for (Duel.Fighter y : duel.f) {
                        if (y.team == me.team) {
                            if (!y.down) mates++; // shared by the winners still standing
                        }
                        else {
                            foes += y.startHealth;
                            if (foeName.isEmpty()) foeName = y.viewer.name;
                        }
                    }
                    if (duel.teamMatch()) foeName = teamName(1 - me.team);
                    // replaced: no overheal for the win itself, the loser drops overheal pieces instead
                    double steal = 0 * foes / Math.max(1, mates);
                    back[i].carriedHealth = Math.max(me.health, cfg.fighterMaxHealth) + steal;
                    ClayArena.LOGGER.info("Clay Arena: {} wins, overheal +{} -> carries {}", back[i].name, Math.round(steal), Math.round(back[i].carriedHealth));
                    if (steal >= (duel.teamMatch() ? 5 : 1)) feed.add(back[i].name + " steals " + Math.round(steal) + " HP from " + foeName, feedColor(me.team));
                } else if (!waves() && fighting(back[i]) < 0) { // (King of the Castle and free-for-alls: done when it fell, it may have a new life since) // (a Galaxy can bring a fallen fighter back in: that new soldier lives on)
                    back[i].carriedHealth = -1;
                    back[i].galaxyAura = false; // the Galaxy aura lasts one life
                    back[i].streak = 0;         // and so does the victory aura
                }
            }
            if (walkOut && m.isAlive() && !m.isRemoved()) {
                // out through its gate to its waiting room, then back up to the stands through a corridor door
                final Viewers.Viewer v = back[i];
                outgoing.put(m.getUUID(), (long) server.getTickCount());
                if (v != null) outgoingBy.put(v.id, m); // still this viewer's soldier until it is back in the stands
                walkTo(m, venue.pads[me.team], 0.9, () -> {
                    outgoing.remove(m.getUUID());
                    if (v != null) outgoingBy.remove(v.id, m);
                    m.discard();
                    if (v != null) seat(v, true); // back out of the white concrete, then up to a seat
                });
                back[i] = null;
            } else {
                m.discard();
            }
        }
        clearStrays();
        landed.clear();
        healed.clear();
        finished++;
        // everyone vs one and the king's challengers: only the one had their turn, the crowd keeps its places;
        // a free-for-all is all crowd
        Viewers.Viewer one = (king || allVsOne) && duel != null ? duel.f[0].viewer : null;
        allVsOne = false;
        for (Viewers.Viewer v : all) {
            if (v == null || ffa != null || (one != null && v != one)) continue;
            viewers.rest(v, finished, cfg.restMatches); // power from likes carries over to their next fight
        }
        sinceKing = king ? 0 : sinceKing + 1;
        duel = null;
        clearKing();
        fighters[0] = fighters[1] = null;
        winner = -1;
        setPhase(Phase.IDLE);
        for (Viewers.Viewer v : back) if (v != null) seat(v);
    }

    private void abort(String why) {
        feed.add(why + ": match cancelled", Feed.GOLD);
        bars.remove();
        entering = false;
        onFloorIsCard = false; // the card's fight starts over
        if (duel != null) for (Duel.Fighter f : duel.f) f.mob.discard();
        Viewers.Viewer[] back = inMatch().toArray(new Viewers.Viewer[0]);
        cancelled();
        duel = null; // first: whoever is still in the gate goes back to a seat instead of into a fight that is over
        if (waves()) dismissWave();
        clearKing();
        fighters[0] = fighters[1] = null;
        setPhase(Phase.IDLE);
        for (Viewers.Viewer v : back) if (v != null) seat(v);
    }

    public String endNow() {
        if (rvb.on() || rvb.building()) return "Red vs Blue is on: press its button again to go back to the arena first";
        if (ex.on() || ex.building()) return "Extraction is on: press its button again to go back to the arena first";
        if (phase != Phase.INTRO && phase != Phase.FIGHT) return "No match running";
        if (ffa != null && ffaKills.isEmpty() && kingBeaten == 0) { // nothing decided yet: nobody wins it, and the card goes on with the next one
            if (onFloorIsCard) cardAt++;
            abort("Free-for-all stopped");
            return "Free-for-all stopped, nobody wins it";
        }
        if (phase == Phase.INTRO) setPhase(Phase.FIGHT);
        timeUp();
        return "Match ended";
    }

    public void reset() {
        party.reset();
        rvb.close();
        ex.close();
        showcase.stop();
        card.clear();
        cardWon.setLength(0);
        cardAt = 0;
        nextIsCard = onFloorIsCard = false;
        nextAllVsOne = allVsOne = false;
        bars.remove();
        clearWalking();
        cancelled();
        if (duel != null) for (Duel.Fighter f : duel.f) f.mob.discard();
        duel = null;
        kingWanted = false;
        sinceKing = 0;
        fighters[0] = fighters[1] = null;
        clearStands();
        clearFloorItems();
        saveGoods(true);
        viewers.clear();
        galaxiesAtBell.clear();
        finished = 0;
        winner = -1;
        pendingFireworks = 0;
        stressUntil = 0;
        stressCrowd.clear();
        fullUntil = 0;
        fullCrowd.clear();
        testCrowd.clear();
        later.clear();
        feed.clear();
        if (slowMoUntil > 0) server.tickRateManager().setTickRate(20f);
        slowMoUntil = 0;
        setPhase(Phase.IDLE);
    }

    public void cleanup() {
        party.close();
        LikeRecord.close();
        rvb.close();
        ex.close();
        showcase.stop();
        stadium.stop();
        mvp.save();
        if (cfg.center != null) galaxyFloor.revert(level(), cfg);
        versus.close();
        bars.remove();
        clearWalking();
        if (duel != null) for (Duel.Fighter f : duel.f) f.mob.discard();
        clearStands();
        if (slowMoUntil > 0) server.tickRateManager().setTickRate(20f);
    }

    private void clearStrays() {
        Vec3 c = center();
        if (c == null) return;
        AABB box = new AABB(c, c).inflate(cfg.ringRadius() + 2, 6, cfg.ringRadius() + 2);
        for (Entity e : level().getEntities((Entity) null, box, e -> e.getTags().contains(Soldiers.TAG) && !walks.containsKey(e.getUUID())
                && !outgoing.containsKey(e.getUUID()) && e != nextMob[0] && e != nextMob[1])) e.discard();
    }

    // =====================================================================================================
    // walking: in and out through the corridors, the waiting rooms and the gates

    private static final class Walk {
        final Mob mob;
        final Vec3 target;
        final double reach;
        final Runnable done;
        final long started;
        final Stuck stuck;

        Walk(Mob mob, Vec3 target, double reach, Runnable done, long t, int giveUpTicks) {
            this.mob = mob;
            this.target = target;
            this.reach = reach;
            this.done = done;
            this.started = t;
            this.stuck = new Stuck(mob.position(), t, giveUpTicks);
        }
    }

    /** Watches a walker: REPATH after a second without moving (and again every second), GIVE_UP after giveUpTicks. */
    static final class Stuck {
        static final int OK = 0, REPATH = 1, GIVE_UP = 2;
        Vec3 last;
        long since, lastRepath;
        final int giveUp;

        Stuck(Vec3 p, long t, int giveUp) {
            last = p;
            since = t;
            lastRepath = t;
            this.giveUp = giveUp;
        }

        void reset(Vec3 p, long t) {
            last = p;
            since = t;
            lastRepath = t;
        }

        int check(Mob m, long t) {
            if (m.position().distanceToSqr(last) > 0.25 * 0.25) {
                last = m.position();
                since = t;
                return OK;
            }
            if (t - since > giveUp) return GIVE_UP;
            if (t - since > 20 && t - lastRepath >= 20) {
                lastRepath = t;
                return REPATH;
            }
            return OK;
        }
    }

    /**
     * One tick of walking with real path finding (round corners, up stairs, through doorways). Close by, or when no path
     * is found, it steps straight; when stuck it drops the path, side-steps a little and asks for a fresh one.
     */
    private void navigate(Mob m, Vec3 target, double speed, long t, boolean repath) {
        // its place goes to the players every tick: with Epic Fight they put it there at once (LivingLerpMixin), so every third tick would be a jump
        if (cfg.epicFight && EpicFight.installed()) m.hasImpulse = true;
        double dx = target.x - m.getX(), dz = target.z - m.getZ(), dy = target.y - m.getY();
        double g = Math.sqrt(dx * dx + dz * dz);
        if (g < 1.2 && Math.abs(dy) < 0.6) {
            m.getNavigation().stop();
            walk(m, target, 0.08); // the last steps, straight
            return;
        }
        if (repath) {
            m.getNavigation().stop();
            // a small side-step off whatever corner it is caught on
            double a = random.nextDouble() * Math.PI * 2;
            m.move(MoverType.SELF, new Vec3(Math.cos(a) * 0.3, -0.08, Math.sin(a) * 0.3));
        }
        // vanilla refuses to plan a path for a mob that isn't flagged on the ground; a sideways
        // nudge clears that flag even while standing on a block, so set it back from the real floor
        if (!m.onGround() && !m.level().noBlockCollision(m, m.getBoundingBox().move(0, -0.06, 0))) m.setOnGround(true); // blocks only: looking at everybody around costs too much in a full stand
        PathNavigation nav = m.getNavigation();
        if (repath || nav.isDone() || (t + m.getId()) % 20 == 0) {
            Path p = nav.createPath(BlockPos.containing(target), 0);
            if (p != null && nav.moveTo(p, speed * Math.sqrt(Soldiers.pace()))) return; // (the ground speed grows with the square)
            if (!nav.isDone()) return;
            walk(m, target, 0.06); // no path at all: straight at it
        }
    }

    private void walkTo(Mob m, Vec3 target, double reach, Runnable done) {
        if (target == null) {
            done.run();
            return;
        }
        m.stopRiding();
        m.setNoAi(false);
        Soldiers.stripAi(m);
        Soldiers.attribute(m, Attributes.STEP_HEIGHT, 1.1);
        Soldiers.attribute(m, Attributes.FOLLOW_RANGE, 96);
        walks.put(m.getUUID(), new Walk(m, target, reach, done, server.getTickCount(), cfg.walkStuckTicks));
    }

    private void tickWalks(long t) {
        if (walks.isEmpty()) return;
        List<Runnable> done = new ArrayList<>();
        for (var it = walks.values().iterator(); it.hasNext(); ) {
            Walk w = it.next();
            Mob m = w.mob;
            if (m.isRemoved() || !m.isAlive()) {
                it.remove();
                continue;
            }
            if (Soldiers.hasGoals(m)) Soldiers.stripAi(m);
            double dx = w.target.x - m.getX(), dz = w.target.z - m.getZ(), dy = w.target.y - m.getY();
            double g = Math.sqrt(dx * dx + dz * dz);
            if (g < w.reach && Math.abs(dy) < 1.3) {
                m.getNavigation().stop();
                it.remove();
                done.add(w.done);
                continue;
            }
            // stuck = not moving at all (going round a corner is progress even if the straight line gets longer);
            // it looks for another way first and only hops to the spot as a last resort
            int s = w.stuck.check(m, t);
            if (s == Stuck.GIVE_UP || t - w.started > cfg.walkMaxSeconds * 20L) {
                Path dbg = m.getNavigation().createPath(BlockPos.containing(w.target), 0);
                ClayArena.LOGGER.info("Clay Arena: {} could not find a way from {} to {}; hopping there (path {}, speed {}, step {}, box {}x{})",
                        m.getName().getString(), m.position(), w.target,
                        dbg == null ? "none" : dbg.getNodeCount() + " nodes, reaches " + dbg.canReach() + ", ends " + dbg.getTarget().toShortString(),
                        m.getAttributeValue(Attributes.MOVEMENT_SPEED), m.maxUpStep(), m.getBbWidth(), m.getBbHeight());
                m.getNavigation().stop();
                m.teleportTo(w.target.x, w.target.y, w.target.z);
                it.remove();
                done.add(w.done);
                continue;
            }
            navigate(m, w.target, cfg.walkSpeed, t, s == Stuck.REPATH);
        }
        for (Runnable r : done) r.run();
    }

    /** The next two of the queue get up from their seats and head down to their wool (red, blue). */
    private void prepNext() {
        if (!walkMode() || next[0] != null) return;
        nextIsCard = false;
        List<List<Viewers.Viewer>> teams = kingTeams();
        if (teams == null) {
            if (kingWanted && duel != null) return; // the king is called once the floor is empty
            nextAllVsOne = false;
            teams = cardFight();
            if (teams == null) return;
            nextIsCard = true;
        }
        prepStart = server.getTickCount();
        for (int i = 0; i < 2; i++) {
            next[i] = teams.get(i).get(0);
            nextMob[i] = null;
            nextWalker[i] = null;
            nextCrew.get(i).clear();
            nextCrew.get(i).addAll(teams.get(i).subList(1, teams.get(i).size()));
        }
        // someone still walking out of the last fight turns around (no second soldier)
        for (List<Viewers.Viewer> team : teams) for (Viewers.Viewer v : team) {
            Mob out = outgoingBy.remove(v.id);
            if (out == null) continue;
            outgoing.remove(out.getUUID());
            dropWalker(out);
        }
        for (int i = 0; i < 2; i++) {
            final int side = i;
            Mob m = standUp(next[i]);
            if (m != null) {
                nextWalker[i] = m;
                walkTo(m, venue.fighterDoor(m.position()), 0.5, () -> { // down the back stairs to the white concrete
                    m.discard();
                    nextWalker[side] = null;
                    toPad(side);
                });
            } else {
                toPad(i);
            }
            for (Viewers.Viewer v : nextCrew.get(i)) callDown(v, side);
        }
        if (nextKing) {
            feed.add("KING OF THE CASTLE: " + next[0].name + " against the whole chat!", Feed.GOLD);
            return;
        }
        if (nextFfa != null) {
            feed.add("Up next: " + modeName(nextFfa) + "! " + (nextFfa.equals("ffa_gates") ? "New fighters every " + cfg.ffaGateSeconds + " seconds" : "Everyone against everyone"), Feed.GOLD);
            return;
        }
        String fmt = teams.get(0).size() + "v" + teams.get(1).size();
        feed.add("Up next" + (fmt.equals("1v1") ? "" : " (" + fmt + "!)") + ": " + nextTeamName(0) + " (RED) vs " + nextTeamName(1) + " (BLUE) - heading down", Feed.GOLD);
        if (!fmt.equals("1v1")) ClayArena.LOGGER.info("Clay Arena: team match {}: {} vs {}", fmt, names(teams.get(0)), names(teams.get(1)));
    }

    /** An extra gets up from its seat and walks down to its team's wool. */
    private void callDown(Viewers.Viewer v, int side) {
        Mob c = standUp(v);
        if (c == null) {
            crewToPad(v, side);
            return;
        }
        crewWalker.put(v.id, c);
        walkTo(c, venue.fighterDoor(c.position()), 0.5, () -> {
            c.discard();
            crewWalker.remove(v.id, c);
            crewToPad(v, side);
        });
    }

    private static String names(List<Viewers.Viewer> vs) {
        StringBuilder b = new StringBuilder();
        for (Viewers.Viewer v : vs) b.append(b.length() == 0 ? "" : ", ").append(v.name);
        return b.toString();
    }

    /** The next match is everyone vs one (for its title). */
    private boolean nextAllVsOne;
    /** The match on the floor is everyone vs one. */
    private boolean allVsOne;

    String modeName(String id) {
        return switch (id) {
            case "ffa_5" -> "FREE FOR ALL: " + times(cfg.ffaShortMinutes) + " MIN";
            case "ffa_15" -> "FREE FOR ALL: " + times(cfg.ffaLongMinutes) + " MIN";
            case "ffa_gates" -> "FREE FOR ALL: LAST ONE STANDING";
            case "mode_1v2", "mode_2v2", "mode_3v3", "mode_4v4", "mode_5v5" -> id.substring(5);
            case "king" -> "KING OF THE CASTLE";
            case "rvb" -> "RED VS BLUE";
            case Extraction.ID -> Extraction.NAME;
            default -> "EVERYONE VS 1";
        };
    }

    /**
     * A game mode button: every fight is that mode from now on, card after card, until another one is pressed. The
     * same one again, or the light blue one: back to the mixed card (1v1s and an event). What is on, or on its way down, is finished first.
     */
    public String wantMode(String id) {
        if (rvb.on() || rvb.building()) return "Red vs Blue is on: press its button again to go back to the arena first";
        if (ex.on() || ex.building()) return "Extraction is on: press its button again to go back to the arena first";
        if (!walkMode()) return "Game modes need the arena's doors, wool and gates";
        boolean off = id.isEmpty() || id.equals(cfg.cardMode);
        if (id.isEmpty() && cfg.cardMode.isEmpty() && !cfg.onlyOneVsOne) return "The fight cards are mixed already: 1v1s and a special event";
        cfg.cardMode = off ? "" : id;
        cfg.onlyOneVsOne = false;
        kingWanted = false;
        ConfigIO.save(cfg);
        redoCard();
        String said = off ? "Mixed fight cards again: 1v1s and a special event" : "ONLY " + modeName(id) + " from now on!";
        feed.add(said, Feed.GOLD);
        ClayArena.LOGGER.info("Clay Arena: every fight is {}", off ? "mixed again" : modeName(id));
        return said + (off ? "" : " (press it again, or RANDOM, for the mixed card)") + (duel != null || next[0] != null ? " This fight is finished first." : "");
    }

    /** What is left of the card goes, but for the fight that is on or on its way down; with a mode the new fights are up at once. */
    private void redoCard() {
        boolean busy = cardAt < card.size() && (nextIsCard || onFloorIsCard);
        List<Bout> keep = busy ? List.of(card.get(cardAt)) : List.of();
        card.clear();
        card.addAll(keep);
        cardAt = 0;
        if (busy && !cfg.cardMode.isEmpty()) modeBouts(pool());
        cardWon.setLength(0);
        cardWon.append("-".repeat(card.size()));
    }

    /**
     * Fills the card with fights of cfg.cardMode only. Fewer people than that needs: fewer fights; not even enough for one:
     * smaller teams (the streamer's mode stays on, and the next card is full size as soon as there are enough).
     */
    private void modeBouts(List<Viewers.Viewer> q) {
        String mode = cfg.cardMode;
        int most = Math.max(1, cfg.cardFights) - card.size();
        if (mode.startsWith("ffa")) {
            for (int i = 0; i < most; i++) card.add(new Bout(mode, List.of(), List.of(), false));
            return;
        }
        if (q.size() < 2) return;
        if (teamSize(mode) == 0) { // one against everybody: another one each time; the king is always one of the top gifters
            if (mode.equals("king")) q.sort(java.util.Comparator.comparingDouble((Viewers.Viewer v) -> -mvp.coins(v)));
            for (int i = 0, n = Math.min(most, Math.max(1, q.size() / 3)); i < n; i++) card.add(new Bout(mode, List.of(q.get(i)), List.of(), false));
            return;
        }
        int size = teamSize(mode);
        if (q.size() < size) {
            if (!card.isEmpty()) return; // the ones who are fighting now make the next card full
            size = q.size() == 3 ? 3 : q.size() / 2 * 2;
            mode = size == 2 ? "" : size == 3 ? "mode_1v2" : "mode_" + size / 2 + "v" + size / 2;
        }
        if (size == 2) {
            for (Matchmaker.Pick p : matchmaker().singles(soldiers(q), Math.min(most, q.size() / 2), sure(q, Math.min(most, q.size() / 2)))) pair(p, q);
            return;
        }
        for (int i = 0; i < most && (i + 1) * size <= q.size(); i++) {
            List<Viewers.Viewer> of = q.subList(i * size, (i + 1) * size);
            List<List<Viewers.Viewer>> t = size == 2 ? List.of(List.of(of.get(0)), List.of(of.get(1))) : sides(of);
            card.add(new Bout(mode, t.get(0), t.get(1), false));
        }
    }

    /** The light blue button: the mixed fight card, four 1v1s and an event drawn by cfg.modeOdds. */
    public String randomMode() { return wantMode(""); }

    /** An extra of a team match arrives on its team's wool (beside the leader). */
    private void crewToPad(Viewers.Viewer v, int team) {
        if (crewMob.containsKey(v.id) || !nextCrew.get(team).contains(v)) return;
        Vec3 p = venue.pads[team];
        Vec3 e = venue.entry[team];
        float yaw = (float) (Math.atan2(e.z - p.z, e.x - p.x) * 180 / Math.PI) - 90f;
        try {
            Mob mob = Soldiers.spawn(level(), p.add(random.nextGaussian() * 0.25, 0.9, random.nextGaussian() * 0.25), yaw, v.material, cfg, v.name, sideColor(team), v);
            mob.setCanPickUpLoot(false);
            Crowd.fighter(mob);
            crewMob.put(v.id, mob);
        } catch (RuntimeException ex) {
            ClayArena.LOGGER.warn("Clay Arena: could not bring {} to the wool: {}", v.name, ex.toString());
        }
    }

    /** Where fighter i of the match walks onto the floor: its team's entry, spread side by side in a team match. */
    private Vec3 entrySpot(int i) {
        int team = duel.f[i].team;
        Vec3 e = versus.ground(venue.entry[team]);
        if (!duel.teamMatch()) return e;
        int k = 0, n = 0;
        for (int j = 0; j < duel.f.length; j++) {
            if (duel.f[j].team != team) continue;
            if (j < i) k++;
            n++;
        }
        if (n <= 1) return e;
        Vec3 c = center();
        Vec3 in = c.subtract(e).multiply(1, 0, 1);
        if (in.lengthSqr() < 1e-6) return e;
        Vec3 side = new Vec3(-in.z, 0, in.x).normalize();
        Vec3 fwd = in.normalize();
        double spacing = 0.7;
        int perRow = 6; // a big crowd lines up in rows of 6, each row a step further onto the floor
        int row = k / perRow, col = k % perRow, inRow = Math.min(perRow, n - row * perRow);
        return versus.ground(venue.entry[team].add(side.scale((col - (inRow - 1) / 2.0) * spacing)).add(fwd.scale(row * spacing)));
    }

    /** A next fighter arrives on its wool (dropping in through the shaft above it). */
    private void toPad(int i) {
        Viewers.Viewer v = next[i];
        if (v == null || nextMob[i] != null) return;
        Vec3 p = venue.pads[i];
        Vec3 e = venue.entry[i];
        float yaw = (float) (Math.atan2(e.z - p.z, e.x - p.x) * 180 / Math.PI) - 90f;
        try {
            Mob mob = Soldiers.spawn(level(), p.add(0, 0.9, 0), yaw, v.material, cfg, v.name, sideColor(i), v);
            mob.setCanPickUpLoot(false);
            Crowd.fighter(mob);
            nextMob[i] = mob;
            level().playSound(null, BlockPos.containing(p), SoundEvents.ARMOR_EQUIP_IRON.value(), SoundSource.NEUTRAL, 0.6f, 1.2f);
        } catch (RuntimeException ex) {
            ClayArena.LOGGER.warn("Clay Arena: could not bring {} to the wool: {}", v.name, ex.toString());
        }
    }

    /** Keeps the next pair moving: late walkers are brought to the wool, lost ones replaced. */
    private void tickPrep(long t) {
        if (!outgoing.isEmpty()) {
            outgoing.entrySet().removeIf(en -> {
                Entity e = level().getEntity(en.getKey());
                if (e == null || e.isRemoved()) return true;
                if (t - en.getValue() > 1200) {
                    e.discard();
                    return true;
                }
                return false;
            });
        }
        if (next[0] == null && !waves()) return;
        for (int i = 0; i < 2; i++) {
            if (next[i] == null) continue;
            if (nextMob[i] != null && nextMob[i].isRemoved()) nextMob[i] = null;
            if (nextMob[i] != null) continue;
            if (nextWalker[i] != null && (nextWalker[i].isRemoved() || t - prepStart > cfg.prepMaxSeconds * 20L)) {
                walks.remove(nextWalker[i].getUUID());
                nextWalker[i].discard();
                nextWalker[i] = null;
            }
            if (nextWalker[i] == null) toPad(i);
        }
        for (int i = 0; i < 2; i++) {
            for (Viewers.Viewer v : nextCrew.get(i)) {
                Mob cm = crewMob.get(v.id);
                if (cm != null && cm.isRemoved()) crewMob.remove(v.id);
                if (crewMob.containsKey(v.id)) continue;
                Mob w = crewWalker.get(v.id);
                if (w != null && (w.isRemoved() || t - prepStart > cfg.prepMaxSeconds * 20L)) {
                    walks.remove(w.getUUID());
                    w.discard();
                    crewWalker.remove(v.id);
                    w = null;
                }
                if (w == null) crewToPad(v, i);
            }
        }
    }

    /** Every extra of the next team match is on its wool. */
    private boolean crewReady() {
        for (List<Viewers.Viewer> c : nextCrew) for (Viewers.Viewer v : c) if (!crewMob.containsKey(v.id)) return false;
        return true;
    }

    /** Both are on their wool and the last pair is gone: the gates open and they walk onto the floor. */
    private void beginMatch() {
        pauseEnds = 0; // (started by hand)
        ServerLevel level = level();
        List<Duel.Fighter> list = new ArrayList<>();
        List<Mob> mobs = new ArrayList<>();
        for (int i = 0; i < 2; i++) {
            fighters[i] = next[i];
            Duel.Fighter x = Duel.fighter(nextMob[i], next[i], sideColor(i), startHealth(next[i]));
            x.team = i;
            list.add(x);
            mobs.add(nextMob[i]);
            next[i].bankedHealth = 0;
        }
        for (int i = 0; i < 2; i++) {
            for (Viewers.Viewer v : nextCrew.get(i)) {
                Mob cm = crewMob.remove(v.id);
                if (cm == null || cm.isRemoved()) continue;
                Duel.Fighter x = Duel.fighter(cm, v, sideColor(i), startHealth(v));
                x.team = i;
                list.add(x);
                mobs.add(cm);
                v.bankedHealth = 0;
            }
            nextCrew.get(i).clear();
        }
        for (Mob w : crewWalker.values()) w.discard();
        crewWalker.clear();
        next[0] = next[1] = null;
        nextMob[0] = nextMob[1] = null;
        duel = new Duel(cfg, center(), list.toArray(new Duel.Fighter[0]), (text, color) -> feed.add(text, color == ChatFormatting.RED ? Feed.RED : color == ChatFormatting.WHITE ? Feed.NEUTRAL : Feed.BLUE),
                server.getTickCount());
        ffa = nextFfa;
        nextFfa = null;
        duel.ffa = ffa != null;
        for (int i = 0; i < duel.f.length; i++) {
            Viewers.Viewer v = duel.f[i].viewer;
            applySaved(i);
            if (v.galaxyAura) duel.galaxy(i);
            v.fights++;
        }
        winner = -1;
        bars.create(level, duel, cfg);
        venue.setOpen(level, true);
        entering = true;
        inPlace = new boolean[duel.f.length];
        for (int i = 0; i < duel.f.length; i++) {
            final int k = i;
            walkTo(mobs.get(i), entrySpot(i), 0.45, () -> inPlace[k] = true);
        }
        onFloorIsCard = nextIsCard;
        nextIsCard = false;
        king = nextKing;
        nextKing = false;
        duel.castle = king;
        setPhase(Phase.INTRO);
        if (ffa != null) {
            hud.title(server, modeName(ffa), ffaTimed() ? duel.f.length + " soldiers, everyone against everyone" : "New fighters every " + cfg.ffaGateSeconds + " seconds");
            feed.add("Match " + (finished + 1) + ": " + modeName(ffa) + "! " + (ffaTimed() ? "Most knockouts wins, the fallen come back" : "One life each, the last one standing wins"), Feed.GOLD);
            ClayArena.LOGGER.info("Clay Arena: free-for-all {} starts with {}: {}", ffa, duel.f.length, names(inMatch()));
            return;
        }
        if (king) {
            kingWanted = false;
            hud.title(server, "KING OF THE CASTLE", duel.f[0].viewer.name + " against the whole chat");
            feed.add("Match " + (finished + 1) + ": KING OF THE CASTLE! " + duel.f[0].viewer.name + " fights everyone until they fall", Feed.GOLD);
            return;
        }
        String fmt = duel.teamMatch() ? (duel.f.length - duel.standing(1)) + "v" + duel.standing(1) + ": " : "";
        allVsOne = nextAllVsOne;
        if (nextAllVsOne) {
            nextAllVsOne = false;
            hud.title(server, "EVERYONE VS " + duel.f[0].viewer.name, duel.standing(1) + " soldiers against one");
            feed.add("Match " + (finished + 1) + ": EVERYONE (" + duel.standing(1) + ") VS " + duel.f[0].viewer.name + "!", Feed.GOLD);
            return;
        }
        hud.title(server, fmt + teamName(0) + "  vs  " + teamName(1), duel.teamMatch() ? "TEAM MATCH" : fighters[0].material.replace('_', ' ') + " vs " + fighters[1].material.replace('_', ' '));
        feed.add("Match " + (finished + 1) + ": " + fmt + teamName(0) + " (RED) vs " + teamName(1) + " (BLUE)", Feed.GOLD);
    }

    // =====================================================================================================
    // King of the Castle: the viewer who gifted the most fights the whole chat until they die. Every
    // kingWaveSeconds the blue gate lets in the next round of challengers: one, then two, then three...

    /** Asked for: it starts as soon as the floor is free. */
    boolean kingWanted;
    /** The pair on its way down (next) is the king and the first challenger / the match on the floor is one. */
    private boolean nextKing, king;
    private int kingRound, kingBeaten, sinceKing;
    /** When the gate opens next, and when it last did (ms). */
    private long kingGateAt, kingOpenedAt;
    /** Challengers walking in through the open gate (they are in the fight once they stand on the floor). */
    private final Map<Viewers.Viewer, Mob> kingIn = new java.util.LinkedHashMap<>();
    /** Beaten challengers, first beaten first: they come back once everybody else had a go. */
    private final java.util.Set<Viewers.Viewer> kingFallen = new java.util.LinkedHashSet<>();
    /** When a beaten challenger's new soldier shows up in the stands (ms). */
    private final Map<Viewers.Viewer, Long> kingSeatAt = new HashMap<>();

    public boolean kingFight() { return king; }

    /** The king button and /arena king: King of the Castle is next (pressed again before it starts: never mind). */
    public String wantKing() {
        if (rvb.on() || rvb.building()) return "Red vs Blue is on: press its button again to go back to the arena first";
        if (ex.on() || ex.building()) return "Extraction is on: press its button again to go back to the arena first";
        if (king) return "King of the Castle is on: round " + kingRound;
        if (nextKing) return "The king is already on the way down";
        if (kingWanted) {
            kingWanted = false;
            feed.add("King of the Castle is off", Feed.GOLD);
            return "King of the Castle cancelled";
        }
        if (!walkMode()) return "King of the Castle needs the arena's doors, wool and gates";
        kingWanted = true;
        Viewers.Viewer top = topGifter();
        String who = top == null ? "the top gifter" : top.name;
        feed.add("Coming up: KING OF THE CASTLE! " + who + " against the whole chat", Feed.GOLD);
        return "King of the Castle " + (next[0] != null ? "after the next match" : duel != null ? "after this match" : "starts when two viewers are here")
                + ": " + who + (top == null ? "" : " (" + mvp.coins(top) + " coins)") + " is the king";
    }

    /** The viewer here with the most gift coins this stream; nobody gifted: the head of the line. */
    private Viewers.Viewer topGifter() {
        Viewers.Viewer top = null;
        for (Viewers.Viewer v : viewers.all()) {
            if (!v.away && !v.sitOut && mvp.coins(v) > 0 && (top == null || mvp.coins(v) > mvp.coins(top))) top = v;
        }
        if (top != null) return top;
        List<Viewers.Viewer> q = line();
        return q.isEmpty() ? null : q.get(0);
    }

    /** The king and the first challenger when King of the Castle is next, else null. */
    private List<List<Viewers.Viewer>> kingTeams() {
        if (!kingWanted && !cfg.onlyOneVsOne && cfg.cardMode.isEmpty() && cfg.kingEvery > 0 && sinceKing >= cfg.kingEvery && viewers.queue(finished, inMatchIds()).size() >= 4) wantKing();
        if (!kingWanted || duel != null) return null;
        Viewers.Viewer top = topGifter();
        if (top == null) return null;
        List<Viewers.Viewer> line = challengers(top);
        if (line.isEmpty()) return null;
        // their soldier is still walking out of the last fight: it starts the walk down from there
        Mob out = outgoingBy.remove(top.id);
        if (out != null) {
            outgoing.remove(out.getUUID());
            dropWalker(out);
        }
        nextKing = true;
        ClayArena.LOGGER.info("Clay Arena: King of the Castle: {} ({} coins) against everyone, {} first", top.name, mvp.coins(top), line.get(0).name);
        return List.of(List.of(top), List.of(line.get(0)));
    }

    /** Everyone who can go in against the king: the line, then whoever rests, then the beaten ones, first beaten first. */
    private List<Viewers.Viewer> challengers(Viewers.Viewer top) {
        java.util.Set<Viewers.Viewer> all = new java.util.LinkedHashSet<>(line());
        all.addAll(viewers.all());
        all.removeAll(kingFallen);
        all.addAll(kingFallen);
        all.removeIf(v -> v == top || v.away || v.sitOut || fighting(v) >= 0 || isNext(v) || kingSeatAt.containsKey(v) || walkingOut(v) != null);
        return new ArrayList<>(all);
    }

    /** The bell of a King of the Castle or a free-for-all: the first ones are in, the next round gets ready. */
    private void startWaves() {
        kingRound = 1;
        kingBeaten = 0;
        kingGateAt = System.currentTimeMillis() + gateSeconds() * 1000L;
        ffaKills.clear();
        ffaStartedAt = System.currentTimeMillis();
        ffaEndsAt = ffaStartedAt + Math.round(60000 * ("ffa_15".equals(ffa) ? cfg.ffaLongMinutes : cfg.ffaShortMinutes));
        callWave();
    }

    /** Calls the next round's challengers down to the blue wool (and fills it up when more people turn up). */
    private void callWave() {
        if (ffa != null) {
            callFfa();
            return;
        }
        List<Viewers.Viewer> crew = nextCrew.get(1);
        int want = Math.min(kingRound + 1, Math.max(1, cfg.kingMaxFoes) - duel.standing(1) - kingIn.size()) - crew.size();
        if (want <= 0) return;
        for (Viewers.Viewer v : challengers(duel.f[0].viewer)) {
            if (want-- <= 0) break;
            crew.add(v);
            callDown(v, 1);
        }
        prepStart = server.getTickCount();
    }

    private void tickWaves(long now) {
        // a challenger's soldier that vanished doesn't end the match
        for (Duel.Fighter x : duel.f) {
            if ((king && x.team == 0) || x.down || (x.mob.isAlive() && !x.mob.isRemoved())) continue;
            x.down = x.downHandled = true;
            fell(x);
        }
        seatFallen(false);
        long ms = System.currentTimeMillis();
        if (!kingIn.isEmpty() && ms - kingOpenedAt > cfg.entryMaxSeconds * 1000L) { // the last ones hop in, the gate has to close
            int k = 0;
            for (var e : new ArrayList<>(kingIn.entrySet())) {
                Mob m = e.getValue();
                walks.remove(m.getUUID());
                Vec3 p = waveSpot(k++, kingIn.size(), gateSide.getOrDefault(e.getKey(), 1));
                m.teleportTo(p.x, p.y, p.z);
                enter(e.getKey(), m);
            }
        }
        if (ms >= kingGateAt) openGate(ms);
        else if (now % 20 == 0) callWave();
    }

    /** The gate opens for the next round. */
    private void openGate(long ms) {
        kingGateAt = ms + gateSeconds() * 1000L;
        callWave();
        if (ffa != null) {
            openFfaGates(ms);
            return;
        }
        List<Viewers.Viewer> crew = new ArrayList<>(nextCrew.get(1));
        if (crew.isEmpty()) return; // everyone is on the floor already: the same round again at the next gate
        for (Viewers.Viewer v : crew) { // still on the stairs: straight to the wool
            if (crewMob.get(v.id) != null && !crewMob.get(v.id).isRemoved()) continue;
            crewMob.remove(v.id);
            dropWalker(crewWalker.remove(v.id));
            crewToPad(v, 1);
        }
        nextCrew.get(1).clear();
        kingRound++;
        kingOpenedAt = ms;
        venue.setOpen(level(), 1, true);
        int k = 0;
        for (Viewers.Viewer v : crew) {
            Mob m = crewMob.remove(v.id);
            if (m == null) continue;
            kingIn.put(v, m);
            walkTo(m, waveSpot(k++, crew.size(), 1), 0.45, () -> enter(v, m));
        }
        String many = kingIn.size() == 1 ? "1 challenger" : kingIn.size() + " challengers";
        hud.title(server, "ROUND " + kingRound, many + " storm" + (kingIn.size() == 1 ? "s" : "") + " the castle!");
        feed.add("ROUND " + kingRound + ": the gate opens for " + names(crew) + "!", Feed.BLUE);
        level().playSound(null, BlockPos.containing(center()), SoundEvents.RAID_HORN.value(), SoundSource.AMBIENT, 1f, 1f);
        ClayArena.LOGGER.info("Clay Arena: King of the Castle round {}: {} come in ({}), {} still standing, king {} at {} health", kingRound, kingIn.size(),
                names(crew), duel.standing(1), duel.f[0].viewer.name, Math.round(duel.f[0].health));
        callWave();
    }

    /** Where challenger k of a round of n walks to: rows of 6 just inside the gate. */
    private Vec3 waveSpot(int k, int n, int side) {
        Vec3 e = venue.entry[side];
        Vec3 in = center().subtract(e).multiply(1, 0, 1);
        if (n <= 1 || in.lengthSqr() < 1e-6) return e;
        Vec3 fwd = in.normalize(), across = new Vec3(-fwd.z, 0, fwd.x);
        int row = k / 6, col = k % 6, inRow = Math.min(6, n - row * 6);
        return e.add(across.scale((col - (inRow - 1) / 2.0) * 0.7)).add(fwd.scale(row * 0.7));
    }

    /** A challenger stands on the floor: from here on it is in the fight. */
    private void enter(Viewers.Viewer v, Mob m) {
        if (!kingIn.remove(v, m)) return;
        int side = ffa == null ? 1 : gateSide.getOrDefault(v, 1);
        gateSide.remove(v);
        if (!waves() || duel == null || m.isRemoved() || !m.isAlive()) {
            dropWalker(m);
            seat(v);
            return;
        }
        long now = server.getTickCount();
        Duel.Fighter x = Duel.fighter(m, v, sideColor(1), startHealth(v));
        x.team = side;
        int i = duel.join(x, now);
        boolean again = kingFallen.remove(v);
        v.bankedHealth = 0;
        if (ffa == null || !again) v.fights++;
        v.nextCast = now + 20 + random.nextInt(40);
        if (v.galaxyAura) duel.galaxy(i);
        if (canStrike()) {
            useKit(i);
            applySaved(i);
            if (king && !duel.f[0].viewer.bankedTiers.isEmpty()) applySaved(0); // what the king saved while the floor was empty
            for (int s = king ? 1 : 0; s < 2; s++) {
                if (fighters[s] != null && fighting(fighters[s]) >= 0) continue;
                fighters[s] = v;
                break;
            }
            if (kingIn.isEmpty()) for (int s = king ? 1 : 0; s < 2; s++) venue.setOpen(level(), s, false);
        }
    }

    /** A challenger is beaten: back to the stands for now, with a new soldier and the same place in the line. */
    private void fell(Duel.Fighter x) {
        if (ffa != null && x.lastFoe != null && x.lastFoe.viewer != x.viewer) {
            int n = ffaKills.merge(x.lastFoe.viewer, 1, Integer::sum);
            feed.add(x.lastFoe.viewer.name + " takes out " + x.viewer.name + " (" + knockouts(n) + ")", Feed.NEUTRAL);
        }
        kingBeaten++;
        kingFallen.remove(x.viewer);
        kingFallen.add(x.viewer);
        kingSeatAt.put(x.viewer, System.currentTimeMillis() + 4000);
        ClayArena.LOGGER.info("Clay Arena: {}: {} is beaten by {} ({} so far)", king ? "King of the Castle" : ffa, x.viewer.name, x.lastFoe == null ? "nobody" : x.lastFoe.viewer.name, kingBeaten);
    }

    private void seatFallen(boolean all) {
        long ms = System.currentTimeMillis();
        for (var e : new ArrayList<>(kingSeatAt.entrySet())) {
            if (!all && ms < e.getValue()) continue;
            kingSeatAt.remove(e.getKey());
            if (!all && ffaTimed() && phase == Phase.FIGHT && ffaRoom() > 0) { // straight back to a gate: there is room for them
                int side = ffaSide();
                nextCrew.get(side).add(e.getKey());
                crewToPad(e.getKey(), side);
                continue;
            }
            seat(e.getKey());
        }
    }

    /** The king's match is decided: the ones in the gate join their side, the ones on the wool go back to the stands. */
    private void dismissWave() {
        for (var e : new ArrayList<>(kingIn.entrySet())) {
            walks.remove(e.getValue().getUUID());
            enter(e.getKey(), e.getValue());
        }
        List<Viewers.Viewer> crew = new ArrayList<>(nextCrew.get(1));
        if (ffa != null) crew.addAll(nextCrew.get(0));
        for (List<Viewers.Viewer> c : nextCrew) c.clear();
        for (Viewers.Viewer v : crew) {
            dropWalker(crewMob.remove(v.id));
            dropWalker(crewWalker.remove(v.id));
            seat(v);
        }
    }

    private void kingOver(int win) {
        Duel.Fighter k = duel.f[0];
        String rounds = kingRound + " round" + (kingRound == 1 ? "" : "s"), beat = kingBeaten + " challenger" + (kingBeaten == 1 ? "" : "s");
        String by = k.lastBy == null ? "" : k.lastBy.viewer.name;
        if (win == 0) {
            hud.title(server, k.viewer.name + " KEEPS THE CASTLE", rounds + ", " + beat + " beaten");
            feed.add(k.viewer.name + " keeps the castle: " + rounds + ", " + beat + " beaten!", Feed.RED);
        } else {
            hud.title(server, "THE KING HAS FALLEN!", (by.isEmpty() ? "" : by + " takes down ") + k.viewer.name + (by.isEmpty() ? " lasted " : " after ") + rounds);
            feed.add("THE KING HAS FALLEN! " + (by.isEmpty() ? "" : by + " takes down ") + k.viewer.name + (by.isEmpty() ? " lasted " : " after ") + rounds + " and " + beat, Feed.BLUE);
        }
        ClayArena.LOGGER.info("Clay Arena: King of the Castle over: {} {} after {}, {} beaten{}", k.viewer.name, win == 0 ? "keeps the castle" : "falls",
                rounds, beat, by.isEmpty() ? "" : ", last blow by " + by);
    }

    /** The status bar during a King of the Castle, else null. */
    public String kingLine() {
        if (ex.on()) return "EXTRACTION  |  " + ex.line();
        if (rvb.on()) return "RED VS BLUE  |  " + rvb.line();
        if (ffa != null) return ffaLine();
        if (!king || duel == null || kingRound == 0) return null;
        long left = secondsLeft();
        return String.format("KING OF THE CASTLE: %s  |  round %d, %d beaten, %d standing  |  gate opens in %d:%02d for %d",
                duel.f[0].viewer.name, kingRound, kingBeaten, duel.standing(1), left / 60, left % 60, nextCrew.get(1).size());
    }

    private void clearKing() {
        for (Mob m : kingIn.values()) dropWalker(m);
        kingIn.clear();
        kingFallen.clear();
        kingSeatAt.clear();
        king = nextKing = false;
        kingRound = 0;
        ffa = nextFfa = null;
        gateSide.clear();
        ffaKills.clear();
    }

    // =====================================================================================================
    // Free-for-all: everyone against everyone. Two on a clock (5 and 15 minutes: the fallen come back in, most
    // knockouts wins) and one with the king's gates: two start, every 30 seconds more come in, one life each, the last one
    // standing wins. The gates, the rounds and the fallen are shared with King of the Castle.

    /** The free-for-all on its way down (next) / on the floor: ffa_5, ffa_15 or ffa_gates, null = none. */
    private String nextFfa, ffa;
    private long ffaStartedAt, ffaEndsAt;
    /** Knockouts in this free-for-all. */
    private final Map<Viewers.Viewer, Integer> ffaKills = new java.util.LinkedHashMap<>();
    /** Which gate someone walking in comes through. */
    private final Map<Viewers.Viewer, Integer> gateSide = new HashMap<>();

    /** The gates open during the match on the floor. */
    private boolean waves() { return king || ffa != null; }

    private boolean ffaTimed() { return ffa != null && !ffa.equals("ffa_gates"); }

    private int gateSeconds() { return king ? cfg.kingWaveSeconds : ffaTimed() ? Math.max(1, cfg.ffaBackSeconds) : cfg.ffaGateSeconds; }

    /** How long the clock on the status bar runs (seconds). */
    public int clockLength() { return ex.on() ? 1 : rvb.on() ? cfg.rvbRoundSeconds : ffaTimed() ? (int) ((ffaEndsAt - ffaStartedAt) / 1000) : gateSeconds(); }

    /** Red and blue, but nobody has a side in a free-for-all. */
    private ChatFormatting sideColor(int side) { return ffa != null || nextFfa != null ? ChatFormatting.WHITE : COLORS[side]; }

    private static String knockouts(int n) { return n + " knockout" + (n == 1 ? "" : "s"); }

    /** Everyone who starts a free-for-all, half at each gate; null = the floor isn't empty or there are not enough people yet. */
    private List<List<Viewers.Viewer>> ffaTeams(String mode, int least) {
        if (duel != null) return null;
        java.util.Set<Viewers.Viewer> all = new java.util.LinkedHashSet<>(line());
        all.addAll(viewers.all()); // whoever just fought is in it too
        all.removeIf(v -> v.away || v.sitOut);
        if (all.size() < least) return null;
        List<Viewers.Viewer> red = new ArrayList<>(), blue = new ArrayList<>();
        int most = mode.equals("ffa_gates") ? 2 : Math.max(2, cfg.ffaMaxFighters);
        for (Viewers.Viewer v : all) {
            if (red.size() + blue.size() >= most) break;
            (red.size() <= blue.size() ? red : blue).add(v);
        }
        nextFfa = mode;
        return List.of(red, blue);
    }

    /** Who can still come in: the line, then everyone else, on a clock also the fallen (first beaten first). */
    private List<Viewers.Viewer> ffaWaiting() {
        if (!ffaTimed() && System.currentTimeMillis() - ffaStartedAt > cfg.ffaGatesMaxMinutes * 60000L) return new ArrayList<>();
        java.util.Set<Viewers.Viewer> all = new java.util.LinkedHashSet<>(line());
        all.addAll(viewers.all());
        all.removeAll(kingFallen);
        if (ffaTimed()) all.addAll(kingFallen);
        all.removeIf(v -> v.away || v.sitOut || fighting(v) >= 0 || isNext(v) || kingSeatAt.containsKey(v) || walkingOut(v) != null);
        return new ArrayList<>(all);
    }

    private int ffaCrew() { return nextCrew.get(0).size() + nextCrew.get(1).size(); }

    private int ffaRoom() { return cfg.ffaMaxFighters - duel.standing() - kingIn.size() - ffaCrew(); }

    private int ffaSide() { return nextCrew.get(0).size() <= nextCrew.get(1).size() ? 0 : 1; }

    /** Calls the next ones down to the wool on both sides. */
    private void callFfa() {
        int want = ffaTimed() ? ffaRoom() : Math.min(ffaRoom(), kingRound - ffaCrew());
        if (want <= 0) return;
        for (Viewers.Viewer v : ffaWaiting()) {
            if (want-- <= 0) break;
            int side = ffaSide();
            nextCrew.get(side).add(v);
            callDown(v, side);
            prepStart = server.getTickCount();
        }
    }

    /** Both gates open for whoever is ready. */
    private void openFfaGates(long ms) {
        List<Viewers.Viewer> in = new ArrayList<>();
        for (int side = 0; side < 2; side++) {
            List<Viewers.Viewer> crew = nextCrew.get(side), go = new ArrayList<>();
            for (Viewers.Viewer v : new ArrayList<>(crew)) {
                Mob m = crewMob.get(v.id);
                if (m == null || m.isRemoved()) {
                    if (ffaTimed()) continue; // still on the stairs: the next gate is only seconds away
                    crewMob.remove(v.id);
                    dropWalker(crewWalker.remove(v.id));
                    crewToPad(v, side);
                }
                go.add(v);
            }
            crew.removeAll(go);
            if (go.isEmpty()) continue;
            venue.setOpen(level(), side, true);
            int k = 0;
            for (Viewers.Viewer v : go) {
                Mob m = crewMob.remove(v.id);
                if (m == null) continue;
                kingIn.put(v, m);
                gateSide.put(v, side);
                in.add(v);
                walkTo(m, waveSpot(k++, go.size(), side), 0.45, () -> enter(v, m));
            }
        }
        if (in.isEmpty()) return;
        kingOpenedAt = ms;
        kingRound++;
        ClayArena.LOGGER.info("Clay Arena: free-for-all {} gate {}: {} come in ({}), {} standing", ffa, kingRound, in.size(), names(in), duel.standing());
        if (!ffaTimed()) {
            hud.title(server, "ROUND " + kingRound, (in.size() == 1 ? "1 more joins" : in.size() + " more join") + " the free-for-all!");
            feed.add("ROUND " + kingRound + ": the gates open for " + names(in) + "!", Feed.GOLD);
            level().playSound(null, BlockPos.containing(center()), SoundEvents.RAID_HORN.value(), SoundSource.AMBIENT, 1f, 1f);
        }
        callWave();
    }

    /** Is the free-for-all decided? Also keeps the floor from filling up with what the fallen drop. */
    private void ffaEnd(long now) {
        if (now % 40 == 0) {
            tidyFloor(cfg.ffaMaxItems, "free-for-all");
        }
        if (ffaTimed()) {
            if (System.currentTimeMillis() >= ffaEndsAt) ffaOver(ffaLeader());
            return;
        }
        if (duel.standing() > 1 || !kingIn.isEmpty() || ffaCrew() > 0 || !ffaWaiting().isEmpty()) return;
        Viewers.Viewer last = null;
        for (Duel.Fighter x : duel.f) if (!x.down) last = x.viewer;
        if (last == null) for (Viewers.Viewer v : kingFallen) last = v; // both went down at once: whoever fell last
        slowMo(cfg.knockoutSlowMotion, cfg.knockoutSlowMotionMs);
        ffaOver(last);
    }

    /** Most knockouts first; the same: whoever still stands, then the most health. */
    private List<Viewers.Viewer> ffaRanking() {
        List<Viewers.Viewer> l = new ArrayList<>();
        for (Viewers.Viewer v : inMatch()) if (!l.contains(v)) l.add(v);
        Map<Viewers.Viewer, Double> health = new HashMap<>();
        for (Duel.Fighter x : duel.f) if (!x.down) health.put(x.viewer, x.health);
        l.sort(java.util.Comparator.comparingInt((Viewers.Viewer v) -> -ffaKills.getOrDefault(v, 0))
                .thenComparingDouble(v -> -health.getOrDefault(v, -1.0)));
        return l;
    }

    private Viewers.Viewer ffaLeader() {
        List<Viewers.Viewer> l = ffaRanking();
        if (!ffaTimed()) for (Viewers.Viewer v : l) if (fighting(v) >= 0) return v; // stopped early: only someone still in it
        return l.get(0);
    }

    /** The first three, for the titles and the status bar. */
    private String ffaTop(int from) {
        StringBuilder b = new StringBuilder();
        List<Viewers.Viewer> l = ffaRanking();
        for (int i = from; i < 3 && i < l.size(); i++) {
            int n = ffaKills.getOrDefault(l.get(i), 0);
            if (n > 0) b.append(b.isEmpty() ? "" : "   ").append(i + 1).append(". ").append(l.get(i).name).append(" ").append(n);
        }
        return b.toString();
    }

    /** It is decided: from here on it is the winner (red, first in the list) against everyone else, like any other match. */
    private void ffaOver(Viewers.Viewer first) {
        int at = 0;
        for (int i = 0; i < duel.f.length; i++) if (duel.f[i].viewer == first && (!duel.f[i].down || duel.f[at].viewer != first)) at = i;
        Duel.Fighter w = duel.f[at];
        duel.f[at] = duel.f[0];
        duel.f[0] = w;
        for (Duel.Fighter x : duel.f) x.team = x == w ? 0 : 1;
        gateSide.clear();
        fighters[0] = first;
        winner = duel.winner = 0;
        declare(0, "");
    }

    private void ffaDeclared() {
        Viewers.Viewer w = duel.f[0].viewer;
        int n = ffaKills.getOrDefault(w, 0);
        String others = ffaTop(1);
        if (ffaTimed()) hud.title(server, w.name + " WINS THE FREE FOR ALL", knockouts(n) + (others.isEmpty() ? "" : "   " + others));
        else hud.title(server, w.name + " IS THE LAST ONE STANDING", knockouts(n) + ", " + kingBeaten + " fell");
        feed.add(w.name + " wins the free-for-all with " + knockouts(n) + "!", Feed.GOLD);
        ClayArena.LOGGER.info("Clay Arena: free-for-all {} over: {} wins with {}, {} fell, standing {}, top {}", ffa, w.name, knockouts(n), kingBeaten, duel.standing(), ffaTop(0));
    }

    private String ffaLine() {
        if (duel == null || kingRound == 0 || phase != Phase.FIGHT) return null;
        long left = secondsLeft();
        String top = ffaTop(0);
        return ffaTimed() ? String.format("FREE FOR ALL  %d:%02d  |  %d fighting  |  %s", left / 60, left % 60, duel.standing(), top.isEmpty() ? "most knockouts wins" : top)
                : String.format("FREE FOR ALL  |  %d standing, %d out  |  %s%s", duel.standing(), kingBeaten,
                ffaCrew() == 0 ? "last one standing wins" : String.format("gates open in %d:%02d for %d", left / 60, left % 60, ffaCrew()), top.isEmpty() ? "" : "  |  " + top);
    }

    /** The white button: the fight cards are strictly 1v1s until it is pressed again. */
    public String onlyOneVsOne() {
        cfg.onlyOneVsOne = !cfg.onlyOneVsOne;
        ConfigIO.save(cfg);
        if (cfg.onlyOneVsOne) {
            kingWanted = false;
            if (!cfg.cardMode.isEmpty()) {
                cfg.cardMode = "";
                ConfigIO.save(cfg);
                redoCard();
            }
            // the card that is up loses its event, unless that is already on
            int last = card.size() - 1;
            if (last >= cardAt && !card.get(last).mode.isEmpty() && !(last == cardAt && (nextIsCard || onFloorIsCard))) {
                card.remove(last);
                if (last < cardWon.length()) cardWon.setLength(last);
            }
        }
        feed.add(cfg.onlyOneVsOne ? "1v1s ONLY: no special events" : "Special events are back, from the next fight card on", Feed.GOLD);
        ClayArena.LOGGER.info("Clay Arena: 1v1s only {}", cfg.onlyOneVsOne ? "on" : "off");
        return cfg.onlyOneVsOne ? "1v1s only: ON (press again to bring the special events back)" : "1v1s only: OFF, special events are back from the next card on";
    }

    private void clearWalking() {
        for (Walk w : walks.values()) if (w.mob.getTags().contains(Soldiers.TAG)) w.mob.discard();
        walks.clear();
        for (int i = 0; i < 2; i++) {
            if (nextMob[i] != null) nextMob[i].discard();
            if (nextWalker[i] != null) nextWalker[i].discard();
            nextMob[i] = nextWalker[i] = null;
            next[i] = null;
            nextCrew.get(i).clear();
        }
        for (Mob m : crewMob.values()) m.discard();
        for (Mob m : crewWalker.values()) m.discard();
        crewMob.clear();
        crewWalker.clear();
        for (UUID id : outgoing.keySet()) {
            Entity e = level().getEntity(id);
            if (e != null) e.discard();
        }
        outgoing.clear();
        outgoingBy.clear();
        entering = false;
        clearKing();
        if (venue != null) venue.setOpen(level(), false);
    }

    /** Reads the streamer's stands, doors, waiting rooms and gates from the world. */
    public String rescan() {
        if (cfg.center == null) return "Build the arena first: /arena setup";
        if (!seatOf.isEmpty()) clearStands();
        venue = Venue.scan(level(), ringPos(), cfg.ringRadius(), cfg);
        venueScanned = true;
        if (venue.walkable() && phase != Phase.FIGHT) venue.setOpen(level(), false);
        ConfigIO.save(cfg);
        String d = venue.describe();
        ClayArena.LOGGER.info("Clay Arena venue: {}", d);
        return "Venue: " + d + (venue.walkable() ? "" : " (walk-in off: needs corridor doors, both wool pads and both gates)");
    }

    // =====================================================================================================
    // gear on the ground: the stands fetch what is dropped to them, the winner sweeps the floor

    private static final class Trip {
        final Viewers.Viewer v;
        final Mob mob;
        final int seat;
        final Vec3 home;
        final float yaw;
        ItemEntity item;
        Stuck stuck;
        boolean returning;
        double best = 1e9;
        long stuckSince;

        Trip(Viewers.Viewer v, Mob mob, int seat, Vec3 home, float yaw) {
            this.v = v;
            this.mob = mob;
            this.seat = seat;
            this.home = home;
            this.yaw = yaw;
        }
    }

    private boolean onFloor(Vec3 p) {
        Vec3 c = center();
        double dx = p.x - c.x, dz = p.z - c.z;
        return dx * dx + dz * dz <= (radius() + 0.5) * (radius() + 0.5) && p.y < c.y + (hills() ? 4 : 1.2) && p.y > c.y - 3;
    }

    /** The whole venue: floor, stands and corridors (the same box the venue scan reads). */
    private AABB arenaBox() {
        if (big()) return AABB.ofSize(center(), 2 * radius() + 2, 14, 2 * radius() + 2);
        BlockPos c = ringPos();
        int h = cfg.ringRadius() + 22;
        return new AABB(c.getX() - h, c.getY() - 6, c.getZ() - h, c.getX() + h + 1, c.getY() + 20, c.getZ() + h + 1);
    }

    /** every purple wool under/around the arena becomes end portal, a starfield seen through the Galaxy glass. */
    private void starryUnderfloor() {
        ServerLevel level = level();
        BlockPos c = base();
        int h = cfg.radius + 22, n = 0;
        BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos();
        for (int y = c.getY() - 24; y <= c.getY() + 20; y++)
            for (int x = c.getX() - h; x <= c.getX() + h; x++)
                for (int z = c.getZ() - h; z <= c.getZ() + h; z++) {
                    p.set(x, y, z);
                    if (level.getBlockState(p).is(net.minecraft.world.level.block.Blocks.PURPLE_WOOL)) {
                        level.setBlock(p, net.minecraft.world.level.block.Blocks.END_PORTAL.defaultBlockState(), 2);
                        n++;
                    }
                }
        if (n > 0) ClayArena.LOGGER.info("Clay Arena: {} purple wool blocks turned into end portal (starfield under the floor)", n);
    }

    /** The arena centre sits on the fighting floor: moves it down (or up) onto the first solid block under it. */
    private void fixCenter() {
        ServerLevel level = level();
        BlockPos c = base();
        BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos(c.getX(), c.getY(), c.getZ());
        int y = c.getY();
        if (level.getBlockState(p).getCollisionShape(level, p).isEmpty()) {
            for (int dy = 1; dy <= 12; dy++) {
                p.setY(c.getY() - dy);
                if (!level.getBlockState(p).getCollisionShape(level, p).isEmpty()) { y = c.getY() - dy + 1; break; }
            }
        } else {
            for (int dy = 1; dy <= 6; dy++) {
                p.setY(c.getY() + dy);
                if (level.getBlockState(p).getCollisionShape(level, p).isEmpty()) { y = c.getY() + dy; break; }
            }
        }
        if (y != c.getY()) {
            ClayArena.LOGGER.info("Clay Arena: arena centre moved onto the fighting floor (y {} -> {})", c.getY(), y);
            cfg.center = new int[]{c.getX(), y, c.getZ()};
            ConfigIO.save(cfg);
            relayout();
        }
    }

    private List<ItemEntity> floorItems() {
        List<ItemEntity> out = new ArrayList<>();
        if (layout == null) return out;
        for (ItemEntity it : level().getEntitiesOfClass(ItemEntity.class, arenaBox())) if (it.isAlive() && onFloor(it.position())) out.add(it);
        return out;
    }

    int pendingFloorItems() { return floorItems().size(); }

    private void tickStands(long t) {
        if (layout == null || center() == null) return;
        ServerLevel level = level();
        if (t % 200 == 0) givenBy.keySet().removeIf(id -> !(level.getEntity(id) instanceof ItemEntity ie) || !ie.isAlive());
        if (t % 10 == 0) {
            for (ItemEntity it : level.getEntitiesOfClass(ItemEntity.class, arenaBox())) {
                it.setUnlimitedLifetime(); // nothing dropped for the soldiers may vanish
                it.setInvulnerable(true); // not in fire or lava either
                if (!it.isAlive() || onFloor(it.position()) || claimed.contains(it.getUUID())
                        || (!it.onGround() && Math.abs(it.getDeltaMovement().y) > 0.02)) continue; // wait until it has landed
                startTrip(level, it, t);
            }
        }
        trips.values().removeIf(tr -> stepTrip(tr, t));
    }

    private void startTrip(ServerLevel level, ItemEntity it, long t) {
        Viewers.Viewer best = null;
        Mob bestMob = null;
        int bestSeat = -1;
        double bd = Double.MAX_VALUE;
        String giver = givenBy.get(it.getUUID());
        for (Map.Entry<String, Integer> e : seatOf.entrySet()) {
            if (trips.containsKey(e.getKey()) || e.getKey().equals(giver) || stands.up(seatedViewer.get(e.getKey())) || noRoom(seatedViewer.get(e.getKey()), it)) continue;
            UUID id = seatEntity.get(e.getValue());
            if (id == null || walks.containsKey(id) || !(level.getEntity(id) instanceof Mob m)) continue;
            double d = m.distanceToSqr(it);
            if (d < bd) {
                bd = d;
                best = seatedViewer.get(e.getKey());
                bestMob = m;
                bestSeat = e.getValue();
            }
        }
        if (best == null) return;
        Vec3 home = seats().get(bestSeat);
        Trip tr = new Trip(best, bestMob, bestSeat, home, bestMob.getYRot());
        tr.item = it;
        tr.stuckSince = t;
        claimed.add(it.getUUID());
        bestMob.stopRiding();
        bestMob.teleportTo(home.x, home.y, home.z);
        bestMob.setNoAi(false);
        Soldiers.attribute(bestMob, Attributes.STEP_HEIGHT, 1.1);
        trips.put(best.id, tr);
    }

    /** One tick of a stand soldier's errand. True when it is back in its seat. */
    private boolean stepTrip(Trip tr, long t) {
        Mob m = tr.mob;
        if (m.isRemoved()) {
            if (tr.item != null) claimed.remove(tr.item.getUUID());
            return true;
        }
        if (Soldiers.hasGoals(m)) Soldiers.stripAi(m);
        if (!tr.returning && (tr.item == null || !tr.item.isAlive())) nextItem(tr, t);
        Vec3 target = tr.returning ? tr.home : tr.item.position();
        boolean arrived = near(m, target);
        if (!arrived) {
            if (tr.stuck == null) tr.stuck = new Stuck(m.position(), t, cfg.collectStuckTicks);
            int s = tr.stuck.check(m, t);
            if (s == Stuck.GIVE_UP) {
                m.getNavigation().stop();
                m.teleportTo(target.x, target.y, target.z);
                arrived = true;
            } else {
                navigate(m, target, cfg.walkSpeed * 1.2, t, s == Stuck.REPATH);
            }
        }
        if (arrived) {
            m.getNavigation().stop();
            tr.stuck = null;
        }
        if (!arrived) return false;
        if (!tr.returning) {
            pickUp(tr.v, m, tr.item);
            claimed.remove(tr.item.getUUID());
            nextItem(tr, t);
            return false;
        }
        // home: sit back down
        m.teleportTo(tr.home.x, tr.home.y, tr.home.z);
        m.setDeltaMovement(Vec3.ZERO);
        m.setNoAi(true);
        m.setYRot(tr.yaw);
        m.setYBodyRot(tr.yaw);
        m.setYHeadRot(tr.yaw);
        UUID chair = seatVehicle.get(tr.seat);
        if (chair != null && level().getEntity(chair) instanceof Entity ce) m.startRiding(ce, true);
        return true;
    }

    /** The closest unclaimed item in the stands, else head home. */
    private void nextItem(Trip tr, long t) {
        ItemEntity best = null;
        double bd = 36;
        for (ItemEntity it : level().getEntitiesOfClass(ItemEntity.class, arenaBox())) {
            if (!it.isAlive() || onFloor(it.position()) || claimed.contains(it.getUUID()) || noRoom(tr.v, it)) continue;
            double d = it.distanceToSqr(tr.mob);
            if (d < bd) {
                bd = d;
                best = it;
            }
        }
        tr.item = best;
        tr.returning = best == null;
        if (best != null) claimed.add(best.getUUID());
        tr.best = 1e9;
        tr.stuckSince = t;
    }

    /** Close enough to pick something up / sit down. */
    private static boolean near(Mob m, Vec3 target) {
        double dx = target.x - m.getX(), dz = target.z - m.getZ();
        double reach = Math.max(0.35, m.getBbWidth());
        return dx * dx + dz * dz < reach * reach && Math.abs(target.y - m.getY()) < 1.0;
    }

    /** Steps a soldier toward a spot (it steps up blocks on its own). True once it is there. */
    private static boolean walk(Mob m, Vec3 target, double speed) {
        Vec3 d = new Vec3(target.x - m.getX(), 0, target.z - m.getZ());
        double g = d.length();
        double reach = Math.max(0.3, m.getBbWidth());
        if (g < reach && Math.abs(target.y - m.getY()) < 1.0) return true;
        if (g > 1e-4) {
            float yaw = (float) (Mth.atan2(d.z, d.x) * Mth.RAD_TO_DEG) - 90f;
            m.setYRot(yaw);
            m.setYBodyRot(yaw);
            m.setYHeadRot(yaw);
            // a touch of downward push keeps it on the floor, so it can step up onto stairs and slabs
            m.move(MoverType.SELF, d.scale(Math.min(speed * Soldiers.pace(), g) / g).add(0, -0.08, 0));
        }
        return false;
    }

    /** Takes an item: better gear is equipped, everything else is kept as loot. */
    /** Effect tokens: a buff that dropped off a fallen soldier, as a glinting item. type -> item, label. */
    private static final Map<String, Object[]> TOKENS = Map.of(
            "speed", new Object[]{Items.FEATHER, "Speed Buff"},
            "damage_buff", new Object[]{Items.BLAZE_POWDER, "Damage Buff"},
            "guard_buff", new Object[]{Items.IRON_NUGGET, "Guard Buff"},
            "unblockable", new Object[]{Items.NETHER_STAR, "Unblockable Strike"},
            "giant", new Object[]{Items.SLIME_BALL, "Giant Growth"},
            "tap_boost", new Object[]{Items.GLOWSTONE_DUST, "Power Boost"},
            "max_health", new Object[]{Items.GLISTERING_MELON_SLICE, "Extra Health"},
            "galaxy", new Object[]{Items.AMETHYST_SHARD, "Galaxy Aura"},
            "overheal", new Object[]{Items.RED_DYE, "Overheal"});

    /** /arena item: an ability as an item, to put in a gift barrel. Null if there is no such ability. */
    static ItemStack ability(String type, double amount, double seconds) {
        if (type.equals("speed") || !TOKENS.containsKey(type)) return null;
        return token(type, type.equals("tap_boost") ? Math.max(1.01, amount) : amount, seconds);
    }

    static java.util.Set<String> abilities() {
        java.util.Set<String> s = new java.util.TreeSet<>(TOKENS.keySet());
        s.remove("speed"); // nothing gives it
        return s;
    }

    private static ItemStack token(String type, double amount, double seconds) {
        Object[] t = TOKENS.get(type);
        if (t == null) return ItemStack.EMPTY;
        ItemStack s = new ItemStack((net.minecraft.world.item.Item) t[0]);
        net.minecraft.nbt.CompoundTag tag = new net.minecraft.nbt.CompoundTag();
        tag.putString("clayarena_fx", type);
        tag.putDouble("amount", amount);
        tag.putDouble("seconds", seconds);
        s.set(DataComponents.CUSTOM_DATA, net.minecraft.world.item.component.CustomData.of(tag));
        s.set(DataComponents.ENCHANTMENT_GLINT_OVERRIDE, true);
        String label = (String) t[1] + (type.equals("tap_boost") ? " x" + times(amount) : type.equals("max_health") ? " +" + times(amount) : type.equals("overheal") ? " +" + times(amount) : "");
        s.set(DataComponents.CUSTOM_NAME, Component.literal(label).withStyle(ChatFormatting.LIGHT_PURPLE));
        return s;
    }

    /** The power per tap a fallen soldier had, in equal pieces: about 10 for +1x, 20 for +10x, 30 for +100x, 40 for +1000x. */
    private List<ItemStack> powerPieces(double bonus) { return powerPieces(bonus, 40); }

    private List<ItemStack> powerPieces(double bonus, int most) {
        List<ItemStack> out = new ArrayList<>();
        if (bonus < 1e-6) return out;
        int n = (int) Math.max(1, Math.min(most, bonus < 1 ? Math.ceil(bonus * 10) : Math.round(10 + 10 * Math.log10(bonus))));
        for (int i = 0; i < n; i++) {
            ItemStack s = token("tap_boost", 1 + bonus / n, 0);
            net.minecraft.nbt.CompoundTag tag = s.get(DataComponents.CUSTOM_DATA).copyTag();
            tag.putInt("piece", i); // all different, so they don't melt into one stack
            s.set(DataComponents.CUSTOM_DATA, net.minecraft.world.item.component.CustomData.of(tag));
            out.add(s);
        }
        return out;
    }

    /** The pieces fly out all around the fallen soldier (kept on the floor), for whoever beat it to share. */
    private void burst(ServerLevel level, Vec3 p, List<ItemStack> pieces, boolean bang) {
        if (pieces.isEmpty()) return;
        Vec3 c = center();
        double turn = random.nextDouble() * Math.PI * 2;
        for (int i = 0; i < pieces.size(); i++) {
            double a = turn + Math.PI * 2 * i / pieces.size(), out = 0.03 + random.nextDouble() * 0.09;
            double vx = Math.cos(a) * out, vz = Math.sin(a) * out;
            double ex = p.x + vx * 25 - c.x, ez = p.z + vz * 25 - c.z; // about where it stops
            if (Math.sqrt(ex * ex + ez * ez) > radius() - 1) { // toward the middle instead of over the edge
                double d = Math.max(0.01, Math.sqrt((c.x - p.x) * (c.x - p.x) + (c.z - p.z) * (c.z - p.z)));
                vx = (c.x - p.x) / d * out + random.nextGaussian() * 0.03;
                vz = (c.z - p.z) / d * out + random.nextGaussian() * 0.03;
            }
            ItemEntity it = new ItemEntity(level, p.x, p.y, p.z, pieces.get(i));
            it.setDeltaMovement(vx, 0.2 + random.nextDouble() * 0.15, vz);
            it.setUnlimitedLifetime();
            it.setPickUpDelay(10);
            level.addFreshEntity(it);
        }
        if (!bang) return;
        level.sendParticles(ParticleTypes.EXPLOSION, p.x, p.y, p.z, 1, 0, 0, 0, 0);
        level.sendParticles(ParticleTypes.WAX_ON, p.x, p.y, p.z, 10 + pieces.size(), 0.3, 0.3, 0.3, 4);
        level.playSound(null, BlockPos.containing(p), SoundEvents.FIREWORK_ROCKET_LARGE_BLAST, SoundSource.PLAYERS, 1f, 1.2f);
    }

    /** How far (squared) a winner grabs an item from: power pieces come from further, so a pile is quick to clear. */
    private static double grab(ItemEntity it) {
        var cd = it.getItem().get(DataComponents.CUSTOM_DATA);
        return cd != null && cd.copyTag().contains("piece") ? 1.5 : 0.6;
    }

    /**
     * Red dyes from a fallen soldier: one without roses or extra health, dozens with roses, and more
     * the more health it had stacked: 24 at twice the normal health, 36 at four times, at most 48. They share the same health.
     */
    static int dyes(double roses, double extra, double base) {
        double over = Math.max(0, Math.max(roses, extra));
        long many = Math.round(12 + 12 * Math.log(1 + over / Math.max(1, base)) / Math.log(2));
        if (roses <= 0) many = Math.min(many, 1 + Math.round(over / 5)); // a little picked-up health isn't a pile
        return (int) Math.max(1, Math.min(48, many));
    }

    /** A soldier falls: everything it had drops on the floor (gear, and each buff still running as a glinting item). */
    private void dropAll(Duel.Fighter x) {
        Viewers.Viewer v = x.viewer;
        if (x.spared) {
            x.spared = false;
            ClayArena.LOGGER.info("Clay Arena: {} was hit by a test spell or beaten by a test soldier and keeps everything", v.name);
            return;
        }
        ServerLevel level = level();
        List<ItemStack> drops = new ArrayList<>();
        if (!v.weapon.isEmpty() && Gear.sticksIn(v.weapon, cfg) == 0) drops.add(v.weapon.copy());
        boolean onlyStick = v.sticks <= 1; // everybody drops at least their own stick: not worth a line in the feed
        drops.add(Gear.stickFor(v.sticks, cfg));
        v.sticks = 1;
        for (ItemStack s : new ItemStack[]{v.helmet, v.armor, v.legs, v.boots, v.shield}) if (!s.isEmpty()) drops.add(s.copy());
        for (ArenaConfig.Effect fx : v.kit.values()) drops.add(token(fx.type, fx.amount, fx.seconds)); // whole again, used or not
        v.kit.clear();
        drops.addAll(magic.drop(v));
        // every other ability a gift gave it: whoever wins can pick it up
        double boosted = v.tapBoost;
        // in the big battle somebody falls all the time: the same power and health, in few pieces
        List<ItemStack> pieces = powerPieces(boosted - 1, big() ? 5 : 40);
        if (!pieces.isEmpty()) ClayArena.LOGGER.info("Clay Arena: {}'s x{} power bursts into {} pieces", v.name, times(v.tapBoost), pieces.size());
        // and a share of its total health as overheal pieces: a big fight can heal you mid-match
        // red dye, and every soldier drops at least one, gifts or not
        double heal = Math.max(1, Math.max(0, cfg.deathHealDrop) * Math.max(x.maxHealth, x.peakHealth));
        {
            int hn = dyes(v.roseHealth, Math.max(x.maxHealth, x.peakHealth) - cfg.fighterMaxHealth, cfg.fighterMaxHealth);
            if (big()) hn = Math.min(hn, 3);
            pieces.addAll(dyePile(heal, hn));
            ClayArena.LOGGER.info("Clay Arena: {} drops {} overheal in {} red dye", v.name, Math.round(heal), hn);
        }
        if (v.giftHealth >= 1) drops.add(token("max_health", v.giftHealth, 0));
        if (v.galaxyAura) drops.add(token("galaxy", 1, 0));
        drops.addAll(v.bag);
        v.tapBoost = 1;
        v.firstBoost = false;
        v.giftHealth = 0;
        v.roseHealth = 0;
        v.bag.clear();
        ClayArena.LOGGER.info("Clay Arena: {} drops {}", v.name, drops.stream().map(s -> s.getCount() + " " + s.getHoverName().getString()).toList());
        // it all goes with the soldier: the viewer starts over with a stick
        v.weapon = ItemStack.EMPTY;
        v.helmet = v.armor = v.legs = v.boots = v.shield = ItemStack.EMPTY;
        Vec3 p = x.mob.position().add(0, x.mob.getBbHeight() * 0.6, 0);
        for (ItemStack s : drops) {
            if (s.isEmpty()) continue;
            ItemEntity it = new ItemEntity(level, p.x, p.y, p.z, s);
            it.setDeltaMovement(random.nextGaussian() * 0.08, 0.18 + random.nextDouble() * 0.1, random.nextGaussian() * 0.08);
            it.setUnlimitedLifetime();
            it.setPickUpDelay(10);
            if (!v.id.startsWith("test:")) it.addTag(Extraction.REAL);
            level.addFreshEntity(it);
        }
        burst(level, p, pieces, !big() || boosted >= 2);
        if (boosted > 1 && (!big() || boosted >= 2)) feed.add(v.name + "'s x" + times(boosted) + " POWER BURSTS OUT!", Feed.GOLD);
        String said = v.name + " drops " + drops.size() + " item" + (drops.size() == 1 ? "" : "s") + "!";
        if (drops.size() > 1 || !onlyStick) if (big()) feed.quiet(said, Feed.GOLD); else feed.add(said, Feed.GOLD);
    }

    /** What a chat asks for with the give commands, in any spelling (GiveWords): "", "all", "arena", "all arena" or null. */
    private String giveOrder(String text) {
        String order = GiveWords.order(text, cfg.giveCommands, cfg.giveAllWords, cfg.giveArenaWords);
        // to see what viewers really type, also when it wasn't understood
        if (order != null || (text != null && (text.strip().startsWith("!") || text.toLowerCase(Locale.ROOT).contains("giv"))))
            ClayArena.LOGGER.info("Clay Arena chat command: '{}' -> {}", text, order == null ? "not a give" : ("give " + order).trim());
        return order;
    }

    /** This much health as red dyes that do not stack, so several soldiers can share them. */
    private List<ItemStack> dyePile(double health, int many) {
        List<ItemStack> out = new ArrayList<>();
        for (int i = 0; i < many; i++) {
            ItemStack s = token("overheal", health / many, 0);
            net.minecraft.nbt.CompoundTag tag = s.get(DataComponents.CUSTOM_DATA).copyTag();
            tag.putInt("piece", 100 + i);
            s.set(DataComponents.CUSTOM_DATA, net.minecraft.world.item.component.CustomData.of(tag));
            out.add(s);
        }
        return out;
    }

    /** Items a viewer gave away with !give, by item id: the giver's own soldier won't fetch them back. */
    private final Map<UUID, String> givenBy = new HashMap<>();

    /**
     * Chat commands: "!give" drops one random thing the viewer's soldier has and the soldiers nearby go
     * for it; "!give all" drops everything (so they can leave without their gear vanishing); "!give arena" (or
     * "!give all arena") drops it in the middle of the arena and the fighters go for it.
     */
    private void give(Viewers.Viewer v, String arg) { give(v, arg, false); }

    private void give(Viewers.Viewer v, String arg, boolean left) {
        boolean all = arg.contains("all"), arena = arg.contains("arena");
        int side = fighting(v);
        Duel.Fighter fx = side >= 0 && duel != null ? duel.f[side] : null;
        // what it has, one entry per thing that can be given
        List<Runnable> takes = new ArrayList<>();
        List<ItemStack> drops = new ArrayList<>();
        List<List<ItemStack>> pieces = new ArrayList<>();
        java.util.function.BiConsumer<List<ItemStack>, Runnable> add = (items, take) -> {
            pieces.add(items);
            takes.add(take);
        };
        if (!v.weapon.isEmpty() && Gear.sticksIn(v.weapon, cfg) == 0) add.accept(List.of(v.weapon.copy()), () -> {
            v.weapon = ItemStack.EMPTY;
            Gear.holdStick(v, cfg);
        });
        if (v.sticks > 1) add.accept(List.of(Gear.stickFor(v.sticks - 1, cfg)), () -> { // it keeps its own
            v.sticks = 1;
            Gear.holdStick(v, cfg);
        });
        if (!v.helmet.isEmpty()) add.accept(List.of(v.helmet.copy()), () -> v.helmet = ItemStack.EMPTY);
        if (!v.armor.isEmpty()) add.accept(List.of(v.armor.copy()), () -> v.armor = ItemStack.EMPTY);
        if (!v.legs.isEmpty()) add.accept(List.of(v.legs.copy()), () -> v.legs = ItemStack.EMPTY);
        if (!v.boots.isEmpty()) add.accept(List.of(v.boots.copy()), () -> v.boots = ItemStack.EMPTY);
        if (!v.shield.isEmpty()) add.accept(List.of(v.shield.copy()), () -> v.shield = ItemStack.EMPTY);
        if (v.tapBoost > 1) add.accept(List.of(token("tap_boost", v.tapBoost, 0)), () -> v.tapBoost = 1);
        if (v.giftHealth >= 1) {
            double gh = v.giftHealth;
            add.accept(List.of(token("max_health", gh, 0)), () -> {
                v.giftHealth = 0;
                if (fx != null) {
                    fx.maxHealth = Math.max(1, fx.maxHealth - gh);
                    fx.health = Math.min(fx.health, fx.maxHealth);
                    fx.startHealth = Math.min(fx.startHealth, fx.maxHealth);
                } else if (v.carriedHealth > 0) {
                    v.carriedHealth = Math.max(Math.min(v.carriedHealth, cfg.fighterMaxHealth), v.carriedHealth - gh);
                }
            });
        }
        // all health above normal, as red dye; the giver keeps its normal health
        double full = cfg.fighterMaxHealth;
        double over = fx != null ? fx.health - full : Math.max(0, v.carriedHealth - full) + v.bankedHealth;
        if (over >= 1 && (fx == null || !fx.down)) add.accept(dyePile(over, dyes(v.roseHealth, over, full)), () -> {
            if (fx != null) {
                fx.health = Math.min(fx.health, full);
                fx.maxHealth = Math.min(fx.maxHealth, full);
                fx.startHealth = Math.min(fx.startHealth, full);
                healed.remove(fx);
                fx.peakHealth = Math.min(fx.peakHealth, full); // it does not drop again on death
            } else {
                v.carriedHealth = Math.min(v.carriedHealth, full);
                v.bankedHealth = 0;
            }
            v.roseHealth = 0;
        });
        for (ArenaConfig.Effect k : new ArrayList<>(v.kit.values())) add.accept(List.of(token(k.type, k.amount, k.seconds)), () -> {
            v.kit.remove(k.type);
            if (fx == null) return;
            switch (k.type) { // it stops working for the giver
                case "damage_buff" -> fx.damageUntil = 0;
                case "guard_buff" -> fx.guardUntil = 0;
                case "unblockable" -> fx.unblockable = 0;
                default -> { }
            }
        });
        if (v.galaxyAura && fx == null) add.accept(List.of(token("galaxy", 1, 0)), () -> v.galaxyAura = false);
        if (!v.scrolls.isEmpty() || !v.book.isEmpty()) add.accept(null, () -> drops.addAll(magic.drop(v))); // scrolls and the book go together
        for (ItemStack s : new ArrayList<>(v.bag)) add.accept(List.of(s), () -> v.bag.remove(s));
        if (takes.isEmpty()) {
            feed.add(v.name + " has nothing to give", Feed.NEUTRAL);
            return;
        }
        List<Integer> pick = new ArrayList<>();
        if (all) for (int i = 0; i < takes.size(); i++) pick.add(i);
        else pick.add(random.nextInt(takes.size()));
        for (int i : pick) {
            if (pieces.get(i) != null) for (ItemStack s : pieces.get(i)) drops.add(s.copy());
            takes.get(i).run();
        }
        drops.removeIf(ItemStack::isEmpty);
        if (fx != null) duel.regear(side);
        refreshGear(v);
        Mob m = soldierOf(v);
        Vec3 at = arena || m == null ? center() : m.position().add(0, m.getBbHeight() * 0.6, 0);
        if (at == null) return;
        ServerLevel level = level();
        for (ItemStack s : drops) {
            double sx = arena ? random.nextGaussian() * 0.6 : 0, sz = arena ? random.nextGaussian() * 0.6 : 0;
            ItemEntity it = new ItemEntity(level, at.x + sx, at.y + (arena ? 0.5 : 0), at.z + sz, s);
            it.setDeltaMovement(random.nextGaussian() * 0.06, 0.18 + random.nextDouble() * 0.08, random.nextGaussian() * 0.06);
            it.setUnlimitedLifetime();
            it.setPickUpDelay(10);
            level.addFreshEntity(it);
            if (!left) givenBy.put(it.getUUID(), v.id); // the giver never takes it back (someone who left and returns may)
        }
        String what = drops.size() == 1 ? drops.get(0).getHoverName().getString() : drops.size() + " items";
        if (left) feed.add(v.name + " leaves and drops " + what + "!", Feed.GOLD);
        else feed.add(v.name + " gives away " + what + (arena ? " into the arena!" : "!"), Feed.GOLD);
        ClayArena.LOGGER.info("Clay Arena: {} !give {} -> {}", v.name, arg, drops.stream().map(s -> s.getCount() + " " + s.getHoverName().getString()).toList());
    }

    /** All of them, before the end. */
    void saveGoods(boolean everybody) { saveSome(-1); }

    /**
     * A little every tick, so that thousands of viewers never make one long tick: everybody is saved every ten seconds (who left: every 100),
     * and the numbers of everybody linked to Discord are brought up to date every second. tick -1: all at once.
     */
    void saveSome(long tick) {
        ViewerStore store = ClayArena.viewerStore();
        int i = 0;
        for (Viewers.Viewer v : viewers.all()) {
            if (v.saveKey == null) continue;
            int n = i++;
            try {
                boolean turn = tick < 0 || n % 200 == tick % 200 && (!v.away || n / 200 % 10 == tick / 200 % 10);
                if (turn) saveGoods(v);
                if ((turn || !v.away && n % 20 == tick % 20) && store.linked(v.saveKey)) store.profile(v.saveKey, profile(v));
            } catch (RuntimeException ex) { // one odd item must never stop the show
                ClayArena.LOGGER.warn("Clay Arena: could not save what {} has", v.name, ex);
            }
        }
    }

    private void saveGoods(Viewers.Viewer v) {
        int side = fighting(v);
        double health = side >= 0 ? Math.max(duel.f[side].health, cfg.fighterMaxHealth) : v.carriedHealth;
        ViewerStore store = ClayArena.viewerStore();
        boolean worth = carries(v) || health > cfg.fighterMaxHealth || !v.bankedTiers.isEmpty() || v.strength >= 1 || !v.unread.isEmpty();
        store.gear(v.saveKey, v.handle(), v.name, worth ? Goods.write(v, health, level().registryAccess()) : null);
    }

    /** Everything a soldier has, one entry per thing that can be handed over in Discord. */
    private List<Goods.Thing> things(Viewers.Viewer v) {
        List<Goods.Thing> l = new ArrayList<>();
        int side = fighting(v);
        Duel.Fighter fx = side >= 0 ? duel.f[side] : null;
        if (v.sticks > 1) {
            ItemStack has = Gear.stickFor(v.sticks, cfg);
            l.add(new Goods.Thing("sticks", has.getHoverName().getString(), Goods.weapon(has, cfg) + " Made of " + v.sticks + " sticks. A gift hands over all but the last one.",
                    isStick(v.weapon), Gear.stickFor(v.sticks - 1, cfg), () -> { // it keeps its own
                v.sticks = 1;
                Gear.holdStick(v, cfg);
            }));
        }
        if (!v.weapon.isEmpty() && !isStick(v.weapon)) l.add(new Goods.Thing(Goods.id("weapon", v.weapon), Gear.name(v.weapon), Goods.weapon(v.weapon, cfg), true, v.weapon, () -> {
            v.weapon = ItemStack.EMPTY;
            Gear.holdStick(v, cfg);
        }));
        for (var slot : List.of(net.minecraft.world.entity.EquipmentSlot.HEAD, net.minecraft.world.entity.EquipmentSlot.CHEST, net.minecraft.world.entity.EquipmentSlot.LEGS, net.minecraft.world.entity.EquipmentSlot.FEET)) {
            ItemStack s = Gear.piece(v, slot);
            if (!s.isEmpty()) l.add(new Goods.Thing(Goods.id(slot.getName(), s), Gear.name(s), Goods.armor(s, cfg), true, s, () -> Gear.setPiece(v, slot, ItemStack.EMPTY)));
        }
        if (!v.shield.isEmpty()) l.add(new Goods.Thing(Goods.id("shield", v.shield), Gear.name(v.shield), Goods.shield(v.shield, cfg), true, v.shield, () -> v.shield = ItemStack.EMPTY));
        if (!v.book.isEmpty()) l.add(new Goods.Thing(Goods.id("book", v.book), v.book.getHoverName().getString(), "Holds " + MagicImpl.count(v.book) + " spells. The soldier casts from it all fight long.", true, v.book, () -> v.book = ItemStack.EMPTY));
        for (int i = 0; i < v.scrolls.size(); i++) {
            ItemStack s = v.scrolls.get(i);
            int at = i;
            l.add(new Goods.Thing(Goods.id("scroll" + i, s), Magic.nameOf(s) + " Scroll", "A spell the soldier casts once every fight.", false, s, () -> {
                v.scrolls.remove(at);
                if (at < v.scrollsUsed) v.scrollsUsed--;
            }));
        }
        for (ArenaConfig.Effect k : v.kit.values()) {
            ItemStack s = token(k.type, k.amount, k.seconds);
            if (!s.isEmpty()) l.add(new Goods.Thing(Goods.id(k.type, s), s.getHoverName().getString(), Goods.ability(k.type, k.amount, k.seconds, cfg), false, s, () -> {
                v.kit.remove(k.type);
                if (fx == null) return;
                switch (k.type) { // it stops working for the giver
                    case "damage_buff" -> fx.damageUntil = 0;
                    case "guard_buff" -> fx.guardUntil = 0;
                    case "unblockable" -> fx.unblockable = 0;
                    default -> { }
                }
            }));
        }
        if (v.galaxyAura && fx == null) l.add(thing("galaxy", 1, () -> v.galaxyAura = false));
        if (v.tapBoost > 1) l.add(thing("tap_boost", v.tapBoost, () -> v.tapBoost = 1));
        double full = cfg.fighterMaxHealth, over = fx != null ? fx.health - full : Math.max(0, v.carriedHealth - full) + v.bankedHealth;
        if (over >= 1) l.add(thing("overheal", Math.floor(over), () -> {
            if (fx != null) {
                fx.health = Math.min(fx.health, full);
                fx.maxHealth = Math.min(fx.maxHealth, full);
                fx.startHealth = Math.min(fx.startHealth, full);
                healed.remove(fx);
                fx.peakHealth = Math.min(fx.peakHealth, full);
            } else {
                v.carriedHealth = Math.min(v.carriedHealth, full);
                v.bankedHealth = 0;
            }
            v.roseHealth = 0;
        }));
        for (int i = 0; i < v.bag.size(); i++) {
            ItemStack s = v.bag.get(i);
            l.add(new Goods.Thing(Goods.id("bag" + i, s), s.getHoverName().getString(), Goods.about(s, cfg), false, s, () -> v.bag.remove(s)));
        }
        return l;
    }

    private static Goods.Thing thing(String type, double amount, Runnable take) {
        ItemStack s = token(type, amount, 0);
        return new Goods.Thing(type, s.getHoverName().getString(), Goods.ability(type, amount, 0, ClayArena.config()), false, s, take); // its number moves all the time: one id
    }

    /** The soldier's real numbers and things, as the Discord app shows them. */
    private com.google.gson.JsonObject profile(Viewers.Viewer v) {
        int side = fighting(v);
        Duel.Fighter x = side >= 0 ? duel.f[side] : null;
        ItemStack w = v.weapon.isEmpty() ? Gear.stack(cfg.weapon) : v.weapon;
        com.google.gson.JsonObject s = new com.google.gson.JsonObject(), o = new com.google.gson.JsonObject();
        double hp = x != null ? x.health : (v.carriedHealth > 0 ? v.carriedHealth : cfg.fighterMaxHealth) + v.bankedHealth;
        s.addProperty("health", Num.whole(hp));
        s.addProperty("maxHealth", Num.whole(x != null ? x.maxHealth : Math.max(cfg.fighterMaxHealth, hp)));
        s.addProperty("multiplier", v.tapBoost < 1e12 ? Math.round(v.tapBoost * 100) / 100.0 : v.tapBoost);
        s.addProperty("power", Num.whole(v.strength));
        s.addProperty("attackSpeed", Math.round(Gear.attackSpeed(w, cfg.defaultAttackSpeed) * 100) / 100.0);
        s.addProperty("moveSpeed", v.galaxyAura ? 1 + cfg.galaxySpeedPerLevel * Math.max(0, cfg.galaxySpeedLevel) : 1);
        s.addProperty("reactMin", cfg.reactionMinTicks / 20.0);
        s.addProperty("reactMax", Math.max(cfg.reactionMinTicks, cfg.reactionMaxTicks) / 20.0);
        s.addProperty("armor", Math.round((1 - Gear.armorMultiplier(v, cfg)) * 100) / 100.0);
        o.add("stats", s);
        com.google.gson.JsonArray l = new com.google.gson.JsonArray();
        for (Goods.Thing t : things(v)) {
            com.google.gson.JsonObject j = new com.google.gson.JsonObject();
            j.addProperty("id", t.id());
            j.addProperty("name", t.name());
            j.addProperty("about", t.about());
            j.addProperty("worn", t.worn());
            j.addProperty("count", t.stack().getCount());
            l.add(j);
        }
        o.add("items", l);
        com.google.gson.JsonObject look = new com.google.gson.JsonObject(); // what the picture of the soldier needs
        look.addProperty("material", v.material);
        Object[][] worn = {{"weapon", w}, {"helmet", v.helmet}, {"chest", v.armor}, {"legs", v.legs}, {"boots", v.boots}, {"shield", v.shield}};
        for (Object[] p : worn) if (p[1] instanceof ItemStack g && !g.isEmpty()) {
            look.addProperty((String) p[0], net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(g.getItem()).toString());
            if (g.hasFoil()) look.addProperty(p[0] + "Shines", true);
        }
        o.add("look", look);
        return o;
    }

    private Viewers.Viewer here(String discord) {
        String key = ClayArena.viewerStore().keyOf(discord);
        if (key != null) for (Viewers.Viewer v : viewers.all()) if (key.equals(v.saveKey) && !v.away) return v;
        return null;
    }

    /** One thing from one viewer straight to another, asked for in Discord. It never vanishes: what the other cannot use stays with the giver. */
    String giveTo(String fromDiscord, String toDiscord, String id) {
        if (fromDiscord.equals(toDiscord)) return "self";
        Viewers.Viewer from = here(fromDiscord), to = here(toDiscord);
        if (from == null || to == null) return "away";
        if (from == to) return "self";
        Goods.Thing t = null;
        for (Goods.Thing x : things(from)) if (x.id().equals(id)) t = x;
        if (t == null) return "gone";
        ItemStack s = t.stack().copy();
        boolean token = s.has(DataComponents.CUSTOM_DATA) && s.get(DataComponents.CUSTOM_DATA).copyTag().contains("clayarena_fx");
        boolean magical = Magic.present() && (MagicImpl.isScroll(s) || MagicImpl.isBook(s));
        if (id.equals("galaxy") && to.galaxyAura) return "better";
        if (isStick(s)) {
            t.take().run();
            takeSticks(to, s);
        } else if (token || magical || Gear.kind(s) == Gear.Kind.OTHER) {
            if (to.bag.size() >= Math.max(1, cfg.bagMost) || to.bankedTiers.size() + s.getCount() > SAVED_MOST) return "full";
            t.take().run();
            if (!applyToken(to, s)) to.keep(s);
        } else {
            boolean better = switch (Gear.kind(s)) {
                case WEAPON -> Gear.weaponPower(s) > Gear.weaponPower(to.weapon);
                case ARMOR -> Gear.armorValue(s) > Gear.armorValue(Gear.piece(to, Gear.slot(s)));
                default -> to.shield.isEmpty() || MagicGuard.tag(s) > 0 && MagicGuard.wants(to);
            };
            if (!better) return "better";
            t.take().run();
            if (!takeMagic(to, s)) Gear.offer(to, s, cfg);
        }
        for (Viewers.Viewer v : List.of(from, to)) {
            refreshGear(v);
            saveGoods(v);
            ClayArena.viewerStore().profile(v.saveKey, profile(v));
        }
        feed.add(from.name + " gives " + to.name + " " + t.name() + "!", Feed.GOLD);
        ClayArena.LOGGER.info("Clay Arena: {} gives {} {} (Discord)", from.name, to.name, t.name());
        return "given";
    }

    /** A picked-up buff token: saved for that viewer's next fight (applied as it starts). */
    private boolean applyToken(Viewers.Viewer v, ItemStack s) {
        if (takeMagic(v, s)) return true; // an enchanted book
        if (magic.take(v, s)) return true; // a scroll or a spell book
        var cd = s.get(DataComponents.CUSTOM_DATA);
        if (cd == null) return false;
        net.minecraft.nbt.CompoundTag tag = cd.copyTag();
        if (!tag.contains("clayarena_fx")) return false;
        String type = tag.getString("clayarena_fx");
        double amount = Num.ok(tag.getDouble("amount"), 0), seconds = Math.max(10, tag.getDouble("seconds"));
        String label = s.getHoverName().getString();
        switch (type) {
            case "tap_boost" -> { // works right away, in the stands too
                boost(v, (amount - 1) * s.getCount()); // on top of their own
                return true;
            }
            case "overheal" -> { // a piece of a fallen soldier's health: heals past full at once, mid-fight or after it
                double hp = amount * s.getCount();
                int side = fighting(v);
                if (side >= 0 && duel != null && !duel.f[side].down) {
                    duel.overheal(side, hp);
                    healed.merge(duel.f[side], hp, Double::sum);
                }
                else v.carriedHealth = Math.max(v.carriedHealth, cfg.fighterMaxHealth) + hp;
                ClayArena.LOGGER.info("Clay Arena: {} picks up overheal +{}", v.name, Math.round(hp));
                return true;
            }
            case "galaxy" -> {
                if (v.galaxyAura) {
                    v.keep(s);
                    return true;
                }
                if (s.getCount() > 1) v.keep(s.copyWithCount(s.getCount() - 1));
                v.galaxyAura = true;
                int side = fighting(v);
                if (side >= 0 && !duel.f[side].galaxy) duel.galaxy(side);
                feed.add(v.name + " takes the GALAXY AURA!", Feed.GOLD);
                ClayArena.LOGGER.info("Clay Arena: {} takes the Galaxy aura", v.name);
                return true;
            }
            default -> { }
        }
        int side = fighting(v);
        for (int i = 0; i < s.getCount(); i++) {
            ArenaConfig.Tier tk = new ArenaConfig.Tier(0, label, "uses a " + label + "!", new ArenaConfig.Effect(type, amount, seconds));
            if (side >= 0 && duel != null && winner < 0) apply(side, tk, 1, label, true); // grabbed mid-fight: it works at once
            else saveTier(v, tk);
        }
        feed.add(v.name + " picks up a " + label + "!", Feed.GOLD);
        ClayArena.LOGGER.info("Clay Arena: {} picks up {}", v.name, label);
        return true;
    }

    /** Items from a gift barrel straight to the viewer's soldier: better gear is put on, the rest is kept. */
    private void giveItems(Viewers.Viewer v, List<ItemStack> items, String gift, int count) {
        int equipped = 0;
        for (ItemStack s : items) {
            if (s.isEmpty()) continue;
            if (applyToken(v, s)) continue;
            if (takeSticks(v, s)) {
                equipped++;
                continue;
            }
            if (Gear.kind(s) == Gear.Kind.OTHER) v.keep(s); // not gear: it is carried, and drops with the soldier
            else if (Gear.offer(v, s, cfg)) equipped++;
        }
        if (equipped > 0) refreshGear(v);
        ClayArena.LOGGER.info("Clay Arena: {} x{} from its barrel -> {}: {} items ({} put on) {}", gift, count, v.name, items.size(), equipped,
                items.stream().map(s -> s.getCount() + " " + s.getHoverName().getString()).toList());
        Mob m = soldierOf(v);
        if (m != null) m.level().playSound(null, m.blockPosition(), SoundEvents.ITEM_PICKUP, SoundSource.NEUTRAL, 0.5f, 1.4f);
        feed.add(v.name + " sends " + (count > 1 ? count + "x " : "") + gift + ": " + items.size() + " item" + (items.size() == 1 ? "" : "s")
                + (equipped > 0 ? ", " + equipped + " put on" : ""), Feed.GOLD);
    }

    /**
     * Three auras, each its own look:
     *  - gift sparkle: the soldier of whoever just sent a gift (a few seconds, longer for pricier gifts)
     *  - victory aura: green sparks streaming up off the body, thicker with every win in a row (gone when it dies)
     *    (all of them rise and hug the soldier; nothing floats around it. Both are drawn by AuraFx.)
     *  - power aura: a steady one, white or the viewer's colour, with more particles the more power it holds
     *    (none at zero), and a flare blown upwards while likes come in, stronger the faster they come
     */
    private void tickAuras(long now) {
        List<FxNet.Glow> flares = new ArrayList<>(); // the wind and flames under all of them (AuraFx)
        java.util.Set<Viewers.Viewer> done = new java.util.HashSet<>();
        List<Viewers.Viewer> who = inStands();
        for (Viewers.Viewer f : fighters) if (f != null) who.add(f);
        who.addAll(showcase.row.keySet());
        if (big()) who.addAll(bigViewers());
        for (Viewers.Viewer v : who) {
            if (!done.add(v)) continue;
            Mob shown = showcase.row.get(v), m = shown != null ? shown : soldierOf(v);
            int figure = m != null ? 0 : rvb.on() ? rvb.figure(v) : gallery.number(v); // no real soldier, but it is to be seen
            if (figure == 0 && (m == null || !m.isAlive())) continue;
            float building = v.building(now);
            int flags = (shown != null || fighting(v) >= 0 || figure != 0 && rvb.figureFights(v) ? FxNet.FIGHTER : 0) | (now < v.giftGlowUntil ? FxNet.GIFT : 0) | (v.galaxyAura ? FxNet.GALAXY | (ex.on() ? ex.floor.color() : rvb.on() ? rvb.floor.color() : cfg.ringNew() ? versus.color() : galaxyFloor.color()) + 1 << 8 : 0); // and the glass floor's colour
            if (flags != 0 || v.strength >= 1 || building > 0 || v.streak > 0) flares.add(new FxNet.Glow(figure != 0 ? figure : m.getId(), (float) Math.min(1e30, v.strength), v.streak, flags | v.auraShape << 16, building, v.auraColor));
        }
        for (Mob m : showcase.pair()) flares.add(new FxNet.Glow(m.getId(), 0, 0, FxNet.FIGHTER, 0, 0xFFFFFF));
        // the fighters first if there are too many, then gifts and likes coming in, then the strongest
        flares.sort(java.util.Comparator.comparingInt((FxNet.Glow g) -> (g.flags() & FxNet.FIGHTER) != 0 ? 0 : (g.flags() & (FxNet.GIFT | FxNet.GALAXY)) != 0 || g.building() > 0 ? 1 : 2)
                .thenComparingDouble(g -> -g.power()));
        FxNet.auras(flares);
    }

    /** Where somebody without a real soldier is to be seen (the drawn crowd); null: nowhere. */
    Stadium.Spot figure(Viewers.Viewer v) { return crowd().spot(v); }

    /** The viewer's soldier right now: fighting, or in the stands. */
    Mob soldierOf(Viewers.Viewer v) {
        int side = fighting(v);
        if (side >= 0 && duel != null) return duel.f[side].mob;
        if (ex.on()) return ex.soldier(v);
        if (rvb.on()) return rvb.soldier(v);
        Mob out = walkingOut(v);
        if (out != null) return out;
        for (int i = 0; i < 2; i++) {
            if (next[i] != v) continue;
            if (nextMob[i] != null && nextMob[i].isAlive()) return nextMob[i];
            if (nextWalker[i] != null && nextWalker[i].isAlive()) return nextWalker[i];
        }
        Mob cm = kingIn.get(v);
        if (cm != null && cm.isAlive()) return cm;
        cm = crewMob.get(v.id);
        if (cm != null && cm.isAlive()) return cm;
        cm = crewWalker.get(v.id);
        if (cm != null && cm.isAlive()) return cm;
        if (v.seat != null && level().getEntity(v.seat) instanceof Mob m) return m;
        return null;
    }

    /** The fight that already had its chance of a book. */
    private Duel bookFor;

    /** An enchanted book in the middle, for whoever gets there. */
    void dropBook() {
        Vec3 c = center();
        if (c == null || floorItems().stream().filter(it -> MagicGuard.isBook(it.getItem())).count() >= cfg.booksOnFloor) return;
        ItemStack s = MagicGuard.randomBook(random);
        double wide = big() ? 2 : 0.6;
        ItemEntity it = new ItemEntity(level(), c.x + random.nextGaussian() * wide, c.y + 0.8, c.z + random.nextGaussian() * wide, s);
        it.setUnlimitedLifetime();
        it.setPickUpDelay(10);
        level().addFreshEntity(it);
        level().sendParticles(ParticleTypes.ENCHANT, it.getX(), it.getY(), it.getZ(), 60, 0.3, 0.5, 0.3, 0.6);
        feed.add("A " + s.getHoverName().getString().toUpperCase(Locale.ROOT) + " lies in the middle!", Feed.GOLD);
        ClayArena.LOGGER.info("Clay Arena: a {} lies in the middle", s.getHoverName().getString());
    }

    /** The paid enchanted book: its levels go on the shield, or it is carried until there is one. */
    private void giftBook(Viewers.Viewer v, int levels) {
        int before = MagicGuard.tag(v.shield);
        MagicGuard.add(v, levels);
        refreshGear(v);
        feed.add(v.name + bookSays(v, before, " gets an ENCHANTED BOOK"), Feed.GOLD);
        ClayArena.LOGGER.info("Clay Arena: {} gets an enchanted book from a gift, +{}, shield resistance {}, on armor {}", v.name, levels, MagicGuard.tag(v.shield), MagicGuard.worn(v));
    }

    /** Where a book went: the shield, the armor, or still in the bag. */
    private static String bookSays(Viewers.Viewer v, int before, String first) {
        int lv = MagicGuard.tag(v.shield), worn = MagicGuard.worn(v);
        if (lv > before) return lv >= MagicGuard.MAX ? "'s shield now BLOCKS ALL MAGIC!" : first + " on their shield: MAGIC RESISTANCE " + lv + "!";
        return worn > 0 ? first + " on their armor: MAGIC DODGE " + worn + "!" : first + " and needs a shield or armor for it!";
    }

    /** /arena book: straight to a viewer's soldier, for testing. */
    public String giveBook(String user, int level) {
        for (Viewers.Viewer v : viewers.all()) if (v.name.equalsIgnoreCase(user) || v.id.equalsIgnoreCase(user)) {
            takeMagic(v, MagicGuard.book(level));
            return v.name + " now has Magic Resistance " + MagicGuard.level(v, cfg) + " and Magic Dodge " + MagicGuard.worn(v);
        }
        return "No viewer " + user;
    }

    /** An enchanted book, or an enchanted shield for somebody who has a shield already: its levels go on their own. False = neither. */
    private boolean takeMagic(Viewers.Viewer v, ItemStack s) {
        boolean book = MagicGuard.isBook(s);
        if (!book && (v.shield.isEmpty() || Gear.kind(s) != Gear.Kind.SHIELD || MagicGuard.tag(s) == 0)) return false;
        int before = MagicGuard.tag(v.shield);
        MagicGuard.add(v, (book ? MagicGuard.bookLevel(s) : MagicGuard.tag(s)) * s.getCount());
        if (!book) v.keep(MagicGuard.bare(s));
        refreshGear(v);
        feed.add(v.name + bookSays(v, before, " has an ENCHANTED BOOK"), Feed.GOLD);
        ClayArena.LOGGER.info("Clay Arena: {} picks up {}, shield resistance {}, all together {}, on armor {}", v.name, s.getHoverName().getString(), MagicGuard.tag(v.shield), MagicGuard.level(v, cfg), MagicGuard.worn(v));
        return true;
    }

    boolean isStick(ItemStack s) { return Gear.sticksIn(s, cfg) > 0; }

    /** Sticks add up, and enough of them combine into the next tier. False = not a stick. */
    private boolean takeSticks(Viewers.Viewer v, ItemStack s) {
        int n = Gear.sticksIn(s, cfg);
        if (n <= 0) return false;
        int before = Gear.stickTier(v.sticks, cfg) + MagicGuard.stick(v.sticks, cfg);
        v.sticks = (int) Math.min(1_000_000L, (long) v.sticks + n);
        Gear.holdStick(v, cfg);
        refreshGear(v);
        String name = Gear.stickFor(v.sticks, cfg).getHoverName().getString();
        if (Gear.stickTier(v.sticks, cfg) + MagicGuard.stick(v.sticks, cfg) > before) {
            feed.add(v.name + " combines sticks into a " + name.toUpperCase(Locale.ROOT) + "!", Feed.GOLD);
            Mob m = soldierOf(v);
            if (m != null) m.level().playSound(null, m.blockPosition(), SoundEvents.SMITHING_TABLE_USE, SoundSource.NEUTRAL, 0.6f, 1.4f);
        }
        ClayArena.LOGGER.info("Clay Arena: {} picks up {} stick(s), now {}: {}, holds {}", v.name, n, v.sticks, name, v.weapon.getHoverName().getString());
        return true;
    }

    /** Its bag is so full that gear and scrolls stay on the floor for others (abilities, power, health and sticks take no room). */
    /** The made-up chatters of the test buttons pick up nothing, only loot in Extraction that no real viewer lost (the streamer's items are worth money). */
    private boolean notForCrowd(Viewers.Viewer v, ItemEntity it) { return TestCrowd.is(v.id) && (!ex.on() || it.getTags().contains(Extraction.REAL)); }

    /** Sends the made-up chatters out; true: some are still in a match, ask again. */
    boolean crowdOut() {
        boolean more = false;
        for (Viewers.Viewer v : new ArrayList<>(viewers.all())) {
            if (!TestCrowd.is(v.id) || v.away) continue;
            leave(v);
            if (!v.away) more = true;
        }
        return more;
    }

    private boolean noRoom(Viewers.Viewer v, ItemEntity it) {
        if (notForCrowd(v, it)) return true;
        if (v.bag.size() + v.found.size() < Math.max(1, cfg.bagMost)) return false;
        ItemStack s = it.getItem();
        var cd = s.get(DataComponents.CUSTOM_DATA);
        return !isStick(s) && (cd == null || !cd.copyTag().contains("clayarena_fx"));
    }

    private void pickUp(Viewers.Viewer v, Mob m, ItemEntity item) {
        if (item == null || !item.isAlive() || noRoom(v, item)) return;
        ItemStack s = item.getItem().copy();
        if (m != null) {
            m.take(item, s.getCount());
            m.level().playSound(null, m.blockPosition(), SoundEvents.ITEM_PICKUP, SoundSource.NEUTRAL, 0.4f, 1.6f);
        }
        item.discard();
        if (ex.running(v) && !isOverheal(s)) { // in the sack: theirs once they get out with it. (Health works at once.)
            Viewers.Viewer had = Gear.on(v);
            ItemStack before = Gear.inPlace(had, s);
            v.found.add(s);
            Gear.outfit(v, cfg); // on it goes, or into the hand
            refreshGear(v);
            Viewers.Viewer has = Gear.on(v);
            ItemStack after = Gear.inPlace(has, s);
            String what = s.getHoverName().getString();
            if (powerIn(s) > 0) feed.add(v.name + " finds a " + what + ": every tap now gives x" + times(has.tapBoost) + "!", Feed.GOLD);
            else if (isStick(s) ? isStick(after) && !ItemStack.isSameItem(before, after) : !after.isEmpty() && after != before && ItemStack.isSameItem(after, s) && !ItemStack.isSameItemSameComponents(before, after))
                feed.add(v.name + (isStick(s) ? " combines sticks into a " + after.getHoverName().getString().toUpperCase(Locale.ROOT) + "!" : Gear.kind(s) == Gear.Kind.ARMOR ? " puts on " + what + "!" : " grabs " + what + "!"), Feed.GOLD);
            else feed.quiet(v.name + " finds " + (s.getCount() > 1 ? s.getCount() + " " : "") + what + " (" + v.found.size() + " in the sack)", Feed.GOLD);
            ClayArena.LOGGER.info("Clay Arena extraction: {} puts {} {} in the sack", v.name, s.getCount(), s.getHoverName().getString());
            if (v.saveKey != null) saveGoods(v);
            return;
        }
        if (applyToken(v, s) || takeSticks(v, s)) return;
        if (Gear.kind(s) == Gear.Kind.OTHER) {
            v.keep(s);
            ClayArena.LOGGER.info("Clay Arena: {} puts {} {} in the bag ({} stacks)", v.name, s.getCount(), s.getHoverName().getString(), v.bag.size());
            return;
        }
        boolean up = Gear.offer(v, s, cfg);
        if (up) {
            refreshGear(v);
            feed.add(v.name + " picks up " + s.getHoverName().getString() + " and equips it!", Feed.GOLD);
        }
        ClayArena.LOGGER.info("Clay Arena: {} picks up gear {}{}", v.name, s.getHoverName().getString(), up ? " (equips it)" : " (in the bag, " + v.bag.size() + " stacks)");
    }

    /**
     * How much a dropped item is worth to this viewer (0 = not worth a detour): better gear by how much better, a shield
     * when it has none, any ability, scroll or spell book always.
     */
    private static boolean isOverheal(ItemStack s) {
        var cd = s.get(DataComponents.CUSTOM_DATA);
        return cd != null && "overheal".equals(cd.copyTag().getString("clayarena_fx"));
    }

    private double lootWorth(Viewers.Viewer v, ItemStack s) {
        if (s.isEmpty()) return 0;
        v = Gear.on(v); // better than what it has on now
        var cd = s.get(DataComponents.CUSTOM_DATA);
        if (cd != null && cd.copyTag().contains("clayarena_fx")) return isOverheal(s) ? 4.0 : 1.5;
        if (Magic.present() && (MagicImpl.isScroll(s) || MagicImpl.isBook(s))) return MagicImpl.isBook(s) ? 2.0 : 1.2;
        if (Gear.sticksIn(s, cfg) > 0) return Gear.stickTier(v.sticks, cfg) < cfg.stickTiers.size() || cfg.enchantedStick > 0 && MagicGuard.stick(v.sticks, cfg) < MagicGuard.MAX ? 1.5 + 0.3 * Gear.stickTier(Gear.sticksIn(s, cfg), cfg) : 0;
        return switch (Gear.kind(s)) {
            case WEAPON -> Math.max(0, Gear.attackDamage(s) - Gear.attackDamage(v.weapon)) / 3.0;
            case ARMOR -> Math.max(0, Gear.armorValue(s) - Gear.armorValue(Gear.piece(v, Gear.slot(s)))) / 3.0;
            case SHIELD -> v.shield.isEmpty() ? 1.0 + 0.3 * MagicGuard.tag(s) : MagicGuard.tag(s) > 0 && MagicGuard.wants(v) ? 1.5 : 0;
            default -> MagicGuard.isBook(s) && MagicGuard.wants(v) ? 3.0 : 0; // the thing to get
        };
    }

    /**
     * Mid-fight loot: a fighter runs for strong gear on the floor, above all one that beats what it has,
     * and the one losing badly most of all. One fighter per item; it grabs it on arrival and puts it on at once.
     */
    private void tickFightLoot(long t) {
        if (duel == null || duel.winner >= 0) return;
        if (!cfg.fightLoot) {
            for (Duel.Fighter x : duel.f) x.lootTarget = null;
            return;
        }
        if (t % 5 != 0) return;
        List<ItemEntity> items = floorItems();
        if (!items.isEmpty()) { // what is worth the same to everybody is looked up once (a battlefield full of things, a hundred soldiers)
            sameWorth.clear();
            for (ItemEntity it : items) {
                double w = sameWorth(it.getItem());
                if (w >= 0) sameWorth.put(it, w);
            }
        }
        // teammates never run for the same item; foes race each other for it ("both go for it")
        java.util.Set<String> taken = new java.util.HashSet<>();
        for (int i = 0; i < duel.f.length; i++) {
            Duel.Fighter x = duel.f[i];
            boolean free = !items.isEmpty() && duel.free(i); // (a run already under way may finish while its blow waits)
            // overheal pieces come before fighting: any idle moment will do, even with an enemy close
            boolean healRun = !free && !items.isEmpty() && duel.canRun(i);
            Vec3 before = x.lootTarget;
            x.lootTarget = null;
            if (x.order == Rvb.Order.GRAB) {
                grab(i, x, items, taken, before, t);
                continue;
            }
            if (!free && !healRun) continue;
            Mob m = x.mob;
            // close enough: grab everything in reach
            boolean grabbed = false;
            List<ItemEntity> mine = new ArrayList<>(items);
            mine.removeIf(it -> x.viewer.id.equals(givenBy.get(it.getUUID())) || notForTests(x, it)); // not what it just gave away
            if (healRun) mine.removeIf(it -> !isOverheal(it.getItem()));
            for (ItemEntity it : mine) { // one item at a time, never a scoop of the whole pile
                if (!it.isAlive() || it.distanceToSqr(m) > 0.36 || worth(x.viewer, it) <= 0) continue;
                pickUp(x.viewer, m, it);
                grabbed = true;
                break;
            }
            if (grabbed) {
                duel.regear(i);
                items.removeIf(it -> !it.isAlive());
                continue;
            }
            double behind = duel.disadvantage(i);
            ItemEntity best = null;
            double bestScore = 0;
            for (ItemEntity it : mine) {
                if (!it.isAlive() || taken.contains((ffa != null || ex.on() ? i : x.team) + ":" + it.getUUID()) || !duel.reaches(x, it.position())) continue;
                double worth = worth(x.viewer, it);
                if (worth <= 0) continue;
                double score = worth * (1 + behind) / (1 + Math.sqrt(it.distanceToSqr(m)));
                if (score > bestScore) {
                    bestScore = score;
                    best = it;
                }
            }
            double desire = !big() ? cfg.lootDesire : duel.resting || x.atFlag ? 0 : cfg.rvbLootDesire;
            if (best != null && bestScore >= desire) {
                x.lootTarget = best.position();
                taken.add((ffa != null || ex.on() ? i : x.team) + ":" + best.getUUID());
            }
        }
    }

    /** "!grab": the nearest thing it has a use for, one after the other, a different one for each teammate, until none is left around. */
    private void grab(int i, Duel.Fighter x, List<ItemEntity> items, java.util.Set<String> taken, Vec3 before, long t) {
        int side = ex.on() ? i : x.team;
        Mob m = x.mob;
        if (x.down) return;
        ItemEntity best = null;
        double least = Math.max(1, cfg.rvbGrabBlocks);
        for (ItemEntity it : items) {
            if (!it.isAlive() || x.leave.contains(it.getUUID()) || x.viewer.id.equals(givenBy.get(it.getUUID())) || taken.contains(side + ":" + it.getUUID()) || notForTests(x, it)) continue;
            double d = Math.sqrt(it.distanceToSqr(m));
            if (before != null && it.position().distanceToSqr(before) < 0.01) d -= 1.5; // not to and fro between two
            if (d >= least || worth(x.viewer, it) <= 0) continue;
            least = d;
            best = it;
        }
        if (best == null) {
            if (t - x.orderAt > 20) { // all picked up: back to the fight
                x.order = null;
                ClayArena.LOGGER.info("Clay Arena: {} has nothing left to grab", x.viewer.name);
            }
            return;
        }
        if (best.distanceToSqr(m) <= 0.49) {
            if (x.state != Duel.State.IDLE) return;
            m.swing(net.minecraft.world.InteractionHand.MAIN_HAND, true); // seen reaching down for it
            pickUp(x.viewer, m, best);
            duel.regear(i);
            x.goingFor = null;
            return;
        }
        if (!best.getUUID().equals(x.goingFor)) {
            x.goingFor = best.getUUID();
            x.goingSince = t;
        } else if (t - x.goingSince > 160) x.leave.add(best.getUUID()); // it cannot get there
        x.lootTarget = best.position();
        taken.add(side + ":" + best.getUUID());
    }

    /** What a real viewer lost is not for a test soldier. */
    private boolean notForTests(Duel.Fighter x, ItemEntity it) { return notForCrowd(x.viewer, it) || it.getTags().contains(Extraction.REAL) && x.viewer.id.startsWith("test:"); }

    private final Map<ItemEntity, Double> sameWorth = new java.util.IdentityHashMap<>();

    /** Abilities, power, health, scrolls and books: as good for anybody. -1: it depends on what somebody has. */
    private double sameWorth(ItemStack s) {
        var cd = s.get(DataComponents.CUSTOM_DATA);
        if (cd != null && cd.copyTag().contains("clayarena_fx")) return isOverheal(s) ? 4.0 : 1.5;
        if (Magic.present() && (MagicImpl.isScroll(s) || MagicImpl.isBook(s))) return MagicImpl.isBook(s) ? 2.0 : 1.2;
        return -1;
    }

    private double worth(Viewers.Viewer v, ItemEntity it) {
        if (noRoom(v, it)) return 0;
        Double w = sameWorth.get(it);
        double x = w != null ? w : lootWorth(v, it.getItem());
        return rvb.on() && duel != null && duel.resting ? Math.max(x, 0.05) : x; // after a won match everything is collected, what beats their own first
    }

    /** Collectors' targets after a crowd fight (each one walks to a different item). */
    private final Map<UUID, UUID> sweepTargets = new HashMap<>();
    private final Map<UUID, Stuck> sweepStuck = new HashMap<>();
    private final Map<UUID, Long> sweepPause = new HashMap<>();

    /**
     * After the fight the winning side collects the floor (after a crowd beats a very strong one, EVERY standing
     * winner goes for the loot, each to a different item, the best for it first, not just one soldier). True when clear.
     */
    private boolean sweepFloor(long t) {
        if (winner < 0 || duel == null) return true;
        List<Integer> crew = new ArrayList<>();
        for (int i = 0; i < duel.f.length; i++) {
            Duel.Fighter x = duel.f[i];
            if (x.team == winner && !x.down && x.mob.isAlive() && x.health > 0) crew.add(i);
        }
        if (crew.isEmpty() && king) return true; // a gift finished the king with nobody else standing: it stays on the floor
        if (crew.size() > 1) return sweepCrew(crew, t);
        Mob m = duel.f[winIdx].mob;
        if (!m.isAlive()) {
            magnet();
            return true;
        }
        List<ItemEntity> items = floorItems();
        items.removeIf(it -> noRoom(duel.f[winIdx].viewer, it));
        if (items.isEmpty()) return true;
        if (Soldiers.hasGoals(m)) Soldiers.stripAi(m);
        ItemEntity target = null;
        for (ItemEntity it : items) if (it.getUUID().equals(winTarget)) target = it;
        if (target == null) {
            double bd = Double.MAX_VALUE;
            for (ItemEntity it : items) {
                double d = it.distanceToSqr(m);
                if (d < bd) {
                    bd = d;
                    target = it;
                }
            }
            winTarget = target.getUUID();
            winBest = 1e9;
            winStuckSince = t;
        }
        boolean arrived = walk(m, target.position(), cfg.collectSpeed);
        if (!arrived) {
            if (winStuck == null) winStuck = new Stuck(m.position(), t, cfg.collectStuckTicks);
            int s = winStuck.check(m, t);
            if (s == Stuck.GIVE_UP) {
                m.teleportTo(target.getX(), target.getY(), target.getZ());
                arrived = true;
            } else if (s == Stuck.REPATH) {
                double a = random.nextDouble() * Math.PI * 2; // side-step off whatever it is caught on
                m.move(MoverType.SELF, new Vec3(Math.cos(a) * 0.4, 0, Math.sin(a) * 0.4));
            }
        }
        if (arrived) winStuck = null;
        if (arrived) {
            // one item at a time: it walks to each, bit by bit, instead of scooping up what it reaches first
            if (target.isAlive()) pickUp(duel.f[winIdx].viewer, m, target);
            winTarget = null;
        }
        return false;
    }

    private boolean sweepCrew(List<Integer> crew, long t) {
        List<ItemEntity> items = floorItems();
        items.removeIf(it -> crew.stream().allMatch(i -> noRoom(duel.f[i].viewer, it)));
        if (items.isEmpty()) {
            sweepTargets.clear();
            sweepStuck.clear();
            sweepPause.clear();
            return true;
        }
        Map<UUID, ItemEntity> byId = new HashMap<>();
        for (ItemEntity it : items) byId.put(it.getUUID(), it);
        java.util.Set<UUID> claimedNow = new java.util.HashSet<>();
        for (int i : crew) {
            UUID tg = sweepTargets.get(duel.f[i].mob.getUUID());
            if (tg != null && byId.containsKey(tg)) claimedNow.add(tg);
        }
        for (int i : crew) {
            Duel.Fighter x = duel.f[i];
            Mob m = x.mob;
            if (Soldiers.hasGoals(m)) Soldiers.stripAi(m);
            if (t < sweepPause.getOrDefault(m.getUUID(), 0L)) continue;
            ItemEntity target = byId.get(sweepTargets.get(m.getUUID()));
            if (target == null || !target.isAlive()) {
                target = null;
                double bs = -1;
                for (ItemEntity it : items) {
                    if (!it.isAlive() || noRoom(x.viewer, it)) continue;
                    // free items first (more collectors than items: share), the ones worth most to it, then the nearest
                    double s = (claimedNow.contains(it.getUUID()) ? 0.2 : 1) * (1 + 2 * lootWorth(x.viewer, it.getItem())) / (1 + Math.sqrt(it.distanceToSqr(m)));
                    if (s > bs) {
                        bs = s;
                        target = it;
                    }
                }
                if (target == null) continue;
                sweepTargets.put(m.getUUID(), target.getUUID());
                claimedNow.add(target.getUUID());
                sweepStuck.remove(m.getUUID());
            }
            boolean arrived = walk(m, target.position(), cfg.collectSpeed);
            if (!arrived) {
                Stuck st = sweepStuck.computeIfAbsent(m.getUUID(), k -> new Stuck(m.position(), t, cfg.collectStuckTicks));
                int s = st.check(m, t);
                if (s == Stuck.GIVE_UP) {
                    m.teleportTo(target.getX(), target.getY(), target.getZ());
                    arrived = true;
                } else if (s == Stuck.REPATH) {
                    double a = random.nextDouble() * Math.PI * 2;
                    m.move(MoverType.SELF, new Vec3(Math.cos(a) * 0.4, 0, Math.sin(a) * 0.4));
                }
            }
            if (arrived) {
                // only the one it went for (a pile is shared out, not scooped up by whoever stands closest), then a short beat
                sweepStuck.remove(m.getUUID());
                if (target.isAlive()) pickUp(x.viewer, m, target);
                sweepTargets.remove(m.getUUID());
                sweepPause.put(m.getUUID(), t + 8);
            }
        }
        return false;
    }

    /** Out of time: whatever is still on the floor goes to the winner anyway (it must collect everything). */
    private void magnet() {
        if (winner < 0 || duel == null) return;
        Mob m = duel != null && duel.f[winIdx].mob.isAlive() ? duel.f[winIdx].mob : null;
        if (m == null && king) return;
        for (ItemEntity it : floorItems()) { // a winning team shares it: each piece to whoever stands closest
            Viewers.Viewer to = duel.f[winIdx].viewer;
            Mob by = m;
            double bd = Double.MAX_VALUE;
            for (Duel.Fighter x : duel.f) {
                if (x.team != winner || x.down || !x.mob.isAlive() || x.mob.distanceToSqr(it) >= bd) continue;
                bd = x.mob.distanceToSqr(it);
                to = x.viewer;
                by = x.mob;
            }
            pickUp(to, by, it);
        }
    }

    // =====================================================================================================
    // the pink stress-test button

    public String stress() {
        stressCrowd.clear();
        for (int i = 0; i < cfg.stressViewers; i++) {
            String[] v = Station.fake(random);
            stressCrowd.add(v);
            ClayArena.ingest().offer(Station.join(v));
        }
        stressUntil = server.getTickCount() + cfg.stressSeconds * 20L;
        feed.add("STRESS TEST: " + cfg.stressViewers + " viewers join, random gifts and like spam for " + cfg.stressSeconds + "s", Feed.GOLD);
        return "Stress test started";
    }

    // =====================================================================================================
    // the orange full-test button: up to 100 viewers, constant likes, gifts and chat (press again to stop)

    private final List<String[]> fullCrowd = new ArrayList<>();
    private long fullUntil;
    private int fullJoined;

    static final String[] FULL_CHATS = {"lets gooo", "GG", "red is cooked", "blue got this", "PARRY HIM", "that was clean",
            "first time here!", "hi from Brazil", "who's winning?", "block block block", "W", "L", "my soldier is so tiny lol",
            "go Kai!", "send a rose!", "the clash was insane", "combo!!!", "how do I join?", "I'm next in line", "heavy incoming",
            "this is so good", "do a flip", "noooo", "clutch", "he's charging a big one", "taps taps taps", "hello chat",
            "best stream", "rematch!", "nice dodge"};

    public String fullTest() {
        if (fullUntil > server.getTickCount()) {
            fullUntil = 0;
            feed.add("FULL TEST stopped", Feed.GOLD);
            return "Full test stopped";
        }
        fullCrowd.clear();
        fullJoined = 0;
        int n = Math.max(1, Math.min(100, cfg.fullTestViewers));
        for (int i = 0; i < n; i++) fullCrowd.add(Station.fake(random));
        fullUntil = server.getTickCount() + Math.max(1, cfg.fullTestMinutes) * 60L * 20L;
        feed.add("FULL TEST: " + n + " viewers, constant likes, gifts and chat for " + cfg.fullTestMinutes + " min (press again to stop)", Feed.GOLD);
        return "Full test started";
    }

    /**
     * Red vs Blue tests: every test viewer taps for their own soldier, in the stands and on the field, each at their own
     * speed (some not at all, some very fast) and in bursts with breaks, as people do. Never for a real viewer.
     */
    private void testTaps(long t) {
        if (!big() || t % 10 != 0) return;
        for (Viewers.Viewer v : bigViewers()) {
            if (!v.id.startsWith("test:")) continue;
            int h = Math.floorMod(v.id.hashCode() * 31 + 7, 1000);
            double speed = new double[]{0, 1, 2, 4, 8, 16}[h % 6]; // likes a second
            if ((t / 20 + h) % 30 >= 10 + h % 15) continue;
            int n = (int) (speed / 2 + random.nextDouble());
            if (n > 0) ClayArena.ingest().offer(Station.like(new String[]{v.id, v.name}, n));
        }
    }

    private void tickFullTest(long t) {
        press.tick(t);
        testCrowd.tick(t);
        if (t >= fullUntil || fullCrowd.isEmpty()) return;
        testTaps(t);
        var in = ClayArena.ingest();
        // viewers arrive over the first ~10 s
        if (fullJoined < fullCrowd.size() && t % 2 == 0) in.offer(Station.join(fullCrowd.get(fullJoined++)));
        if (fullJoined == 0) return;
        // constant likes: both fighters and the crowd
        if (t % 20 == 0 && phase == Phase.FIGHT) { // once a second, only while a match is on: testLikesPerSecond likes to each fighter (15); the crowd doesn't power up
            int likes = Math.max(0, cfg.testLikesPerSecond);
            for (int i = 0; i < 2; i++) {
                Viewers.Viewer f = fighters[i];
                if (f != null && likes > 0) in.offer(Station.like(new String[]{f.id, f.name}, likes));
            }
        }
        // gifts
        if (t % 10 == 0) {
            String[] who;
            int f = random.nextInt(5);
            if (f < 2 && fighters[f] != null) who = new String[]{fighters[f].id, fighters[f].name};
            else who = fullCrowd.get(random.nextInt(fullJoined));
            double big = random.nextDouble();
            if (big() && big > 0.997) in.offer(TestPress.named(who, "TikTok Universe", 34999, 1));
            Object[] g = big < 0.015 ? new Object[]{"Galaxy", 1000} : big < 0.05 ? new Object[]{"Corgi", 299} : STRESS_GIFTS[random.nextInt(STRESS_GIFTS.length)];
            in.offer(TestPress.named(who, (String) g[0], (Integer) g[1], 1 + (random.nextDouble() < 0.2 ? random.nextInt(5) : 0)));
        }
        // random chat popping up over the soldiers
        if (random.nextDouble() < cfg.fullTestChatsPerSecond / 20.0) {
            String[] who;
            int f = random.nextInt(6);
            if (f < 2 && fighters[f] != null) who = new String[]{fighters[f].id, fighters[f].name};
            else who = fullCrowd.get(random.nextInt(fullJoined));
            if (ex.on() && random.nextInt(2) == 0) in.offer(Station.chat(who, random.nextInt(4) == 0 ? "!extract" : "!join"));
            else if (big() && random.nextInt(5) == 0) in.offer(Station.chat(who, "@" + fullCrowd.get(random.nextInt(fullJoined))[1] + " lets go"));
            else if (random.nextInt(3) == 0) in.offer(Station.chat(who, random.nextInt(3) == 0 ? TestPress.emote(random) : TestPress.ORDERS[random.nextInt(TestPress.ORDERS.length)]));
            else if (big() && random.nextInt(5) == 0 && !flags.here().isEmpty()) in.offer(Station.chat(who, (random.nextBoolean() ? "!run " : "") + flags.here().get(random.nextInt(flags.here().size())).name()));
            else in.offer(Station.chat(who, big() && random.nextInt(3) == 0 ? RVB_CHATS[random.nextInt(RVB_CHATS.length)] : FULL_CHATS[random.nextInt(FULL_CHATS.length)]));
        }
    }

    /** Rebuilds the test station once after buttons changed (new orange full-test button). */
    public void ensureStation() {
        if (cfg.center == null) return;
        try {
            fixCenter();
        } catch (RuntimeException ex) {
            ClayArena.LOGGER.warn("Clay Arena: could not check the arena centre: {}", ex.toString());
        }
        try {
            starryUnderfloor();
        } catch (RuntimeException ex) {
            ClayArena.LOGGER.warn("Clay Arena: could not place the end portal under the floor: {}", ex.toString());
        }
        try {
            GiftBarrels.calibrate(level(), base());
        } catch (RuntimeException ex) {
            ClayArena.LOGGER.warn("Clay Arena: could not set up the gift barrels: {}", ex.toString());
        }
        try {
            for (int i = 0; i < 4 && cfg.controlRoom != 0; i++) { // before the buttons are read
                if (i == 2 && cfg.extractionControlRoom == 0 || i == 3 && !cfg.ringNew()) continue;
                BlockPos at = i == 0 ? base() : i == 1 ? rvb.place(cfg) : i == 2 ? ex.place(cfg) : ringPos();
                String s = ControlRoom.renew(level(), at, i, cfg.roomButtonsPlaced), mode = i >= 2 ? null : ControlRoom.addMode(level(), at, i > 0, Extraction.ID, cfg.roomButtonsPlaced); // (the third room is a copy: it has it)
                if (mode != null) s = s == null ? mode : s + ", " + mode;
                if (s != null) ClayArena.LOGGER.info("Clay Arena: control room {}: {}", i + 1, s);
            }
            String r = calibrateButtons();
            ClayArena.LOGGER.info("Clay Arena: {}", r);
            if (cfg.controlRoom == 0 && !cfg.testButtons.isEmpty()) {
                ClayArena.LOGGER.info("Clay Arena: {}", ControlRoom.moveIn(level(), base(), cfg.testButtons));
                cfg.controlRoom = 1;
                ClayArena.LOGGER.info("Clay Arena: {}", calibrateButtons());
            }
            if (!cfg.testButtons.isEmpty()) return;
        } catch (RuntimeException ex) {
            ClayArena.LOGGER.warn("Clay Arena: could not read the test buttons: {}", ex.toString());
        }
        if (cfg.stationVersion >= Station.VERSION) return;
        try {
            ArenaBuilder.rebuildStation(level(), base(), cfg.radius, Station.list());
            cfg.stationVersion = Station.VERSION;
            ConfigIO.save(cfg);
            layout = ArenaBuilder.layout(base(), cfg.radius, Station.list());
            ClayArena.LOGGER.info("Clay Arena: test station rebuilt (version {})", Station.VERSION);
        } catch (RuntimeException ex) {
            ClayArena.LOGGER.warn("Clay Arena: could not rebuild the test station: {}", ex.toString());
        }
    }

    private static final Object[][] STRESS_GIFTS = {
            {"Rose", 1}, {"Rose", 1}, {"Rose", 1}, {"Rose", 1}, {"Rose", 1}, {"Rosa", 10}, {"Bouquet", 100}, {"Rose", 1},
            {"TikTok", 1}, {"Finger Heart", 5}, {"Doughnut", 30}, {"Perfume", 20}, {"Hand Hearts", 100}};

    private void tickStress(long t) {
        if (t >= stressUntil || stressCrowd.isEmpty()) return;
        if (t >= fullUntil) testTaps(t);
        var in = ClayArena.ingest();
        if (t % 20 == 0 && phase == Phase.FIGHT) { // once a second, only while a match is on: testLikesPerSecond likes to each fighter (15); the crowd doesn't power up
            int likes = Math.max(0, cfg.testLikesPerSecond);
            for (int i = 0; i < 2; i++) {
                Viewers.Viewer f = fighters[i];
                if (f != null && likes > 0) in.offer(Station.like(new String[]{f.id, f.name}, likes));
            }
        }
        if (t % 12 == 0) {
            String[] who;
            int f = random.nextInt(5);
            if (f < 2 && fighters[f] != null) who = new String[]{fighters[f].id, fighters[f].name};
            else who = stressCrowd.get(random.nextInt(stressCrowd.size()));
            double big = random.nextDouble();
            Object[] g = big < 0.02 ? new Object[]{"Galaxy", 1000} : big < 0.07 ? new Object[]{"Corgi", 299} : STRESS_GIFTS[random.nextInt(STRESS_GIFTS.length)];
            in.offer(TestPress.named(who, (String) g[0], (Integer) g[1], 1 + (random.nextDouble() < 0.2 ? random.nextInt(5) : 0)));
        }
    }

    private void clearFloorItems() {
        Vec3 c = center();
        if (c == null) return;
        AABB box = new AABB(c, c).inflate(cfg.ringRadius() + 2, 6, cfg.ringRadius() + 2);
        for (Entity e : level().getEntities((Entity) null, box, e -> e.getTags().contains(Soldiers.TAG))) e.discard();
        clearAway(level().getEntitiesOfClass(ItemEntity.class, box, it -> clutter(it.getItem())), "the arena was reset"); // gear stays for the next winner
    }

    // =====================================================================================================
    // spectacle

    final Showcase showcase = new Showcase(this);

    /** The showcase's impact in the same slow motion, unless a match is on. */
    void showcaseSlowMo() {
        if (duel != null || slowMoUntil > 0) return;
        slowMo(cfg.impactSlowMotion, cfg.impactSlowMotionMs);
        impactSlow = true;
    }

    /** The slow motion running now belongs to an impact frame. */
    private boolean impactSlow;

    /** The obsidian button (null = switch over). Off stops an impact frame that is running, at once. */
    String impactFrames(Boolean on) {
        cfg.impactFrames = on == null ? !cfg.impactFrames : on;
        ConfigIO.save(cfg);
        if (cfg.impactFrames) return "Impact frames ON (clean hits of " + Math.round(cfg.impactDamage) + "+ damage)";
        FxNet.impactStop();
        if (duel != null && duel.impact) {
            duel.impact = false;
            duel.slowMoMs = 0;
        }
        if (impactSlow && slowMoUntil > 0) {
            slowMoUntil = 0;
            server.tickRateManager().setTickRate(20f);
        }
        return "Impact frames OFF";
    }

    /** /arena impact test: the effect on the two fighters, without any damage. */
    String impactTest() {
        if (big()) return "Not during Red vs Blue or Extraction";
        if (!cfg.impactFrames) return "Impact frames are off";
        if (duel == null || !duel.bodiesValid()) return "Start a match first";
        duel.impact(duel.f[0], duel.f[1], duel.f[1].mob.position().add(0, duel.f[1].mob.getBbHeight() * 0.6, 0), cfg.impactDamage, Duel.Part.HEAD);
        return "Impact!";
    }

    private void slowMo(float rate, long ms) {
        impactSlow = false;
        if (cfg.slowMotionAlone && !hud.allHere(this)) return; // it slows the whole server, also for who is building somewhere else
        server.tickRateManager().setTickRate(Math.max(1f, rate));
        slowMoUntil = System.currentTimeMillis() + ms;
    }

    private void lightning(ServerLevel level, Vec3 at) {
        LightningBolt bolt = EntityType.LIGHTNING_BOLT.create(level);
        if (bolt == null) return;
        bolt.moveTo(at.x, at.y, at.z);
        bolt.setVisualOnly(true);
        bolt.setSilent(true); // one of ours: LightningMixin
        level.addFreshEntity(bolt);
    }

    private static final int[] FIREWORK_COLORS = {0xFF3B3B, 0x3B6BFF, 0xFFD23B, 0x3BFF7A, 0xFF3BE1, 0xFFFFFF, 0xFF8C1A};

    private void firework(ServerLevel level) {
        Vec3 c = center();
        double a = random.nextDouble() * Math.PI * 2, d = random.nextDouble() * (radius() + 4);
        int color = FIREWORK_COLORS[random.nextInt(FIREWORK_COLORS.length)];
        FireworkExplosion.Shape[] small = {FireworkExplosion.Shape.SMALL_BALL, FireworkExplosion.Shape.STAR, FireworkExplosion.Shape.BURST};
        FireworkExplosion.Shape shape = small[random.nextInt(small.length)];
        ItemStack rocket = new ItemStack(Items.FIREWORK_ROCKET);
        rocket.set(DataComponents.FIREWORKS, new Fireworks(random.nextInt(2), // lower: bursts just above the stands
                List.of(new FireworkExplosion(shape, IntList.of(color), IntList.of(FIREWORK_COLORS[random.nextInt(FIREWORK_COLORS.length)]), true, true))));
        FireworkRocketEntity e = new FireworkRocketEntity(level, c.x + Math.cos(a) * d, c.y + 1, c.z + Math.sin(a) * d, rocket);
        level.addFreshEntity(e);
    }

    // =====================================================================================================
    // test station

    public String station(String id, ServerPlayer p) {
        String said = press.press(id);
        if (said != null) {
            ClayArena.LOGGER.info("Clay Arena test button {}: {}", id, said);
            return said;
        }
        List<ViewerEvent> evs = Station.events(id, this, random);
        if (evs != null) {
            for (ViewerEvent e : evs) ClayArena.ingest().offer(e);
            return Station.label(id);
        }
        if ((ex.on() || ex.building()) && !id.equals(Extraction.ID) && Station.MODES.contains(id)) return ex.button(id);
        if (rvb.on() && !id.equals("rvb") && Station.MODES.contains(id)) return rvb.button(id);
        return switch (id) {
            case "next" -> {
                if (phase == Phase.INTRO || phase == Phase.FIGHT) endNow();
                yield startNext();
            }
            case "end" -> endNow();
            case "king" -> wantMode("king");
            case "rvb" -> rvb.button(id);
            case Extraction.ID -> rvb.building() ? "The Red vs Blue stadium is being built, a moment" : ex.button(id);
            case "room" -> room(p);
            case "mode_random" -> randomMode();
            case "mode_1v2", "mode_2v2", "mode_3v3", "mode_4v4", "mode_5v5", "mode_all", "ffa_5", "ffa_15", "ffa_gates" -> wantMode(id);
            case "mode_1v1" -> onlyOneVsOne();
            case "stadium" -> stadium.set(null);
            case "impact" -> impactFrames(null);
            case "fulltest" -> fullTest();
            case TestCrowd.CHAT, TestCrowd.TAPS, TestCrowd.ALL -> testCrowd.press(id, server.getTickCount());
            case "reset" -> {
                reset();
                mvp.clearBoard();
                yield "Everything reset, the top 10 too";
            }
            case "restart" -> Restart.press(this, p);
            case "drop_party" -> p != null && !server.isSingleplayerOwner(p.getGameProfile()) && !p.hasPermissions(2) ? "Only the owner of this world can start a drop party" : party.press(0);
            case "protect" -> {
                cfg.protect = !cfg.protect;
                ConfigIO.save(cfg);
                yield "Arena protection " + (cfg.protect ? "ON" : "OFF");
            }
            default -> "Unknown button";
        };
    }

    /** From an arena into its control room, and up again. */
    String room(ServerPlayer p) {
        if (p == null || cfg.center == null) return "Only for a player";
        boolean giant = ex.near(p), field = !giant && rvb.near(p), ring = !giant && !field && versus.near(p), stadium = giant || field || ring;
        BlockPos at = giant ? ex.place(cfg) : field ? rvb.place(cfg) : ring ? new BlockPos(cfg.versusCenter[0], cfg.versusCenter[1], cfg.versusCenter[2]) : base();
        boolean up = ControlRoom.inside(at, stadium, p.position());
        if (!up && !ControlRoom.there(level(), at, stadium)) return "There is no control room here";
        Vec3 v = !up ? ControlRoom.spot(at, stadium) : giant ? new ExtractionArena(level(), at).view() : field ? new RvbArena(level(), at).view() : Vec3.atBottomCenterOf(at).add(0, 12, 0);
        p.getAbilities().flying = up && p.getAbilities().mayfly;
        p.onUpdateAbilities();
        p.teleportTo(level(), v.x, v.y, v.z, 180, up ? 28 : -8);
        return up ? "Up to the arena (/arena room brings you back)" : "The control room";
    }

    /** The next n fights of the card for the boss bar. */
    public String queueLine(int n) {
        StringBuilder b = new StringBuilder();
        for (int i = cardAt + (onFloorIsCard ? 1 : 0); i < card.size() && n-- > 0; i++)
            b.append(b.isEmpty() ? "" : ", then ").append(card.get(i).mode.isEmpty() ? "" : modeName(card.get(i).mode) + ": ").append(card.get(i).brief(0) + " vs " + card.get(i).brief(1));
        return b.isEmpty() ? "a new fight card" : b.toString();
    }

    /** The fight card and the pool for the diamond block TVs. */
    private void sendCard() {
        List<String> fights = new ArrayList<>(), names = new ArrayList<>();
        String event = "";
        StringBuilder grudges = new StringBuilder();
        for (Bout p : card) {
            grudges.append(p.grudge ? '1' : '0');
            fights.add(p.tv(0));
            fights.add(p.tv(1));
            event = p.mode.isEmpty() ? "" : modeName(p.mode); // (its banner is over the last fight)
        }
        for (Viewers.Viewer v : pool()) if (names.size() < cfg.poolShown) names.add((char) ('0' + v.boosts(6000)) + v.name); // first what they did just now, for the symbols
        if (!cfg.cardMode.isEmpty()) event = "=" + modeName(cfg.cardMode); // the whole card is that
        else if (cfg.onlyOneVsOne) event = "";
        GuardNet.tvQueue(fights, onFloorIsCard, cardWon.toString(), event, grudges.toString(), names);
    }

    /** The line, without anyone in the match on the floor (team extras included). */
    public List<Viewers.Viewer> waitingLine() {
        return line();
    }

    public int queueSize() {
        return line().size();
    }

    public int seated() { return seatOf.size() + (big() ? 0 : gallery.count()); }

    public Component statusComponent() { return Component.literal(phase.name()); }
}
