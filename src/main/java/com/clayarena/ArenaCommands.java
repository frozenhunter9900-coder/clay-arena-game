package com.clayarena;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.LongArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.GameRules;

import static net.minecraft.commands.Commands.argument;
import static net.minecraft.commands.Commands.literal;

/**
 * /arena setup [radius]       build the gladiator arena + test station here, turn off mob spawning, day, clear sky
 * /arena protect on|off       arena blocks unbreakable (also by explosions)
 * /arena join <user>          fake a viewer joining
 * /arena like <user> <taps>
 * /arena gift <user> <gift> [count] [diamonds]
 * /arena next | end | reset | status | queue | crowd | reload
 * /arena king                 King of the Castle next: the top gifter vs everyone, more every 30 s (again: cancel)
 * /arena rvb [start|stop|status] Red vs Blue: everybody fights in the big stadium (no word: on or off)
 * /arena extraction [start|stop|status|visit|biome|join <user>|out <user>] in and out of the giant arena, keep what you find (no word: on or off)
 * /arena dropparty [items|status] lots of loot at every point of interest, in Extraction (again: stop it)
 * /arena rvb biome [name]     the battlefield becomes the next biome, or this one
 * /arena test                 add two test viewers and start a match
 * /arena cam <orbit|close|overhead|red|blue|free>
 * /arena feed on|off
 * /arena camera [me]          on a server: whose picture goes on the stream (the arena follows that view)
 * /arena banners hang|reload     hang the MVP and OG banners that are not up / read config/clayarena-mvp.json again
 * /arena underdog <name>         picks the latest day's underdog by hand
 * /arena og add|remove <name>    gives you an OG banner for somebody (the name as it shows in the arena)
 * /arena showcase dances     a row of soldiers, each doing one of the "!dance" dances (again: off)
 * /arena showcase [impact]    a row of soldiers showing every aura, and an impact frame every 5 seconds (again: off)
 * /arena impact [on|off|test] impact frames on clean hits of 1,000+ damage (no word: switches them on or off)
 * /stadium camera [on|off]    the arena TVs follow chatters and gift senders (no word: switches it on or off)
 * /stadium split [on|off]     both sides at once on the TVs from the walk in until the first clash
 * /stadium chatsplit [on|off] whoever chats during a fight on the top half of the TVs, the fight on the bottom half
 * /stadium protect [on|off]   the cameras on tripods around the arena can't be broken
 */
public final class ArenaCommands {
    private ArenaCommands() {}

    private static int crew(com.mojang.brigadier.context.CommandContext<CommandSourceStack> c, boolean add) {
        String n = StringArgumentType.getString(c, "name");
        ArenaConfig cfg = ClayArena.config();
        boolean was = cfg.panelCrew.removeIf(x -> x.equalsIgnoreCase(n));
        if (add) cfg.panelCrew.add(n);
        ConfigIO.save(cfg);
        return ok(c, add ? n + " may use the media control panel" : was ? n + " may no longer use the media control panel" : n + " was not on the list");
    }

    public static void register(CommandDispatcher<CommandSourceStack> d) {
        d.register(literal("arena").requires(s -> s.hasPermission(2)).then(literal("camera")
                .executes(c -> ok(c, "The stream's camera is " + (ClayArena.config().cameraPlayer.isBlank() ? "nobody yet: /arena camera me" : ClayArena.config().cameraPlayer)))
                .then(literal("me").executes(c -> {
                    ClayArena.config().cameraPlayer = c.getSource().getPlayerOrException().getGameProfile().getName();
                    ConfigIO.save(ClayArena.config());
                    return ok(c, "You are the stream's camera now");
                }))));
        d.register(literal("stadium").requires(s -> s.hasPermission(2)).then(literal("camera")
                .executes(c -> ok(c, ClayArena.match().stadium.set(null)))
                .then(literal("on").executes(c -> ok(c, ClayArena.match().stadium.set(true))))
                .then(literal("off").executes(c -> ok(c, ClayArena.match().stadium.set(false))))
                .then(literal("status").executes(c -> ok(c, ClayArena.match().stadium.status()))))
                .then(literal("split").executes(c -> ok(c, ClayArena.match().stadium.split(null)))
                        .then(literal("on").executes(c -> ok(c, ClayArena.match().stadium.split(true))))
                        .then(literal("off").executes(c -> ok(c, ClayArena.match().stadium.split(false)))))
                .then(literal("chatsplit").executes(c -> ok(c, ClayArena.match().stadium.chatSplit(null)))
                        .then(literal("on").executes(c -> ok(c, ClayArena.match().stadium.chatSplit(true))))
                        .then(literal("off").executes(c -> ok(c, ClayArena.match().stadium.chatSplit(false)))))
                .then(literal("auto").executes(c -> ok(c, ClayArena.match().stadium.focusAuto(c.getSource().getTextName()))))
                .then(literal("focus").then(argument("name", StringArgumentType.greedyString()).executes(c -> ok(c, CamFocus.run(ClayArena.match(),
                        new CamFocus.Order(false, StringArgumentType.getString(c, "name").replaceFirst("^@", "")), null, null, c.getSource().getTextName()).text()))))
                .then(literal("far").executes(c -> ok(c, ClayArena.match().stadium.far(null)))
                        .then(literal("on").executes(c -> ok(c, ClayArena.match().stadium.far(true))))
                        .then(literal("off").executes(c -> ok(c, ClayArena.match().stadium.far(false)))))
                .then(literal("protect").executes(c -> ok(c, ClayArena.match().stadium.protect(null)))
                        .then(literal("on").executes(c -> ok(c, ClayArena.match().stadium.protect(true))))
                        .then(literal("off").executes(c -> ok(c, ClayArena.match().stadium.protect(false))))));
        d.register(literal("arena").requires(s -> s.hasPermission(2))
                .then(literal("setup")
                        .executes(c -> setup(c, ClayArena.config().radius))
                        .then(argument("radius", IntegerArgumentType.integer(5, 20)).executes(c -> setup(c, IntegerArgumentType.getInteger(c, "radius")))))
                .then(literal("crew") // who may sit at the media control panel
                        .then(literal("list").executes(c -> ok(c, "Media control panel: operators" + (ClayArena.config().panelCrew.isEmpty() ? "" : " and " + String.join(", ", ClayArena.config().panelCrew)))))
                        .then(literal("add").then(argument("name", StringArgumentType.word()).executes(c -> crew(c, true))))
                        .then(literal("remove").then(argument("name", StringArgumentType.word()).executes(c -> crew(c, false)))))
                .then(literal("epic") // tests of the Epic Fight link
                        .then(literal("hold").requires(s -> Boolean.getBoolean("clayarena.epictest")) // only on a test server: it changes what they own
                                .then(argument("items", StringArgumentType.greedyString()).executes(c -> ok(c, ClayArena.match().epicHold(StringArgumentType.getString(c, "items"))))))
                        .then(literal("on").executes(c -> { ClayArena.config().epicFight = true; return ok(c, "Epic Fight on until the next reload"); }))
                        .then(literal("off").executes(c -> { ClayArena.config().epicFight = false; return ok(c, "Epic Fight off until the next reload"); }))
                        .then(literal("log").executes(c -> ok(c, "Epic Fight log " + ((EpicFight.log = !EpicFight.log) ? "on" : "off"))))
                        .then(literal("weapons").executes(c -> {
                            var m = (net.minecraft.world.entity.Mob) net.minecraft.core.registries.BuiltInRegistries.ENTITY_TYPE.get(Soldiers.SOLDIER_ID).create(c.getSource().getLevel());
                            m.getAttribute(net.minecraft.world.entity.ai.attributes.Attributes.SCALE).setBaseValue(Soldiers.size());
                            m.moveTo(c.getSource().getPosition());
                            m.setNoGravity(true);
                            c.getSource().getLevel().addFreshEntity(m);
                            String s = EpicFight.weapons(m);
                            m.discard();
                            return ok(c, s);
                        })))
                .then(literal("protect")
                        .then(literal("on").executes(c -> protect(c, true)))
                        .then(literal("off").executes(c -> protect(c, false))))
                .then(literal("showcase").executes(c -> ok(c, ClayArena.match().showcase.toggle(c.getSource().getPlayerOrException(), false)))
                        .then(literal("dances").executes(c -> ok(c, ClayArena.match().showcase.dances(c.getSource().getPlayerOrException()))))
                        .then(literal("impact").executes(c -> ok(c, ClayArena.match().showcase.toggle(c.getSource().getPlayerOrException(), true)))))
                .then(literal("impact").executes(c -> ok(c, ClayArena.match().impactFrames(null)))
                        .then(literal("on").executes(c -> ok(c, ClayArena.match().impactFrames(true))))
                        .then(literal("off").executes(c -> ok(c, ClayArena.match().impactFrames(false))))
                        .then(literal("test").executes(c -> ok(c, ClayArena.match().impactTest()))))
                .then(literal("join").then(argument("user", StringArgumentType.word())
                        .executes(c -> fake(c, "join", 1, null, 0))))
                .then(literal("like").then(argument("user", StringArgumentType.word()).then(argument("count", IntegerArgumentType.integer(1, 100000))
                        .executes(c -> fake(c, "like", IntegerArgumentType.getInteger(c, "count"), null, 0)))))
                .then(literal("gift").then(argument("user", StringArgumentType.word()).then(argument("gift", StringArgumentType.string())
                        .executes(c -> fake(c, "gift", 1, StringArgumentType.getString(c, "gift"), 0))
                        .then(argument("count", IntegerArgumentType.integer(1, 100))
                                .executes(c -> fake(c, "gift", IntegerArgumentType.getInteger(c, "count"), StringArgumentType.getString(c, "gift"), 0))
                                .then(argument("diamonds", IntegerArgumentType.integer(0, 100000))
                                        .executes(c -> fake(c, "gift", IntegerArgumentType.getInteger(c, "count"), StringArgumentType.getString(c, "gift"),
                                                IntegerArgumentType.getInteger(c, "diamonds"))))))))
                .then(literal("item").then(argument("ability", StringArgumentType.word())
                        .suggests((c, b) -> net.minecraft.commands.SharedSuggestionProvider.suggest(Match.abilities(), b))
                        .executes(c -> item(c, 2, 20))
                        .then(argument("amount", com.mojang.brigadier.arguments.DoubleArgumentType.doubleArg(0.1, 1000))
                                .executes(c -> item(c, com.mojang.brigadier.arguments.DoubleArgumentType.getDouble(c, "amount"), 20))
                                .then(argument("seconds", IntegerArgumentType.integer(1, 600))
                                        .executes(c -> item(c, com.mojang.brigadier.arguments.DoubleArgumentType.getDouble(c, "amount"), IntegerArgumentType.getInteger(c, "seconds")))))))
                .then(literal("cast").then(argument("user", StringArgumentType.word()).then(argument("spell", StringArgumentType.word())
                        .executes(c -> ok(c, ClayArena.match().magic.test(StringArgumentType.getString(c, "user"), StringArgumentType.getString(c, "spell"), 1)))
                        .then(argument("level", IntegerArgumentType.integer(1, 10)).executes(c -> ok(c, ClayArena.match().magic.test(
                                StringArgumentType.getString(c, "user"), StringArgumentType.getString(c, "spell"), IntegerArgumentType.getInteger(c, "level"))))))))
                .then(literal("mark").then(argument("kind", IntegerArgumentType.integer(0, GodWand.MARK_GOD + GodMore.LAST)).then(argument("hard", IntegerArgumentType.integer(1, 100))
                        .executes(c -> ok(c, ClayArena.match().god.testMark(IntegerArgumentType.getInteger(c, "kind"), IntegerArgumentType.getInteger(c, "hard")))))))
                .then(literal("crack").then(argument("hard", IntegerArgumentType.integer(1, 100)).executes(c -> ok(c, Cracks.test(c.getSource().getPlayerOrException(), IntegerArgumentType.getInteger(c, "hard"))))))
                .then(literal("shield").then(argument("hard", IntegerArgumentType.integer(1, 200)).executes(c -> ok(c, ClayArena.match().god.testShield(IntegerArgumentType.getInteger(c, "hard"))))))
                .then(literal("book").then(argument("user", StringArgumentType.word()).then(argument("level", IntegerArgumentType.integer(1, 10))
                        .executes(c -> ok(c, ClayArena.match().giveBook(StringArgumentType.getString(c, "user"), IntegerArgumentType.getInteger(c, "level")))))))
                .then(literal("god").then(argument("user", StringArgumentType.word()).then(argument("level", IntegerArgumentType.integer(1, GodMore.LAST))
                        .executes(c -> ok(c, ClayArena.match().god.test(StringArgumentType.getString(c, "user"), IntegerArgumentType.getInteger(c, "level")))))))
                .then(literal("test").executes(c -> {
                    ClayArena.ingest().offer(new ViewerEvent("join", "test:TestRed", "TestRed", 1, null, 0, null, null));
                    ClayArena.ingest().offer(new ViewerEvent("join", "test:TestBlue", "TestBlue", 1, null, 0, null, null));
                    return ok(c, "Added TestRed and TestBlue: the match starts on its own");
                }))
                .then(literal("hammer").executes(c -> {
                            for (Hammers.Kind k : Hammers.Kind.values()) hand(c, k);
                            return ok(c, "Kick, kick on all platforms, ban, ban on all platforms");
                        })
                        .then(argument("which", StringArgumentType.word())
                                .suggests((c, b) -> net.minecraft.commands.SharedSuggestionProvider.suggest(java.util.Arrays.stream(Hammers.Kind.values()).map(k -> k.name().toLowerCase(java.util.Locale.ROOT)), b))
                                .executes(c -> {
                                    for (Hammers.Kind k : Hammers.Kind.values()) if (k.name().equalsIgnoreCase(StringArgumentType.getString(c, "which"))) {
                                        hand(c, k);
                                        return ok(c, "Here is the " + k.title);
                                    }
                                    return ok(c, "kick, kick_all, ban or ban_all");
                                })))
                .then(literal("bans").executes(c -> ok(c, ClayArena.match().bans.list())))
                .then(literal("unban").then(argument("name", StringArgumentType.greedyString())
                        .suggests((c, b) -> net.minecraft.commands.SharedSuggestionProvider.suggest(ClayArena.match().bans.handles(), b))
                        .executes(c -> ok(c, ClayArena.match().bans.unban(StringArgumentType.getString(c, "name"), c.getSource().getTextName())))))
                .then(literal("sitout").executes(c -> ok(c, ClayArena.match().sitOut(c.getSource().getPlayerOrException().getGameProfile().getName(), null)))
                        .then(argument("user", StringArgumentType.greedyString()).executes(c -> ok(c, ClayArena.match().sitOut(StringArgumentType.getString(c, "user"), null)))))
                .then(literal("press").then(argument("button", StringArgumentType.word())
                        .executes(c -> ok(c, ClayArena.match().station(StringArgumentType.getString(c, "button"), null)))))
                .then(literal("room").executes(c -> ok(c, ClayArena.match().room(c.getSource().getPlayer()))))
                .then(literal("next").executes(c -> ok(c, ClayArena.match().station("next", null))))
                .then(literal("king").executes(c -> ok(c, ClayArena.match().wantKing())))
                .then(literal("rvb").executes(c -> ok(c, ClayArena.match().rvb.button("rvb")))
                        .then(literal("start").executes(c -> ok(c, ClayArena.match().rvb.start())))
                        .then(literal("stop").executes(c -> ok(c, ClayArena.match().rvb.stop())))
                        .then(literal("visit").executes(c -> ok(c, ClayArena.match().rvb.visit(c.getSource().getPlayer()))))
                        .then(literal("rebuild").then(literal("everything").executes(c -> ok(c, ClayArena.match().rvb.rebuild()))))
                        .then(literal("check").executes(c -> ok(c, ClayArena.match().rvb.extras.check())))
                        .then(literal("biome").executes(c -> ok(c, ClayArena.match().rvb.land.set(null)))
                                .then(literal("check").executes(c -> ok(c, RvbLand.check() + "\n" + ClayArena.match().rvb.land.proof())))
                                .then(argument("name", StringArgumentType.word())
                                        .suggests((c, b) -> net.minecraft.commands.SharedSuggestionProvider.suggest(RvbLand.names(), b))
                                        .executes(c -> ok(c, ClayArena.match().rvb.land.set(StringArgumentType.getString(c, "name"))))))
                        .then(literal("status").executes(c -> ok(c, ClayArena.match().rvb.status()))))
                .then(literal("flag").executes(c -> ok(c, ClayArena.match().flags.list()))
                        .then(literal("list").executes(c -> ok(c, ClayArena.match().flags.list())))
                        .then(literal("who").executes(c -> ok(c, ClayArena.match().flags.who())))
                        .then(literal("first").executes(c -> ok(c, ClayArena.match().flags.again())))
                        .then(literal("give").then(argument("name", StringArgumentType.greedyString()).executes(c -> ok(c, ClayArena.match().flags.give(c.getSource().getPlayerOrException(), StringArgumentType.getString(c, "name"))))))
                        .then(literal("remove").then(argument("name", StringArgumentType.greedyString()).executes(c -> ok(c, ClayArena.match().flags.remove(StringArgumentType.getString(c, "name")))))))
                .then(literal("versus").executes(c -> ok(c, ClayArena.match().versus.status()))
                        .then(literal("new").executes(c -> ok(c, ClayArena.match().versus.use(true))))
                        .then(literal("old").executes(c -> ok(c, ClayArena.match().versus.use(false))))
                        .then(literal("build").executes(c -> ok(c, ClayArena.match().versus.build(false))))
                        .then(literal("rebuild").then(literal("everything").then(argument("grow", IntegerArgumentType.integer(1, 12))
                                .executes(c -> ok(c, ClayArena.match().versus.rebuild(IntegerArgumentType.getInteger(c, "grow")))))))
                        .then(literal("visit").executes(c -> ok(c, ClayArena.match().versus.visit(c.getSource().getPlayer()))))
                        .then(literal("biome").executes(c -> ok(c, ClayArena.match().versus.set(null)))
                                .then(literal("check").executes(c -> ok(c, ClayArena.match().versus.check())))
                                .then(argument("name", StringArgumentType.word())
                                        .suggests((c, b) -> net.minecraft.commands.SharedSuggestionProvider.suggest(RvbLand.names(), b))
                                        .executes(c -> ok(c, ClayArena.match().versus.set(StringArgumentType.getString(c, "name")))))))
                .then(literal("extraction").executes(c -> ok(c, ClayArena.match().station(Extraction.ID, null)))
                        .then(literal("start").executes(c -> ok(c, ClayArena.match().ex.start())))
                        .then(literal("stop").executes(c -> ok(c, ClayArena.match().ex.stop())))
                        .then(literal("visit").executes(c -> ok(c, ClayArena.match().ex.visit(c.getSource().getPlayer()))))
                        .then(literal("rebuild").then(literal("everything").executes(c -> ok(c, ClayArena.match().ex.rebuild()))))
                        .then(literal("join").then(argument("user", StringArgumentType.greedyString()).executes(c -> ok(c, ClayArena.match().run(StringArgumentType.getString(c, "user"), true)))))
                        .then(literal("out").then(argument("user", StringArgumentType.greedyString()).executes(c -> ok(c, ClayArena.match().run(StringArgumentType.getString(c, "user"), false)))))
                        .then(literal("biome").executes(c -> ok(c, ClayArena.match().ex.land.set(null)))
                                .then(literal("check").executes(c -> ok(c, ClayArena.match().ex.land.proof())))
                                .then(argument("name", StringArgumentType.word())
                                        .suggests((c, b) -> net.minecraft.commands.SharedSuggestionProvider.suggest(RvbLand.names(), b))
                                        .executes(c -> ok(c, ClayArena.match().ex.land.set(StringArgumentType.getString(c, "name"))))))
                        .then(literal("drop").executes(c -> ok(c, java.util.Objects.requireNonNullElse(ClayArena.match().ex.supply(null), "Extraction is off, or enough lies there already"))))
                        .then(literal("status").executes(c -> ok(c, ClayArena.match().ex.status()))))
                .then(literal("likes").executes(c -> ok(c, LikeRecord.status(ClayArena.config())))
                        .then(literal("goal").then(argument("likes", LongArgumentType.longArg(1)).executes(c -> {
                            ClayArena.config().likeGoal = LongArgumentType.getLong(c, "likes");
                            ConfigIO.save(ClayArena.config());
                            return ok(c, LikeRecord.status(ClayArena.config()));
                        })))
                        .then(literal("add").then(argument("likes", LongArgumentType.longArg()).executes(c -> ok(c, LikeRecord.add(LongArgumentType.getLong(c, "likes")))))))
                .then(literal("dropparty").executes(c -> ok(c, ClayArena.match().party.press(0)))
                        .then(literal("status").executes(c -> ok(c, ClayArena.match().party.status())))
                        .then(argument("items", IntegerArgumentType.integer(1, 1000)).executes(c -> ok(c, ClayArena.match().party.press(IntegerArgumentType.getInteger(c, "items"))))))
                .then(literal("leaderboard").executes(c -> ok(c, "Wins: " + ClayArena.match().mvp.topWins(10) + " Stats: " + ClayArena.match().mvp.funStats())).then(literal("reset").executes(c -> {
                    ClayArena.match().mvp.newStream();
                    return ok(c, "The stream leaderboard starts over");
                })))
                .then(literal("gear").executes(c -> { // everything gifts can give, one line each
                    var l = GearPool.list(ClayArena.config());
                    java.nio.file.Path f = net.neoforged.fml.loading.FMLPaths.GAMEDIR.get().resolve("logs").resolve("clayarena-gear.txt");
                    try {
                        java.nio.file.Files.write(f, l);
                    } catch (java.io.IOException e) {
                        return ok(c, "Could not write " + f);
                    }
                    return ok(c, l.size() + " items gifts can give, listed in logs/clayarena-gear.txt");
                }))
                .then(literal("banners")
                        .then(literal("hang").executes(c -> ok(c, ClayArena.match().banners.hang())))
                        .then(literal("reload").executes(c -> {
                            ClayArena.match().mvp.load();
                            return ok(c, "Reloaded config/clayarena-mvp.json");
                        })))
                .then(literal("underdog").then(argument("name", StringArgumentType.greedyString())
                        .executes(c -> ok(c, ClayArena.match().mvp.underdog(StringArgumentType.getString(c, "name"))))))
                .then(literal("og")
                        .then(literal("add").then(argument("name", StringArgumentType.greedyString())
                                .executes(c -> ok(c, ClayArena.match().banners.og(StringArgumentType.getString(c, "name"), true, c.getSource().getPlayer())))))
                        .then(literal("remove").then(argument("name", StringArgumentType.greedyString())
                                .executes(c -> ok(c, ClayArena.match().banners.og(StringArgumentType.getString(c, "name"), false, c.getSource().getPlayer()))))))
                .then(literal("rescan").executes(c -> ok(c, ClayArena.match().rescan())))
                .then(literal("buttons").executes(c -> ok(c, ClayArena.match().calibrateButtons())))
                .then(literal("barrels").executes(c -> ok(c, ClayArena.match().calibrateBarrels())))
                .then(literal("end").executes(c -> ok(c, ClayArena.match().endNow())))
                .then(literal("reset").executes(c -> {
                    ClayArena.match().station("reset", null);
                    return ok(c, "Arena reset, the top 10 too");
                }))
                .then(literal("status").executes(ArenaCommands::status))
                .then(literal("queue").executes(c -> ok(c, "Queue: " + ClayArena.match().queueLine(10))))
                .then(literal("crowd").executes(c -> ok(c, ClayArena.match().crowdLine()))
                        .then(argument("name", com.mojang.brigadier.arguments.StringArgumentType.greedyString()).executes(c -> ok(c, ClayArena.match().whereIs(com.mojang.brigadier.arguments.StringArgumentType.getString(c, "name"))))))
                .then(literal("reload").executes(c -> {
                    ClayArena.reload();
                    return ok(c, "Reloaded config/clayarena.json (combat changes apply from the next match)");
                }))
                .then(literal("feed").then(literal("on").executes(c -> feed(c, true))).then(literal("off").executes(c -> feed(c, false))))
                .then(literal("cam").then(argument("mode", StringArgumentType.word())
                        .suggests((c, b) -> {
                            for (String s : new String[]{"orbit", "close", "overhead", "red", "blue", "free"}) b.suggest(s);
                            return b.buildFuture();
                        })
                        .executes(c -> {
                            ServerPlayer p = c.getSource().getPlayerOrException();
                            return ok(c, Camera.set(p, StringArgumentType.getString(c, "mode"), ClayArena.match()));
                        }))));
    }

    private static int setup(CommandContext<CommandSourceStack> c, int radius) {
        ArenaConfig cfg = ClayArena.config();
        ServerLevel level = c.getSource().getLevel();
        MinecraftServer server = c.getSource().getServer();
        BlockPos pos = BlockPos.containing(c.getSource().getPosition());
        Match m = ClayArena.match();
        m.reset();
        cfg.radius = radius;
        cfg.center = new int[]{pos.getX(), pos.getY(), pos.getZ()};
        cfg.dimension = level.dimension().location().toString();
        ConfigIO.save(cfg);
        int n = ArenaBuilder.build(level, pos, radius, Station.list());
        m.relayout();
        var rules = level.getGameRules();
        rules.getRule(GameRules.RULE_DOMOBSPAWNING).set(false, server);
        rules.getRule(GameRules.RULE_DO_PATROL_SPAWNING).set(false, server);
        rules.getRule(GameRules.RULE_DO_TRADER_SPAWNING).set(false, server);
        rules.getRule(GameRules.RULE_DO_WARDEN_SPAWNING).set(false, server);
        rules.getRule(GameRules.RULE_DOINSOMNIA).set(false, server);
        rules.getRule(GameRules.RULE_MOBGRIEFING).set(false, server);
        rules.getRule(GameRules.RULE_DAYLIGHT).set(false, server);
        rules.getRule(GameRules.RULE_WEATHER_CYCLE).set(false, server);
        level.setDayTime(6000);
        level.setWeatherParameters(1_000_000, 0, false, false);
        // remove any mobs already standing around
        var box = new net.minecraft.world.phys.AABB(pos).inflate(64);
        for (var e : level.getEntitiesOfClass(net.minecraft.world.entity.Mob.class, box, e -> !e.getTags().contains(Soldiers.TAG) && !e.getTags().contains(Soldiers.AUDIENCE_TAG))) e.discard();
        return ok(c, "Built the arena (" + n + " blocks, radius " + radius + "). Mob spawning off, noon, clear sky. "
                + "The test buttons are behind the south stands (walk through the tunnel).");
    }

    private static void hand(CommandContext<CommandSourceStack> c, Hammers.Kind k) throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        ServerPlayer p = c.getSource().getPlayerOrException();
        var s = Hammers.stack(k);
        if (!p.getInventory().add(s)) p.drop(s, false);
    }

    private static int protect(CommandContext<CommandSourceStack> c, boolean on) {
        ClayArena.config().protect = on;
        ConfigIO.save(ClayArena.config());
        return ok(c, "Arena protection " + (on ? "ON" : "OFF"));
    }

    private static int fake(CommandContext<CommandSourceStack> c, String type, int count, String gift, int diamonds) {
        String user = StringArgumentType.getString(c, "user");
        ClayArena.ingest().offer(new ViewerEvent(type, "test:" + user, user, count, gift, diamonds, null, null));
        return ok(c, "Queued " + type + " from " + user);
    }

    private static int feed(CommandContext<CommandSourceStack> c, boolean on) {
        ClayArena.match().hud.chatFeed = on;
        return ok(c, "Arena chat feed " + (on ? "on" : "off"));
    }

    private static int status(CommandContext<CommandSourceStack> c) {
        Match m = ClayArena.match();
        Ingest in = ClayArena.ingest();
        String s = "Match " + (m.finished + 1) + " " + m.phase + " | bridge " + (in.listening() ? "listening on " + ClayArena.config().port : "NOT listening")
                + " | events " + in.received + " ok, " + in.rejected + " rejected | viewers " + m.viewers.all().size() + ", seated " + m.seated()
                + ", in line " + m.queueSize() + " | protect " + (ClayArena.config().protect ? "on" : "off");
        if (m.duel != null && m.duel.f.length > 1) {
            var r = m.duel.f[0];
            var b = m.duel.f[1];
            s += String.format(" | RED %s %.0f/%.0f | BLUE %s %.0f/%.0f", r.viewer.name, r.health, r.maxHealth, b.viewer.name, b.health, b.maxHealth);
        }
        if (m.kingLine() != null) s += " | " + m.kingLine();
        return ok(c, s);
    }

    private static int ok(CommandContext<CommandSourceStack> c, String msg) {
        c.getSource().sendSuccess(() -> Component.literal(msg), false);
        return 1;
    }

    /** An ability as an item in your hand, to put in a gift barrel. */
    private static int item(CommandContext<CommandSourceStack> c, double amount, int seconds) throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        var s = Match.ability(StringArgumentType.getString(c, "ability"), amount, seconds);
        if (s == null) return ok(c, "Abilities: " + String.join(", ", Match.abilities()));
        String n = s.getHoverName().getString();
        ServerPlayer p = c.getSource().getPlayerOrException();
        if (!p.getInventory().add(s)) p.drop(s, false);
        return ok(c, "Here is a " + n + ". Put it in a gift barrel and that gift gives it.");
    }
}
