package com.clayarena;

import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.Mob;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

/** Tells clients that a fighter is holding its sword across its body (parry / block without a shield). */
public final class GuardNet {
    private GuardNet() {}

    public record Guard(int entity, int ticks, int dir) implements CustomPacketPayload {
        public static final Type<Guard> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(ClayArena.MODID, "guard"));
        public static final StreamCodec<ByteBuf, Guard> CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, Guard::entity, ByteBufCodecs.VAR_INT, Guard::ticks, ByteBufCodecs.VAR_INT, Guard::dir, Guard::new);

        @Override
        public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    /** A viewer's TikTok chat, shown in a bubble over their soldier for some ticks; falls: emotes that went through as a command. */
    public record Bubble(int entity, String text, int ticks, boolean falls, boolean edge) implements CustomPacketPayload {
        public static final Type<Bubble> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(ClayArena.MODID, "bubble"));
        public static final StreamCodec<ByteBuf, Bubble> CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, Bubble::entity, ByteBufCodecs.stringUtf8(512), Bubble::text, ByteBufCodecs.VAR_INT, Bubble::ticks, ByteBufCodecs.BOOL, Bubble::falls, ByteBufCodecs.BOOL, Bubble::edge, Bubble::new);

        @Override
        public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    /** What a viewer says, for their soldier to mumble (client.Voices); seed: from their permanent id; picked: the voice they chose in Discord (Throat.Style), empty = one of the five by their seed. entity below 0: a figure of the crowd. */
    public record Voice(int entity, int seed, String picked, String text) implements CustomPacketPayload {
        public static final Type<Voice> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(ClayArena.MODID, "voice"));
        public static final StreamCodec<ByteBuf, Voice> CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, Voice::entity, ByteBufCodecs.INT, Voice::seed, ByteBufCodecs.stringUtf8(32), Voice::picked, ByteBufCodecs.stringUtf8(512), Voice::text, Voice::new);

        @Override
        public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    /** The same for a soldier everybody is looking at: a fighter, or whoever is on the screens. They are heard first, from anywhere. */
    public record VoiceFirst(int entity, int seed, String picked, String text) implements CustomPacketPayload {
        public static final Type<VoiceFirst> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(ClayArena.MODID, "voice_first"));
        public static final StreamCodec<ByteBuf, VoiceFirst> CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, VoiceFirst::entity, ByteBufCodecs.INT, VoiceFirst::seed, ByteBufCodecs.stringUtf8(32), VoiceFirst::picked, ByteBufCodecs.stringUtf8(512), VoiceFirst::text, VoiceFirst::new);

        @Override
        public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    /** A fighter's health share (0..1, -1 = no bar), its foe (for the side of the screen) and the bar's opacity. */
    public record Health(int entity, float ratio, int foe, float alpha) implements CustomPacketPayload {
        public static final Type<Health> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(ClayArena.MODID, "health"));
        public static final StreamCodec<ByteBuf, Health> CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, Health::entity, ByteBufCodecs.FLOAT, Health::ratio, ByteBufCodecs.VAR_INT, Health::foe,
                ByteBufCodecs.FLOAT, Health::alpha, Health::new);

        @Override
        public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    /** A blow landed on this body part (Duel.Part ordinal); crit 1 = a critical hit. Lights the hit indicator. */
    public record Hit(int entity, int part, int crit) implements CustomPacketPayload {
        public static final Type<Hit> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(ClayArena.MODID, "hit"));
        public static final StreamCodec<ByteBuf, Hit> CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, Hit::entity, ByteBufCodecs.VAR_INT, Hit::part, ByteBufCodecs.VAR_INT, Hit::crit, Hit::new);

        @Override
        public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    /** Epic Fight: this body part gives way for some ticks (see EpicFightImpl.Flinch). */
    public record Flinch(int entity, int part, int ticks, float way, float strength) implements CustomPacketPayload {
        public static final Type<Flinch> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(ClayArena.MODID, "flinch"));
        public static final StreamCodec<ByteBuf, Flinch> CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, Flinch::entity, ByteBufCodecs.VAR_INT, Flinch::part, ByteBufCodecs.VAR_INT, Flinch::ticks,
                ByteBufCodecs.FLOAT, Flinch::way, ByteBufCodecs.FLOAT, Flinch::strength, Flinch::new);

        @Override
        public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    /** Epic Fight: the blade stops at this moment of its swing for some ticks (at >= 0), or the hand goes up for a spell (at < 0). */
    public record Pose(int entity, float at, int ticks) implements CustomPacketPayload {
        public static final Type<Pose> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(ClayArena.MODID, "pose"));
        public static final StreamCodec<ByteBuf, Pose> CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, Pose::entity, ByteBufCodecs.FLOAT, Pose::at, ByteBufCodecs.VAR_INT, Pose::ticks, Pose::new);

        @Override
        public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    public static void pose(Mob mob, float at, int ticks) {
        try {
            PacketDistributor.sendToPlayersTrackingEntity(mob, new Pose(mob.getId(), at, ticks));
        } catch (RuntimeException ignored) { }
    }

    public static void flinch(Mob mob, int part, int ticks, float way, float strength) {
        try {
            PacketDistributor.sendToPlayersTrackingEntity(mob, new Flinch(mob.getId(), part, ticks, way, strength));
        } catch (RuntimeException ignored) { }
    }

    /** The round clock for the arena TVs: Match.Phase ordinal and seconds left in it. */
    public record TvClock(int phase, int seconds, String red, String blue, String winner, String mode) implements CustomPacketPayload {
        public static final Type<TvClock> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(ClayArena.MODID, "tv_clock"));
        public static final StreamCodec<ByteBuf, TvClock> CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, TvClock::phase, ByteBufCodecs.VAR_INT, TvClock::seconds,
                ByteBufCodecs.STRING_UTF8, TvClock::red, ByteBufCodecs.STRING_UTF8, TvClock::blue,
                ByteBufCodecs.STRING_UTF8, TvClock::winner, ByteBufCodecs.STRING_UTF8, TvClock::mode, TvClock::new);

        @Override
        public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    /** The TVs' picture is split in two: the names under its halves (stacked: one above the other, left is who is on top). */
    public record TvSplit(boolean on, boolean stacked, String left, String right) implements CustomPacketPayload {
        public static final Type<TvSplit> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(ClayArena.MODID, "tv_split"));
        public static final StreamCodec<ByteBuf, TvSplit> CODEC = StreamCodec.composite(
                ByteBufCodecs.BOOL, TvSplit::on, ByteBufCodecs.BOOL, TvSplit::stacked, ByteBufCodecs.STRING_UTF8, TvSplit::left, ByteBufCodecs.STRING_UTF8, TvSplit::right, TvSplit::new);

        @Override
        public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    /** The drop party for the TVs: DropParty.Stage ordinal (0 = none), seconds left in it, its places, and if a place's name in the chat sends you there. */
    public record TvParty(int stage, int seconds, String places, boolean named) implements CustomPacketPayload {
        public static final Type<TvParty> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(ClayArena.MODID, "tv_party"));
        public static final StreamCodec<ByteBuf, TvParty> CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, TvParty::stage, ByteBufCodecs.VAR_INT, TvParty::seconds,
                ByteBufCodecs.stringUtf8(512), TvParty::places, ByteBufCodecs.BOOL, TvParty::named, TvParty::new);

        @Override
        public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    /** The pages of the news TV and the how-to-play TV, as the server's files have them. */
    public record TvText(String ads, String howto) implements CustomPacketPayload {
        public static final Type<TvText> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(ClayArena.MODID, "tv_text"));
        public static final StreamCodec<ByteBuf, TvText> CODEC = StreamCodec.composite(
                ByteBufCodecs.stringUtf8(32_000), TvText::ads, ByteBufCodecs.stringUtf8(32_000), TvText::howto, TvText::new);

        @Override
        public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    /** A gift for the arena TVs: who sent it, which gift, how many, and its picture (https, may be empty). */
    public record TvGift(String name, String gift, int count, String image, int coins) implements CustomPacketPayload {
        public static final Type<TvGift> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(ClayArena.MODID, "tv_gift"));
        public static final StreamCodec<ByteBuf, TvGift> CODEC = StreamCodec.composite(
                ByteBufCodecs.stringUtf8(64), TvGift::name, ByteBufCodecs.stringUtf8(64), TvGift::gift, ByteBufCodecs.VAR_INT, TvGift::count,
                ByteBufCodecs.stringUtf8(640), TvGift::image, ByteBufCodecs.VAR_INT, TvGift::coins, TvGift::new);

        @Override
        public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    /** The queue TVs (diamond block touching the TV): the fight card, two names per fight, who won each, and the pool in order. */
    public record TvQueue(java.util.List<String> card, boolean live, String won, String event, String grudges, java.util.List<String> pool) implements CustomPacketPayload {
        public static final Type<TvQueue> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(ClayArena.MODID, "tv_queue"));
        public static final StreamCodec<ByteBuf, TvQueue> CODEC = StreamCodec.composite(
                ByteBufCodecs.stringUtf8(512).apply(ByteBufCodecs.list(40)), TvQueue::card,
                ByteBufCodecs.BOOL, TvQueue::live,
                ByteBufCodecs.stringUtf8(40), TvQueue::won,
                ByteBufCodecs.stringUtf8(40), TvQueue::event,
                ByteBufCodecs.stringUtf8(40), TvQueue::grudges,
                ByteBufCodecs.stringUtf8(64).apply(ByteBufCodecs.list(100)), TvQueue::pool, TvQueue::new);

        @Override
        public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    /** The leaderboard TVs (gold block touching the TV): name, wins, losses per place; title, leader, amount per fun stat. */
    public record TvBoard(java.util.List<String> wins, java.util.List<String> stats) implements CustomPacketPayload {
        public static final Type<TvBoard> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(ClayArena.MODID, "tv_board"));
        public static final StreamCodec<ByteBuf, TvBoard> CODEC = StreamCodec.composite(
                ByteBufCodecs.stringUtf8(64).apply(ByteBufCodecs.list(60)), TvBoard::wins,
                ByteBufCodecs.stringUtf8(64).apply(ByteBufCodecs.list(60)), TvBoard::stats, TvBoard::new);

        @Override
        public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    /** The like tracker TVs (pink concrete touching the TV): likes that count, the record to beat and if that is a rounded number, and the drop party's meter: likes since the last mark, likes from mark to mark (0: none). */
    public record TvLikes(long total, long goal, boolean about, long party, long step) implements CustomPacketPayload {
        public static final Type<TvLikes> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(ClayArena.MODID, "tv_likes"));
        public static final StreamCodec<ByteBuf, TvLikes> CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_LONG, TvLikes::total, ByteBufCodecs.VAR_LONG, TvLikes::goal, ByteBufCodecs.BOOL, TvLikes::about,
                ByteBufCodecs.VAR_LONG, TvLikes::party, ByteBufCodecs.VAR_LONG, TvLikes::step, TvLikes::new);

        @Override
        public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    public static void tvLikes(long total, long goal, boolean about, long party, long step) {
        try {
            PacketDistributor.sendToAllPlayers(new TvLikes(total, goal, about, party, step));
        } catch (RuntimeException ignored) { }
    }

    /** Red vs Blue: whose soldiers (entity ids) are on which side, for the coloured rings under them. Both empty: no teams. */
    public record Teams(java.util.List<Integer> red, java.util.List<Integer> blue) implements CustomPacketPayload {
        public static final Type<Teams> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(ClayArena.MODID, "teams"));
        public static final StreamCodec<ByteBuf, Teams> CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT.apply(ByteBufCodecs.list(2000)), Teams::red, ByteBufCodecs.VAR_INT.apply(ByteBufCodecs.list(2000)), Teams::blue, Teams::new);

        @Override
        public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    public static void teams(java.util.List<Integer> red, java.util.List<Integer> blue) {
        try {
            PacketDistributor.sendToAllPlayers(new Teams(red, blue));
        } catch (RuntimeException e) {
            ClayArena.LOGGER.debug("Clay Arena: no team rings", e);
        }
    }

    /** A test chat from Chats Flotantes 3D on the host's client: it becomes an arena viewer's chat. */
    public record ClientChat(String user, String text) implements CustomPacketPayload {
        public static final Type<ClientChat> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(ClayArena.MODID, "client_chat"));
        public static final StreamCodec<ByteBuf, ClientChat> CODEC = StreamCodec.composite(
                ByteBufCodecs.stringUtf8(64), ClientChat::user, ByteBufCodecs.stringUtf8(512), ClientChat::text, ClientChat::new);

        @Override
        public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    public static void register(RegisterPayloadHandlersEvent e) {
        var r = e.registrar("1").optional();
        r.playToServer(ClientChat.TYPE, ClientChat.CODEC, (p, ctx) -> ctx.enqueueWork(() -> {
            if (!(ctx.player() instanceof net.minecraft.server.level.ServerPlayer sp)) return;
            var server = sp.getServer();
            if (server == null || !(server.isSingleplayerOwner(sp.getGameProfile()) || sp.hasPermissions(2))) return;
            Match m = ClayArena.match();
            if (m == null || p.user().isBlank() || p.text().isBlank()) return;
            String name = p.user().replaceAll("[^A-Za-z0-9_.]", "");
            if (name.isEmpty()) name = "Tester";
            m.handle(new ViewerEvent("chat", "float:" + name, name, 1, null, 0, p.text(), null));
        }));
        r.playToClient(Guard.TYPE, Guard.CODEC,
                (p, ctx) -> ctx.enqueueWork(() -> com.clayarena.client.ClayArenaClient.guard(p.entity(), p.ticks(), p.dir())));
        r.playToClient(Health.TYPE, Health.CODEC,
                (p, ctx) -> ctx.enqueueWork(() -> com.clayarena.client.HealthBarsClient.set(p.entity(), p.ratio(), p.foe(), p.alpha())));
        r.playToClient(Hit.TYPE, Hit.CODEC,
                (p, ctx) -> ctx.enqueueWork(() -> com.clayarena.client.HealthBarsClient.hit(p.entity(), p.part(), p.crit())));
        r.playToClient(Flinch.TYPE, Flinch.CODEC, (p, ctx) -> ctx.enqueueWork(() -> {
            if (EpicFight.installed() && ctx.player().level().getEntity(p.entity()) instanceof Mob m) EpicFightImpl.flinch(m, p.part(), p.ticks(), p.way(), p.strength());
        }));
        r.playToClient(Pose.TYPE, Pose.CODEC, (p, ctx) -> ctx.enqueueWork(() -> {
            if (EpicFight.installed() && ctx.player().level().getEntity(p.entity()) instanceof Mob m) EpicFightImpl.pose(m, p.at(), p.ticks());
        }));
        r.playToClient(TvClock.TYPE, TvClock.CODEC,
                (p, ctx) -> ctx.enqueueWork(() -> com.clayarena.client.ArenaTvClient.clock(p.phase(), p.seconds(), p.red(), p.blue(), p.winner(), p.mode())));
        r.playToClient(TvSplit.TYPE, TvSplit.CODEC,
                (p, ctx) -> ctx.enqueueWork(() -> com.clayarena.client.ArenaTvClient.split(p.on(), p.stacked(), p.left(), p.right())));
        r.playToClient(TvParty.TYPE, TvParty.CODEC,
                (p, ctx) -> ctx.enqueueWork(() -> com.clayarena.client.PartyTv.set(p.stage(), p.seconds(), p.places(), p.named())));
        r.playToClient(TvText.TYPE, TvText.CODEC,
                (p, ctx) -> ctx.enqueueWork(() -> com.clayarena.client.TvAds.fromServer(p.ads(), p.howto())));
        r.playToClient(TvGift.TYPE, TvGift.CODEC,
                (p, ctx) -> ctx.enqueueWork(() -> com.clayarena.client.ArenaTvClient.gift(p.name(), p.gift(), p.count(), p.image(), p.coins())));
        r.playToClient(TvQueue.TYPE, TvQueue.CODEC,
                (p, ctx) -> ctx.enqueueWork(() -> com.clayarena.client.ArenaTvClient.queue(p.card(), p.live(), p.won(), p.event(), p.grudges(), p.pool())));
        r.playToClient(TvBoard.TYPE, TvBoard.CODEC,
                (p, ctx) -> ctx.enqueueWork(() -> com.clayarena.client.ArenaTvClient.board(p.wins(), p.stats())));
        r.playToClient(TvLikes.TYPE, TvLikes.CODEC,
                (p, ctx) -> ctx.enqueueWork(() -> com.clayarena.client.LikeTv.set(p.total(), p.goal(), p.about(), p.party(), p.step())));
        r.playToClient(Teams.TYPE, Teams.CODEC,
                (p, ctx) -> ctx.enqueueWork(() -> com.clayarena.client.TeamRings.set(p.red(), p.blue())));
        r.playToClient(Voice.TYPE, Voice.CODEC,
                (p, ctx) -> ctx.enqueueWork(() -> com.clayarena.client.Voices.say(p.entity(), p.seed(), p.picked(), p.text(), false)));
        r.playToClient(VoiceFirst.TYPE, VoiceFirst.CODEC,
                (p, ctx) -> ctx.enqueueWork(() -> com.clayarena.client.Voices.say(p.entity(), p.seed(), p.picked(), p.text(), true)));
        r.playToClient(Bubble.TYPE, Bubble.CODEC,
                (p, ctx) -> ctx.enqueueWork(() -> com.clayarena.client.ChatBubbles.add(p.entity(), p.text(), p.ticks(), p.falls(), p.edge())));
    }

    public static void health(Mob mob, float ratio, int foe, float alpha) {
        try {
            PacketDistributor.sendToPlayersTrackingEntity(mob, new Health(mob.getId(), ratio, foe, alpha));
        } catch (RuntimeException ignored) { }
    }

    public static void hit(Mob mob, int part, int crit) {
        try {
            PacketDistributor.sendToPlayersTrackingEntity(mob, new Hit(mob.getId(), part, crit));
        } catch (RuntimeException ignored) { }
    }

    /** winner: "0" or "1" (red, blue) and the name, or empty; mode: of the coming match. */
    public static void tvClock(int phase, int seconds, String red, String blue, String winner, String mode) {
        try {
            PacketDistributor.sendToAllPlayers(new TvClock(phase, Math.max(0, seconds), cut(red == null ? "" : red, 64), cut(blue == null ? "" : blue, 64), cut(winner, 65), cut(mode, 64)));
        } catch (RuntimeException ignored) { }
    }

    public static void tvSplit(boolean on, boolean stacked, String left, String right) {
        try {
            PacketDistributor.sendToAllPlayers(new TvSplit(on, stacked, cut(left, stacked ? 240 : 64), cut(right, 64)));
        } catch (RuntimeException ignored) { }
    }

    public static void tvParty(int stage, int seconds, String places, boolean named) {
        try {
            PacketDistributor.sendToAllPlayers(new TvParty(stage, Math.max(0, seconds), cut(places, 512), named));
        } catch (RuntimeException ignored) { }
    }

    public static void tvGift(String name, String gift, int count, String image, int coins) {
        try {
            PacketDistributor.sendToAllPlayers(new TvGift(cut(name, 64), cut(gift == null ? "a gift" : gift, 64), Math.max(1, count),
                    image == null ? "" : cut(image, 640), Math.max(0, coins)));
        } catch (RuntimeException ignored) { }
    }

    public static void tvQueue(java.util.List<String> card, boolean live, String won, String event, String grudges, java.util.List<String> pool) {
        try {
            PacketDistributor.sendToAllPlayers(new TvQueue(names(card, 40), live, won, event, grudges, names(pool, 100)));
        } catch (RuntimeException ignored) { }
    }

    public static void tvBoard(java.util.List<String> wins, java.util.List<String> stats) {
        try {
            PacketDistributor.sendToAllPlayers(new TvBoard(names(wins, 60), names(stats, 60)));
        } catch (RuntimeException ignored) { }
    }

    private static java.util.List<String> names(java.util.List<String> from, int most) {
        java.util.List<String> l = new java.util.ArrayList<>();
        for (String n : from) if (l.size() < most) l.add(cut(n == null ? "?" : n, 64));
        return l;
    }

    private static String cut(String s, int n) {
        return s == null ? "" : s.length() > n ? s.substring(0, n) : s;
    }

    /** mob null: a figure of the crowd, which everybody knows by its number; 0 = nobody can see it. */
    public static void voice(Mob mob, int entity, String who, String picked, String text, boolean first) {
        if (entity == 0) return;
        CustomPacketPayload v = first ? new VoiceFirst(entity, who.hashCode(), cut(picked, 32), cut(text, 160)) : new Voice(entity, who.hashCode(), cut(picked, 32), cut(text, 160));
        try {
            if (mob != null) PacketDistributor.sendToPlayersTrackingEntity(mob, v);
            else PacketDistributor.sendToAllPlayers(v);
        } catch (RuntimeException ignored) { }
    }

    public static void bubble(Mob mob, String text, int ticks, boolean falls) { bubble(mob, text, ticks, falls, falls); }

    /** edge: a command's emote, drawn at the soldier's outer side, away from whoever stands next to it. */
    public static void bubble(Mob mob, String text, int ticks, boolean falls, boolean edge) {
        try {
            PacketDistributor.sendToPlayersTrackingEntity(mob, new Bubble(mob.getId(), text, Math.max(20, ticks), falls, edge));
        } catch (RuntimeException ignored) { }
    }

    /** Sword across the body for this many ticks (0 = drop it). */
    /** dir: Duel.Dir ordinal (LEFT, RIGHT, TOP = center) the guard covers. */
    public static void send(Mob mob, int ticks, int dir) {
        if (EpicFight.on()) EpicFight.guard(mob, ticks, dir);
        try {
            PacketDistributor.sendToPlayersTrackingEntity(mob, new Guard(mob.getId(), Math.max(0, ticks), dir));
        } catch (RuntimeException ignored) { }
    }
}
