package com.clayarena;

import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.Set;

/**
 * Red vs Blue: everybody who watches fights, all the time, in two teams on a big field in its own stadium.
 * It goes in rounds, and in a round in waves: whoever joins or falls sits in the stands, gathers power from likes, and runs in
 * with the next wave with everything they own, on a side drawn at that moment. Between rounds everybody is in the stands. It runs on the arena's own
 * {@link Duel} (its battle flag), so gifts, spells, chat bubbles, auras and the TV cameras work as they always do.
 * Server thread only.
 */
final class Rvb {
    /** What a viewer can tell their own soldier in the chat. */
    enum Order {
        FOLLOW("follow"), COME("come", "here"), RUN("run", "flee"), SIT("sit"), HIDE("hide"), GRAB("grab", "graball", "grav", "gran", "loot", "pickup"), DANCE("dance"), JUMP("jump", "hop"), WAVE("wave", "hi", "hello"),
        CLAP("clap", "claps", "clapp", "clapping", "applause"), CHEER("cheer", "cheers", "cheering", "chear"),
        /** To the extraction gate: only Extraction gives this one, see Extraction.leaving. */
        EXTRACT(),
        /** To a flag its viewer named ({@link Flags}): until they say something else. */
        FLAG();

        final String[] words;

        Order(String... words) { this.words = words; }

        /** Only for show: also from the stands, and no way out of a fight. */
        boolean show() { return this == WAVE || this == JUMP || this == DANCE || claps(); }

        boolean claps() { return this == CLAP || this == CHEER; }

        /** Done without getting up. */
        boolean sitting() { return this == WAVE || claps(); }

        /** Its number for {@link Dances}. */
        int dance(int dance) { return this == CLAP ? DanceMoves.CLAP : this == CHEER ? DanceMoves.CHEER : dance; }

        int ticks(ArenaConfig cfg) {
            return (int) (20 * switch (this) {
                case FOLLOW -> cfg.rvbFollowSeconds;
                case COME, HIDE, SIT -> Math.min(12, cfg.rvbFollowSeconds);
                case RUN -> 6;
                case GRAB -> cfg.rvbGrabSeconds;
                case DANCE -> cfg.rvbDanceSeconds;
                case JUMP -> 2.4;
                case WAVE -> 2.2;
                case CLAP, CHEER -> 3;
                case EXTRACT -> 90;
                case FLAG -> 36000;
            });
        }
    }

    static final String[] TEAM = {"RED", "BLUE"};
    static final ChatFormatting[] COLOR = {ChatFormatting.RED, ChatFormatting.BLUE};

    static final class Member {
        final Viewers.Viewer v;
        /** Its last soldier is still walking off the field. */
        boolean leaving;
        long nextSwitch;
        /** The side of this life (or the last one); -1 before the first. */
        int team = -1, kos, falls, spree;
        /** Has been in this round already. */
        boolean fell;
        /** In the battle now; null while it is anywhere else. */
        Duel.Fighter x;
        /** Coming out of its gate, not fighting yet. */
        Mob out;
        /** Up in the stands, sitting or on its way; null (and nothing else either): out of sight behind the doors. */
        Mob watching;
        Vec3 seat;
        boolean seated;
        /** In the crew's hands; whatever calls it (up) takes it out of them. */
        boolean held;
        /** Its seat was picked for somebody who is afk: in the back row. */
        boolean backRow;
        /** Called down for the next wave; and: goes in as soon as it is down there. */
        boolean called, ready;
        /** Chosen for the next wave (only when not everybody fits on the field). */
        boolean next;
        long backAt, nextOrder;
        /** What it does on its seat just now, since when and until when. */
        Order act;
        long actFrom, actUntil;
        /** Its place in the list of seats (-1 = none), when they last did something, and until when a friend or foe they called waits for them. */
        int seatNo = -1;
        long lastActive = Long.MIN_VALUE / 2, wanted;
        /** Too many viewers for a real soldier each: it is drawn without one (RvbExtras), and everything above that is a soldier is null. */
        Army.Body body;
        /** Shadow boxing on its seat; and: on a walk round the stands. */
        ShadowBox box;
        boolean roaming;
        /** What the soldier had already done before this life (its place in the fight remembers it). */
        int parries, headHits;

        Member(Viewers.Viewer v) { this.v = v; }
    }

    private final Match match;
    private final Random random = new Random();
    private final Map<Viewers.Viewer, Member> members = new LinkedHashMap<>();
    private final Map<java.util.UUID, Object[]> cameFrom = new HashMap<>();
    /** Who has a health bar now, and until when at least; and the one in the middle of the view. */
    private final Map<Mob, Long> focus = new HashMap<>();
    private Mob focused;
    private boolean on;
    private RvbArena arena, building;
    private List<Vec3> seats = List.of(), hides = List.of();
    /** The first so many are for real soldiers as well, the others are places in between for figures. */
    private int base;
    final int[] score = new int[2];
    private int round;
    /** A round is on (else: the break before the next one). */
    private boolean playing;
    /** When the round or the break is over (ms), and when the next wave runs in (server tick). */
    private long roundEnds, pausedAt, started, nextWave;
    /** Everybody who is on their way somewhere: nobody just appears or vanishes in sight. */
    private final List<Trip> trips = new ArrayList<>();
    /** When the next soldier may leave each gate, and how many the room behind it has had this wave. */
    private final long[] gateFree = new long[2];
    private final int[] gateCount = new int[2];

    /** Those without a real soldier, when there are very many viewers. */
    final RvbExtras extras;

    /** The grass, or a Galaxy's glass. */
    final RvbFloor floor = new RvbFloor("clayarena-rvb", "clayarena-spell-craters.txt");
    final Field field;
    /** The biome of the battlefield. */
    final RvbLand land;
    /** Galaxies whose sender is not on the field yet (sent in the break): they go off when their soldier arrives. */
    private final Map<Viewers.Viewer, Integer> galaxies = new LinkedHashMap<>();
    /** How far each gate is up (0-3), when it moved last, how long it has to stay up, and until when it lies in pieces. */
    private final int[] gateUp = new int[2];
    private final long[] gateMoved = new long[2], gateHold = new long[2], blown = new long[2];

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
    /** @mentions of somebody who sat in the stands: they count once both are on the field. */
    private final List<Object[]> called = new ArrayList<>();

    Rvb(Match match) {
        this.match = match;
        field = new Field.Stadium(match);
        land = new RvbLand(match, field);
        extras = new RvbExtras(this, match);
    }

    boolean on() { return on; }

    boolean building() { return building != null; }

    /** Asked for, and starts after the fight that is on. */
    boolean coming() { return wanted; }

    /** This match is the last one. */
    boolean leaving() { return on && backFor != null; }

    /** Never mind going back to the arena. */
    String stay() {
        backFor = null;
        match.feed.add("RED VS BLUE goes on!", Feed.GOLD);
        return "Red vs Blue goes on";
    }

    /** This mode comes after the match that is on. */
    boolean leavesFor(String id) { return on && id.equals(backFor); }

    RvbArena arena() { return arena; }

    Vec3 center() { return arena.middle(); }

    long secondsLeft() { return Math.max(0, (roundEnds - System.currentTimeMillis() + 999) / 1000); }

    /** In or around the stadium. */
    boolean near(ServerPlayer p) {
        return match.config().rvbArenaBuilt > 0 && p.level() == match.level() && p.position().distanceTo(Vec3.atCenterOf(place(match.config()))) < 150;
    }

    BlockPos place(ArenaConfig cfg) {
        if (cfg.rvbCenter == null || cfg.rvbCenter.length != 3) cfg.rvbCenter = new int[]{cfg.center[0] + 400, cfg.center[1], cfg.center[2]};
        return new BlockPos(cfg.rvbCenter[0], cfg.rvbCenter[1], cfg.rvbCenter[2]);
    }

    // =====================================================================================================
    // on and off

    /** Its button was pressed during a fight: it starts when that one is over. */
    private boolean wanted;
    /** What to go back to the arena for when this match is over: the button that was pressed (its own: just back); null = it goes on. */
    private String backFor;

    /**
     * A game mode's button. This one: Red vs Blue comes after the fight that is on, and the next press goes back to the arena
     * after the match. Any other mode's: back to the arena after the match, and that mode is next there. The same one again: never mind.
     */
    String button(String id) {
        boolean own = id.equals("rvb");
        ClayArena.LOGGER.info("Clay Arena: button {} pressed (Red vs Blue is {})", id, on ? "on" : building != null ? "being built" : wanted ? "waiting" : "off");
        if (building != null) return own ? stop() : "The stadium is being built: " + building.percent() + "%";
        if (!on) {
            if (wanted) {
                wanted = false;
                match.feed.add("RED VS BLUE is off", Feed.GOLD);
                return "Red vs Blue cancelled";
            }
            if (match.idle()) return start();
            wanted = true;
            match.feed.add("Coming up: RED VS BLUE!", Feed.GOLD);
            return "Red vs Blue starts after this fight (press again: never mind)";
        }
        if (id.equals(backFor)) {
            backFor = null;
            match.feed.add("RED VS BLUE goes on!", Feed.GOLD);
            return "Red vs Blue goes on";
        }
        backFor = id;
        if (members.size() < 2) return back();
        match.feed.add("After this match: " + (own ? "back to the arena" : match.modeName(id)) + "!", Feed.GOLD);
        return "Back to the arena after this match" + (own ? "" : ", then " + match.modeName(id)) + " (press again: never mind)";
    }

    /** Back in the arena, with the mode somebody asked for. */
    private String back() {
        String id = backFor, said = stop();
        return id == null || id.equals("rvb") ? said : match.station(id, null);
    }

    String start() {
        ArenaConfig cfg = match.config();
        ClayArena.LOGGER.info("Clay Arena: Red vs Blue is asked for");
        if (cfg.center == null) return "Build the arena first";
        if (on) return "Red vs Blue is already on";
        if (match.ex.on() || match.ex.building()) return "Extraction is on: go back to the arena first";
        if (building != null) return "The stadium is being built: " + building.percent() + "%";
        RvbArena a = new RvbArena(match.level(), place(cfg));
        if (cfg.rvbArenaBuilt <= 0) { // once; from then on it is the streamer's, whatever a later version would build
            String there = cfg.rvbArenaBuilt == 0 ? a.inTheWay() : null;
            if (there != null) return "The stadium's place is not empty (" + there + "). Set rvbCenter in clayarena.json to a free place";
            a.force(true);
            building = a;
            cfg.rvbArenaBuilt = -1; // begun: if the game closes now, the next press builds it to the end
            ConfigIO.save(cfg);
            return "Building the Red vs Blue stadium, a few seconds...";
        }
        begin(a);
        return "RED VS BLUE is on: everybody fights";
    }

    private void begin(RvbArena a) {
        ArenaConfig cfg = match.config();
        Map<String, net.minecraft.world.item.ItemStack> cloth = match.banners.copies();
        match.clearFloor();
        arena = a;
        arena.force(true);
        on = true;
        wanted = false;
        backFor = null;
        seats = arena.seats();
        base = seats.size();
        if (cfg.crowdBattles) seats = Figures.dense(match.level(), seats, arena.middle(), cfg);
        extras.begin(arena, seats, base);
        floor.restore(match.level());
        arena.land = land;
        land.open();
        match.flags.open(field, land);
        hides();
        // left from the last time: only health and lone sticks go, gear waits for whoever gets there
        match.clearAway(match.level().getEntitiesOfClass(net.minecraft.world.entity.item.ItemEntity.class, net.minecraft.world.phys.AABB.ofSize(arena.middle(), 60, 20, 60), it -> match.clutter(it.getItem())), "Red vs Blue opens");
        for (int g = 0; g < 2; g++) {
            arena.gate(g, 0);
            gateUp[g] = 0;
            gateHold[g] = blown[g] = 0;
        }
        galaxies.clear();
        members.clear();
        chosen = choosing = false;
        round = 0;
        started = now();
        Duel d = new Duel(cfg, arena.middle(), new Duel.Fighter[0], (text, color) -> { }, now());
        d.battle = true;
        d.radius = RvbArena.FIELD;
        match.battle(d);
        rest(Math.min(20, cfg.rvbBreakSeconds), -1);
        hang(cloth);
        if (cfg.rvbControlRoom == 0) {
            String said = ControlRoom.copy(match.level(), match.base(), arena.c);
            ClayArena.LOGGER.info("Clay Arena: {}", said);
            cfg.rvbControlRoom = 1;
            ConfigIO.save(cfg);
        }
        for (ServerPlayer p : match.level().getServer().getPlayerList().getPlayers()) {
            boolean room = ControlRoom.inside(match.ringPos(), match.config().ringNew(), p.position()) || ControlRoom.inside(arena.c, true, p.position());
            if (!ClayArena.isCamera(p) && !(p.level() == match.level() && (room || Hud.at(p, match.home(), match.config().ringRadius(), 30, 3)))) continue; // whoever is building somewhere else stays there
            cameFrom.put(p.getUUID(), new Object[]{p.serverLevel(), p.position(), p.getYRot(), p.getXRot()});
            if (room && p.level() == match.level() && ControlRoom.there(match.level(), arena.c, true)) { // from control room to control room
                Vec3 v = ControlRoom.spot(arena.c, true);
                p.teleportTo(match.level(), v.x, v.y, v.z, 180, -8);
                continue;
            }
            if (p.mayBuild() || p.isSpectator()) p.getAbilities().flying = p.getAbilities().mayfly;
            p.onUpdateAbilities();
            Vec3 v = arena.view();
            p.teleportTo(match.level(), v.x, v.y, v.z, 180, 28);
        }
        for (Viewers.Viewer v : match.viewers.all()) if (!v.away) join(v);
        extras.seatNow();
        match.hud.title(match.level().getServer(), "RED VS BLUE", "Everybody fights. Likes give you power!");
        ClayArena.LOGGER.info("Clay Arena: Red vs Blue starts with {} viewers", members.size());
    }

    String stop() {
        if (building != null) {
            building.force(false);
            building = null;
            return "Stopped building the stadium";
        }
        if (!on) return "Red vs Blue is not on";
        close();
        ClayArena.later(30, () -> { // once the old arena is loaded around the streamer again
            if (ClayArena.match() == match && !on && !match.ex.on()) match.seatEveryone();
        });
        return "Red vs Blue is over, back to the arena";
    }

    /** A gate is up while somebody is on their way through it or a wave is about to come, else down. */
    private void gates(long t) {
        boolean soon = playing && nextWave - t < 14 || !playing && !members.isEmpty() && (roundEnds - System.currentTimeMillis()) < 700;
        for (int g = 0; g < 2; g++) {
            if (blown[g] > t) continue; // in pieces: it is open anyway
            if (blown[g] > 0) { // mended
                blown[g] = 0;
                gateUp[g] = 0;
                arena.gate(g, 0);
                match.level().playSound(null, BlockPos.containing(arena.gateAt(g)), net.minecraft.sounds.SoundEvents.ANVIL_USE, net.minecraft.sounds.SoundSource.BLOCKS, 1.2f, 0.8f);
            }
            double x = arena.gateAt(g).x;
            boolean want = soon;
            for (Trip w : trips) if (w.pit && w.mob.getX() < arena.middle().x == (g == 0) && w.at < w.way.size() && Math.abs(w.mob.getX() - x) < 11) want = true;
            for (Member m : members.values()) if (m.ready) want = true;
            if (!want && extras.count() > 0 && extras.atGate(g)) want = true;
            if (want) gateHold[g] = t + 25;
            boolean up = t < gateHold[g];
            if ((up ? gateUp[g] < 3 : gateUp[g] > 0) && t - gateMoved[g] >= (up ? 3 : 6)) {
                gateMoved[g] = t;
                arena.gate(g, gateUp[g] += up ? 1 : -1);
                match.level().playSound(null, BlockPos.containing(arena.gateAt(g)), up ? net.minecraft.sounds.SoundEvents.IRON_DOOR_OPEN : net.minecraft.sounds.SoundEvents.IRON_DOOR_CLOSE,
                        net.minecraft.sounds.SoundSource.BLOCKS, 1.2f, 0.6f);
            }
        }
    }

    private void hides() { hides = land.hides() == null ? arena.hides() : land.hides(); }

    /** The most expensive gift: the battlefield becomes the next biome, out of its sender's soldier. */
    void biome(Viewers.Viewer v, int count) {
        join(v);
        if (!playing) match.feed.add(v.name + " will change the battlefield in the next match!", Feed.GOLD);
        land.next(v, count);
    }

    /** Its soldier on the field, for the change of the battlefield. Not there: it lands in the thick of the fight. Null: not now (the break, or it is running in). */
    Mob star(Viewers.Viewer v) {
        Member m = members.get(v);
        if (m == null || !playing || m.leaving) return null;
        if (m.x != null) return m.x.down ? null : m.x.mob;
        if (m.out != null || roundEnds - System.currentTimeMillis() > (match.config().rvbRoundSeconds - 9) * 1000L) return null; // (let the first wave come in)
        Vec3 mid = Vec3.ZERO, p = null;
        int n = 0;
        for (Duel.Fighter x : match.duel.f) if (!x.down) {
            mid = mid.add(x.mob.position().subtract(arena.middle()).multiply(1, 0, 1));
            n++;
        }
        if (n > 0) mid = mid.scale(1.0 / n);
        if (mid.length() > 14) mid = mid.normalize().scale(14);
        for (int k = 0; k < 40 && (p == null || !arena.free(p)); k++) p = arena.ground(mid.x + Math.cos(k * 2.4) * 0.12 * k, mid.z + Math.sin(k * 2.4) * 0.12 * k);
        gone(m);
        m.team = side(v);
        fight(m, soldier(m, p));
        for (int i = 0; i < 24; i++) match.level().sendParticles(net.minecraft.core.particles.ParticleTypes.REVERSE_PORTAL, p.x, p.y + 0.25 * i, p.z, 5, 0.2, 0.1, 0.2, 0.03);
        match.level().playSound(null, BlockPos.containing(p), net.minecraft.sounds.SoundEvents.ENDERMAN_TELEPORT, net.minecraft.sounds.SoundSource.BLOCKS, 2f, 0.6f);
        ClayArena.LOGGER.info("Clay Arena: {} lands in the fight to change the battlefield", v.name);
        return m.x == null ? null : m.x.mob;
    }

    /** A Galaxy was sent: it goes off now, or (in the break) when its sender's soldier comes onto the field. */
    void galaxy(Viewers.Viewer v, int count) {
        Member m = members.get(v);
        if (m == null) return;
        if (playing && m.x != null) boom(m, count);
        else galaxies.merge(v, count, Integer::sum);
    }

    /** The gate of the sender's team is blown open and the field turns to glass from there. Enemies near the gate are thrown back, nobody is hurt. */
    private void boom(Member m, int count) {
        ServerLevel level = match.level();
        long t = now();
        for (int g = 0; g < 2; g++) {
            if (g != m.team && !match.config().rvbGalaxyBothGates) continue;
            Vec3 at = arena.gateAt(g).add(0, 1.2, 0);
            boolean again = blown[g] > t;
            // mended in time for the next wave
            blown[g] = Math.max(t + 60, nextWave - 40);
            gateHold[g] = 0;
            if (again) continue; // a combo: it lies in pieces already
            arena.blowOpen(g);
            level.sendParticles(net.minecraft.core.particles.ParticleTypes.EXPLOSION_EMITTER, at.x, at.y, at.z, 3, 0.4, 0.8, 1.6, 0);
            level.sendParticles(net.minecraft.core.particles.ParticleTypes.SONIC_BOOM, at.x, at.y, at.z, 1, 0, 0, 0, 0);
            level.sendParticles(new net.minecraft.core.particles.BlockParticleOption(net.minecraft.core.particles.ParticleTypes.BLOCK, net.minecraft.world.level.block.Blocks.WAXED_OXIDIZED_COPPER_GRATE.defaultBlockState()),
                    at.x, at.y, at.z, 160, 0.5, 1, 1.8, 0.4);
            level.playSound(null, BlockPos.containing(at), net.minecraft.sounds.SoundEvents.GENERIC_EXPLODE.value(), net.minecraft.sounds.SoundSource.BLOCKS, 3f, 0.8f);
            for (int i = 0; i < match.duel.f.length; i++) {
                Duel.Fighter x = match.duel.f[i];
                double d = x.mob.position().distanceTo(at);
                if (!x.down && x.team != m.team && d < 12) match.duel.fling(i, x.mob.position().subtract(at), match.config().galaxyFling * (1.2 - d / 16));
            }
            ClayArena.LOGGER.info("Clay Arena: a Galaxy of {} blows open the {} gate", m.v.name, TEAM[g]);
        }
        land.glass(arena.gateAt(m.team), count);
    }

    /** A God Wand spell tears up the field here. Returns what broke. */
    List<net.minecraft.core.BlockPos> dig(Vec3 at, double radius, int deep, List<net.minecraft.world.level.block.state.BlockState> states) {
        return on && arena != null && floor.still() && !land.changing() ? floor.scars.dig(match.level(), field, at, radius, deep, states) : List.of();
    }

    /** Everything away: the mode ends, the arena resets or the world closes. */
    void close() {
        if (building != null) building.force(false);
        building = null;
        if (!on) return;
        for (Member m : members.values()) gone(m);
        members.clear();
        extras.close();
        trips.clear();
        floor.restore(match.level());
        land.close();
        match.flags.close();
        for (int g = 0; g < 2; g++) arena.gate(g, 0);
        called.clear();
        focus.clear();
        on = false;
        match.battle(null);
        for (Entity e : match.level().getEntities((Entity) null, net.minecraft.world.phys.AABB.ofSize(arena.middle(), 110, 80, 110),
                e -> e.getTags().contains(Soldiers.TAG) || e.getTags().contains(Soldiers.AUDIENCE_TAG) || e.getTags().contains(Match.SEAT_TAG))) e.discard();
        for (ServerPlayer p : match.level().getServer().getPlayerList().getPlayers()) {
            Object[] f = cameFrom.get(p.getUUID());
            if (f == null && !ClayArena.isCamera(p) && !(p.level() == match.level() && (ControlRoom.inside(arena.c, true, p.position()) || Hud.at(p, arena.middle(), RvbArena.FIELD, 30, 3)))) continue; // not one of ours
            if (f == null || f[0] == match.level() && ((Vec3) f[1]).distanceTo(arena.middle()) < 200) f = new Object[]{match.level(), match.home().add(0, 12, 0), p.getYRot(), 40f}; // the game was closed in here once
            if (ControlRoom.inside(arena.c, true, p.position()) && p.level() == match.level() && ControlRoom.there(match.level(), match.ringPos(), match.config().ringNew())) f = new Object[]{match.level(), ControlRoom.spot(match.ringPos(), match.config().ringNew()), 180f, -8f};
            if (f != null && p.level() == match.level() && p.position().distanceTo(arena.middle()) < 200) {
                Vec3 v = (Vec3) f[1];
                p.teleportTo((ServerLevel) f[0], v.x, v.y, v.z, (Float) f[2], (Float) f[3]);
            }
        }
        cameFrom.clear();
        GuardNet.teams(List.of(), List.of());
        arena.force(false);
    }

    /** To the stadium to build in it, without a battle, and back again. */
    String visit(ServerPlayer p) {
        ArenaConfig cfg = match.config();
        if (p == null || cfg.center == null) return "Only for a player, and with an arena";
        if (cfg.rvbArenaBuilt <= 0) return "It is not built yet: press the RED VS BLUE button once";
        Vec3 there = new RvbArena(match.level(), place(cfg)).view(), to = p.position().distanceTo(there) < 150 && p.level() == match.level() ? match.home().add(0, 12, 0) : there;
        p.getAbilities().flying = p.getAbilities().mayfly;
        p.onUpdateAbilities();
        p.teleportTo(match.level(), to.x, to.y, to.z, 180, 28);
        return to == there ? "The Red vs Blue stadium. /arena rvb visit brings you back" : "The arena";
    }

    /** The whole stadium new, everything built in it by hand is gone. */
    String rebuild() {
        if (on || building != null) return "Red vs Blue is on: go back to the arena first";
        match.config().rvbArenaBuilt = -1;
        match.config().rvbBannersHung.clear();
        return start();
    }

    /** In the stadium while a battle is on: gifts and spells break nothing there. */
    boolean inside(BlockPos p) { return on && Vec3.atCenterOf(p).distanceTo(arena.middle()) < 80; }

    /** One of its buttons: a button on (or beside) blue glazed terracotta in the stadium. */
    boolean isButton(BlockPos p) {
        ServerLevel l = match.level();
        if (match.config().rvbArenaBuilt <= 0 || match.config().center == null || !(l.getBlockState(p).getBlock() instanceof net.minecraft.world.level.block.ButtonBlock) || Vec3.atCenterOf(p).distanceTo(Vec3.atCenterOf(place(match.config()))) > 80) return false;
        for (net.minecraft.core.Direction d : net.minecraft.core.Direction.values()) if (l.getBlockState(p.relative(d)).is(net.minecraft.world.level.block.Blocks.BLUE_GLAZED_TERRACOTTA)) return true;
        return false;
    }

    /** Somebody comes into the world inside the stadium while the arena is on (the game was closed in here): over to the arena, nothing goes on there without them. */
    void bring(ServerPlayer p) {
        if (on || building != null || match.config().center == null || p.level() != match.level()) return;
        BlockPos c = place(match.config());
        if (p.position().distanceTo(Vec3.atCenterOf(c)) > 150) return;
        BlockPos home = BlockPos.containing(match.home());
        if (ControlRoom.inside(c, true, p.position()) && ControlRoom.there(match.level(), home, match.config().ringNew())) {
            Vec3 v = ControlRoom.spot(home, match.config().ringNew());
            p.teleportTo(match.level(), v.x, v.y, v.z, 180, -8);
            return;
        }
        Vec3 v = match.home().add(0, 12, 0);
        p.getAbilities().flying = p.getAbilities().mayfly;
        p.onUpdateAbilities();
        p.teleportTo(match.level(), v.x, v.y, v.z, p.getYRot(), 40);
    }

    /** The old arena's banners hang here too; the ones already up only change their words (Banners does that). */
    private void hang(Map<String, net.minecraft.world.item.ItemStack> cloth) {
        cloth.keySet().removeAll(match.banners.up(arena.middle()));
        List<String> before = match.config().rvbBannersHung; // taken down or moved away by hand: it stays that way
        cloth.keySet().removeAll(before);
        if (cloth.isEmpty()) return;
        before.addAll(cloth.keySet());
        ConfigIO.save(match.config());
        var spots = arena.bannerSpots();
        List<net.minecraft.world.item.ItemStack> all = new ArrayList<>(cloth.values());
        int n = Math.min(all.size(), spots.size());
        for (int i = 0; i < n; i++) {
            var s = spots.get((int) ((long) i * spots.size() / n));
            arena.banner(s.getKey(), s.getValue(), all.get(i));
        }
        ClayArena.LOGGER.info("Clay Arena: {} banners hung in the Red vs Blue stadium", n);
    }

    // =====================================================================================================
    // who is in

    long now() { return match.level().getServer().getTickCount(); }

    java.util.Collection<Member> members() { return members.values(); }

    Member member(Viewers.Viewer v) { return members.get(v); }

    /** Real soldiers on the field, or on their way there. */
    int fighting() {
        int n = 0;
        for (Member m : members.values()) if (m.x != null || m.out != null) n++;
        return n;
    }

    /** They wrote, liked or gave something. */
    void active(Viewers.Viewer v) {
        Member m = members.get(v);
        if (m == null) return;
        m.lastActive = now();
        extras.active(m);
    }

    boolean inFight(Viewers.Viewer v) {
        Member m = members.get(v);
        return m != null && m.x != null;
    }

    /** How the clients know the figure of somebody without a real soldier; 0 = there is none to be seen. */
    int figure(Viewers.Viewer v) {
        Member m = members.get(v);
        return m == null ? 0 : extras.number(m);
    }

    boolean figureFights(Viewers.Viewer v) {
        Member m = members.get(v);
        return m != null && m.body != null && m.body.level == Army.Level.FIELD;
    }

    void bubble(Viewers.Viewer v, String text, int ticks, boolean falls, boolean edge) {
        Member m = members.get(v);
        if (m != null && m.body != null) extras.bubble(m, text, ticks, falls, edge);
    }

    /** A figure in a seat becomes a real soldier in the same one. */
    void seatReal(Member m, int seat) {
        m.seatNo = seat;
        m.seat = seats.get(seat);
        m.watching = Soldiers.spawnAudience(match.level(), m.seat, 0, m.v.material, match.config(), m.v.name, m.v);
        m.act = null;
        m.called = m.ready = false;
        sit(m);
    }

    /** A figure on the field becomes a real fighter where it stands. */
    void fightReal(Member m, Vec3 at, float yaw) {
        Mob mob = soldier(m, at);
        face(mob, yaw);
        fight(m, mob);
    }

    /** A figure fell: it counts for the match, but nothing is written into anybody's own statistics for it. */
    void fellFar(Member m, Member by) {
        score[1 - m.team]++;
        by.kos++;
        by.spree++;
        m.falls++;
        m.spree = 0;
        m.v.carriedHealth = -1;
        m.v.galaxyAura = false;
        m.v.streak = 0;
    }

    /** How many of a team are on the field. */
    int size(int team) {
        int n = extras.size(team);
        for (Member m : members.values()) if ((m.x != null || m.out != null) && m.team == team) n++;
        return n;
    }

    Set<Viewers.Viewer> viewers() { return members.keySet(); }

    int team(Viewers.Viewer v) {
        Member m = members.get(v);
        return m == null ? -1 : m.team;
    }

    void join(Viewers.Viewer v) {
        if (!on || v.away || members.containsKey(v)) return;
        Member fresh = new Member(v);
        members.put(v, fresh);
        extras.join(fresh);
        if (now() - started < 100) match.feed.quiet(v.name + " is here", Feed.NEUTRAL); // everybody at once
        else match.feed.add(v.name + (v.sitOut ? " is here and sits out" : " is here and fights in the next wave!"), Feed.GOLD);
    }

    /** The side a viewer picked for themselves in the Discord app: 0 red, 1 blue, -1 = any. */
    private static int picked(Viewers.Viewer v) {
        return "red".equalsIgnoreCase(v.team) ? 0 : "blue".equalsIgnoreCase(v.team) ? 1 : -1;
    }

    /**
     * Which side somebody comes in on: the one they picked, else a random one every time. The dice lean
     * towards the smaller side, and from two people fewer it always gets the next one.
     */
    int side(Viewers.Viewer v) {
        int pick = picked(v);
        if (pick >= 0) return pick;
        int red = size(0), blue = size(1), cap = match.config().rvbTeamSize;
        if (red >= cap != blue >= cap) return red >= cap ? 1 : 0;
        if (Math.abs(red - blue) >= 2) return red < blue ? 0 : 1;
        return random.nextDouble() < 0.5 + 0.2 * (red - blue) ? 1 : 0;
    }

    /** The free places on the field: so many of each team, and whoever picked a side only fits on that one. */
    private final class Room {
        private final int[] free = new int[2];
        private int any;

        int left() { return free[0] + free[1] - any; }

        /** @param empty everybody on the field leaves it before (a new round) */
        Room(boolean empty) {
            for (int i = 0; i < 2; i++) free[i] = Math.max(0, match.config().rvbTeamSize - (empty ? 0 : size(i)));
        }

        boolean take(Viewers.Viewer v) {
            int p = picked(v);
            if (free[0] + free[1] - any <= 0 || p >= 0 && free[p] <= 0) return false;
            if (p >= 0) free[p]--;
            else any++;
            return true;
        }
    }

    /** They left the stream (or have been quiet for very long). */
    void leave(Viewers.Viewer v) {
        Member m = members.remove(v);
        if (m == null) return;
        if (m.body != null) {
            extras.leave(m);
            return;
        }
        extras.forget(v);
        extras.freeSeat(m.seatNo);
        // they walk out, and take their time
        if (m.x != null) walkOut(m, -1, () -> { });
        else if (m.watching != null) {
            Mob mob = m.watching;
            up(m);
            m.watching = null;
            trip(mob, back(mob, m.seat), 0.15, 0, false, mob::discard);
        }
        gone(m);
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
    }

    /** Its soldier is gone at once (the mode ends, or it goes somewhere by magic). */
    private void gone(Member m) {
        if (m.body != null) extras.drop(m);
        Mob w = m.watching, o = m.out;
        if (w != null) {
            up(m);
            w.discard();
        }
        if (o != null) o.discard();
        trips.removeIf(t -> t.mob == w || t.mob == o);
        m.watching = m.out = null;
        m.called = m.ready = false;
        if (m.x == null) return;
        Mob mob = m.x.mob;
        release(m);
        mob.discard();
    }

    /** Out of the fight, unharmed. */
    void release(Member m) {
        lived(m);
        GuardNet.health(m.x.mob, -1, -1, 0);
        offSeat(m.x);
        m.x.mob.setShiftKeyDown(false);
        m.x.down = m.x.downHandled = m.x.released = true;
        focus.remove(m.x.mob);
        m.x = null;
    }

    /** Off the field through a team's gate (-1: the nearer one); there: once it is out of sight. */
    private void walkOut(Member m, int gate, Runnable there) {
        Mob mob = m.x.mob;
        release(m);
        mob.setInvulnerable(true);
        mob.setNoAi(true);
        List<Vec3> way = arena.exit(mob.position(), gate);
        double far = 0;
        Vec3 at = mob.position();
        for (Vec3 p : way) {
            far += flat(at, p);
            at = p;
        }
        m.leaving = true;
        trip(mob, way, Math.max(0.2, far / 220 / Soldiers.pace()), now() + random.nextInt(25), true, () -> { // out within 12 seconds, however far it is
            mob.discard();
            m.leaving = false;
            there.run();
        });
    }

    /** A life is over: its parries, head hits and hardest hit go to the viewer's stats. */
    private void lived(Member m) { match.mvp.life(m.v, m.x.parries - m.parries, m.x.headHits - m.headHits, m.x.hardest); }

    /** A Galaxy: whoever sent it is on the field at once, without waiting for the wave (in the break: with the first one). Returns their place in the fight, or -1. */
    int enterNow(Viewers.Viewer v) {
        join(v);
        Member m = members.get(v);
        if (m == null || !playing) return -1;
        if (m.x == null) enter(m);
        return match.duel.indexOf(m.x);
    }

    /** Onto the field in one moment, near its gate (a Galaxy). */
    private void enter(Member m) {
        gone(m);
        m.team = side(m.v);
        Vec3 p = null;
        for (int k = 0; k < 12 && (p == null || !arena.free(p)); k++) {
            double a = (m.team == 0 ? Math.PI : 0) + (random.nextDouble() - 0.5) * 0.12, r = RvbArena.FIELD - 1.2 - random.nextDouble(); // out of the smoke in its gate
            p = arena.ground(Math.cos(a) * r, Math.sin(a) * r);
        }
        fight(m, soldier(m, p));
    }

    private Mob soldier(Member m, Vec3 p) {
        ArenaConfig cfg = match.config();
        Mob mob = Soldiers.spawn(match.level(), p, m.team == 0 ? -90 : 90, block(m.v), cfg, m.v.name, COLOR[m.team], m.v);
        Soldiers.attribute(mob, Attributes.STEP_HEIGHT, 1.1);
        mob.refreshDimensions();
        mob.setCanPickUpLoot(false);
        return mob;
    }

    /** From here on it can hit and be hit. */
    private void fight(Member m, Mob mob) {
        m.x = match.enterBattle(mob, m.v, COLOR[m.team], m.team, !m.fell);
        m.fell = true;
        m.parries = m.x.parries;
        m.headHits = m.x.headHits;
        match.flags.arrives(m.v, m.x);
    }

    /** With the wave: out of the room behind its side's gate, running. */
    private void launch(Member m, long t) {
        m.called = m.ready = m.next = false;
        m.team = side(m.v); // a new life, a new side
        int k = gateCount[m.team]++ % 40;
        gateFree[m.team] = Math.max(gateFree[m.team] + 2, t + 4);
        List<Vec3> way = arena.march(m.team, k, (random.nextDouble() - 0.5) * 22);
        Mob mob = m.out = soldier(m, way.get(0));
        mob.setInvulnerable(true);
        mob.setNoAi(true);
        trip(mob, way, 0.2, gateFree[m.team], true, () -> {
            m.out = null;
            mob.setInvulnerable(false);
            mob.setNoAi(false);
            fight(m, mob);
        });
    }

    /** What this viewer's soldier is made of: on the field a random block in the wrong side's colour makes way for another one. */
    String block(Viewers.Viewer v) {
        ArenaConfig cfg = match.config();
        Member m = members.get(v);
        if (m == null || m.team < 0 || m.watching != null || m.body != null && m.body.level != Army.Level.FIELD || v.ownMaterial) return v.material;
        if (!((m.team == 0) == cfg.rvbOwnColorBlocks ? cfg.rvbBlueBlocks : cfg.rvbRedBlocks).contains(v.material)) return v.material;
        List<String> all = new ArrayList<>(Soldiers.materials(cfg));
        all.removeAll(cfg.rvbRedBlocks);
        all.removeAll(cfg.rvbBlueBlocks);
        return all.isEmpty() ? v.material : all.get(Math.floorMod(v.id.hashCode(), all.size())); // the same one every time
    }

    /** Up into the stands: out of the corridor, down the stairs to its own seat. at once: already sitting there (the mode begins). */
    private void watch(Member m, boolean atOnce) {
        m.seat = null; // another one every time, after how much they talk
        if (m.seat == null) {
            m.seatNo = place(m);
            if (m.seatNo < 0) { // full: they stay behind the doors
                m.seat = null;
                return;
            }
            extras.take(m.seatNo);
            m.seat = seats.get(m.seatNo);
        }
        List<Vec3> way = arena.way(m.seat);
        Vec3 p = atOnce ? m.seat : way.get(0); // (the first step: at the height that was planned for it)
        Mob mob = m.watching = Soldiers.spawnAudience(match.level(), new Vec3(p.x, atOnce ? p.y : arena.start(m.seat, p), p.z), 0, m.v.material, match.config(), m.v.name, m.v);
        m.act = null;
        m.called = m.ready = false;
        if (atOnce) sit(m);
        else trip(mob, way, 0.16, 0, false, () -> sit(m));
    }

    private List<Vec3> gridOf;
    private double[][] grid;
    private int[][] near;
    private Map<Vec3, Integer> number = Map.of();
    private double frontHeat;
    private long fullUntil;
    private long frontAt = -1000;

    private void grid() {
        if (gridOf != seats) {
            gridOf = seats;
            grid = new double[base][];
            number = new HashMap<>();
            for (int i = 0; i < seats.size(); i++) {
                Vec3 s = seats.get(i);
                if (i < base) grid[i] = new double[]{s.x, s.y, s.z};
                number.put(s, i);
            }
            near = CrowdMood.near(grid, 0.95);
        }
    }

    /** The number of a free seat for this one, real or figure, after how much they talk; -1 = full. */
    int place(Member m) {
        grid();
        m.backRow = m.v.afk;
        if (!m.backRow) {
            Vec3 s = pick(m, false);
            return s == null ? -1 : number.get(s);
        }
        int own = extras.backSeat(m.v);
        if (own >= 0) return own;
        Vec3 c = arena.middle();
        int best = -1;
        double far = -1;
        for (int i = 0; i < base; i++) {
            double d = extras.free(i) ? Math.round(flat(seats.get(i), c)) : -1;
            if (d > far) { // (the first of the furthest: opposite the streamer)
                far = d;
                best = i;
            }
        }
        return best;
    }

    /**
     * A free seat: how much they talk weighs, chance does the rest, and they leave gaps while there is room. Who keeps
     * @'ing somebody up here sits next to them. walking: only what is a short walk away.
     */
    private Vec3 pick(Member m, boolean walking) {
        grid();
        ArenaConfig cfg = match.config();
        long ms = System.currentTimeMillis(), t = now();
        if (t - frontAt >= 20 || t < frontAt) {
            frontAt = t;
            frontHeat = CrowdMood.frontHeat(members.keySet().stream().map(v -> v.mood).toList(), cfg, ms);
        }
        boolean[] taken = new boolean[grid.length];
        for (int i = 0; i < taken.length; i++) taken[i] = !extras.free(i);
        Vec3 friend = null;
        double bond = 0;
        for (Member o : members.values()) {
            Integer i = o.body != null ? o.body.seat >= 0 ? (Integer) o.body.seat : null : o.seat == null ? null : number.get(o.seat);
            if (i == null || o == m || !m.v.mood.mentions.containsKey(o.v.id)) continue;
            double b = CrowdMood.bond(m.v.mood, m.v.id, o.v.mood, o.v.id, cfg, ms);
            if (b > bond) {
                bond = b;
                friend = seats.get(i);
            }
        }
        // the block of people opposite the streamer grows with the crowd: a bit less than half of its seats are taken
        double pool = Math.min(grid.length, Math.max(60, members.size() * 2.5)), best = Double.MAX_VALUE;
        if (extras.openSeats() > 0) pool = Math.min(grid.length, extras.openSeats());
        // quiet ones come back to their own seat every time, in every stream; the more they talk, the less it counts
        int own = extras.home(m.v);
        double h = own < 0 || walking ? 1 : Math.min(1, CrowdMood.heat(m.v.mood, cfg, ms) / frontHeat);
        double at = match.mood.share(m.v.mood, frontHeat, walking, cfg, ms) * pool;
        if (h < 1) at = h * at + (1 - h) * own;
        Vec3 c = arena.middle(), out = null;
        double here = m.seat == null ? 0 : Math.atan2(m.seat.z - c.z, m.seat.x - c.x);
        for (int i = 0; i < grid.length; i++) {
            if (taken[i]) continue;
            Vec3 s = seats.get(i);
            if (walking && (Math.abs(Math.IEEEremainder(Math.atan2(s.z - c.z, s.x - c.x) - here, 2 * Math.PI)) > 0.8 || flat(s, m.seat) < 1.5 || m.v.afk && flat(s, c) < flat(m.seat, c) - 0.5)) continue; // (who lurks stays in the back row)
            double p;
            if (friend != null && !walking) p = flat(s, friend);
            else {
                p = Math.abs(i - at) / pool + random.nextDouble() * 0.12 * h;
                if (h < 1) {
                    double d = s.distanceTo(seats.get(own));
                    p += cfg.crowdHomePull * 0.25 * (1 - h) * d / (d + 2);
                }
                for (int j : near[i]) if (taken[j]) p += cfg.crowdGapWeight * 0.1;
            }
            if (p < best) {
                best = p;
                out = s;
            }
        }
        return out;
    }

    /** "!get up", "!stand", "!walk" from a seat: along the rows for a little while, and down on another one. */
    void roam(Viewers.Viewer v) {
        Member m = members.get(v);
        long t = now();
        if (m == null || m.watching == null || !m.seated || m.called || t < m.nextOrder) return;
        ArenaConfig cfg = match.config();
        if (members.values().stream().filter(o -> o.roaming).count() >= cfg.standWalkersMax) return;
        Vec3 from = m.seat, to = pick(m, true);
        if (to == null) to = from;
        up(m);
        m.act = null;
        if (to != from) {
            extras.freeSeat(m.seatNo);
            m.seatNo = number.get(to);
            extras.take(m.seatNo);
            extras.settle(v, m.seatNo);
            m.seat = to;
        }
        m.roaming = true;
        m.nextOrder = t + Math.round(cfg.rvbOrderSeconds * 20);
        Mob mob = m.watching;
        trip(mob, arena.stroll(from, to, (random.nextBoolean() ? 1 : -1) * (15 + random.nextInt(20))), cfg.standWalkSpeed, t, false, () -> {
            m.roaming = false;
            sit(m);
        });
        match.standOrders++;
        ClayArena.LOGGER.info("Clay Arena order: {} walks round the stands", v.name);
    }

    /** Fight commands from a seat: shadow boxing. call null: a bit of everything. */
    void box(Viewers.Viewer v, MoveCall.Call call) {
        Member m = members.get(v);
        long t = now();
        if (m != null && m.body != null && t >= m.nextOrder && extras.box(m.body, call)) { // in the crowd, without a soldier of its own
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
    void up(Member m) {
        if (m.box != null) m.box.stop();
        m.box = null;
        m.roaming = false;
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
        if (way.stream().noneMatch(p -> flat(p, mob.position()) < 1.3)) { // on a walk somewhere else: the way from there
            way = new ArrayList<>(arena.way(arena.behind(mob.position())));
            way.remove(way.size() - 1);
        }
        java.util.Collections.reverse(way);
        // on its way already: only the rest of it
        int near = 0;
        for (int i = 1; i < way.size(); i++) if (flat(way.get(i), mob.position()) < flat(way.get(near), mob.position())) near = i;
        return new ArrayList<>(way.subList(near, way.size()));
    }

    /** Called down: up the stairs, and out of sight it waits for the gate to open. */
    private void down(Member m) {
        m.called = true;
        Mob mob = m.watching;
        up(m);
        trip(mob, back(mob, m.seat), 0.2, now() + random.nextInt(12), false, () -> {
            mob.discard();
            m.watching = null;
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

    /** One step for everybody who is on their way. */
    private void walk(long t) {
        for (Trip w : new ArrayList<>(trips)) {
            if (t < w.from || !trips.contains(w)) continue;
            if (w.mob.isRemoved()) {
                trips.remove(w);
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

    /** Not everybody fits on the field: only the chosen ones go in; and whether that was decided for the coming wave. */
    private boolean choosing, chosen;

    /**
     * Who goes in with the next wave when there are more than fit (the field is capped, everybody else sits in
     * the stands). Half of the places are for those who did something in the last minute, the other half for everybody;
     * within both whoever has waited longest goes first.
     */
    private void choose(long t) {
        List<Member> wait = new ArrayList<>();
        for (Member m : members.values()) {
            m.next = false;
            if (m.x == null && m.out == null && !m.leaving && !m.v.sitOut) wait.add(m);
        }
        Room room = new Room(!playing);
        int places = room.left(), n = 0;
        choosing = wait.size() > places;
        if (!choosing) return;
        java.util.Collections.shuffle(wait, random);
        wait.sort(Comparator.comparingLong(m -> m.backAt));
        for (Member m : wait) if (n < (places + 1) / 2 && (t - m.lastActive < 1200 || t < m.wanted) && room.take(m.v)) {
            m.next = true;
            n++;
        }
        for (Member m : wait) if (!m.next && room.take(m.v)) m.next = true;
    }

    // =====================================================================================================
    // the battle

    void tick() {
        if (building != null) {
            if (building.step()) {
                RvbArena a = building;
                building = null;
                match.config().rvbArenaBuilt = RvbArena.VERSION;
                land.rebuilt(match.level());
                ConfigIO.save(match.config());
                ClayArena.LOGGER.info("Clay Arena: the Red vs Blue stadium stands at {}", a.c.toShortString());
                begin(a);
            } else if (now() % 20 == 0) match.hud.title(match.level().getServer(), "BUILDING THE STADIUM", building.percent() + "%");
        }
        if (wanted && !on && building == null && match.idle()) {
            wanted = false;
            String said = start();
            if (!on && building == null) match.feed.add(said, Feed.GOLD);
        }
        if (!on) return;
        ArenaConfig cfg = match.config();
        long t = now();
        Duel d = match.duel;
        long ms = System.currentTimeMillis();
        long next = playing ? nextWave : t + (roundEnds - ms) / 50; // when the next ones go in
        boolean calling = next - t < 100 && t - started > 60; // time to come down from the stands, whoever has waited longest first
        Room room = calling ? new Room(false) : null;
        List<Member> all = new ArrayList<>(members.values());
        if (next - t < 160 && !chosen) {
            chosen = true;
            choose(t);
        }
        if (calling) {
            for (Member m : all) if (m.body == null && m.x == null && m.out == null && (m.called || m.ready)) room.take(m.v);
            all.sort(Comparator.comparingLong(m -> m.backAt));
        }
        for (Member m : all) {
            if (m.body != null || m.x != null || m.out != null) continue;
            if (m.watching == null) { // behind the doors
                if (m.ready || m.leaving || t < m.backAt || next - t < 110 && t - started > 60) continue; // no use sitting down now
                if (t < fullUntil && t > fullUntil - 20) continue;
                watch(m, t - started < 60);
                if (m.seat == null) fullUntil = t + 10; // every seat is taken: the others need not look now
            } else if (calling && !m.called && !m.v.sitOut && (!choosing || m.next) && room.take(m.v)) {
                down(m);
            } else if (m.seated) sitting(m, t);
        }
        if (playing) {
            if (t >= nextWave) callWave(cfg, t);
            launchReady(t);
        } else if (ms >= roundEnds && backFor != null) {
            back();
            return;
        } else if (ms >= roundEnds && !members.isEmpty()) nextRound();
        if (collecting >= 0) collect(t, ms);
        walk(t);
        extras.tick(t, playing ? nextWave - t : next - t);
        gates(t);
        if (land.step()) hides();
        match.flags.tick(t);
        floor.tick(match.level(), t, cfg.galaxyFloorSeconds);
        floor.scars.tick(match.level(), arena.middle(), playing, roundEnds - ms, cfg.rvbLeaveSeconds);
        if (playing && !galaxies.isEmpty() && t % 5 == 0) for (Member m : members.values()) {
            Integer n = m.x == null ? null : galaxies.remove(m.v);
            if (n != null) boom(m, n);
        }
        if (!called.isEmpty() && t % 10 == 0) called.removeIf(c -> (Long) c[2] < t || mention((Viewers.Viewer) c[0], (Viewers.Viewer) c[1], false));
        if (t % 2 == 0) d.beacon = beacon();
        d.tick(t);
        match.battleLoot(t);
        for (Member m : new ArrayList<>(members.values())) {
            Duel.Fighter x = m.x;
            if (x == null) continue;
            if (x.order != Order.SIT && x.mob.isPassenger()) offSeat(x);
            if (x.order != Order.HIDE && x.mob.isShiftKeyDown()) x.mob.setShiftKeyDown(false);
            if (x.down && !x.downHandled) fell(m);
            else if (x.mob.isRemoved() || !x.mob.isAlive()) { // lost some other way (a command, the void): it just waits for the next wave
                ClayArena.LOGGER.warn("Clay Arena: {} went missing at {}: removed {}", x.viewer.name, x.mob.position(), x.mob.getRemovalReason());
                x.down = x.downHandled = true;
                m.x = null;
                m.backAt = t + 20;
            }
        }
        if (t % 4 == 0) look();
        if (t % 20 == 0) {
            List<Integer> red = new ArrayList<>(), blue = new ArrayList<>();
            for (Member m : members.values()) {
                Mob b = m.x != null ? m.x.mob : m.out;
                if (b != null) (m.team == 0 ? red : blue).add(b.getId());
            }
            if (red.isEmpty() && blue.isEmpty()) red.add(-1); // nobody, but the mode is on (an empty list means it is over)
            extras.teams(red, blue);
            GuardNet.teams(red, blue);
        }
        if (!playing) return;
        // nobody to fight: the clock waits
        if (members.keySet().stream().filter(v -> !v.sitOut).count() < 2) {
            if (pausedAt == 0) pausedAt = ms;
        } else if (pausedAt != 0) {
            roundEnds += ms - pausedAt;
            pausedAt = 0;
        }
        if (pausedAt == 0 && (ms >= roundEnds || (cfg.rvbScoreToWin > 0 && Math.max(score[0], score[1]) >= cfg.rvbScoreToWin))) roundOver();
    }

    /** The next wave: everybody who is ready behind the gates, or still on the way down there. */
    private void callWave(ArenaConfig cfg, long t) {
        nextWave = t + Math.round(cfg.rvbWaveSeconds * 20);
        gateCount[0] = gateCount[1] = 0;
        int fighting = fighting(), n = 0;
        Room room = new Room(false);
        List<Member> l = new ArrayList<>();
        for (Member m : members.values()) if (!m.v.sitOut && m.body == null && m.x == null && m.out == null && (m.watching == null || m.called)) l.add(m);
        l.sort(Comparator.<Member>comparingInt(m -> m.ready || m.called ? 0 : m.next ? 1 : 2).thenComparingLong(m -> m.backAt)); // those already told to come, then the chosen ones, then whoever has waited longest
        chosen = false;
        for (Member m : l) if (room.take(m.v)) {
            m.ready = true;
            n++;
        }
        extras.wave();
        if (n > 0 && Math.random() < cfg.rvbBookChance) match.dropBook();
        if (n > 0) for (Member m : members.values()) if (m.x != null && m.x.order == Order.DANCE) m.x.order = null; // the dance is over, here they come
        if (n == 0 && extras.count() == 0 && Math.min(size(0), size(1)) == 0) balance();
        else if (n > 0) ClayArena.LOGGER.info("Clay Arena: wave of {} runs in, {} on the field", n, fighting);
    }

    private void launchReady(long t) {
        List<Member> l = new ArrayList<>();
        for (Member m : members.values()) if (m.v.sitOut) m.ready = false;
        for (Member m : members.values()) if (m.ready && !m.leaving && m.watching == null && m.x == null && m.out == null) l.add(m);
        if (l.isEmpty()) return;
        java.util.Collections.shuffle(l, random);
        l.sort(Comparator.comparingInt(m -> picked(m.v) >= 0 ? 0 : 1)); // those who picked a side first: the others even it out
        for (Member m : l.subList(0, Math.min(6, l.size()))) launch(m, t);
    }

    /** Between the calls: what somebody does on their seat (only their own command). */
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
        if (m.act == Order.WAVE) {
            if (age % 7 == 0) mob.swing(net.minecraft.world.InteractionHand.MAIN_HAND, true);
            return;
        }
        if (m.act.claps()) return; // (Dances moves the arms)
        if (mob.isPassenger()) {
            up(m);
            m.seated = true; // still its place: it only stands
        }
        mob.setPos(m.seat.x, m.seat.y + (m.act == Order.DANCE ? 0 : 0.4 * Math.abs(Math.sin(age * 0.3))), m.seat.z); // (a dance: Dances moves the body)
    }

    private void act(Member m, Order o, long t, int ticks) {
        m.act = o;
        m.actFrom = t;
        m.actUntil = t + ticks;
    }

    private void fell(Member m) {
        ArenaConfig cfg = match.config();
        Duel.Fighter x = m.x;
        x.downHandled = true;
        offSeat(x);
        Duel.Fighter by = x.lastFoe != null && x.lastFoe.team != x.team ? x.lastFoe : null;
        Member k = by == null ? null : members.get(by.viewer);
        score[1 - m.team]++;
        if (k != null) {
            k.kos++;
            match.mvp.kill(k.v);
            k.spree++;
            match.feed.quiet(k.v.name + " knocks out " + m.v.name, k.team == 0 ? Feed.RED : Feed.BLUE);
            if (k.spree == 3 || k.spree % 5 == 0) match.feed.add(k.v.name + " is on a streak: " + k.spree + " knockouts!", Feed.GOLD);
        } else match.feed.quiet(m.v.name + " is out", 1 - m.team == 0 ? Feed.RED : Feed.BLUE);
        m.falls++;
        m.spree = 0;
        lived(m);
        match.collapse(x, by);
        m.x = null;
        m.backAt = now() + 24; // once it has fallen, it sits down in the stands
    }

    /** When this match began. */
    private long roundBegan;

    /** The first seconds of a match: both teams come running out of their gates. */
    boolean entrance(double seconds) { return playing && System.currentTimeMillis() - roundBegan < seconds * 1000; }

    private void nextRound() {
        roundBegan = System.currentTimeMillis();
        floor.scars.restore(match.level()); // whole again, whatever happened in the break
        round++;
        playing = true;
        collecting = -1;
        match.duel.resting = false;
        score[0] = score[1] = 0;
        roundEnds = System.currentTimeMillis() + Math.max(30, match.config().rvbRoundSeconds) * 1000L;
        pausedAt = 0;
        nextWave = now();
        gateFree[0] = gateFree[1] = 0;
        for (Member m : members.values()) {
            m.kos = m.falls = m.spree = 0;
            m.fell = false;
        }
        match.hud.title(match.level().getServer(), "MATCH " + round, "Fight!");
    }

    /** Sits out from now on: off the field through its own gate and up to the stands. (Back in: the next wave calls it as always.) */
    void sitOut(Viewers.Viewer v) {
        Member m = members.get(v);
        if (m == null || !v.sitOut) return;
        m.ready = false;
        if (m.out != null) turnBack(m);
        else if (m.x != null && !m.x.down) {
            m.backAt = now() + 400; // (until it is off the field)
            walkOut(m, m.team, () -> m.backAt = now() + 10);
        }
    }

    /** "!afk": up from its seat and out, and in again to one in the back row. (From the field sitOut walks it off, and it sits down there.) */
    void toTheBack(Viewers.Viewer v) {
        Member m = members.get(v);
        if (m == null || m.watching == null || m.called) return;
        Mob mob = m.watching;
        up(m);
        m.called = true; // (busy until it is out)
        trip(mob, back(mob, m.seat), 0.2, now(), false, () -> {
            mob.discard();
            m.watching = null;
            m.called = false;
        });
    }

    /** On its way in: it turns round. */
    private void turnBack(Member m) {
        Mob mob = m.out;
        m.out = null;
        m.backAt = now() + 200;
        m.leaving = true;
        trips.removeIf(t -> t.mob == mob);
        trip(mob, arena.exit(mob.position(), m.team), 0.2, 0, true, () -> {
            m.leaving = false;
            mob.discard();
            m.backAt = now() + 10;
        });
    }

    /** The team that is out on the field collecting after a match it won; -1: nobody. */
    private int collecting = -1;

    /** Between two matches: the winners have collected long enough, everybody off the field. */
    private void collect(long t, long ms) {
        if (roundEnds - ms <= match.config().rvbLeaveSeconds * 1000) {
            collecting = -1;
            match.duel.resting = false;
            for (Member m : members.values()) if (m.x != null) walkOut(m, m.team, () -> m.backAt = now() + 10);
            return;
        }
        if (t % 10 != 0) return;
        for (Member m : members.values()) // nothing left for it: it celebrates
            if (m.x != null && !m.x.down && m.x.lootTarget == null && t >= m.x.orderUntil && random.nextInt(8) == 0)
                match.duel.order(match.duel.indexOf(m.x), new Order[]{Order.JUMP, Order.WAVE, Order.DANCE}[random.nextInt(3)], null, t);
    }

    /** The break: everybody goes to the stands and gathers power for the next round; the winners collect what lies on the field first. */
    private void rest(double seconds, int winners) {
        playing = false;
        collecting = winners;
        match.duel.resting = true;
        roundEnds = System.currentTimeMillis() + Math.round(Math.max(3, seconds) * 1000);
        extras.recall();
        for (Member m : members.values()) {
            m.ready = false;
            if (m.out != null) { // on its way in: it turns round
                Mob mob = m.out;
                m.out = null;
                m.backAt = now() + 200;
                m.leaving = true;
                trip(mob, arena.exit(mob.position(), m.team), 0.2, 0, true, () -> {
                    m.leaving = false;
                    mob.discard();
                    m.backAt = now() + 10;
                });
            } else if (m.x != null) {
                m.backAt = now() + 400; // (until it is off the field)
                if (m.team == winners) continue; // they stay and collect
                walkOut(m, m.team, () -> m.backAt = now() + 10);
            }
        }
    }

    /** All matches so far, for the Discord app's bar; in its own file, which no install touches. */
    private static final java.nio.file.Path WINS = net.neoforged.fml.loading.FMLPaths.CONFIGDIR.get().resolve("clayarena-rvb.json");

    /**
     * A side won: everybody who fought in the match gets a win or a loss by the side they were on last (it may change with
     * every life). The match itself counts when at least two real viewers fought and no more test viewers than real ones.
     */
    private void won(int w) {
        int real = 0, test = 0;
        for (Member m : members.values()) {
            if (!m.fell) continue;
            if (m.v.id.startsWith("test:")) test++;
            else real++;
            match.mvp.battleDone(m.v, m.team == w);
            if (m.team == w) m.v.wins++;
        }
        if (real < 2 || test > real) return;
        try {
            var o = new com.google.gson.JsonObject();
            if (java.nio.file.Files.exists(WINS)) o = com.google.gson.JsonParser.parseString(java.nio.file.Files.readString(WINS)).getAsJsonObject();
            for (String k : new String[]{"red", "blue"}) if (!o.has(k)) o.addProperty(k, 0);
            String k = w == 0 ? "red" : "blue";
            o.addProperty(k, o.get(k).getAsInt() + 1);
            java.nio.file.Path tmp = WINS.resolveSibling(WINS.getFileName() + ".tmp");
            java.nio.file.Files.writeString(tmp, o.toString());
            java.nio.file.Files.move(tmp, WINS, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        } catch (java.io.IOException | RuntimeException e) {
            ClayArena.LOGGER.warn("Clay Arena: could not count the match in {}: {}", WINS, e.toString());
        }
    }

    private void roundOver() {
        List<Member> top = top();
        String best = top.isEmpty() || top.get(0).kos == 0 ? "" : "Best fighter: " + top.get(0).v.name + " (" + top.get(0).kos + " knockouts)";
        String how = Math.max(score[0], score[1]) + " to " + Math.min(score[0], score[1]);
        if (score[0] == score[1]) {
            match.hud.title(match.level().getServer(), "IT'S A TIE!", best);
            match.feed.add("Match " + round + " is a tie, " + how, Feed.GOLD);
        } else {
            int w = score[0] > score[1] ? 0 : 1;
            match.hud.title(match.level().getServer(), TEAM[w] + " WINS THE MATCH!", best);
            won(w);
            match.feed.add(TEAM[w] + " wins match " + round + ", " + how, w == 0 ? Feed.RED : Feed.BLUE);
        }
        if (!best.isEmpty()) match.feed.add(best, Feed.GOLD);
        ClayArena.LOGGER.info("Clay Arena: Red vs Blue round {} ends {} : {}. {}", round, score[0], score[1], best);
        match.celebrate(10);
        // a tie: whoever has more soldiers left on the field collects (before 12-26 both sides walked off and everything stayed there)
        int here = 0;
        for (Member m : members.values()) if (m.x != null && !m.x.down) here += m.team == 0 ? 1 : -1;
        int crew = score[0] != score[1] ? score[0] > score[1] ? 0 : 1 : here != 0 ? here > 0 ? 0 : 1 : random.nextInt(2);
        rest(Math.max(match.config().rvbBreakSeconds, 30 + match.config().rvbLeaveSeconds), crew); // half a minute to collect, at least
        ClayArena.LOGGER.info("Clay Arena: {} stays and collects{}", TEAM[crew], score[0] == score[1] ? " (a tie, more of them are left)" : "");
    }

    /** A whole side is gone: half of the other one (the newest, nobody who picked their side) goes over at once. */
    private void balance() {
        for (int k = 0, n = Math.abs(size(0) - size(1)) / 2; k < n; k++) {
            int from = size(0) > size(1) ? 0 : 1;
            Member last = null;
            for (Member m : members.values()) if (m.x != null && m.team == from && picked(m.v) < 0) last = m;
            if (last == null) return;
            Member moved = last; // out through one gate, in through the other
            moved.backAt = now() + 400;
            walkOut(moved, -1, () -> moved.ready = true);
        }
    }

    private List<Member> top() {
        List<Member> l = new ArrayList<>(members.values());
        l.sort(Comparator.<Member>comparingInt(m -> -m.kos).thenComparingInt(m -> m.falls));
        return l;
    }

    // =====================================================================================================
    // the viewers' own commands

    /** The command in a chat, null if it is none. "!stop" and "!fight" are STOP. */
    static Order order(String text) {
        String w = word(text);
        if (w == null) return null;
        for (Order o : Order.values()) for (String k : o.words) if (w.equals(k) || o == Order.DANCE && w.startsWith(k)) return o;
        return null;
    }

    private static final java.util.regex.Pattern COMMAND = java.util.regex.Pattern.compile("(?<![^\\s])!\\s?(" + java.util.Arrays.stream(Order.values())
            .flatMap(o -> o == Order.DANCE ? java.util.stream.Stream.of(DanceMoves.pattern()) : java.util.Arrays.stream(o.words)).collect(java.util.stream.Collectors.joining("|")) + "|bread|breb|stop|fight|attack|switch(?:\\s?(?:teams?|sides?|red|blue|random))*)(?![\\p{L}\\p{N}])", java.util.regex.Pattern.CASE_INSENSITIVE);

    /** "!switch" also counts when another mode is on. */
    static boolean switching(String text) {
        String w = word(text);
        return w != null && w.startsWith("switch");
    }

    /** The first command in a chat, wherever it stands in it. */
    static String word(String text) {
        var m = text == null ? null : COMMAND.matcher(text);
        if (m == null || !m.find()) return null;
        String w = m.group(1).toLowerCase(Locale.ROOT);
        return w.equals("breb") ? "bread" : w; // as viewers really typed it
    }

    /** What is left of a chat for the bubble over the head: the words, without the commands. */
    static String spoken(String text) { return text == null ? null : COMMAND.matcher(text).replaceAll("").replaceAll("\\s+", " ").strip(); }

    /**
     * "!switch", "!switch team", "!switch red", "!switch blue": picks the side, exactly as the Discord page does, until
     * they pick again. In the stands it counts from the next wave; on the field nobody changes colour in mid-fight, so from the next life.
     */
    private void change(Viewers.Viewer v, Member m, String w) {
        long t = now();
        if (m != null) {
            if (t < m.nextSwitch) return;
            m.nextSwitch = t + 60;
        }
        int was = m != null && (m.x != null || m.out != null) ? m.team : picked(v) >= 0 ? picked(v) : m == null ? -1 : m.team;
        String to = w.contains("red") ? "Red" : w.contains("blue") ? "Blue" : w.contains("random") ? "Random" : (was < 0 ? random.nextBoolean() : was == 1) ? "Red" : "Blue";
        if (!ClayArena.viewerStore().team(v, v.handle(), to)) v.team = "Random".equals(to) ? "" : to; // (a test viewer has nothing saved)
        int side = picked(v);
        boolean later = m != null && m.x != null && m.team != side;
        match.feed.add(v.name + (side < 0 ? " fights for a random team" : (on ? " joins the " : " is on the ") + TEAM[side] + " team") + (later ? " after this life!" : "!"),
                side == 0 ? Feed.RED : side == 1 ? Feed.BLUE : Feed.GOLD);
        Mob mob = m == null ? null : soldier(v);
        if (mob != null && side >= 0) { // a puff in its new colour, so it is seen that it worked
            var dust = new net.minecraft.core.particles.DustParticleOptions(side == 0 ? new org.joml.Vector3f(1, 0.15f, 0.12f) : new org.joml.Vector3f(0.2f, 0.4f, 1), 0.8f);
            match.level().sendParticles(dust, mob.getX(), mob.getY() + 0.35, mob.getZ(), 30, 0.22, 0.25, 0.22, 0);
        }
        ClayArena.LOGGER.info("Clay Arena: {} switches to {}", v.name, to);
    }

    void chat(Viewers.Viewer v, String text) {
        Member m = members.get(v);
        String w = word(text);
        if (w != null && w.startsWith("switch")) {
            change(v, m, w);
            return;
        }
        if (m == null || w == null) return;
        if (m.body != null && m.body.fights()) extras.realNow(m); // it does what they say at once
        if (m.x == null) {
            cheer(m, order(text), DanceMoves.pick(w));
            return;
        }
        if (m.x.down) return;
        if (w.equals("stop") || w.equals("fight") || w.equals("attack")) {
            m.x.order = null;
            m.x.flag = null;
            return;
        }
        Order o = order(text);
        long t = now();
        if (o == null || o == Order.RUN && match.flags.hurry(m.x)) return;
        if (t < m.nextOrder) {
            if (m.x.order != o && m.x.flag == null) match.notNow(v, o, "needs a breather before the next %");
            return;
        }
        m.nextOrder = t + Math.round(match.config().rvbOrderSeconds * 20);
        Vec3 to = null;
        if (o == Order.COME) to = match.duel.beacon;
        match.duel.covers = hides; // (which one: Duel.cover)
        match.duel.order(match.duel.indexOf(m.x), o, to, t, DanceMoves.pick(w));
        if (o == Order.SIT) match.sitDown(match.level(), m.x.mob, m.x.mob.position());
        match.standOrders++;
        ClayArena.LOGGER.info("Clay Arena order: {} {}", v.name, o);
    }

    /** Commands from the stands: only what can be done on a seat. */
    private void cheer(Member m, Order o, int dance) {
        long t = now();
        if (o == null || t < m.nextOrder) return;
        if (m.body != null) {
            if (!m.body.seated() || !o.show() || !extras.act(m, o, o.ticks(match.config()))) return;
            match.standOrders++;
            m.nextOrder = t + Math.round(match.config().rvbOrderSeconds * 20);
            return;
        }
        if (m.watching == null || !m.seated) return;
        if (o == Order.SIT) m.actUntil = t; // (sitting is what they do anyway)
        else if (o.show()) act(m, o, t, o.ticks(match.config()));
        else {
            match.notNow(m.v, o, "is in the stands: % works on the field");
            return;
        }
        if (o == Order.DANCE || o.claps()) {
            Mob mob = m.watching;
            Dances.start(mob, o.dance(dance), o.ticks(match.config()), () -> m.act == o && m.watching == mob && !m.called);
        }
        m.nextOrder = t + Math.round(match.config().rvbOrderSeconds * 20);
        match.standOrders++;
        ClayArena.LOGGER.info("Clay Arena order: {} {} in the stands", m.v.name, o);
    }

    /** v wrote @to in the chat. If one of them sits in the stands, it counts once both are on the field (until a little after the next wave). */
    void mention(Viewers.Viewer v, Viewers.Viewer to) {
        if (v == to || !members.containsKey(v) || !members.containsKey(to) || mention(v, to, true)) return;
        for (Viewers.Viewer o : new Viewers.Viewer[]{v, to}) members.get(o).wanted = now() + 1200; // both get a real soldier
        called.removeIf(c -> c[0] == v);
        called.add(new Object[]{v, to, now() + Math.max(1200, Math.round(match.config().rvbWaveSeconds * 20) + 600)});
    }

    private boolean mention(Viewers.Viewer v, Viewers.Viewer to, boolean chat) {
        Member a = members.get(v), b = members.get(to);
        if (a == null || b == null || a.x == null || b.x == null || a.x.down || b.x.down) return false;
        boolean known = a.x.mention == b.x;
        match.duel.mention(match.duel.indexOf(a.x), match.duel.indexOf(b.x), now() + Math.round(match.config().rvbMentionSeconds * 20));
        if (!known) match.feed.add(a.team == b.team ? v.name + " and " + to.name + " team up!" : v.name + " goes after " + to.name + "!", Feed.GOLD);
        ClayArena.LOGGER.info("Clay Arena mention: {} @ {} ({}{})", v.name, to.name, a.team == b.team ? "group" : "foes", chat ? "" : ", from the stands");
        return true;
    }

    static void offSeat(Duel.Fighter x) {
        Entity seat = x.mob.getVehicle();
        if (seat == null) return;
        Vec3 p = seat.position();
        x.mob.stopRiding();
        x.mob.teleportTo(p.x, Math.floor(p.y + 0.6) + 0.02, p.z);
        if (seat.getTags().contains(Match.SEAT_TAG)) seat.discard();
    }

    // =====================================================================================================
    // where the streamer looks

    /** The spot on the field in the middle of the streamer's view. */
    private Vec3 beacon() {
        ServerPlayer p = streamer();
        if (p == null) return null;
        Vec3 eye = p.getEyePosition(), dir = p.getViewVector(1), c = arena.middle();
        var hit = match.level().clip(new ClipContext(eye, eye.add(dir.scale(140)), ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, p));
        Vec3 d = hit.getLocation().subtract(c).multiply(1, 0, 1);
        double max = RvbArena.FIELD - 2;
        if (d.length() > max) d = d.normalize().scale(max);
        return arena.ground(d.x, d.z);
    }

    ServerPlayer streamer() {
        ServerPlayer any = null;
        for (ServerPlayer p : match.level().players()) {
            if (p.position().distanceTo(arena.middle()) > 150) continue;
            if (ClayArena.isCamera(p)) return p;
            any = p;
        }
        return any;
    }

    /**
     * Health bars only for the soldier in the middle of the streamer's view and the ones close around it, and none at all from
     * further than rvbFocusDistance. Whoever has a bar keeps it until it is clearly out of focus for a second,
     * so bars don't come and go while people move along the edge.
     */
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
        long s = secondsLeft();
        if (!playing) return backFor != null ? "BACK TO THE ARENA IN " + s : "MATCH " + (round + 1) + " STARTS IN " + s;
        return String.format("RED %d : %d BLUE  |  %d:%02d  |  %d vs %d  |  WAVE IN %d", score[0], score[1], s / 60, s % 60, size(0), size(1), waveIn());
    }

    private long waveIn() { return Math.max(0, (nextWave - now() + 19) / 20); }

    /** The small line under the clock on the TVs. */
    String waitLine() {
        if (!playing) return (collecting >= 0 ? TEAM[collecting] + " COLLECTS THE LOOT, " : "") + (backFor != null ? "BACK TO THE ARENA" : "MATCH " + (round + 1)) + " IN " + secondsLeft();
        int n = 0;
        for (Member m : members.values()) if (m.x == null && m.out == null) n++;
        return n == 0 ? "EVERYBODY IS FIGHTING" : "NEXT WAVE IN " + waveIn() + "  (" + n + " READY)";
    }

    /** The diamond TV: ten of each team with their knockouts (red first), then everybody by knockouts. */
    void tv() {
        List<Member> top = top();
        List<String> card = new ArrayList<>(), pool = new ArrayList<>();
        for (int team = 0; team < 2; team++) {
            int n = 0;
            for (Member m : top) if (m.team == team && n < 10) {
                card.add(m.v.name + "  " + m.kos);
                n++;
            }
            for (; n < 10; n++) card.add("");
        }
        for (Member m : top) if (pool.size() < 30) pool.add((char) ('0' + m.v.boosts(6000)) + m.v.name);
        GuardNet.tvQueue(card, true, "", "", "", pool);
    }

    /** The gold TV's ten places: most knockouts this round. */
    List<String> board() {
        List<String> out = new ArrayList<>();
        for (Member m : top()) {
            if (out.size() >= 30 || m.kos == 0) break;
            out.add(m.v.name);
            out.add(String.valueOf(m.kos));
            out.add(String.valueOf(m.falls));
        }
        return out;
    }

    String status() {
        if (building != null) return "Building the stadium: " + building.percent() + "%";
        if (!on) return "Red vs Blue is off";
        int in = 0, watching = 0, orders = 0;
        for (Member m : members.values()) {
            if (m.x != null) in++;
            if (m.watching != null) watching++;
            if (m.x != null && m.x.order != null) orders++;
        }
        return "Round " + round + (playing ? ": " : " is over: ") + line() + " | fighting " + in + ", in the stands " + watching + ", places " + match.duel.f.length + ", busy with a command " + orders
                + ", health bars " + focus.size() + ", field " + land.now() + (land.changing() ? " (changing)" : "") + extras.status();
    }
}
