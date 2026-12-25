# Changelog

## 0.1.0 (unreleased)

Supported: Paper and Folia 26.3.

### Changed
- **Chat colours: the o-net raspberry palette** (decided 24 Dec 2026), the same as the o-net website's dark mode: `<primary>` #F2798F, `<hl>` #EAEBEF (white), `<success>` #74D3B3, `<error>` #FFA474, `<warn>` #F2C14E, `<muted>` #909298, base text #BABDC6; `<separator>` stays #555555. Shared class `Palette` changed; the new shared `PaletteColoursTest` checks it against a copy of the website's `colours.json` (`src/test/resources/kit/`). Language files are unchanged.

### Added
- `Sounds.HOVER` (shared with the other plugins; unused here so far), so `Sounds` is identical in every plugin again.
- Shared `Lang`: the lists the status checks read (problems, languages) are volatile, so `/mods status` reads them safely on any thread (Folia).
- Plugin foundation: `/mods help`, `info`, `version`, `reload`, `status` and `storage migrate`.
- Storage in YAML, SQLite (default) or MySQL/MariaDB, with migration between any two of them.
- English and German messages, editable in `lang/`.
- Startup checks and `/mods status` diagnostics.
- The login check: the client mod reports its mods and packs during the configuration phase, the
  server looks unknown files up on Modrinth once, applies the rules and lets the player in or tells
  them what to fix, in their game language. Report-only mode, `check.*` and `modrinth.*` settings,
  status line "Mod check".
- Staff tools: `/mods queue` (approval queue dialog, notice for staff on join), `add`, `rule`,
  `remove`, `minversion`, `rules`, `inspect`, `exempt`, `unexempt`, `history`, with the permissions
  `omodcontrol.admin.rules`, `inspect`, `exempt`, `exempt-long` and `history`.
- Logging of staff actions to daily log files and the history, `logging.*` settings, status line
  "Logging". Sightings older than 90 days are deleted daily.
- The modpack: follows the required and recommended rules at exact versions, with pack versions
  and the last 10 contents kept. `/mods pack`, `pack build` (.mrpack), `pack import`, `pack publish`,
  `outdated`, `update` (dialog with checkboxes and strictness: optional, grace days, right away),
  `pin`, `unpin`, `rollback`, `versioncheck`, `setversion`, permission `omodcontrol.admin.pack`,
  `pack.*` settings, status line "Modpack". Uploads go to your Modrinth project; minimum versions
  are only set once the upload worked.
- CI boots a real Paper and a real Folia server with the plugin and runs `/mods` commands from
  the console; `./gradlew runFolia` starts a local Folia test server.

### Fixed
- A storage migration into YAML could end half old, half new: when writing a file failed while the import was being finished (e.g. a full disk), the files already written kept the new data, the others the old, and the rollback did nothing. Now every table is put back as it was before the migration, in memory and on disk (a file the migration created is removed again), as oStats, oShops and oGraves do it. The files are put back newest first, so on a full disk each one gets back the space it had, and a file the failed write never replaced is left as it is (with its comments). If a file can't be put back either, the log names it and the backup this migration made, or says that it made none (it makes one only when YAML holds entries it can read).
- Every step of `onDisable` runs on its own: one that fails (as display removal did on Folia's shutdown thread in oGraves and oShops) is logged and the rest still runs, so the storage is always closed.
- `/mods reload` and storage switches paused the server while a database connected and while the
  rules were read. The new storage is now opened in the background while the old one keeps working
  (the same storage type, e.g. other MySQL settings, is closed first and locked until then), then
  takes over on the global thread; the rules and the pack are read on the storage thread and
  taken over on the global thread. The answer comes once the new storage is connected. A migration
  can't start while a reload reconnects (new message `storage.reconnecting`).
- `/mods inspect <player>` only listed problems and counted the rest ("50 more are fine"). It now
  lists every mod and pack with its status under the current rules (to remove, to update,
  undecided, required, recommended, allowed), problems first, then by name, 15 per page
  (`/mods inspect <player> [page]`). Mods built into the game or inside another mod's jar are counted
  on the last page.
