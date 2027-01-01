package com.clayarena;

import net.minecraft.world.level.ChunkPos;
import java.util.Set;
import java.util.HashSet;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.DoubleTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.List;
import java.util.UUID;

/**
 * The bigger versus arena: the first arena, copied block by block to a free place with its four quarters pulled
 * apart, so everything built by hand is the same and only the middle rows repeat. The floor in it is the stadium's overworld
 * field: a Universe changes the biome, a Galaxy lays its glass over it and spells dig craters. The first arena is only read, never
 * changed: "/arena versus old" goes back to it, "/arena versus new" to the new one.
 */
final class Versus {
    /** Rows this far from the middle stay together (the TVs, the entrances, the gates); the next row is the one that repeats. */
    private static final int KEEP = 3;
    /** What is copied, from the middle of the floor: how far out, and from where to where. */
    private static final double BOWL = 17.55, RIM = 21.5;
    private static final int LOW = -6, STANDS = 5, HIGH = 32;
    /** The way in behind the stands: how far to each side, and its last row. */
    private static final int WAY = 10, BACK = 19;
    private static final int A_TICK = 40;

    private final Match match;
    final RvbFloor floor = new RvbFloor("clayarena-versus", "clayarena-versus-craters.txt");
    private Ground field;
    private RvbLand land;
    private boolean open;

    // while it is being built
    private int grow, at;
    private boolean building, goThere;
    private BlockPos from, to;
    private int wide;
    /** Asked for during a match: the new one (true) or the old one, and since when. */
    private Boolean wanted;
    private long wantedAt;

    Versus(Match match) { this.match = match; }

    /** Its battlefield. */
    private final class Ground implements Field {
        private final BlockPos c;
        private final FieldShape shape;

        Ground(BlockPos c, int radius) {
            this.c = c;
            shape = Versus.shape(radius);
        }

        @Override public String files() { return "clayarena-versus"; }
        @Override public BlockPos c() { return c; }
        @Override public FieldShape shape() { return shape; }
        @Override public int top(int dx, int dz) { return land.height(dx, dz); }
        @Override public List<String> biomes() { return match.config().rvbBiomes; }
        /** Whoever has a soldier here: on the floor or in the stands. */
        @Override public boolean here(Viewers.Viewer v) { return star(v) != null; }
        @Override public Mob star(Viewers.Viewer v) {
            int i = match.fighting(v);
            if (i >= 0 && match.duel != null && i < match.duel.f.length && match.duel.f[i].down) return null;
            Mob m = match.soldierOf(v);
            return m == null || !m.isAlive() ? null : m;
        }
        @Override public RvbFloor floor() { return floor; }
    }

    /** The field for this radius: a clearing up to just in front of the wall. */
    static FieldShape shape(int radius) { return new FieldShape(true, radius + 0.3, radius - 2.2, 0, 180); }

    // ---- where a block comes from ---------------------------------------------------------------------------------

    /** The old arena's row for this row of the new one. */
    static int old(int n, int grow) {
        int a = Math.abs(n), s = Integer.signum(n);
        return a <= KEEP ? n : a <= KEEP + grow ? s * (KEEP + 1) : s * (a - grow);
    }

    /** And the other way round. */
    static int moved(int n, int grow) { return Math.abs(n) <= KEEP ? n : n + Integer.signum(n) * grow; }

    private static boolean repeats(int n, int grow) { return Math.abs(n) > KEEP && Math.abs(n) <= KEEP + grow; }

    /** What stands at this place of the new arena, null: nothing of ours. The floor itself comes from the field. */
    private BlockState at(ServerLevel level, int dx, int dy, int dz) {
        int ox = old(dx, grow), oz = old(dz, grow);
        double was = Math.hypot(ox, oz), r = Math.hypot(dx, dz), wall = match.config().radius + grow + 0.3;
        // the way in from the corridor doors: behind the stands along the back, and in under the TV. In the old arena that is the room
        // there; here only its floor, with an invisible fence, or everybody would fall off it
        boolean step = dy == STANDS - 1 && Math.abs(ox) <= WAY && oz >= 14 && oz <= BACK;
        boolean fence = dy >= STANDS && dy < STANDS + 5 && (oz == BACK + 1 && Math.abs(ox) <= WAY + 1 || Math.abs(ox) == WAY + 1 && oz >= 14 && oz <= BACK + 1);
        if (fence && level.getBlockState(from.offset(ox, dy, oz)).isAir()) return Blocks.BARRIER.defaultBlockState();
        if (was > (dy < STANDS && !step ? BOWL : RIM)) return null;
        if (r <= wall && dy < STANDS) return dy == LOW ? Blocks.STONE.defaultBlockState() : null;
        if (dy < -1) return Blocks.STONE.defaultBlockState();
        BlockPos p = from.offset(ox, dy, oz);
        BlockState s = level.getBlockState(p);
        // the pit is a circle again: its corners are wall, and the barrier in front of the stands goes along
        if (r > wall && was <= match.config().radius + 0.6 && dy <= 8 && (s.isAir() || s.is(Blocks.CYAN_TERRACOTTA)))
            return (dy < 4 ? Blocks.STONE : Blocks.BARRIER).defaultBlockState();
        if (r <= wall && s.is(Blocks.CYAN_TERRACOTTA)) return null;
        // nothing with something in it twice: a TV, a VCR or a banner belongs to one place
        if ((repeats(dx, grow) || repeats(dz, grow)) && (s.hasBlockEntity() || s.is(Blocks.REDSTONE_BLOCK) || BuiltInRegistries.BLOCK.getKey(s.getBlock()).getNamespace().equals("vista"))) return null;
        return s;
    }

    // ---- building it ----------------------------------------------------------------------------------------------

    private int reach() { return 22 + Math.max(grow, wide); }

    /** Blocks that are already where it would stand, null = free. */
    private String inTheWay(ServerLevel level) {
        int n = reach();
        for (BlockPos p : BlockPos.betweenClosed(to.offset(-n, LOW - 14, -n), to.offset(n, HIGH, n))) if (!level.isEmptyBlock(p)) return p.toShortString();
        return null;
    }

    private final Set<ChunkPos> forced = new HashSet<>();

    /** Keeps an arena loaded: soldiers in a chunk nobody stands near would be gone in the middle of their fight. */
    private void force(ServerLevel level, BlockPos c, int n, boolean on) {
        for (int x = c.getX() - n >> 4; x <= c.getX() + n >> 4; x++) for (int z = c.getZ() - n >> 4; z <= c.getZ() + n >> 4; z++) {
            ChunkPos at = new ChunkPos(x, z);
            if (on) {
                if (level.setChunkForced(x, z, true)) forced.add(at); // only what was not kept loaded by somebody else is let go again
                level.getChunk(x, z);
            } else if (forced.remove(at) || c != from) level.setChunkForced(x, z, false);
        }
    }

    /** "/arena versus new" (built the first time) and "/arena versus old". */
    String use(boolean big) {
        ArenaConfig cfg = match.config();
        if (cfg.center == null) return "Build the arena first";
        if (building) return "The new versus arena is being built: " + percent() + "%";
        if (match.big() || match.rvb.building() || match.ex.building()) return "Not during Red vs Blue or Extraction";
        wanted = null;
        if (cfg.ringNew() == big) return "That is the arena in use already";
        if (match.phase != Match.Phase.IDLE || match.pendingFloorItems() > 0) { // the winner fetches what lies there first
            wanted = big;
            wantedAt = match.level().getServer().getTickCount();
            return "After this match (/arena versus shows how far it is)";
        }
        return go(big);
    }

    private String go(boolean big) {
        wanted = null;
        if (big && match.config().versusBuilt <= 0) return build(true);
        change(big);
        return big ? "The new versus arena is in use (/arena versus old goes back)" : "The old arena is in use again (/arena versus new goes back)";
    }

    /** Only builds it, nobody goes there yet. */
    String build(boolean go) {
        ArenaConfig cfg = match.config();
        ServerLevel level = match.level();
        if (cfg.center == null) return "Build the arena first";
        if (building) return "The new versus arena is being built: " + percent() + "%";
        if (cfg.versusBuilt > 0) return "It stands already";
        if (cfg.versusGrow < 1 || cfg.versusGrow > 12) return "versusGrow has to be from 1 to 12";
        if (match.phase == Match.Phase.INTRO || match.phase == Match.Phase.FIGHT) return "Not during a match: try again when it is over";
        if (cfg.versusCenter == null || cfg.versusCenter.length != 3) cfg.versusCenter = new int[]{cfg.center[0], cfg.center[1], cfg.center[2] - 400};
        from = match.base();
        to = new BlockPos(cfg.versusCenter[0], cfg.versusCenter[1], cfg.versusCenter[2]);
        grow = cfg.versusGrow;
        force(level, from, 22, true);
        force(level, to, reach(), true);
        String there = cfg.versusBuilt == 0 ? inTheWay(level) : null;
        if (there != null) return "Its place is not empty (" + there + "). Set versusCenter in clayarena.json to a free place";
        match.galaxyFloor.revert(level, cfg); // the old floor as it is without the glass
        match.gatesShut();
        cfg.versusBuilt = -1; // begun: if the game closes now, the next time builds it to the end
        ConfigIO.save(cfg);
        at = 0;
        building = true;
        goThere = go;
        return "Building the new versus arena, a few seconds...";
    }

    boolean building() { return building; }

    /** Another size: it is taken down and copied from the old arena again. What was changed by hand in the new one is gone then. */
    String rebuild(int grow) {
        ArenaConfig cfg = match.config();
        if (cfg.ringNew()) return "Go back to the old arena first: /arena versus old";
        if (building) return "It is being built: " + percent() + "%";
        wide = Math.max(0, cfg.versusBuilt);
        cfg.versusGrow = grow;
        if (cfg.versusBuilt > 0) cfg.versusBuilt = -1;
        return build(false);
    }

    /** To the new arena or back, only to look at it. */
    String visit(ServerPlayer p) {
        ArenaConfig cfg = match.config();
        if (p == null || cfg.versusBuilt <= 0) return "Only for a player, and once it is built";
        int[] c = near(p) ? cfg.center : cfg.versusCenter;
        p.getAbilities().flying = p.getAbilities().mayfly;
        p.onUpdateAbilities();
        p.teleportTo(match.level(), c[0] + 0.5, c[1] + 12, c[2] + 0.5, p.getYRot(), 40);
        return "There you are";
    }

    /** Somebody comes into the world at the arena that is not in use (the game was closed there): over to the other one. */
    void bring(ServerPlayer p) {
        ArenaConfig cfg = match.config();
        if (cfg.center == null || cfg.versusBuilt <= 0 || match.big() || p.level() != match.level()) return;
        int[] other = cfg.ringNew() ? cfg.center : cfg.versusCenter;
        if (p.position().distanceTo(new Vec3(other[0], other[1], other[2])) > 150) return;
        Vec3 v = match.home().add(0, 12, 0);
        p.getAbilities().flying = p.getAbilities().mayfly;
        p.onUpdateAbilities();
        p.teleportTo(match.level(), v.x, v.y, v.z, p.getYRot(), 40);
    }

    private int percent() {
        int w = 2 * reach() + 1;
        return at * 100 / (w * w);
    }

    private void step(ServerLevel level) {
        int n = reach(), w = 2 * n + 1;
        for (int end = Math.min(w * w, at + A_TICK); at < end; at++) {
            int dx = at / w - n, dz = at % w - n;
            for (int dy = LOW; dy <= HIGH; dy++) {
                BlockState s = at(level, dx, dy, dz);
                BlockPos b = to.offset(dx, dy, dz);
                if (s == null) s = Blocks.AIR.defaultBlockState();
                if (level.getBlockState(b) != s) level.setBlock(b, s, Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
                if (s.hasBlockEntity()) data(level, from.offset(old(dx, grow), dy, old(dz, grow)), b);
            }
        }
        if (at < w * w) return;
        building = false;
        wide = 0;
        cameras(level);
        ArenaConfig cfg = match.config();
        field = new Ground(to, cfg.radius + grow);
        land = new RvbLand(match, field);
        land.open();
        land.fresh();
        land.close();
        String room = ControlRoom.copy(level, from, to);
        cfg.versusBuilt = grow;
        cfg.versusTripods = false;
        ConfigIO.save(cfg);
        ClayArena.LOGGER.info("Clay Arena: the new versus arena stands at {}, {} blocks across; {}", to.toShortString(), 2 * (cfg.radius + grow) + 1, room);
        force(level, from, 22, false);
        if (goThere) change(true);
    }

    /** What a sign says, what is on a banner, which video a TV shows. */
    private void data(ServerLevel level, BlockPos a, BlockPos b) {
        BlockEntity was = level.getBlockEntity(a), now = level.getBlockEntity(b);
        if (was == null || now == null) return;
        CompoundTag t = was.saveWithFullMetadata(level.registryAccess());
        t.putInt("x", b.getX());
        t.putInt("y", b.getY());
        t.putInt("z", b.getZ());
        String id = BuiltInRegistries.BLOCK.getKey(now.getBlockState().getBlock()).toString();
        if (id.equals("vista:television")) t.remove("Items"); // the picture comes from its own VCR
        if (id.equals("curator_media:vcr")) {
            BlockPos tv = BlockPos.of(t.getLong("Tv"));
            t.putUUID("Id", UUID.randomUUID());
            t.putLong("Tv", to.offset(moved(tv.getX() - from.getX(), grow), tv.getY() - from.getY(), moved(tv.getZ() - from.getZ(), grow)).asLong());
        }
        now.loadWithComponents(t, level.registryAccess());
        now.setChanged();
        level.sendBlockUpdated(b, now.getBlockState(), now.getBlockState(), Block.UPDATE_CLIENTS);
    }

    /** The camcorders on their tripods. */
    private void cameras(ServerLevel level) {
        String stand = "exposure:camera_stand";
        for (Entity e : level.getEntities((Entity) null, box(to, reach()), e -> id(e).equals(stand))) e.discard(); // from a build that broke off
        int n = 0;
        for (Entity e : level.getEntities((Entity) null, box(from, 22), e -> id(e).equals(stand))) {
            CompoundTag t = new CompoundTag();
            if (!e.save(t)) continue;
            t.remove("UUID");
            t.getCompound("NeoForgeData").remove(Stadium.HOME); // its own place, not the old one's
            double dx = e.getX() - from.getX() - 0.5, dz = e.getZ() - from.getZ() - 0.5;
            Vec3 p = new Vec3(to.getX() + 0.5 + moved(dx), to.getY() + e.getY() - from.getY(), to.getZ() + 0.5 + moved(dz));
            ListTag pos = new ListTag();
            for (double v : new double[]{p.x, p.y, p.z}) pos.add(DoubleTag.valueOf(v));
            t.put("Pos", pos);
            Entity copy = EntityType.create(t, level).orElse(null);
            if (copy != null && level.addFreshEntity(copy)) n++;
        }
        ClayArena.LOGGER.info("Clay Arena: {} cameras on tripods copied", n);
    }

    /**
     * The four low tripods, once. The old arena has them in the corners of its pit; here the pit is round, so the corners are wall
     * with barriers on top. A tripod inside a block pushes itself out, a bit further every time the world opens. So they stand on
     * the wall in the corners, with the barrier taken away there and nowhere else (who had begun it by hand).
     */
    private void tripods(ServerLevel level) {
        ArenaConfig cfg = match.config();
        if (!match.stadium.present()) return;
        BlockPos c = match.ringPos();
        int far = 6 + cfg.versusBuilt;
        for (int i = 0; i < 4; i++) for (int x = -1; x <= 1; x++) for (int z = -1; z <= 1; z++) // first everything has to be there
            if (!level.areEntitiesLoaded(ChunkPos.asLong(c.offset((i % 2 == 0 ? -far : far) + 4 * x, 0, (i < 2 ? -far : far) + 4 * z)))) return;
        int n = 0;
        for (int i = 0; i < 4; i++) {
            BlockPos b = c.offset(i % 2 == 0 ? -far : far, 4, i < 2 ? -far : far);
            Vec3 spot = Vec3.atBottomCenterOf(b);
            Entity camera = null;
            for (Entity e : level.getEntities((Entity) null, new AABB(b).inflate(4), match.stadium::isCamera))
                if (camera == null || e.distanceToSqr(spot) < camera.distanceToSqr(spot)) camera = e;
            if (camera == null || level.getBlockState(b.below()).isAir()) continue;
            Entity it = camera;
            for (Entity e : level.getEntities(it, new AABB(b).inflate(0.5), e -> id(e).equals("exposure:camera_stand") && !match.stadium.isCamera(e))) e.discard(); // an empty tripod in its place
            for (BlockPos p : List.of(b, b.above())) if (level.getBlockState(p).is(Blocks.BARRIER)) level.setBlock(p, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
            // it keeps the way it looked, unless that is into the wall behind it
            float in = (float) Math.toDegrees(Math.atan2(spot.x - c.getX() - 0.5, c.getZ() + 0.5 - spot.z)), yaw = it.getYRot();
            Vec3 was = it.position();
            match.stadium.put(it, spot, Math.abs(net.minecraft.util.Mth.wrapDegrees(yaw - in)) > 90 ? in : yaw, it.getXRot());
            ClayArena.LOGGER.info("Clay Arena: the tripod at {} stands at {} again", was, spot);
            n++;
        }
        cfg.versusTripods = true;
        ConfigIO.save(cfg);
        ClayArena.LOGGER.info("Clay Arena: {} of the 4 low tripods put in the corners of the new versus arena", n);
    }

    private double moved(double d) { return Math.abs(d) <= KEEP + 0.5 ? d : d + Math.signum(d) * grow; }

    private static String id(Entity e) { return BuiltInRegistries.ENTITY_TYPE.getKey(e.getType()).toString(); }

    private static AABB box(BlockPos c, int n) { return new AABB(c.getX() - n, c.getY() - 8, c.getZ() - n, c.getX() + n + 1, c.getY() + 40, c.getZ() + n + 1); }

    // ---- from one to the other --------------------------------------------------------------------------------------

    private void change(boolean big) {
        ArenaConfig cfg = match.config();
        ServerLevel level = match.level();
        Vec3 before = match.home();
        BlockPos room = match.ringPos();
        boolean copy = cfg.ringNew();
        match.clearFloor(); // everybody's soldier is taken off its seat; viewers and their things stay
        close();
        cfg.versusNew = big;
        ConfigIO.save(cfg);
        BlockPos fresh = new BlockPos(cfg.versusCenter[0], cfg.versusCenter[1], cfg.versusCenter[2]);
        if (!big) force(level, fresh, 22 + cfg.versusBuilt, false);
        open();
        match.relayout();
        String said = match.rescan();
        for (ServerPlayer p : level.getServer().getPlayerList().getPlayers()) {
            if (p.level() != level || p.position().distanceTo(before) > 150) continue;
            boolean down = ControlRoom.inside(room, copy, p.position()) && ControlRoom.there(level, match.ringPos(), cfg.ringNew());
            Vec3 v = down ? ControlRoom.spot(match.ringPos(), cfg.ringNew()) : match.home().add(0, 12, 0);
            if (!down && p.getAbilities().mayfly) {
                p.getAbilities().flying = true;
                p.onUpdateAbilities();
            }
            p.teleportTo(level, v.x, v.y, v.z, p.getYRot(), down ? -8 : 40);
        }
        ClayArena.LOGGER.info("Clay Arena: the {} versus arena is in use. {}", big ? "new" : "old", said);
    }

    /** Is this player at the new arena? (its control room is a copy) */
    boolean near(ServerPlayer p) {
        ArenaConfig cfg = match.config();
        return cfg.versusBuilt > 0 && cfg.versusCenter != null && p.level() == match.level()
                && p.position().distanceTo(new Vec3(cfg.versusCenter[0], cfg.versusCenter[1], cfg.versusCenter[2])) < 150;
    }

    // ---- the field ----------------------------------------------------------------------------------------------------

    /** Its field is in use: the new arena is, and nobody plays one of the big modes elsewhere. */
    private void open() {
        if (open || !match.config().ringNew()) return;
        force(match.level(), match.ringPos(), 22 + match.config().versusBuilt, true); // (also after a restart)
        field = new Ground(match.ringPos(), match.config().ringRadius());
        land = new RvbLand(match, field);
        floor.restore(match.level());
        land.open();
        open = true;
    }

    void close() {
        if (!open) return;
        floor.restore(match.level());
        land.close();
        open = false;
    }

    /** Every tick. fighting: a match is on, the craters stay. */
    private int firstAt;

    /** Once, a little after the start: over to the new arena as if somebody had typed "/arena versus new". Tries again while something is in the way. */
    private void first(long now) {
        ArenaConfig cfg = match.config();
        if (!cfg.versusFirst || cfg.center == null || building || ++firstAt < 200 || firstAt % 100 != 0) return;
        if (cfg.ringNew()) {
            cfg.versusFirst = false;
            ConfigIO.save(cfg);
            return;
        }
        if (wanted != null) return;
        String said = use(true);
        ClayArena.LOGGER.info("Clay Arena: the new versus arena for the first time: {}", said);
        if (said.startsWith("Its place") || said.startsWith("versusGrow")) cfg.versusFirst = false; // needs a hand
    }

    void tick(long t, boolean fighting) {
        ServerLevel level = match.level();
        if (building) {
            step(level);
            return;
        }
        if (wanted != null && match.phase == Match.Phase.IDLE && !match.big() && (match.pendingFloorItems() == 0 || t - wantedAt > 2400)) go(wanted);
        first(t);
        if (building) return;
        boolean want = match.config().ringNew() && !match.big();
        if (!want) {
            close();
            return;
        }
        open();
        if (!match.config().versusTripods && t % 40 == 0) tripods(level);
        land.step();
        floor.tick(level, t, match.config().galaxyFloorSeconds);
        floor.scars.tick(level, field.middle(), fighting && !floor.scars.healing(), 8000, 60);
    }

    void biome(Viewers.Viewer v, int count) { if (open) land.next(v, count); }

    void glass(Vec3 at, int count) { if (open) land.glass(at, count); }

    /** The glass colour, -1 = none. */
    int color() { return floor.color(); }

    List<BlockPos> dig(Vec3 at, double radius, int deep, List<BlockState> states) {
        return open && match.config().versusFloorBreaks && floor.still() && !land.changing() ? floor.scars.dig(match.level(), field, at, radius, deep, states) : List.of();
    }

    /** The same place on top of the ground there, so nobody starts inside a hill. */
    Vec3 ground(Vec3 p) {
        if (!open) return p;
        int h = 0;
        for (int i = 0; i < 4; i++) h = Math.max(h, land.height((int) Math.floor(p.x + (i % 2 == 0 ? 0.3 : -0.3)) - field.c().getX(), (int) Math.floor(p.z + (i < 2 ? 0.3 : -0.3)) - field.c().getZ()));
        return new Vec3(p.x, Math.max(p.y, field.c().getY() + h), p.z);
    }

    String set(String biome) { return open ? land.set(biome) : "Only in the new versus arena"; }

    String check() { return open ? land.proof() : "Only in the new versus arena"; }

    String status() {
        ArenaConfig cfg = match.config();
        return (cfg.ringNew() ? "The new versus arena is in use" : "The old arena is in use") + ", " + (building ? "building: " + percent() + "%" : cfg.versusBuilt > 0 ? "the new one stands at " + cfg.versusCenter[0] + " " + cfg.versusCenter[1] + " " + cfg.versusCenter[2] + ", " + (2 * (cfg.radius + cfg.versusBuilt) + 1) + " blocks across" : "the new one is not built") + (wanted == null ? "" : ", changes after this match")
                + (open ? ", field " + land.now() + (land.changing() ? " (changing)" : "") : "");
    }
}
