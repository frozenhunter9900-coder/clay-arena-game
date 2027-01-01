package com.clayarena;

import com.google.gson.Gson;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Random;

/**
 * The drop party: lots of okay things come down at every point of interest of the extraction arena. By command or
 * button, and by itself every cfg.dropPartyEvery likes of the LIVE. It only happens in Extraction: any other mode finishes its
 * match first, and is on again afterwards. The likes are TikTok's own total for the LIVE (the bridge sends it along with every
 * like); only without it, the likes that reach the arena are added up.
 * What it still owes is in config/clayarena-dropparty.json, so a crash neither repeats a party nor swallows it. Its things carry a
 * tag until somebody picks them up, and never come back from the saved world: what was picked up is in a sack, the rest falls again.
 * Server thread only, but for {@link #heard}.
 */
final class DropParty {
    static final String TAG = "clayarena_party";
    private static final Gson GSON = new Gson();

    /** What survives a restart. */
    static final class Saved {
        /** TikTok's number of the LIVE ("" = counted here), its likes so far, the total at which the next party is due, and when the last one was. */
        String room = "";
        long likes, next, since, lastLike;
        /** The step next was worked out with. */
        long step;
        /** A party is announced or on: how many things, how many of them somebody has, whose idea it was, the mode to go back to, and when it was last alive. */
        boolean party;
        int items, taken;
        String by = "", back;
        long at;
    }

    enum Stage { NONE, WAITING, COUNTDOWN, OPEN }

    private final Match match;
    private final Random random = new Random();
    Saved s = new Saved();
    Stage stage = Stage.NONE;
    private boolean loaded, asked, dirty;
    /** Server ticks. */
    private long notBefore, opened, ends, pressed = -1000;
    private int goal, fallen, wave;
    /** Its things that nobody has picked up yet. */
    private final List<ItemEntity> lying = new ArrayList<>();
    private List<DropSpots.Spot> spots = List.of();

    DropParty(Match match) { this.match = match; }

    private ArenaConfig cfg() { return match.config(); }

    private long now() { return match.level().getServer().getTickCount(); }

    // ---- likes ----------------------------------------------------------------------------------------------------

    private record Total(String room, long likes) {}
    private static volatile Total total;
    /** No likes for this long: another stream. */
    private static final long PAUSE = 2 * 3_600_000L;

    /** TikTok's own total for a LIVE, out of the bridge's message (any thread). LIVEs are numbered upwards: an older one is not news. */
    static synchronized void heard(String room, long likes) {
        if (room == null || !room.matches("\\d{1,18}|[1-8]\\d{18}") || likes <= 0) return;
        Total t = total;
        if (t == null || Long.parseLong(room) > Long.parseLong(t.room) || room.equals(t.room) && likes > t.likes) total = new Total(room, likes);
    }

    /** Likes that reached the arena: only counted while TikTok's total is unknown. */
    void counted(ViewerEvent e, int taps) {
        if (e.platform() == null || !loaded) return;
        long ms = System.currentTimeMillis(), quiet = ms - s.lastLike;
        s.lastLike = ms;
        if (quiet > PAUSE && s.since > 0) { // the hours between two streams are no waiting for likes
            s.since = Math.min(ms, s.since + quiet);
            dirty = true;
        }
        if (total != null) return;
        if (quiet > PAUSE) begins("", 0, ms); // nothing for two hours: another stream
        if (!s.room.isEmpty()) return;
        s.likes += taps;
        dirty = true;
    }

    /** Another LIVE. What it had before we first heard of it was before our time: no party for that. With cfg.dropPartyCarryOver it goes on where the last LIVE ended. */
    private void begins(String room, long likes, long ms) {
        begins(s, cfg(), room, likes, ms);
        dirty = true;
        ClayArena.LOGGER.info("Clay Arena drop party: a new LIVE {} at {} likes, the first party at {}", room.isEmpty() ? "(likes counted here)" : room, likes, s.step > 0 ? s.next : "never");
    }

    static long after(long likes, long step) { return step <= 0 ? Long.MAX_VALUE : (likes / step + 1) * step; }

    static void begins(Saved s, ArenaConfig cfg, String room, long likes, long ms) {
        // (likes counted here belong to this same LIVE once its total comes in: nothing to carry then)
        boolean carry = cfg.dropPartyCarryOver && s.since > 0 && s.step > 0 && s.step == cfg.dropPartyEvery && (!s.room.isEmpty() || room.isEmpty());
        s.next = carry ? carried(s.next, s.likes) : after(likes, cfg.dropPartyEvery);
        if (!carry) s.since = ms;
        s.room = room;
        s.likes = likes;
        s.step = cfg.dropPartyEvery;
    }

    /** What was still missing when the last LIVE ended, counted from the new one's 0. */
    static long carried(long next, long likes) { return Math.max(1, next - likes); }

    private void likes() {
        long ms = System.currentTimeMillis();
        Total t = total;
        if (t != null && !t.room.equals(s.room) && (s.room.isEmpty() || Long.parseLong(t.room) > Long.parseLong(s.room))) begins(t.room, t.likes, ms);
        else if (t != null && t.room.equals(s.room) && t.likes > s.likes) {
            s.likes = t.likes;
            dirty = true;
        }
        if (s.step != cfg().dropPartyEvery) { // the setting was changed
            s.step = cfg().dropPartyEvery;
            s.next = after(s.likes, s.step);
            dirty = true;
        }
        if (s.step <= 0 || s.likes < s.next || stage != Stage.NONE || s.since == 0) return; // (one that is on is finished first; this one stays due)
        long marks = (s.likes - s.next) / s.step + 1;
        int items = (int) Math.min(cfg().dropPartyMostItems, amount((ms - s.since) / 3_600_000.0 / marks, cfg()) * marks);
        long mark = s.next + (marks - 1) * s.step;
        String by = mark % s.step == 0 ? String.format(Locale.US, "%,d LIKES", mark) : String.format(Locale.US, "%,d MORE LIKES", s.step); // (carried over: not a round number of this LIVE)
        s.next = mark + s.step;
        s.since = ms;
        start(items, by); // (writes both down at once: this mark is done, this party is owed)
    }

    /** How many things for a step of likes that took this long: few when they come often, many when they are rare. */
    static int amount(double hours, ArenaConfig cfg) {
        return (int) Math.max(cfg.dropPartyFewestItems, Math.min(cfg.dropPartyMostItems, Math.round(hours * cfg.dropPartyItemsPerHour)));
    }

    // ---- on and off -----------------------------------------------------------------------------------------------

    /** The command or the button: starts one; while one is announced or on: stops it. */
    String press(int items) {
        long t = now();
        boolean twice = t - pressed < 40;
        pressed = t;
        if (twice) return "Once is enough (press again in a moment to stop it)";
        if (stage != Stage.NONE) {
            match.feed.add("The drop party is called off", Feed.GOLD);
            stop("called off by hand", true);
            return "Drop party stopped";
        }
        if (cfg().center == null) return "Build the arena first";
        start(Math.min(items > 0 ? items : cfg().dropPartyItems, cfg().dropPartyMostItems), "");
        return "Drop party with " + s.items + " items" + (match.ex.on() ? "" : ", in Extraction after this match") + " (again: stop it)";
    }

    private void start(int items, String by) {
        s.party = true;
        s.items = Math.max(1, items);
        s.taken = 0;
        s.by = by;
        s.back = null;
        begin(0);
        save();
        match.hud.title(match.level().getServer(), "DROP PARTY!", by.isEmpty() ? "Loot is coming in Extraction" : by + "! Loot is coming in Extraction");
        match.feed.add((by.isEmpty() ? "" : by + "! ") + "DROP PARTY: " + s.items + " items" + (match.ex.on() ? "!" : ", in Extraction after this match!"), Feed.GOLD);
        ClayArena.LOGGER.info("Clay Arena drop party: {} items, {}", s.items, by.isEmpty() ? "by hand" : by);
    }

    private void begin(int wait) {
        stage = Stage.WAITING;
        asked = false;
        notBefore = now() + wait;
        tell();
    }

    /** goBack: the mode that was on before comes back, and everybody walks out of Extraction with what they found. */
    private void stop(String why, boolean goBack) {
        ClayArena.LOGGER.info("Clay Arena drop party: {}, {} of {} items picked up", why, s.taken, s.items);
        boolean waiting = stage == Stage.WAITING;
        String back = s.back;
        stage = Stage.NONE;
        s.party = false;
        s.back = null;
        save();
        GuardNet.tvParty(0, 0, "", false);
        if (!goBack) return;
        if (waiting) { // Extraction was only asked for because of it
            if (asked && match.ex.wanted()) match.ex.button(Extraction.ID);
            else if (asked && match.rvb.on() && match.rvb.leavesFor(Extraction.ID)) match.rvb.button(Extraction.ID);
        } else if (back != null && cfg().dropPartyGoBack && match.ex.on() && !match.ex.ending()) match.station(back, null);
    }

    /** The world closes: whatever is still owed falls after the restart, so what lies there goes. */
    void close() {
        if (!loaded) return;
        count();
        for (ItemEntity it : lying) if (!it.isRemoved()) it.discard();
        lying.clear();
        save();
        stage = Stage.NONE;
    }

    /** The arena is reset: over. */
    void reset() { if (stage != Stage.NONE) stop("the arena was reset", false); }

    // ---- the party ------------------------------------------------------------------------------------------------

    void tick() {
        long t = now();
        if (!loaded) {
            loaded = true;
            load();
            if (s.party && System.currentTimeMillis() - s.at < cfg().dropPartyResumeMinutes * 60_000L && s.taken < s.items) {
                ClayArena.LOGGER.info("Clay Arena drop party: the game was closed during one, {} items are still to come", s.items - s.taken);
                begin(600);
            } else s.party = false;
        }
        if (t % 20 == 7) {
            likes();
            count();
            if (stage != Stage.NONE) {
                step(t);
                tell();
                if (t % 100 == 7) {
                    s.at = System.currentTimeMillis();
                    dirty = true;
                }
            } else if (!match.ex.on() && !lying.isEmpty()) { // never anybody's
                match.clearAway(new ArrayList<>(lying), "left over from the drop party");
                lying.clear();
            }
            if (dirty) save();
        }
        if ((stage == Stage.COUNTDOWN || stage == Stage.OPEN) && t % 10 == 0) for (DropSpots.Spot p : spots) beam(p.at());
    }

    private void step(long t) {
        Extraction ex = match.ex;
        if (stage == Stage.WAITING) {
            if (t < notBefore || match.viewers.all().stream().allMatch(v -> v.away)) return;
            if (ex.on()) {
                if (ex.ending()) return;
                stage = Stage.COUNTDOWN;
                ends = t + Math.max(5, cfg().dropPartyCountdown) * 20L;
                spots = DropSpots.of(match);
                match.hud.title(match.level().getServer(), "DROP PARTY!", "!join now, loot at " + spots.size() + " places");
                match.feed.add("DROP PARTY in " + cfg().dropPartyCountdown + " seconds at " + places() + ". !join to go in!", Feed.GOLD);
                return;
            }
            if (ex.building() || match.rvb.building()) return;
            if (!asked) {
                asked = true;
                if (s.back == null) s.back = match.rvb.on() ? "rvb" : Extraction.ID; // (its own button: back to the arena, whatever is played there)
                save();
                if (match.rvb.on() ? !match.rvb.leavesFor(Extraction.ID) : !ex.wanted())
                    ClayArena.LOGGER.info("Clay Arena drop party: {}", match.station(Extraction.ID, null));
            } else if (!ex.wanted() && !(match.rvb.on() && match.rvb.leavesFor(Extraction.ID))) stop("Extraction doesn't start or was called off", false);
            return;
        }
        if (!ex.on() || ex.ending()) { // another mode's button
            stop("Extraction was ended", false);
            return;
        }
        if (!ex.land.changing()) spots = DropSpots.of(match);
        if (stage == Stage.COUNTDOWN) {
            if (t < ends) return;
            stage = Stage.OPEN;
            opened = t;
            ends = t + Math.max(20, cfg().dropPartySeconds) * 20L;
            goal = s.items - s.taken;
            fallen = wave = 0;
            match.hud.title(match.level().getServer(), "DROP PARTY!", "Loot is falling, go get it!");
            match.feed.add("DROP PARTY! Loot is falling at " + places(), Feed.GOLD);
        }
        if (t >= ends) {
            match.hud.title(match.level().getServer(), "DROP PARTY OVER", s.taken + " items found");
            match.feed.add("The drop party is over, " + s.taken + " items found. !extract to keep yours!", Feed.GOLD);
            stop("over", true);
            return;
        }
        if (fallen >= goal || ex.land.changing()) return;
        // all of it comes down in the first part of the party, in waves, so there is time to get it out
        double last = (ends - opened) * Math.max(0.05, Math.min(1, cfg().dropPartyFallShare)), gap = Math.max(1, cfg().dropPartyWaveSeconds) * 20;
        int waves = (int) Math.max(1, Math.ceil(last / gap));
        if (t - opened < wave * gap) return;
        wave++;
        int due = wave >= waves ? goal : (int) Math.round((double) goal * wave / waves);
        for (; fallen < due; fallen++) fall(spots.get(fallen % spots.size()).at());
    }

    /** One thing, close around this place. */
    private void fall(Vec3 at) {
        ServerLevel level = match.level();
        ExtractionArena a = match.ex.arena();
        Vec3 m = a.middle(), p = null;
        for (int k = 0; k < 8 && (p == null || !a.free(p)); k++) {
            double w = random.nextDouble() * 2 * Math.PI, r = 1.5 + random.nextDouble() * Math.max(0, cfg().dropPartySpread - 1.5);
            double x = at.x - m.x + Math.cos(w) * r, z = at.z - m.z + Math.sin(w) * r, far = Math.hypot(x, z), most = ExtractionArena.FIELD - 3;
            if (far > most) {
                x *= most / far;
                z *= most / far;
            }
            p = a.ground(x, z);
        }
        ItemStack item = item(cfg(), random);
        ItemEntity it = new ItemEntity(level, p.x, p.y + 7, p.z, item);
        it.setDeltaMovement(Vec3.ZERO);
        it.setUnlimitedLifetime();
        it.setPickUpDelay(10);
        it.addTag(TAG);
        level.addFreshEntity(it);
        lying.add(it);
        level.sendParticles(ParticleTypes.FIREWORK, p.x, p.y + 7, p.z, 8, 0.2, 0.2, 0.2, 0.08);
        if (fallen % Math.max(1, spots.size() * 2) == 0) level.playSound(null, BlockPos.containing(p), SoundEvents.FIREWORK_ROCKET_TWINKLE, SoundSource.AMBIENT, 2f, 1f);
        ClayArena.LOGGER.info("Clay Arena drop party: {} {} falls", item.getCount(), item.getHoverName().getString());
    }

    /** Okay, not the best: gifts stay the way to that. No health and no single stick, those may be cleared off a full floor. */
    static ItemStack item(ArenaConfig cfg, Random r) {
        GearPool.Tier top = GearPool.Tier.IRON;
        try {
            top = GearPool.Tier.valueOf(cfg.dropPartyTopTier.toUpperCase(Locale.ROOT));
        } catch (RuntimeException e) {
            ClayArena.LOGGER.warn("Clay Arena: dropPartyTopTier: no tier called {}, iron it is", cfg.dropPartyTopTier);
        }
        GearPool.Tier tier = GearPool.Tier.at(top.ordinal() - r.nextInt(3));
        EquipmentSlot[] slots = {EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET};
        double k = r.nextDouble();
        ItemStack s = k < cfg.dropPartyArmor ? GearPool.armor(null, tier, slots[r.nextInt(4)], cfg, r)
                : k < cfg.dropPartyArmor + cfg.dropPartyShields ? GearPool.shield(tier, cfg, r)
                : k < cfg.dropPartyArmor + cfg.dropPartyShields + cfg.dropPartyBooks ? MagicGuard.book(1 + r.nextInt(2)) : ItemStack.EMPTY;
        return s.isEmpty() ? Gear.stickFor(2 + r.nextInt(Math.max(1, cfg.dropPartyMostSticks - 1)), cfg) : s;
    }

    /** Which of its things somebody has by now. */
    private void count() {
        int n = 0;
        for (var i = lying.iterator(); i.hasNext(); ) {
            ItemEntity it = i.next();
            if (!it.isRemoved()) continue;
            if (it.getRemovalReason() != null && it.getRemovalReason().shouldDestroy()) n++;
            i.remove();
        }
        if (n == 0 || stage != Stage.OPEN) return;
        s.taken += n;
        dirty = true;
    }

    /** A pillar of light over the place, seen from everywhere. No words in the world. */
    private void beam(Vec3 at) {
        ServerLevel level = match.level();
        for (ServerPlayer p : level.players()) level.sendParticles(p, ParticleTypes.END_ROD, true, at.x, at.y + 7, at.z, 12, 0.08, 3.5, 0.08, 0.002);
    }

    // ---- what the screens say -------------------------------------------------------------------------------------

    private int left() { return (int) Math.max(0, (ends - now() + 19) / 20); }

    private String places() {
        StringBuilder b = new StringBuilder();
        for (DropSpots.Spot p : spots) b.append(b.isEmpty() ? "" : ", ").append(p.name());
        return b.toString();
    }

    private void tell() {
        boolean known = stage == Stage.COUNTDOWN || stage == Stage.OPEN;
        GuardNet.tvParty(stage.ordinal(), known ? left() : 0, known ? places() : "", known && spots.stream().anyMatch(DropSpots.Spot::flag));
    }

    /** For the bar at the top of the streamer's screen. Null: nothing on; while the last match goes on, it takes turns with the match. */
    String line() {
        if (stage == Stage.NONE || stage == Stage.WAITING && now() / 100 % 2 == 0) return null;
        if (stage == Stage.WAITING) return "DROP PARTY COMING UP  |  " + (match.ex.on() ? "" : "in Extraction after this match  |  ") + "!join to go in";
        return String.format("DROP PARTY %s %d:%02d  |  %s  |  !join to go in", stage == Stage.OPEN ? "ON," : "IN", left() / 60, left() % 60, places());
    }

    String status() {
        return String.format(Locale.US, "Drop party: %s, %d of %d items picked up, %d on the ground | likes %,d (%s), next party at %s | back to %s", stage, s.taken, s.items, lying.size(), s.likes,
                s.room.isEmpty() ? "counted here" : "TikTok's total", s.step > 0 ? String.format(Locale.US, "%,d", s.next) : "never", s.back);
    }

    /** For the like tracker TV: likes since the last mark, and the likes from mark to mark (0: never by itself). */
    long[] meter() {
        if (s.step <= 0 || s.since == 0) return new long[]{0, Math.max(0, cfg().dropPartyEvery)};
        return new long[]{Math.max(0, Math.min(s.step, s.step - (s.next - s.likes))), s.step};
    }

    // ---- the file -------------------------------------------------------------------------------------------------

    private static Path file() { return ConfigIO.path().resolveSibling("clayarena-dropparty.json"); }

    private void load() {
        try {
            if (!Files.exists(file())) return;
            Saved r = GSON.fromJson(Files.readString(file()), Saved.class);
            if (r != null && r.room != null && r.by != null) s = r;
        } catch (IOException | RuntimeException e) {
            ClayArena.LOGGER.warn("Clay Arena drop party: could not read {}, likes start over: {}", file(), e.toString());
        }
    }

    private void save() {
        dirty = false;
        if (s.party) s.at = System.currentTimeMillis();
        try {
            Path f = file(), tmp = f.resolveSibling(f.getFileName() + ".tmp");
            Files.writeString(tmp, GSON.toJson(s));
            Files.move(tmp, f, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException e) {
            ClayArena.LOGGER.warn("Clay Arena drop party: could not write {}: {}", file(), e.toString());
        }
    }
}
