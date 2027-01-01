# What changed in the last two versions

This source is **0.13.89**. Names and methods in the other pages are of this version.

## 0.13.89

| Area | Files | What it means for you |
|---|---|---|
| Touch screen fight card | `FightDesk` (new), `client/FightDeskTv` (new), `Backstage` | The crew changes the coming fights on a TV. Every change goes through `Backstage.change` |
| Moving up in the line | `Viewers.push`, `Matchmaker.singles(line, n, sure)` | Who the crew moved up gets a fight on the next card. Ask the queue, and your mode respects it too |
| Intermission | `Match.tickPause`, `pauseLeft`, `wantPause` | A longer break between two fights. It starts only between fights and never in a big mode |
| Voices | `client/Voices`, `client/voice/Mixer`, `ArenaConfig.voice...` | Near soldiers speak clearly, far ones are a murmur. Fighters and whoever is on the screens are heard first |
| Who is brought along | `Rvb`, `Extraction` | Starting a big mode no longer moves players who are building somewhere else (`Hud.at`, `ControlRoom.inside`). Do the same in your mode |
| Feed and slow motion | `feedEverywhere`, `slowMotionAlone` | The arena's lines reach only who is at the arena. No slow motion while somebody on the server is elsewhere |
| Looks | `AuraFx`, `AuraShape`, `ImpactFx` | A calmer aura, and the ink of a huge hit is seen only by who watches it |
| Supply drop button | `StationMap`, `TestPress` | It has a place in the control rooms now |

## 0.13.88

### What a big mode of your own has to answer

These are new places that ask which mode is on. All of them end in "else Red vs. Blue" or "else the normal fight", so a third mode has to be put in first:

| Where | What your mode needs |
|---|---|
| `Match.pickUp` `holds` `putBack` | The crew can pick a sitting soldier up, throw it and smash it (`Hands`). Your mode answers with `hold(viewer, mob)`, `held(viewer, mob)` and `sitBack(viewer)`. If you don't want it: say no in `pickUp` |
| `Match.expel` | A kick or ban hammer takes a viewer out at once, from wherever they are: `vanish(viewer)`. Everything they have is saved, nothing drops. Every mode needs this one |
| `Station` `TestPress` | The button "SUPPLY DROP" works in Extraction only |

Copy the four methods from `Extraction.java`. The seat stays the soldier's own while it is in a hand, and whatever calls it up takes it out of the hand first (`held` in `Extraction.Member`).

### What was new

| Area | Files | What it means for you |
|---|---|---|
| Hits and spells connect | `Duel`, `EpicFight`, `EpicFightImpl`, `Magic`, `MagicImpl`, `GuardNet`, `ProjectileHitMixin`, part of `ClayArena` | A blade stops in the body for a moment (`hitHold...`), a missile flies where it hits (`spellFlight...`), its first touch interrupts (`Duel.spellHit`). It works in every mode that runs on `Duel`. Put in no copy of hit or spell code |
| Who meets whom | `Matchmaker` (new), `Rivals` (rewritten), `Match` around the fight card | 1v1s go by four weights: paid, extra health, damage, and a grudge from the chat (`match...Weight`). Some fights of every card always go to whoever is first in line. Gone: `rivalMention` `rivalReply` `rivalChallenge` `rivalHalfMinutes` `rivalPull`. A small mode that picks its own fighters asks the queue, not `Rivals` |
| Extraction: finds are worn | `Gear`, `Match`, `Viewers`, `Extraction` | What a soldier finds goes on at once. `viewer.found` is the sack, `viewer.run` is what the soldier looks and fights like with its own things and the sack together. **Always ask `Gear.on(viewer)`** when you want to know what a soldier has on, never `viewer.weapon` directly |
| Extraction: supply drops | `Extraction.supply`, `Match.find`, `GearPool.weapon` | Every 15 s several things fall, often at a flag, and the cameras swing over (`Stadium.drop(place)`). Gone: `extractionLootSeconds` `extractionLootMost`. New: `extractionDrop...` |
| Kick and ban | `Bans`, `Hammers`, `Hands`, `HandNet`, `HandsClient` | Who is out does nothing any more, and their gifts wait until they may come back. `Match.handle` stops them before your mode hears of them. Only the arena's own ban is in here |
| Cameras | `Stadium`, `StadiumPanel`, `CamFocus` | `!cam focus @name` from a moderator or the streamer puts the TVs on one soldier, `!cam auto` back. It finds soldiers through `match.soldierOf`, so keep that right for your mode. Chat split is on: whoever chats gets the top half of the TV for a moment |
| TVs | `ArenaTvClient`, `LikeTv`, `LikeRecord`, `WideTv`, `TapeLink` | A like tracker towards a goal (pink concrete at a TV, `/arena likes`), long lines of TVs, overlays by tape in a VCR and a control panel. The tapes and the panel need Curator Media, which isn't public |
| Aura | `AuraFx`, `AuraShape` | Stored power is an envelope around the body, higher with more power |
| Small repairs | `Match`, `RingOrders`, `StandOrders`, `Rvb`, `Extraction` | An order that can't be done says why in the feed (`match.notNow`). A free-for-all stopped by hand before anybody fell has no winner. `!run` on the way out of Extraction makes the soldier faster |

## What stayed

The way big modes work: `big()`, `match.battle`, `enterBattle`, `collapse`, `bringHome`, `battleLoot`, `Field`, `Flags`, the list in `NEW-MODE.md`, and what is saved about a viewer. The bridge's events have two new fields that may be missing: `role` ("mod", "host") and `mentions`.
