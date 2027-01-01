package com.clayarena;

import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.protocol.game.ClientboundSetActionBarTextPacket;
import net.minecraft.network.protocol.game.ClientboundSetSubtitleTextPacket;
import net.minecraft.network.protocol.game.ClientboundSetTitleTextPacket;
import net.minecraft.network.protocol.game.ClientboundSetTitlesAnimationPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerBossEvent;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.BossEvent;

/** Vanilla UI only: a status bar (phase, timer, next in line), one health bar per fighter, titles, the feed in chat. */
public final class Hud {
    private final ServerBossEvent status = new ServerBossEvent(Component.literal("Clay Arena"), BossEvent.BossBarColor.YELLOW, BossEvent.BossBarOverlay.PROGRESS);
    /** Words with this in their style are drawn in the arena's own text style by the client (client/ArenaText). */
    public static final String MARK = "clayarena:style";
    public boolean chatFeed = true;
    private int ticks;

    private static MutableComponent ours(MutableComponent c) { return c.withStyle(s -> s.withInsertion(MARK)); }

    private void say(MutableComponent c) { status.setName(ours(c)); }

    private Match match;

    /** Only who is at the arena gets its words on the screen: so far from the edge of the fighting floor, and so far under it. */
    private static boolean near(ServerPlayer p, Match m, double far, double under) {
        net.minecraft.world.phys.Vec3 c = m == null ? null : m.center();
        if (c == null) return true;
        return p.level() == m.level() && at(p, c, m.radius(), far, ClayArena.isCamera(p) ? 1000 : under); // the streamer keeps them in the rooms below
    }

    static boolean at(ServerPlayer p, net.minecraft.world.phys.Vec3 c, double radius, double far, double under) {
        if (c == null) return false;
        double x = p.getX() - c.x, z = p.getZ() - c.z, r = radius + far;
        return x * x + z * z < r * r && p.getY() > c.y - under;
    }

    /** Is everybody on the server at the arena or in the rooms under it? One player alone always counts as here. */
    boolean allHere(Match m) {
        var all = m.level().getServer().getPlayerList().getPlayers();
        if (all.size() > 1) for (ServerPlayer p : all) if (!near(p, m, 60, 1000)) return false;
        return true;
    }

    /** Who reads along in the chat: the host, and whoever is at the arena or in the rooms under it. */
    private static boolean reads(ServerPlayer p, Match m) { return m.config().feedEverywhere || ClayArena.isCamera(p) || near(p, m, 60, 1000); }

    public void update(Match m) {
        match = m;
        if (++ticks % 4 != 0) return;
        MinecraftServer server = m.level().getServer();
        for (ServerBossEvent b : new ServerBossEvent[]{status}) {
            for (ServerPlayer p : server.getPlayerList().getPlayers()) {
                if (near(p, m, 60, 1000)) b.addPlayer(p);
                else b.removePlayer(p);
            }
        }
        ArenaConfig cfg = m.config();
        String next = "Next: " + m.queueLine(2);
        switch (m.phase) {
            case IDLE -> {
                say(Component.literal(m.layout() == null ? "Clay Arena: stand where the arena goes and run /arena setup"
                        : "Waiting for 2 viewers (" + m.queueSize() + " in line, " + m.seated() + " watching)  |  " + next).withStyle(ChatFormatting.GOLD));
                status.setProgress(1f);
                long left = m.breakLeft();
                if (left > 0 && m.layout() != null) {
                    String mode = m.nextMode();
                    boolean pause = m.pauseLeft() > 0;
                    if (pause) mode = "";
                    say(Component.literal(String.format(pause ? "INTERMISSION %d:%02d" : "NEXT MATCH IN %d:%02d", left / 60, left % 60) + (mode.isEmpty() ? "" : "  |  " + mode) + "  |  " + next).withStyle(ChatFormatting.GOLD));
                    status.setProgress(Math.min(1f, left / (float) Math.max(1, cfg.intermissionSeconds)));
                }
            }
            case INTRO -> {
                say(Component.literal("Match " + (m.finished + 1) + " starts in " + m.secondsLeft() + "s  |  tap to power up your next hit!").withStyle(ChatFormatting.YELLOW));
                status.setProgress(1f);
            }
            case FIGHT -> {
                long left = m.secondsLeft();
                String king = m.kingLine();
                if (king != null) {
                    say(Component.literal(king).withStyle(ChatFormatting.GOLD));
                    status.setProgress(Math.max(0f, Math.min(1f, left / (float) Math.max(1, m.clockLength()))));
                    break;
                }
                say(Component.literal(String.format("MATCH %d  %d:%02d  |  %s", m.finished + 1, left / 60, left % 60, next)).withStyle(ChatFormatting.WHITE));
                status.setProgress(Math.max(0f, Math.min(1f, left / (float) Math.max(1, cfg.matchSeconds))));
            }
            case RESULTS -> {
                String w = m.kingFight() && m.winner == 1 ? "CHAT (the king has fallen)" : m.winner >= 0 && m.fighters[m.winner] != null ? m.fighters[m.winner].name : "?";
                say(Component.literal("WINNER: " + w + "  |  " + next).withStyle(ChatFormatting.GOLD));
                status.setProgress(1f);
            }
        }
        String party = m.party.line();
        if (party != null) say(Component.literal(party).withStyle(ChatFormatting.GOLD));
        if (chatFeed) {
            for (Feed.Line l : m.feed.drain()) {
                Component c = Component.literal("[Arena] ").withStyle(ChatFormatting.DARK_GRAY).append(colored(l.text(), l.color()));
                for (ServerPlayer p : server.getPlayerList().getPlayers()) {
                    if (reads(p, m)) p.sendSystemMessage(c);
                    if (near(p, m, 30, 3)) p.connection.send(new ClientboundSetActionBarTextPacket(ours(colored(l.text(), l.color()))));
                }
            }
        } else {
            m.feed.drain();
        }
    }

    private void bar(Match m, int side, ServerBossEvent bar) {
        ChatFormatting color = side == 0 ? ChatFormatting.RED : ChatFormatting.BLUE;
        Viewers.Viewer v = m.fighters[side];
        if (v == null || m.duel == null) {
            bar.setName(Component.literal(Match.SIDE_NAMES[side] + ": waiting").withStyle(color));
            bar.setProgress(0f);
            return;
        }
        Duel.Fighter f = m.duel.f[side];
        long tick = m.level().getServer().getTickCount();
        MutableComponent name = Component.literal(v.name).withStyle(color, ChatFormatting.BOLD)
                .append(Component.literal(" (" + v.material.replace('_', ' ') + ")").withStyle(ChatFormatting.GRAY))
                ;
        if (v.strength >= 1) name.append(Component.literal("  NEXT HIT +" + Num.big(v.strength)).withStyle(ChatFormatting.GOLD));
        if (tick < f.damageUntil) name.append(Component.literal(String.format("  DMG x%.1f", f.damageMult)).withStyle(ChatFormatting.GOLD));
        if (tick < f.guardUntil) name.append(Component.literal("  GUARD+").withStyle(ChatFormatting.GREEN));
        if (f.unblockable > 0) name.append(Component.literal("  UNBLOCKABLE x" + f.unblockable).withStyle(ChatFormatting.LIGHT_PURPLE));
        name.append(Component.literal("  " + f.hits + " hits / " + f.blocks + " blocks / " + f.parries + " parries").withStyle(ChatFormatting.DARK_GRAY));
        bar.setName(name);
        bar.setProgress((float) Math.max(0, Math.min(1, f.health / f.maxHealth)));
    }

    private static MutableComponent colored(String text, int color) {
        ChatFormatting f = switch (color) {
            case Feed.RED -> ChatFormatting.RED;
            case Feed.BLUE -> ChatFormatting.BLUE;
            case Feed.GOLD -> ChatFormatting.GOLD;
            default -> ChatFormatting.WHITE;
        };
        return Component.literal(text).withStyle(f);
    }

    /** "A vs B": the first in red, the other in blue. Anything else: a title keeps no color (the client gives it moving gold), a line under one is white. */
    private static Component versus(String s, boolean title) {
        String gap = s.contains("  vs  ") ? "  vs  " : " vs ";
        int at = s.indexOf(gap);
        if (at < 0 || s.startsWith("EVERYONE")) return ours(title ? Component.literal(s) : Component.literal(s).withStyle(ChatFormatting.WHITE));
        return ours(Component.empty().append(Component.literal(s.substring(0, at)).withStyle(ChatFormatting.RED))
                .append(Component.literal(gap).withStyle(ChatFormatting.YELLOW)).append(Component.literal(s.substring(at + gap.length())).withStyle(ChatFormatting.BLUE)));
    }

    public void title(MinecraftServer server, String main, String sub) {
        for (ServerPlayer p : server.getPlayerList().getPlayers()) {
            if (!near(p, match, 30, 3)) continue;
            p.connection.send(new ClientboundSetTitlesAnimationPacket(5, 40, 10));
            p.connection.send(new ClientboundSetSubtitleTextPacket(versus(sub, false)));
            p.connection.send(new ClientboundSetTitleTextPacket(versus(main, true)));
        }
    }

    public void hideAll() {
        status.removeAllPlayers();
    }
}
