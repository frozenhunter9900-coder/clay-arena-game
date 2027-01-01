# Adding a game mode

First decide which of the two kinds it is.

| | Small mode | Big mode |
|---|---|---|
| Where | the normal versus floor | an arena of its own, hundreds of blocks away |
| Who | those on the fight card, the rest watch | everybody can be in at once |
| How long | one match, then the next card | until the streamer ends it, or in rounds |
| Models | King of the Castle, Free-for-all, 2v2 | `Extraction` first, then `Rvb` |
| Work | hooks in `Match` | your own classes, plus hooks in about 20 files |

If the idea fits the normal floor, make it a small mode. It gets walking in, countdown, results, cameras and TVs for free.

Before any code, write down with your person: how somebody gets in, what ends a run, a round and the mode, what a knockout costs, what happens to gifts from the stands, and what a viewer who just opened the stream sees and understands. If a knockout costs more than what was found in the mode, ask the streamer first.

All names below are in version 0.13.89. Search for the method name, not a line number.

## Small mode

1. Give it an id, for example `mode_storm`. `Match.modeName(id)` gives its name on screen.
2. `Station.list()` gets its button (a glazed terracotta colour nobody uses yet) and `Station.MODES` its id. Then `Match.station(id, player)` sends it to `wantMode(id)`, which puts it on every following card.
3. The card: read `redoCard`, `card`, `Bout`, `modeOdds` in `Match`, and follow `ffa_5` and `king` through the file. That shows how a bout picks its fighters and how the match starts with them. Add yours to `modeOdds` only if it should also come up at random.
4. The fight itself: `Duel.ffa`, `Duel.castle` and `Fighter.team` decide who fights whom. `waves()`, `startWaves`, `tickWaves` let more fighters in during the match. `ffaEnd` and `ffaOver` show a mode with its own ending.
5. Ending, results, loot, gifts, cancelled matches: leave them to `Match`.
6. Do your own rules in a class of your own that `Match` calls from `tick()`, at the bell and at the end.

Then go on with "For every mode" below.

## Big mode

### Your own classes

Say the mode is called Storm.

- **`Storm`**, the rules. Model: `Extraction.java`. Take over its structure and method names. The rest of the game calls these:

| Method | What it does |
|---|---|
| `button(id)` | the streamer pressed this mode's button, or another mode's while this one is on |
| `on` `building` `wanted` `coming` `leaving` `ending` | its state |
| `start` | checks, then builds the arena the first time, else `begin` |
| `begin` | clears the floor, loads the arena, `land.open()`, `match.flags.open(...)`, makes the `Duel` (`battle = true`, `ffa`, `radius`), `match.battle(duel)`, moves the streamer, lets everybody `join` |
| `tick` | every tick, also when off: building steps, waiting for the fight that is on, then the mode |
| `stop` / `close` | back to the arena. `close` also runs on `/arena reset` and when the game closes, so it must work at any moment |
| `join` `leave` `sitOut` `toTheBack` `enterNow` | viewers come, go, sit out, are AFK, and a Galaxy sender who goes in at once |
| `viewers` `soldier` `running` | who is in, and their soldier |
| `chat` `box` `mention` | commands, shadow boxing in the stands, an @ |
| `hold` `held` `sitBack` `vanish` | the crew picks a sitting soldier up and it comes back; a hammer takes somebody out at once |
| `galaxy` `biome` `star` `dig` | big gifts and holes in the ground |
| `line` `waitLine` `side` `tv` `board` `focused` | what the status bar, TVs and health bars show |
| `place` `near` `inside` `isButton` `bring` `visit` `rebuild` `status` | where it is, its button, `/arena` commands |

- **`StormArena`**, the building. Model: `ExtractionArena.java`: `FIELD` (radius of the fighting floor), `SHAPE`, `at(dx, dy, dz)` says which block goes where, `step()` builds one chunk at a time, `inTheWay()` refuses to build over something, `force(on)` keeps the chunks loaded, `seats()`, `way(seat)`, `cameras()`, `view()`, gates.
- A `Field` inside `Storm`, as `Extraction.Ground`. Its `files()` name must be new and never change afterwards. With it you get landscapes, glass floor, craters and flags.

The test map has a free place for it, see `MAP.md`. In the real world the next free place is 1200 blocks east of `center`. Take the position from a setting, `stormCenter`, like `extractionCenter`.

### A soldier's way through a big mode

1. `join(viewer)`: a seat in the stands. Past a certain number they are light figures (`match.gallery`), not real soldiers.
2. Going in: `Soldiers.spawn(...)`, walk through the gate, then `match.enterBattle(mob, viewer, color, team, first)`. That gives the `Duel.Fighter`, its health and its saved gifts.
3. Every tick: your orders with `duel.order(...)`, then `duel.tick(t)`, then `match.battleLoot(t)`.
4. `x.down && !x.downHandled`: it fell. Set `downHandled`, count the knockout, call `match.collapse(x, by)`. It drops what the mode's rule says. **Look at `collapse`:** without a line for your mode it does what Red vs. Blue does and drops everything.
5. `x.mob.isRemoved()` without `down`: it got lost some other way. It keeps everything: `match.bringHome(viewer, why)`.
6. Getting out: `match.bringHome`, back to a seat.

### The places that have to know

This is the list where things get forgotten. Two searches find all of them:

```
git grep -nE "\b(ex|rvb)\.(on|building|coming|wanted|near|place|close|tick|bring|inside|isButton|hold|held|sitBack|vanish|supply)\(" -- src/main/java
git grep -nE "extraction(Center|ArenaBuilt|ControlRoom|BannersHung)|Extraction\.ID|\"rvb\"" -- src/main/java
```

Go through **every** hit and decide what it means for your mode.

> **The trap:** much code says `if (ex.on()) ... else rvb. ...` after it has asked `big()`. With a third big mode, that `else` calls Red vs. Blue while it is off, which gives a crash or somebody in the wrong place. Put your mode's case first, in front of `ex.on()`.

**`Match`**

- `big()` and `bigViewers()`: first of all. Many places then work by themselves.
- Field: `dig` `center` `radius` `secondsLeft` `clockLength` `arenaBox`
- Names and TVs: `sideName` `winnerLine` `nextMode` `teamName` `feedColor` `kingLine` `modeName`, and in `tick()` the lines with `tv()` and `board()`
- Viewers: the code for a new event (search `rvb.active`), `seat` `leave` `trimGhosts` `sitOut` `afk` `joinIn` `fighting` `soldierOf` `look` `crowd`
- Hands and hammers: `pickUp` `holds` `putBack` `expel`
- Chat: `obey`, the emote path above it, `giveOrder` (is `!give` allowed?), `noteCallout`, `bubble`
- Gifts: search `"universe"` and `galaxy(`, the texts "saved for their", and the strikes at foes (search `giftFrom`)
- Fighting and loot: `battle` (which health bars show), `collapse`, `battleTidy`, `notForCrowd`, the pickup code (search `in the sack`), `tickFightLoot`, `grab`
- Guards: `startNext` `endNow` `wantMode` `randomMode`, and the King of the Castle method, each with a line "... is on: press its button again"
- Life cycle: `reset` `cleanup` (your `close()`), `tick()` (your `tick()` beside `ex.tick()`, and `floor.restore` where `venueScanned` is set), the IDLE case (`building()`)
- `station(id, player)`: the button, and your mode's `button(id)` when another mode's button is pressed
- `room(player)` and the loop with `ControlRoom.renew`: the control room

**The other big modes.** `Extraction.start`, `Extraction.tick`, `Extraction.stop`, `Rvb.start`, `Rvb.stop` and `Versus` each check that no other big mode is on. Add yours to them, and check for them in yours.

**Other server files**

| File | What |
|---|---|
| `ClayArena` | `bring` at login, `inside` for explosions, `near` and `isButton` for right clicks |
| `ArenaConfig` | your settings with defaults: centre, built (0 = no, -1 = begun, else the version), control room, banners hung, most fighters, and every number of your rules |
| `ArenaCommands` | `/arena storm [start\|stop\|status\|visit]`, and a line in the comment at the top |
| `Station` | `list()` and `MODES` |
| `StationMap`, `ControlRoom` | the button on the wall, and the control room beside your arena |
| `Stadium` | `range`, the list of cameras, the split screens (search `ex.on()`) |
| `Flags` | the list `BIG`, and the texts that name the modes |
| `DropParty`, `DropSpots` | a drop party leaves the mode that is on and goes to Extraction |
| `TestPress`, `TestCrowd`, `Match.tickFullTest` | what the test viewers do in your mode |
| `Magic` | the colour of the lines in the feed |
| `FightDesk`, `Match.tickPause` | the touch screen with the fight card and the intermission belong to the normal arena: `pauseLeft()` asks `big()` |
| `Backstage` | the crew's page: on, off, state, a `Dial` for settings that may change live |
| `Emotes`, `TvPages` | new commands: their emote and their line on the TV |

**Client files.** `ArenaTvClient`, `FarView` and `NameFade` look up which arena the camera is in, from the centres in the settings.

## For every mode

- Log every decision in plain words with `ClayArena.LOGGER.info("Clay Arena: ...")`, and give the mode a `status()` line. That is how it is tested without a client.
- Write short lines for viewers: `match.feed.add` for what everybody should notice, `match.feed.quiet` for the rest, `match.hud.title` for the start and the end.
- Add test buttons for what is new, and the mode to `smoke` in `tools/Arena.java`.
- Every number a streamer may want to change is a setting with a comment.

## Tests

1. Start from the button and from the command, while idle and while a fight is on.
2. Start it while Red vs. Blue is on, and the other way round. Press buttons twice.
3. Stop it in the middle. After that a normal 1v1 must begin by itself.
4. `/arena reset` in the middle, a clean server stop in the middle, a killed server in the middle, then a restart.
5. 0, 1, 2, 24 and 100 viewers.
6. Each of these from a fighter and from the stands: like, chat, Rose, Boxing Gloves, Galaxy, TikTok Universe.
7. `!join`, `!sitout`, `!afk`, `!run`, `!grab`, `!give` and a viewer who leaves.
8. The item check in `RULES.md`.
9. A drop party while it is on (`/arena dropparty`).
10. A soldier picked up and thrown out of the stands, and a kick hammer on one in the stands and on one that is fighting (`/arena hammer kick`, in the client; `/arena unban <name>` lets them back in).
11. `/stadium focus <name>` on somebody in your mode, then `/stadium auto`.
12. In the client: names readable, cameras on the fighters, nothing in front of the picture, control room and buttons, the way back.
