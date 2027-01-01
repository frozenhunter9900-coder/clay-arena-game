# Stubs

Names and signatures of two mods that are not in this folder, so that the code compiles without them. None of this goes into the jar. Don't build on it.

- `net/godwand`: God Wand by HyIsNoob (its Java code is under the MIT licence, see `THIRD-PARTY.md`). `GodWandImpl` calls it. The mod is not in the real game any more, and that class is only loaded when the mod is there.
- `com/thecurator`: Curator Media, the streamer's second mod. `StadiumLink`, `StadiumPanel`, `FightDesk` and `client/TapeLink` call it, and are only used when the mod is there.
