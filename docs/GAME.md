# How the Clay Arena works, from start to finish

Read all of this before you write or suggest anything. It is the game as viewers see it. Where it is in the code is in `CODE-MAP.md`, how to add a mode is in `NEW-MODE.md`.

**The three things to keep in mind**

1. The game is finished and live. You have its source. New work goes beside what is there, not in its place.
2. Nobody plays with a keyboard. Viewers watch a TikTok LIVE on their phone. They like, chat and send gifts, and that is all they can do.
3. Most of the parts a new mode needs exist already. The list is in [What is there already](#what-is-there-already).

## The game in one minute

A streamer is live on TikTok, and the stream shows a Minecraft arena. Every viewer who does something gets their own tiny clay soldier with their name over it. The soldier sits in the stands. Two soldiers at a time (sometimes more) walk onto the round floor and fight until one side is knocked out. The soldiers fight by themselves. Their viewers help: likes make the blows stronger, chat commands call moves, gifts heal, equip and strike the other side. The winner takes what the loser dropped. After a short break the next two walk out. This goes on for the whole stream.

## Words

| Word | Meaning |
|---|---|
| Streamer | Runs the stream and the arena, picks the mode, decides what goes live |
| Viewer (`Viewers.Viewer`) | Somebody watching on TikTok. Not a Minecraft player: they have no Minecraft account, no inventory, no screen and no keys in the game |
| Soldier | The viewer's clay figure. Everybody has one |
| Fighter (`Duel.Fighter`) | A soldier that is in the fight right now |
| Fight (`Duel`) | The fighting itself: blows, blocks, walking, health. Every mode runs on it |
| Match (`Match`) | Everything around it: who is next, gifts, chat, loot, saving, modes |
| Big mode | A mode with an arena of its own where everybody can be in at once: Red vs. Blue, Extraction |
| The stands, the crowd | Where all the other soldiers sit and watch |
| Power | What likes give. It makes blows stronger |
| Coins | What a gift costs on TikTok. 1 coin costs a bit more than a cent, and it is real money |
| Feed | The lines of text on the stream that say what just happened |
| Loot | What a fallen soldier leaves on the floor |

## A soldier's life

1. A viewer likes, chats, follows, shares or sends a gift for the first time. Their soldier comes in and takes a seat.
2. It starts with a stick, no armor and 100 health. It is about a third of a block tall.
3. It sits there until its viewer calls something, or until it is its turn to fight.
4. In a fight it wins or falls.
   - **It wins:** it is healed to full, collects the loot, keeps its gear, its power and its extra health, and goes back to the stands. It can fight again later, stronger than before.
   - **It falls:** it drops its gear and items on the floor. Its power is gone. The viewer starts again with a stick and 100 health.

So soldiers are not equal. One may have 100 health and a stick, the next 2,000 health, netherite armor and thousands of power. A blow can take 8 health or 8,000. Don't balance anything around "a normal fight".

## One match, step by step

| Step | How long | What happens |
|---|---|---|
| Break | about 30 s from the end of the last match | The next two get up, walk down and wait behind their gates |
| Walking in | up to 15 s | The gates open, both walk to their places |
| Countdown | 4 s | They stand still. Nothing can hurt yet |
| The bell | a moment | The gates close, "FIGHT!". Gifts saved from before land now |
| The fight | up to 2 minutes | They fight |
| The end | a moment | One side is all knocked out. Or time is up: then the side with the larger share of its health left wins |
| Results | 10 s, up to 45 s with much loot | Fireworks, slow motion, the winner collects the floor |

In the code these are `Match.Phase` IDLE, INTRO, FIGHT and RESULTS. A match can be called off, for example when the streamer changes the mode. Then gifts that landed in it are given back.

Some moments run in slow motion (a knockout, a critical hit, a huge blow). The whole server slows down then. Count in ticks inside a fight; the big modes switch slow motion off, because somebody is always landing a big blow.

## How a fight works

The soldiers decide everything themselves: walking, distance, when to strike, how to defend.

- **Blows** come from the left, the right or the top, light (8 damage) or heavy (16 damage, slower). The part that is hit, the weapon, the armor and the power change the number. A hit to the head always counts as critical.
- **Defence:** a block on the right side lets only a little through. A parry stops the blow and costs the attacker its power. A dodge gets out of the way.
- **After a hit** the other one is stunned for a moment and may be pushed back. Very strong blows throw a soldier across the arena, and the wall hurts.
- **Nerve:** a soldier facing a much stronger one can back off and may ignore some of its viewer's calls.
- **Loot in the fight:** fighters run for good items on the floor and put them on at once.

## What each thing a viewer does means

### Likes: power

Every tap adds 1 power to the viewer's own soldier, without a limit. Power is added to the damage of its blows. A blow that lands uses up a quarter of it, a parry takes all of it, and a knockout too. A glow around the soldier shows how much it has. Gifts make every tap count for more: the first gift doubles it, every further coin adds 1%.

Viewers can tap many times a second, so a soldier with a busy viewer hits far harder than one without. While its viewer taps, a soldier holds back for a few seconds and then strikes with all of it.

### Chat

A message appears in a bubble over the viewer's soldier, and the soldier mumbles it. A message with a command makes the soldier do something. Every command also works as an emote.

| For | Commands |
|---|---|
| Fighting | `!attack` `!block` `!dodge` `!heavy` `!light`, with `left` `right` `up` `back`, up to 5 moves in one message, `!jump` |
| Building up power | `!hold` `!meditate` `!focus`, and `!fight` to go on |
| Moving | `!run` `!hide` `!follow` `!come` `!sit` `!stand` `!walk` |
| Items | `!grab` `!give` `!give all` `!drop` |
| Fun | `!dance` `!wave` `!clap` `!cheer` `!bread` |
| Taking part | `!join` `!sitout` `!afk` `!lurk` `!switch` `!extract` |

Moderators and the streamer also have `!cam focus @name` (the TVs show that soldier) and `!cam auto`.

The crew in the game can pick a sitting soldier up, throw it and smash it for fun: it is back on its seat a moment later with everything it has. Four hammers kick or ban the viewer behind a soldier. Their things are kept, and gifts they send meanwhile wait for them.

### Gifts

Every gift has a fixed value in coins. A gift does this:

| Gift | What the arena does |
|---|---|
| Roses and other flowers | Heal, also past full health. That extra health stays until the soldier falls |
| 1 to 4 coins | A bit of power. Every 5 coins make a piece of armor |
| 5 to 49 coins | Power and a weapon or a piece of armor, from 20 coins also a small strike |
| 50 to 98 coins | Armor or a shield, better blocking for 20 s, a little healing |
| 99 to 999 coins | Better gear, lightning or a meteor, stronger blows for a while, and a spell scroll |
| 1,000 to 4,999 coins | Thunder on the other side, top gear, words across the screen |
| 5,000 and more | A giant, fully armed and healed soldier, and a strike on the whole other side |
| Galaxy | The floor turns to coloured glass, the sender gets a special aura and may take the place of the fighter who is losing |
| Universe and similar | The arena turns into another landscape |
| Some by name | A banana peel, a rocket, boxing gloves, a corgi attack, dragon fire and more, each with its own attack |

Where it goes:

- The sender **is fighting:** good things go to their soldier, damage goes to its foe.
- The sender **is in the stands** and a fight is on: gear goes to their soldier at once. Damage hits whoever they last wrote an @ to, if that one is fighting, else the fighter who is ahead. The rest is saved for their own next fight.
- **No fight is on:** it is saved and lands at the bell of their next fight.

## Kinds of matches

The streamer picks. Most matches are one against one. Who meets whom goes by weights (`Matchmaker`): gifts sent, extra health, damage, and two who keep mentioning each other in the chat get their fight. Some fights of every card always go to whoever has waited longest. There are also:

- Teams: 1 against 2, and 2 against 2 up to 5 against 5
- Everyone against one
- King of the Castle: the one who gave the most against wave after wave of the others
- Free-for-all: everybody against everybody, up to 30 at once. In some of them the fallen come back in

Two more modes are big: everybody can be in at once, in an arena of their own, far from the normal one. They are the models for a new big mode.

### Red vs. Blue (`Rvb`, `RvbArena`)

- Everybody who watches is in one of two teams. A match lasts 5 minutes. The team with more knockouts wins.
- Who falls sits down in the stands and comes back with the next wave, every 90 seconds. At most 50 per team are on the field, the rest wait their turn.
- The fallen drop their gear, and it can be picked up. After a match the winners stay on the field for the break and collect.
- Chat gives orders: `!run` to a flag, `!hide`, `!follow`, `!come`, `!switch` changes the team.
- Flags with names stand on the field. A viewer types a flag's name and the soldier goes there.
- A Universe gift changes the landscape: plains, desert, snow, cherry, badlands, warped. Galaxy turns the floor to glass.
- Past the number of soldiers a PC can carry, the others are light figures (`RvbExtras`).

### Extraction (`Extraction`, `ExtractionArena`)

- It never ends by itself. Everybody starts in the stands. `!join` sends a soldier in through one of five entry gates. Everybody fights everybody. At most 100 are inside.
- What a soldier finds goes into its sack, and what is better than its own is put on at once: weapons, armor, sticks, extra health, more power per tap. `!extract` sends it to the one extraction gate. Whoever gets there keeps the sack.
- Whoever is knocked out loses **only the sack**. What it came with stays its own. `!give` is off in here.
- Every 15 seconds a supply drop falls, often at a flag: several things to find, up to iron. Nobody has to send a gift for it, and the cameras swing over.
- Every 500,000 likes there is a drop party: loot at every flag, and all are called in.
- When the streamer ends the mode, everybody walks out and keeps what they found.

The crew can move somebody up in the line, change the coming fights on a touch screen (`FightDesk`), and set an intermission between two fights.

The streamer switches modes with buttons in a control room (one per arena), with `/arena` commands, or on the crew's page. A mode that is asked for waits until the running fight is over.

## What people see

- A video, usually on a small phone screen, with TikTok's own chat and buttons over it. Some watch without sound.
- Several cameras that the arena moves and cuts by itself. You can't choose what is in the picture, so an effect belongs where the fighters are, near the floor.
- Names, health bars and power over the fighters, a feed of short lines, big words for big moments.
- People come and go. Something has to be clear in about one second: who did it, to whom, what happened.

## What is there already

Use these. Don't write a second one.

| You need | It exists |
|---|---|
| TikTok, likes, chats, gifts | `Ingest` takes them from a bridge program, `Match` hands them out. The mod never talks to TikTok |
| Soldiers | `Soldiers.spawn`, `Match.soldierOf(viewer)` |
| Fighting, targets, walking, knockouts | `Duel`: put fighters in, call `tick`, look for `down` |
| Orders such as run there, hide, follow | `Duel.order(...)` with `Rvb.Order` |
| Teams or everybody against everybody | `Duel.ffa`, `Fighter.team` |
| Gear, loot, the floor, saving | `Gear`, `Match.enterBattle`, `collapse`, `battleLoot`, `bringHome`, `saveGoods` |
| What a gift does | `Match` and `GiftTable`. It works in every mode that sets `match.battle(duel)` |
| Many viewers at once | `Gallery` and `Figures`: light figures for those who only watch |
| Landscapes, craters, glass floor | `Field`, `FieldShape`, `RvbLand`, `RvbFloor` |
| Named places on the field | `Flags` |
| Words on the screen | `match.feed` (`add` loud, `quiet` small), `match.hud.title` |
| TVs, stream cameras, health bars | `GuardNet.tvClock/tvBoard`, `Stadium`, `HealthBars` |
| Buttons, control room, commands | `Station`, `ControlRoom`, `ArenaCommands` |
| Settings | a public field with a default in `ArenaConfig`. It appears in `clayarena.json` by itself |
| Network packets | `GuardNet`, `FxNet` |

## Mistakes that are easy to make

- **Treating viewers as Minecraft players.** There is no `Player` for them, no inventory, no hotbar. The only player is the streamer.
- **Minecraft's own damage, teleports or effects on a soldier.** The arena keeps its own health in `Duel.Fighter`. Heal and hurt through `Duel`.
- **Sizes for a player.** A soldier is about 0.32 blocks tall, the versus floor about 25 blocks across. Something 3 blocks wide is nine soldiers high.
- **Expecting two fighters, or the sender in the fight.** There can be 100 fighters, and most gift senders sit in the stands.
- **Balancing around a normal soldier.** Power has no limit. Some hit for 8, some for 8,000.
- **Blocking the server thread.** Everything runs in one tick with 100 soldiers in it. Build arenas in steps, as `ExtractionArena.step()` does.
- **Losing somebody's things.** See `RULES.md`. This is the one mistake that can't be repaired.
