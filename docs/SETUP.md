# Setup, building, testing

Commands are for Windows (PowerShell). On Mac and Linux write `sh gradlew` instead of `.\gradlew`.

## What you need

| | |
|---|---|
| Java | exactly 21, a JDK, for example [Temurin 21](https://adoptium.net/temurin/releases/?version=21). `java -version` and `JAVA_HOME` must both say 21 |
| Gradle | nothing to install, `gradlew` brings Gradle 9.2.1 |
| Minecraft, NeoForge | nothing to install, the build downloads Minecraft 1.21.1 and NeoForge 21.1.265 |
| Other mods | nothing to install, the build downloads the 30 files in `mods.tsv` and checks each by its SHA-1 |
| Space, memory | about 10 GB, 16 GB |

In a cloud session or behind a firewall these must be reachable: `services.gradle.org`, `plugins.gradle.org`, `repo.maven.apache.org`, `maven.neoforged.net`, `maven.parchmentmc.org`, `cdn.modrinth.com`, `libraries.minecraft.net`, `piston-meta.mojang.com`, `piston-data.mojang.com`, `api.foojay.io`. Gradle's downloads may lead on to other addresses (GitHub for Gradle itself). If something is blocked, the error names it.

## What can be tested without the game

| Step | Needs | Shows |
|---|---|---|
| `.\gradlew build` | internet the first time | that it compiles |
| `.\gradlew runServer` with `java tools/Arena.java smoke` | no window, no graphics card, no Minecraft account, only your person's yes to the EULA | that a 1v1, Red vs. Blue and Extraction run |
| the other commands of `tools/Arena.java` | the same | what your mode does, step by step, in the log |
| `.\gradlew runClient` | a PC with a screen | how it looks. This can't be judged any other way |

There are no unit tests.

## Build

```
.\gradlew build
```

The first time takes a while. The jar is then in `build/libs/`.

The other mods (Epic Fight, Iron's Spells, Tiny Soldiers and so on) are not in this package, because they aren't ours to pass on. `mods.tsv` lists each with its page, and the build downloads them from Modrinth and checks every file. If one can't be downloaded, the message says which file to get from which page and where to put it. Take exactly that version.

Two things the code calls are not in the list. `stubs/` holds only their names and signatures, so that it compiles without them:

- **Curator Media**, the streamer's second mod: stadium cameras, overlay tapes, control panel, touch screen. It isn't public. Without it these parts stay off and the rest runs. If the streamer gave you the jar, put it into a folder `own-mods/`. Git ignores that folder, and the jar must never be uploaded.
- **God Wand**: not in the game any more. Don't build on it.

## The test server

```
.\gradlew runServer
```

The first start stops and asks for a yes to [Minecraft's EULA](https://aka.ms/MinecraftEULA). That is for a person to decide. If they agree, set `eula=true` in `run/server/eula.txt` and start again. Leave the window open and use a second one:

```
java tools/Arena.java cmd "arena status"
java tools/Arena.java join 24
java tools/Arena.java chat Ava "!attack left"
java tools/Arena.java like Ava 200
java tools/Arena.java gift Ava "Boxing Gloves" 299 1
java tools/Arena.java cmd "arena extraction"
java tools/Arena.java log 40
java tools/Arena.java smoke
java tools/Arena.java stop
```

- The world is the concrete test map with all arenas built, see `MAP.md`. Nothing has to be set up.
- `java tools/Arena.java` talks only to this PC, on ports 4580, 25580 and 25581. The real arena uses 4570. Never use that one.
- Every `/arena` command works through `cmd`. The list is at the top of `ArenaCommands.java`.
- Invented viewers have ids that start with `test:`. They are **never saved**. To test saving, use `java tools/Arena.java save Ava`: from then on Ava is treated like a real viewer, in this test world only.
- With nobody watching for 15 to 30 minutes soldiers leave by themselves. That is the game, not a bug.

## The test client

```
.\gradlew runClient
```

A normal Minecraft with all the mods. Open the world "Clay Arena concrete map" in it, or connect to `localhost:25581` while the test server runs. Look at your mode here: sizes, cameras and names can't be judged from a log. A single-player world uses port 4581, so for that one put `-Dhttp=4581` after `java`.

## When something is odd

- `java tools/Arena.java log 60 "Clay Arena"` shows what the arena did. It logs every decision in plain words. Do the same in your mode.
- Settings are in `run/server/config/clayarena.json`. `/arena reload` reads them again. New settings appear by themselves with their defaults.
- To start over, stop the server and delete `run/server`.
- Every start fills `run/server/mods` and `run/client/mods` again and removes what isn't in the list. Mods you want besides go into `own-mods/`, for yourself only.
- Kotlin and `sun.misc` warnings, "Received passengers for unknown entity" and missing recipe messages come from other mods and mean nothing.
