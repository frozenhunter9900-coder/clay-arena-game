# For the AI that works on this source

The Clay Arena is a finished, live Minecraft mod (Minecraft 1.21.1, NeoForge 21.1.265, Java 21) for a TikTok stream. Your person wants to add to it, possibly a whole game mode. The result is merged into the real game, so it has to fit the real code.

## What to read, when a step needs it

For the shop hall, `CLAUDE.md` and `shop-hall/JOB.txt` come first. Start with them.

1. `docs/GAME.md`: what the game is. You can't work it out from the code alone.
2. `docs/RULES.md`: what must never happen.
3. `docs/NEW-MODE.md`: how to add a mode, small or big, and every place that has to know about it.
4. `docs/SETUP.md`: building, the test server, invented viewers.
5. `docs/CHANGES.md`: what is new in the last two versions.
6. `docs/MAP.md`: the concrete test map and the free area for a new mode.
7. `docs/CODE-MAP.md`: every class in a line or two. Look things up in it.
8. `docs/HAND-BACK.md` before you hand anything over.

Then read the code you are going to touch. `Match.java` (over 6,000 lines) and `Duel.java` (over 3,000) are too long to read in one go: search for the method, read it whole, then its callers. For a big mode, read `Extraction.java` and `ExtractionArena.java` from top to bottom. They are the best model.

## Build and test, in short

```
java -version                          must say 21
sh gradlew build                       (Windows: .\gradlew build)
sh gradlew runServer                   leave it running, needs no account and opens no window
java tools/Arena.java smoke            in a second terminal: a 1v1, Red vs. Blue and Extraction
java tools/Arena.java stop
```

There are no unit tests. `build` shows that it compiles, `smoke` that the modes still run, and the rest you play through with `tools/Arena.java`. The first server start needs your person's yes to Minecraft's EULA: ask them, don't decide it for them. Details are in `docs/SETUP.md`.

## How to work

- Work on a branch `mode/<name>`.
- **Put your code in new classes of your own.** In existing files add only short hooks, one line where you can, each with the comment `// mode: <name>`. That is what lets the next version merge without redoing your work.
- Don't rename, move, reformat, tidy or "improve" existing code, and don't touch its line ends. Every line you change without need can become a conflict.
- Don't upgrade Gradle, NeoForge or any mod, and add no new library or mod.
- Don't guess what a method does. The comments say why things are as they are, and most odd-looking lines are there because something broke on stream.
- When the game's rules leave something open, take the simplest reading, write it in `hand-in/QUESTIONS.txt` and go on. When the code does, look for how Red vs. Blue and Extraction solve it.
- Say what you tested and what you didn't. "It compiles" is not a test.

## Before you say it works

1. `gradlew build` passes.
2. `java tools/Arena.java smoke` passes: a 1v1, Red vs. Blue and Extraction still run.
3. Your mode ran on the test server from start to end with 24 viewers, was stopped in the middle, and the normal fights came back.
4. The item check in `docs/RULES.md` came out equal.
5. Somebody looked at it in the client. If nobody could, say so.

## Never

- Never connect the test game to a real stream or use anybody's real viewers.
- Never put a key, a password, an address, a real viewer's name or somebody else's files in here. Everybody can read this repository.
