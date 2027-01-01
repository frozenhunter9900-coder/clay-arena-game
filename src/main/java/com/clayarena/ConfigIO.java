package com.clayarena;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/** Reads and writes config/clayarena.json. A missing file is created with the defaults. */
public final class ConfigIO {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();

    /** Bump when defaults change in a way old files must pick up. */
    public static final int VERSION = 23;

    private ConfigIO() {}

    /** Older files: take the new combat defaults once (no like cap, many more blocks and parries). */
    private static void migrate(ArenaConfig cfg) {
        if (cfg.configVersion >= VERSION) return;
        ArenaConfig d = new ArenaConfig();
        if (cfg.configVersion < 23) cfg.stadiumChatSplit = d.stadiumChatSplit; // the chat split on
        if (cfg.configVersion < 22 && cfg.fighterScale == 0.3) cfg.fighterScale = d.fighterScale; // everybody as big as in the stands
        if (cfg.configVersion < 21 && cfg.rvbBreakSeconds == 45) cfg.rvbBreakSeconds = d.rvbBreakSeconds; // 90 seconds too
        if (cfg.configVersion < 21 && cfg.rvbWaveSeconds == 30) cfg.rvbWaveSeconds = d.rvbWaveSeconds; // 90 seconds
        if (cfg.configVersion < 20) cfg.modeOdds = d.modeOdds; // team fights up to 5v5 are the common events, free-for-alls rare
        if (cfg.configVersion < 19) { // more gifts that do damage by themselves
            cfg.tiers = d.tiers;
            cfg.giftPowers = d.giftPowers;
        }
        if (cfg.configVersion < 18) { // dodge out of blows (YOMIM), fumbled blocks, armor from cheap gifts
            cfg.parryChance = d.parryChance;
            cfg.dodgeChance = d.dodgeChance;
            cfg.sideStepShare = d.sideStepShare;
            cfg.tiers = d.tiers;
        }
        if (cfg.configVersion < 17) { // no teleporting the moment a walker catches a corner
            cfg.walkStuckTicks = d.walkStuckTicks;
            cfg.collectStuckTicks = d.collectStuckTicks;
        }
        if (cfg.configVersion < 16) { // dodge and side-step a lot more
            cfg.dodgeChance = d.dodgeChance;
            cfg.sideStepShare = d.sideStepShare;
        }
        if (cfg.configVersion < 15) { // still hugging: wider spacing, faster back-steps
            cfg.spacingMargin = d.spacingMargin;
            cfg.stepInTicks = d.stepInTicks;
            cfg.backStepSpeed = d.backStepSpeed;
        }
        if (cfg.configVersion < 14) { // spacing, shorter reach, more dodges, particles 25% smaller, 3 seats a block
            cfg.bcReachScale = d.bcReachScale;
            cfg.dodgeChance = d.dodgeChance;
            cfg.sideStepShare = d.sideStepShare;
            cfg.maxAudience = Math.max(cfg.maxAudience, d.maxAudience);
        }
        if (cfg.configVersion < 12) cfg.healMaxPerGift = d.healMaxPerGift; // roses overheal, no cap
        if (cfg.configVersion < 14) { // effects 25% smaller, twice
            cfg.slashScale = d.slashScale;
            cfg.particleScale = d.particleScale;
            cfg.fireworkScale = d.fireworkScale;
        }
        if (cfg.configVersion < 11) { // bars under the name, bouquets heal
            cfg.nameTagLift = d.nameTagLift;
            cfg.roseWords = d.roseWords;
        }
        if (cfg.configVersion < 10) { // body motion 1:1 with the player animation, soldier-sized
            cfg.bodyTwist = d.bodyTwist;
            cfg.shieldBlockBonus = d.shieldBlockBonus;
            cfg.healthBarOffset = d.healthBarOffset;
            cfg.bodyLean = d.bodyLean; // The streamer: no whole-body lean at all
            cfg.bodyShift = d.bodyShift;
        }
        if (cfg.configVersion >= 8) {
            cfg.configVersion = VERSION;
            save(cfg);
            return;
        }
        cfg.strengthPerTap = d.strengthPerTap;
        cfg.strengthCap = d.strengthCap;
        cfg.parryStaggerTicks = d.parryStaggerTicks;
        cfg.lightBlockStunTicks = d.lightBlockStunTicks;
        cfg.heavyBlockStunTicks = d.heavyBlockStunTicks;
        cfg.cancelToDefendChance = d.cancelToDefendChance;
        cfg.parryPunish = d.parryPunish;
        cfg.attackIntervalMinTicks = d.attackIntervalMinTicks;
        cfg.attackIntervalMaxTicks = d.attackIntervalMaxTicks;
        cfg.parryChance = d.parryChance;
        cfg.blockChance = d.blockChance;
        cfg.dodgeChance = d.dodgeChance;
        cfg.sideStepShare = d.sideStepShare;
        cfg.reactionMinTicks = d.reactionMinTicks;
        cfg.reactionMaxTicks = d.reactionMaxTicks;
        cfg.slashScale = d.slashScale;
        cfg.slashHeight = d.slashHeight;
        cfg.slashForward = d.slashForward;
        cfg.slashRollLeft = d.slashRollLeft;
        cfg.slashRollRight = d.slashRollRight;
        cfg.slashRollTop = d.slashRollTop;
        cfg.betterCombatTrails = true;
        cfg.tiers = d.tiers; // gift tiers: fewer unblockable blows
        cfg.configVersion = VERSION;
        save(cfg);
        ClayArena.LOGGER.info("Clay Arena: config updated to the version {} combat defaults", VERSION);
    }

    public static Path path() {
        return net.neoforged.fml.loading.FMLPaths.CONFIGDIR.get().resolve("clayarena.json");
    }

    public static ArenaConfig load() {
        Path p = path();
        if (Files.exists(p)) {
            try (Reader r = Files.newBufferedReader(p, StandardCharsets.UTF_8)) {
                ArenaConfig cfg = GSON.fromJson(r, ArenaConfig.class);
                if (cfg != null) {
                    // fill anything a hand-edited file left out
                    ArenaConfig def = new ArenaConfig();
                    if (cfg.tiers == null || cfg.tiers.isEmpty()) cfg.tiers = def.tiers;
                    if (cfg.giftPowers == null) cfg.giftPowers = def.giftPowers;
                    if (cfg.modeOdds == null) cfg.modeOdds = def.modeOdds;
                    else for (var o : def.modeOdds.entrySet()) cfg.modeOdds.putIfAbsent(o.getKey(), o.getValue()); // game modes that came later
                    if (cfg.modeButtonsPlaced == null) cfg.modeButtonsPlaced = def.modeButtonsPlaced;
                    if (cfg.roomButtonsPlaced == null) cfg.roomButtonsPlaced = def.roomButtonsPlaced;
                    if (cfg.restartScript == null) cfg.restartScript = def.restartScript;
                    if (cfg.roseWords == null) cfg.roseWords = def.roseWords;
                    if (cfg.weapons == null || cfg.weapons.isEmpty()) cfg.weapons = def.weapons;
                    if (cfg.stickTiers == null) cfg.stickTiers = def.stickTiers;
                    if (cfg.excludedMaterials == null) cfg.excludedMaterials = def.excludedMaterials;
                    if (cfg.dimension == null) cfg.dimension = def.dimension;
                    if (cfg.betterCombatAnimations == null) cfg.betterCombatAnimations = def.betterCombatAnimations;
                    else def.betterCombatAnimations.forEach(cfg.betterCombatAnimations::putIfAbsent);
                    migrate(cfg);
                    return cfg;
                }
            } catch (Exception e) {
                ClayArena.LOGGER.error("Clay Arena: could not read {} ({}), using defaults", p, e.toString());
                return new ArenaConfig();
            }
        }
        ArenaConfig cfg = new ArenaConfig();
        cfg.configVersion = VERSION;
        save(cfg);
        return cfg;
    }

    public static void save(ArenaConfig cfg) {
        Path p = path();
        try {
            Files.createDirectories(p.getParent());
            Path part = p.resolveSibling(p.getFileName() + ".part"); // whole or not at all: a half-written file would lose the arena's place
            try (Writer w = Files.newBufferedWriter(part, StandardCharsets.UTF_8)) {
                GSON.toJson(cfg, w);
            }
            Files.move(part, p, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            ClayArena.LOGGER.error("Clay Arena: could not write {} ({})", p, e.toString());
        }
    }
}
