package com.clayarena;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * Three test buttons: a hundred made-up chatters who chat, who chat and tap for power, or who chat, tap and send
 * the commands and command emotes. Never a gift. Pressing the same button again takes them away, another one switches over.
 * Everything goes in like real chat. They are the same hundred every time, are never saved, count in no record or leaderboard,
 * and pick up nothing a real viewer dropped (Match.notForCrowd).
 */
final class TestCrowd {
    static final String CHAT = "crowd_chat", TAPS = "crowd_taps", ALL = "crowd_all";
    static final List<String> BUTTONS = List.of(CHAT, TAPS, ALL);
    private static final String ID = "test:~";
    private static final String[] NAMES = {"Ava", "Kai", "Mia", "Leo", "Zoe", "Max", "Ivy", "Sam", "Nia", "Eli", "Ruby", "Finn", "Luna", "Owen", "Jade", "Theo", "Cleo", "Axel", "Nova", "Remy"};
    private static final String[] LOUD = {"LETS GOOOOO", "NO WAYYY", "THAT WAS INSANE!!!", "GET UP GET UP", "FINISH HIM", "WHAT A HIT!"};
    /** From a seat, half typed and half as the emote. No giving, grabbing, leaving or changing sides: those would take them out of the test. */
    private static final String[] SEAT = {"!dance", "!jump", "!wave", "!clap", "!cheer", "!walk", "!stand", "!sit", "!bread", "!dance robot", "!dance disco", "!dance moonwalk",
            "💃", "🦘", "👋", "👏", "🙌", "🚶", "🧍", "🪑", "🍞", "🤖", "🪩", "🌙", "🌪️", "🦵", "🎸", "🌀", "🍜", "🎊", "🤸"};
    /** More of the moves in a fight, besides TestPress.ORDERS. */
    private static final String[] MOVES = {"!block", "!dodge left", "!dodge right", "!jump attack", "!hold", "!run", "!hide", "!follow", "!come",
            "🛡️👆", "💥", "🪶", "🤛", "🤜", "✊", "🦘👊", "🧘", "🏃", "🥷", "👣", "📍", "⚔️"};

    private final Match m;
    private final Random random = new Random();
    private final List<String[]> people = new ArrayList<>();
    /** The tick each of them writes next. */
    private final List<Long> next = new ArrayList<>();
    /** The button that is on, null: none. */
    private String on;
    private int joined;
    private long until;
    /** Taken away, but still in a match: they go when it is over. */
    private boolean leaving;

    TestCrowd(Match m) { this.m = m; }

    static boolean is(String id) { return id != null && id.startsWith(ID); }

    boolean on() { return on != null || leaving; }

    String press(String id, long t) {
        if (id.equals(on)) return stop("100 chatters leave");
        if (people.isEmpty()) for (int i = 0; i < 100; i++) {
            String name = NAMES[i % NAMES.length] + (i / NAMES.length + 1) * 11;
            people.add(new String[]{ID + name, name});
        }
        if (on == null) {
            joined = 0;
            next.clear();
        }
        on = id;
        leaving = false;
        until = t + Math.max(1, m.config().testCrowdMinutes) * 1200L;
        String what = id.equals(CHAT) ? "100 chatters: chat only" : id.equals(TAPS) ? "100 chatters: chat and taps" : "100 chatters: chat, taps, commands and emotes";
        m.feed.add("TEST: " + what + " (press again to stop)", Feed.GOLD);
        return what;
    }

    private String stop(String said) {
        on = null;
        leaving = true;
        m.feed.add("TEST: " + said, Feed.GOLD);
        return said;
    }

    /** Everything was reset: they are gone with it. */
    void clear() {
        on = null;
        leaving = false;
    }

    void tick(long t) {
        if (on != null && t >= until) stop("time is up, 100 chatters leave");
        if (leaving && t % 20 == 0) leaving = m.crowdOut();
        if (on == null) return;
        if (joined < people.size() && t % 2 == 0) { // over the first ten seconds
            send(Station.join(people.get(joined++)));
            next.add(t + 20 + random.nextInt(100));
        }
        boolean taps = !on.equals(CHAT), orders = on.equals(ALL);
        double every = Math.max(1, m.config().testCrowdChatSeconds) * 20;
        for (int i = 0; i < next.size(); i++) {
            String[] who = people.get(i);
            if (t >= next.get(i)) {
                next.set(i, t + (long) (every * (0.4 + 1.2 * random.nextDouble())));
                send(Station.chat(who, orders && random.nextInt(100) < 65 ? order(who) : line(i)));
            }
            // taps come in bundles, as from TikTok: everybody at their own speed, with breaks
            if (taps && (t + i * 7L) % 40 == 0 && (t / 20 + i * 13L) % 30 < 12 + i % 13) send(Station.like(who, 2 + i % 6 * 3 + random.nextInt(4)));
        }
    }

    private void send(ViewerEvent e) { ClayArena.ingest().offer(e); }

    private String pick(String[] of) { return of[random.nextInt(of.length)]; }

    private String line(int i) {
        int r = random.nextInt(20);
        if (r < 2) return pick(LOUD);
        if (r < 5) return TestPress.emote(random);
        if (r < 7 && next.size() > 1) return "@" + people.get((i + 1 + random.nextInt(next.size() - 1)) % next.size())[1] + " lets go";
        return pick(Match.FULL_CHATS);
    }

    private String order(String[] who) {
        Viewers.Viewer v = m.viewers.get(who[0]);
        if (v == null) return "!wave";
        if (m.ex.on()) {
            if (!m.ex.running(v)) return random.nextInt(3) > 0 ? pick(SEAT) : random.nextBoolean() ? "!join" : "🚪";
            if (random.nextInt(12) == 0) return random.nextBoolean() ? "!extract" : "🚁";
        }
        if (m.fighting(v) < 0) return pick(SEAT);
        if (m.big() && random.nextInt(6) == 0 && !m.flags.here().isEmpty()) return (random.nextBoolean() ? "!run " : "") + m.flags.here().get(random.nextInt(m.flags.here().size())).name();
        return random.nextInt(4) == 0 ? pick(SEAT) : random.nextInt(3) == 0 ? pick(MOVES) : pick(TestPress.ORDERS);
    }
}
