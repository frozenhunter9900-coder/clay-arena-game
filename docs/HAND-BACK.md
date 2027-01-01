# Updates, and handing your work back

Work on a branch of your own:

```
git switch -c mode/storm
```

Commit small and often.

## A new version arrives

The files in this folder are replaced by the new version's. Commit your work first, then merge that into your branch. With conflicts: read both sides. The new version's text stays, and your marked `// mode:` lines go back in. Then run both searches in `NEW-MODE.md` again, because the new version may have new places that ask which mode is on. Build, run `smoke`, and test your mode again.

If the test map or its settings changed, your running copy stays the old one until you delete `run/server/world` and `run/server/config/clayarena.json` together (for the client `run/client/saves/ClayArena` and `run/client/config/clayarena.json`). Both or neither: the settings belong to the world. Save what you built in there first.

## Handing it over

1. Merge the latest version.
2. Go through "Before you say it works" in `AGENTS.md`.
3. Write `docs/modes/<name>.md`, short: what it is, the rules, what a knockout costs, new settings, commands and emotes, buttons, changed files, what you tested and what you didn't.
4. Look at your own changes (`git diff --stat`). Files you didn't mean to change don't belong in it, and nothing private does.
5. Hand over the source, never a jar, the way you agreed with the streamer. Say if it brings anything that isn't your own work, with its licence.

What happens then: the changes are read, tried on a copy with invented viewers, and put into a coming version if the streamer wants them. It can come back with questions.
