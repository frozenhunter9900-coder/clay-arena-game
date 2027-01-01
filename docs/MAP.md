# The concrete map

One Minecraft 1.21.1 world in which every mode of Clay Arena can be played. All arenas have their real size and place, made of plain concrete, one color per zone. Creative, peaceful, no mobs, always noon, nothing but air around the arenas.

![The map from above](map.png)

The world is `test-server/world`. The first start of the test server or client copies it into `run/`, and from then on your copy stays as you leave it. To get the original back, delete `run/server/world` or `run/client/saves/ClayArena`, and `config/clayarena.json` in the same `run` folder with it: the settings remember which buttons are already in the world. The lines in `clayarena.json` that say where things stand (`...Center`, `...Built`, `testButtons` and so on) belong to this world: without them the mod does not find the arenas.

## Where things are

| What | Middle of the floor (x, y, z) | Size of the floor | Go there |
|---|---|---|---|
| Versus arena (1v1 to 5v5, king, free for all) | 23, 74, -408 | 25 across | `/tp 23 86 -408` |
| Red vs. Blue stadium | 423, 74, -8 | 49 across | `/tp 423 100 -8` |
| Extraction arena | 823, 74, -8 | 97 across | `/tp 823 100 -8` |
| First versus arena (`/arena versus old`) | 23, 74, -8 | 17 across | `/tp 23 86 -8` |
| **Free area for a new mode** | 1223, 74, -8 | 97 across, green | `/tp 1223 80 -8` |

The first versus arena is the old one and is no longer used on stream. After `/arena versus old`, fights there need a player standing near it: without one the mod doesn't keep that place loaded, and no fight begins. `/arena versus new` brings the normal one back.

y 74 is the first block of air above the floor. You start in the versus arena.

Under every arena is a control room with all test buttons, each with a sign: `/arena room` takes you there and back. The first arena also has the room with the gift barrels (y 54 to 56). They are empty and are named by the mod.

## The free area

Flat ground at y 73, 153 blocks across in all: green is the floor (radius 48), the orange ring is the size of the biggest arena we have (radius 76). Above it is air up to the top of the world (y 319), below it too (down to y -64, one block of gray carries the green). The next arena is almost 250 blocks to the west. Nothing in the mod uses this place: build here, and put its middle into your mode's settings.

## Colors

A wall with the same legend stands north of every arena and of the free area.

| Color | Zone | Rule | What it means |
|---|---|---|---|
| green | Battle floor | keep exactly | The mod replaces everything here with each biome, five blocks deep. Same size, same height, build nothing on it. |
| light blue | Wall around the floor | keep exactly | The wall between floor and stands. In the versus arena its upper part is an invisible barrier. |
| red | Red team gate | keep exactly | Gate, tunnel and waiting room of the red team. The gate must be copper grate or iron bars; in versus the waiting spot is red wool. |
| blue | Blue team gate | keep exactly | The same for the blue team (blue wool in versus). |
| cyan | Entry gate | keep exactly | The five gates where viewers enter the extraction arena, with tunnel and waiting room. |
| lime | Extraction gate | keep exactly | The one gate that leads out. |
| yellow | Seats | keep exactly | Viewers sit here. Rows and heights as shown, air above. In versus a seat is only found on smooth sandstone or half slabs. |
| orange | Walkways and stairs | keep exactly | Aisles, stairs and corridors on the way to the seats. At most one block up per step, never blocked. |
| black | Viewer doors | keep exactly | Where viewers appear and leave. In versus the door is found by its black or white concrete, at least 2 high. |
| purple | TV screens | keep the spot | The screens. Keep place, size and a free view from the floor and from the streamer. |
| brown | Buttons and TV parts | keep exactly | Buttons with their signs, tapes, power and the marker block that tells a TV what to show. |
| magenta | Camera spots | keep the spot | The cameras of the stream, and the place where the streamer starts. Nothing in the way of their view of the floor. |
| pink | Banner edge | keep the spot | Winner banners hang here. They need a solid block behind them and air in front. |
| white | Control room | keep the spot | The room under the arena with all buttons. |
| gray | Solid ground | style is yours | Carries the stands and closes the building. It has to be solid, its look is up to you. |
| light gray | Free | free | Not used by the mod. Change it, replace it or leave it out, as long as no camera or screen gets covered. |

## Real blocks, on purpose

These are not concrete because the mod looks for them, or because concrete has no such shape. Keep them.

| Block | Why |
|---|---|
| Waxed oxidized copper grate | The gates. The mod raises and lowers them. |
| Red and blue wool (versus) | Where the fighters wait behind their gate. |
| Smooth sandstone and half slabs (versus) | The seats. Only these are found. |
| Black and white concrete, two high (versus) | The doors where viewers come in. Do not put other black or white concrete within 34 blocks of the middle (from y 68 up). |
| Barriers (versus) | The invisible wall above the pit and beside the way in. |
| Stairs and slabs | Ways to the seats. |
| Stone buttons, signs, the colored block behind them | The test buttons. A button is known by the text on its sign. |
| Vista TVs, tapes, redstone, and the gold, diamond, lapis, iron or coal block at a TV | The screens. The marker block says what a TV shows. Pink concrete touching a TV is a marker too (it becomes the like tracker), so keep pink concrete away from screens. |

The biome fields start as green concrete with the hills of the current biome. A Universe gift lays a new biome over them, and green comes back when its turn comes again.
