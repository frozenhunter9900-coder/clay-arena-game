package com.clayarena;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.BannerBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.WallBannerBlock;
import net.minecraft.world.level.block.entity.BannerBlockEntity;
import net.minecraft.world.level.block.entity.BannerPattern;
import net.minecraft.world.level.block.entity.BannerPatternLayers;
import net.minecraft.world.level.block.entity.BannerPatterns;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * The arena's MVP and OG banners: plain vanilla banner blocks, hung once on the wall above the stands.
 * From then on they are the streamer's to break, carry and place anywhere; one that was taken down is not put back. Which
 * banner it is travels with it in its custom name (a marker in the name's style), so an MVP banner keeps showing the
 * record wherever it stands. The client writes the name on the cloth ({@code client/BannerNames}).
 */
public final class Banners {
    /** Tag of the display-entity banners of 0.13.35 (removed on load). */
    static final String TAG = "clayarena_banner";
    /** What a banner's name carries as its style's insertion: this, then mvp:CATEGORY or og:name. */
    public static final String MARK = "clayarena:";
    /** The banners hang from this height above the fighting floor, and reach one block further down. */
    private static final int WALL = 10;
    private static final int RANGE = 48;

    private record Want(String mark, double deg) {}

    private record Place(BlockPos pos, Direction facing, double deg) {}

    private final Match match;
    private final Mvp mvp;

    Banners(Match match, Mvp mvp) {
        this.match = match;
        this.mvp = mvp;
    }

    // =====================================================================================================
    // what a banner is

    /** The marker of an arena banner's name, without the prefix; null for any other name. */
    public static String mark(Component name) {
        String s = name == null ? null : name.getStyle().getInsertion();
        return s != null && s.startsWith(MARK) ? s.substring(MARK.length()) : null;
    }

    /** The stream's number and what was won, of a "win:2:KILLS" or "fun:2:HIT" marker; null for any other (or nobody yet). */
    private Mvp.Winner winner(String mark) {
        String[] p = mark.split(":");
        if (p.length != 3 || !p[0].equals("win") && !p[0].equals("fun")) return null;
        try {
            return mvp.winner(Integer.parseInt(p[1]), Mvp.Win.valueOf(p[2]));
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private Mvp.Cat cat(String mark) {
        if (!mark.startsWith("mvp:")) return null;
        try {
            return Mvp.Cat.valueOf(mark.substring(4));
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    /** "MOST WINS: King (45 wins)". The parts stay apart (siblings), so the client can write them on lines of their own. */
    private Component name(String mark) {
        String title = "OG", who = mark.substring(mark.indexOf(':') + 1), value = null;
        Mvp.Cat c = cat(mark);
        if (c != null) {
            Mvp.Record r = mvp.data.records.get(c);
            title = c.title;
            who = r == null ? "UP FOR GRABS" : r.name;
            value = r == null ? null : Mvp.value(c, r.value);
        }
        Mvp.Winner w = winner(mark);
        if (w == null && mark.startsWith("fun:")) {
            title = Mvp.Win.valueOf(mark.substring(mark.lastIndexOf(':') + 1)).title;
            who = "UP FOR GRABS";
        }
        if (w != null) {
            title = w.kind.title;
            who = w.name;
            value = String.format(java.util.Locale.ROOT, "%,d %s", w.value, w.value == 1 && w.kind.unit.endsWith("s") ? w.kind.unit.substring(0, w.kind.unit.length() - 1) : w.kind.unit);
        }
        if (c != null && value != null && Bans.hidden(mvp.data.records.get(c).id) || w != null && Bans.hidden(w.id) || mark.startsWith("og:") && Bans.hiddenName(who)) { // banned with a hammer: the record itself stays, an unban shows it again
            who = "---";
            value = null;
        }
        MutableComponent n = Component.literal(title).append(": ").append(Component.literal(who));
        if (value != null) n.append(" (").append(Component.literal(value)).append(")");
        return n.withStyle(s -> s.withInsertion(MARK + mark).withItalic(false));
    }

    ItemStack item(ServerLevel level, String mark) {
        Mvp.Cat c = cat(mark);
        DyeColor[] colors = {DyeColor.PINK, DyeColor.RED, DyeColor.ORANGE, DyeColor.BLUE, DyeColor.PURPLE, DyeColor.GREEN, DyeColor.CYAN, DyeColor.GRAY};
        boolean win = mark.startsWith("win:") || mark.startsWith("fun:");
        DyeColor cloth = win ? new DyeColor[]{DyeColor.PINK, DyeColor.RED, DyeColor.GREEN, DyeColor.BROWN, DyeColor.ORANGE, DyeColor.RED, DyeColor.LIGHT_BLUE,
                DyeColor.GRAY, DyeColor.PURPLE, DyeColor.LIME}[Mvp.Win.valueOf(mark.substring(mark.lastIndexOf(':') + 1)).ordinal()] : c == null ? DyeColor.BLACK : colors[c.ordinal() % colors.length];
        ItemStack st = new ItemStack(BannerBlock.byColor(cloth));
        ResourceKey<BannerPattern> shape = BannerPatterns.BORDER;
        BannerPatternLayers.Builder b = new BannerPatternLayers.Builder();
        level.registryAccess().registryOrThrow(Registries.BANNER_PATTERN).getHolder(shape).ifPresent(h -> b.add(h, c == null && !win ? DyeColor.WHITE : DyeColor.YELLOW));
        st.set(DataComponents.BANNER_PATTERNS, b.build());
        st.set(DataComponents.CUSTOM_NAME, name(mark));
        return st;
    }

    // =====================================================================================================

    private boolean loaded(ServerLevel level) {
        BlockPos c = BlockPos.containing(match.home());
        for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) if (!level.isPositionEntityTicking(c.offset(dx * 17, 0, dz * 17))) return false;
        return true;
    }

    /** Every arena banner standing around the arena, by marker. */
    private Map<String, List<BannerBlockEntity>> standing(ServerLevel level) { return standing(level, match.home()); }

    /** The ones up around this place. */
    java.util.Set<String> up(Vec3 at) { return standing(match.level(), at).keySet(); }

    /** One of each banner in the arena, to hang in the Red vs Blue stadium too. The ones here stay where they are. */
    Map<String, ItemStack> copies() {
        Map<String, ItemStack> out = new java.util.LinkedHashMap<>();
        ServerLevel level = match.level();
        BlockPos c = BlockPos.containing(match.home());
        for (int x = (c.getX() - RANGE) >> 4; x <= (c.getX() + RANGE) >> 4; x++) for (int z = (c.getZ() - RANGE) >> 4; z <= (c.getZ() + RANGE) >> 4; z++) level.getChunk(x, z);
        standing(level).forEach((m, l) -> out.put(m, l.get(0).getItem()));
        return out;
    }

    private static Map<String, List<BannerBlockEntity>> standing(ServerLevel level, Vec3 at) {
        Map<String, List<BannerBlockEntity>> out = new HashMap<>();
        BlockPos c = BlockPos.containing(at);
        for (int cx = (c.getX() - RANGE) >> 4; cx <= (c.getX() + RANGE) >> 4; cx++) {
            for (int cz = (c.getZ() - RANGE) >> 4; cz <= (c.getZ() + RANGE) >> 4; cz++) {
                LevelChunk ch = level.getChunkSource().getChunkNow(cx, cz);
                if (ch == null) continue;
                for (BlockEntity be : ch.getBlockEntities().values()) {
                    if (!(be instanceof BannerBlockEntity b)) continue;
                    String m = mark(b.getCustomName());
                    if (m != null) out.computeIfAbsent(m, k -> new ArrayList<>()).add(b);
                }
            }
        }
        return out;
    }

    void tick(long now) {
        if (now % 40 != 7 || match.home() == null) return;
        ServerLevel level = match.level();
        if (!mvp.data.hung) {
            if (loaded(level)) ClayArena.LOGGER.info("Clay Arena: {}", hang());
            return;
        }
        // not while a screen is still loading the arena: a banner taken down just then stays on it as a ghost
        if (loaded(level) && level.players().stream().anyMatch(p -> p.tickCount > 200)) {
            if (!mvp.data.cleared) clear(level);
            for (Mvp.Winner w : List.copyOf(mvp.data.winners)) {
                if (!w.kind.latest() && !w.hung) w.hung = hang(level, "win:" + w.stream + ":" + w.kind, w);
                else if (w.kind.latest() && w.stream == mvp.data.streams && !mvp.data.fun.contains(w.kind) && hang(level, latest(w.kind), w)) mvp.data.fun.add(w.kind);
                else continue;
                mvp.changed();
                mvp.save();
            }
        }
        rename(level, standing(level));
        if (match.big()) rename(level, standing(level, match.center()));
    }

    private void rename(ServerLevel level, Map<String, List<BannerBlockEntity>> up) {
        for (var e : up.entrySet()) {
            boolean fun = e.getKey().startsWith("fun:");
            if (!fun && cat(e.getKey()) == null && winner(e.getKey()) == null && !e.getKey().startsWith("og:")) continue;
            Component want = name(fun ? latest(Mvp.Win.valueOf(e.getKey().substring(e.getKey().lastIndexOf(':') + 1))) : e.getKey());
            for (BannerBlockEntity b : e.getValue()) if (!want.equals(b.getCustomName())) rename(level, b, want);
        }
    }

    /** Once: the streamer's plain white placeholder banners come down, and where they hung is where the winners go. */
    private void clear(ServerLevel level) {
        Map<BlockPos, Direction> white = new HashMap<>();
        BlockPos c = BlockPos.containing(match.home());
        for (BlockPos p : BlockPos.betweenClosed(c.offset(-20, -2, -20), c.offset(20, 20, 20))) {
            BlockState s = level.getBlockState(p);
            if (s.is(net.minecraft.world.level.block.Blocks.WHITE_WALL_BANNER) && level.getBlockEntity(p) instanceof BannerBlockEntity b
                    && b.getCustomName() == null && b.getPatterns().layers().isEmpty()) white.put(p.immutable(), s.getValue(WallBannerBlock.FACING));
        }
        List<int[]> spots = spots(white, c);
        white.keySet().forEach(p -> level.removeBlock(p, false));
        mvp.data.spots = spots;
        mvp.data.cleared = true;
        mvp.changed();
        mvp.save();
        ClayArena.LOGGER.info("Clay Arena: {} plain white banners taken down", white.size());
    }

    /** Three next to each other for every stream while the rows last (a gap between two streams), top row first; then the single ones. */
    private static List<int[]> spots(Map<BlockPos, Direction> white, BlockPos c) {
        Comparator<BlockPos> order = Comparator.<BlockPos>comparingInt(p -> -p.getY()).thenComparingInt(p -> white.get(p).ordinal())
                .thenComparingDouble(p -> Math.atan2(p.getZ() - c.getZ(), p.getX() - c.getX())).thenComparing(p -> p);
        List<BlockPos> all = new ArrayList<>(white.keySet()), out = new ArrayList<>();
        all.sort(order);
        for (BlockPos p : all) {
            Direction f = white.get(p), right = f.getCounterClockWise(); // as seen from the arena
            if (white.get(p.relative(right.getOpposite())) == f) continue;
            List<BlockPos> run = new ArrayList<>();
            for (BlockPos q = p; white.get(q) == f; q = q.relative(right)) run.add(q);
            for (int i = 0; i + 3 <= run.size(); i += 4) out.addAll(run.subList(i, i + 3));
        }
        all.removeAll(out);
        out.addAll(all);
        List<int[]> l = new ArrayList<>();
        for (BlockPos p : out) l.add(new int[]{p.getX(), p.getY(), p.getZ(), white.get(p).get3DDataValue()});
        return l;
    }

    /** The marker of a fun banner: always the latest day's number. */
    private String latest(Mvp.Win k) { return "fun:" + mvp.data.streams + ":" + k; }

    private boolean hang(ServerLevel level, String mark, Mvp.Winner w) {
        List<Place> spots = new ArrayList<>(), to = new ArrayList<>();
        for (int[] s : mvp.data.spots) spots.add(place(s));
        int rows = 0; // the spots that come in threes, for the day's three winners
        while (rows + 3 <= spots.size() && spots.get(rows).pos.distManhattan(spots.get(rows + 1).pos) == 1
                && spots.get(rows + 1).pos.distManhattan(spots.get(rows + 2).pos) == 1) rows += 3;
        List<Place> single = new ArrayList<>(spots.subList(rows, spots.size()));
        if (w.kind.ordinal() < Mvp.Win.MAIN) {
            int own = (w.stream - 1) * Mvp.Win.MAIN + w.kind.ordinal();
            if (own >= 0 && own < rows) to.add(spots.get(own));
            java.util.Collections.reverse(single);
        } else { // the single ones, next to the record banners first
            List<BlockPos> near = new ArrayList<>();
            standing(level).forEach((m, l) -> { if (m.startsWith("mvp:")) l.forEach(b -> near.add(b.getBlockPos())); });
            int stands = BlockPos.containing(match.home()).getY() + WALL - 2; // the ones down in the tunnel last
            single.sort(Comparator.<Place, Boolean>comparing(p -> p.pos.getY() < stands).thenComparingDouble(p -> near.stream().mapToDouble(n -> n.distSqr(p.pos)).min().orElse(0))
                    .thenComparingInt(p -> -p.pos.getY()).thenComparing(Place::pos));
        }
        to.addAll(single);
        to.addAll(places(level));
        for (Place p : to) {
            BlockPos wall = p.pos.relative(p.facing.getOpposite());
            if (!level.isEmptyBlock(p.pos) || !level.getBlockState(wall).isSolid() || !put(level, p, mark)) continue;
            ClayArena.LOGGER.info("Clay Arena: banner of day {} at {}: {}", w.stream, p.pos.toShortString(), name(mark).getString());
            return true;
        }
        return false;
    }

    private static Place place(int[] s) {
        return new Place(new BlockPos(s[0], s[1], s[2]), Direction.from3DDataValue(s[3]), 0);
    }

    private boolean put(ServerLevel level, Place p, String mark) {
        ItemStack st = item(level, mark);
        BlockState s = wallState(st, p.facing);
        if (s == null || !level.setBlock(p.pos, s, Block.UPDATE_ALL)) return false;
        if (!(level.getBlockEntity(p.pos) instanceof BannerBlockEntity b)) return false;
        b.applyComponentsFromItemStack(st);
        b.setChanged();
        level.sendBlockUpdated(p.pos, s, s, Block.UPDATE_CLIENTS);
        return true;
    }

    private static void rename(ServerLevel level, BannerBlockEntity b, Component name) {
        b.applyComponents(b.collectComponents(), net.minecraft.core.component.DataComponentPatch.builder().set(DataComponents.CUSTOM_NAME, name).build());
        b.setChanged();
        level.sendBlockUpdated(b.getBlockPos(), b.getBlockState(), b.getBlockState(), Block.UPDATE_CLIENTS);
    }

    /** Hangs every banner that isn't up yet on free wall. Happens by itself only once, the first time ever. */
    String hang() {
        if (match.home() == null) return "Build the arena first";
        ServerLevel level = match.level();
        if (!loaded(level)) return "Stand near the arena first";
        var up = standing(level);
        List<Want> wants = new ArrayList<>();
        Mvp.Cat[] cats = Mvp.Cat.values();
        for (int i = 0; i < cats.length; i++) wants.add(new Want("mvp:" + cats[i].name(), 30 + (i / 2) * 90 + (i % 2) * 30));
        for (int i = 0; i < mvp.data.ogs.size(); i++) wants.add(new Want("og:" + mvp.data.ogs.get(i), 270 + (i % 2 == 0 ? 1 : -1) * ((i + 1) / 2) * 180.0 / mvp.data.ogs.size()));
        wants.removeIf(w -> up.containsKey(w.mark));
        for (Mvp.Winner w : mvp.data.winners) if (!w.kind.latest() && !up.containsKey("win:" + w.stream + ":" + w.kind)) w.hung = false; // the next tick hangs it
        mvp.data.fun.removeIf(k -> up.keySet().stream().noneMatch(m -> m.startsWith("fun:") && m.endsWith(":" + k)));
        List<Place> all = places(level), free = new ArrayList<>();
        int n = Math.min(wants.size(), all.size());
        for (int i = 0; i < n; i++) free.add(all.get((int) ((long) i * all.size() / n))); // spread evenly around
        int hung = 0;
        for (Want w : wants) {
            Place p = free.stream().min(Comparator.comparingDouble(x -> Math.abs(net.minecraft.util.Mth.degreesDifference((float) x.deg, (float) w.deg)))).orElse(null);
            if (p == null) break;
            free.remove(p);
            if (put(level, p, w.mark)) hung++;
        }
        mvp.data.hung = true;
        mvp.changed();
        mvp.save();
        return hung + " banners hung on the arena wall" + (hung < wants.size() ? ", no room for " + (wants.size() - hung) + " more" : "");
    }

    private static BlockState wallState(ItemStack st, Direction facing) {
        DyeColor color = ((net.minecraft.world.item.BannerItem) st.getItem()).getColor();
        Block b = net.minecraft.core.registries.BuiltInRegistries.BLOCK.get(net.minecraft.resources.ResourceLocation.withDefaultNamespace(color.getName() + "_wall_banner"));
        return b instanceof WallBannerBlock ? b.defaultBlockState().setValue(WallBannerBlock.FACING, facing) : null;
    }

    /** Empty spots against the wall above the stands, in order around the arena: never where anything is built. */
    private List<Place> places(ServerLevel level) {
        List<Place> out = new ArrayList<>();
        Vec3 c = match.home();
        BlockPos o = BlockPos.containing(c).above(WALL);
        for (int dx = -17; dx <= 17; dx++) {
            for (int dz = -17; dz <= 17; dz++) {
                double r = Math.hypot(dx, dz);
                if (r < 11 || r > 16) continue;
                BlockPos p = o.offset(dx, 0, dz);
                if (!level.isEmptyBlock(p) || !level.isEmptyBlock(p.below())) continue;
                Direction best = null;
                double bd = 0.6; // looking inwards
                for (Direction d : Direction.Plane.HORIZONTAL) {
                    double in = -(dx * d.getStepX() + dz * d.getStepZ()) / r;
                    BlockPos wall = p.relative(d.getOpposite());
                    if (in > bd && level.isEmptyBlock(p.relative(d)) && level.getBlockState(wall).isFaceSturdy(level, wall, d)
                            && level.getBlockState(wall.below()).isFaceSturdy(level, wall.below(), d)) {
                        best = d;
                        bd = in;
                    }
                }
                if (best != null) out.add(new Place(p, best, Math.toDegrees(Math.atan2(dz, dx))));
            }
        }
        out.sort(Comparator.comparingDouble(Place::deg));
        return out;
    }

    // =====================================================================================================
    // The streamer's hands

    /** One hit takes an arena banner down into the inventory (creative too; soldiers never get to fetch it). True if it was one. */
    static boolean take(ServerLevel level, BlockPos pos, ServerPlayer p, Vec3 home) {
        if (!(level.getBlockEntity(pos) instanceof BannerBlockEntity b) || mark(b.getCustomName()) == null) return false;
        if (mark(b.getCustomName()).startsWith("og:") && !p.isShiftKeyDown()
                && home != null && home.distanceTo(Vec3.atCenterOf(pos)) < RANGE * 1.5) { // they live where they hang; their copies in the Red vs Blue stadium don't
            level.sendBlockUpdated(pos, b.getBlockState(), b.getBlockState(), Block.UPDATE_CLIENTS);
            p.sendSystemMessage(Component.literal("The OG banners stay where they are (sneak and hit to take one anyway)"), true);
            return true;
        }
        ItemStack st = b.getItem();
        level.removeBlock(pos, false);
        p.getInventory().placeItemBackInInventory(st);
        return true;
    }

    String og(String name, boolean add, ServerPlayer p) {
        name = name.strip();
        if (name.isEmpty()) return "Whose name?";
        if (!add) {
            if (!mvp.data.ogs.remove(name)) return name + " is not on the OG list (names must match exactly)";
            mvp.changed();
            mvp.save();
            return name + " is off the OG list. If their banner is up, break it";
        }
        if (!mvp.data.ogs.contains(name)) {
            mvp.data.ogs.add(name);
            mvp.changed();
            mvp.save();
        }
        if (p == null) return name + " is on the OG list (/arena banners hang puts it up)";
        p.getInventory().placeItemBackInInventory(item(match.level(), "og:" + name));
        return "Here is the OG banner of " + name;
    }
}
