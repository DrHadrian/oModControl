# Changelog

## 0.1.0 (unreleased)

Supported: Paper and Folia 26.3.

### Added
- Plugin foundation: `/mods help`, `info`, `version`, `reload`, `status` and `storage migrate`.
- Storage in YAML, SQLite (default) or MySQL/MariaDB, with migration between any two of them.
- English and German messages, editable in `lang/`.
- Startup checks and `/mods status` diagnostics.
- The login check: the client mod reports its mods and packs during the configuration phase, the
  server looks unknown files up on Modrinth once, applies the rules and lets the player in or tells
  them what to fix, in their game language. Report-only mode, `check.*` and `modrinth.*` settings,
  status line "Mod check".
