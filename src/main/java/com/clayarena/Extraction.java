package com.clayarena;

import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Extraction: in and out of a giant arena, all the time. Everybody starts in the stands. "!join" (or its emote)
 * sends a soldier in through one of five entry gates; everybody fights everybody. What a soldier picks up it puts on and uses
 * at once (Gear.outfit), and it goes on the list of its finds (Viewer.found). "!extract" sends it to the extraction gate: whoever gets there keeps the sack. Whoever is knocked out drops
 * the sack and nothing else; what they came with stays theirs. Then back to the stands, and in again whenever they like.
 * It runs on the arena's own {@link Duel} (battle and ffa), so gifts, spells, bubbles, auras and the TV cameras work as always.
 * Server thread only.
 */
final class Extraction {
    static final String ID = "extraction", NAME = "EXTRACTION";
    /** On things a real viewer lost: test soldiers leave them alone. */
    static final String REAL = "clayarena_real";
    private static final String GATE_SIGN = "clayarena_gate_sign";
    private static final Pattern OUT = Pattern.compile("(?<![^\\s])!\\s?(?:extract(?:ion)?|exit|escape|evac)(?![\\p{L}\\p{N}])", Pattern.CASE_INSENSITIVE);
    private static final int GATES = ExtractionArena.GATES.length;
    /** How high the letters over a gate hang. */
    static final double SIGN = 9.5;

    private static final class Member {
        final Viewers.Viewer v;
        /** Knockouts, falls, and what they got out with, since the mode began. */
        int kos, falls, outs, brought;
        /** In the fight now; null while it is anywhere else. */
        Duel.Fighter x;
        /** Coming out of its gate, not fighting yet. */
        Mob out;
        /** Up in the stands, sitting or on its way. */
        Mob watching;
        Vec3 seat;
        boolean seated, backRow;
        /** In the crew's hands; whatever calls it (up) takes it out of them. */
        boolean held;
        /** Its last soldier is still walking off the field. */
        boolean leaving;
        /** Wants to go in, and since when (first come, first served). */
        boolean wants;
        long asked;
        /** Up from its seat, on the way down to a gate. */
        boolean called;
        /** On its way to the extraction gate. */
        boolean getsOut;
        /** The gate it came in through. */
        int gate = 1;
        long backAt, nextOrder;
        /** Shadow boxing on its seat. */
        ShadowBox box;
        Rvb.Order act;
        long actFrom, actUntil;
        /** What the soldier had already done before this run (its place in the fight remembers it). */
        int parries, headHits;

        Member(Viewers.Viewer v) { this.v = v; }

        boolean running() { return x != null || out != null; }
    }

    private static final class Trip {
        final Mob mob;
        final List<Vec3> way;
        final double speed;
        final long from;
        final boolean pit;
        final Runnable there;
        int at;
        long stuck;

        Trip(Mob mob, List<Vec3> way, double speed, long from, boolean pit, Runnable there) {
            this.mob = mob;
            this.way = way;
            this.speed = speed;
            this.from = from;
            this.pit = pit;
            this.there = there;
        }
    }

    private final Match match;
    private final Random random = new Random();
    private final Map<Viewers.Viewer, Member> members = new LinkedHashMap<>();
    private final Map<java.util.UUID, Object[]> cameFrom = new HashMap<>();
    private final List<Trip> trips = new ArrayList<>();
    /** Who has a health bar now, and until when at least; and the one in the middle of the view. */
    private final Map<Mob, Long> focus = new HashMap<>();
    private Mob focused;
    private boolean on, wanted;
    private ExtractionArena arena, building;
    private List<Vec3> seats = List.of(), hides = List.of();
    private long started, nextLoot;
    /** Going back to the arena: when (server tick, 0 = no), and which button was pressed. */
    private long endAt;
    private String backFor;
    private final int[] gateUp = new int[GATES], gateCount = new int[GATES];
    private final long[] gateMoved = new long[GATES], gateHold = new long[GATES], gateFree = new long[GATES], blown = new long[GATES];
    /** Galaxies whose sender is still running in. */
    private final Map<Viewers.Viewer, Integer> galaxies = new LinkedHashMap<>();

    final RvbFloor floor = new RvbFloor("clayarena-extraction", "clayarena-extraction-craters.txt");
    final Field field;
    final RvbLand land;

    Extraction(Match match) {
        this.match = match;
        field = new Ground();
        land = new RvbLand(match, field);
    }

    private final class Ground implements Field {
        @Override public String files() { return "clayarena-extraction"; }
        @Override public BlockPos c() { return arena.c; }
        @Override public FieldShape shape() { return ExtractionArena.SHAPE; }
        @Override public int top(int dx, int dz) { return arena.top(dx, dz); }
        @Override public List<String> biomes() { return match.config().rvbBiomes; }
        @Override public boolean here(Viewers.Viewer v) { return members.containsKey(v); }
        @Override public Mob star(Viewers.Viewer v) { return Extraction.this.star(v); }
        @Override public RvbFloor floor() { return floor; }
        @Override public void around(List<Vec3> out, double x, double z, double back) { arena.around(out, x, z, back); }
    }

    boolean on() { return on; }

    boolean building() { return building != null; }

    /** Asked for, and starts after the fight that is on. */
    boolean coming() { return wanted; }

    /** Everybody is walking out. */
    boolean leaving() { return on && endAt > 0; }

    /** Asked for: it starts when the fight that is on is over. */
    boolean wanted() { return wanted; }

    /** Everybody is on their way out. */
    boolean ending() { return endAt > 0; }

    ExtractionArena arena() { return arena; }

    Vec3 center() { return arena.middle(); }

    List<Vec3> cameras() { return arena.cameras(); }

    /** A gate's letters are in between. */
    boolean letters(Vec3 from, Vec3 to) { return arena != null && arena.letters(from, to); }

    Set<Viewers.Viewer> viewers() { return members.keySet(); }

    private long now() { return match.level().getServer().getTickCount(); }

    /** On the field, or running in. */
    boolean running(Viewers.Viewer v) {
        Member m = members.get(v);
        return on && m != null && m.running();
    }

    private int runners() {
        int n = 0;
        for (Member m : members.values()) if (m.running()) n++;
        return n;
    }

    BlockPos place(ArenaConfig cfg) {
        if (cfg.extractionCenter == null || cfg.extractionCenter.length != 3) cfg.extractionCenter = new int[]{cfg.center[0] + 800, cfg.center[1], cfg.center[2]};
        return new BlockPos(cfg.extractionCenter[0], cfg.extractionCenter[1], cfg.extractionCenter[2]);
    }

    /** In or around this arena. */
    boolean near(ServerPlayer p) {
        ArenaConfig cfg = match.config();
        return cfg.extractionArenaBuilt > 0 && cfg.center != null && p.level() == match.level() && p.position().distanceTo(Vec3.atCenterOf(place(cfg))) < 150;
    }

    // =====================================================================================================
    // on and off

    /** A game mode's button while this one is on, being built or asked for; or its own. */
    String button(String id) {
        boolean own = id.equals(ID);
        ClayArena.LOGGER.info("Clay Arena: button {} pressed (Extraction is {})", id, on ? "on" : building != null ? "being built" : wanted ? "waiting" : "off");
        if (building != null) return own ? stop() : "The extraction arena is being built: " + building.percent() + "%";
        if (!on) {
            if (wanted) {
                wanted = false;
                match.feed.add("EXTRACTION is off", Feed.GOLD);
                return "Extraction cancelled";
            }
            if (match.idle()) return start();
            wanted = true;
            match.feed.add("Coming up: EXTRACTION!", Feed.GOLD);
            return "Extraction starts after this fight (press again: never mind)";
        }
        if (endAt > 0) return "Everybody is on their way out, a few seconds";
        backFor = own ? null : id;
        match.hud.title(match.level().getServer(), "EVERYBODY OUT!", "All keep what they found");
        match.feed.add("Extraction is over: everybody gets out and keeps what they found!", Feed.GOLD);
        boolean any = false;
        for (Member m : new ArrayList<>(members.values())) {
            m.wants = false;
            if (m.x != null && !m.x.down) getOut(m);
            else if (m.out != null) turnBack(m);
            any |= m.leaving;
        }
        endAt = now() + (any ? 260 : 20);
        return "Back to the arena in a few seconds" + (own ? "" : ", then " + match.modeName(id));
    }

    String start() {
        ArenaConfig cfg = match.config();
        ClayArena.LOGGER.info("Clay Arena: Extraction is asked for");
        if (cfg.center == null) return "Build the arena first";
        if (on) return "Extraction is already on";
        if (match.rvb.on() || match.rvb.building()) return "Red vs Blue is on: go back to the arena first";
        if (building != null) return "The extraction arena is being built: " + building.percent() + "%";
        ExtractionArena a = new ExtractionArena(match.level(), place(cfg));
        if (cfg.extractionArenaBuilt <= 0) { // once; from then on it is the streamer's, whatever a later version would build
            String there = cfg.extractionArenaBuilt == 0 ? a.inTheWay() : null;
            if (there != null) return "The extraction arena's place is not empty (" + there + "). Set extractionCenter in clayarena.json to a free place";
            a.force(true);
            building = a;
            cfg.extractionArenaBuilt = -1; // begun: if the game closes now, the next press builds it to the end
            ConfigIO.save(cfg);
            return "Building the extraction arena, a few seconds...";
        }
        begin(a, false);
        return "EXTRACTION is on: !join to go in, !extract to get out";
    }

    private void begin(ExtractionArena a, boolean fresh) {
        ArenaConfig cfg = match.config();
        ServerLevel level = match.level();
        Map<String, ItemStack> cloth = match.banners.copies();
        match.clearFloor();
        arena = a;
        arena.force(true);
        on = true;
        wanted = false;
        backFor = null;
        endAt = 0;
        arena.land = land;
        floor.restore(level);
        land.open();
        if (fresh) land.fresh();
        match.flags.open(field, land);
        hides();
        seats = arena.seats();
        ExtractionArena here = arena;
        match.gallery.begin(new Gallery.Place() {
            @Override public Vec3 middle() { return here.middle(); }
            @Override public List<Vec3> way(Vec3 seat) { return here.way(seat); }
            @Override public List<Vec3> across(Vec3 from, Vec3 to) { return here.across(from, to); }
        }, cfg.crowdBattles ? Figures.dense(level, seats, arena.middle(), cfg) : seats, seats.size(), true, here::depth, i -> i < seats.size() && reserved().contains(seats.get(i)));
        sweep();
        // left from the last time: only health and lone sticks go, gear waits for whoever gets there
        match.clearAway(level.getEntitiesOfClass(ItemEntity.class, AABB.ofSize(arena.middle(), 110, 24, 110), it -> match.clutter(it.getItem())), "Extraction opens");
        for (int g = 0; g < GATES; g++) {
            arena.gate(g, 0);
            gateUp[g] = gateCount[g] = 0;
            gateHold[g] = gateFree[g] = blown[g] = 0;
        }
        members.clear();
        trips.clear();
        galaxies.clear();
        started = now();
        nextLoot = started + 60;
        supplies.clear();
        opened = false;
        Duel d = new Duel(cfg, arena.middle(), new Duel.Fighter[0], (text, color) -> { }, now());
        d.battle = true;
        d.ffa = true; // everybody against everybody
        d.radius = ExtractionArena.FIELD;
        match.battle(d);
        hang(cloth);
        signs();
        if (cfg.extractionControlRoom == 0) {
            ClayArena.LOGGER.info("Clay Arena: {}", ControlRoom.copy(level, match.base(), arena.c));
            cfg.extractionControlRoom = 1;
            ConfigIO.save(cfg);
        }
        for (ServerPlayer p : level.getServer().getPlayerList().getPlayers()) {
            boolean room = ControlRoom.inside(match.ringPos(), match.config().ringNew(), p.position()) || ControlRoom.inside(arena.c, true, p.position());
            if (!ClayArena.isCamera(p) && !(p.level() == level && (room || Hud.at(p, match.home(), match.config().ringRadius(), 30, 3)))) continue; // whoever is building somewhere else stays there
            cameFrom.put(p.getUUID(), new Object[]{p.serverLevel(), p.position(), p.getYRot(), p.getXRot()});
            if (room && p.level() == level && ControlRoom.there(level, arena.c, true)) { // from control room to control room
                Vec3 v = ControlRoom.spot(arena.c, true);
                p.teleportTo(level, v.x, v.y, v.z, 180, -8);
                continue;
            }
            if (p.mayBuild() || p.isSpectator()) p.getAbilities().flying = p.getAbilities().mayfly;
            p.onUpdateAbilities();
            Vec3 v = arena.view();
            p.teleportTo(level, v.x, v.y, v.z, 180, 28);
        }
        for (Viewers.Viewer v : match.viewers.all()) if (!v.away) join(v);
        match.hud.title(level.getServer(), NAME, "!join to go in, !extract to get out");
        ClayArena.LOGGER.info("Clay Arena: Extraction starts with {} viewers", members.size());
    }

    /** At once, without the walk out: everybody keeps what they found. */
    String stop() {
        if (building != null) {
            building.force(false);
            building = null;
            return "Stopped building the extraction arena";
        }
        if (!on) return "Extraction is not on";
        close();
        ClayArena.later(30, () -> { // once the old arena is loaded around the streamer again
            if (ClayArena.match() == match && !on && !match.rvb.on()) match.seatEveryone();
        });
        return "Extraction is over, back to the arena";
    }

    /** Everything away: the mode ends, the arena resets or the world closes. */
    void close() {
        if (building != null) building.force(false);
        building = null;
        if (!on) return;
        for (Member m : members.values()) {
            gone(m);
            match.bringHome(m.v, "the mode ends");
        }
        members.clear();
        match.gallery.close();
        trips.clear();
        galaxies.clear();
        floor.restore(match.level());
        land.close();
        match.flags.close();
        for (int g = 0; g < GATES; g++) arena.gate(g, 0);
        focus.clear();
        on = false;
        endAt = 0;
        match.battle(null);
        sweep();
        for (ServerPlayer p : match.level().getServer().getPlayerList().getPlayers()) {
            Object[] f = cameFrom.get(p.getUUID());
            if (f == null && !ClayArena.isCamera(p) && !(p.level() == match.level() && (ControlRoom.inside(arena.c, true, p.position()) || Hud.at(p, arena.middle(), ExtractionArena.FIELD, 30, 3)))) continue; // not one of ours
            if (f == null || f[0] == match.level() && ((Vec3) f[1]).distanceTo(arena.middle()) < 200) f = new Object[]{match.level(), match.home().add(0, 12, 0), p.getYRot(), 40f}; // the game was closed in here once
            if (ControlRoom.inside(arena.c, true, p.position()) && p.level() == match.level() && ControlRoom.there(match.level(), match.ringPos(), match.config().ringNew())) f = new Object[]{match.level(), ControlRoom.spot(match.ringPos(), match.config().ringNew()), 180f, -8f};
            if (p.level() == match.level() && p.position().distanceTo(arena.middle()) < 200) {
                Vec3 v = (Vec3) f[1];
                p.teleportTo((ServerLevel) f[0], v.x, v.y, v.z, (Float) f[2], (Float) f[3]);
            }
        }
        cameFrom.clear();
        GuardNet.teams(List.of(), List.of());
        arena.force(false);
    }

    /** Every soldier, seat and gate sign in here. (Things on the ground stay.) */
    private void sweep() {
        for (Entity e : match.level().getEntities((Entity) null, AABB.ofSize(arena.middle(), 170, 90, 170),
                e -> e.getTags().contains(Soldiers.TAG) || e.getTags().contains(Soldiers.AUDIENCE_TAG) || e.getTags().contains(Match.SEAT_TAG) || e.getTags().contains(GATE_SIGN))) e.discard();
    }

    /** To this arena to build in it, without a game, and back again. */
    String visit(ServerPlayer p) {
        ArenaConfig cfg = match.config();
        if (p == null || cfg.center == null) return "Only for a player, and with an arena";
        if (cfg.extractionArenaBuilt <= 0) return "It is not built yet: press the EXTRACTION button once";
        Vec3 there = new ExtractionArena(match.level(), place(cfg)).view(), to = near(p) ? match.home().add(0, 12, 0) : there;
        p.getAbilities().flying = p.getAbilities().mayfly;
        p.onUpdateAbilities();
        p.teleportTo(match.level(), to.x, to.y, to.z, 180, 28);
        return to == there ? "The extraction arena. /arena extraction visit brings you back" : "The arena";
    }

    /** The whole arena new, everything built in it by hand is gone. */
    String rebuild() {
        if (on || building != null) return "Extraction is on: go back to the arena first";
        if (match.rvb.on() || match.rvb.building()) return "Red vs Blue is on: go back to the arena first";
        match.config().extractionArenaBuilt = -1;
        match.config().extractionBannersHung.clear();
        return start();
    }

    /** In here while the mode is on: gifts and spells break nothing. */
    boolean inside(BlockPos p) { return on && Vec3.atCenterOf(p).distanceTo(arena.middle()) < 106; }

    /** One of its buttons: a button on (or beside) pink glazed terracotta in this arena. */
    boolean isButton(BlockPos p) {
        ServerLevel l = match.level();
        ArenaConfig cfg = match.config();
        if (cfg.extractionArenaBuilt <= 0 || cfg.center == null || !(l.getBlockState(p).getBlock() instanceof net.minecraft.world.level.block.ButtonBlock) || Vec3.atCenterOf(p).distanceTo(Vec3.atCenterOf(place(cfg))) > 106) return false;
        for (net.minecraft.core.Direction d : net.minecraft.core.Direction.values()) if (l.getBlockState(p.relative(d)).is(net.minecraft.world.level.block.Blocks.PINK_GLAZED_TERRACOTTA)) return true;
        return false;
    }

    /** Somebody comes into the world in here while the arena is on (the game was closed in here): over to the arena. */
    void bring(ServerPlayer p) {
        if (on || building != null || match.config().center == null || !near(p)) return;
        BlockPos c = place(match.config()), home = BlockPos.containing(match.home());
        boolean room = ControlRoom.inside(c, true, p.position()) && ControlRoom.there(match.level(), home, match.config().ringNew());
        Vec3 v = room ? ControlRoom.spot(home, match.config().ringNew()) : match.home().add(0, 12, 0);
        if (!room) p.getAbilities().flying = p.getAbilities().mayfly;
        p.onUpdateAbilities();
        p.teleportTo(match.level(), v.x, v.y, v.z, room ? 180 : p.getYRot(), room ? -8 : 40);
    }

    /** The old arena's banners hang here too; the ones already up only change their words (Banners does that). */
    private void hang(Map<String, ItemStack> cloth) {
        cloth.keySet().removeAll(match.banners.up(arena.middle()));
        List<String> before = match.config().extractionBannersHung; // taken down or moved away by hand: it stays that way
        cloth.keySet().removeAll(before);
        if (cloth.isEmpty()) return;
        before.addAll(cloth.keySet());
        ConfigIO.save(match.config());
        var spots = arena.bannerSpots();
        List<ItemStack> all = new ArrayList<>(cloth.values());
        int n = Math.min(all.size(), spots.size());
        for (int i = 0; i < n; i++) {
            var s = spots.get((int) ((long) i * spots.size() / n));
            arena.banner(s.getKey(), s.getValue(), all.get(i));
        }
        ClayArena.LOGGER.info("Clay Arena: {} banners hung in the extraction arena", n);
    }

    /** What each gate is, in big letters over it. They go with the mode. */
    private void signs() {
        for (int g = 0; g < GATES; g++) {
            Entity e = EntityType.TEXT_DISPLAY.create(match.level());
            if (e == null) return;
            boolean out = g == ExtractionArena.OUT;
            CompoundTag t = new CompoundTag(), size = new CompoundTag();
            t.putString("text", Component.Serializer.toJson(Component.literal(out ? "EXTRACTION" : "ENTRY " + g).withStyle(out ? ChatFormatting.GREEN : ChatFormatting.YELLOW, ChatFormatting.BOLD), match.level().registryAccess()));
            t.putString("billboard", "center"); t.putString("alignment", "center");
            t.putFloat("view_range", 4);
            t.putInt("background", 0); // no dark box over names behind it
            for (String k : new String[]{"left_rotation", "right_rotation", "translation", "scale"}) {
                var l = new net.minecraft.nbt.ListTag();
                for (int i = 0; i < (k.endsWith("rotation") ? 4 : 3); i++) l.add(net.minecraft.nbt.FloatTag.valueOf(k.equals("scale") ? out ? 5 : 6 : k.endsWith("rotation") && i == 3 ? 1 : 0));
                size.put(k, l);
            }
            t.put("transformation", size);
            e.load(t);
            Vec3 p = arena.on(g, 48.2, 0);
            e.moveTo(p.x, p.y + SIGN, p.z, 0, 0); // over the front rows: lower, the stands cut the letters off
            e.addTag(GATE_SIGN);
            match.level().addFreshEntity(e);
        }
    }

    private void hides() { hides = land.hides() == null ? List.of() : land.hides(); }

    // =====================================================================================================
    // who is here

    /** Somebody is watching: a seat in the stands. */
    void join(Viewers.Viewer v) {
        if (!on || v.away || members.containsKey(v)) return;
        members.put(v, new Member(v));
        match.gallery.here(v);
        String said = v.name + " is here. !join to go in!";
        if (now() - started < 100) match.feed.quiet(said, Feed.NEUTRAL); // everybody at once
        else match.feed.add(said, Feed.GOLD);
    }

    /** "!join": down from the stands and in through an entry gate, or in line if the field is full. False: it is in already. */
    boolean wantIn(Viewers.Viewer v) {
        join(v);
        Member m = members.get(v);
        if (m == null || m.running() || m.wants || endAt > 0) return false;
        m.wants = true;
        m.asked = now();
        int most = most();
        if (runners() >= most) {
            int line = 0;
            for (Member o : members.values()) if (o.wants) line++;
            match.feed.add(v.name + " is number " + line + " in line, the arena is full", Feed.GOLD);
        }
        ClayArena.LOGGER.info("Clay Arena extraction: {} wants in", v.name);
        return true;
    }

    private int most() { return Math.max(1, match.config().extractionFighters); }

    /** "!extract": it runs for the extraction gate. False: it isn't on the field. */
    boolean wantOut(Viewers.Viewer v) {
        Member m = members.get(v);
        if (m == null) return false;
        if (m.x == null || m.x.down) {
            if (!m.wants) return false;
            m.wants = false; // still in line, or on the stairs: never mind
            return true;
        }
        if (m.getsOut) return true;
        m.getsOut = true;
        match.feed.add(v.name + " runs for the extraction gate" + (v.found.isEmpty() ? "!" : " with " + things(v.found.size()) + "!"), Feed.GOLD);
        ClayArena.LOGGER.info("Clay Arena extraction: {} wants out with {} things", v.name, v.found.size());
        return true;
    }

    /** On the way to the extraction gate. */
    boolean getsOut(Viewers.Viewer v) {
        Member m = members.get(v);
        return m != null && m.getsOut;
    }

    /** Sent somewhere else on the field: it stays in after all. */
    void staysIn(Viewers.Viewer v) {
        Member m = members.get(v);
        if (m == null || !m.getsOut) return;
        m.getsOut = false;
        if (m.x != null) m.x.order = null;
    }

    /** In the stands, and hasn't asked to go in. */
    boolean idle(Viewers.Viewer v) {
        Member m = members.get(v);
        return m != null && !m.wants && !m.running();
    }

    private static String things(int n) { return n + (n == 1 ? " item" : " items"); }

    /** Sits out ("!afk", or picked in Discord): out of the line; from the field through the extraction gate like everybody. */
    void sitOut(Viewers.Viewer v) {
        Member m = members.get(v);
        if (m == null || !v.sitOut) return;
        m.wants = false;
        if (m.x != null) wantOut(v);
    }

    /** "!afk": up from its seat and out, and in again to one in the back row. */
    void toTheBack(Viewers.Viewer v) {
        Member m = members.get(v);
        if (m != null && m.watching != null && !m.called) down(m);
    }

    /** They left the stream (or have been quiet for very long): their soldier walks out, with everything it has and found. */
    void leave(Viewers.Viewer v) {
        Member m = members.remove(v);
        if (m == null) return;
        galaxies.remove(v);
        match.gallery.leave(v);
        if (m.x != null && !m.x.down) getOut(m);
        else if (m.watching != null) {
            Mob mob = m.watching;
            up(m);
            m.watching = null;
            trip(mob, back(mob, m.seat), 0.15, 0, false, mob::discard);
        }
        gone(m);
        match.bringHome(v, "leaves");
    }

    /** Into somebody's hand ({@link Hands}): only from its seat, and the seat stays its own. */
    boolean hold(Viewers.Viewer v, Mob mob) {
        Member m = members.get(v);
        if (m == null || m.watching != mob || !m.seated || m.called) return false;
        up(m);
        m.act = null;
        m.held = true;
        return true;
    }

    boolean held(Viewers.Viewer v, Mob mob) {
        Member m = members.get(v);
        return m != null && m.held && m.watching == mob;
    }

    void sitBack(Viewers.Viewer v) {
        Member m = members.get(v);
        if (m == null || !m.held || m.watching == null) return;
        up(m);
        sit(m);
    }

    /** A hammer: gone at once, with everything it has. */
    void vanish(Viewers.Viewer v) {
        Member m = members.remove(v);
        if (m != null) gone(m);
        match.bringHome(v, "is sent out");
    }

    /** Its soldier is gone at once (the mode ends, or it goes somewhere by magic). */
    private void gone(Member m) {
        match.gallery.out(m.v);
        Mob w = m.watching, o = m.out;
        if (w != null) {
            up(m);
            w.discard();
        }
        if (o != null) o.discard();
        trips.removeIf(t -> t.mob == w || t.mob == o);
        m.watching = m.out = null;
        m.called = false;
        if (m.x == null) return;
        Mob mob = m.x.mob;
        release(m);
        mob.discard();
    }

    /** Out of the fight, unharmed. Extra health goes with them. */
    private void release(Member m) {
        lived(m);
        GuardNet.health(m.x.mob, -1, -1, 0);
        Rvb.offSeat(m.x);
        m.x.mob.setShiftKeyDown(false);
        if (!m.x.down) m.v.carriedHealth = m.x.health > match.config().fighterMaxHealth ? m.x.health : -1;
        m.x.down = m.x.downHandled = m.x.released = true;
        focus.remove(m.x.mob);
        m.x = null;
        m.getsOut = false;
    }

    private void lived(Member m) { match.mvp.life(m.v, m.x.parries - m.parries, m.x.headHits - m.headHits, m.x.hardest); }

    /** It made it: the sack is theirs, and it walks out through the extraction gate. */
    private void getOut(Member m) {
        Mob mob = m.x.mob;
        int n = m.v.found.size();
        release(m);
        m.outs++;
        m.brought += n;
        if (n == 0) ClayArena.LOGGER.info("Clay Arena extraction: {} gets out with nothing", m.v.name);
        match.bringHome(m.v, "gets out");
        match.feed.add(m.v.name + (n == 0 ? " gets out!" : " GETS OUT with " + things(n) + "!"), Feed.GOLD);
        ServerLevel level = match.level();
        level.sendParticles(ParticleTypes.HAPPY_VILLAGER, mob.getX(), mob.getY() + 0.5, mob.getZ(), 24, 0.35, 0.4, 0.35, 0);
        level.playSound(null, mob.blockPosition(), SoundEvents.PLAYER_LEVELUP, SoundSource.NEUTRAL, 1.2f, 1.4f);
        mob.setInvulnerable(true);
        mob.setNoAi(true);
        List<Vec3> way = arena.exit(mob.position());
        double far = 0;
        Vec3 at = mob.position();
        for (Vec3 p : way) {
            far += flat(at, p);
            at = p;
        }
        m.leaving = true;
        trip(mob, way, Math.max(0.2, far / 220 / Soldiers.pace()), 0, true, () -> { // out within 12 seconds, however far it is (the mode ends)
            mob.discard();
            m.leaving = false;
            m.backAt = now() + 10;
        });
    }

    /** On its way in when the mode ends: it turns round. */
    private void turnBack(Member m) {
        Mob mob = m.out;
        m.out = null;
        m.leaving = true;
        List<Vec3> way = new ArrayList<>(arena.march(m.gate, 0, 0));
        java.util.Collections.reverse(way);
        way.removeIf(p -> flat(p, arena.middle()) < flat(mob.position(), arena.middle()));
        if (way.isEmpty()) way.add(mob.position());
        trip(mob, way, 0.2, 0, true, () -> {
            m.leaving = false;
            mob.discard();
            m.backAt = now() + 10;
        });
    }

    private Mob soldier(Member m, Vec3 p) {
        ArenaConfig cfg = match.config();
        Vec3 c = arena.middle();
        Mob mob = Soldiers.spawn(match.level(), p, (float) Math.toDegrees(Math.atan2(c.z - p.z, c.x - p.x)) - 90, m.v.material, cfg, m.v.name, ChatFormatting.WHITE, m.v);
        Soldiers.attribute(mob, Attributes.STEP_HEIGHT, 1.1);
        mob.refreshDimensions();
        mob.setCanPickUpLoot(false);
        return mob;
    }

    /** From here on it can hit and be hit. */
    private void fight(Member m, Mob mob) {
        m.x = match.enterBattle(mob, m.v, ChatFormatting.WHITE, 0, true);
        m.parries = m.x.parries;
        m.headHits = m.x.headHits;
        m.getsOut = false;
        match.flags.arrives(m.v, m.x);
    }

    /** The middle of everybody who fights in there, from the middle of the field; null: nobody. */
    private Vec3 thick() {
        Vec3 sum = Vec3.ZERO;
        int n = 0;
        for (Member m : members.values()) if (m.x != null && !m.x.down) {
            sum = sum.add(m.x.mob.position().subtract(arena.middle()).multiply(1, 0, 1));
            n++;
        }
        return n == 0 ? null : sum.scale(1.0 / n);
    }

    /** So few on this giant field that they have to be brought together. */
    private boolean few() { return runners() < 12; }

    /** The entry gate with the fewest soldiers around it; with only a few inside, one that isn't at the other end of the field. */
    private int quietGate() {
        int best = 1;
        Vec3 thick = few() ? thick() : null;
        double least = 1e9;
        for (int g = 1; g < GATES; g++) {
            Vec3 at = arena.on(g, 40, 0);
            double n = random.nextDouble();
            for (Member m : members.values()) {
                Mob b = m.x != null ? m.x.mob : m.out;
                if (b != null && flat(b.position(), at) < 18) n++;
            }
            if (thick != null) n += flat(at, arena.middle().add(thick)) / 25;
            if (n < least) {
                least = n;
                best = g;
            }
        }
        return best;
    }

    /** Out of the room behind an entry gate, running. */
    private void launch(Member m, long t) {
        m.wants = m.called = false;
        int g = m.gate = quietGate();
        gateFree[g] = Math.max(gateFree[g] + 3, t + 4);
        List<Vec3> way = arena.march(g, gateCount[g]++ % 40, (random.nextDouble() - 0.5) * 22);
        Mob mob = m.out = soldier(m, way.get(0));
        mob.setInvulnerable(true);
        mob.setNoAi(true);
        trip(mob, way, 0.2, gateFree[g], true, () -> {
            m.out = null;
            mob.setInvulnerable(false);
            mob.setNoAi(false);
            fight(m, mob);
        });
        match.feed.quiet(m.v.name + " comes in through gate " + g, Feed.NEUTRAL);
        ClayArena.LOGGER.info("Clay Arena extraction: {} comes in through gate {}, {} on the field", m.v.name, g, runners());
    }

    /** A Galaxy: whoever sent it is on the field at once. Returns their place in the fight, or -1. */
    int enterNow(Viewers.Viewer v) {
        join(v);
        Member m = members.get(v);
        if (m == null || endAt > 0) return -1;
        if (m.x == null) {
            gone(m);
            m.wants = false;
            m.gate = quietGate();
            Vec3 p = null;
            for (int k = 0; k < 12 && (p == null || !arena.free(p)); k++) { // out of the smoke in its gate
                Vec3 q = arena.on(m.gate, 46.5 - random.nextDouble(), (random.nextDouble() - 0.5) * 3).subtract(arena.middle());
                p = arena.ground(q.x, q.z);
            }
            fight(m, soldier(m, p));
        }
        return match.duel.indexOf(m.x);
    }

    /** A Galaxy was sent: the gate its sender came through is blown open and the field turns to glass from there. */
    void galaxy(Viewers.Viewer v, int count) {
        Member m = members.get(v);
        if (m == null) return;
        if (m.x == null) {
            galaxies.merge(v, count, Integer::sum);
            return;
        }
        ServerLevel level = match.level();
        long t = now();
        int g = m.gate;
        Vec3 at = arena.gateAt(g).add(0, 1.2, 0);
        boolean again = blown[g] > t;
        blown[g] = t + 400;
        gateHold[g] = 0;
        if (!again) { // (a combo: it lies in pieces already)
            arena.blowOpen(g);
            level.sendParticles(ParticleTypes.EXPLOSION_EMITTER, at.x, at.y, at.z, 3, 0.8, 0.8, 0.8, 0);
            level.sendParticles(ParticleTypes.SONIC_BOOM, at.x, at.y, at.z, 1, 0, 0, 0, 0);
            level.playSound(null, BlockPos.containing(at), SoundEvents.GENERIC_EXPLODE.value(), SoundSource.BLOCKS, 3f, 0.8f);
            for (int i = 0; i < match.duel.f.length; i++) {
                Duel.Fighter x = match.duel.f[i];
                double d = x.mob.position().distanceTo(at);
                if (!x.down && x != m.x && d < 12) match.duel.fling(i, x.mob.position().subtract(at), match.config().galaxyFling * (1.2 - d / 16));
            }
        }
        land.glass(arena.gateAt(g), count);
    }

    /** The most expensive gift: the battlefield becomes the next biome, out of its sender's soldier. */
    void biome(Viewers.Viewer v, int count) {
        join(v);
        land.next(v, count);
    }

    /** Its soldier on the field, for the change of the battlefield. Not there: it lands in the thick of the fight. Null: not now. */
    Mob star(Viewers.Viewer v) {
        Member m = members.get(v);
        if (m == null || m.leaving || m.out != null || endAt > 0) return null;
        if (m.x != null) return m.x.down ? null : m.x.mob;
        Vec3 mid = Vec3.ZERO, p = null;
        int n = 0;
        for (Duel.Fighter x : match.duel.f) if (!x.down) {
            mid = mid.add(x.mob.position().subtract(arena.middle()).multiply(1, 0, 1));
            n++;
        }
        if (n > 0) mid = mid.scale(1.0 / n);
        if (mid.length() > 30) mid = mid.normalize().scale(30);
        for (int k = 0; k < 40 && (p == null || !arena.free(p)); k++) p = arena.ground(mid.x + Math.cos(k * 2.4) * 0.12 * k, mid.z + Math.sin(k * 2.4) * 0.12 * k);
        gone(m);
        m.wants = false;
        fight(m, soldier(m, p));
        for (int i = 0; i < 24; i++) match.level().sendParticles(ParticleTypes.REVERSE_PORTAL, p.x, p.y + 0.25 * i, p.z, 5, 0.2, 0.1, 0.2, 0.03);
        match.level().playSound(null, BlockPos.containing(p), SoundEvents.ENDERMAN_TELEPORT, SoundSource.BLOCKS, 2f, 0.6f);
        ClayArena.LOGGER.info("Clay Arena: {} lands in the fight to change the battlefield", v.name);
        return m.x.mob;
    }

    /** A God Wand spell tears up the field here. Returns what broke. */
    List<BlockPos> dig(Vec3 at, double radius, int deep, List<BlockState> states) {
        return on && floor.still() && !land.changing() ? floor.scars.dig(match.level(), field, at, radius, deep, states) : List.of();
    }

    // ---- the stands -------------------------------------------------------------------------------------------

    private Set<Vec3> reserved = Set.of();
    private long reservedAt = -1;

    /** The seats of those with a real soldier (they keep them while they are on the field). */
    private Set<Vec3> reserved() {
        if (reservedAt != now()) {
            reservedAt = now();
            reserved = new HashSet<>();
            for (Member m : members.values()) if (m.seat != null) reserved.add(m.seat);
        }
        return reserved;
    }

    /** How many sit there as real soldiers; everybody else is a figure. */
    private int realSeats(ArenaConfig cfg) { return cfg.crowdGroups && cfg.crowdBattles && members.size() >= cfg.crowdFrom ? Math.min(cfg.extractionSeated, cfg.rvbRealSeats) : cfg.extractionSeated; }

    /** From a figure to a real soldier in the same place. */
    private void real(Member m) {
        Vec3 p = match.gallery.out(m.v);
        if (p == null) return;
        m.seat = p;
        reservedAt = -1;
        m.watching = Soldiers.spawnAudience(match.level(), p, 0, m.v.material, match.config(), m.v.name, m.v);
        m.act = null;
        m.called = false;
        sit(m);
    }

    /** Who has been quiet the longest of the real ones becomes a figure if there are too many of them, or if somebody talked their way to the front. */
    private void swap(ArenaConfig cfg, int here) {
        Viewers.Viewer up = match.gallery.next();
        int most = realSeats(cfg);
        if (here < most) {
            if (up != null) real(members.get(up));
            return;
        }
        if (here == most && up == null) return;
        Member quiet = null;
        for (Member m : members.values()) if (m.watching != null && m.seated && !m.called && !m.wants && m.box == null && m.act == null && (quiet == null || m.v.lastSeen < quiet.v.lastSeen)) quiet = m;
        if (quiet == null || here == most && quiet.v.lastSeen >= up.lastSeen) return;
        int seat = match.gallery.seats.indexOf(quiet.seat);
        Mob mob = quiet.watching;
        float yaw = mob.getYRot();
        up(quiet);
        quiet.watching = null;
        quiet.seat = null;
        reservedAt = -1;
        mob.discard();
        if (seat >= 0) match.gallery.sit(quiet.v, seat, yaw);
        if (here == most) real(members.get(up));
    }

    /** Up into the stands: out of the corridor, down the stairs to its own seat. at once: already sitting there (the mode begins). */
    private void watch(Member m, boolean atOnce) {
        if (m.backRow != m.v.afk) m.seat = null; // "!afk", or back from it: another seat
        if (m.seat == null) {
            m.backRow = m.v.afk;
            Set<Vec3> taken = new HashSet<>();
            for (Member o : members.values()) if (o.seat != null) taken.add(o.seat);
            Vec3 c = arena.middle();
            int own = match.gallery.place(m.v);
            if (own >= 0) m.seat = seats.get(own);
            else if (m.backRow) m.seat = seats.stream().filter(s -> !taken.contains(s)).max(Comparator.comparingDouble(s -> Math.round(flat(s, c)))).orElse(null);
            else for (Vec3 s : seats) if (!taken.contains(s)) {
                m.seat = s;
                break;
            }
            if (m.seat == null) return; // full: they stay behind the doors
            reservedAt = -1;
            match.gallery.makeRoom(match.gallery.seats.indexOf(m.seat));
        }
        List<Vec3> way = arena.way(m.seat);
        Vec3 p = atOnce ? m.seat : way.get(0);
        Mob mob = m.watching = Soldiers.spawnAudience(match.level(), new Vec3(p.x, arena.floor(p.x, p.z), p.z), 0, m.v.material, match.config(), m.v.name, m.v);
        m.act = null;
        m.called = false;
        if (atOnce) sit(m);
        else trip(mob, way, 0.16, 0, false, () -> sit(m));
    }

    /** Fight commands from a seat: shadow boxing. call null: a bit of everything. */
    void box(Viewers.Viewer v, MoveCall.Call call) {
        Member m = members.get(v);
        long t = now();
        if (m != null && m.x == null && t >= m.nextOrder && match.gallery.box(v, call)) { // in the crowd, without a soldier of its own
            m.nextOrder = t + ShadowBox.TICKS + 10;
            match.standOrders++;
            return;
        }
        if (m == null || m.watching == null || !m.seated || m.called || m.box != null || t < m.nextOrder) return;
        if (members.values().stream().filter(o -> o.box != null).count() >= match.config().standBoxersMax) return;
        up(m);
        m.seated = true; // still its place: it only stands
        m.act = null;
        Vec3 c = arena.middle();
        m.box = new ShadowBox(m.watching, m.seat, (float) Math.toDegrees(Math.atan2(c.z - m.seat.z, c.x - m.seat.x)) - 90, call, 0.22, t);
        m.nextOrder = t + ShadowBox.TICKS + 10;
        match.standOrders++;
        ClayArena.LOGGER.info("Clay Arena order: {} shadow boxes ({})", v.name, call == null ? "fight" : call.describe());
    }

    private void sit(Member m) {
        Vec3 c = arena.middle(), s = m.seat;
        face(m.watching, (float) Math.toDegrees(Math.atan2(c.z - s.z, c.x - s.x)) - 90);
        m.watching.setPos(s.x, s.y, s.z);
        match.sitDown(match.level(), m.watching, s);
        m.seated = true;
    }

    /** Up from the seat. */
    private void up(Member m) {
        if (m.box != null) m.box.stop();
        m.box = null;
        if (m.held && m.watching != null) m.watching.setPos(m.seat.x, m.seat.y, m.seat.z); // out of the hand
        m.held = false;
        if (m.seated && m.watching != null) {
            Entity seat = m.watching.getVehicle();
            m.watching.stopRiding();
            if (seat != null && seat.getTags().contains(Match.SEAT_TAG)) seat.discard();
            m.watching.setPos(m.seat.x, m.seat.y, m.seat.z);
        }
        m.seated = false;
    }

    /** From where it is now back up the stairs and out of the door. */
    private List<Vec3> back(Mob mob, Vec3 seat) {
        List<Vec3> way = new ArrayList<>(arena.way(seat));
        java.util.Collections.reverse(way);
        int near = 0; // on its way already: only the rest of it
        for (int i = 1; i < way.size(); i++) if (flat(way.get(i), mob.position()) < flat(way.get(near), mob.position())) near = i;
        return new ArrayList<>(way.subList(near, way.size()));
    }

    /** Up the stairs and out of the door. */
    private void down(Member m) {
        m.called = true;
        Mob mob = m.watching;
        up(m);
        trip(mob, back(mob, m.seat), 0.2, now() + random.nextInt(6), false, () -> {
            mob.discard();
            m.watching = null;
            m.called = false;
        });
    }

    private static double flat(Vec3 a, Vec3 b) { return Math.hypot(a.x - b.x, a.z - b.z); }

    private static void face(Mob m, float yaw) {
        m.setYRot(yaw);
        m.setYBodyRot(yaw);
        m.setYHeadRot(yaw);
    }

    private void trip(Mob mob, List<Vec3> way, double speed, long from, boolean pit, Runnable there) {
        trips.removeIf(t -> t.mob == mob);
        trips.add(new Trip(mob, way, speed * Soldiers.pace(), from, pit, there));
    }

    /** One step for everybody who is on their way: nobody just appears or vanishes in sight. */
    private void walk(long t) {
        for (Trip w : new ArrayList<>(trips)) {
            if (t < w.from || !trips.contains(w)) continue;
            if (w.mob.isRemoved()) { // lost some other way (a command, the void): they are free to go again
                trips.remove(w);
                boolean lost = false;
                for (Member m : members.values()) {
                    lost |= m.out == w.mob || m.watching == w.mob;
                    if (m.out == w.mob) m.out = null;
                    if (m.watching == w.mob) m.watching = null;
                    if (m.watching == null) m.called = m.seated = false;
                }
                if (!lost) w.there.run(); // on its way out: that is over then
                continue;
            }
            Vec3 p = w.mob.position();
            double left = w.speed;
            while (w.at < w.way.size() && flat(p, w.way.get(w.at)) <= left) {
                left -= flat(p, w.way.get(w.at));
                p = new Vec3(w.way.get(w.at).x, p.y, w.way.get(w.at).z);
                w.at++;
            }
            arena.inPit = w.pit;
            if (w.at < w.way.size() && left > 1e-6) {
                Vec3 d = w.way.get(w.at).subtract(p).multiply(1, 0, 1).normalize();
                if (w.pit) for (double turn : new double[]{0, 40, -40, 80, -80}) { // round a tree or a rock
                    Vec3 e = d.yRot((float) Math.toRadians(turn)), q = p.add(e.scale(0.8));
                    if (turn != 0 && ++w.stuck > 200) break; // too long: straight on
                    if (!arena.free(new Vec3(q.x, arena.floor(q.x, q.z, p.y) + 0.1, q.z))) continue;
                    d = e;
                    break;
                }
                p = p.add(d.scale(left));
                float yaw = (float) Math.toDegrees(Math.atan2(-d.x, d.z));
                face(w.mob, w.mob.getYRot() + net.minecraft.util.Mth.wrapDegrees(yaw - w.mob.getYRot()) * 0.4f);
            }
            double floor = arena.floor(p.x, p.z, p.y), y = p.y + Math.max(-0.35, Math.min(0.35, floor - p.y));
            arena.inPit = false;
            w.mob.setPos(p.x, y, p.z);
            w.mob.setDeltaMovement(Vec3.ZERO);
            if (w.at >= w.way.size() && Math.abs(floor - y) < 0.05) {
                trips.remove(w);
                w.there.run();
            }
        }
    }

    Mob soldier(Viewers.Viewer v) {
        Member m = members.get(v);
        return m == null ? null : m.x != null ? m.x.mob : m.out != null ? m.out : m.watching;
    }

    // =====================================================================================================
    // the game

    void tick() {
        if (building != null) {
            if (building.step()) {
                ExtractionArena a = building;
                building = null;
                match.config().extractionArenaBuilt = ExtractionArena.VERSION;
                ConfigIO.save(match.config());
                ClayArena.LOGGER.info("Clay Arena: the extraction arena stands at {}", a.c.toShortString());
                begin(a, true);
            } else if (now() % 20 == 0) match.hud.title(match.level().getServer(), "BUILDING THE ARENA", building.percent() + "%");
        }
        if (wanted && !on && building == null && match.idle() && !match.rvb.building()) {
            wanted = false;
            String said = start();
            if (!on && building == null) match.feed.add(said, Feed.GOLD);
        }
        if (!on) return;
        ArenaConfig cfg = match.config();
        long t = now();
        if (endAt > 0 && (t >= endAt || t > endAt - 240 && members.values().stream().noneMatch(m -> m.leaving))) {
            String id = backFor;
            stop();
            if (id != null) match.station(id, null);
            return;
        }
        Duel d = match.duel;
        stands(cfg, t);
        walk(t);
        gates(t);
        if (land.step()) hides();
        floor.tick(match.level(), t, cfg.galaxyFloorSeconds);
        // there is no break to mend the field in: every few minutes the blocks fly back while the fight goes on (whoever stands there is lifted)
        long every = Math.max(20, cfg.extractionHealSeconds) * 20L, since = (t - started) % every;
        boolean heals = t - started >= every && since < 300 || floor.scars.healing();
        floor.scars.tick(match.level(), arena.middle(), !heals, heals ? Math.max(0, 300 - since) * 50 : 0, 60);
        if (!galaxies.isEmpty() && t % 5 == 0) for (Member m : members.values()) {
            Integer n = m.x == null ? null : galaxies.remove(m.v);
            if (n != null) galaxy(m.v, n);
        }
        if (t % 2 == 0) d.beacon = beacon();
        for (Member m : members.values()) // to the gate, again after every fight on the way there
            if (m.getsOut && m.x != null && !m.x.down && (m.x.order == null || m.x.order == Rvb.Order.FLAG)) d.order(d.indexOf(m.x), Rvb.Order.EXTRACT, arena.wayOut(), t);
        d.tick(t);
        match.battleLoot(t);
        for (Member m : new ArrayList<>(members.values())) {
            Duel.Fighter x = m.x;
            if (x == null) continue;
            if (x.order != Rvb.Order.SIT && x.mob.isPassenger()) Rvb.offSeat(x);
            if (x.order != Rvb.Order.HIDE && x.mob.isShiftKeyDown()) x.mob.setShiftKeyDown(false);
            if (x.down && !x.downHandled) fell(m);
            else if (x.mob.isRemoved() || !x.mob.isAlive()) { // lost some other way (a command, the void): no knockout, they keep everything
                ClayArena.LOGGER.warn("Clay Arena: {} went missing at {}: removed {}", x.viewer.name, x.mob.position(), x.mob.getRemovalReason());
                x.down = x.downHandled = true;
                m.x = null;
                m.getsOut = false;
                m.backAt = t + 20;
                match.bringHome(m.v, "lost its soldier");
            } else if (m.getsOut && !x.casting && x.fly == null && arena.atExit(x.mob.position())) getOut(m);
        }
        if (endAt == 0 && t >= nextLoot) {
            nextLoot = t + Math.max(20, Math.round(cfg.extractionDropSeconds * 20));
            if (cfg.extractionDropSeconds > 0 && runners() > 0 && supply(null) != null && !opened) { // the first one in finds something at every flag
                opened = true;
                for (Flags.Flag f : match.flags.here()) if (supplies.stream().noneMatch(s -> s.where.equals(f.name()))) supply(f);
            }
        }
        supplies.removeIf(s -> endAt > 0 || s.step(t));
        if (t % 4 == 0) look();
        if (t % 20 == 0) GuardNet.teams(List.of(-1), List.of()); // no rings, but the look of a battle
    }

    /** A supply drop on its way: one thing after the other comes down around a place. */
    private final class Supply {
        final Vec3 at;
        final String where;
        int left;
        long next;

        Supply(Vec3 at, String where, int left, long next) {
            this.at = at;
            this.where = where;
            this.left = left;
            this.next = next;
        }

        /** True when everything is down. */
        boolean step(long t) {
            if (t < next) return false;
            next = t + 5;
            ItemStack s = match.find();
            Vec3 p = at;
            for (int k = 0; k < 8; k++) {
                double r = 0.4 + random.nextDouble() * 1.4, w = random.nextDouble() * 2 * Math.PI;
                Vec3 d = at.subtract(arena.middle());
                p = arena.ground(d.x + Math.cos(w) * r, d.z + Math.sin(w) * r);
                if (arena.free(p) && Math.abs(p.y - at.y) < 1.5) break;
                p = at;
            }
            if (!s.isEmpty()) {
                match.dropFind(p, s);
                ClayArena.LOGGER.info("Clay Arena extraction: {} {} falls {}", s.getCount(), s.getHoverName().getString(), where.isEmpty() ? "on the field" : "at " + where);
            }
            return --left <= 0;
        }
    }

    private final List<Supply> supplies = new ArrayList<>();
    private boolean opened;

    /** A supply drop: gear up to iron, health and multipliers, without any gift. Where: at this flag; null: near the fight while only a few are inside, else anywhere. Null: the field is full. */
    String supply(Flags.Flag to) {
        ArenaConfig cfg = match.config();
        if (!on || endAt > 0 || match.looseFinds() >= cfg.extractionDropMost) return null;
        Vec3 mid = arena.middle(), thick = few() ? thick() : null, p = null;
        List<Flags.Flag> spots = new ArrayList<>(match.flags.here());
        if (to == null && !spots.isEmpty() && random.nextDouble() < cfg.extractionFlagLoot) {
            if (thick != null) {
                spots.sort(Comparator.comparingDouble(f -> flat(f.at(), mid.add(thick))));
                spots = spots.subList(0, Math.min(2, spots.size()));
            }
            to = spots.get(random.nextInt(spots.size()));
        }
        double far = ExtractionArena.FIELD - 8;
        for (int k = 0; k < 30 && (p == null || !arena.free(p)); k++) {
            double r, w = random.nextDouble() * 2 * Math.PI;
            Vec3 c = to != null ? to.at().subtract(mid) : thick != null ? thick : Vec3.ZERO;
            r = to != null ? 2 + random.nextDouble() * 2.5 : thick != null ? 5 + random.nextDouble() * 9 : Math.sqrt(random.nextDouble()) * far;
            Vec3 q = new Vec3(c.x + Math.cos(w) * r, 0, c.z + Math.sin(w) * r);
            if (q.length() > far) q = q.normalize().scale(far);
            p = arena.ground(q.x, q.z);
        }
        String where = to == null ? "" : to.name();
        boolean film = match.stadium.drop(p);
        supplies.add(new Supply(p, where, Math.max(1, Math.min(8, cfg.extractionDropItems + runners() / 5)), now() + (film ? 30 : 0))); // (the camera is there first)
        String said = "SUPPLY DROP" + (to == null ? "!" : " AT " + where + "!");
        if (film) match.feed.add(said, Feed.GOLD);
        else match.feed.quiet(said, Feed.GOLD);
        return said;
    }

    /** Everybody who isn't on the field: a seat, or down to a gate if they asked for it, whoever asked first. */
    private void stands(ArenaConfig cfg, long t) {
        List<Member> line = new ArrayList<>();
        int here = 0, room = most();
        for (Member m : members.values()) {
            if (m.running() || m.wants && m.called) room--;
            else if (m.wants) line.add(m);
            if (m.watching != null) here++;
        }
        line.sort(Comparator.comparingLong(m -> m.asked));
        boolean figures = false;
        int late = 0;
        for (Member m : new ArrayList<>(line)) { // (only who asked can go)
            if (m.wants && m.called || !m.wants || m.watching != null || match.gallery.has(m.v) || m.running() || m.leaving) continue;
            if (line.indexOf(m) >= room || t < m.backAt || late >= 6) continue; // behind the doors already: straight to a gate
            late++;
            line.remove(m);
            room--;
            launch(m, t);
        }
        for (Member m : line) {
            if (room <= 0) break;
            if (m.watching == null && match.gallery.has(m.v)) real(m);
            if (m.watching == null) continue;
            room--;
            if (!m.called) down(m);
        }
        for (Member m : members.values()) {
            if (m.running() || m.leaving || m.called) continue;
            if (m.watching != null) {
                if (m.seated) sitting(m, t);
            } else if (t >= m.backAt && endAt == 0 && !match.gallery.has(m.v) && !(m.wants && room > 0)) { // (room for it on the field: it is next, not back to a seat)
                if (here < realSeats(cfg)) {
                    here++;
                    watch(m, t - started < 60);
                } else if (cfg.crowdGroups && cfg.crowdBattles) {
                    m.seat = null;
                    reservedAt = -1;
                    match.gallery.add(m.v);
                    figures = true;
                }
            }
        }
        if (figures && t - started < 60) match.gallery.seatNow();
        if (t % 5 == 0 && match.gallery.count() + here > realSeats(cfg)) swap(cfg, here);
    }

    /** A gate is up while somebody is on their way through it, else down. */
    private void gates(long t) {
        for (int g = 0; g < GATES; g++) {
            if (blown[g] > t) continue; // in pieces: it is open anyway
            BlockPos at = BlockPos.containing(arena.gateAt(g));
            if (blown[g] > 0) { // mended
                blown[g] = 0;
                gateUp[g] = 0;
                arena.gate(g, 0);
                match.level().playSound(null, at, SoundEvents.ANVIL_USE, SoundSource.BLOCKS, 1.2f, 0.8f);
            }
            boolean want = false;
            for (Trip w : trips) if (w.pit && w.at < w.way.size() && flat(w.mob.position(), arena.gateAt(g)) < 11) want = true;
            if (g == ExtractionArena.OUT) for (Member m : members.values()) if (m.getsOut && m.x != null && flat(m.x.mob.position(), arena.gateAt(g)) < 12) want = true;
            if (want) gateHold[g] = t + 25;
            boolean up = t < gateHold[g];
            if ((up ? gateUp[g] < 3 : gateUp[g] > 0) && t - gateMoved[g] >= (up ? 3 : 6)) {
                gateMoved[g] = t;
                arena.gate(g, gateUp[g] += up ? 1 : -1);
                match.level().playSound(null, at, up ? SoundEvents.IRON_DOOR_OPEN : SoundEvents.IRON_DOOR_CLOSE, SoundSource.BLOCKS, 1.2f, 0.6f);
            }
        }
    }

    private void fell(Member m) {
        Duel.Fighter x = m.x, by = x.lastFoe != null && x.lastFoe != x ? x.lastFoe : null;
        x.downHandled = true;
        Rvb.offSeat(x);
        Member k = by == null ? null : members.get(by.viewer);
        int lost = m.v.found.size();
        if (k != null) {
            k.kos++;
            match.mvp.kill(k.v);
        }
        String said = (k == null ? m.v.name + " is out" : k.v.name + " knocks out " + m.v.name) + (lost == 0 ? "" : ": " + things(lost) + " on the ground!");
        if (lost > 0) match.feed.add(said, Feed.GOLD);
        else match.feed.quiet(said, Feed.NEUTRAL);
        m.falls++;
        if (lost >= 3) match.stadium.drop(x.mob.position()); // a pile for whoever gets there
        lived(m);
        match.collapse(x, by);
        m.x = null;
        m.getsOut = false;
        m.backAt = now() + 24; // once it has fallen, it sits down in the stands
    }

    /** What somebody does on their seat (only their own command). */
    private void sitting(Member m, long t) {
        if (m.box != null) {
            if (m.box.step(t, match.config())) return;
            up(m);
            sit(m);
            return;
        }
        if (m.act == null) return; // it only sits until its viewer wants something
        Mob mob = m.watching;
        long age = t - m.actFrom;
        if (t >= m.actUntil) {
            boolean sat = mob.isPassenger();
            m.act = null;
            if (!sat) sit(m);
            return;
        }
        if (m.act == Rvb.Order.WAVE) {
            if (age % 7 == 0) mob.swing(net.minecraft.world.InteractionHand.MAIN_HAND, true);
            return;
        }
        if (m.act.claps()) return; // (Dances moves the arms)
        if (mob.isPassenger()) {
            up(m);
            m.seated = true; // still its place: it only stands
        }
        mob.setPos(m.seat.x, m.seat.y + (m.act == Rvb.Order.DANCE ? 0 : 0.4 * Math.abs(Math.sin(age * 0.3))), m.seat.z); // (a dance: Dances moves the body)
    }

    private void act(Member m, Rvb.Order o, long t, int ticks) {
        m.act = o;
        m.actFrom = t;
        m.actUntil = t + ticks;
    }

    // =====================================================================================================
    // the viewers' own commands

    /** "!extract", in a few spellings. */
    static boolean leaving(String text) { return text != null && (OUT.matcher(text).find() || TRIED.matcher(text).results().anyMatch(r -> meant(r.group(1)))); }

    /** "!extracr", "!exstract" and the like: a word with at most two letters wrong. */
    private static final Pattern TRIED = Pattern.compile("(?<![^\\s])!\\s?(\\p{L}{6,11})(?![\\p{L}\\p{N}])");

    private static boolean meant(String word) {
        String a = word.toLowerCase(Locale.ROOT), b = "extract";
        if (a.charAt(0) != 'e' && a.charAt(0) != 'x') return false;
        int[] row = new int[b.length() + 1];
        for (int j = 0; j <= b.length(); j++) row[j] = j;
        for (int i = 1; i <= a.length(); i++) {
            int was = row[0];
            row[0] = i;
            for (int j = 1; j <= b.length(); j++) {
                int up = row[j];
                row[j] = Math.min(Math.min(row[j], row[j - 1]) + 1, was + (a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1));
                was = up;
            }
        }
        return row[b.length()] <= 2;
    }

    /** The words of a chat without this mode's own command, for the bubble. */
    static String strip(String text) { return text == null ? null : TRIED.matcher(OUT.matcher(text).replaceAll("")).replaceAll(r -> meant(r.group(1)) ? "" : java.util.regex.Matcher.quoteReplacement(r.group())).replaceAll("\\s+", " ").strip(); }

    void chat(Viewers.Viewer v, String text) {
        if (leaving(text)) {
            if (wantOut(v)) match.standOrders++;
            return;
        }
        Member m = members.get(v);
        String w = Rvb.word(text);
        if (m == null || w == null) return;
        Rvb.Order o = Rvb.order(text);
        long t = now();
        if (m.x == null) { // only what can be done on a seat
            if (o != null && t >= m.nextOrder && match.gallery.act(v, o)) {
                m.nextOrder = t + Math.round(match.config().rvbOrderSeconds * 20);
                match.standOrders++;
                return;
            }
            if (m.watching == null || !m.seated || o == null || t < m.nextOrder) return;
            if (o == Rvb.Order.SIT) m.actUntil = t;
            else if (o.show()) act(m, o, t, o.ticks(match.config()));
            else {
                match.notNow(v, o, "is in the stands: % works on the field, !join to go in");
                return;
            }
            if (o == Rvb.Order.DANCE || o.claps()) {
                Mob mob = m.watching;
                Dances.start(mob, o.dance(DanceMoves.pick(w)), o.ticks(match.config()), () -> m.act == o && m.watching == mob && !m.called);
            }
        } else {
            if (m.x.down) return;
            if (m.getsOut && o == Rvb.Order.RUN) { // it runs already: faster, and not away from the gate
                m.x.hurryUntil = t + 120;
                m.x.orderPause = 0;
                match.standOrders++;
                return;
            }
            if (w.equals("stop") || w.equals("fight") || w.equals("attack")) {
                m.getsOut = false; // stays in after all
                m.x.order = null;
                m.x.flag = null;
                return;
            }
            if (o == null || o == Rvb.Order.RUN && match.flags.hurry(m.x)) return;
            if (t < m.nextOrder) {
                if (m.x.order != o && m.x.flag == null) match.notNow(v, o, "needs a breather before the next %");
                return;
            }
            match.duel.covers = hides;
            match.duel.order(match.duel.indexOf(m.x), o, o == Rvb.Order.COME ? match.duel.beacon : null, t, DanceMoves.pick(w));
            if (o == Rvb.Order.SIT) match.sitDown(match.level(), m.x.mob, m.x.mob.position());
        }
        m.nextOrder = t + Math.round(match.config().rvbOrderSeconds * 20);
        match.standOrders++;
        ClayArena.LOGGER.info("Clay Arena order: {} {}{}", v.name, o, m.x == null ? " in the stands" : "");
    }

    /** v wrote @to in the chat, both on the field: they go after each other. */
    void mention(Viewers.Viewer v, Viewers.Viewer to) {
        Member a = members.get(v), b = members.get(to);
        if (a == null || b == null || a == b || a.x == null || b.x == null || a.x.down || b.x.down) return;
        boolean known = a.x.mention == b.x;
        match.duel.mention(match.duel.indexOf(a.x), match.duel.indexOf(b.x), now() + Math.round(match.config().rvbMentionSeconds * 20));
        if (!known) match.feed.add(v.name + " goes after " + to.name + "!", Feed.GOLD);
    }

    // =====================================================================================================
    // where the streamer looks

    /** The spot on the field in the middle of the streamer's view. */
    private Vec3 beacon() {
        ServerPlayer p = streamer();
        if (p == null) return null;
        Vec3 eye = p.getEyePosition(), dir = p.getViewVector(1), c = arena.middle();
        var hit = match.level().clip(new ClipContext(eye, eye.add(dir.scale(180)), ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, p));
        Vec3 d = hit.getLocation().subtract(c).multiply(1, 0, 1);
        double max = ExtractionArena.FIELD - 2;
        if (d.length() > max) d = d.normalize().scale(max);
        return arena.ground(d.x, d.z);
    }

    private ServerPlayer streamer() {
        ServerPlayer any = null;
        for (ServerPlayer p : match.level().players()) {
            if (p.position().distanceTo(arena.middle()) > 150) continue;
            if (ClayArena.isCamera(p)) return p;
            any = p;
        }
        return any;
    }

    /** Health bars only for the soldier in the middle of the streamer's view and the ones close around it, as in Red vs Blue. */
    private void look() {
        ServerPlayer p = streamer();
        long t = now();
        ArenaConfig cfg = match.config();
        if (p != null) {
            Vec3 eye = p.getEyePosition(), dir = p.getViewVector(1);
            Mob best = null;
            double score = 1;
            for (Duel.Fighter x : match.duel.f) {
                if (x.down) continue;
                Vec3 to = x.mob.position().add(0, x.mob.getBbHeight() * 0.6, 0).subtract(eye);
                double dist = to.length(), k = x.mob == focused ? 1.6 : 1;
                if (dist > cfg.rvbFocusDistance * (focus.containsKey(x.mob) ? 1.15 : 1) || dist < 0.05) continue;
                double angle = Math.acos(Math.min(1, to.scale(1 / dist).dot(dir))), room = Math.toRadians(cfg.rvbFocusDegrees) + Math.atan2(x.mob.getBbHeight() * 0.6, dist);
                if (angle / room / k < score) {
                    score = angle / room / k;
                    best = x.mob;
                }
            }
            focused = best;
            if (best != null) for (Duel.Fighter x : match.duel.f) {
                double r = cfg.rvbFocusRadius * (focus.containsKey(x.mob) ? 1.3 : 1);
                if (!x.down && x.mob.distanceToSqr(best) <= r * r && x.mob.distanceToSqr(eye) <= cfg.rvbFocusDistance * cfg.rvbFocusDistance * 1.4) focus.put(x.mob, t + 20);
            }
        }
        focus.entrySet().removeIf(e -> e.getValue() < t || !e.getKey().isAlive());
    }

    boolean focused(Duel.Fighter x) { return focus.containsKey(x.mob); }

    // =====================================================================================================
    // what the screens say

    String line() {
        int line = 0;
        for (Member m : members.values()) if (m.wants) line++;
        return endAt > 0 ? "EVERYBODY OUT!" : runners() + " of " + most() + " IN" + (line > 0 ? "  |  " + line + " IN LINE" : "") + "  |  !join to go in, !extract to get out";
    }

    /** The small line on the TVs. */
    String waitLine() { return endAt > 0 ? "EVERYBODY OUT!" : "!JOIN TO GO IN, !EXTRACT TO GET OUT"; }

    /** Over the two halves of the diamond TV. */
    String side(int k) {
        int outs = 0;
        for (Member m : members.values()) outs += m.outs;
        return k == 0 ? "INSIDE " + runners() : "GOT OUT " + outs;
    }

    private List<Member> sorted(java.util.function.ToIntFunction<Member> by) {
        List<Member> l = new ArrayList<>(members.values());
        l.sort(Comparator.<Member>comparingInt(m -> -by.applyAsInt(m)).thenComparingInt(m -> m.falls));
        return l;
    }

    /** The diamond TV: who is inside with the fullest sack, and who got out with the most; then everybody by knockouts. */
    void tv() {
        List<String> card = new ArrayList<>(), pool = new ArrayList<>();
        for (Member m : sorted(m -> m.v.found.size())) if (m.running() && card.size() < 10) card.add(m.v.name + "  " + m.v.found.size());
        while (card.size() < 10) card.add("");
        for (Member m : sorted(m -> m.brought * 1000 + m.outs)) if (m.outs > 0 && card.size() < 20) card.add(m.v.name + "  " + m.brought);
        while (card.size() < 20) card.add("");
        for (Member m : sorted(m -> m.kos)) if (pool.size() < 30) pool.add((char) ('0' + m.v.boosts(6000)) + m.v.name);
        GuardNet.tvQueue(card, true, "", "", "", pool);
    }

    /** The gold TV's ten places: most knockouts since the mode began. */
    List<String> board() {
        List<String> out = new ArrayList<>();
        for (Member m : sorted(m -> m.kos)) {
            if (out.size() >= 30 || m.kos == 0) break;
            out.add(m.v.name);
            out.add(String.valueOf(m.kos));
            out.add(String.valueOf(m.falls));
        }
        return out;
    }

    String status() {
        if (building != null) return "Building the extraction arena: " + building.percent() + "%";
        if (!on) return "Extraction is off";
        int in = 0, coming = 0, sitting = 0, wants = 0, out = 0, kos = 0, outs = 0, leaving = 0, sack = 0;
        for (Member m : members.values()) {
            if (m.x != null) in++;
            if (m.out != null) coming++;
            if (m.watching != null || match.gallery.has(m.v)) sitting++;
            if (m.wants) wants++;
            if (m.getsOut) out++;
            if (m.leaving) leaving++;
            kos += m.kos;
            outs += m.outs;
            sack += m.v.found.size();
        }
        return String.format(Locale.ROOT, "Extraction: fighting %d, running in %d, want in %d, want out %d, walking out %d, in the stands %d of %d, places %d, in sacks %d, knockouts %d, got out %d, field %s%s",
                in, coming, wants, out, leaving, sitting, members.size(), match.duel.f.length, sack, kos, outs, land.now(), land.changing() ? " (changing)" : "");
    }
}
