package com.clayarena;

import com.mojang.logging.LogUtils;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Mob;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.entity.EntityInvulnerabilityCheckEvent;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.entity.player.AttackEntityEvent;
import net.neoforged.neoforge.event.entity.living.LivingIncomingDamageEvent;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.event.level.BlockEvent;
import net.neoforged.neoforge.event.level.ExplosionEvent;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import org.slf4j.Logger;

/**
 * Clay Arena: TikTok LIVE viewers become Tiny Soldiers in the stands; the queue sends two at a time into a
 * For Honor style duel. Taps power up the next hit, roses heal, other gifts give tiered effects.
 */
@Mod(ClayArena.MODID)
public final class ClayArena {
    public static final String MODID = "clayarena";
    public static final Logger LOGGER = LogUtils.getLogger();

    private static ArenaConfig config = new ArenaConfig();
    private static Match match;
    private static final Ingest INGEST = new Ingest();
    private static volatile ViewerStore viewerStore;

    public ClayArena(IEventBus modBus) {
        NeoForge.EVENT_BUS.addListener(ClayArena::onStarted);
        NeoForge.EVENT_BUS.addListener(ClayArena::onStopping);
        NeoForge.EVENT_BUS.addListener(ClayArena::onTick);
        NeoForge.EVENT_BUS.addListener((RegisterCommandsEvent e) -> ArenaCommands.register(e.getDispatcher()));
        NeoForge.EVENT_BUS.addListener(ClayArena::onIncomingDamage);
        NeoForge.EVENT_BUS.addListener((net.neoforged.neoforge.event.entity.ProjectileImpactEvent e) -> { // a spell that only comes near flies on
            if (match != null && e.getRayTraceResult() instanceof net.minecraft.world.phys.EntityHitResult h && ours(h.getEntity())
                    && match.magic.misses(e.getProjectile(), h.getEntity())) e.setCanceled(true);
        });
        // spells go where they are meant to before anybody is told about them: put right later, everybody saw them start in the wrong place
        NeoForge.EVENT_BUS.addListener((net.neoforged.neoforge.event.entity.EntityJoinLevelEvent e) -> {
            if (!e.getLevel().isClientSide && match != null && match.magic.joins(e.getEntity())) e.setCanceled(true);
        });
        // a missile's box as small as it is drawn: the big one carried it over the soldiers' heads
        if (Magic.present()) NeoForge.EVENT_BUS.addListener((net.neoforged.neoforge.event.entity.EntityEvent.Size e) -> {
            if (config() != null && MagicImpl.missile(e.getEntity())) e.setNewSize(e.getNewSize().scale((float) (Math.max(0.05, Math.min(1, config().spellScale)) * Soldiers.small())));
        });
        NeoForge.EVENT_BUS.addListener((net.neoforged.neoforge.event.level.LevelEvent.Save e) -> {
            if (e.getLevel() instanceof net.minecraft.server.level.ServerLevel l) RvbLand.saved(l);
        });
        // Tiny Soldiers drops its own copy of the held weapon: the arena already drops every stick once
        NeoForge.EVENT_BUS.addListener((net.neoforged.neoforge.event.entity.living.LivingDropsEvent e) -> {
            if (match != null && match.big() && ours(e.getEntity())) e.getDrops().clear(); // the fallen keep everything: a copy would be free gear
            if (match != null && ours(e.getEntity())) e.getDrops().removeIf(it -> {
                if (match.isStick(it.getItem())) return true;
                if (Gear.kind(it.getItem()) == Gear.Kind.OTHER && !(Magic.present() && MagicImpl.isBook(it.getItem()))) return false;
                LOGGER.info("Clay Arena: a copy of {} by {} is not dropped", it.getItem().getHoverName().getString(), e.getEntity().getName().getString());
                return true;
            });
        });
        NeoForge.EVENT_BUS.addListener(ClayArena::onJoin);
        NeoForge.EVENT_BUS.addListener((net.neoforged.neoforge.event.entity.player.PlayerEvent.PlayerLoggedInEvent e) -> {
            if (e.getEntity() instanceof ServerPlayer p) later(20, () -> {
                if (match == null || p.hasDisconnected()) return;
                match.rvb.bring(p);
                match.ex.bring(p);
                match.versus.bring(p);
            });
            if (e.getEntity() instanceof ServerPlayer p) later(10, () -> TvPages.send(p));
        });
        NeoForge.EVENT_BUS.addListener(ClayArena::onBreak);
        NeoForge.EVENT_BUS.addListener(ClayArena::onExplosion);
        NeoForge.EVENT_BUS.addListener(ClayArena::onHitCamera);
        NeoForge.EVENT_BUS.addListener(ClayArena::onHurtCamera);
        NeoForge.EVENT_BUS.addListener(net.neoforged.bus.api.EventPriority.HIGH, ClayArena::onUseCamera);
        NeoForge.EVENT_BUS.addListener(ClayArena::onRightClick);
        NeoForge.EVENT_BUS.addListener((net.neoforged.neoforge.event.ServerChatEvent e) -> { // "!cam focus @name" and "!cam auto" in Minecraft's own chat: the streamer and the crew
            CamFocus.Order o = match() == null ? null : CamFocus.parse(e.getRawText());
            var p = e.getPlayer();
            if (o == null || !CamFocus.crew(p)) return;
            e.setCanceled(true);
            p.getServer().execute(() -> {
                if (match() == null) return;
                String said = CamFocus.run(match(), o, null, null, p.getGameProfile().getName()).text();
                LOGGER.info("Clay Arena camera focus: {} (Minecraft chat): {}", p.getGameProfile().getName(), said);
                p.sendSystemMessage(net.minecraft.network.chat.Component.literal(said));
            });
        });
        NeoForge.EVENT_BUS.addListener((net.neoforged.neoforge.event.ServerChatEvent e) -> { // "!sitout" and "!join" in Minecraft's own chat: the streamer's soldier
            Boolean out = match() == null ? null : SitOut.asked(e.getRawText(), match().big());
            var p = e.getPlayer();
            if (out == null || !p.getServer().isSingleplayerOwner(p.getGameProfile()) && !p.hasPermissions(2)) return;
            e.setCanceled(true);
            p.getServer().execute(() -> p.sendSystemMessage(net.minecraft.network.chat.Component.literal(match().sitOut(p.getGameProfile().getName(), out))));
        });
        panel();
        Hammers.register(modBus);
        modBus.addListener(GuardNet::register);
        EpicFight.init(modBus);
        modBus.addListener(FxNet::register);
        modBus.addListener(ArmyNet::register);
        modBus.addListener(GodWand::register);
        modBus.addListener(Cracks::register);
        if (net.neoforged.fml.loading.FMLEnvironment.dist.isClient()) com.clayarena.client.ClayArenaClient.init(modBus);
    }

    public static ArenaConfig config() { return config; }

    /** The one whose picture goes on the stream. */
    public static boolean isCamera(ServerPlayer p) {
        return p.getServer().isSingleplayerOwner(p.getGameProfile()) || !config.cameraPlayer.isBlank() && config.cameraPlayer.equalsIgnoreCase(p.getGameProfile().getName());
    }

    /** A game that joined somebody else's world: it knows where the arena is from its own file (the host's game loads it itself). */
    public static void guest() { if (match == null && config.center == null) config = ConfigIO.load(); }
    public static Match match() { return match; }
    public static Ingest ingest() { return INGEST; }
    public static ViewerStore viewerStore() { return viewerStore; }

    private static final java.util.List<long[]> LATER_AT = new java.util.ArrayList<>();
    private static final java.util.List<Runnable> LATER_RUN = new java.util.ArrayList<>();
    private static long serverTick;

    /** Runs a task on the server thread after some ticks. */
    public static void later(int ticks, Runnable r) {
        LATER_AT.add(new long[]{serverTick + Math.max(0, ticks)});
        LATER_RUN.add(r);
    }

    public static void reload() {
        config = ConfigIO.load();
        if (match != null) match.reconfigure(config);
        if (viewerStore != null) viewerStore.shop(Goods.shop(config));
    }

    private static void onStarted(ServerStartedEvent e) {
        config = ConfigIO.load();
        viewerStore = new ViewerStore();
        viewerStore.materials(Soldiers.materials(config));
        viewerStore.shop(Goods.shop(config));
        match = new Match(e.getServer(), config);
        match.ensureStation();
        Backstage.start();
        FightDesk.clear();
        INGEST.start(config.port);
        LOGGER.info("Clay Arena loaded: arena {}", config.center == null ? "not built yet (/arena setup)" : "ready");
    }

    private static void panel() {
        if (!net.neoforged.fml.ModList.get().isLoaded("curator_media")) return;
        try { // StadiumPanel can't even be loaded with an older Curator Media: blocks at the TVs, no panel
            Class.forName("com.thecurator.media.api.PanelCameras", false, ClayArena.class.getClassLoader());
            StadiumPanel.init();
            FightDesk.init();
        } catch (ClassNotFoundException | LinkageError e) {
            LOGGER.info("Clay Arena: the media control panel needs Curator Media 0.7.7 or newer");
        }
    }

    private static void onStopping(ServerStoppingEvent e) {
        if (match != null) {
            match.cancelled();
            match.saveGoods(true); // before anything is cleared away
            match.cleanup();
            match.hud.hideAll();
        }
        INGEST.stop();
        if (viewerStore != null) viewerStore.close();
        match = null;
    }

    private static void onTick(ServerTickEvent.Post e) {
        serverTick = e.getServer().getTickCount();
        for (int i = 0; i < LATER_AT.size(); i++) {
            if (LATER_AT.get(i)[0] <= serverTick) {
                LATER_AT.remove(i);
                Runnable r = LATER_RUN.remove(i--);
                try {
                    r.run();
                } catch (RuntimeException ex) {
                    LOGGER.warn("Clay Arena: delayed task failed: {}", ex.toString());
                }
            }
        }
        TvPages.tick(e.getServer());
        if (match == null) return;
        INGEST.drain(match, 400);
        match.tick();
        Camera.tick(match);
        if (e.getServer().getTickCount() % 5 == 0) INGEST.snapshot(match);
        if (e.getServer().getTickCount() % 10 == 3) Backstage.tick(match);
        match.saveSome(e.getServer().getTickCount());
        if (e.getServer().getTickCount() % 40 == 0) viewerStore.save(); // only when something changed
        if (e.getServer().getTickCount() % 200 == 0) warnStreamer(e.getServer());
    }

    private static String warned;
    private static long warnedAt;

    /** Something is wrong with the saved viewers: big on the streamer's screen, and in their chat again every two minutes. Nobody else sees it. */
    private static void warnStreamer(net.minecraft.server.MinecraftServer server) {
        String p = viewerStore.problem();
        if (p == null) { warned = null; return; }
        long now = System.currentTimeMillis();
        if (p.equals(warned) && now - warnedAt < 120_000) return;
        boolean first = !p.equals(warned), seen = false;
        for (ServerPlayer s : server.getPlayerList().getPlayers()) {
            if (!server.isSingleplayerOwner(s.getGameProfile()) && !s.hasPermissions(2)) continue;
            seen = true;
            s.sendSystemMessage(Component.literal("[Arena] " + p).withStyle(net.minecraft.ChatFormatting.RED));
            if (!first) continue;
            s.connection.send(new net.minecraft.network.protocol.game.ClientboundSetTitlesAnimationPacket(10, 160, 20));
            s.connection.send(new net.minecraft.network.protocol.game.ClientboundSetSubtitleTextPacket(Component.literal("Read the red line in your chat").withStyle(net.minecraft.ChatFormatting.WHITE)));
            s.connection.send(new net.minecraft.network.protocol.game.ClientboundSetTitleTextPacket(Component.literal("Viewer gear has a problem").withStyle(net.minecraft.ChatFormatting.RED)));
        }
        if (!seen) return; // nobody there to read it yet
        LOGGER.warn("Clay Arena: told the streamer: {}", p);
        warned = p;
        warnedAt = now;
    }

    private static boolean ours(Entity e) {
        return e.getTags().contains(Soldiers.TAG) || e.getTags().contains(Soldiers.AUDIENCE_TAG);
    }

    /** Fighters and the audience only take damage from the arena rules; /kill still works. */
    private static void onIncomingDamage(LivingIncomingDamageEvent e) {
        if (!ours(e.getEntity())) return;
        if (e.getSource().is(DamageTypes.GENERIC_KILL) || e.getSource().is(DamageTypes.FELL_OUT_OF_WORLD)) return;
        if (match != null) match.magic.hit(e.getEntity(), e.getSource(), e.getAmount()); // spells: into the arena's own health
        e.setCanceled(true);
    }

    private static void onJoin(EntityJoinLevelEvent e) {
        if (e.getLevel().isClientSide() || match == null) return;
        Entity ent = e.getEntity();
        if ((ent.getTags().contains(HealthBars.TAG) || ent.getTags().contains(Match.SEAT_TAG) || ent.getTags().contains(Banners.TAG)) && e.loadedFromDisk()) {
            e.setCanceled(true);
            return;
        }
        if (ent.getTags().contains(DropParty.TAG) && e.loadedFromDisk()) { // picked up since the world was saved, or it falls again
            e.setCanceled(true);
            return;
        }
        if (ours(ent)) {
            // leftovers from a crash or a closed world belong to no match
            if (e.loadedFromDisk()) e.setCanceled(true);
            return;
        }
        // no mobs of any kind in the arena world
        if (config.blockMobSpawns && ent instanceof Mob && !match.magic.makes(ent) && config.center != null && e.getLevel() == match.level()) e.setCanceled(true);
    }

    private static boolean protectedPos(ServerLevel level, BlockPos pos) {
        return config.protect && match != null && match.layout() != null && level == match.level() && match.layout().contains(pos);
    }

    private static void onBreak(BlockEvent.BreakEvent e) {
        if (e.getLevel() instanceof ServerLevel l && e.getPlayer() instanceof ServerPlayer taker && Banners.take(l, e.getPos(), taker, match == null ? null : match.home())) {
            e.setCanceled(true); // an arena banner: into the inventory, protection or not
            return;
        }
        if (e.getLevel() instanceof ServerLevel level && protectedPos(level, e.getPos())) {
            e.setCanceled(true);
            if (e.getPlayer() instanceof ServerPlayer p) p.sendSystemMessage(Component.literal("The arena is protected (button \"Arena protection\" or /arena protect off)"), true);
        } else if (match != null && !e.isCanceled() && e.getLevel() instanceof ServerLevel level && e.getPlayer() instanceof ServerPlayer p) match.flags.broken(level, e.getPos(), p);
    }

    /** The stadium cameras (camcorders on tripods around the arena) can't be broken. */
    private static boolean protectedCamera(Entity e) {
        return config != null && config.stadiumProtect && match != null && !e.level().isClientSide() && match.stadium.isCamera(e);
    }

    private static void onHitCamera(AttackEntityEvent e) {
        if (!protectedCamera(e.getTarget())) return;
        e.setCanceled(true);
        if (e.getEntity() instanceof ServerPlayer p) cameraIsProtected(p);
    }

    private static void onHurtCamera(EntityInvulnerabilityCheckEvent e) {
        if (!e.getSource().is(DamageTypes.GENERIC_KILL) && protectedCamera(e.getEntity())) e.setInvulnerable(true);
    }

    /** Nobody takes the camcorder off its tripod by accident; aiming it (sneak + right-click, empty hand) still works. */
    private static void onUseCamera(PlayerInteractEvent.EntityInteract e) {
        if (!protectedCamera(e.getTarget()) || (e.getEntity().isSecondaryUseActive() && e.getItemStack().isEmpty())) return;
        e.setCanceled(true);
        e.setCancellationResult(net.minecraft.world.InteractionResult.SUCCESS);
        if (e.getHand() == InteractionHand.MAIN_HAND && e.getEntity() instanceof ServerPlayer p) cameraIsProtected(p);
    }

    private static void cameraIsProtected(ServerPlayer p) {
        p.sendSystemMessage(Component.literal("The stadium cameras are protected (/stadium protect off to move them)"), true);
    }

    private static void onExplosion(ExplosionEvent.Detonate e) {
        if (!(e.getLevel() instanceof ServerLevel level)) return;
        e.getAffectedBlocks().removeIf(p -> protectedPos(level, p) || match != null && level == match.level() && (match.rvb.inside(p) || match.ex.inside(p)));
        e.getAffectedEntities().removeIf(x -> x instanceof net.minecraft.world.entity.item.ItemEntity && protectedPos(level, x.blockPosition())); // loot survives fireballs
    }

    private static void onRightClick(PlayerInteractEvent.RightClickBlock e) {
        if (match == null || e.getLevel().isClientSide() || e.getHand() != InteractionHand.MAIN_HAND || match.layout() == null) return;
        if (!(e.getEntity() instanceof ServerPlayer p) || e.getLevel() != match.level()) return;
        if (match.flags.tagged(match.level(), e.getPos(), e.getItemStack(), p)) { // a name tag on a banner: a flag
            e.setCanceled(true);
            e.setCancellationResult(net.minecraft.world.InteractionResult.SUCCESS);
            return;
        }
        String id = match.layout().buttons().get(e.getPos());
        if (id == null && (match.rvb.near(p) || match.ex.near(p) || match.versus.near(p))) id = StationMap.idAt(match.level(), e.getPos()); // its control room
        if (id == null && match.rvb.isButton(e.getPos())) id = "rvb";
        if (id == null && match.ex.isButton(e.getPos())) id = Extraction.ID;
        if (id == null) return;
        String msg = match.station(id, p);
        p.sendSystemMessage(Component.literal("[Test] " + msg), true);
    }
}
