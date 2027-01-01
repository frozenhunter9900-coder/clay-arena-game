package com.clayarena;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ButtonBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.SignBlockEntity;
import net.minecraft.world.level.block.entity.SignText;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.AttachFace;
import net.minecraft.world.level.chunk.LevelChunk;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Test buttons placed by the streamer instead of the built station:
 *   a sign whose text names a test action, with a button directly above or below it, is that action's button.
 * Migration: an old station sign (its button not next to it) moves its text to the nearest blank sign that has a
 * button above or below it (same column first), the white concrete behind that button takes the old station colour,
 * and the old block, sign and button are removed.
 */
public final class StationMap {
    private StationMap() {}

    private record Sign(BlockPos pos, String text) {}

    /** Scans around the arena; returns the button map ("x,y,z" -> action id) and edits the world as described. */
    public static Map<String, String> calibrate(ServerLevel level, BlockPos c, List<String> report) {
        int range = 64;
        List<Sign> signs = new ArrayList<>();
        for (int cx = (c.getX() - range) >> 4; cx <= (c.getX() + range) >> 4; cx++) {
            for (int cz = (c.getZ() - range) >> 4; cz <= (c.getZ() + range) >> 4; cz++) {
                LevelChunk ch = level.getChunk(cx, cz);
                for (BlockEntity be : ch.getBlockEntities().values()) {
                    if (!(be instanceof SignBlockEntity s)) continue;
                    if (Math.abs(be.getBlockPos().getY() - c.getY()) > 48) continue;
                    signs.add(new Sign(be.getBlockPos().immutable(), norm(s.getFrontText())));
                }
            }
        }
        Map<String, String> map = new LinkedHashMap<>();
        List<BlockPos> used = new ArrayList<>();
        List<ArenaBuilder.Station> stations = Station.list();
        // 1. signs that already sit next to their button
        for (Sign s : signs) {
            ArenaBuilder.Station st = match(s.text, stations);
            if (st == null) continue;
            BlockPos b = buttonNextTo(level, s.pos);
            if (b == null) continue;
            map.put(key(b), st.id());
            // a game mode's colour may have changed since its button was put up (only ever over another glazed terracotta)
            BlockPos behind = attachedTo(level, b);
            if (Station.MODES.contains(st.id()) && behind != null && level.getBlockState(behind).getBlock() instanceof net.minecraft.world.level.block.GlazedTerracottaBlock
                    && !level.getBlockState(behind).is(st.block())) level.setBlock(behind, st.block().defaultBlockState(), Block.UPDATE_ALL);
            used.add(s.pos);
        }
        // 2. old station signs: move to the nearest free blank sign + button
        for (Sign s : signs) {
            ArenaBuilder.Station st = match(s.text, stations);
            if (st == null || used.contains(s.pos) || map.containsValue(st.id())) continue;
            Sign best = null;
            double bd = Double.MAX_VALUE;
            for (Sign t : signs) {
                if (!t.text.isEmpty() || used.contains(t.pos) || buttonNextTo(level, t.pos) == null) continue;
                double d = Math.abs(t.pos.getX() - s.pos.getX()) * 1000.0 + Math.abs(t.pos.getZ() - s.pos.getZ()) * 30.0
                        + Math.abs(t.pos.getY() - s.pos.getY());
                if (d < bd) {
                    bd = d;
                    best = t;
                }
            }
            if (best == null) {
                report.add("no free blank sign for \"" + st.id() + "\"");
                continue;
            }
            BlockPos button = buttonNextTo(level, best.pos);
            writeSign(level, best.pos, st.lines());
            BlockPos behind = attachedTo(level, button);
            if (behind != null && level.getBlockState(behind).is(Blocks.WHITE_CONCRETE) && st.block() != Blocks.WHITE_CONCRETE) {
                level.setBlock(behind, st.block().defaultBlockState(), Block.UPDATE_ALL);
            }
            removeOld(level, s.pos);
            used.add(best.pos);
            map.put(key(button), st.id());
            report.add(st.id() + " -> " + key(button));
        }
        // 3. newer buttons, once each: on a blank sign + button near the middle of the streamer's own button wall
        if (!map.isEmpty()) {
            if (!ClayArena.config().stadiumButtonPlaced) addToWall(level, c, "stadium", signs, used, stations, map, report);
            if (!ClayArena.config().impactButtonPlaced) addToWall(level, c, "impact", signs, used, stations, map, report);
            for (String id : Station.MODES) if (!ClayArena.config().modeButtonsPlaced.contains(id)) addToWall(level, c, id, signs, used, stations, map, report);
        }
        return map;
    }

    private static void addToWall(ServerLevel level, BlockPos c, String id, List<Sign> signs, List<BlockPos> used,
                                  List<ArenaBuilder.Station> stations, Map<String, String> map, List<String> report) {
        if (map.containsValue(id)) return;
        ArenaBuilder.Station st = stations.stream().filter(x -> x.id().equals(id)).findFirst().orElseThrow();
        BlockPos wall = parse(map.keySet().iterator().next());
        Sign best = null;
        for (Sign t : signs) {
            if (!t.text.isEmpty() || used.contains(t.pos) || t.pos.getZ() != wall.getZ() || Math.abs(t.pos.getY() - wall.getY()) > 4
                    || buttonNextTo(level, t.pos) == null) continue;
            if (best == null || Math.abs(t.pos.getX() - c.getX()) < Math.abs(best.pos.getX() - c.getX())) best = t;
        }
        if (best == null) best = newSlot(level, wall, map, stations.get(0));
        if (best == null) return;
        BlockPos button = buttonNextTo(level, best.pos);
        writeSign(level, best.pos, st.lines());
        BlockPos behind = attachedTo(level, button);
        if (behind != null && level.getBlockState(behind).is(Blocks.WHITE_CONCRETE)) {
            level.setBlock(behind, st.block().defaultBlockState(), Block.UPDATE_ALL);
        }
        used.add(best.pos);
        map.put(key(button), st.id());
        report.add(st.id() + " -> " + key(button));
    }

    /** No blank sign left: one more button and sign at the end of the wall's rows, made like the ones next to it. */
    private static Sign newSlot(ServerLevel level, BlockPos wall, Map<String, String> map, ArenaBuilder.Station any) {
        List<BlockPos> row = new ArrayList<>();
        for (String k : map.keySet()) {
            BlockPos p = parse(k);
            if (p.getZ() == wall.getZ() && Math.abs(p.getY() - wall.getY()) <= 1) row.add(p);
        }
        if (row.isEmpty()) return null;
        row.sort(java.util.Comparator.comparingInt(BlockPos::getX));
        for (int step : new int[]{1, -1}) {
            BlockPos end = row.get(step > 0 ? row.size() - 1 : 0);
            for (BlockPos o : row) { // the pattern goes button up, button down: the free place copies the one two along
                if (o.getX() != end.getX() - step) continue;
                boolean over = level.getBlockState(o.above()).getBlock() instanceof net.minecraft.world.level.block.WallSignBlock;
                BlockPos sign = over ? o.above() : o.below(), b = o.offset(2 * step, 0, 0), s = sign.offset(2 * step, 0, 0);
                BlockState bs = level.getBlockState(o), ss = level.getBlockState(sign);
                if (!(bs.getBlock() instanceof ButtonBlock) || !(ss.getBlock() instanceof net.minecraft.world.level.block.WallSignBlock)) continue;
                if (!level.isEmptyBlock(b) || !level.isEmptyBlock(s) || !bs.hasProperty(ButtonBlock.FACING)) continue;
                Direction in = bs.getValue(ButtonBlock.FACING).getOpposite();
                if (!level.getBlockState(b.relative(in)).isSolid() || !level.getBlockState(s.relative(in)).isSolid()) continue;
                level.setBlock(b.relative(in), Blocks.WHITE_CONCRETE.defaultBlockState(), Block.UPDATE_ALL);
                level.setBlock(b, bs.setValue(ButtonBlock.POWERED, false), Block.UPDATE_ALL);
                level.setBlock(s, ss, Block.UPDATE_ALL);
                return new Sign(s, "");
            }
        }
        return null;
    }

    /** The old station: sign on the south face of the coloured block, button on top of that block. */
    private static void removeOld(ServerLevel level, BlockPos signPos) {
        BlockState s = level.getBlockState(signPos);
        BlockPos base = signPos;
        if (s.hasProperty(net.minecraft.world.level.block.WallSignBlock.FACING)) {
            base = signPos.relative(s.getValue(net.minecraft.world.level.block.WallSignBlock.FACING).getOpposite());
        }
        BlockPos top = base.above();
        if (level.getBlockState(top).getBlock() instanceof ButtonBlock) level.setBlock(top, Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
        level.setBlock(signPos, Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
        if (!base.equals(signPos)) level.setBlock(base, Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
    }

    private static BlockPos buttonNextTo(ServerLevel level, BlockPos sign) {
        if (level.getBlockState(sign.above()).getBlock() instanceof ButtonBlock) return sign.above();
        if (level.getBlockState(sign.below()).getBlock() instanceof ButtonBlock) return sign.below();
        return null;
    }

    static BlockPos attachedTo(ServerLevel level, BlockPos button) {
        BlockState b = level.getBlockState(button);
        if (!(b.getBlock() instanceof ButtonBlock)) return null;
        AttachFace face = b.getValue(ButtonBlock.FACE);
        if (face == AttachFace.FLOOR) return button.below();
        if (face == AttachFace.CEILING) return button.above();
        Direction facing = b.getValue(ButtonBlock.FACING);
        return button.relative(facing.getOpposite());
    }

    static void writeSign(ServerLevel level, BlockPos pos, String[] lines) {
        if (!(level.getBlockEntity(pos) instanceof SignBlockEntity sign)) return;
        SignText text = new SignText();
        for (int l = 0; l < 4 && l < lines.length; l++) text = text.setMessage(l, Component.literal(lines[l]));
        text = text.setColor(DyeColor.BLACK);
        sign.setText(text, true);
        sign.setWaxed(true);
        sign.setChanged();
        level.sendBlockUpdated(pos, sign.getBlockState(), sign.getBlockState(), Block.UPDATE_ALL);
    }

    /** What a button does, from the sign right under or over it. null: nothing of ours. */
    static String idAt(ServerLevel level, BlockPos button) {
        if (!(level.getBlockState(button).getBlock() instanceof ButtonBlock)) return null;
        for (BlockPos p : new BlockPos[]{button.below(), button.above()}) {
            if (!(level.getBlockEntity(p) instanceof SignBlockEntity s)) continue;
            ArenaBuilder.Station st = match(norm(s.getFrontText()), Station.list());
            if (st != null) return st.id();
        }
        return null;
    }

    private static ArenaBuilder.Station match(String text, List<ArenaBuilder.Station> stations) {
        if (text.isEmpty()) return null;
        String now = Station.BEFORE.get(text);
        for (ArenaBuilder.Station st : stations) if (now != null ? st.id().equals(now) : norm(st.lines()).equals(text)) return st;
        return null;
    }

    static String norm(SignText t) {
        String[] l = new String[4];
        for (int i = 0; i < 4; i++) l[i] = t.getMessage(i, false).getString();
        return norm(l);
    }

    static String norm(String[] lines) {
        StringBuilder b = new StringBuilder();
        for (String s : lines) if (s != null && !s.isBlank()) b.append(s.trim()).append(' ');
        return b.toString().trim().replaceAll("\\s+", " ").toLowerCase(Locale.ROOT);
    }

    public static String key(BlockPos p) { return p.getX() + "," + p.getY() + "," + p.getZ(); }

    public static BlockPos parse(String k) {
        String[] a = k.split(",");
        return new BlockPos(Integer.parseInt(a[0].trim()), Integer.parseInt(a[1].trim()), Integer.parseInt(a[2].trim()));
    }
}
