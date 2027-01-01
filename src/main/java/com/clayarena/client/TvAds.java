package com.clayarena.client;

import com.clayarena.ClayArena;
import net.neoforged.fml.loading.FMLPaths;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * What the page TVs show: news and the Discord (iron block touching the TV, config/clayarena-ads.txt), the commands and how to
 * play (coal block, config/clayarena-howto.txt). Read again a few seconds after a file is saved, so new pages need no new build.
 */
public final class TvAds {
    /** One page: its headline and its lines (a command and what it does, or only words with cmd empty). */
    public record Page(String title, List<Line> lines, String key) {}
    public record Line(String cmd, String text) {}

    /** The last page's headline when its day is over. */
    static final String OLD_NEWS = "NEW IN THE ARENA";
    private static final int MOST_LINES = 6;

    static final String ADS = """
            # The announcement TV: any TV that touches an IRON BLOCK shows these pages, one after another: news and the Discord.
            # The commands and how the game works are on the COAL BLOCK TVs: clayarena-howto.txt, next to this file.
            # Save this file and the TV changes within a few seconds. No restart needed.
            #
            # [HEADLINE]            starts a page
            # !command | words      a command and what it does
            # words                 a line of its own
            # Up to 6 lines a page, short ones read best. Lines that start with # are not shown.
            #
            # [NEW TODAY 2026-12-26] shows as NEW TODAY on that day (until 6 AM), then as NEW IN THE ARENA.

            [JOIN THE DISCORD]
            YOUR INVITE LINK
            The link is in the bio too
            Your server, your channel
            Customize your soldier
            Watch your power live

            [NEW TODAY 2026-12-26]
            Link your TikTok in Discord:
            KEEP YOUR GEAR when you leave!

            [LINK YOUR SOLDIER]
            1. Join the Discord
            2. Open the arena channel
            3. Press Link my TikTok
            4. Type your code in this LIVE

            [WATCH YOUR POWER LIVE]
            Link your TikTok first
            Open the arena channel on Discord
            Press My soldier
            """;

    static final String HOWTO = """
            # The how to play TV: any TV that touches a COAL BLOCK shows these pages, one after another: how the game works and the commands.
            # News and the Discord are on the IRON BLOCK TVs: clayarena-ads.txt, next to this file.
            # Save this file and the TV changes within a few seconds. No restart needed.
            #
            # [HEADLINE]            starts a page
            # !command | words      a command and what it does
            # words                 a line of its own
            # Up to 6 lines a page, short ones read best. Lines that start with # are not shown.
            # A new command: add its line to a page with room, or start a new page.

            [HOW TO PLAY]
            Say anything in chat:
            YOUR SOLDIER WALKS IN
            Tap like: your hits get stronger
            Every hit uses some of your power
            Knocked out? Your power is gone

            [FIGHT COMMANDS]
            Type it, or send the emote!
            !attack 👊 | hit them
            !block 🛡️ | stop the next hit
            !dodge 💨 | get out of the way
            !heavy 💥 | slow and strong
            !light 🪶 | quick

            [PICK YOUR SIDE]
            First the move, then the side:
            👈 left  👉 right  👆 up  🔙 back
            !attack left | 👊👈
            !block right | 🛡️👉
            !dodge back | 💨🔙
            Block the right side to stop it!

            [COMBOS]
            Up to 5 moves in one message
            !attack left left right
            👊👈👈👉
            !attack left right up dodge block
            👊👈👉👆💨🛡️
            Type it or send the emotes

            [QUICK ATTACKS]
            Move and side in one emote:
            🤛 attack left
            🤜 attack right
            ✊ attack up

            [BUILD UP POWER]
            !hold 🧘 | back off, tap up power
            !meditate or !focus | same as !hold
            !fight ⚔️ | back to fighting

            [MOVE YOUR SOLDIER]
            !run 🏃 | run for it
            !hide 🥷 | take cover
            !follow 👣 | go where the host looks
            !come 📍 | come over here
            !jump 🦘 | jump
            !sit 🪑 | sit down

            [GET GEAR]
            Gifts give your soldier gear
            Soldiers pick up fallen items
            !grab 🫳 | go get the items
            !give or 🎁 item | drop one item
            !give all or 🎁 all | drop everything

            [RED VS BLUE]
            Every knockout is a point
            Most points win the match
            Down? Back with the next wave
            !switch 🔄 | change your team
            !switch red 🔄🔴 | join red
            !switch blue 🔄🔵 | join blue

            [EXTRACTION]
            Get in, find gear, get out alive!
            !join 🚪 | run in through a gate
            Gear drops all over the field
            Walk over it: it's in your sack
            !extract 🚁 | run to the green gate

            [KEEP IT OR LOSE IT]
            Out the green gate: you keep it all
            Knocked out: your sack drops
            What you had before stays yours
            Your power is gone, like always
            !join 🚪 | go back in for more
            !fight ⚔️ | changed your mind? Stay in

            [MAGIC BLOCKING]
            Enchanted books go on your shield
            Each level: less magic damage
            Level 10 blocks all magic
            64 sticks make an Enchanted Stick

            [IN THE STANDS]
            !walk 🚶 | walk round, pick a new seat
            !stand 🧍 | stand up
            !sit 🪑 | sit down again
            Chat more: you sit closer

            [JUST FOR FUN]
            !dance 💃 | show off
            !wave 👋 | say hi
            !clap 👏 | clap your hands
            !cheer 🙌 | cheer for somebody
            !bread 🍞 | eat some bread

            [DANCES]
            !dance and a name, or the emote
            disco 🪩  robot 🤖  twist 🌪️
            kicks 🦵  rock 🎸  spin 🌀
            moonwalk 🌙  noodle 🍜
            party 🎊  flip 🤸

            [TAKE A BREAK]
            !afk or !lurk 🛌 | back row, not picked
            !sitout 🛋️ | stay in the stands
            !join 🚪 | come back in
            """;

    private static final Feed IRON = new Feed("clayarena-ads.txt", ADS), COAL = new Feed("clayarena-howto.txt", HOWTO);

    private TvAds() {}

    /** On a server its pages are shown, not this PC's files; null (back home): the files again. */
    public static void fromServer(String ads, String howto) {
        IRON.given(ads);
        COAL.given(howto);
    }

    /** What a TV shows: the announcements (iron block), the commands and how to play (coal block), or both one after the other. */
    static List<Page> pages(boolean iron, boolean coal, long now) {
        if (!coal) return IRON.pages(now);
        if (!iron) return COAL.pages(now);
        List<Page> both = new ArrayList<>(IRON.pages(now));
        both.addAll(COAL.pages(now));
        return both;
    }

    /** The pages of one overlay for the control panel's menu. */
    static List<Page> all(boolean iron) { return (iron ? IRON : COAL).pages(System.currentTimeMillis()); }

    /** Only the page the control panel picked. Is it gone from the file, all of them in turn again. */
    static List<Page> pages(boolean iron, boolean coal, long now, String only) {
        List<Page> all = pages(iron, coal, now);
        if (!only.isEmpty()) for (Page p : all) if (p.key.equals(only)) return List.of(p);
        return all;
    }

    /** A page keeps its key when its words change, only a new headline makes it another one. */
    private static String key(String headline, List<Page> before) {
        String k = Integer.toHexString(headline.hashCode());
        int twins = 0;
        for (Page p : before) if (p.key.equals(k) || p.key.startsWith(k + "x")) twins++;
        return twins == 0 ? k : k + "x" + twins;
    }

    /** One file of pages; written with its first pages if it is not there. */
    static final class Feed {
        private final String file, first;
        private List<Page> pages = List.of();
        private long looked, stamp = -1;
        private LocalDate day;
        private String given;

        Feed(String file, String first) {
            this.file = file;
            this.first = first;
        }

        void given(String text) {
            given = text == null || text.isBlank() ? null : text;
            looked = 0;
            stamp = -1;
        }

        /** The pages as the file has them now. */
        List<Page> pages(long now) {
            if (now - looked < 3000) return pages;
            looked = now;
            if (given != null) {
                pages = parse(given, LocalDateTime.now().minusHours(6).toLocalDate());
                return pages;
            }
            Path f = FMLPaths.CONFIGDIR.get().resolve(file);
            try {
                if (!Files.exists(f)) Files.writeString(f, first);
                long s = Files.getLastModifiedTime(f).toMillis();
                LocalDate d = LocalDateTime.now().minusHours(6).toLocalDate();
                if (s == stamp && d.equals(day)) return pages;
                // (not readString: Notepad may save it in the old Windows letters, and that must not throw)
                pages = parse(new String(Files.readAllBytes(f), StandardCharsets.UTF_8), d);
                stamp = s;
                day = d;
                ClayArena.LOGGER.info("Clay Arena TV pages: {} from {}", pages.size(), file);
            } catch (Exception e) {
                ClayArena.LOGGER.warn("Clay Arena TV pages: can't read {}: {}", f, e.toString());
            }
            return pages;
        }
    }

    static List<Page> parse(String file, LocalDate today) {
        List<Page> out = new ArrayList<>();
        for (String raw : file.split("\\R")) {
            String l = raw.replace("\uFEFF", "").strip();
            if (l.isEmpty() || l.startsWith("#")) continue;
            if (l.startsWith("[") && l.endsWith("]")) {
                String t = l.substring(1, l.length() - 1).strip(), key = key(t, out);
                var m = java.util.regex.Pattern.compile("(.*?)\\s*(\\d{4}-\\d{2}-\\d{2})").matcher(t);
                if (m.matches()) t = m.group(2).equals(today.toString()) ? m.group(1) : OLD_NEWS;
                out.add(new Page(t, new ArrayList<>(), key));
                continue;
            }
            if (out.isEmpty()) out.add(new Page("CLAY ARENA", new ArrayList<>(), "first"));
            List<Line> lines = out.getLast().lines;
            if (lines.size() >= MOST_LINES) continue;
            int bar = l.indexOf('|');
            lines.add(bar < 0 ? new Line("", l) : new Line(l.substring(0, bar).strip(), l.substring(bar + 1).strip()));
        }
        out.removeIf(p -> p.lines.isEmpty());
        return List.copyOf(out);
    }
}
