# Other people's work

No file of another mod, of Minecraft or of TikTok is in this folder.

## In this folder

| What | Whose | Licence |
|---|---|---|
| `stubs/net/godwand`, and the arithmetic of `GodWandImpl.rain` | God Wand by HyIsNoob, its Java code | MIT, text below |
| `gradlew`, `gradlew.bat`, `gradle/wrapper` | Gradle | Apache License 2.0, https://www.apache.org/licenses/LICENSE-2.0 |

Everything else, the pictures and the voices too, was made for Clay Arena. `client/SoldierArmorLayer.java` comes from the streamer's own add-on Tiny Soldier Strategies.

## What it works with, by link only

The code talks to these mods when they are installed. Each belongs to its authors and has its own licence. `mods.tsv` has the exact files and their official pages, and the build downloads them from there.

- **Tiny Soldiers** (https://modrinth.com/mod/tiny-soldiers), **CC BY-NC-SA 4.0**: the soldiers themselves. Clay Arena can't run without it. It contains none of its files and calls it by reflection. Its licence does not allow commercial use, so ask its author before you use it in anything that earns money.
- **Epic Fight** (https://modrinth.com/mod/epic-fight), GPL-3.0-or-later: how the soldiers move and strike. `EpicFightImpl` calls its public classes.
- **Iron's Spells 'n Spellbooks** (https://modrinth.com/mod/irons-spells-n-spellbooks), all rights reserved: the magic. `MagicImpl` calls its public classes.
- **Physics Mod** (https://modrinth.com/mod/physicsmod), all rights reserved: broken pieces.
- **vista** (https://modrinth.com/mod/vista_tv), Supplementaries Team License: the TVs.
- **Better Combat**, **Better Mob Combat Reimagined** and **playerAnimator**: an older way to strike that the code still knows.
- The rest of `mods.tsv` brings gear for the soldiers, or is needed by the mods above.

While the game runs, `EmotePics` loads single emotes from Twitch, BetterTTV and 7TV, and emoji from Twemoji (graphics CC BY 4.0, https://github.com/jdecked/twemoji). None are stored here.

Minecraft is Mojang's. TikTok and the names of its gifts are TikTok's. This project is connected with neither.

## The licence of God Wand's Java code

```
MIT License (Applies to Java source and its Java compatibility adapters)

Copyright (c) 2026 HyIsNoob (God Wand contributors)

Permission is hereby granted, free of charge, to any person obtaining a copy
of this software and associated documentation files (the "Software"), to deal
in the Software without restriction, including without limitation the rights
to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
copies of the Software, and to permit persons to whom the Software is
furnished to do so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in all
copies or substantial portions of the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
SOFTWARE.
```
