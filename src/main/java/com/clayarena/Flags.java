package com.clayarena;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.FloatTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Display;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.AbstractBannerBlock;
import net.minecraft.world.level.block.BannerBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BannerBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Flags: a banner with a name, placed by the streamer on a battlefield. A viewer who writes its name sends their
 * soldier there, walking, or running with "!run". It gets there through the fights, stays around, and fights and picks up what
 * is near until its viewer says something else. Every banner on a big field that has a name (anvil or name tag) is a flag; the
 * name floats above it. The smaller arena has three places without anything to see: the middle, the red and the blue side.
 * Server thread only.
 */
final class Flags {
    private static final String TAG = "clayarena_flag";
    /** Room for this many at one flag, each on a place of its own. */
    private static final int PLACES = 120;
    private static final String[] BIG = {"clayarena-extraction", "clayarena-rvb"};

    /** One flag. home: where it was put; pos: where it stands now (a hill or a tree may have come up at home). */
    static final class Flag {
        private final String field;
        private String name;
        private BlockPos home, pos;
        private BlockState state;
        private ItemStack banner;
        private boolean gone;
        private Entity label;
        // the ways there, and the places around it
        private Land land;
        private float[] dist;
        private final List<Vec3> places = new ArrayList<>();

        private Flag(String field, String name, BlockPos home, BlockState state, ItemStack banner) {
            this.field = field;
            this.name = name;
            this.home = pos = home.immutable();
            this.state = state;
            this.banner = banner;
        }

        String name() { return name; }

        /** Taken away: nobody is on the way there any more. */
        boolean gone() { return gone; }

        /** Its foot. */
        Vec3 at() { return Vec3.atBottomCenterOf(pos); }

        /** The place of the k-th soldier here. */
        Vec3 place(int k) { return places.isEmpty() ? at() : places.get(k % places.size()); }

        /** Where to walk next from here: a few steps along the shortest way. */
        Vec3 way(Vec3 from, Vec3 to) {
            if (land == null || dist == null) return to;
            int c = land.cell(from);
            if (c < 0 || dist[c] == Float.MAX_VALUE || dist[c] < 2.5) return to;
            for (int i = 0; i < 4; i++) {
                int best = -1;
                for (int[] d : Land.ROUND) {
                    int n = land.next(c, d);
                    if (n >= 0 && dist[n] < dist[c] && (best < 0 || dist[n] < dist[best])) best = n;
                }
                if (best < 0) break;
                c = best;
            }
            return land.middle(c);
        }
    }

    /** The ground of the field as somebody walks on it: a soldier climbs one block, never two. */
    static final class Land {
        static final int[][] ROUND = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}, {1, 1}, {1, -1}, {-1, 1}, {-1, -1}};
        private final int r, w;
        private final BlockPos c;
        /** Height of the feet; NaN: nobody can stand there. */
        private final float[] h;
        /** Can be reached from the gates. */
        private final boolean[] open;
        private final long made;

        Land(int r, BlockPos c, float[] h, double[] gates, long made) {
            this.r = r;
            this.w = 2 * r + 1;
            this.c = c;
            this.h = h;
            this.made = made;
            open = new boolean[h.length];
            java.util.ArrayDeque<Integer> todo = new java.util.ArrayDeque<>();
            for (double g : gates) for (int in = 2; in < 6; in++) {
                int i = index((int) Math.round(Math.cos(Math.toRadians(g)) * (r - in)), (int) Math.round(Math.sin(Math.toRadians(g)) * (r - in)));
                if (i < 0 || Float.isNaN(h[i]) || open[i]) continue;
                open[i] = true;
                todo.add(i);
            }
            while (!todo.isEmpty()) {
                int i = todo.poll();
                for (int[] d : ROUND) {
                    int n = next(i, d);
                    if (n < 0 || open[n]) continue;
                    open[n] = true;
                    todo.add(n);
                }
            }
        }

        private int index(int dx, int dz) { return Math.abs(dx) > r || Math.abs(dz) > r ? -1 : (dx + r) * w + dz + r; }

        int cell(Vec3 p) { return index((int) Math.floor(p.x) - c.getX(), (int) Math.floor(p.z) - c.getZ()); }

        Vec3 middle(int i) { return new Vec3(c.getX() + i / w - r + 0.5, h[i], c.getZ() + i % w - r + 0.5); }

        /** One step from here, -1 if nobody can: too high, or around a corner that is in the way. */
        int next(int i, int[] d) {
            int n = index(i / w - r + d[0], i % w - r + d[1]);
            if (n < 0 || !step(i, n)) return -1;
            if (d[0] != 0 && d[1] != 0 && (!step(i, index(i / w - r + d[0], i % w - r)) || !step(i, index(i / w - r, i % w - r + d[1])))) return -1;
            return n;
        }

        private boolean step(int a, int b) { return b >= 0 && !Float.isNaN(h[a]) && !Float.isNaN(h[b]) && h[b] - h[a] < 1.1 && h[a] - h[b] < 4; }

        /** How far every place is from this one, on foot. */
        float[] from(Vec3 at) {
            float[] out = new float[h.length];
            Arrays.fill(out, Float.MAX_VALUE);
            int start = -1;
            double least = 1e9;
            for (int i = 0; i < h.length; i++) if (open[i]) { // nobody gets up there: the nearest place they do get to
                double d = middle(i).distanceToSqr(at);
                if (d < least) {
                    least = d;
                    start = i;
                }
            }
            if (start < 0) return out;
            out[start] = 0;
            PriorityQueue<float[]> todo = new PriorityQueue<>((a, b) -> Float.compare(a[0], b[0]));
            todo.add(new float[]{0, start});
            while (!todo.isEmpty()) {
                float[] q = todo.poll();
                int i = (int) q[1];
                if (q[0] > out[i]) continue;
                for (int[] d : ROUND) { // backwards: from there to here
                    int n = index(i / w - r + d[0], i % w - r + d[1]);
                    if (n < 0 || !open[n] || next(n, new int[]{-d[0], -d[1]}) != i) continue;
                    float len = out[i] + (d[0] != 0 && d[1] != 0 ? 1.414f : 1);
                    if (len >= out[n] - 1e-4) continue;
                    out[n] = len;
                    todo.add(new float[]{len, n});
                }
            }
            return out;
        }
    }

    /** What a viewer in the stands or on the way in asked for. */
    private record Go(Flag flag, boolean run) {}

    private final Match match;
    /** Those of all fields, also while no mode is on. */
    private final List<Flag> all = new ArrayList<>();
    /** Fields that got their first flags already: from then on they are the streamer's. */
    private final Set<String> given = new HashSet<>();
    private boolean loaded;
    private Field field;
    private RvbLand biome;
    private boolean moving;
    private Land land;
    private final Map<Viewers.Viewer, Go> later = new HashMap<>();
    private final Map<Viewers.Viewer, Long> next = new HashMap<>();
    /** Named banners in the smaller arena, looked up now and then. */
    private final Map<String, Vec3> small = new HashMap<>();
    private long smallAt = Long.MIN_VALUE;
    /** The last chat was nothing but the order: it is done, not said. */
    private boolean only;

    Flags(Match match) { this.match = match; }

    private long now() { return match.level().getServer().getTickCount(); }

    private boolean big() { return field != null; }

    // ---- for the rest of the arena ------------------------------------------------------------------------------

    /** The flags of the field that is played on right now; never null, empty when there are none or no big mode is on. */
    List<Flag> here() {
        List<Flag> out = new ArrayList<>();
        if (big()) for (Flag f : all) if (f.field.equals(field.files())) out.add(f);
        return out;
    }

    boolean only() { return only; }

    // ---- the field ----------------------------------------------------------------------------------------------

    /** A big mode begins. */
    void open(Field f, RvbLand l) {
        load();
        field = f;
        biome = l;
        moving = false;
        land = null;
        later.clear();
        next.clear();
        sync();
        if (given.add(f.files())) {
            if (here().isEmpty()) first();
            save();
        }
    }

    /** It ends: the banners stay, the names over them go. */
    void close() {
        if (!big()) return;
        moving = false;
        sync();
        for (Flag f : here()) if (f.label != null) {
            f.label.discard();
            f.label = null;
        }
        field = null;
        biome = null;
        land = null;
        later.clear();
        next.clear();
    }

    void tick(long t) {
        if (!big()) return;
        if (moving && !biome.changing()) { // the new ground is there
            moving = false;
            land = null;
            sync();
        } else if (t % 20 == 7) sync();
        if (t % 20 == 9 && match.duel != null) for (Duel.Fighter x : match.duel.f) if (!x.down && x.flag != null && !x.flag.gone) ways(x.flag); // the ground may have changed under way
        if (land != null && t - land.made > 1200) land = null; // something may have been built meanwhile
    }

    /** Before the ground changes: they would be kept as part of the old field, or stand where they were in the air. */
    void takeUp(Field f) {
        load();
        ServerLevel level = match.level();
        for (Flag x : all) if (x.field.equals(f.files()) && banner(level, x.pos) != null) level.setBlock(x.pos, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE | Block.UPDATE_SUPPRESS_DROPS);
        moving = true;
    }

    private static BannerBlockEntity banner(ServerLevel level, BlockPos p) { return level.getBlockEntity(p) instanceof BannerBlockEntity b ? b : null; }

    /** Its name if it is a flag: named, and not one of the arena's own banners. */
    private static String nameOf(BannerBlockEntity b) {
        Component n = b.getCustomName();
        String s = n == null || Banners.mark(n) != null ? null : n.getString().strip();
        return s == null || words(s).length == 0 ? null : s;
    }

    /** What stands on the field: new ones, new names, and those that something else than the streamer took away come back. */
    private void sync() {
        if (moving || biome != null && biome.changing()) return;
        ServerLevel level = match.level();
        Map<BlockPos, BannerBlockEntity> there = find(level, field.c(), field.shape().WALL, 40);
        boolean changed = false;
        for (Flag f : here()) {
            BannerBlockEntity b = there.remove(f.pos);
            if (b == null && banner(level, f.pos) != null) { // another one, without a name
                f.gone = true;
                changed = true;
                continue;
            }
            if (b == null) {
                if (put(level, f)) changed = true;
                continue;
            }
            String n = nameOf(b);
            if (n.equals(f.name) && b.getBlockState() == f.state) continue;
            f.name = n;
            f.state = b.getBlockState();
            f.banner = b.getItem();
            changed = true;
        }
        for (var e : there.entrySet()) {
            Flag f = new Flag(field.files(), nameOf(e.getValue()), e.getKey(), e.getValue().getBlockState(), e.getValue().getItem());
            all.add(f);
            changed = true;
            ClayArena.LOGGER.info("Clay Arena flags: {} stands at {}", f.name, f.pos.toShortString());
        }
        for (Flag f : all) if (f.gone && f.label != null) f.label.discard();
        all.removeIf(f -> f.gone);
        labels(level);
        if (changed) save();
    }

    private static Map<BlockPos, BannerBlockEntity> find(ServerLevel level, BlockPos c, double r, int high) {
        Map<BlockPos, BannerBlockEntity> out = new HashMap<>();
        int n = (int) Math.ceil(r);
        for (int x = (c.getX() - n) >> 4; x <= (c.getX() + n) >> 4; x++) for (int z = (c.getZ() - n) >> 4; z <= (c.getZ() + n) >> 4; z++)
            for (var be : level.getChunk(x, z).getBlockEntities().values()) {
                BlockPos p = be.getBlockPos();
                if (be instanceof BannerBlockEntity b && Math.hypot(p.getX() - c.getX(), p.getZ() - c.getZ()) <= r && p.getY() > c.getY() - 8 && p.getY() < c.getY() + high && nameOf(b) != null) out.put(p.immutable(), b);
            }
        return out;
    }

    /** Back in the ground: where it was put if that is possible now, or as close to it as there is room. */
    private boolean put(ServerLevel level, Flag f) {
        BlockPos p = f.state.canSurvive(level, f.home) && free(level, f.home) ? f.home : null;
        BlockState s = f.state;
        int hx = f.home.getX() - field.c().getX(), hz = f.home.getZ() - field.c().getZ();
        for (int pass = 0; pass < 2 && p == null; pass++) for (int r = 0; r <= 8 && p == null; r++)
            for (int dx = -r; dx <= r && p == null; dx++) for (int dz = -r; dz <= r && p == null; dz++) {
                if (Math.max(Math.abs(dx), Math.abs(dz)) != r || Math.hypot(hx + dx, hz + dz) > field.shape().WALL - 2) continue;
                int plan = field.c().getY() + field.top(hx + dx, hz + dz);
                for (int up : new int[]{0, 1, -1, 2, -2, -3, -4}) {
                    BlockPos q = new BlockPos(f.home.getX() + dx, plan + up, f.home.getZ() + dz);
                    if (!level.getBlockState(q.below()).isFaceSturdy(level, q.below(), Direction.UP) || !free(level, q)) continue;
                    if (pass == 0 && covered(level, q)) break; // under a tree nobody sees it
                    p = q;
                    break;
                }
            }
        if (p == null) return false;
        if (p != f.home && !(s.getBlock() instanceof BannerBlock)) s = BannerBlock.byColor(((AbstractBannerBlock) s.getBlock()).getColor()).defaultBlockState();
        level.setBlock(p, s, Block.UPDATE_ALL);
        BannerBlockEntity b = banner(level, p);
        if (b == null) return false;
        b.applyComponentsFromItemStack(f.banner);
        b.setChanged();
        level.sendBlockUpdated(p, s, s, Block.UPDATE_CLIENTS);
        if (!p.equals(f.pos)) f.dist = null;
        f.pos = p.immutable();
        ClayArena.LOGGER.info("Clay Arena flags: {} is back up at {}", f.name, p.toShortString());
        return true;
    }

    private static boolean free(ServerLevel level, BlockPos p) {
        for (int i = 0; i < 2; i++) {
            BlockState s = level.getBlockState(p.above(i));
            if (!s.canBeReplaced() || !s.getFluidState().isEmpty()) return false;
        }
        return true;
    }

    private static boolean covered(ServerLevel level, BlockPos p) {
        for (int i = 2; i < 12; i++) if (!level.getBlockState(p.above(i)).isAir()) return true;
        return false;
    }

    /** The names over them, big enough for the stream. */
    private void labels(ServerLevel level) {
        Set<Entity> ours = new HashSet<>();
        for (Flag f : here()) {
            Vec3 p = f.at().add(0, 2.9, 0);
            if (f.label != null && (f.label.isRemoved() || !f.name.equals(f.label.getCustomName() == null ? "" : f.label.getCustomName().getString()))) {
                f.label.discard();
                f.label = null;
            }
            if (f.label == null) f.label = label(level, f.name, p);
            else if (f.label.position().distanceToSqr(p) > 0.01) f.label.setPos(p.x, p.y, p.z);
            if (f.label != null) ours.add(f.label);
        }
        double r = field.shape().WALL + 4;
        for (Entity e : level.getEntitiesOfClass(Display.TextDisplay.class, AABB.ofSize(field.middle(), 2 * r, 90, 2 * r), e -> e.getTags().contains(TAG))) if (!ours.contains(e)) e.discard();
    }

    private Entity label(ServerLevel level, String name, Vec3 p) {
        Entity e = EntityType.TEXT_DISPLAY.create(level);
        if (e == null) return null;
        CompoundTag t = new CompoundTag(), size = new CompoundTag();
        t.putString("text", Component.Serializer.toJson(Component.literal(name).withStyle(net.minecraft.ChatFormatting.WHITE, net.minecraft.ChatFormatting.BOLD), level.registryAccess()));
        t.putString("billboard", "center");
        t.putString("alignment", "center");
        t.putFloat("view_range", 4);
        float big = (float) (match.config().flagNameSize * (field.shape().WALL > 30 ? 1.5 : 1));
        for (String k : new String[]{"left_rotation", "right_rotation", "translation", "scale"}) {
            ListTag l = new ListTag();
            for (int i = 0; i < (k.endsWith("rotation") ? 4 : 3); i++) l.add(FloatTag.valueOf(k.equals("scale") ? big : k.endsWith("rotation") && i == 3 ? 1 : 0));
            size.put(k, l);
        }
        t.put("transformation", size);
        e.load(t);
        e.moveTo(p.x, p.y, p.z, 0, 0);
        e.setCustomName(Component.literal(name)); // (not shown: how sync sees that it is still right)
        e.addTag(TAG);
        return level.addFreshEntity(e) ? e : null;
    }

    // ---- the first ones, and the commands -------------------------------------------------------------------------

    private void first() {
        Object[][] of = field.files().equals(BIG[0])
                ? new Object[][]{{"TOTEM", 0, 0, DyeColor.PURPLE}, {"LANTERN", 29, 0, DyeColor.YELLOW}, {"PUMPKIN", -29, 0, DyeColor.ORANGE}, {"QUARRY", 15, 21, DyeColor.LIGHT_GRAY}, {"ANVIL", -16, 27, DyeColor.BLACK}}
                : new Object[][]{{"TEMPLE", 0, 0, DyeColor.YELLOW}, {"LAVA", -12, -3, DyeColor.RED}, {"ICEBERG", 12, 3, DyeColor.LIGHT_BLUE}};
        for (Object[] q : of) {
            if (here().stream().anyMatch(f -> f.name.equalsIgnoreCase((String) q[0]))) continue;
            BlockState s = BannerBlock.byColor((DyeColor) q[3]).defaultBlockState();
            ItemStack banner = named(new ItemStack(s.getBlock()), (String) q[0]);
            int dx = (Integer) q[1], dz = (Integer) q[2];
            all.add(new Flag(field.files(), (String) q[0], field.c().offset(dx, field.top(dx, dz), dz), s, banner));
        }
        sync();
    }

    private static ItemStack named(ItemStack s, String name) {
        s.set(DataComponents.CUSTOM_NAME, Component.literal(name).withStyle(st -> st.withItalic(false)));
        return s;
    }

    /** "/arena flag give": a banner with this name (the one in the hand, or a white one), to be put down on a field. */
    String give(ServerPlayer p, String name) {
        if (words(name).length == 0) return "That name has no letters in it";
        ItemStack held = p.getMainHandItem();
        ItemStack s = named(held.getItem() instanceof net.minecraft.world.item.BannerItem ? held.copyWithCount(1) : new ItemStack(Items.WHITE_BANNER), name);
        if (!p.getInventory().add(s)) p.drop(s, false);
        return "Place it on the battlefield: \"" + name + "\" in chat sends soldiers there";
    }

    /** The first ones again, whichever of them are missing. */
    String again() {
        if (!big()) return "Start Red vs Blue or Extraction first";
        int n = here().size();
        first();
        save();
        return here().size() - n + " flags added";
    }

    String remove(String name) {
        load();
        int n = 0;
        for (Flag f : all) if (f.name.equalsIgnoreCase(name.strip()) && (!big() || f.field.equals(field.files()))) {
            if (banner(match.level(), f.pos) != null) match.level().setBlock(f.pos, Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
            drop(f);
            n++;
        }
        if (n == 0) return "No flag is called " + name;
        all.removeIf(f -> f.gone);
        save();
        return name + " is gone";
    }

    String list() {
        load();
        if (all.isEmpty()) return "No flags yet: the first ones come up when Red vs Blue or Extraction starts";
        StringBuilder b = new StringBuilder();
        for (Flag f : all) b.append(b.isEmpty() ? "" : "\n").append(f.field.equals(BIG[0]) ? "Extraction: " : "Red vs Blue: ").append(f.name).append(" at ").append(f.pos.toShortString());
        return b.toString();
    }

    /** Who is at each flag, and who is still on the way (how far, in blocks). */
    String who() {
        StringBuilder b = new StringBuilder();
        for (Flag f : here()) {
            int there = 0, going = 0;
            double far = 0;
            if (match.duel != null) for (Duel.Fighter x : match.duel.f) if (!x.down && x.flag == f) {
                if (x.atFlag) there++;
                else {
                    going++;
                    far = Math.max(far, x.mob.position().subtract(f.at()).horizontalDistance());
                }
            }
            b.append(b.isEmpty() ? "" : "; ").append(f.name).append(": ").append(there).append(" there, ").append(going).append(" on the way").append(going == 0 ? "" : ", farthest " + Math.round(far));
        }
        return b.isEmpty() ? "No flags here" : b.toString();
    }

    private static void drop(Flag f) {
        f.gone = true;
        if (f.label != null) f.label.discard();
        f.label = null;
    }

    /** A player breaks a block: a flag, or what one stands on. */
    void broken(ServerLevel level, BlockPos p, ServerPlayer by) {
        if (level != match.level()) return;
        load();
        for (Flag f : all) {
            if (!f.pos.equals(p) && !(f.pos.below().equals(p) && f.state.getBlock() instanceof BannerBlock)) continue;
            if (banner(level, f.pos) == null) continue;
            drop(f);
            if (by.isCreative() && f.pos.equals(p)) by.getInventory().add(f.banner.copy()); // to put it down somewhere else
            ClayArena.LOGGER.info("Clay Arena flags: {} was taken away", f.name);
        }
        if (all.removeIf(f -> f.gone)) save();
    }

    /** A name tag on a banner that stands already. True: it was that. */
    boolean tagged(ServerLevel level, BlockPos p, ItemStack tag, ServerPlayer by) {
        Component n = tag.is(Items.NAME_TAG) ? tag.get(DataComponents.CUSTOM_NAME) : null;
        BannerBlockEntity b = n == null ? null : banner(level, p);
        if (b == null || Banners.mark(b.getCustomName()) != null) return false;
        ItemStack s = b.getItem();
        s.set(DataComponents.CUSTOM_NAME, n);
        b.applyComponentsFromItemStack(s);
        b.setChanged();
        level.sendBlockUpdated(p, b.getBlockState(), b.getBlockState(), Block.UPDATE_CLIENTS);
        if (!by.isCreative()) tag.shrink(1);
        if (big()) sync();
        return true;
    }

    // ---- kept in the world folder ---------------------------------------------------------------------------------

    private Path file() { return match.level().getServer().getWorldPath(LevelResource.ROOT).resolve("clayarena-flags.nbt"); }

    private void load() {
        if (loaded) return;
        loaded = true;
        if (!Files.exists(file())) return;
        try {
            CompoundTag t = NbtIo.readCompressed(file(), NbtAccounter.unlimitedHeap());
            var lookup = match.level().registryAccess();
            for (var g : t.getList("Given", 8)) given.add(g.getAsString());
            for (var e : t.getList("Flags", 10)) {
                CompoundTag c = (CompoundTag) e;
                BlockState s = NbtUtils.readBlockState(lookup.lookupOrThrow(Registries.BLOCK), c.getCompound("State"));
                ItemStack b = ItemStack.parse(lookup, c.getCompound("Banner")).orElse(ItemStack.EMPTY);
                if (!(s.getBlock() instanceof AbstractBannerBlock) || b.isEmpty()) continue;
                Flag f = new Flag(c.getString("Field"), c.getString("Name"), BlockPos.of(c.getLong("Home")), s, b);
                f.pos = BlockPos.of(c.getLong("Pos"));
                all.add(f);
            }
        } catch (IOException | RuntimeException e) { // those that stand are found again anyway
            ClayArena.LOGGER.warn("Clay Arena flags: could not read {}: {}", file(), e.toString());
        }
    }

    private void save() {
        CompoundTag t = new CompoundTag();
        ListTag g = new ListTag(), l = new ListTag();
        for (String s : given) g.add(net.minecraft.nbt.StringTag.valueOf(s));
        for (Flag f : all) {
            CompoundTag c = new CompoundTag();
            c.putString("Field", f.field);
            c.putString("Name", f.name);
            c.putLong("Home", f.home.asLong());
            c.putLong("Pos", f.pos.asLong());
            c.put("State", NbtUtils.writeBlockState(f.state));
            c.put("Banner", f.banner.save(match.level().registryAccess()));
            l.add(c);
        }
        t.put("Given", g);
        t.put("Flags", l);
        try {
            Path tmp = file().resolveSibling("clayarena-flags.nbt.tmp"); // whole or not at all
            NbtIo.writeCompressed(t, tmp);
            Files.move(tmp, file(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            ClayArena.LOGGER.warn("Clay Arena flags: could not write {}: {}", file(), e.toString());
        }
    }

    // ---- what the chat means --------------------------------------------------------------------------------------

    private static final Pattern RUN = Pattern.compile("(?<![^\\s])[!.]?\\s?(run|runs|runn|rrun|rnu|urn|ruun|running|sprint)(?![\\p{L}\\p{N}])");
    private static final Pattern WALK = Pattern.compile("(?<![^\\s])[!.]\\s?(walk|walks|wlak|go|goto|move|come)(?![\\p{L}\\p{N}])");
    private static final Set<String> SMALL = Set.of("run", "runs", "runn", "rrun", "rnu", "urn", "ruun", "running", "sprint", "walk", "walks", "wlak", "go", "goto", "move", "come", "to", "the", "at");
    private static final Pattern SIDE = Pattern.compile("(?:^| )(?:(?:to )?(?:the )?)(red|blue|center|centre|middle|mid)(?: side)?(?= |$)");
    private static final Pattern PHRASE = Pattern.compile("(?:^| )(red|blue) side(?= |$)");

    /** Small letters without accents; whatever is no letter or number separates two words. */
    static String[] words(String s) {
        if (s == null) return new String[0];
        String n = Normalizer.normalize(s, Normalizer.Form.NFD).replaceAll("\\p{M}+", "").toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N}]+", " ").strip();
        return n.isEmpty() ? new String[0] : n.split(" ");
    }

    /** The same word, or a slip of the finger in a long one. */
    static boolean same(String said, String name) {
        if (said.equals(name)) return true;
        int most = name.length() >= 9 ? 2 : name.length() >= 5 ? 1 : 0;
        if (most == 0 || Math.abs(said.length() - name.length()) > most || said.charAt(0) != name.charAt(0)) return false;
        int[][] d = new int[said.length() + 1][name.length() + 1];
        for (int i = 0; i <= said.length(); i++) for (int j = 0; j <= name.length(); j++) {
            if (i == 0 || j == 0) { d[i][j] = i + j; continue; }
            boolean eq = said.charAt(i - 1) == name.charAt(j - 1);
            d[i][j] = Math.min(Math.min(d[i - 1][j], d[i][j - 1]) + 1, d[i - 1][j - 1] + (eq ? 0 : 1));
            if (i > 1 && j > 1 && said.charAt(i - 1) == name.charAt(j - 2) && said.charAt(i - 2) == name.charAt(j - 1)) d[i][j] = Math.min(d[i][j], d[i - 2][j - 2] + 1);
        }
        return d[said.length()][name.length()] <= most;
    }

    /** Where in the chat this name is: first word and how many; null: nowhere. */
    static int[] find(String[] said, String[] name) {
        for (int pass = 0; pass < 2; pass++) for (int i = 0; i + name.length <= said.length; i++) {
            boolean ok = true;
            for (int k = 0; k < name.length && ok; k++) ok = pass == 0 ? said[i + k].equals(name[k]) : same(said[i + k], name[k]);
            if (ok) return new int[]{i, name.length, pass};
        }
        String one = String.join("", name);
        for (int i = 0; i < said.length; i++) { // "ice berg", "deadtree"
            if (name.length > 1 && said[i].equals(one)) return new int[]{i, 1, 0};
            if (i + 1 < said.length && one.length() >= 5 && (said[i] + said[i + 1]).equals(one)) return new int[]{i, 2, 0};
        }
        return null;
    }

    /** The one that is meant: a name as written before one with a slip in it, then the longest. Several: all with that name. */
    static List<String> meant(String[] said, Collection<String> names, int[][] where) {
        List<String> best = new ArrayList<>();
        int score = -1;
        for (String n : names) {
            int[] w = find(said, words(n));
            if (w == null) continue;
            int s = (w[2] == 0 ? 1000 : 0) + String.join("", words(n)).length();
            if (s < score) continue;
            if (s > score) best.clear();
            else if (!Arrays.equals(words(best.get(0)), words(n))) continue;
            score = s;
            best.add(n);
            where[0] = w;
        }
        return best;
    }

    /** True if this chat sent v's soldier to a flag (or will, once it is on the field), and nothing else is left to do with it. */
    boolean chat(Viewers.Viewer v, String text) {
        only = false;
        if (text == null || !match.config().flags || Extraction.leaving(text) || Rvb.switching(text)) return false;
        Rvb.Order o = Rvb.order(text);
        boolean more = o != null && o.show() || match.isJump(text) || MoveCall.parse(text, match.config()) != null;
        if (!more && (o != null && o != Rvb.Order.RUN && o != Rvb.Order.COME || match.isGrab(text) || Match.bang(text, match.config().holdWords) || Match.bang(text, match.config().holdEndWords))) return false;
        String plain = text.toLowerCase(Locale.ROOT).replaceAll("@\\S+", " ");
        String[] said = words(plain);
        if (said.length == 0) return false;
        boolean run = RUN.matcher(plain).find(), told = run || WALK.matcher(plain).find();
        if (!big()) return ring(v, said, run, told) && !more;
        List<Flag> here = here();
        int[][] where = new int[1][];
        List<String> names = meant(said, here.stream().map(f -> f.name).toList(), where);
        if (names.isEmpty()) return false;
        int left = 0;
        for (int i = 0; i < said.length; i++) if ((i < where[0][0] || i >= where[0][0] + where[0][1]) && !SMALL.contains(said[i])) left++;
        only = left == 0;
        int i = match.fighting(v);
        Duel.Fighter x = i < 0 ? null : match.duel.f[i];
        Vec3 from = x == null ? field.middle() : x.mob.position();
        Flag to = null;
        for (Flag f : here) if (names.contains(f.name) && (to == null || f.at().distanceToSqr(from) < to.at().distanceToSqr(from))) to = f;
        if (x != null && match.ex.on() && match.ex.getsOut(v)) { // on the way out with everything: a passing mention doesn't turn it round
            if (!told && !only) return only = false;
            match.ex.staysIn(v);
        }
        long t = now();
        if (t < next.getOrDefault(v, 0L)) return !more;
        next.put(v, t + 10);
        match.standOrders++;
        if (x == null) {
            later.put(v, new Go(to, run));
            if (match.ex.on() && match.ex.idle(v)) match.feed.quiet(v.name + ": !join, then your soldier goes to " + to.name, Feed.NEUTRAL);
        } else send(x, to, run);
        match.moveBubble(v, run ? "\uD83C\uDFC3" : "\uD83D\uDEB6", true); // it went through, as with the other commands
        return !more;
    }

    /** "!run" while on the way to a flag: faster. */
    boolean hurry(Duel.Fighter x) {
        if (x.flag == null || x.atFlag || x.flagRun) return false;
        return x.flagRun = true;
    }

    /** v's soldier is on the field now. */
    void arrives(Viewers.Viewer v, Duel.Fighter x) {
        Go g = later.remove(v);
        if (g != null && x != null && !g.flag.gone && big()) send(x, g.flag, g.run);
    }

    private void send(Duel.Fighter x, Flag f, boolean run) {
        ways(f);
        boolean fresh = x.flag != f;
        if (fresh) {
            Set<Integer> taken = new HashSet<>();
            for (Duel.Fighter o : match.duel.f) if (o != x && !o.down && !o.released && o.flag == f) taken.add(o.flagPlace);
            int k = 0;
            while (taken.contains(k)) k++;
            x.flagPlace = k;
        }
        x.flagRun = run;
        if (!fresh && x.order == Rvb.Order.FLAG) return;
        x.flag = f;
        if (fresh) x.atFlag = false;
        x.order = null; // the fight takes it up from here (Duel.tick)
        x.holdUntil = 0;
        x.lootTarget = null;
        x.orderPause = 0;
        if (!fresh) return;
        match.feed.quiet(x.viewer.name + (run ? " runs to " : " walks to ") + f.name, Feed.NEUTRAL);
        ClayArena.LOGGER.info("Clay Arena flags: {} {} to {}", x.viewer.name, run ? "runs" : "walks", f.name);
    }

    /** The ways to this flag over the field as it is now. */
    private void ways(Flag f) {
        if (biome.changing()) return; // the old ones, until the new ground is there
        if (land == null) land = look();
        if (f.land == land && f.dist != null) return;
        f.land = land;
        f.dist = land.from(f.at());
        f.places.clear();
        for (int k = 0; k < 900 && f.places.size() < PLACES; k++) {
            double r = 0.8 + 0.6 * Math.sqrt(k), a = k * 2.3999632;
            Vec3 p = f.at().add(Math.cos(a) * r, 0, Math.sin(a) * r);
            int c = land.cell(p);
            if (c >= 0 && f.dist[c] < r * 1.6 + 3 && p.subtract(field.middle()).horizontalDistance() < field.shape().LEVEL + 1) f.places.add(new Vec3(p.x, land.h[c], p.z));
        }
    }

    private Land look() {
        ServerLevel level = match.level();
        FieldShape s = field.shape();
        BlockPos c = field.c();
        float[] h = new float[s.W * s.W];
        Arrays.fill(h, Float.NaN);
        BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos();
        for (int dx = -s.R; dx <= s.R; dx++) for (int dz = -s.R; dz <= s.R; dz++) {
            if (Math.hypot(dx, dz) > s.WALL - 1) continue;
            int plan = c.getY() + field.top(dx, dz) - 1;
            for (int up : new int[]{0, 1, -1, 2, -2, 3, -3, -4, -5}) {
                p.set(c.getX() + dx, plan + up, c.getZ() + dz);
                var on = level.getBlockState(p).getCollisionShape(level, p);
                if (on.isEmpty() || on.max(Direction.Axis.Y) > 1) continue;
                double top = on.max(Direction.Axis.Y);
                p.setY(plan + up + 1);
                if (!level.getBlockState(p).getCollisionShape(level, p).isEmpty()) continue;
                h[s.index(dx, dz)] = (float) (plan + up + top);
                break;
            }
        }
        return new Land(s.R, c, h, s.gates, now());
    }

    // ---- the smaller arena: the middle and the two sides, nothing to see there --------------------------------------

    /** 0: the middle, 1: the red side, 2: the blue side, -1: none of them. Such common words only count with a command, or as "red side". */
    static int side(String[] said, boolean told) {
        String s = String.join(" ", said);
        var m = (told ? SIDE : PHRASE).matcher(s);
        if (!m.find()) return -1;
        return m.group(1).equals("red") ? 1 : m.group(1).equals("blue") ? 2 : 0;
    }

    private boolean ring(Viewers.Viewer v, String[] said, boolean run, boolean told) {
        if (match.fighting(v) < 0 || !match.canStrike()) return false;
        long t = now();
        if (t - smallAt > 60 || smallAt > t) {
            smallAt = t;
            small.clear();
            find(match.level(), BlockPos.containing(match.center()), match.radius(), 20).forEach((p, b) -> small.put(nameOf(b), Vec3.atBottomCenterOf(p)));
        }
        List<String> names = meant(said, small.keySet(), new int[1][]);
        int side = side(said, told);
        Vec3 to = names.isEmpty() ? null : small.get(names.get(0));
        if (to == null && side >= 0) {
            to = match.center();
            Vec3 gate = side == 0 ? null : match.gate(side - 1);
            if (gate != null) to = to.add(gate.subtract(to).multiply(1, 0, 1).normalize().scale(match.radius() * 0.6));
        }
        if (to == null) return false;
        if (match.ring.go(v, match.duel, to, run)) match.moveBubble(v, run ? "\uD83C\uDFC3" : "\uD83D\uDEB6", true);
        return true;
    }
}
