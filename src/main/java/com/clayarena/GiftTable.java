package com.clayarena;

import net.neoforged.fml.loading.FMLPaths;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * What a gift is worth and does depends on its name, never on the coins TikTok reports this time. config/clayarena-gifts.txt has every gift once. TikTok's number for a gift is only compared: when a name comes with another
 * number than before, the log says so. A gift nobody has sent before gets a line with the coins it came with, and those stay.
 */
final class GiftTable {
    record Fixed(String name, int coins) {}

    private static final class Row {
        String name;
        int coins;
        final Set<String> effects = new LinkedHashSet<>();
        final Set<String> ids = new LinkedHashSet<>();
    }

    private static final String FILE = "clayarena-gifts.txt";
    static final String DEFAULT = """
            # WHAT EVERY GIFT IS WORTH AND DOES. The arena goes by the gift's exact name, whatever amount of coins TikTok reports.
            # Change a line and save: it counts within a few seconds. No restart needed.
            #
            # Gift name = coins                          capitals, spaces and signs in the name don't matter
            # Gift name = coins, effect                  galaxy (glass floor and aura), universe (another field), rose (heals), book (Magic Resistance)
            # Gift name = coins, effect | number         TikTok's number for this gift. The arena writes it down to compare.
            # A gift that isn't in here gets its own line at the end, with the coins it came with the first time.

            Pegasus = 42999, universe
            Fire Phoenix = 41999, universe
            Thunder Falcon = 39999, universe
            TikTok Stars = 39999, universe
            TikTok Universe = 34999, universe
            Leon and Lion = 34000
            Zeus = 34000
            Lion = 29999
            Dragon Flame = 26999
            Adam's Dream = 25999
            Phoenix = 25999
            Castle Fantasy = 20000
            Interstellar = 10000
            Unicorn Fantasy = 5000
            Private Jet = 4888
            Meteor Shower = 3000
            Whale Diving = 2150
            Fireworks = 1088
            Pumpkin Carriage = 1031
            Galaxy = 1000, galaxy
            Star Fall = 1000
            Lucky Airdrop Box = 999
            Corgi Lifeguard = 500
            Gem Gun = 500
            Manifesting = 500
            Money Gun = 500
            Snowy Seal = 500
            Forever Rosa = 399, rose
            Galaxy's Bestest = 300, galaxy
            Bell = 299
            Boxing Gloves = 299
            Come On = 299
            Corgi = 299
            Scroll = 299
            Gold Medal = 200
            Cheer For You = 199
            Gear = 199
            Hanging Lights = 199
            Hearts = 199
            Keyboard Tune = 199
            Sunglasses = 199
            Talking Heartbeat = 199
            Penlight = 150
            Groove Clarinet = 149
            Tempo Flute = 149
            Confetti = 100
            Flowers = 100, rose
            Game Controller = 100
            Gate to Treasure = 100
            Hand Heart = 100
            Marvelous Confetti = 100
            Power Chip = 100
            Super GG = 100
            Wanted Stars = 100
            Wooden Box = 100
            Wooden Rod = 100
            Breeze Quena = 99
            Bubble Gum = 99
            Cap = 99
            Hat and Mustache = 99
            Healing Sape = 99
            Little Crown = 99
            Palace Qanun = 99
            Paper Crane = 99
            Stabilizer = 99
            October = 88
            Doughnut = 30
            Energy Capsule = 30
            Energy Drop = 30
            Satellite = 30
            Embrace Destiny = 20
            G.O.A.T. Busker = 20
            Huh = 20
            LOL = 20
            Mushroom = 20
            No Comment = 20
            Perfume = 20
            Rage Mode = 20
            Tiny Blush = 20
            Traffic Cone = 20
            Bravo! = 15
            Gamer's Choice = 15
            Kudos for My Star = 15
            Lyric Mail = 15
            Trumpet = 15
            Banana Peel = 10
            Carol Cookie = 10
            Courage potion = 10
            Friendship Necklace = 10
            Gold Boxing Gloves = 10
            Heart Gaze = 10
            Hood of Good = 10
            I Like What I See = 10
            Invincible Like = 10
            Journey Pass = 10
            Love Shield = 10
            Magic Feather = 10
            Rosa = 10, rose
            Slow motion = 10
            Stargazer = 10
            Tiny Diny = 10
            Treasure's Key = 10
            Cheer You Up = 9
            Super Popular = 9
            Divine Fingers = 6
            Encore Ticket = 5
            Finger Heart = 5
            Love in Scent = 5
            Name shoutout = 5
            Overreact = 5
            Rocket = 5
            South Coast Vibes = 5
            Spinning Soccer = 5
            Wave Firework = 5
            2027! = 1
            9TAILS Rose = 1, rose
            Blue Lightning = 1
            Cake Slice = 1
            Candy Cane = 1
            Christmas Tree = 1
            Club Cheers = 1
            Flame heart = 1
            Freestyle = 1
            GG = 1
            Glow Stick = 1
            Go Popular = 1
            Happy Twinkle = 1
            Heart Me = 1
            Ice Cream Cone = 1
            Lightning Bolt = 1
            LIVE = 1
            LIVE FEST 26 = 1
            Love you so much = 1
            Mantap = 1
            Mate Melody = 1
            Mirwas Beat = 1
            Oldies = 1
            Pop = 1
            Press Start = 1
            Rainbow Tulip = 1, rose
            Red Lightning = 1
            Rose = 1, rose
            Snowman = 1
            Snowy Heart = 1
            Thumbs Up = 1
            TikTok = 1
            Treasure Clover = 1
            Welcome Dallah = 1
            Wink wink = 1
            Yellow Lightning = 1
            You're awesome = 1
            """;

    private final Path file;
    private final Map<String, Row> byName = new HashMap<>(), byId = new HashMap<>();
    /** The file as it is, line by line, so a hand-made change or remark stays. */
    private final java.util.List<Object> lines = new java.util.ArrayList<>();
    private final Set<String> told = new TreeSet<>();
    private long looked, stamp = -1;

    GiftTable(Path file) { this.file = file; }

    private static GiftTable game;

    static synchronized GiftTable game() { return game == null ? game = new GiftTable(FMLPaths.CONFIGDIR.get().resolve(FILE)) : game; }

    /** Does this gift, by its exact name, have this effect ("galaxy", "universe", "rose")? */
    /** Its fixed value, null = not on the list; the test buttons must never add to it. */
    synchronized Fixed known(String name) {
        try {
            read();
        } catch (Exception e) {
            if (told.add(e.toString())) ClayArena.LOGGER.warn("Clay Arena gifts: {}: {}", file, e.toString());
        }
        Row r = byName.get(GiftBarrels.norm(name));
        return r == null ? null : new Fixed(r.name, r.coins);
    }

    synchronized boolean has(String name, String effect) {
        try {
            read();
        } catch (Exception e) {
            if (told.add(e.toString())) ClayArena.LOGGER.warn("Clay Arena gifts: {}: {}", file, e.toString());
        }
        Row r = byName.get(GiftBarrels.norm(name));
        return r != null && r.effects.contains(effect);
    }

    /** This gift's own name and value. id and name as TikTok sent them (either may be null), coins 0 = not reported; from dear coins on an unknown gift is a Universe. */
    synchronized Fixed of(String id, String name, int coins, int dear) {
        if (id != null && !id.matches("[0-9]{1,20}")) id = null;
        String key = GiftBarrels.norm(name);
        boolean named = !key.isEmpty() && !key.matches("gift[0-9]+"); // "gift 5655": TikTok sent only the number
        try {
            read();
            Row r = named ? byName.get(key) : id == null ? null : byId.get(id);
            boolean added = false;
            if (r == null && named && coins > 0 && name.length() <= 80 && !name.matches(".*[=|].*") && !name.startsWith("#")) {
                r = new Row();
                r.name = name;
                r.coins = coins;
                if (dear > 0 && coins >= dear) r.effects.add("universe"); // a very big one nobody knows yet must not do nothing
                byName.put(key, r);
                lines.add(r);
                added = true;
                ClayArena.LOGGER.info("Clay Arena gifts: new gift {}, {} coins from now on", name, coins);
            }
            if (r != null && named && id != null) {
                Row other = byId.get(id);
                if (other != null && other != r && told.add(id + key)) ClayArena.LOGGER.warn("Clay Arena gifts: CHECK: number {} was {}, now it comes as {}. The name counts", id, other.name, name);
                if (r.ids.add(id)) {
                    if (r.ids.size() > 1) ClayArena.LOGGER.warn("Clay Arena gifts: CHECK: {} comes with another number, {}", r.name, r.ids);
                    byId.putIfAbsent(id, r);
                    added = true;
                }
            }
            if (added) write();
            if (r == null) return new Fixed(name, coins);
            if (coins > 0 && coins != r.coins && told.add(r.name + coins)) ClayArena.LOGGER.info("Clay Arena gifts: TikTok says {} coins for {}, it counts as {}", coins, r.name, r.coins);
            return new Fixed(r.name, r.coins);
        } catch (Exception e) { // never lose a gift over this file
            if (told.add(e.toString())) ClayArena.LOGGER.warn("Clay Arena gifts: {}: {}", file, e.toString());
            return new Fixed(name, coins);
        }
    }

    private void read() throws java.io.IOException {
        long now = System.currentTimeMillis();
        if (now - looked < 3000 && stamp >= 0) return;
        looked = now;
        if (!Files.exists(file)) Files.writeString(file, DEFAULT);
        long s = Files.getLastModifiedTime(file).toMillis();
        if (s == stamp) return;
        byName.clear();
        byId.clear();
        lines.clear();
        for (String raw : new String(Files.readAllBytes(file), StandardCharsets.UTF_8).split("\\R")) {
            String l = raw.replace("\uFEFF", "");
            var m = java.util.regex.Pattern.compile("\\s*([^#=|][^=|]*?)\\s*=\\s*([0-9]{1,7})((?:\\s*,\\s*[a-zA-Z]+)*)\\s*(?:\\|([0-9,\\s]*))?").matcher(l);
            if (!m.matches() || GiftBarrels.norm(m.group(1)).isEmpty()) {
                if (!l.isBlank() && !l.strip().startsWith("#")) ClayArena.LOGGER.warn("Clay Arena gifts: this line does nothing: {}", l);
                lines.add(l);
                continue;
            }
            Row r = new Row();
            r.name = m.group(1);
            r.coins = Integer.parseInt(m.group(2));
            for (String x : m.group(3).toLowerCase(java.util.Locale.ROOT).split("[,\\s]+")) if (!x.isEmpty()) {
                r.effects.add(x);
                if (!Set.of("galaxy", "universe", "rose", "book").contains(x)) ClayArena.LOGGER.warn("Clay Arena gifts: there is no effect {} ({})", x, r.name);
            }
            if (m.group(4) != null) for (String i : m.group(4).split("[,\\s]+")) if (!i.isEmpty()) {
                r.ids.add(i);
                byId.putIfAbsent(i, r);
            }
            byName.put(GiftBarrels.norm(r.name), r);
            lines.add(r);
        }
        stamp = s;
        ClayArena.LOGGER.info("Clay Arena gifts: {} gifts with a fixed value", byName.size());
    }

    private void write() throws java.io.IOException {
        StringBuilder b = new StringBuilder();
        for (Object o : lines) b.append(o instanceof Row r ? r.name + " = " + r.coins + (r.effects.isEmpty() ? "" : ", " + String.join(", ", r.effects)) + (r.ids.isEmpty() ? "" : " | " + String.join(", ", r.ids)) : o).append('\n');
        Path t = file.resolveSibling(file.getFileName() + ".tmp");
        Files.writeString(t, b.toString());
        Files.move(t, file, StandardCopyOption.REPLACE_EXISTING);
        stamp = Files.getLastModifiedTime(file).toMillis();
    }
}
