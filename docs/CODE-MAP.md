# Code map, version 0.13.89

Made from the comment at the top of every class. Folder: `src/main/java/com/clayarena`. Line counts show where the weight is.

## The way in and out

| Class | Lines | What it is |
|---|---|---|
| `ClayArena` | 330 | Clay Arena: TikTok LIVE viewers become Tiny Soldiers in the stands; the queue sends two at a time into a For Honor style duel. Taps power up the next hit, roses heal, other gifts give tiered effects. |
| `Ingest` | 365 | The only door between the TikTok bridge and Minecraft: a tiny HTTP server on 127.0.0.1 (nothing outside this PC can reach it). POST /event one normalized event or an array of them (see ViewerEvent); queued, handled on the server thread GET /state JSON snapshot for the overlay GET /overlay the ... |
| `ViewerEvent` | 49 | One normalized TikTok interaction, as the bridge forwards it (or as /arena like/gift/chat fakes it). count: likes in this event (already incremental) or gift quantity. image: the gift's picture (https link from TikTok), shown on the arena TVs; null when unknown. emotes: the chat once more with the ... |
| `ArenaCommands` | 372 | Every /arena and /stadium command. The list is in the comment at its top. |
| `ArenaConfig` | 1246 | Everything tunable, saved as config/clayarena.json (edit, then /arena reload). Versus rules: - every viewer who joins (or chats, taps, gifts) gets a random Tiny Soldiers material and a seat in the stands - the queue puts donors first (biggest total on top), then everyone else in join order - after ... |
| `ConfigIO` | 163 | Reads and writes config/clayarena.json. A missing file is created with the defaults. |
| `Restart` | 50 | The RESTART button: Minecraft saves, closes and opens again. All of it happens in a script (restartScript in clayarena.json); this only starts it. Two presses, and only the owner. |
| `Backstage` | 664 | The crew's side of the arena: what the fight card and the events are now, and changes to them. The page and its sign-ins are a program of their own (clay-arena/backstage); it asks here, on this machine only, with the key in config/clayarena-backstage.key. Everything runs on the server thread, one ... |
| `Bans` | 317 | Who is out, in a file of its own: config/clayarena-bans.json. The saved viewers are not touched, so an unban gives everything back. By the platform's permanent id, never by @name. While somebody is out, their chats and likes do nothing; their gifts wait here and are given when they may come back, ... |

## The match and who is in it

| Class | Lines | What it is |
|---|---|---|
| `Match` | 6164 | The versus loop: viewers join and sit in the stands, the top two of the queue fight, both rest for a few matches, the next two step in. Runs on the server thread only. |
| `Duel` | 3237 | A For Honor style duel between two soldiers. Moves: light and heavy attacks from three directions (left, top, right), a guard held on one of those sides, a parry (meeting the blow in the last ArenaConfig#parryWindowTicks ticks on the same side), a guard break, heavy feints and a back dodge. A ... |
| `Viewers` | 349 | Every viewer the stream has seen this session: their random material, donations, taps and place in the queue. Queue order: donors first (largest total first), then everyone else by when they (re)joined the line. A viewer who just fought rests until restUntilMatch matches have finished. |
| `Matchmaker` | 135 | Who meets whom in the 1v1s of a fight card. Every possible pair gets a score of four weights: paid first, then overheal, then damage, each as strong as the lesser of the two (so payers meet payers and the strong meet the strong), and a grudge from the chat, which outweighs the three together. The ... |
| `Rivals` | 197 | Who has something going with whom in the chat (reworked 12-31): counts how often every viewer @'s every other one. Somebody's grudge is the one they mentioned most; whoever they mention later only takes over by being mentioned more often, and a single mention pulls nobody into a fight. Once two ... |
| `Mvp` | 515 | Stream records for the arena banners, kept in config/clayarena-mvp.json so a restart in the middle of a stream loses nothing. A record is the best anyone did in one stream; it stays up until somebody beats it. Only what TikTok reports is counted: likes are never estimated. Watch time is: TikTok ... |
| `LikeRecord` | 148 | The like tracker: how far the marathon is on its way to the like goal. It goes by TikTok's own total of each LIVE (the bridge sends it along with every like), which starts at 0 with every LIVE, so the LIVEs are kept apart and added up. A total only ever says how many there are by now: likes missed ... |
| `Feed` | 43 | Recent gifts and combat events, shown in chat, on the action bar and in the browser overlay. |
| `Hud` | 167 | Vanilla UI only: a status bar (phase, timer, next in line), one health bar per fighter, titles, the feed in chat. |
| `HealthBars` | 57 | Each fighter's health bar (no numbers), drawn by the client between the name and the power line. The bar of the fighter on the right of the screen mirrors the one on the left, and each grows out to its own side, so the two never cover each other when the fighters stand close. The server only sends ... |
| `SitOut` | 28 | "!sitout": this soldier stays in the stands for every match, in every mode, until "!join". Remembered with the viewer. |
| `Num` | 37 | Numbers without a cap: kept finite, and written short enough for a name tag. |

## The big modes and their fields

| Class | Lines | What it is |
|---|---|---|
| `Rvb` | 1818 | Red vs Blue: everybody who watches fights, all the time, in two teams on a big field in its own stadium. It goes in rounds, and in a round in waves: whoever joins or falls sits in the stands, gathers power from likes, and runs in with the next wave with everything they own, on a side drawn at that ... |
| `RvbArena` | 565 | The Red vs Blue stadium: the old arena three times bigger, far away from it. A plains battlefield in the middle, two storeys of stands all the way round, four giant TVs on the rim and the old arena's banners on the wall. Everything is worked out from the place (dx, dy, dz) around the centre, so it ... |
| `RvbExtras` | 434 | Red vs Blue with more viewers than the game can carry as real soldiers. Up to rvbRealSoldiers everybody is real, exactly as before, and nothing in here does anything. Over that the others live in an Army, drawn by the client, and the two swap places all the time: whoever did something last, and ... |
| `Extraction` | 1540 | Extraction: in and out of a giant arena, all the time. Everybody starts in the stands. "!join" (or its emote) sends a soldier in through one of five entry gates; everybody fights everybody. What a soldier picks up it puts on and uses at once (Gear.outfit), and it goes on the list of its finds ... |
| `ExtractionArena` | 548 | The extraction arena: twice as wide as the Red vs Blue battlefield, with six gates. Five are entries, one is the extraction gate, on the far side of where the streamer looks from. The same stands, giant TVs and banners as the Red vs Blue stadium. Everything is worked out from the place (dx, dy, dz) ... |
| `Versus` | 476 | The bigger versus arena: the first arena, copied block by block to a free place with its four quarters pulled apart, so everything built by hand is the same and only the middle rows repeat. The floor in it is the stadium's overworld field: a Universe changes the biome, a Galaxy lays its glass over ... |
| `Field` | 67 | One arena's round battlefield: all that the biomes (RvbLand), the Galaxy's glass (RvbFloor) and the craters (GodScar) have to know about the place they work in. Every arena has its own, with files of its own in the world, so what was built by hand in one never ends up in another. |
| `FieldShape` | 456 | What a round battlefield of a certain size looks like in every biome: its hills, its ground and what stands on it, worked out from the place alone. The stadium's is drawn by hand; a smaller one is the same drawing made smaller, a bigger one gets more hills and trees further out. Whatever would trap ... |
| `RvbLand` | 539 | The battlefield's six biomes: a TikTok Universe (or a gift that costs even more) turns the field in the middle of the Red vs Blue stadium into the next one, bursting out of its sender's soldier. It stays until the next such gift, over restarts too. Only blocks inside the wall change, everything is ... |
| `RvbFloor` | 214 | A Galaxy in Red vs Blue: the grass of the battlefield turns to stained glass with stars under it, spreading from the gate that was blown open. The rules are the old floor's (GalaxyFloor): every further Galaxy another colour, a second apart, and two minutes after the last one the field is back ... |
| `Flags` | 801 | Flags: a banner with a name, placed by the streamer on a battlefield. A viewer who writes its name sends their soldier there, walking, or running with "!run". It gets there through the fights, stays around, and fights and picks up what is near until its viewer says something else. Every banner on a ... |
| `DropParty` | 426 | The drop party: lots of okay things come down at every point of interest of the extraction arena. By command or button, and by itself every cfg.dropPartyEvery likes of the LIVE. It only happens in Extraction: any other mode finishes its match first, and is on again afterwards. The likes are ... |
| `DropSpots` | 24 | Where a drop party comes down: at every flag of the field, or, while there are none, at five places of its own. The only place that asks for flags. |

## Items and saving: read docs/RULES.md first

| Class | Lines | What it is |
|---|---|---|
| `Gear` | 462 | A viewer's gear: one weapon (everyone starts with a wooden stick), one armor piece, an optional shield. "Better" means more attack damage for weapons and more armor for armor, read from the items' own attributes, so modded weapons (Epic Knights halberds, ...) rank correctly without a list. |
| `GearPool` | 264 | Armor and shields from every mod in the pack, sorted by how strong they are (gifts should give plenty of different mods' gear, drawn at random from a pool such as iron, diamond or netherite). Every piece of a tier protects the same in the arena, so what a gift draws changes the looks, never the ... |
| `Goods` | 295 | What a soldier owns, outside the fight: everything it has as JSON for ViewerStore, so it survives a restart, and one line for each thing on what it does, for the Discord app. Server thread only. |
| `ViewerStore` | 519 | What the arena remembers about viewers between restarts (config/clayarena-viewers.json; the stream records are a separate file, see Mvp). The arena is the only writer: the Discord app asks for changes over Ingest's /viewer paths. A viewer's key is platform + ":" + the platform's own permanent id, ... |
| `ViewerFile` | 357 | The saved viewers on disk, for a stream that never stops. The file itself is the same as ever: {"version": 1, "viewers": {key: ...}}. Next to it is a journal: every two seconds only the viewers that changed are added to it, a line each, and pushed to the disk. A line "saved" ends every such round: ... |
| `GiveWords` | 96 | Reads the give command out of a chat, however viewers spell it: "!give", "! Give All", "!giveall", "/give everything", "!giv all", "give all". Words come from the config; a command written with a "!" there only counts with a mark (! / . #) in front, the others also when the whole chat is nothing ... |

## Gifts

| Class | Lines | What it is |
|---|---|---|
| `GiftTable` | 309 | What a gift is worth and does depends on its name, never on the coins TikTok reports this time. config/clayarena-gifts.txt has every gift once. TikTok's number for a gift is only compared: when a name comes with another number than before, the log says so. A gift nobody has sent before gets a line ... |
| `GiftBarrels` | 231 | Gift barrels: every barrel in the barrel room is named after one TikTok gift and its coin price, and what is inside is what that gift gives the viewer's soldier. rows 1-2 (slots 0-17): the items. Each row works on its own. row 3 (slots 18-26): the 9 numbered wool modifiers, parked. Put one into a ... |
| `GalaxyFloor` | 134 | The Galaxy gift's floor: the cyan terracotta arena floor turns to stained glass. Every further Galaxy changes the colour; a combo queues one change per Galaxy, a second apart, so a 100x combo keeps cycling. Two minutes after the last change the terracotta comes back. The tiles are saved in the ... |

## Chat, emotes, orders, moves

| Class | Lines | What it is |
|---|---|---|
| `MoveCall` | 217 | Fight orders from chat: ".attack left", "!hit top", ".block right", "!dodge back", "!heavy attack left", ".light hit", and several moves in one line: "!attack left right dodge back block". Both "!" and "." work, and the usual typos (config lists). A side the viewer leaves out is the soldier's own ... |
| `Emotes` | 637 | Emotes as commands: config/clayarena-emotes.txt says which emote stands for which chat command, and a message of nothing but such emotes is played like those commands, one after another: a fight combo. The moves are the commands' own (Match.obey), nothing here hits anybody. An emote is an emoji, a ... |
| `RingOrders` | 114 | The chat commands of Red vs Blue in the fights of the smaller arena too. There is less room and nothing to hide behind, so "!hide" is the far side of the ring, and nobody can dodge a fight for good: one command lasts a few seconds, and in one fight they add up to a quarter of a minute at most. The ... |
| `StandOrders` | 144 | "!dance", "!jump" and "!wave" in the smaller arena for everybody who is not fighting right now: from the seat, on the way in or out, before the bell and after the last blow. On a seat they get up for it, on the spot, and sit down again; the seat stays theirs. RingOrders has the same for those who ... |
| `StandMove` | 16 | "!get up", "!stand", "!walk", also with a "." and as they get mistyped: a walk round the stands. |
| `StandWays` | 186 | The ways through the stands for figures without an entity: they went in a straight line, through walls and up over them. Every spot to stand on that can be reached from a door is looked up once; after that a way is only a walk along these spots. One step is at most as high as a soldier's. |
| `ShadowBox` | 78 | Fight commands from the stands: up from the seat, a few blows, blocks and dodges at nobody, and down again. Only a picture: nothing is hit, no power is used. It stays within its own seat's room, so nobody bumps into who sits next to it. |
| `Dances` | 91 | Who dances what right now. The server only says so; the clients move the body (DanceMoves). Server thread only. |
| `DanceMoves` | 354 | The dances of "!dance". All of them made for the arena, from everyday moves (disco, robot, twist, squat kicks...), big enough to be read on a very small soldier; nothing comes from another mod or game. Plain Java, without Minecraft, so they can be tried outside the game. Lengths in model pixels (a ... |
| `DanceBody` | 64 | Where the limbs of a dancing soldier are, for the blows. The same moves as client/DanceFx puts on the model, with the model's own boxes: what is seen is what gets hit. Without Minecraft, so it can be tried outside the game. |
| `Bread` | 55 | "!bread": the soldier eats a piece of bread, standing or sitting. Only a picture: the clients draw it (client/BreadFx), there is no item, and it changes nothing about the soldier or its fight. Server thread only. |
| `Touch` | 36 | The shape of some magic right now, in the arena. |

## Magic

| Class | Lines | What it is |
|---|---|---|
| `Magic` | 710 | Magic, with the real spells of Iron's Spells 'n Spellbooks: - a scroll without a spell book is cast once every fight; it stays until the soldier dies, and then the winner can take it - a soldier with a spell book writes its scrolls into the book and keeps casting a random spell from it - which gift ... |
| `MagicImpl` | 314 | Everything that touches Iron's Spells 'n Spellbooks. Only loaded when that mod is installed (see Magic). |
| `MagicGuard` | 187 | Magic Resistance, 1 to 10: each level takes a tenth off every spell, level 10 stops all of it, and only level 10 stops a God Wand spell. It comes from enchanted books (put on the shield, they add up), from the Enchanted Stick, and a little from any other enchanted gear. Kept as the arena's own note ... |
| `GodWand` | 732 | God Wand spells for the really big gifts: the installed God Wand mod draws and sounds its own spell, shrunk to a soldier's size, and only the arena decides what it does. The mod's own damage, pulling and digging never run: the server only sends the mod's "show this" messages. A shield around the ... |
| `GodWandImpl` | 160 | Everything that touches the God Wand mod on the server. Only loaded when that mod is installed (see GodWand). |
| `GodMore` | 449 | The God Wand spells after the first three. As with those the mod only draws and sounds them, 20% of its size; who is hit, what breaks and how the shield takes it is decided here. No gift casts them yet: only the test button and /arena god do. |
| `GodCam` | 112 | How the arena's TVs film a God Wand spell: cinematic angles like the mod's own, at the soldier's size and on the soldier of whoever sent the gift. Only the TVs' broadcast: no player's own view ever moves. |
| `GodScar` | 268 | What the God Wand spells tear out of the battlefield. Only blocks of the field are ever broken, never the wall, a gate or anything with contents. Every block is written to a file in the world before it goes, so a crash heals too. Healing only fills places that are still empty: what was built there ... |

## How a soldier strikes

| Class | Lines | What it is |
|---|---|---|
| `EpicFight` | 147 | Optional link to Epic Fight (it replaces Better Combat, and a blow misses only when the weapon did not touch). The soldiers swing with Epic Fight's movesets, and the blade is looked up in the very pose that is drawn, so the duel can test it against the body. The arena still decides about blocks, ... |
| `EpicFightImpl` | 809 | Only loaded when Epic Fight is there (see EpicFight). Written against its public API; none of its code is copied. |
| `BetterCombat` | 118 | Optional link to Better Combat + Better Mob Combat Reimagined. When both are loaded, the soldiers swing with Better Combat movesets (sent through Better Mob Combat's own animation packet, timed so the blade lands on the duel's hit frame) and leave Better Combat's slash trails. Without them the ... |
| `BetterCombatImpl` | 156 | Only loaded when Better Combat and Better Mob Combat Reimagined are present (see BetterCombat). |
| `Soldiers` | 281 | Everything that touches Tiny Soldiers' own entity. Looked up at runtime (resource location and reflection on its public methods), so this mod has no compile-time dependency on Tiny Soldiers and copies none of its code. All visuals are Tiny Soldiers' own: its model, its weapon animations, its ... |
| `PowerTerrain` | 79 | A blow's power goes into the terrain too: about 100 only cracks it, more shatters it, more and wider with the power. In the Red vs Blue field the blocks really go and heal in the break (GodScar); a wall, and everything in the first arena, is only drawn cracked and in pieces: no block of the ... |

## The stands and the crowd

| Class | Lines | What it is |
|---|---|---|
| `Crowd` | 36 | Name tags and see-through stands are drawn on the client now (names on hover, the stands at 25% unless hovered). This only removes the teams older versions made, so worlds that had them go back to normal. |
| `CrowdMood` | 392 | The chat's personality: how and when each viewer chats decides where their soldier wants to sit. - talkers push up to the front: the entrance under the TV with the diamond block (see Venue#front) - lurkers now and then slip further back, a step at a time; they never leave because of it - viewers ... |
| `Gallery` | 284 | The stands of versus and extraction for more viewers than there are real soldiers: whoever has none sits here as a figure, in the group they belong to. The mode decides who gets a real one; nothing here fights. |
| `Figures` | 447 | The viewers in the stands who have no real soldier, whatever the mode: their places (Homes), their bodies (Army) and what the clients are told of them (ArmyNet). Red vs. Blue: RvbExtras; versus and extraction: Gallery. |
| `Homes` | 434 | Where everybody without a soldier of their own sits: the stands are cut into groups of places, and a quiet viewer belongs to a random group, but always the same one, so a lurker can be found again in the next stream. It comes from their id alone: nothing is saved. Who talks enough goes a step ... |
| `Army` | 594 | Everybody who is there without a real soldier (thousands simulated, few really rendered): where they are, and how they fight, a squad at a time. Knows nothing about Minecraft, so it can be tested without the game (tools/ArmyTest); whoever runs a mode is the Host. A Body belongs to one viewer. They ... |
| `ArmyNet` | 174 | The soldiers without an entity (Army): what clients need to draw them. Everywhere else in the arena's packets (chat bubbles, auras, team colours) they go by the number -id, which no entity ever has. |
| `Venue` | 417 | The arena as the streamer built it, read from the world: seats (the tops of smooth sandstone blocks, never the slabs), the corridor doors (black concrete doorways), the red and blue waiting rooms (the wool behind the TVs) and the iron-bar gates between the rooms and the floor. |

## Building, buttons, screens, cameras

| Class | Lines | What it is |
|---|---|---|
| `ArenaBuilder` | 190 | A stone-and-sandstone gladiator colosseum for a void world, sized for Tiny Soldiers: - round sandstone fighting floor (radius r) with a low stone-brick wall and an invisible barrier above it - red and blue gates on the west and east side - five rising rows of stands where the audience soldiers sit, ... |
| `Station` | 135 | The test station: one coloured block per button, a sign saying what it does, a button on top. |
| `StationMap` | 234 | Test buttons placed by the streamer instead of the built station: a sign whose text names a test action, with a button directly above or below it, is that action's button. Migration: an old station sign (its button not next to it) moves its text to the nearest blank sign that has a button above or ... |
| `ControlRoom` | 206 | The control rooms: a room under each arena with every button and a TV that shows what happens above, also to be AFK in. The one under the old arena is the room with the TV that the streamer built there; its buttons come from the wall two floors up. The Red vs Blue stadium gets a copy of it. Each is ... |
| `TestPress` | 175 | The test buttons for what the arena can do now (they have to keep up with every version). Everything goes in as if it came from TikTok. They only use test soldiers; the God Wand button may pick real viewers too, and its spells cost nobody their gear. |
| `TestCrowd` | 119 | Three test buttons: a hundred made-up chatters who chat, who chat and tap for power, or who chat, tap and send the commands and command emotes. Never a gift. Pressing the same button again takes them away, another one switches over. Everything goes in like real chat. They are the same hundred every ... |
| `Showcase` | 126 | "/arena showcase" (after the pose gallery of the YOMIM martial arts mod): still soldiers in a row in front of you, each showing one aura over and over, and a pair with an impact frame every few seconds. No match and no arena needed; the same command takes them away. "/arena showcase impact" shows ... |
| `Banners` | 395 | The arena's MVP and OG banners: plain vanilla banner blocks, hung once on the wall above the stands. From then on they are the streamer's to break, carry and place anywhere; one that was taken down is not put back. Which banner it is travels with it in its custom name (a marker in the name's ... |
| `TvPages` | 51 | The pages of the news and how-to-play TVs, from a server to everybody on it: clayarena-ads.txt and clayarena-howto.txt in the server's config. Looked at every 5 seconds, because the Discord bot puts a new invite in for every stream. In a world of one's own nothing is sent: the TVs read the same ... |
| `Camera` | 78 | Lightweight stream camera on top of vanilla spectator mode (The Curator has no reusable camera). orbit - slow circle around the fight, always looking at the fighters overhead - high view straight down onto the arena red/blue - spectate a fighter's own eyes (vanilla spectate) close - low, tight ... |
| `Stadium` | 1890 | Stadium cameras: "/stadium camera", the "Stadium camera" button or its key switches the arena's TVs to an automatic broadcast. It is filmed from the camcorders the streamer put on tripods around the arena: they stay where they stand and only turn, zoom and pull focus, like real stadium cameras. The ... |
| `StadiumLink` | 82 | Everything of Curator Media's the stadium cameras touch (0.7.4+). Only loaded when that mod is there: see Stadium. |
| `StadiumPanel` | 232 | The arena's cameras on Curator Media's control panel: a crew member puts one of them on a hollow VCR's TV, turns and zooms it, or lets it follow the fight. The automatic cameras go on for every other TV. Needs Curator Media 0.7.7: only loaded when that is there (see ClayArena.panel). |
| `CamFocus` | 95 | "!cam focus @name" and "!cam auto": moderators, the crew and the streamer put the TV cameras on somebody's soldier, from the stream chat, from Minecraft's chat or from the media control panel. All three end up in Stadium#focus. Only what a chat means and who may do it is in here. See FOCUS.md. |
| `Cracks` | 118 | Cracks that run on from block to block. The server only says where, which way and how hard; the clients draw the lines on whatever blocks are there (com.clayarena.client.CrackFx). No block changes. crackLines = false: the game's own cracks, as before. |

## The crew's hands and hammers

| Class | Lines | What it is |
|---|---|---|
| `Hands` | 298 | Soldiers in the crew's hands: pick one up out of the stands, carry it, throw it, smash it, or hit it with a hammer to kick or ban its viewer. The first three are only for fun: it is the same soldier all the time, its seat stays its own, nothing it has is touched, and it is back on its seat a moment ... |
| `HandSpot` | 12 | Where a soldier in somebody's hand is: the same sum on the server and on the holder's screen. |
| `Hammers` | 80 | The four hammers: kick or ban the viewer behind a soldier, in the arena only or on all platforms. What a hit does: Hands. |

## Network

| Class | Lines | What it is |
|---|---|---|
| `GuardNet` | 371 | Tells clients that a fighter is holding its sword across its body (parry / block without a shield). |
| `FxNet` | 136 | The flaring auras and the impact frames: what the server tells the clients to draw. |
| `HandNet` | 66 | Between a hand and the server: what the player did to which soldier, what they hold now, and who falls to pieces. |

## Others

| Class | Lines | What it is |
|---|---|---|
| `FightDesk` | 431 | The touch screen fight card: a TV whose VCR has the overlay "fight_desk" shows production everybody with their health, power and the five they mention most, and the coming fights, and they change the card by clicking on the TV. What is picked belongs to the TV, so everybody in front of it sees the ... |
| `Look` | 59 | What a viewer can choose for their soldier (set through the Discord app): name tag color and font, block material, aura color and particle shape. This is the one list of choices; the Discord app asks for it (ViewerStore). |

## Client: what is drawn and heard (`client/`)

| Class | Lines | What it is |
|---|---|---|
| `ArenaText` | 135 | The arena's one text style: bright letters with a 70% black outline (one flat picture, BakedText), never a flat dark box. The TVs, name tags, chat bubbles, titles and the bar at the top of the screen use it; the banners don't (moving colors there are distracting). |
| `ArenaTvClient` | 1078 | Arena TVs: any Vista TV (one block or a connected wall of them) with a lapis block touching it shows the round clock and, as gifts come in, the gift's picture with the sender's name under it. Drawn just in front of the TV's screen, over whatever the TV itself shows. |
| `ArmyClient` | 697 | Draws the soldiers that have no entity (thousands of them, faked). Close by, and for whoever speaks or is looked at, with a soldier that was never put into the world and the game's own drawing: gear, name and chat bubble come with it. Further away only the body, further still without arms. |
| `AuraFx` | 377 | The auras. Power a soldier holds is a steady one, none without power: a smooth envelope around the body like the aura in Hunter x Hunter, with motes streaming up in it; every level is 1.65 times as high as the one below and the colour runs from level to level (AuraShape). While likes come in, the ... |
| `AuraShape` | 137 | The shape of the aura around a soldier (the stored power should look like the aura in Hunter x Hunter, and rise higher the more there is): one smooth envelope that hugs the body, swells run up along it, and above the head it ends in flames. Only numbers in here, no game: x is sideways and y up from ... |
| `BakedText` | 460 | Text with its outline as one flat picture (layers stacked in the world flicker and shift when you get close or look from the side). Every line of text is painted once into a sheet, letters and outline together, and then drawn as a single surface like any name tag. A second sheet holds the letters ... |
| `BannerNames` | 193 | Writes the name on an arena banner's cloth (it sways with it), and shows it in full while you look at one. |
| `BreadFx` | 133 | "!bread": the left hand brings a piece of bread to the mouth, three bites, crumbs. The weapon hand and the legs are left alone. |
| `Breeze` | 46 | The wind that clears debris off the field (pieces piled up where a block broke). It blows where Living Wind blows, but never dies down; without that mod its direction turns slowly by itself. |
| `ChatBubbles` | 279 | TikTok chat in a bubble over the viewer's own soldier. When it ends (or a new message comes), it floats up and fades out. Emotes that went through as a command do the opposite: they drop from under the health bar to the ground. |
| `ClayArenaClient` | 274 | Client side: remembers where the tiny soldiers are, so particles spawned around them can be shrunk to fit. |
| `CrackFx` | 442 | Draws the cracks (CrackShape). All of them together are one drawing on the surface: where two meet, the deeper one counts, nothing lies on top of something else. Each part of the arena 8 blocks wide is one small mesh on the graphics card that is only made again when a crack in it changes; a frame, ... |
| `CrackShape` | 291 | One break in the ground or a wall (one block gets the base crack, the blocks around it only the lines that run on from it). The lines walk over the surface itself, pixel by pixel: over a block's edge they enter the next block at the same spot, also up a wall, over a step and around a corner. No ... |
| `CrowdAura` | 38 | Whose aura is seen from far away. One list for real soldiers and for people in the crowd together. |
| `CrowdMesh` | 292 | Everybody who just sits there, kept on the graphics card: building a thousand small bodies anew for every picture cost a quarter of the frame rate (measured 12-26). The stands are cut into blocks, and each is one draw: little bodies near the camera that looks, flat pictures of the same people in ... |
| `CrowdWater` | 85 | The crowd moves like water: large groups rise and sink together at the bottom of the stands, single people bob up near the top. A real sheet of water lies over the arena: hits in the fight and people who talk push it, and the waves run outwards. Only numbers here, a few thousand a tick however many ... |
| `DanceFx` | 118 | Puts a dancing soldier's body where DanceMoves says, blended in and out over a few ticks. |
| `EmoteFrames` | 104 | An emote's picture as it came from its site (PNG or GIF), cut into frames of one size. No Minecraft in here. |
| `EmotePics` | 416 | Emotes as pictures in the chat bubbles. BetterTTV, 7TV, FrankerFaceZ and Twitch emotes come from the mod Streamotes, unchanged, next to this one (StreamotesLink). This adds what it doesn't have: emoji in colour (Twemoji, CC-BY 4.0, by Twitter and contributors), TikTok's typed ones ("[smile]", as ... |
| `EpicFightDraw` | 72 | Draws the fighters with Epic Fight's body, in their own skin; the weapon and shield sit in its hands. Only loaded with Epic Fight. |
| `FarView` | 85 | The arenas are drawn whole: with a render distance of 3 chunks the far side of the Red vs Blue stadium, its stands and TVs were missing. Near an arena the game draws at least as far as that arena needs; anywhere else, and when the world closes, the player's own setting is back. |
| `FightDeskTv` | 338 | Draws the touch screen fight card and turns clicks on the TV into presses of its buttons (FightDesk). Everything is laid out on a square of 720 x 720, x to the right and y down, as large as it fits on the TV. |
| `Flipbook` | 40 | Moves in the crowd as an animator would do them: 24 pictures a second, and each one held on twos close by, on fours, sixes and eights further away. It goes by the game's time, never by the frame rate. On sixes and eights only a few strong poses are left, and who sits next to somebody is a little ... |
| `FxParticle` | 184 | The arena's own particle: always full bright, moves by its own speed (its updraft is built in) and the impact blast. Made only on the client, so nothing has to be registered. With a stretch it is a streak lying along its flight. |
| `GiftCards` | 43 | On a server the bridge can't reach the Chats Flotantes mod on this PC, so this game hands it the gift notices: one card per combo. |
| `Glow` | 178 | A little emission for the arena's text, pictures and health bars (they look dull under shaders). Everything drawn through a Source is drawn as usual, and on Source#finish() once more in the beacon-beam render type, which shader packs render as emissive (gbuffers_beaconbeam) and vanilla draws ... |
| `GodBarrier` | 341 | The shield in front of the stands: a pillar around the arena that nobody sees until something hits it. Then square pixels light up around that place, and the harder the hit, the further they spread and the further their colour runs through the rainbow: a pale blue ripple, then green and gold, then ... |
| `GodMarks` | 165 | The stains that stay on the shield for a while after a hit (MarkShape). Each has one small picture that is painted beside the game when it lands and a few times more while it crumbles; in between it costs a handful of quads. |
| `GodRubble` | 126 | The battlefield breaking under a God Wand spell (the Physics Mod's pieces) and its blocks flying back into place in the break. |
| `GodTv` | 161 | A God Wand spell on the arena's TVs: Vista leaves other mods' effects out of its pictures, so while a spell or the shield is to be seen they are let in, and the glowing volumes of the two big spells are painted over the TV's picture as over the screen. |
| `GodVeil` | 90 | The picture as it was before a spell's glow, laid over it again half see-through: nobody only sees white from inside a blast. |
| `GodWandFx` | 182 | A God Wand spell in the arena: the mod draws it full size in a world of its own, and that world is shown shrunk around the caster (GodWandPurpleMixin). The barrier is GodBarrier, the breaking field GodRubble. |
| `HandsClient` | 91 | The crew's hands on their own screen: which soldier they click, and the one they hold stays in front of them without a lag. The server decides everything. |
| `HealthBarsClient` | 371 | Fighter health bars, with the fighter's name above and the power line below. The fighter on the left of the screen has its bar (and its name) grow out to the left; the one on the right is its mirror image, so the two never cover each other when the fighters stand close. Damage leaves a white chunk ... |
| `ImpactFx` | 309 | Impact frames: the picture turns to black and white ink for a moment (white on black, then black on white, then grey back to colour), a storm of particles bursts out and the wind blows away from the attacker. Each picture decides for itself (no overlay that follows you round the world): the ... |
| `LikeTv` | 113 | The like tracker, see-through over the live picture, for a screen of any shape: the likes at the top, the drop party's meter and the way to the record at the bottom; on a long line of TVs the likes on the left, the two bars on the right. It knows nothing about which block or tape asks for it. |
| `LocalWind` | 80 | Small winds in one place, which Living Wind does not have: an updraft under each soldier with an aura, and the blast of an impact. ParticleWindMixin pushes every particle with it, LivingWindMixin adds the blast to Living Wind's own wind. Read from Particle Core's worker threads, so the field is ... |
| `MarkShape` | 404 | A stain on the shield: evidence of what hit it, how hard and from which side. A shape is thick lines that flow into each other, pushed about by slow noise. Only numbers in here, no game, so it can be painted beside the game and looked at without it. In blocks, x along the wall, y up, 0 = where it ... |
| `ModArmor` | 88 | Armor with a model of its own (Fantasy Armor, Iron's Spells robes, some Epic Knights helmets), drawn on soldiers like on players. Tiny Soldiers only knows Minecraft's flat armor pictures: the first looked like plain netherite, the second like a missing texture. GeckoLib is reached by name, so the ... |
| `NameFade` | 76 | Every arena: whoever the streamer looks at has a full name; the others' names get fainter the further they are from there and from the streamer, and fainter still from above the ring. TVs have their own view: names stay full on them. |
| `NamePics` | 187 | Pictures instead of plain font signs on the name tags. Only pictures that exist already: Minecraft's own (team wool, strength, heart) and the emoji the chat bubbles use. A picture is two spaces (8 pixels wide) whose style names it, so every width stays right; BakedText paints it into the same sheet ... |
| `PartyTv` | 76 | The drop party on every TV, see-through over whatever it shows: a banner in the free part of the picture, or a page of its own on the page TVs. Nothing in it moves but the clock. |
| `PhysicsBits` | 208 | The only class that touches the Physics Mod (Shatter loads it only if that mod is there): small solid blocks. |
| `Shatter` | 252 | Impact frames break soldiers: the body part the weapon touched bursts into blocks of the soldier's own material, thrown about by the Physics Mod. A killing blow takes the rest of the body with it a moment later; on a survivor the clay grows back. Without the Physics Mod the part still goes, only ... |
| `ShieldSkin` | 268 | The shield as one surface that remembers. Nothing lies on top of anything else: ripples (ShieldWaves) and the shapes of what hit (MarkShape) all feed the same glow, and there is one colour for it, by how deep it is there. The shape opens up behind the front of its own ripple, the ripple leaves a ... |
| `ShieldWaves` | 343 | The shield's picture: one surface around the whole arena, unrolled. A hit alone looks as it always did. Where two come together they join as two drops of water do: every line follows the common outline, so none runs through the other, the colours flow into each other, and a younger one inside an ... |
| `Shrinkable` | 6 | Added to every particle by ParticleMixin. |
| `SoldierArmorLayer` | 152 | Renders the HEAD, LEGS and FEET armor slots on a humanoid-shaped mob. Tiny Soldiers' own armor layer only displays the CHEST slot, so armor in the other three slots is normally invisible. This layer fills that gap, using the standard vanilla armor-render pattern (material layers, dye color, trims, ... |
| `SoldierPose` | 97 | Soldier-sized Better Combat body motion and the sword-across guard pose. |
| `SpellSize` | 125 | Iron's Spellbooks draws for player-sized fights; next to tiny soldiers its spells hid everything. Only the look shrinks (arena config spellScale / lightningScale): what a spell hits stays the same. |
| `StreamotesLink` | 67 | Asks the mod Streamotes (by Xspeed, all rights reserved, used unchanged) for an emote: text with the style it returns is drawn by that mod as the emote's picture, wherever Minecraft draws text. Without the mod, or if its insides change, there are only words. |
| `TapeLink` | 125 | The overlay tapes in a TV's VCR, or what the control panel put on it. Needs Curator Media 0.7.7: see there. |
| `TeamRings` | 213 | Red vs Blue: a pool of light in the team's colour under every soldier, so the teams are easy to tell apart whatever block, armor and name colour a viewer picked. It is the soldier's shadow: it lies on the ground under the body as it is drawn, over steps and slabs, and when the soldier jumps or a ... |
| `TestHooks` | 50 | Only for test runs on a copy (-Dclayarena.stats=true; otherwise nothing here runs): how well it runs every 5 seconds, a picture for every "SHOT name" in chat, and the end when a file "quit" appears. So no script has to touch the window. |
| `TvAds` | 288 | What the page TVs show: news and the Discord (iron block touching the TV, config/clayarena-ads.txt), the commands and how to play (coal block, config/clayarena-howto.txt). Read again a few seconds after a file is saved, so new pages need no new build. |
| `TvCost` | 161 | What the TVs' pictures cost, for tests only (-Dclayarena.stats=true): every 5 s in the log, with where the time goes. |
| `TvSaver` | 92 | A TV's live picture is the whole world drawn once more. It costs less without looking worse, and nothing at all while no TV is in view. The parts, each to be switched off with its name in tvSaverOff: view, clouds, sort, words, share, sky. |
| `Voices` | 270 | Soldiers mumble what their viewers chat: all capitals = they yell, exclamation points and wild emotes = louder still, thousands of them = a screaming crowd. Everything is mixed on a thread of its own into one stereo sound of the game's own sound system (so it follows the chosen device and the ... |
| `WideTv` | 309 | The overlays on a long line of TVs: a title at the left, the clock at the right, and everything else runs along in between in one to six lines, as high as the line of TVs allows. What fits stands still. |

## Client: the soldiers' voices (`client/voice/`)

| Class | Lines | What it is |
|---|---|---|
| `Mixer` | 374 | All the voices in one stereo sound. Who is heard goes by distance, as in other games: close by a few speak clearly, further away one now and then, softer, and beyond that nobody has a voice of their own. When too many want to speak the most important (fighters, whoever is on the screens) and the ... |
| `Speech` | 253 | Turns a chat into mumbling: rough sounds, one letter each, and how loud it is meant. Sounds: vowels A(ah) a(cat) e i E(ee) O(oh) c(aw) U(oo) u(uh) R(er), slides I(eye) Y(ay) W(ow) X(oy); consonants p b t d k g f v s z S(sh) C(ch) J h T(th) m n N(ng) l r w y; ' ' between words, ',' a breath, ':' ... |
| `Throat` | 463 | One soldier's mumble, made sample by sample (second version, 12-30: the first one buzzed and hurt). A soft, rounded throat sound with breath in it goes through a mouth that glides from sound to sound; the pitch wanders like a person's, every syllable swells and fades, the sharp top is cut off, and ... |

## Mixins into Minecraft and other mods, server side (`mixin/`)

| Class | Lines | What it is |
|---|---|---|
| `CrowdCollideMixin` | 23 | Walking in the stands and dropped items only stop at blocks: no search for solid neighbours (boats, shulkers). |
| `CrowdPushMixin` | 17 | Soldiers in the stands don't look for people to push away, every tick, each of them. Fighters still do. |
| `CrowdSoldierMixin` | 23 | Tiny Soldiers looks for soldiers nearby in its tick and does nothing with the answer: left out for the stands. |
| `ItemStuckMixin` | 19 | A dropped item checks every tick whether it is stuck: in blocks only, without going through every soldier and spell nearby. |
| `ProjectileHitMixin` | 13 | Lets the arena say where exactly a missile hits. |
| `SoldierPickupMixin` | 24 | Tiny Soldiers' own soldiers take armor, weapons, shields and materials off the floor. An arena soldier must not: the arena hands things out itself (Match.pickUp), and what Tiny Soldiers took was lost for the viewer. Its check number 5 does nothing. |
| `SpellStuckMixin` | 26 | Iron's Spells' small magic arrows stay in the ground for 15 seconds, harmless: here one second, or hundreds pile up in a big battle. |

## Mixins, client side (`mixin/client/`)

| Class | Lines | What it is |
|---|---|---|
| `BannerRendererMixin` | 37 | The names on the arena's MVP and OG banners. |
| `BmcBodyTransformMixin` | 32 | Better Mob Combat Reimagined moves and tilts the whole mob with the player animation's "body" track, in player units: on a tiny soldier that pivots above its head and tips the whole body over. Replace it with the same motion shrunk to the soldier (twist, lean and step), or skip it if bodyMotion is ... |
| `CrowdTvMixin` | 27 | The seated crowd on the TVs: Vista leaves out what mods draw into the world, so there it is drawn from here (and only there). |
| `EntityRenderDispatcherMixin` | 54 | Spells and lightning are drawn smaller. |
| `EpicSlamMixin` | 23 | Epic Fight's greatsword dash tilts the ground's blocks up for some seconds: not in the versus arena, its floor stays whole. |
| `FireworkFlashMixin` | 14 | The glow of a firework burst is 14 blocks wide and has a size of its own, which Particle.scale does not reach. |
| `FloatingChatsTestMixin` | 49 | Chats Flotantes 3D's test mode (F7) makes up chat messages. With the arena running, each one goes to the arena instead: the made-up user becomes a viewer with a soldier in the stands and the message shows in a bubble over it. Real messages and test donations are left to Chats Flotantes. |
| `GameRendererMixin` | 18 | Impact frames go over the finished world, under the HUD (and also with the HUD hidden). |
| `GodWandAtomicMixin` | 50 | God Wand's I am Atomic, shrunk around the soldier that casts it while an arena spell is on (see GodWandFx). |
| `GodWandDebrisMixin` | 16 | The mod's own flying rubble is as big as at full size and lands in the stands: the arena throws its own. |
| `GodWandFugaMixin` | 42 | God Wand's Fuga, shrunk around the soldier that shoots it while an arena spell is on (see GodWandFx). |
| `GodWandGateMixin` | 37 | Silent Gate at the arena's size (see GodWandFx). |
| `GodWandGlowMixin` | 30 | The glow round the gate, the swords and the ice: no flash, no shaking picture (seizure safety), and only on the screen. |
| `GodWandIceMixin` | 46 | The ice spears and the cut at the arena's size (see GodWandFx). |
| `GodWandIceSoundMixin` | 16 | The ice is heard where it is seen. |
| `GodWandNovaMixin` | 52 | The Supernova itself: drawn like I am Atomic, over the finished picture (see GodWandPostMixin). |
| `GodWandNovaRibbonMixin` | 27 | The light that falls into the Supernova, at the arena's size. |
| `GodWandPostMixin` | 54 | The glowing volumes of Fuga and I am Atomic are painted over the picture: at the arena's size, and without flash frames. |
| `GodWandPurpleMixin` | 48 | God Wand's Purple, shrunk around the soldier that casts it while an arena spell is on (see GodWandFx). |
| `GodWandRangeMixin` | 15 | A shrunk Purple flies on until the arena stops it: the field is wider than its own range at that size. |
| `GodWandShakeMixin` | 15 | A shrunk blast never moves anybody's own view. |
| `GodWandSoundMixin` | 18 | The sound of a flying Purple follows the shrunk one. |
| `GodWandStillMixin` | 16 | No arena spell shakes anybody's own view. |
| `GodWandSwordsMixin` | 44 | Sword Rain at the arena's size (see GodWandFx). |
| `GodWandTvMixin` | 41 | The TVs show a God Wand spell and the shield (see GodTv); without one Vista stays as it is set. |
| `GuiTitleFitMixin` | 56 | The big on-screen titles (the "X vs Y" and "... WINS" announcements) shrink to fit inside the centre square that the camcorder viewfinder films (its black bars cover the sides), so they are never cut off on stream. |
| `ItemEntityRendererMixin` | 26 | Dropped items are drawn 70% smaller (even a stick was too big next to the soldiers, too cluttered). |
| `LightningMixin` | 33 | The arena's own bolts (Match.lightning marks them silent) light up the sky and thunder only for who is near them: a real bolt does so for everybody who has its chunk, with thunder that carries through the whole world. The weather's bolts stay as they are. |
| `LivingEntityRendererMixin` | 93 | Remembers which entity is being drawn (spectator name tags, Better Combat body lean), and the spectator alpha. |
| `LivingLerpMixin` | 31 | A fighter's place comes every tick with Epic Fight: go there at once, not over three ticks, or the body trails behind its own steps. |
| `LivingWindMixin` | 26 | Living Wind only knows one wind for the whole world; this adds the impact blast to it around the fighters. |
| `OptionsSaveMixin` | 18 | The draw distance near an arena is only borrowed: options.txt always gets the player's own one. |
| `ParticleEngineMixin` | 22 | Every particle that appears next to a tiny soldier is shrunk (size and spread) to the soldier's scale. |
| `ParticleMixin` | 71 |  |
| `ParticleWindMixin` | 40 | The arena's local winds (updrafts under the auras, the blast of an impact) carry every particle that moves. |
| `SoldierChestplateMixin` | 33 | Tiny Soldiers' chestplate layer: chestplates with a model of their own are drawn with it (ModArmor). |
| `SoundOptionsMixin` | 21 | "Soldier Voices" right under the master volume in Music & Sounds. |
| `SpellBeamMixin` | 17 |  |
| `SpellBlockMixin` | 38 | The ground and fire that earthquake and raise hell throw up: pebbles instead of blocks. |
| `SpellShockwaveMixin` | 15 | Its ring has a size of its own, which Particle.scale does not reach. |
| `SpellZapMixin` | 24 | Iron's Spellbooks' lightning arcs: thin and with small zigzags and branches, still from one end to the other. |
| `TvCloudsMixin` | 26 | What can be left out of a TV's picture: the sky when its camera looks down (the stars and moons cost a third of a picture), and the clouds (gained nothing, off). |
| `TvFarMixin` | 16 | A TV at the other end of a big arena keeps moving: Vista freezes the picture from its update distance on (see FarView). |
| `TvSizeMixin` | 28 | The Red vs Blue stadium's TVs are 21 blocks wide, and Vista makes a picture finer the bigger the TV is: 63 million pixels for one of those, many times a second. They get the same picture as the old arena's 7 block TV (108 = 16 * 7 - 4), and that picture's name too: with a name of their own the ... |
| `TvSortMixin` | 28 | For Sodium the eye jumped from the streamer to the TV's camera and back with every picture, and all the glass and water in between was sorted anew each time. The sorting stays with the streamer (Vista does the same for its mirrors). |
| `TvUnseenMixin` | 30 | A TV that isn't in view needs no new picture (see TvSaver). |
