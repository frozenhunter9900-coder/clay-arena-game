package com.clayarena.client;

import com.clayarena.ClayArena;
import net.minecraft.client.Minecraft;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RenderNameTagEvent;
import net.neoforged.neoforge.common.util.TriState;
import net.minecraft.world.entity.LivingEntity;
import net.neoforged.neoforge.common.NeoForge;

/** Client side: remembers where the tiny soldiers are, so particles spawned around them can be shrunk to fit. */
public final class ClayArenaClient {
    private static final ResourceLocation SOLDIER = ResourceLocation.fromNamespaceAndPath("tinysoldiers", "tiny_soldier");
    private static EntityType<?> soldierType;
    private static double[] xs = new double[0], ys = new double[0], zs = new double[0];
    private static int count;
    /** The audience soldier under the crosshair (by angle, so it works across the stands), or -1. */
    private static int hovered = -1;

    /** Same as typing /stadium camera. Y is free in the Clay Arena instance. */
    private static final net.minecraft.client.KeyMapping STADIUM_KEY = new net.minecraft.client.KeyMapping("Stadium cameras on / off",
            org.lwjgl.glfw.GLFW.GLFW_KEY_Y, "Clay Arena");

    private ClayArenaClient() {}

    public static void init(net.neoforged.bus.api.IEventBus modBus) {
        modBus.addListener((net.neoforged.neoforge.client.event.EntityRenderersEvent.AddLayers e) -> SoldierArmorLayer.add(e));
        BreadFx.init(modBus);
        modBus.addListener((net.neoforged.neoforge.client.event.RegisterKeyMappingsEvent e) -> e.register(STADIUM_KEY));
        NeoForge.EVENT_BUS.addListener(ClayArenaClient::onTick);
        NeoForge.EVENT_BUS.addListener((net.neoforged.neoforge.client.event.RenderLivingEvent.Post<?, ?> e) -> ChatBubbles.onRender(e));
        NeoForge.EVENT_BUS.addListener((net.neoforged.neoforge.client.event.RenderLivingEvent.Post<?, ?> e) -> HealthBarsClient.onRender(e));
        NeoForge.EVENT_BUS.addListener(ClayArenaClient::onNameTag);
        NeoForge.EVENT_BUS.addListener((net.neoforged.neoforge.client.event.CustomizeGuiOverlayEvent.BossEventProgress e) -> ArenaText.bossBar(e));
        ArenaTvClient.init();
        EmotePics.start();
        Voices.init(modBus);
        TeamRings.init();
        ArmyClient.init();
        AuraFx.init();
        Shatter.init();
        HandsClient.init();
        ImpactFx.init();
        GodWandFx.init();
        GodRubble.init();
        CrackFx.init();
        GodBarrier.init();
        GodMarks.init();
        modBus.addListener((net.neoforged.neoforge.client.event.RegisterClientReloadListenersEvent e) ->
                e.registerReloadListener((net.minecraft.server.packs.resources.ResourceManagerReloadListener) m -> { ImpactFx.reload(); BakedText.clear(); ArenaTvClient.clear(); NamePics.clear(); }));
    }

    private static void onTick(ClientTickEvent.Post e) {
        Minecraft mc = Minecraft.getInstance();
        BannerNames.look(mc);
        BakedText.tick();
        EmotePics.look(); // its file, every few seconds: the switch for the name tags
        FarView.tick(mc);
        Voices.tick(mc);
        if (TestHooks.ON) TestHooks.tick(mc);
        if (mc.player != null && mc.player.tickCount == 5 && mc.getSingleplayerServer() == null) ClayArena.guest();
        GiftCards.tick();
        if (mc.level == null || mc.player == null) {
            if (mc.level == null) TvAds.fromServer(null, null);
            count = 0;
            hovered = -1;
            return;
        }
        SpellSize.tick(mc.level);
        NameFade.tick(mc);
        while (STADIUM_KEY.consumeClick()) if (mc.screen == null) mc.player.connection.sendCommand("stadium camera");
        if (soldierType == null) soldierType = BuiltInRegistries.ENTITY_TYPE.get(SOLDIER);
        Vec3 cam = mc.gameRenderer.getMainCamera().getPosition();
        Vec3 look = mc.player.getViewVector(1f);
        int n = 0;
        int best = -1;
        double bestScore = Double.MAX_VALUE;
        for (Entity ent : mc.level.entitiesForRendering()) {
            if (ent.getType() != soldierType || ent.distanceToSqr(cam) > 96 * 96) continue;
            if (n == xs.length) {
                xs = java.util.Arrays.copyOf(xs, Math.max(32, n * 2));
                ys = java.util.Arrays.copyOf(ys, xs.length);
                zs = java.util.Arrays.copyOf(zs, xs.length);
            }
            if (isAudience(ent)) {
                Vec3 to = ent.position().add(0, ent.getBbHeight() * 0.55, 0).subtract(cam);
                double dist = to.length();
                double cos = dist < 0.05 ? 1 : to.scale(1 / dist).dot(look);
                if (cos > 0) {
                    double angle = Math.acos(Math.min(1, cos));
                    double allowed = Math.atan2(Math.max(0.12, ent.getBbHeight() * 0.6), dist) + Math.toRadians(0.3);
                    if (angle <= allowed && angle / allowed < bestScore) {
                        bestScore = angle / allowed;
                        best = ent.getId();
                    }
                }
            }
            xs[n] = ent.getX();
            ys[n] = ent.getY();
            zs[n] = ent.getZ();
            n++;
        }
        count = n;
        if (ArmyClient.hover(cam, look, bestScore) < bestScore) best = ArmyClient.hovered();
        hovered = best;
    }

    public static boolean soldier(Entity e) { return soldierType != null && e.getType() == soldierType; }

    /** The arena audience: tiny soldiers the server made silent (fighters are not). */
    public static boolean isAudience(Entity e) {
        if (soldierType == null || e.getType() != soldierType) return false;
        return e.isSilent();
    }

    /** Stand soldiers are drawn see-through unless you hover over them. */
    public static boolean seeThrough(LivingEntity e) {
        return false; // The streamer: spectators stay solid; only their name tags are faded
    }

    /** The soldier being drawn right now (for the name tag alpha and the body-lean switch). */
    public static Entity rendering;

    /** Better Combat's whole-body transform is skipped for tiny soldiers unless the config asks for it. */
    public static boolean blockBodyTransform() {
        Entity e = rendering;
        if (e == null || soldierType == null || e.getType() != soldierType) return false;
        var cfg = ClayArena.config();
        return cfg == null || !cfg.wholeBodyLean;
    }

    public static float fireworkScale() {
        var cfg = ClayArena.config();
        return cfg == null ? 0.5f : (float) Math.max(0.05, Math.min(1, cfg.fireworkScale));
    }

    public static float heartScale() {
        var cfg = ClayArena.config();
        return cfg == null ? 0.75f : (float) Math.max(0.05, Math.min(1, cfg.heartScale));
    }

    public static boolean hasSkin(String material) {
        var id = net.minecraft.resources.ResourceLocation.tryBuild("tinysoldiers", "textures/skins/" + material + "_skin.png");
        return id != null && Minecraft.getInstance().getResourceManager().getResource(id).isPresent();
    }

    /** True for any tiny soldier (fighter or spectator). */
    public static boolean isSoldier(Entity e) {
        return e != null && soldierType != null && e.getType() == soldierType;
    }

    // ---- sword guard (sent by the server while a fighter parries/blocks without a shield) ----
    private static final java.util.Map<Integer, long[]> GUARDS = new java.util.HashMap<>();

    private static final java.util.Map<Integer, Integer> GUARD_DIR = new java.util.HashMap<>();

    /** The side the raised guard covers (Duel.Dir ordinal: 0 left, 1 right, 2 top/center). */
    public static int guardDir(Entity e) {
        return GUARD_DIR.getOrDefault(e.getId(), 2);
    }

    public static void guard(int id, int ticks, int dir) {
        if (ticks > 0) GUARD_DIR.put(id, dir);
        guard(id, ticks);
    }

    public static void guard(int id, int ticks) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null) return;
        long now = mc.level.getGameTime();
        if (ticks <= 0) {
            long[] g = GUARDS.get(id);
            if (g != null) g[1] = Math.min(g[1], now + 2); // let it fall over two ticks
            return;
        }
        long[] g = GUARDS.get(id);
        if (g != null && g[1] > now) g[1] = now + ticks; // already up: hold longer
        else GUARDS.put(id, new long[]{now, now + ticks});
    }

    /** 0..1: how far the sword guard is raised right now (two ticks up, two ticks down). */
    public static float guardBlend(Entity e, float pt) {
        long[] g = GUARDS.get(e.getId());
        if (g == null || e.level() == null) return 0;
        double now = e.level().getGameTime() + pt;
        if (now > g[1] + 2) {
            GUARDS.remove(e.getId());
            return 0;
        }
        double up = Math.min(1, (now - g[0]) / 2.0), down = Math.min(1, (g[1] + 2 - now) / 2.0);
        return (float) Math.max(0, Math.min(up, down));
    }

    /** Names: fighters always, the stands faded unless hovered. Outlined like everything else, so vanilla draws none of them. */
    private static void onNameTag(RenderNameTagEvent e) {
        Entity ent = e.getEntity();
        if (soldierType == null || ent.getType() != soldierType || !ent.hasCustomName()) return;
        e.setCanRender(TriState.FALSE);
        boolean stands = isAudience(ent);
        if (stands && ent.getId() < 0 && !ArmyClient.named(ent.getId())) return; // the light figures: no name over another one
        if (!stands && HealthBarsClient.drawsName(ent.getId())) return; // in a fight: drawn beside the health bar
        Minecraft mc = Minecraft.getInstance();
        if (mc.getEntityRenderDispatcher().distanceToSqr(ent) > (GodTv.drawing() ? 130 * 130 : 64 * 64)) return; // (a camera sees them from the other end of the arena)
        Vec3 at = ent.getAttachments().getNullable(net.minecraft.world.entity.EntityAttachment.NAME_TAG, 0, ent.getViewYRot(e.getPartialTick()));
        if (at == null) return;
        var cfg = ClayArena.config();
        double s = 0.025 * (cfg == null ? 0.7 : Math.max(0.1, Math.min(2, cfg.nameTagScale)));
        double faded = cfg == null ? 0.25 : Math.max(0.05, Math.min(1, cfg.audienceNameOpacity));
        double lift = stands ? 0 : cfg == null ? 0.18 : cfg.nameTagLift;
        if (!stands) { // smaller soldiers, smaller and lower names; in the stands they stay as they were
            double k = com.clayarena.Soldiers.pace();
            s *= k;
            lift = (0.5 + lift) * k - 0.5;
        }
        boolean plain = !stands && TeamRings.on(); // Red vs Blue, not looked at: as big as beside the bar, and right above the head
        if (plain) {
            lift -= HealthBarsClient.lower(ent.getId()) * s + (10.5 - 1.8 - 9 * 0.7) * s; // the same spot the bar's name starts from
            s = 0.025 * (cfg == null ? 0.49 : Math.max(0.05, Math.min(2, cfg.fighterNameScale))) * com.clayarena.Soldiers.pace();
        }
        double shown = NameFade.of(ent, e.getPartialTick());
        if (stands && ent.getId() != hovered) shown = Math.min(shown, faded);
        int color = (int) Math.round(255 * shown) << 24 | 0xFFFFFF;
        // fighters: the name alone on top (so it stays still); the power number and the guard / attack symbols go
        // on the line under it, below the health bar
        var content = e.getContent();
        var top = content.plainCopy().setStyle(content.getStyle());
        var bottom = net.minecraft.network.chat.Component.empty();
        for (var c : content.getSiblings()) {
            if (com.clayarena.Look.NAME.equals(c.getStyle().getInsertion())) {
                top.append(c);
                continue;
            }
            String str = c.getString();
            bottom.append(bottom.getSiblings().isEmpty() && str.startsWith(" ") ? net.minecraft.network.chat.Component.literal(str.substring(1)).setStyle(c.getStyle()) : c);
        }
        top = NamePics.name(top);
        bottom = NamePics.numbers(bottom);
        var ps = e.getPoseStack();
        ps.pushPose();
        ps.translate(at.x, at.y + 0.5 + lift, at.z);
        ps.mulPose(mc.getEntityRenderDispatcher().cameraOrientation());
        ps.scale((float) s, (float) -s, (float) s);
        var m = ArenaText.own(ps.last().pose(), ent.getId());
        var buf = e.getMultiBufferSource();
        ArenaText.world(mc.font, top.getVisualOrderText(), -mc.font.width(top) / 2f, 0, m, buf, null, color);
        if (!plain && !bottom.getSiblings().isEmpty()) ArenaText.world(mc.font, bottom.getVisualOrderText(), -mc.font.width(bottom) / 2f, 15, m, buf, null, color); // one line plus the health bar's row
        ps.popPose();
    }

    /** True when a particle at this spot belongs to a soldier (within ~2 blocks of one). */
    public static boolean nearSoldier(double x, double y, double z) {
        for (int i = 0; i < count; i++) {
            double dx = x - xs[i], dz = z - zs[i], dy = y - ys[i];
            if (dx * dx + dz * dz < 4.0 && dy > -1.0 && dy < 2.5) return true;
        }
        return false;
    }

    public static float particleScale() {
        var cfg = ClayArena.config();
        return cfg == null ? 0.5f : (float) Math.max(0.05, Math.min(1, cfg.particleScale));
    }

    public static int audienceAlpha() {
        var cfg = ClayArena.config();
        double a = cfg == null ? 0.25 : Math.max(0.05, Math.min(1, cfg.audienceOpacity));
        return ((int) Math.round(a * 255) << 24) | 0xFFFFFF;
    }
}
