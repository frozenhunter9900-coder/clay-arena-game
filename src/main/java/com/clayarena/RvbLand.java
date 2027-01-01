package com.clayarena;

import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.BlockParticleOption;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * The battlefield's six biomes: a TikTok Universe (or a gift that costs even more) turns the field in the middle
 * of the Red vs Blue stadium into the next one, bursting out of its sender's soldier. It stays until the next such gift,
 * over restarts too. Only blocks inside the wall change, everything is worked out from the place, and nothing in here hurts
 * anybody or slides. A biome that has to go is written to a file in the world first, as it stands (what was built or changed
 * by hand in it included), and comes back from there. Server thread only.
 */
final class RvbLand {
    enum Biome {
        PLAINS("THE PLAINS", new double[][]{}, new Object[][]{}),
        DESERT("THE DESERT", new double[][]{{-6, 9, 7.5, 2.8, 2.6}, {3, 1.5, 6, 2.4, 1.7}, {-13, -5, 3, 4.5, 1.7}},
                new Object[][]{{"palm", -11, 14}, {"palm", 13, -9}, {"ruin", -8, -5}, {"ruin", -3, 14}, {"rock", 3, -10}}),
        SNOW("THE FROZEN NORTH", new double[][]{{-8, -8, 4.6, 4.6, 2.6}, {-3, 13, 5, 3, 1.6}, {-14, 3, 3, 3, 1.4}},
                new Object[][]{{"spruce", -12, 13}, {"spruce", 7, -18}, {"spruce", -13, -7}, {"ice", 8, -2}, {"ice", -4, 9}, {"rock", 2, 16}}),
        CHERRY("THE CHERRY GROVE", new double[][]{{-9, 5, 5, 4, 2.4}, {2, -13, 5, 3.4, 1.8}},
                new Object[][]{{"cherry", -12, 12}, {"cherry", 6, -15}, {"cherry", -10, -7}, {"rock", 4, 7}, {"rock", -3, 17}}),
        BADLANDS("THE BADLANDS", new double[][]{{-7, -9, 4.4, 3.4, 3.2}, {-10, 7, 3.6, 3.6, 2.2}, {1, 5, 3, 2.6, 1.3}},
                new Object[][]{{"tower", -12, -12}, {"tower", 5, 12}, {"tower", -9, 1}, {"rock", 3, -7}, {"rock", -9, 15}}),
        WARPED("THE WARPED FOREST", new double[][]{{-10, -4, 4, 4, 2.3}, {-2, 10, 5.5, 3, 1.8}, {4, -4, 3, 3, 1.3}},
                new Object[][]{{"fungus", -11, 13}, {"fungus", 5, -17}, {"fungus", -9, -9}, {"basalt", 7, 3}, {"basalt", -4, 16}}),
        /** The mirror floor of the first arena: flat and empty. */
        ICE("THE MIRROR", new double[][]{}, new Object[][]{});

        final String title;
        /** dx, dz, how wide each way, height. And what stands on the field: kind, dx, dz. Both also turned round, so the two sides are alike. */
        final double[][] hills;
        final Object[][] things;

        Biome(String title, double[][] hills, Object[][] things) {
            this.title = title;
            this.hills = hills;
            this.things = things;
        }

        static Biome of(String s) {
            for (Biome b : values()) if (b.name().equalsIgnoreCase(s)) return b;
            return null;
        }
    }

    /** Columns of the field: dx, dz up to R; dy from LOW, TALL blocks. */
    private static final int LOW = FieldShape.LOW, TALL = FieldShape.TALL;
    private final int R, W;
    private final double WALL;
    private static final int FLAGS = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE | Block.UPDATE_SUPPRESS_DROPS;
    /** Ticks between two changes, how many gifts wait at most, and how far the blast reaches (blocks). */
    private static final int BETWEEN = 60, MOST = 5;
    private static final double BLAST = 10;

    /** by: whose gift it is, null for the command. */
    private record Change(Viewers.Viewer by, Biome to) {}

    /** For the world's save, which comes after the match is gone when the game closes. */
    private static final Map<String, RvbLand> LAST = new HashMap<>();

    private final Match match;
    private final Field field;
    private final FieldShape shape;
    private boolean open;
    private Biome now = Biome.PLAINS, was = Biome.PLAINS;
    /** The world's copy on disk may not have the last change yet: it is laid again after a crash. */
    private boolean dirty;
    private final ArrayDeque<Change> waiting = new ArrayDeque<>();
    private final ArrayDeque<Object[]> glass = new ArrayDeque<>();
    private long nextAt;

    // the change that is running: what goes where, the nearest column first
    private BlockState[][] want;
    private List<int[]> order = List.of();
    private final boolean[] done;
    private int at;
    private double front, speed;
    /** The slowest tick of this change (ms). */
    private double slowest;
    private Vec3 from = Vec3.ZERO;

    RvbLand(Match match, Field field) {
        this.match = match;
        this.field = field;
        shape = field.shape();
        R = shape.R;
        W = shape.W;
        WALL = shape.WALL;
        done = new boolean[W * W];
    }

    Biome now() { return now; }

    boolean changing() { return want != null; }

    // ---- the shape of the land -----------------------------------------------------------------------------------

    private int index(int dx, int dz) { return shape.index(dx, dz); }

    private boolean inside(int dx, int dz) { return shape.inside(dx, dz); }

    /** How many blocks the ground is above flat, right now (while the field changes: the old or the new one). */
    int height(int dx, int dz) {
        if (!inside(dx, dz)) return 0;
        return shape.height(want != null && !done[index(dx, dz)] ? was : now, dx, dz);
    }

    /** Behind whatever stands on the field, for "!hide"; null: the plains' own places. */
    List<Vec3> hides() {
        if (shape.things(now).isEmpty()) return null;
        List<Vec3> out = new ArrayList<>();
        for (Object[] t : shape.things(now)) {
            double x = (Integer) t[1], z = (Integer) t[2];
            boolean thin = Set.of("oak", "palm", "spruce", "cherry", "fungus").contains((String) t[0]);
            field.around(out, x, z, thin ? 1.2 : 2.4);
        }
        return out;
    }

    // ---- changing -----------------------------------------------------------------------------------------------

    /** The gift was sent: the next biome in the list, once for every gift (a long combo stops at MOST). It goes off at once if nothing is in its way. */
    void next(Viewers.Viewer by, int count) {
        Biome to = waiting.isEmpty() ? now : waiting.peekLast().to;
        for (int i = 0; i < count && waiting.size() < MOST; i++) waiting.add(new Change(by, to = after(to)));
        poll();
    }

    /** The next change begins, if its time has come and its sender's soldier is on the field. */
    private void poll() {
        if (!open || changing() || waiting.isEmpty() || tick() < nextAt) return;
        Change ch = waiting.peek();
        Mob star = null;
        if (ch.by != null && !ch.by.sitOut && field.here(ch.by)) { // (whoever left since: from the middle)
            star = field.star(ch.by);
            if (star == null) return; // in the break: once the next match is on
        }
        waiting.poll();
        begin(ch, star);
    }

    /** Somebody's gift is waiting to change the field. */
    boolean queued() { return !waiting.isEmpty(); }

    /** For the command: this one, now. */
    String set(String name) {
        if (!open) return "Nobody fights on this field now";
        Biome b = name == null ? after(now) : Biome.of(name);
        if (b == null) return "Biomes: " + String.join(", ", names());
        if (changing()) return "The field is changing right now";
        waiting.clear();
        if (b == now) return "The field is that already";
        nextAt = 0;
        waiting.add(new Change(null, b));
        return "The field turns into " + b.title;
    }

    static List<String> names() { return java.util.Arrays.stream(Biome.values()).map(b -> b.name().toLowerCase(Locale.ROOT)).toList(); }

    private Biome after(Biome b) {
        List<Biome> all = new ArrayList<>();
        for (String s : field.biomes()) if (Biome.of(s) != null && !all.contains(Biome.of(s))) all.add(Biome.of(s));
        if (all.size() < 2) all = List.of(Biome.PLAINS, Biome.DESERT, Biome.SNOW, Biome.CHERRY, Biome.BADLANDS, Biome.WARPED);
        return all.get((all.indexOf(b) + 1) % all.size());
    }

    private Duel.Fighter[] fighters() { return match.duel == null ? new Duel.Fighter[0] : match.duel.f; }

    private long tick() { return match.level().getServer().getTickCount(); }

    /** A Galaxy's glass goes over whatever biome is there; while the field changes it waits until that is done. */
    void glass(Vec3 from, int count) {
        if (changing()) glass.add(new Object[]{from, count});
        else field.floor().add(match.level(), field, from, count);
    }

    /** Returns true at the moment a change is complete (the places to hide are different now). */
    boolean step() {
        if (!changing()) {
            poll();
            return false;
        }
        for (Duel.Fighter x : fighters()) if (x.order == Rvb.Order.SIT) x.order = null; // their seat may go up or down
        long t0 = System.nanoTime();
        front += speed;
        ServerLevel level = match.level();
        while (at < order.size() && dist(order.get(at)) <= front) lay(level, order.get(at++));
        settle(level);
        show(level);
        slowest = Math.max(slowest, (System.nanoTime() - t0) / 1e6);
        if (at < order.size()) return false;
        end();
        ClayArena.LOGGER.info("Clay Arena: the battlefield is {} now, at most {} ms a tick", now, String.format(Locale.ROOT, "%.1f", slowest));
        while (!glass.isEmpty()) {
            Object[] g = glass.poll();
            field.floor().add(level, field, (Vec3) g[0], (Integer) g[1]);
        }
        return true;
    }

    private double dist(int[] c) { return Math.hypot(field.c().getX() + 0.5 + c[0] - from.x, field.c().getZ() + 0.5 + c[1] - from.z); }

    private void begin(Change ch, Mob star) {
        ServerLevel level = match.level();
        if (ch.to == now) return;
        match.flags.takeUp(field);
        field.floor().scars.restore(level); // every hole is closed first, or it would be kept as if it was built by hand
        if (!keep(level)) return; // no way back: then not at all
        was = now;
        now = ch.to;
        dirty = true;
        if (!save(level)) {
            now = was;
            return;
        }
        want = target(level);
        field.floor().forget(level); // the glass goes with the old field
        Vec3 d = (star == null ? field.middle() : star.position()).subtract(field.middle()).multiply(1, 0, 1);
        from = d.length() > WALL ? field.middle().add(d.normalize().scale(WALL)) : field.middle().add(d);
        columns();
        order.sort(Comparator.comparingDouble(this::dist));
        front = slowest = 0;
        speed = (dist(order.get(order.size() - 1)) + 0.1) / Math.max(20, match.config().rvbBiomeSeconds * 20 * Math.max(1, shape.LEVEL / 22));
        String who = ch.by == null ? null : ch.by.name;
        Biome to = now;
        ClayArena.later(who == null ? 0 : 50, () -> { // the gift's own title has the screen first
            if (open) match.hud.title(level.getServer(), to.title, who == null ? "The battlefield changes!" : who + " changes the battlefield!");
        });
        if (who != null) match.feed.add(who + " turns the battlefield into " + now.title + "!", Feed.GOLD);
        blast(level, star);
        ClayArena.LOGGER.info("Clay Arena: the battlefield turns from {} into {}{}", was, now, who == null ? "" : ", gift of " + who);
    }

    /** It bursts out of the sender's soldier: everybody around is thrown back, both teams, and nobody is hurt by it. */
    private void blast(ServerLevel level, Mob star) {
        double y = star == null ? field.c().getY() + height(0, 0) : star.getY();
        ParticleOptions[] of = bits(now);
        for (ServerPlayer p : level.players()) {
            level.sendParticles(p, of[0], true, from.x, y + 0.5, from.z, 160, 0.5, 0.4, 0.5, 0.45);
            level.sendParticles(p, of[1], true, from.x, y + 0.9, from.z, 110, 1.6, 0.8, 1.6, 0.2);
            level.sendParticles(p, ParticleTypes.POOF, true, from.x, y + 0.3, from.z, 30, 0.2, 0.1, 0.2, 0.25);
        }
        BlockPos at = BlockPos.containing(from.x, y, from.z);
        level.playSound(null, at, SoundEvents.WIND_CHARGE_BURST.value(), SoundSource.BLOCKS, 4f, 0.6f);
        level.playSound(null, at, FieldShape.surface(now, 0, 0).defaultBlockState().getSoundType().getBreakSound(), SoundSource.BLOCKS, 4f, 0.6f);
        level.playSound(null, at, SoundEvents.BEACON_ACTIVATE, SoundSource.BLOCKS, 4f, 0.8f);
        double strong = match.config().rvbBiomeFling;
        if (star == null || strong <= 0) return;
        int n = 0;
        for (int i = 0; i < fighters().length; i++) {
            Duel.Fighter x = fighters()[i];
            if (x.down || x.mob == star) continue;
            Vec3 away = x.mob.position().subtract(from).multiply(1, 0, 1);
            if (away.length() > BLAST) continue;
            match.duel.fling(i, away, strong * (1.2 - 0.7 * away.length() / BLAST));
            x.softWall = true; // a thump against the wall, no damage
            n++;
        }
        ClayArena.LOGGER.info("Clay Arena: {} soldiers are thrown back", n);
    }

    /** What flies through the air in this biome. */
    private static ParticleOptions[] bits(Biome b) {
        ParticleOptions ground = new BlockParticleOption(ParticleTypes.BLOCK, FieldShape.surface(b, 0, 0).defaultBlockState());
        return switch (b) {
            case PLAINS -> new ParticleOptions[]{new BlockParticleOption(ParticleTypes.BLOCK, Blocks.OAK_LEAVES.defaultBlockState()), ParticleTypes.HAPPY_VILLAGER};
            case DESERT -> new ParticleOptions[]{ground, new BlockParticleOption(ParticleTypes.FALLING_DUST, Blocks.SAND.defaultBlockState())};
            case SNOW -> new ParticleOptions[]{ParticleTypes.SNOWFLAKE, ParticleTypes.ITEM_SNOWBALL};
            case ICE -> new ParticleOptions[]{ground, ParticleTypes.SNOWFLAKE};
            case CHERRY -> new ParticleOptions[]{new BlockParticleOption(ParticleTypes.BLOCK, Blocks.CHERRY_LEAVES.defaultBlockState()), ParticleTypes.CHERRY_LEAVES};
            case BADLANDS -> new ParticleOptions[]{ground, new BlockParticleOption(ParticleTypes.FALLING_DUST, Blocks.RED_SAND.defaultBlockState())};
            case WARPED -> new ParticleOptions[]{new BlockParticleOption(ParticleTypes.BLOCK, Blocks.WARPED_WART_BLOCK.defaultBlockState()), ParticleTypes.WARPED_SPORE};
        };
    }

    private void columns() {
        order = new ArrayList<>();
        for (int dx = -R; dx <= R; dx++) for (int dz = -R; dz <= R; dz++) if (inside(dx, dz)) order.add(new int[]{dx, dz});
        java.util.Arrays.fill(done, false);
        at = 0;
    }

    private void end() {
        want = null;
        order = List.of();
        nextAt = tick() + BETWEEN;
    }

    /** One column, from below: the ground first, then what stands on it. Signs, chests and the like stay; the stars under a Galaxy's glass (end portals) don't. */
    private void lay(ServerLevel level, int[] c) {
        BlockState[] col = want[index(c[0], c[1])];
        BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos();
        for (int i = 0; i < TALL; i++) {
            p.set(field.c().getX() + c[0], field.c().getY() + LOW + i, field.c().getZ() + c[1]);
            BlockState old = level.getBlockState(p);
            if (old != col[i] && !old.is(Blocks.BARRIER) && (!old.hasBlockEntity() || old.is(Blocks.END_PORTAL))) level.setBlock(p.immutable(), col[i], FLAGS);
        }
        done[index(c[0], c[1])] = true;
    }

    /** Whoever the new ground came up around stands on top of it, or next to what grew there. */
    private void settle(ServerLevel level) {
        Vec3 m = field.middle();
        for (Entity e : level.getEntities((Entity) null, new AABB(m.x - R, m.y - 6, m.z - R, m.x + R, m.y + 16, m.z + R),
                e -> (e instanceof LivingEntity || e instanceof ItemEntity) && !e.isSpectator() && !e.isPassenger() && !e.noPhysics)) {
            if (Math.hypot(e.getX() - m.x, e.getZ() - m.z) > WALL || clear(level, e, e.position())) continue;
            Vec3 to = null;
            for (double r = 0; r <= 4 && to == null; r += 0.5) for (int k = 0; k < (r == 0 ? 1 : 12) && to == null; k++) {
                double x = e.getX() + Math.cos(k * Math.PI / 6) * r, z = e.getZ() + Math.sin(k * Math.PI / 6) * r, h = e.getBbWidth() / 2, y = -9;
                if (Math.hypot(x - m.x, z - m.z) > WALL - 1.5) continue;
                for (int i = 0; i < 4; i++) y = Math.max(y, height((int) Math.floor(x + (i % 2 == 0 ? h : -h)) - field.c().getX(), (int) Math.floor(z + (i < 2 ? h : -h)) - field.c().getZ()));
                Vec3 q = new Vec3(x, field.c().getY() + y, z);
                if (clear(level, e, q)) to = q;
            }
            if (to == null) continue;
            if (e instanceof ServerPlayer p) p.teleportTo(to.x, to.y, to.z);
            else e.setPos(to.x, to.y, to.z);
        }
    }

    private static boolean clear(ServerLevel level, Entity e, Vec3 at) {
        return !level.getBlockCollisions(e, e.getBoundingBox().move(at.subtract(e.position())).deflate(0.02)).iterator().hasNext();
    }

    /** The edge of the change: a ring of snow, petals, sand. */
    private void show(ServerLevel level) {
        ParticleOptions[] of = bits(now);
        for (int i = 0; i < 14; i++) {
            double a = level.random.nextDouble() * 2 * Math.PI, x = from.x + Math.cos(a) * front, z = from.z + Math.sin(a) * front;
            int dx = (int) Math.floor(x) - field.c().getX(), dz = (int) Math.floor(z) - field.c().getZ();
            if (!inside(dx, dz)) continue;
            double y = field.c().getY() + height(dx, dz) + 0.2;
            for (ServerPlayer p : level.players()) {
                level.sendParticles(p, of[0], true, x, y, z, 6, 0.4, 0.2, 0.4, 0.15);
                level.sendParticles(p, of[1], true, x, y + 0.6, z, 4, 0.5, 0.5, 0.5, 0.05);
            }
        }
    }

    // ---- the mode begins and ends, the world is saved -------------------------------------------------------------

    /** The mode begins (the glass is off the field already): what a crash may have left half done is put right. */
    void open() {
        open = true;
        LAST.put(field.files(), this);
        waiting.clear();
        glass.clear();
        ServerLevel level = match.level();
        now = Biome.PLAINS;
        dirty = false;
        if (Files.exists(state(level))) try {
            CompoundTag t = NbtIo.readCompressed(state(level), NbtAccounter.unlimitedHeap());
            Biome b = Biome.of(t.getString("Now"));
            if (b != null) now = b;
            dirty = t.getBoolean("Dirty");
        } catch (IOException | RuntimeException e) {
            ClayArena.LOGGER.warn("Clay Arena: could not read which biome the battlefield is, it becomes the plains: {}", e.toString());
            dirty = true;
        }
        was = now;
        if (!dirty || now == Biome.PLAINS && !Files.exists(copy(level, now))) return;
        match.flags.takeUp(field);
        want = target(level);
        columns();
        finish();
        ClayArena.LOGGER.info("Clay Arena: the battlefield is laid again as {}", now);
    }

    /** A new arena was just built: its field is laid for the first time, all at once. */
    void fresh() {
        rebuilt(match.level());
        now = was = Biome.PLAINS;
        dirty = false;
        want = shape.build(now);
        columns();
        finish();
    }

    /** The mode ends or the world closes: a change that is under way is completed at once, one still to come is dropped. */
    void close() {
        waiting.clear();
        glass.clear();
        if (changing()) finish();
        open = false;
    }

    private void finish() {
        while (at < order.size()) lay(match.level(), order.get(at++));
        settle(match.level());
        end();
    }

    /** The stadium was built anew: its field is the plains again. */
    void rebuilt(ServerLevel level) {
        try {
            Files.deleteIfExists(state(level));
            for (Biome b : Biome.values()) Files.deleteIfExists(copy(level, b));
        } catch (IOException e) {
            ClayArena.LOGGER.warn("Clay Arena: {}", e.toString());
        }
    }

    /** The world has been saved: what stands on the field is safe on disk, and nothing is laid over it any more when the mode begins. */
    static void saved(ServerLevel level) {
        for (RvbLand l : LAST.values()) {
            if (!l.dirty || l.changing() || level != l.match.level()) continue;
            l.dirty = false;
            if (!l.save(level)) l.dirty = true;
        }
    }

    private Path state(ServerLevel level) { return level.getServer().getWorldPath(LevelResource.ROOT).resolve(field.files() + "-biome.nbt"); }

    private Path copy(ServerLevel level, Biome b) { return level.getServer().getWorldPath(LevelResource.ROOT).resolve(field.files() + "-field-" + b.name().toLowerCase(Locale.ROOT) + ".nbt"); }

    private static boolean write(CompoundTag t, Path to) {
        try {
            Path tmp = to.resolveSibling(to.getFileName() + ".tmp"); // whole or not at all
            NbtIo.writeCompressed(t, tmp);
            Files.move(tmp, to, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            return true;
        } catch (IOException e) {
            ClayArena.LOGGER.warn("Clay Arena: could not write {}, the battlefield stays as it is: {}", to, e.toString());
            return false;
        }
    }

    private boolean save(ServerLevel level) {
        CompoundTag t = new CompoundTag();
        t.putString("Now", now.name());
        t.putBoolean("Dirty", dirty);
        return write(t, state(level));
    }

    /** Writes down the field as it is, with the ground that lies under a Galaxy's glass. */
    private boolean keep(ServerLevel level) {
        Map<BlockState, Integer> ids = new HashMap<>();
        ListTag palette = new ListTag();
        int[] blocks = new int[W * W * TALL];
        for (int dx = -R; dx <= R; dx++) for (int dz = -R; dz <= R; dz++) for (int i = 0; i < TALL && inside(dx, dz); i++) {
            BlockPos p = field.c().offset(dx, LOW + i, dz);
            BlockState s = field.under(p, level.getBlockState(p));
            Integer id = ids.get(s);
            if (id == null) {
                ids.put(s, id = palette.size());
                palette.add(NbtUtils.writeBlockState(s));
            }
            blocks[index(dx, dz) * TALL + i] = id;
        }
        CompoundTag t = new CompoundTag();
        t.put("Palette", palette);
        t.putIntArray("Blocks", blocks);
        return write(t, copy(level, now));
    }

    private BlockState[][] target(ServerLevel level) {
        BlockState[][] out = shape.build(now);
        if (!Files.exists(copy(level, now))) return out;
        try {
            CompoundTag t = NbtIo.readCompressed(copy(level, now), NbtAccounter.unlimitedHeap());
            var lookup = level.registryAccess().lookupOrThrow(Registries.BLOCK);
            List<BlockState> palette = new ArrayList<>();
            for (var s : t.getList("Palette", 10)) palette.add(NbtUtils.readBlockState(lookup, (CompoundTag) s));
            int[] blocks = t.getIntArray("Blocks");
            BlockState[][] kept = new BlockState[W * W][];
            for (int c = 0; c < out.length; c++) {
                if (out[c] == null) continue;
                kept[c] = new BlockState[TALL];
                for (int i = 0; i < TALL; i++) kept[c][i] = palette.get(blocks[c * TALL + i]);
            }
            return kept;
        } catch (IOException | RuntimeException e) {
            ClayArena.LOGGER.warn("Clay Arena: could not read the copy of the field, a fresh one instead: {}", e.toString());
            return out;
        }
    }

    /** For the command: does the field stand as it should, and is anybody inside a block? */
    String proof() {
        if (!open) return "Nobody fights on this field now";
        if (changing()) return "The field is changing right now";
        ServerLevel level = match.level();
        BlockState[][] all = target(level);
        int off = 0, hash = 1, stuck = 0, low = 0, n = 0;
        for (int dx = -R; dx <= R; dx++) for (int dz = -R; dz <= R; dz++) for (int i = 0; i < TALL && inside(dx, dz); i++) {
            BlockState s = level.getBlockState(field.c().offset(dx, LOW + i, dz));
            if (s != all[index(dx, dz)][i] && !s.is(Blocks.BARRIER)) off++; // (barriers in front of the stands stay)
            hash = hash * 31 + s.toString().hashCode();
        }
        for (Duel.Fighter x : fighters()) {
            if (x.down) continue;
            n++;
            Vec3 p = x.mob.position();
            if (!clear(level, x.mob, p)) stuck++;
            if (inside((int) Math.floor(p.x) - field.c().getX(), (int) Math.floor(p.z) - field.c().getZ()) && p.y < field.c().getY() + height((int) Math.floor(p.x) - field.c().getX(), (int) Math.floor(p.z) - field.c().getZ()) - 1.2) low++;
        }
        return now + ": " + off + " blocks not as planned, sum " + Integer.toHexString(hash) + ", of " + n + " fighters " + stuck + " in a block, " + low + " under the ground";
    }

    /** For the command: every biome in the stadium's size and in others. */
    static String check() {
        return "stadium\n" + Field.Stadium.SHAPE.check() + "\nversus arena\n" + Versus.shape(ClayArena.config() == null ? 12 : ClayArena.config().radius + ClayArena.config().versusGrow).check()
                + "\nradius 48, six gates\n" + new FieldShape(48.5, 46, 30, 90, 150, 210, 270, 330).check();
    }
}
