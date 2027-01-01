package com.clayarena;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;

/**
 * Every viewer the stream has seen this session: their random material, donations, taps and place in the queue.
 * Queue order: donors first (largest total first), then everyone else by when they (re)joined the line.
 * A viewer who just fought rests until {@code restUntilMatch} matches have finished.
 */
public final class Viewers {
    public static final class Viewer {
        public final String id;
        public String name;
        public String material;
        /** They picked it themselves in the Discord app. */
        public boolean ownMaterial;
        /** Chosen in Discord (Look): particle shape of the aura, name tag color (null = default) and font (null = default). */
        public int auraShape;
        public Integer nameColor;
        public String nameFont;
        /** Red vs. Blue side picked in Discord: "red", "blue", or "" = random. */
        public String team = "";
        /** The voice picked in Discord, in small letters; "" = random. */
        public String voice = "";
        /** Stays in the stands for every match (SitOut). */
        public boolean sitOut;
        /** "!afk" / "!lurk": sits out, in the very back row (goes with sitOut; its seat: {@link CrowdMood.Mood#afk}). */
        public boolean afk;
        /** Where they are remembered (ViewerStore), null = nowhere yet; and their aura colour from there (RRGGBB). */
        public String saveKey;
        /** Saved things that cannot be read right now (their mod is gone or changed), as they were in the file: one {field: value} each. Goods writes them back untouched. */
        final List<com.google.gson.JsonObject> unread = new ArrayList<>();
        public int auraColor = ViewerStore.WHITE;
        public long diamonds;           // total donated this session (queue priority)
        /** The crew put them at this place of the pool (0 = the top; -1 = nobody did), until their next fight; better by themselves counts too. */
        public int pushed = -1;
        long pushedAt;                  // of two at one place the later one is first
        public long lineSeq;            // when they joined the line (re-set after resting)
        public int restUntilMatch;      // eligible again once this many matches have finished
        public int fights, wins;
        public double strength;         // next-attack strength from taps
        /** Likes from the last moments, fading out over BUILD_TICKS (server ticks). */
        private double recentTaps;
        private long tapsAt;
        private static final double BUILD_TICKS = 40;

        /** Likes just came in: their aura flares. */
        void building(double taps, long now) {
            recentTaps = recentTaps * fade(now) + taps;
            tapsAt = now;
        }

        /** How hard they build power right now, 0-1: about 0.2 at 1 like a second, 0.5 at 5, 1 from 30 on. */
        float building(long now) {
            double perSecond = recentTaps * fade(now) * 20 / BUILD_TICKS;
            return perSecond < 0.05 ? 0 : (float) Math.min(1, Math.log1p(perSecond) / Math.log(31));
        }

        private double fade(long now) { return Math.exp(-Math.max(0, now - tapsAt) / BUILD_TICKS); }
        public double bankedHealth;     // roses sent while waiting: extra health for the next fight
        /** Health their soldier walked out of its last fight with (kept until it dies; -1 = fresh). */
        public double carriedHealth = -1;
        /** Sent a Galaxy: their soldier has the Galaxy aura (and its buffs) until it dies. */
        public boolean galaxyAura;
        /** Wins in a row by the soldier now alive (victory aura); 0 when it dies. */
        public int streak;
        /** Who they fought last: not paired with them again straight away if anyone else can fight. */
        public String lastOpponent;
        /** The viewer they last @'d in chat, and when (callouts fight each other). */
        public String calloutId;
        public long calloutAt;
        /** Unfair matchups: times others @'d them, and every chat they sent this stream. */
        public int mentionsReceived, chatsTotal;
        /** Their chat personality: decides where in the stands they like to sit. */
        final CrowdMood.Mood mood = new CrowdMood.Mood();
        /** Matches finished when they joined the line (or last fought); -1 = not set yet. */
        public int waitFrom = -1;
        /** Matches finished right after their last fight (-1000 = never fought). */
        public int lastFoughtAt = -1000;
        /** Server tick until which the "just sent a gift" sparkle shows on their soldier. */
        public long giftGlowUntil;
        public int giftGlowCoins;
        public final List<ArenaConfig.Tier> bankedTiers = new ArrayList<>(); // gift tiers waiting for the next fight
        public UUID seat;               // their soldier in the stands, if seated
        public net.minecraft.world.item.ItemStack weapon = net.minecraft.world.item.ItemStack.EMPTY;
        /** Sticks this soldier has collected, its own included (Gear.stickFor turns them into a tier); back to 1 when it dies. */
        public int sticks = 1;
        /** Chestplate (Tiny Soldiers' own armor slot); the other pieces are worn in their vanilla slots. */
        public net.minecraft.world.item.ItemStack armor = net.minecraft.world.item.ItemStack.EMPTY;
        public net.minecraft.world.item.ItemStack helmet = net.minecraft.world.item.ItemStack.EMPTY;
        public net.minecraft.world.item.ItemStack legs = net.minecraft.world.item.ItemStack.EMPTY;
        public net.minecraft.world.item.ItemStack boots = net.minecraft.world.item.ItemStack.EMPTY;
        public net.minecraft.world.item.ItemStack shield = net.minecraft.world.item.ItemStack.EMPTY;
        /** Magic: their spell book (empty = none), scrolls waiting to be used once, and the next cast's tick. */
        public net.minecraft.world.item.ItemStack book = net.minecraft.world.item.ItemStack.EMPTY;
        public final List<net.minecraft.world.item.ItemStack> scrolls = new ArrayList<>();
        public long nextCast;
        /** Scrolls work once every fight: how many of them this fight has used. */
        public int scrollsUsed;
        /** One-use abilities (damage, guard, giant, unblockable): used once every fight, until the soldier dies. type -> effect */
        public final Map<String, ArenaConfig.Effect> kit = new LinkedHashMap<>();

        void addKit(String type, double amount, double seconds) {
            ArenaConfig.Effect old = kit.get(type);
            if (old != null) {
                amount = type.equals("unblockable") ? Math.min(1_000_000, old.amount + Math.round(amount)) : Math.max(old.amount, amount);
                seconds = Math.max(old.seconds, seconds);
            }
            kit.put(type, new ArenaConfig.Effect(type, amount, seconds));
        }
        /** Coins from 1-4 coin gifts (not roses): every 5 is an armor piece. */
        public long smallCoins;
        /** Power per tap is multiplied by this: every coin adds to it, up to x1000, until their soldier dies. */
        public double tapBoost = 1;
        /** This soldier already had its first-coin bonus. */
        public boolean firstBoost;
        /** Server tick of the last "powers up" line, so a pile of pieces is one line and not thirty. */
        long boostSaid = -1000;
        /** Max health from gifts, by the soldier now alive: drops as an Extra Health item. */
        public double giftHealth;
        /** Health from roses in this soldier's life. */
        public double roseHealth;
        /** Gift items the soldier carries but can't wear or use right now: they drop with it too. */
        public final List<net.minecraft.world.item.ItemStack> bag = new ArrayList<>();

        /** Extraction: found on the run that is on now. Theirs once they get out with it; a knockout drops it. */
        public final List<net.minecraft.world.item.ItemStack> found = new ArrayList<>();
        /** What the soldier wears while it has finds (null: just its own things): a copy, worked out again from both every time (Gear.outfit). Never saved, never dropped. */
        Viewer run;

        /** Keeps an item to drop on death (same items stack), however much there is already. */
        void keep(net.minecraft.world.item.ItemStack s) {
            if (s.isEmpty()) return;
            for (net.minecraft.world.item.ItemStack b : bag) {
                if (!net.minecraft.world.item.ItemStack.isSameItemSameComponents(b, s)) continue;
                int n = Math.min(s.getCount(), b.getMaxStackSize() - b.getCount());
                b.grow(n);
                if (n >= s.getCount()) return;
                s = s.copyWithCount(s.getCount() - n);
            }
            bag.add(s.copy());
        }
        public boolean away;            // got up and left the stands (back on their next event)
        public long chatPowerAt;        // their last chat that gave power (ms), other platforms only
        public long lastSeen;           // last event from them (ms)

        Viewer(String id, String name, String material) {
            this.id = id;
            this.name = name;
            this.material = material;
        }

        /** "youtube" or "twitch"; "" for TikTok and test viewers (see ViewerEvent.inside). */
        public String elsewhere() { return id.indexOf('/') > 0 ? id.substring(0, id.indexOf('/')) : ""; }

        /** The name to write down and show: the @name on TikTok, the shown name elsewhere (the id is only a number there). */
        public String handle() { return elsewhere().isEmpty() ? id : name; }

        public boolean donor() { return diamonds > 0; }

        /** Coins and likes per round (match number), for the queue: only the last 10 rounds count, cleared when they fight. */
        private final Map<Integer, Long> coinRounds = new java.util.HashMap<>(), likeRounds = new java.util.HashMap<>();

        /** Gift coins, likes and chats since their last fight: their rank in the pool. */
        public long lineCoins, lineLikes, lineChats, lineShares;
        /** When they last did what moves them up (ms): likes, shares, chats, gifts. The pool on the TV shows a symbol for each. */
        public final long[] boostAt = new long[4];
        public static final int LIKE = 0, SHARE = 1, CHAT = 2, GIFT = 3;

        /** One share per 10 s counts. */
        public void addShare() {
            long now = System.currentTimeMillis();
            if (now - boostAt[SHARE] < 10_000) return;
            boostAt[SHARE] = now;
            lineShares++;
        }

        /** Which of the four they did in the last so many ms, one bit each. */
        public int boosts(long within) {
            int bits = 0;
            long now = System.currentTimeMillis();
            for (int i = 0; i < 4; i++) if (now - boostAt[i] < within) bits |= 1 << i;
            return bits;
        }
        /** When they last left the stands (ms). */
        public long leftAt;

        public void addCoins(int round, long n) {
            if (n <= 0) return;
            coinRounds.merge(round, n, Long::sum);
            lineCoins += n;
            boostAt[GIFT] = System.currentTimeMillis();
        }

        public void addLikes(int round, long n) {
            if (n <= 0) return;
            likeRounds.merge(round, n, Long::sum);
            lineLikes += n;
            boostAt[LIKE] = System.currentTimeMillis();
        }

        /** Chat counts toward the queue (chatting heavily moves you up); one chat per 5 s counts. */
        private final Map<Integer, Long> chatRounds = new java.util.HashMap<>();
        private long lastChatCounted;

        public void addChat(int round) {
            long now = System.currentTimeMillis();
            if (now - lastChatCounted < 5000) return;
            lastChatCounted = now;
            chatRounds.merge(round, 1L, Long::sum);
            lineChats++;
            boostAt[CHAT] = now;
        }

        public long recentChats(int round) { return recent(chatRounds, round); }

        public long recentCoins(int round) { return recent(coinRounds, round); }

        public long recentLikes(int round) { return recent(likeRounds, round); }

        private static long recent(Map<Integer, Long> m, int round) {
            m.keySet().removeIf(r -> r <= round - 10);
            long s = 0;
            for (long x : m.values()) s += x;
            return s;
        }
    }

    private final Map<String, Viewer> byId = new LinkedHashMap<>();
    private long seq;
    private final Random random = new Random();

    public Viewer get(String id) { return byId.get(id); }

    public int size() { return byId.size(); }

    public java.util.Collection<Viewer> all() { return byId.values(); }

    /** Everyone, this viewer's own platform first: an "@name" that exists on two platforms means the one where it was written. */
    public List<Viewer> near(Viewer v) {
        List<Viewer> l = new ArrayList<>(byId.values());
        l.sort(Comparator.comparing((Viewer o) -> !o.elsewhere().equals(v.elsewhere())));
        return l;
    }

    /** The name to show: a TikTok name made only of characters that draw nothing (seen 12-31) becomes the @name. Elsewhere the id is only a number: left as it is. */
    static String shown(String id, String name) {
        if (id == null || id.isBlank() || id.indexOf('/') > 0) return name;
        boolean seen = name.codePoints().anyMatch(c -> switch (Character.getType(c)) {
            case Character.UNASSIGNED, Character.PRIVATE_USE, Character.SURROGATE, Character.CONTROL, Character.FORMAT, Character.SPACE_SEPARATOR, Character.LINE_SEPARATOR, Character.PARAGRAPH_SEPARATOR,
                    Character.NON_SPACING_MARK, Character.ENCLOSING_MARK, Character.COMBINING_SPACING_MARK -> false;
            default -> c != 0x3164 && c != 0x115F && c != 0x1160 && c != 0xFFA0 && c != 0x2800; // letters by the book, but blank: Hangul fillers, empty Braille
        });
        return seen ? name : id;
    }

    /** Finds or registers a viewer; a new one gets a random material and a place at the back of the line. */
    public Viewer join(String id, String name, List<String> materials) {
        Viewer v = byId.get(id);
        if (v != null) {
            if (name != null && !name.isBlank()) v.name = shown(id, name);
            return v;
        }
        String mat = materials.isEmpty() ? "stone" : materials.get(random.nextInt(materials.size()));
        v = new Viewer(id, name == null || name.isBlank() ? id : shown(id, name), mat);
        v.lineSeq = ++seq;
        byId.put(id, v);
        return v;
    }

    /** One chat counts as this many likes in the pool, one match of waiting as this many. */
    public long chatWorth = 100, waitWorth = 500;
    /** One share counts as this many likes. */
    public long shareWorth = 300;

    /** Likes, chats and waiting since the last fight, in likes. */
    public long points(Viewer v, int matchesFinished) {
        return v.lineLikes + chatWorth * v.lineChats + shareWorth * v.lineShares + waitWorth * Math.max(0, matchesFinished - Math.max(0, v.waitFrom));
    }

    /**
     * The pool: everyone here who may fight, best first. Most gift coins since their last fight, then likes,
     * chats and matches waited together, then whoever came first.
     */
    public List<Viewer> queue(int matchesFinished, String... exclude) {
        java.util.Set<String> out = java.util.Set.of(java.util.Arrays.stream(exclude).distinct().toArray(String[]::new));
        List<Viewer> q = new ArrayList<>();
        for (Viewer v : byId.values()) {
            if (v.restUntilMatch > matchesFinished || v.away || v.sitOut || out.contains(v.id)) continue;
            if (v.waitFrom < 0) v.waitFrom = matchesFinished;
            q.add(v);
        }
        q.sort(Comparator.comparingLong((Viewer v) -> -v.lineCoins).thenComparingLong(v -> -points(v, matchesFinished)).thenComparingLong(v -> v.lineSeq));
        return pushed(q);
    }

    /** Whoever the crew moved goes to their place, everybody else keeps their order around them. */
    private static List<Viewer> pushed(List<Viewer> q) {
        List<Viewer> up = new ArrayList<>();
        for (int i = 0; i < q.size(); i++) if (q.get(i).pushed >= 0 && q.get(i).pushed < i) up.add(q.get(i));
        if (up.isEmpty()) return q;
        up.sort(Comparator.comparingInt((Viewer v) -> v.pushed).thenComparingLong(v -> -v.pushedAt));
        q.removeAll(up);
        int next = 0;
        for (Viewer v : up) {
            next = Math.min(q.size(), Math.max(next, v.pushed));
            q.add(next++, v);
        }
        return q;
    }

    /** The crew moves them there. Nothing of theirs or anybody else's changes, only the order. */
    void push(Viewer v, int place) {
        v.pushed = place;
        v.pushedAt = ++pushes;
    }

    private long pushes;

    public List<Viewer> resting(int matchesFinished) {
        List<Viewer> r = new ArrayList<>();
        for (Viewer v : byId.values()) if (v.restUntilMatch > matchesFinished) r.add(v);
        return r;
    }

    /** After a match: rest, then back of the line (donors still sort ahead by their total). */
    public void rest(Viewer v, int matchesFinished, int restMatches) {
        v.restUntilMatch = matchesFinished + restMatches;
        v.pushed = -1;
        v.lineSeq = ++seq; // fresh place at the back of the line
        v.waitFrom = matchesFinished;
        v.lastFoughtAt = matchesFinished;
        v.lineCoins = v.lineLikes = v.lineChats = v.lineShares = 0;
        v.coinRounds.clear(); // their queue score starts over after every fight
        v.likeRounds.clear();
        v.chatRounds.clear();
    }

    public void clear() {
        byId.clear();
        seq = 0;
    }
}
