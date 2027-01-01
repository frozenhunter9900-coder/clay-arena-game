package com.clayarena.client;

import com.thecurator.media.api.CuratorMediaApi;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;

import java.util.List;

/** The overlay tapes in a TV's VCR, or what the control panel put on it. Needs Curator Media 0.7.7: see {@link #there}. */
final class TapeLink {
    private TapeLink() {}

    private static Boolean there;

    static boolean there() {
        if (there == null) try {
            Class.forName("com.thecurator.media.api.Overlays", false, TapeLink.class.getClassLoader());
            there = true;
        } catch (ClassNotFoundException | LinkageError e) {
            there = false;
        }
        return there;
    }

    /** No camera behind the overlays. */
    static boolean alone(Level level, List<BlockPos> vcrs) {
        for (BlockPos p : vcrs) {
            BlockEntity v = level.getBlockEntity(p);
            if (v != null && CuratorMediaApi.alone(v)) return true;
        }
        return false;
    }

    /** The overlays that are on (ArenaTvClient's bits); -1: no VCR says so, the blocks at the TV do. */
    static int jobs(Level level, List<BlockPos> vcrs) {
        int all = -1;
        for (BlockPos p : vcrs) {
            BlockEntity v = level.getBlockEntity(p);
            List<String> on = v == null ? null : CuratorMediaApi.overlaysOf(v);
            if (on == null) continue;
            int bits = bits(on);
            if (CuratorMediaApi.hollow(v)) return bits; // the crew's word goes before any tape
            all = all < 0 ? bits : all | bits;
        }
        return all;
    }

    /** The control panel shows the overlays themselves (Curator Media 0.7.8; an older one has no place for them). */
    static void panel() {
        try {
            com.thecurator.media.api.OverlayPainters.painter = (ps, buffers, overlay, alone, w, h) -> ArenaTvClient.preview(ps, buffers, bits(List.of(overlay.split("\\+"))), page(overlay), alone, w, h);
            com.thecurator.media.api.Overlays.pages("ads", () -> pages(true));
            com.thecurator.media.api.Overlays.pages("commands", () -> pages(false));
            fades = true;
        } catch (LinkageError e) {
            com.clayarena.ClayArena.LOGGER.info("Clay Arena: the control panel shows the overlays from Curator Media 0.7.8 on");
        }
    }

    /** The VCR that makes this TV a touch screen. */
    static BlockPos desk(Level level, List<BlockPos> vcrs) {
        for (BlockPos p : vcrs) {
            BlockEntity v = level.getBlockEntity(p);
            List<String> on = v == null ? null : CuratorMediaApi.overlaysOf(v);
            if (on != null && on.contains(com.clayarena.FightDesk.OVERLAY)) return p;
        }
        return null;
    }

    private static List<com.thecurator.media.api.Overlays.Page> pages(boolean ads) {
        return TvAds.all(ads).stream().map(p -> new com.thecurator.media.api.Overlays.Page(p.key(), p.title())).toList();
    }

    private static String page(String overlay) { return overlay.indexOf('#') < 0 ? "" : overlay.substring(overlay.indexOf('#') + 1); }

    /** The one page the crew picked for this TV, "" = all in turn. */
    static String page(Level level, List<BlockPos> vcrs) {
        for (BlockPos p : vcrs) {
            BlockEntity v = level.getBlockEntity(p);
            if (v == null || !CuratorMediaApi.hollow(v)) continue;
            List<String> on = CuratorMediaApi.overlaysOf(v);
            if (on != null) return on.size() == 1 ? page(on.get(0)) : "";
        }
        return "";
    }

    private static boolean fades;

    /** False: this TV doesn't have the split picture that is on elsewhere (its VCR has its own camera, or the crew's). */
    static boolean split(Level level, List<BlockPos> vcrs) {
        if (!fades) return true;
        for (BlockPos p : vcrs) {
            BlockEntity v = level.getBlockEntity(p);
            if (v != null && CuratorMediaApi.split(v)) return true;
        }
        return false;
    }

    /** How black the TV is while the panel fades. */
    static float dark(Level level, List<BlockPos> vcrs) {
        if (!fades) return 0;
        float most = 0;
        for (BlockPos p : vcrs) {
            BlockEntity v = level.getBlockEntity(p);
            if (v != null) most = Math.max(most, CuratorMediaApi.dark(v));
        }
        return most;
    }

    private static int bits(List<String> on) {
        int bits = 0;
        for (String id : on) bits |= switch (id.indexOf('#') < 0 ? id : id.substring(0, id.indexOf('#'))) {
            case "clock" -> ArenaTvClient.CLOCK;
            case "fight_card" -> ArenaTvClient.CARD;
            case "leaderboard" -> ArenaTvClient.BOARD;
            case "ads" -> ArenaTvClient.ADS;
            case "commands" -> ArenaTvClient.HOWTO;
            case "likes" -> ArenaTvClient.LIKES;
            case com.clayarena.FightDesk.OVERLAY -> ArenaTvClient.DESK;
            default -> 0;
        };
        return bits;
    }
}
