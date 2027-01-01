package com.clayarena;

import net.minecraft.ChatFormatting;
import net.minecraft.core.particles.BlockParticleOption;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Soldiers in the crew's hands: pick one up out of the stands, carry it, throw it, smash it, or hit it with a
 * hammer to kick or ban its viewer. The first three are only for fun: it is the same soldier all the time, its seat stays its
 * own, nothing it has is touched, and it is back on its seat a moment later. Whoever is in a fight or on the way there can't be
 * picked up. A hammer works on everybody. Server thread only.
 */
final class Hands {
    private enum State { HELD, FLYING, LYING, BROKEN }

    private static final class Grip {
        final Viewers.Viewer v;
        final Mob mob;
        final UUID by;
        State state = State.HELD;
        long since;
        Vec3 speed = Vec3.ZERO;

        Grip(Viewers.Viewer v, Mob mob, UUID by, long since) {
            this.v = v;
            this.mob = mob;
            this.by = by;
            this.since = since;
        }

        void state(State s, long t) {
            state = s;
            since = t;
        }
    }

    /** The first hit with a hammer: whom, with which one, and when. */
    private record Aim(Viewers.Viewer v, Hammers.Kind kind, long at) {}

    private static final int BROKEN_TICKS = 24, LYING_TICKS = 25, FLYING_MOST = 120;
    /** Slower than this (blocks a tick) it lands in one piece. */
    private static final double SOFT = 0.45;
    /** A second hit counts from 10 ticks after the first (no double click), for 5 seconds. */
    private static final int AIM_FROM = 10, AIM_TICKS = 100;

    private final Match match;
    private final Map<Viewers.Viewer, Grip> grips = new LinkedHashMap<>();
    private final Map<UUID, Aim> aims = new HashMap<>();

    Hands(Match match) { this.match = match; }

    private long now() { return match.level().getServer().getTickCount(); }

    /** Operators, the owner of the world, and the names of /arena crew (the same list as the media control panel's). */
    static boolean crew(ServerPlayer p) {
        if (p.hasPermissions(2) || p.server.isSingleplayerOwner(p.getGameProfile())) return true;
        List<String> names = ClayArena.config().panelCrew;
        return names != null && names.stream().anyMatch(n -> n.equalsIgnoreCase(p.getGameProfile().getName()));
    }

    /** In somebody's hand, in the air or in pieces: nobody else may send it anywhere. */
    boolean has(Viewers.Viewer v) { return v != null && grips.containsKey(v); }

    private Grip heldBy(ServerPlayer p) {
        for (Grip g : grips.values()) if (g.state == State.HELD && g.by.equals(p.getUUID())) return g;
        return null;
    }

    private static void say(ServerPlayer p, String text, ChatFormatting color) { p.displayClientMessage(Component.literal(text).withStyle(color), true); }

    // ---- what a player does

    void act(ServerPlayer p, int what, int entity) {
        if (!p.isAlive() || p.level() != match.level()) return;
        Grip g = heldBy(p);
        if (g == null && what != HandNet.PICK && what != HandNet.SMASH && what != HandNet.HAMMER) {
            HandNet.held(p, -1);
            return;
        }
        if (!crew(p)) {
            if (what == HandNet.HAMMER) say(p, "Only the crew can use this hammer", ChatFormatting.RED);
            return;
        }
        if (g != null) {
            switch (what) {
                case HandNet.THROW -> fling(p, g);
                case HandNet.SMASH -> {
                    HandNet.held(p, -1);
                    crumble(g, p.getLookAngle());
                }
                case HandNet.BACK -> back(g.v);
                default -> { }
            }
            return;
        }
        Mob m = match.level().getEntity(entity) instanceof Mob e ? e : match.figure(entity, p.getEyePosition()); // below 0: a figure of the crowd, a real soldier from now on
        if (m == null || !m.isAlive() || m.distanceToSqr(p.getEyePosition()) > 10 * 10) return;
        Viewers.Viewer v = match.viewerOf(m);
        if (what == HandNet.HAMMER) {
            Hammers.Kind k = Hammers.of(p.getMainHandItem());
            if (k != null) hammer(p, m, v, k);
            return;
        }
        if (!ClayArena.config().hands || !p.getMainHandItem().isEmpty()) return;
        if (v == null || has(v)) return;
        String no = match.pickUp(v, m);
        if (no != null) {
            say(p, no, ChatFormatting.YELLOW);
            return;
        }
        g = new Grip(v, m, p.getUUID(), now());
        grips.put(v, g);
        if (what == HandNet.SMASH) {
            crumble(g, p.getLookAngle());
            return;
        }
        carry(p, g);
        HandNet.held(p, m.getId());
        m.playSound(SoundEvents.ITEM_PICKUP, 0.8f, 0.8f);
        say(p, v.name + ": right click throws, left click smashes, sneak + right click puts back", ChatFormatting.WHITE);
        ClayArena.LOGGER.info("Clay Arena hands: {} picks up {}", p.getGameProfile().getName(), v.name);
    }

    private void fling(ServerPlayer p, Grip g) {
        HandNet.held(p, -1);
        Vec3 look = p.getLookAngle();
        g.speed = look.scale(Mth.clamp(ClayArena.config().handThrowSpeed, 0.1, 3)).add(0, 0.12, 0);
        g.state(State.FLYING, now());
        EpicFight.act(g.mob, EpicFight.Act.THROWN);
        g.mob.playSound(SoundEvents.PLAYER_ATTACK_SWEEP, 0.9f, 0.7f);
        ClayArena.LOGGER.info("Clay Arena hands: {} throws {}", p.getGameProfile().getName(), g.v.name);
    }

    /** To pieces, away along dir. The clay grows back; by then it sits on its seat again. */
    private void crumble(Grip g, Vec3 dir) {
        burst(g.mob, g.v, dir);
        g.state(State.BROKEN, now());
    }

    private void burst(Mob m, Viewers.Viewer v, Vec3 dir) {
        Vec3 flat = dir.multiply(1, 0, 1);
        flat = flat.lengthSqr() < 1e-6 ? new Vec3(1, 0, 0) : flat.normalize();
        HandNet.crumble(m, flat.x, flat.z);
        ResourceLocation id = v == null || v.material == null ? null : ResourceLocation.tryParse(v.material);
        Block clay = id == null ? Blocks.TERRACOTTA : BuiltInRegistries.BLOCK.getOptional(id).orElse(Blocks.TERRACOTTA);
        double h = m.getBbHeight();
        match.level().sendParticles(new BlockParticleOption(ParticleTypes.BLOCK, clay.defaultBlockState()), m.getX(), m.getY() + h * 0.5, m.getZ(), 40, h * 0.25, h * 0.35, h * 0.25, 0.12);
        match.level().playSound(null, m.blockPosition(), SoundEvents.DECORATED_POT_SHATTER, SoundSource.NEUTRAL, 1.4f, 0.8f);
        match.level().playSound(null, m.blockPosition(), clay.defaultBlockState().getSoundType().getBreakSound(), SoundSource.NEUTRAL, 1f, 0.8f);
    }

    /** On its seat again, now. Also when it is wanted somewhere else (a fight, the way out): that goes on from its seat. */
    void back(Viewers.Viewer v) {
        Grip g = grips.remove(v);
        if (g == null) return;
        letGo(g);
        if (match.holds(v, g.mob)) match.putBack(v, g.mob);
    }

    /** The hand is empty again. */
    private void letGo(Grip g) {
        if (g.state != State.HELD) return;
        ServerPlayer p = match.level().getServer().getPlayerList().getPlayer(g.by);
        if (p != null) HandNet.held(p, -1);
    }

    void allBack() { for (Viewers.Viewer v : new ArrayList<>(grips.keySet())) back(v); }

    // ---- every tick

    void tick() {
        long t = now();
        if (t % 20 == 0) aims.values().removeIf(a -> t - a.at > AIM_TICKS);
        if (grips.isEmpty()) return;
        for (Grip g : new ArrayList<>(grips.values())) {
            if (!match.holds(g.v, g.mob)) { // called to a fight, gone, or the mode changed: it isn't ours any more
                grips.remove(g.v);
                letGo(g);
                continue;
            }
            switch (g.state) {
                case HELD -> {
                    ServerPlayer p = match.level().getServer().getPlayerList().getPlayer(g.by);
                    if (p == null || !p.isAlive() || p.level() != match.level() || !crew(p)) back(g.v);
                    else carry(p, g);
                }
                case FLYING -> fly(g, t);
                case LYING -> { if (t - g.since > LYING_TICKS) back(g.v); }
                case BROKEN -> { if (t - g.since > BROKEN_TICKS) back(g.v); }
            }
        }
    }


    private void carry(ServerPlayer p, Grip g) {
        Vec3 at = HandSpot.of(p, g.mob.getBbHeight());
        g.mob.setPos(at.x, at.y, at.z);
        g.mob.setDeltaMovement(Vec3.ZERO);
        face(g.mob, p.getYRot() + 180);
        g.mob.hasImpulse = true; // to the players every tick
    }

    private static void face(Mob m, float yaw) {
        m.setYRot(yaw);
        m.setYBodyRot(yaw);
        m.setYHeadRot(yaw);
    }

    private void fly(Grip g, long t) {
        Mob m = g.mob;
        ServerLevel level = match.level();
        double half = m.getBbHeight() * 0.5;
        Vec3 from = m.position().add(0, half, 0), to = from.add(g.speed);
        if (t - g.since > FLYING_MOST || to.y < level.getMinBuildHeight()) {
            back(g.v);
            return;
        }
        BlockHitResult hit = level.clip(new ClipContext(from, to, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, m) {
            @Override public net.minecraft.world.phys.shapes.VoxelShape getBlockShape(net.minecraft.world.level.block.state.BlockState s, net.minecraft.world.level.BlockGetter l, net.minecraft.core.BlockPos p) {
                return s.is(net.minecraft.world.level.block.Blocks.BARRIER) ? net.minecraft.world.phys.shapes.Shapes.empty() : super.getBlockShape(s, l, p);
            }
        });
        double fast = g.speed.length();
        if (hit.getType() == HitResult.Type.MISS) {
            m.setPos(to.x, to.y - half, to.z);
            m.hasImpulse = true;
            face(m, m.getYRot() + 28);
            g.speed = g.speed.scale(0.99).add(0, -0.045, 0);
            return;
        }
        Vec3 dir = g.speed.scale(1 / Math.max(1e-6, fast)), at = hit.getLocation();
        boolean wall = hit.getDirection().getAxis().isHorizontal();
        Vec3 out = Vec3.atLowerCornerOf(hit.getDirection().getNormal());
        Vec3 rest = at.add(out.scale(wall ? m.getBbWidth() * 0.5 + 0.02 : 0.01));
        m.setPos(rest.x, wall ? rest.y - half : hit.getDirection() == net.minecraft.core.Direction.DOWN ? rest.y - 2 * half : rest.y, rest.z);
        m.hasImpulse = true;
        if (fast < SOFT) {
            m.playSound(SoundEvents.PLAYER_SMALL_FALL, 0.8f, 1f);
            g.state(State.LYING, t);
            return;
        }
        double hard = Mth.clamp(fast / 1.2, 0.3, 1.5);
        if (wall) FxNet.smash(m, at, out.scale(-1), hard); // the wall's own look of a thrown fighter; the real wall stays whole
        Cracks.hit(level, at, dir, 0.45 * hard, wall);
        m.playSound(SoundEvents.MACE_SMASH_GROUND, (float) Math.min(1.4, 0.7 + 0.5 * hard), 0.8f);
        crumble(g, wall ? out : dir);
    }

    // ---- the hammers

    private void hammer(ServerPlayer p, Mob m, Viewers.Viewer v, Hammers.Kind k) {
        if (v == null) {
            say(p, "No viewer belongs to that soldier", ChatFormatting.YELLOW);
            return;
        }
        if (match.isHost(v)) {
            say(p, v.name + " is the host's own soldier: the hammer does nothing", ChatFormatting.YELLOW);
            return;
        }
        long t = now();
        Aim a = aims.get(p.getUUID());
        if (a != null && a.v == v && a.kind == k && t - a.at < AIM_FROM) return;
        String where = match.bans.places(v, k);
        if (a == null || a.v != v || a.kind != k || t - a.at > AIM_TICKS) {
            aims.put(p.getUUID(), new Aim(v, k, t));
            p.playNotifySound(SoundEvents.ANVIL_LAND, SoundSource.PLAYERS, 0.4f, 1.5f);
            say(p, k.verb() + " " + v.name + "? Hit again", k.color);
            p.sendSystemMessage(Component.literal(k.title + ": " + v.name + " (@" + v.handle() + "). Hit again within 5 seconds to " + k.verb() + " them from: " + where).withStyle(k.color));
            return;
        }
        aims.remove(p.getUUID());
        burst(m, v, p.getLookAngle());
        match.level().playSound(null, m.blockPosition(), SoundEvents.MACE_SMASH_GROUND_HEAVY, SoundSource.PLAYERS, 1.2f, 0.7f);
        p.sendSystemMessage(Component.literal(match.bans.strike(p, v, k)).withStyle(k.color));
    }
}
