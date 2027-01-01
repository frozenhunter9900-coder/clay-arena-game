package com.clayarena;

import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/** The test station: one coloured block per button, a sign saying what it does, a button on top. */
public final class Station {
    private Station() {}

    /** Bump when buttons are added or moved: the station is rebuilt once on the next start. */
    public static final int VERSION = 1;

    public static ViewerEvent chat(String[] v, String text) { return new ViewerEvent("chat", v[0], v[1], 1, null, 0, text, eid()); }

    private static final String[] NAMES = {"Ava", "Kai", "Mia", "Leo", "Zoe", "Max", "Ivy", "Sam", "Nia", "Eli", "Ruby", "Finn",
            "Luna", "Owen", "Jade", "Theo", "Cleo", "Axel", "Nova", "Remy"};
    private static int fakeSeq;

    public static List<ArenaBuilder.Station> list() {
        List<ArenaBuilder.Station> l = new ArrayList<>();
        l.add(st("add5", Blocks.WHITE_CONCRETE, "Add 5", "viewers", "(join + sit", "in the stands)"));
        l.add(st("tap_both", Blocks.RED_CONCRETE, "TAP BOTH", "40 taps for", "each fighter", ""));
        l.add(st("orders", Blocks.BLUE_CONCRETE, "SIDE ORDERS", "attack left,", "right and top,", "all blocked"));
        l.add(st("emotes", Blocks.PINK_CONCRETE, "EMOTES", "the crowd sends", "emoji and", "Twitch emotes"));
        l.add(st("fulltest", Blocks.ORANGE_CONCRETE, "FULL TEST", "100 viewers", "likes, gifts", "+ chats (on/off)"));
        l.add(st("heavy_light", Blocks.MAGENTA_CONCRETE, "HEAVY + LIGHT", "one of each,", "with a dodge", ""));
        l.add(st("emote_combo", Blocks.BROWN_CONCRETE, "EMOTE COMBO", "both fighters", "send 5 emotes", ""));
        l.add(st("magic_block", Blocks.LIGHT_BLUE_CONCRETE, "MAGIC", "block a spell,", "next press:", "dodge one"));
        l.add(st("galaxy", Blocks.YELLOW_CONCRETE, "GALAXY", "sent by name", "with a wrong", "coin amount"));
        l.add(st("gift_blue_big", Blocks.GOLD_BLOCK, "$100 gift", "to BLUE", "(7500 coins:", "God of Arena)"));
        l.add(st("universe", Blocks.LIME_CONCRETE, "UNIVERSE", "new biome", "(Red vs Blue", "only)"));
        l.add(st("god_spells", Blocks.AMETHYST_BLOCK, "GOD SPELLS", "next spell with", "every press", ""));
        l.add(st("flags", Blocks.TERRACOTTA, "FLAGS", "test soldiers", "go to a flag,", "half of them run"));
        l.add(st("cracks", Blocks.DEEPSLATE_TILES, "CRACKS", "small, medium", "and huge on the", "floor, 1 on a wall"));
        l.add(st(TestCrowd.CHAT, Blocks.WHITE_WOOL, "100 CHATTERS", "chat only,", "no gifts", "(on / off)"));
        l.add(st(TestCrowd.TAPS, Blocks.ORANGE_WOOL, "100 CHATTERS", "chat and tap", "for power", "(on / off)"));
        l.add(st(TestCrowd.ALL, Blocks.RED_WOOL, "100 CHATTERS", "chat, tap,", "commands and", "emotes (on/off)"));
        l.add(st("next", Blocks.CYAN_CONCRETE, "Next", "match", "(ends the", "current one)"));
        l.add(st("end", Blocks.PURPLE_CONCRETE, "End match", "now", "(decision", "on health)"));
        l.add(st("reset", Blocks.BLACK_CONCRETE, "RESET", "everything", "(clears queue", "and stands)"));
        l.add(st("stadium", Blocks.GREEN_CONCRETE, "Stadium", "camera", "(TVs follow", "chat + gifts)"));
        l.add(st("impact", Blocks.OBSIDIAN, "Impact", "frames", "on / off", "(1000+ hits)"));
        // the game modes: glazed terracotta, so they stand out from the test buttons
        l.add(st("mode_random", Blocks.LIGHT_BLUE_GLAZED_TERRACOTTA, "GAME MODE", "RANDOM", "(big ones", "are rare)"));
        l.add(st("king", Blocks.YELLOW_GLAZED_TERRACOTTA, "KING OF", "THE CASTLE", "(top gifter", "vs all chat)"));
        l.add(st("mode_2v2", Blocks.GREEN_GLAZED_TERRACOTTA, "GAME MODE", "2 v 2", "(next match)", ""));
        l.add(st("mode_1v2", Blocks.MAGENTA_GLAZED_TERRACOTTA, "GAME MODE", "1 v 2", "(next match)", ""));
        l.add(st("mode_3v3", Blocks.LIME_GLAZED_TERRACOTTA, "GAME MODE", "3 v 3", "(next match)", ""));
        l.add(st("mode_4v4", Blocks.BROWN_GLAZED_TERRACOTTA, "GAME MODE", "4 v 4", "(next match)", ""));
        l.add(st("mode_5v5", Blocks.BLACK_GLAZED_TERRACOTTA, "GAME MODE", "5 v 5", "(next match)", ""));
        l.add(st("mode_all", Blocks.RED_GLAZED_TERRACOTTA, "GAME MODE", "EVERYONE v 1", "(next match)", ""));
        l.add(st("mode_1v1", Blocks.WHITE_GLAZED_TERRACOTTA, "1 v 1 ONLY", "on / off", "(no special", "events)"));
        l.add(st("ffa_5", Blocks.ORANGE_GLAZED_TERRACOTTA, "FREE FOR ALL", "5 MINUTES", "(most", "knockouts)"));
        l.add(st("ffa_15", Blocks.PURPLE_GLAZED_TERRACOTTA, "FREE FOR ALL", "15 MINUTES", "(most", "knockouts)"));
        l.add(st("ffa_gates", Blocks.CYAN_GLAZED_TERRACOTTA, "FREE FOR ALL", "30 SEC GATES", "(last one", "standing)"));
        l.add(st("rvb", Blocks.BLUE_GLAZED_TERRACOTTA, "RED VS BLUE", "BATTLE", "(everybody", "fights, on/off)"));
        l.add(st("extraction", Blocks.PINK_GLAZED_TERRACOTTA, "EXTRACTION", "!join, find,", "!extract", "(on / off)"));
        l.add(st("drop_party", Blocks.YELLOW_TERRACOTTA, "DROP PARTY", "loot in", "Extraction", "(again: stop)"));
        l.add(st("supply", Blocks.PINK_TERRACOTTA, "SUPPLY DROP", "in Extraction:", "gear, health,", "multipliers"));
        l.add(st("room", Blocks.LIGHT_GRAY_CONCRETE, "GO UP", "to the arena", "(/arena room", "comes back)"));
        l.add(st("restart", Blocks.EMERALD_BLOCK, "RESTART", "MINECRAFT", "(press twice,", "all is saved)"));
        l.add(st("protect", Blocks.GRAY_CONCRETE, "Arena", "protection", "on / off", ""));
        return l;
    }

    /** The game mode buttons. */
    public static final List<String> MODES = List.of("rvb", "mode_random", "king", "mode_2v2", "mode_1v2", "mode_all", "mode_1v1", "ffa_5", "ffa_15", "ffa_gates", "mode_3v3", "mode_4v4", "mode_5v5", "extraction");

    /** What the signs said before 0.13.74, and the button that hangs there now. */
    static final java.util.Map<String, String> BEFORE = new java.util.LinkedHashMap<>();
    static {
        was("tap_both", "RED taps", "x40", "(+20 strength", "next attack)");
        was("orders", "BLUE taps", "x40", "(+20 strength", "next attack)");
        was("heavy_light", "Rose x5", "to BLUE", "(health", "only)");
        was("emote_combo", "Gift 30", "to RED", "(Fired Up)", "");
        was("magic_block", "Gift 300", "to BLUE", "(Berserker)", "");
        was("galaxy", "Gift 1500", "to RED", "(Thunder", "Strike)");
        was("universe", "Spectator", "donates 500", "(jumps to the", "queue top)");
        was("emotes", "STRESS TEST", "50 viewers", "random gifts", "+ like spam");
    }

    private static void was(String now, String... lines) { BEFORE.put(StationMap.norm(lines), now); }

    private static ArenaBuilder.Station st(String id, Block b, String... lines) { return new ArenaBuilder.Station(id, b, lines); }

    public static String label(String id) {
        for (ArenaBuilder.Station s : list()) if (s.id().equals(id)) return String.join(" ", s.lines()).trim();
        return id;
    }

    /** Fake viewer events for a button, or null when the button is a control (next, end, ...). */
    public static List<ViewerEvent> events(String id, Match m, Random r) {
        List<ViewerEvent> out = new ArrayList<>();
        switch (id) {
            case "add5" -> {
                for (int i = 0; i < 5; i++) out.add(join(fake(r)));
            }
            case "gift_blue_big" -> out.add(gift(side(m, 1, r), "Test $100 Gift", 7500, 1));
            default -> {
                return null;
            }
        }
        return out;
    }

    public static String[] fake(Random r) {
        fakeSeq++;
        String name = NAMES[r.nextInt(NAMES.length)] + fakeSeq;
        return new String[]{"test:" + name, name};
    }

    /** The viewer fighting on that side, else the one who would (queue position), else a new one. */
    private static String[] side(Match m, int side, Random r) {
        Viewers.Viewer v = m.fighters[side];
        if (v == null) {
            var q = m.viewers.queue(m.finished);
            if (q.size() > side) v = q.get(side);
        }
        return v == null ? fake(r) : new String[]{v.id, v.name};
    }

    private static String eid() { return "station-" + System.nanoTime(); }

    public static ViewerEvent join(String[] v) { return new ViewerEvent("join", v[0], v[1], 1, null, 0, null, eid()); }

    public static ViewerEvent like(String[] v, int n) { return new ViewerEvent("like", v[0], v[1], n, null, 0, null, eid()); }

    public static ViewerEvent gift(String[] v, String gift, int diamonds, int count) {
        return new ViewerEvent("gift", v[0], v[1], count, gift, diamonds, null, eid());
    }
}
