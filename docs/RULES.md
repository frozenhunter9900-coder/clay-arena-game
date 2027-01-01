# Rules that hold for everything

## 1. Viewers' things are theirs

Gifts are real money, and the gear and power that come from them are kept for months. Losing them is the worst thing this mod can do.

- A viewer may only lose something through a rule of the game that they can see on stream. The normal fight and Red vs. Blue: the fallen drop their gear. Extraction: only what was found on this run. Decide this for your mode at the start, and ask the streamer if you want anything harsher than Extraction. **When in doubt, nobody loses what they came with.**
- Nothing is lost when a mode is stopped in the middle, a soldier disappears (a command, the void), a viewer leaves, or the game closes. `Extraction.close()` and the `isRemoved` branch in `Extraction.tick()` show how: `match.bringHome(viewer, "why")`.
- A soldier's things and what it found on this run are two lists (`viewer.weapon` and so on, and `viewer.found`). `Gear.on(viewer)` shows both together and is only for looking, never for saving.
- Nothing is doubled either. A thing is on the soldier or on the ground, never both.
- Go through the methods that exist (`Gear`, `match.enterBattle`, `match.collapse`, `match.bringHome`, `match.saveGoods`). Never write to `ViewerStore`, `ViewerFile` or the saved file, and don't change the format of what is saved. If your mode needs to remember something about a viewer for good, ask the streamer first.
- Invented viewers (`test:` ids, `saveKey == null`) are never saved, and must never take or destroy a real viewer's things. See `Extraction.REAL`, `Match.notForCrowd` and `Fighter.spared`.

**The item check.** Do this for every mode that touches gear:

1. `java tools/Arena.java save Ava`, and the same for Kai. Give both a few gifts.
2. Write down what each has. `run/server/config/clayarena-viewers.json` has it after a clean stop.
3. Do each of these in your mode: a knockout, stopping the mode in the middle, `/kill` on the soldier, `/arena reset`, a clean server stop, and ending the server process in the middle.
4. After each, compare. Everything has to be on the viewer, on the ground or with whoever picked it up. Count it.

## 2. How the arena behaves

- Likes, power and damage have no upper limit. Never cap them. Numbers can get huge: use `Num`.
- The crowd sits still. A soldier in the stands moves only when its own viewer writes a command.
- The versus floor never breaks open. At most it shows the big crack.
- Every command also has an emote, and both are on the "how to play" TV. For a new command, add it to the emote file (`Emotes`, `clayarena-emotes.txt`) and the TV page (`TvPages`, `clayarena-howto.txt`).
- Every new version brings its test buttons up to date (`Station`, `TestPress`), so that the streamer can try what is new without viewers.
- Draw distance is never above 8 chunks.
- What viewers see is short and plain: what happened, to whom. A viewer has about one second.
- What the streamer built or moved by hand stays. An arena is built once, never again by itself.

## 3. Speed

The stream runs on one PC with up to 100 soldiers fighting and hundreds watching, and hard fights already cost most of the frame rate. No searching the whole world every tick, no entity per effect, no block changes by the thousand in one tick. Try your mode with a full crowd: `/arena press fulltest` sends 100 invented viewers who like, chat and gift (again: off).

## 4. What isn't ours

This folder is public. Other people's mods are linked in `mods.tsv`, never copied. TikTok's gift pictures are not in here and don't belong in here: where one is missing, the arena shows the gift's name. Don't bring in code, models, sounds or pictures without a licence that allows publishing them and using them on a stream that earns money, and name each in `THIRD-PARTY.md`.

No keys, passwords, server addresses, real viewers or private messages, not in code, comments, tests, file names or commit messages.
