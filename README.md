# oModControl

Client mod control for our vanilla-like SMP: checks which client mods players use when they join,
with required, allowed and blocked mods managed in-game, and helps players fix their setup instead
of just kicking them.

> **Status: in development.** The login check and the staff tools (queue, rules, inspect,
> exemptions, history) work on the server side. Mod updates, modpack import/export, NoRisk Client
> support and the companion client mod follow in the next releases; see [CHANGELOG.md](CHANGELOG.md).
> `check.report-only` is on by default; keep it on until the client mod is released, or every
> player is refused.

## Contents

1. [Overview](#overview)
2. [Installation](#installation)
3. [How it works](#how-it-works)
4. [The modpack](#the-modpack)
5. [Commands](#commands)
6. [Permissions](#permissions)
7. [Configuration](#configuration)
8. [Storage](#storage)
9. [Logging](#logging)
10. [Messages & languages](#messages--languages)
11. [Status & troubleshooting](#status--troubleshooting)
12. [Upgrading](#upgrading)
13. [For developers](#for-developers)

## Overview

Planned features (being built in stages):

- A check during login, before the player enters the world, using a small Fabric companion mod.
- Rules per Modrinth project (required, recommended, allowed, blocked), so mod updates need no staff work.
- An approval queue for mods nobody has decided on yet, a report-only mode for the rollout, and player inspection.
- A modpack that follows the rules: import and build `.mrpack` files, update commands, and uploads to your Modrinth project.
- NoRisk Client support.

## Installation

Requirements:

- Paper or Folia 26.3 (the same jar runs on both)
- Java 25
- No other plugins

Steps:

1. Put `oModControl-<version>.jar` into `plugins/`.
2. Start the server. oModControl creates `plugins/oModControl/config.yml`, the language files in
   `plugins/oModControl/lang/` and its storage (SQLite by default, `plugins/oModControl/omodcontrol.db`).
3. Grant the permissions below with your permission plugin (e.g. LuckPerms). Every permission defaults
   to false, operators included.

## How it works

**When a player joins**, before they enter the world (Minecraft's configuration phase):

1. The oModControl client mod says hello on the channel `omodcontrol:check`. The server answers
   with a one-time code and the current rule version.
2. The client mod reports every loaded mod (mod id, version, file name, SHA-512 of the jar) and the
   active resource and shader packs, in parts if the list is long, with that code.
3. The server asks Modrinth which project each file belongs to. Each file is asked about once, ever;
   the answer is stored. A login waits at most `check.lookup-seconds` for Modrinth: files it couldn't
   ask about in time (or while Modrinth is down) are let in and checked on the next login.
4. The rules decide (first match wins for each file):
   1. a rule for this exact file (`file:<sha512>`),
   2. a rule for the file's Modrinth project (`project:<id>`), which covers every version of it,
   3. a rule for the reported mod id (`mod:<id>`), for files that aren't on Modrinth,
   4. no rule: `check.unlisted-mods` / `check.unlisted-packs` decide, and the file shows up in the
      approval queue.

   Mods built into every client (`minecraft`, `java`, `fabricloader`) are ignored. Mods that come
   inside another mod's jar are covered by that jar, unless a `mod:` rule blocks them. A file that
   isn't on Modrinth but claims the mod id and version of a file that is (a modified copy) is refused,
   unless a `file:` rule allows exactly that file.
5. Required mods that are missing must be installed; recommended ones are only suggested. A project
   rule can set a minimum version, optionally with a grace period during which older versions are
   still let in with a reminder.
6. The server sends the verdict to the client mod (which shows the player what to fix and can
   download it) and either lets the player in or disconnects them with a short list of what to change,
   in the player's game language (German clients get German).

| Situation | What happens |
|---|---|
| Everything fits | The player joins; recommended mods and optional updates are suggested by the client mod |
| Something must change | Disconnected with what to install, update or remove |
| A modified copy of a Modrinth file | Disconnected (refused) |
| No client mod (no answer within `check.timeout-seconds`) | Disconnected with a hint to install it, and `check.pack-url` if set |
| The client mod's answer is unusable (wrong code, cut off, too large) | Disconnected; logged |
| An error on the server's side | The player is let in; logged |
| The storage is locked | Nobody is checked until it is fixed (`/mods status` shows it) |

**Report-only mode** (`check.report-only: true`, the default) checks and records everyone but refuses
nobody: the client mod is told what would be needed, as suggestions. Leave it on for the first days,
so the queue fills with what your players really use, decide on those mods, then set it to `false`.

Permissions can't be checked during a login (there is no player yet), so there is no bypass
permission. Instead, staff exempt single players for a while (`/mods exempt`): their mods are still
checked and recorded, but they aren't refused until the exemption ends.

**For staff:**

1. In report-only mode, let players join for a few days. Everything they use that nobody decided on
   yet collects in the **approval queue**.
2. Open it with `/mods queue`: one button per mod or pack, most used first, with how many players use
   it. Click one, then **Allow**, **Recommend**, **Require** or **Block**. The decision counts for
   everyone from the next login; the next entry is shown. Staff with `omodcontrol.admin.rules` are told
   on join how much is waiting.
3. Mods you already know about can be decided directly: `/mods add sodium required` (by the Modrinth
   URL name or id). For files that aren't on Modrinth, or a single exact file, use `/mods rule`.
4. Turn `check.report-only` off once the queue is sorted.
5. Support case: `/mods inspect <player>` shows the player's last check and every mod and pack they
   had, with what each means under the rules as they are now (to remove, to update, undecided, or
   required/recommended/allowed); the ones to look at come first. Mods built into the game or inside
   another mod's jar are only counted, since the jar they are in decides. If needed, `/mods exempt <player> 30 <reason>` lets them in for 30
   minutes while it is sorted out.

Every change is logged with who made it ([Logging](#logging)) and shown with `/mods history`.

What is stored per player: the mods and packs they were last seen with (for the approval queue), and
their last check with its result (for inspecting support cases). See [Storage](#storage).

## The modpack

oModControl keeps a modpack that always fits the rules: every **required** project is in it as
required, every **recommended** one as optional, plus the client mod (`pack.companion-project`).
Each file is kept at one exact version; players are offered exactly those versions to download.

**Getting your existing pack in:** put its `.mrpack` into `plugins/oModControl/import/` and run
`/mods pack import <file>`. Every file Modrinth knows is taken at exactly the pack's version and its
project becomes required (optional files: recommended). Server-only files are left out; files that
aren't on Modrinth and overrides (configs) can't be imported and are counted, so you can decide on
them in the queue. Importing the same pack again changes nothing.

**Adding and removing:** decide on projects as usual (`/mods add`, the queue). Making a project
required or recommended adds its newest version to the pack; removing the rule removes it. Each
change raises the pack version (`1.0.0`, `1.0.1`, ...), and the contents before it are kept (the last
10), so `/mods rollback` can go back.

**Updates:** `/mods outdated` lists what has a newer version. `/mods update` (or `update <project>`)
opens a dialog: tick the files and choose how strict the update is:

| Strictness | What players notice |
|---|---|
| Optional | Nothing is refused; the client mod offers the new version |
| After a grace period | Older versions are let in with a reminder for the chosen days, then refused |
| Right away | Older versions are refused from the next login |

The console (or a player who names it) gives the strictness as an argument:
`/mods update all grace 7`. Pinned files (`/mods pin`) stay where they are unless named on their own.
`/mods rollback` goes back to the contents before the last change and removes minimum versions that
are newer than what the pack now holds, so nobody is refused for a version the pack doesn't have.

**Uploading to Modrinth:** create the modpack project once on modrinth.com, then set
`pack.modrinth.project`, `pack.modrinth.token` and `pack.fabric-loader`. Every update, rollback and
version change is uploaded as a new version with a changelog of what changed; `/mods pack publish`
uploads by hand (e.g. after an upload failed). With uploads set up, minimum versions are only set
**after the upload worked**, so players are never asked for a version their launcher can't get yet.
Without uploads, `/mods pack build` writes the file for you to upload yourself.

**A new Minecraft version:** `/mods versioncheck 26.4` shows which files exist for it. When enough
do, `/mods setversion 26.4` moves every file to its newest version for 26.4, leaves out the ones
that don't exist yet, writes `check.game-version` and reloads. Nothing changes if a file couldn't be
looked up.

## Commands

| Command | Description | Permission |
|---|---|---|
| `/mods` | Same as `/mods help` | `omodcontrol.command.help` |
| `/mods help` | Shows all commands you can use | `omodcontrol.command.help` |
| `/mods info` | Shows what the plugin does | `omodcontrol.command.info` |
| `/mods version` | Shows the plugin and server version | `omodcontrol.admin.version` |
| `/mods reload` | Reloads the configuration and language files | `omodcontrol.admin.reload` |
| `/mods status` | Shows the plugin's status and diagnostics | `omodcontrol.admin.status` |
| `/mods storage migrate <from> <to> [confirm]` | Copies all data to another storage type | `omodcontrol.admin.storage` |
| `/mods queue` | The approval queue (a dialog; a list for the console) | `omodcontrol.admin.rules` |
| `/mods add <project> <decision>` | Decides on a Modrinth project, by URL name (`sodium`) or id (`AANobbMI`) | `omodcontrol.admin.rules` |
| `/mods rule <project\|file\|mod> <id> <decision>` | Decides on a project id, an exact file (its SHA-512) or a mod id, without asking Modrinth | `omodcontrol.admin.rules` |
| `/mods remove <project\|file\|mod> <id> [confirm]` | Removes a rule (asks for confirmation) | `omodcontrol.admin.rules` |
| `/mods minversion <project-id> <version\|none> [grace-days]` | Oldest allowed version of a project (Modrinth version id or number, for `check.game-version`); older ones are let in with a reminder for up to 365 grace days. `none` removes it | `omodcontrol.admin.rules` |
| `/mods rules [page]` | Lists every rule, required ones first | `omodcontrol.admin.inspect` |
| `/mods inspect <player> [page]` | A player's last check and every mod and pack they had, under the current rules: problems first, then the rest by name, 15 per page | `omodcontrol.admin.inspect` |
| `/mods exempt <player> <minutes> [reason]` | Lets a player join without being refused (up to 60 minutes; longer needs `omodcontrol.admin.exempt-long`) | `omodcontrol.admin.exempt` |
| `/mods unexempt <player>` | Ends an exemption | `omodcontrol.admin.exempt` |
| `/mods pack` | What is in the modpack: version, files, Minecraft and Fabric Loader version, upload setup | `omodcontrol.admin.pack` |
| `/mods pack build` | Writes the modpack file to `plugins/oModControl/packs/` | `omodcontrol.admin.pack` |
| `/mods pack import <file>` | Imports a `.mrpack` from `plugins/oModControl/import/` | `omodcontrol.admin.pack` |
| `/mods pack publish` | Uploads the modpack as it is now to your Modrinth project | `omodcontrol.admin.pack` |
| `/mods outdated` | Lists modpack files that have a newer version on Modrinth | `omodcontrol.admin.pack` |
| `/mods update [all\|<project>] [optional\|now\|grace <days>]` | Updates modpack files. Players get a dialog with checkboxes and how strict the update is; with a strictness (or from the console) it updates at once | `omodcontrol.admin.pack` |
| `/mods pin <project>` / `/mods unpin <project>` | Keeps a file at its version: `update all` leaves it out | `omodcontrol.admin.pack` |
| `/mods rollback [confirm]` | Goes back to the modpack before the last change (asks for confirmation) | `omodcontrol.admin.pack` |
| `/mods versioncheck <game>` | Which modpack files exist for another Minecraft version | `omodcontrol.admin.pack` |
| `/mods setversion <game> [confirm]` | Moves the modpack and the check to another Minecraft version (asks for confirmation) | `omodcontrol.admin.pack` |
| `/mods history [page]` | Logged staff actions, newest first | `omodcontrol.admin.history` |

Decisions are `required`, `recommended`, `allowed` and `blocked`. Player names also work for players
who were refused and never got in (they are known from their checks).

The console may use every command. Players only see the commands they have permission for.

## Permissions

| Permission | Description | Default |
|---|---|---|
| `omodcontrol.command.help` | `/mods help` | false |
| `omodcontrol.command.info` | `/mods info` | false |
| `omodcontrol.admin.version` | `/mods version` | false |
| `omodcontrol.admin.reload` | `/mods reload` | false |
| `omodcontrol.admin.status` | `/mods status` | false |
| `omodcontrol.admin.storage` | `/mods storage migrate` | false |
| `omodcontrol.admin.rules` | Changing rules: `/mods queue`, `add`, `rule`, `remove`, `minversion` | false |
| `omodcontrol.admin.inspect` | `/mods rules`, `/mods inspect` | false |
| `omodcontrol.admin.exempt` | `/mods exempt` (up to 60 minutes), `/mods unexempt` | false |
| `omodcontrol.admin.exempt-long` | Exemptions longer than 60 minutes | false |
| `omodcontrol.admin.pack` | The modpack and its updates: `/mods pack ...`, `outdated`, `update`, `pin`, `unpin`, `rollback`, `versioncheck`, `setversion` | false |
| `omodcontrol.admin.history` | `/mods history` | false |
| `omodcontrol.command.*` | All player commands | false |
| `omodcontrol.admin.*` | All admin actions | false |
| `omodcontrol.*` | Everything | false |

Recommended setup:

| Group | Permissions |
|---|---|
| Players | `omodcontrol.command.*` |
| Support / moderators | `omodcontrol.command.*`, `omodcontrol.admin.inspect`, `omodcontrol.admin.exempt`, `omodcontrol.admin.history` |
| Admins | `omodcontrol.*` (includes `omodcontrol.admin.pack`) |

Only admins change rules; moderators can look at everything and let a player in for up to an hour.

## Configuration

`plugins/oModControl/config.yml`:

| Option | Type | Default | Description |
|---|---|---|---|
| `config-version` | number | `1` | Layout version of the file. Don't change it. |
| `prefix-name` | text | `Mods` | Name in the chat prefix (`Mods » ...`), 1-32 characters |
| `check.unlisted-mods` | `block`, `allow` | `block` | Mods no rule covers yet: removed until staff allow them, or allowed until staff block them |
| `check.unlisted-packs` | `block`, `allow` | `allow` | The same for resource and shader packs |
| `check.timeout-seconds` | 1-30 | `5` | How long a login waits for the client mod before it counts as not installed |
| `check.lookup-seconds` | 1-20 | `3` | How long a login waits for Modrinth; later answers count from the next login |
| `check.report-only` | true/false | `true` | Record everyone, refuse nobody. On by default so a fresh install locks nobody out |
| `check.game-version` | text | `26.3` | Minecraft version that downloads are for |
| `check.loader` | `fabric` | `fabric` | Mod loader that downloads are for (only Fabric is supported) |
| `check.pack-url` | `https://` link or `""` | `""` | Your modpack, shown to players without the client mod |
| `modrinth.contact` | text, max 100 | `""` | How Modrinth can reach you (sent with every request, as Modrinth asks) |
| `pack.name` | text, 1-64 | `Server modpack` | The modpack's name (and file name) |
| `pack.summary` | text, max 256 | `""` | A short description in the pack |
| `pack.fabric-loader` | version or `""` | `""` | The Fabric Loader version the pack names, e.g. `0.17.2`. Needed to build and upload it |
| `pack.companion-project` | project id or URL name, or `""` | `""` | The oModControl client mod's Modrinth project; added to the pack as required |
| `pack.modrinth.project` | project id or URL name, or `""` | `""` | Your modpack project on Modrinth that new pack versions are uploaded to |
| `pack.modrinth.token` | text | `""` | A Modrinth personal access token with the "Create versions" scope. Never logged or shown |
| `pack.modrinth.status` | `listed`, `unlisted` | `listed` | How uploaded versions appear on the project page |
| `logging.files` | true/false | `true` | One line per staff action in `logs/YYYY-MM-DD.log` |
| `logging.history` | true/false | `true` | Keep staff actions in the storage (`/mods history`) |
| `logging.keep-days` | 0-36500 | `0` | Delete log files and history entries older than this; 0 keeps them forever |
| `storage.type` | `yaml`, `sqlite`, `mysql` | `sqlite` | Where data is stored (see [Storage](#storage)) |
| `storage.mysql.host` | text | `localhost` | MySQL/MariaDB server |
| `storage.mysql.port` | 1-65535 | `3306` | |
| `storage.mysql.database` | text | `minecraft` | |
| `storage.mysql.username` | text | `minecraft` | |
| `storage.mysql.password` | text | `""` | Never logged or shown |
| `storage.mysql.table-prefix` | letters, digits, `_`, max 24 | `omodcontrol_` | Prefix for all table names |
| `storage.mysql.pool-size` | 1-100 | `10` | Most connections kept open |
| `storage.mysql.ssl` | true/false | `false` | Encrypt the connection |
| `storage.mysql.allow-public-key-retrieval` | true/false | `true` | Needed by MySQL 8.4+ without SSL |
| `storage.mysql.properties` | map | `{}` | Extra MySQL driver options |

Invalid values are reported in the console and in `/mods status` (key, bad value, default used), and
the default is used. Settings added by an update are filled in automatically; your values and
comments stay.

## Storage

| Type | Good for | Where |
|---|---|---|
| `yaml` | Small servers, admins who want to read the files | `plugins/oModControl/data/*.yml` |
| `sqlite` | Default, any single server | `plugins/oModControl/omodcontrol.db` |
| `mysql` | Several servers sharing the same rules | A MySQL or MariaDB database |

**MySQL/MariaDB setup:** create a database and a user with all rights on it, fill in `storage.mysql`,
set `storage.type: mysql` and run `/mods reload`. Several plugins can share one database thanks to the
table prefix.

If the configured storage can't be opened, oModControl says why in the console and in `/mods status`,
and never falls back to another type (that would split the data). The mod check is off until the
problem is fixed and `/mods reload` is run.

**Moving between types:** `/mods storage migrate <from> <to>`

1. The target is checked; if it already has data, you are asked to confirm (the console repeats the
   command with `confirm`).
2. Changes are paused while the data is copied.
3. The target's old data is backed up first: SQLite and YAML to `plugins/oModControl/backups/`, MySQL
   to copies of the tables with a `_bak_<time>` suffix.
4. Everything is copied and then verified record by record. Any difference rolls the target back.
5. On success, click **Switch to ... now** (or set `storage.type` yourself and run `/mods reload`).

The source data is never changed or deleted by a migration.

## Logging

Every staff action is logged once, after it succeeded:

| Action | When | Fields |
|---|---|---|
| `RULE_SET` | A rule was set or changed (`add`, `rule`, the queue) | `subject`, `name`, `decision`, `before` (the old decision or `none`) |
| `RULE_REMOVED` | A rule was removed | `subject`, `name`, `decision` |
| `MIN_VERSION_SET` | A minimum version was set | `subject`, `name`, `version`, `version-id`, `grace-until` |
| `MIN_VERSION_CLEARED` | A minimum version was removed | `subject`, `name` |
| `EXEMPT_ADDED` | A player was exempted | `player`, `player-uuid`, `minutes`, `until`, `reason` |
| `EXEMPT_REMOVED` | An exemption was ended | `player`, `player-uuid` |

The actor is the staff member (name and UUID), or `#oModControl` when no player was behind it (the
console, RCON, command blocks).

- **Log files** (`logging.files`): `plugins/oModControl/logs/YYYY-MM-DD.log`, one line per action, in
  the server's time zone, e.g.

  ```
  2026-10-31T23:10:04+01:00 oModControl EXEMPT_ADDED actor=Steve uuid=069a79f4-44e9-4726-a5be-fca90e38aaf5 player=Alex player-uuid=853c80ef-3c37-49fd-aa49-938b674adae6 minutes=60 until=2026-11-01T00:10:04Z reason="lost his mods folder"
  ```

  Values with spaces, `"` or `=` are quoted; player-written text is cut to 100 characters.
- **History** (`logging.history`): the same entries in the storage, shown with `/mods history`.
- **CoreProtect:** oModControl changes no blocks and moves no items, so nothing goes to CoreProtect.
- **Retention:** `logging.keep-days` deletes older log files and history entries, at startup and once
  a day; `0` keeps them forever.

**Personal data, for your privacy documents:** the plugin stores per player their name and UUID, the
mods and packs they were last seen with (deleted after 90 days without being seen again), their last
check with its result, and exemptions. Staff actions are kept in the log files and the history as
long as `logging.keep-days` says.

## Messages & languages

All texts are in `plugins/oModControl/lang/en.yml` and `de.yml`. Players see the language of their
client (German clients get `de.yml`, everyone else `en.yml`). Edit the files and run `/mods reload`.
Keys added by an update are filled in automatically; your edits stay. A value that can't be read
falls back to the bundled text and is reported in `/mods status`.

Tags you can use everywhere: `<prefix>` and the palette tags `<primary>`, `<separator>`, `<hl>`,
`<success>`, `<error>`, `<warn>`, `<muted>`. Each message may also have its own values (like
`<player>`); they are listed in the comments of the bundled files' messages that use them.

## Status & troubleshooting

`/mods status` shows:

| Line | Meaning | If it isn't OK |
|---|---|---|
| Version | Plugin and server version | Warning on server versions oModControl wasn't tested with |
| Storage | Active type, schema version, response time | Locked: fix the reason shown (e.g. MySQL login) and run `/mods reload`. Slow: check the database connection |
| Language files | Loaded languages | Lists keys that were added, removed or invalid in your edited files |
| Config | Problems in config.yml | Shows the setting, your value and the default used |
| Dependencies | SQLite driver, MySQL driver, HikariCP | Missing drivers for the active storage type fail the check |
| Mod check | Number of rules and known files | Fails while the storage is locked (nobody is checked). Warns when Modrinth failed in the last 10 minutes, when downloads for required mods couldn't be found, and while report-only mode is on |
| Logging | Which logs are written and how long they are kept | Warns when both log files and history are off |

The same checks run on startup and after `/mods reload` (one summary line in the console).

## Upgrading

No releases with breaking changes yet.

## For developers

**Build and test:** `./gradlew build` runs every test. The MySQL/MariaDB storage tests run when
`OMODCONTROL_TEST_MARIADB` and `OMODCONTROL_TEST_MYSQL` are set to `host:port` of a server with user
`root`, password `test` and a database `omodcontrol_test` (CI provides both); without them they are
skipped. `./gradlew runServer` starts a Paper 26.3 test server with the plugin, `./gradlew runFolia`
the same on Folia 26.3. CI also boots a **real Paper server** and a **real Folia server** with the plugin and runs `/mods` commands from the console (help, version, status (no failed check), reload, a storage migration, the rules, queue and history lists; `.github/scripts/smoke.sh`). A failed check or a stack trace through the plugin fails the run; the Folia run is skipped with a warning while no Folia build for 26.3 is published. Both server logs go to the `ci-results` branch too.

**Shared classes:** `Palette`, `Msg`, `Lang`, `Format`, `Sounds`, `Threads`, `OpenDialogs`, the storage
infrastructure (with `SqlDialect`) and the `.health` framework (with `Diagnostics`) are shared with the other
o-plugins and must stay identical; oStats has the reference copies. `Sounds` also has `HOVER` (`ui.button.click`, 0.12, 1.9: a very quiet tick when a radial menu's selection moves; never for anything else), taken over unchanged from oRadial/oGraves.

**Storage layout:** every kind of data is a `RecordType` (`storage/RecordType.java`) with its fields
and key. Each backend stores each type the same way:

- SQLite/MySQL: one table `<prefix><type>` with one column per field, the key fields as primary key,
  plus `<prefix>meta` with `schema_version`. Ids are compared case-sensitively in MySQL
  (`utf8mb4_bin`), because Modrinth ids differ only by case.
- YAML: `data/<type>.yml` with a list of entries (one key per field) and `data/meta.yml` with
  `format-version`. Entries that can't be read are kept as they are.

| Type | Table / file | Key | Fields |
|---|---|---|---|
| State values | `state` | `name` | `value` (e.g. `rules.version`) |
| Rules | `rules` | `subject` (`project:`, `file:` or `mod:` + id) | `name`, `decision`, `min_version`, `min_published`, `grace_until`, `by_id`, `by_name`, `changed` |
| Known files | `files` | `sha512` | `on_modrinth`, `project`, `version`, `version_number`, `version_type`, `published`, `mod_id`, `mod_version`, `file_name`, `checked` |
| Projects | `projects` | `id` | `slug`, `title`, `type`, `checked` |
| Sightings | `sightings` | `subject`, `player` | `player_name`, `kind`, `mod_id`, `version`, `file_name`, `first_seen`, `last_seen` |
| Reports | `reports` | `player` | `name`, `checked_at`, `result`, `rule_version`, `companion`, `entries`, `actions` |
| History | `history` | `id` | `at`, `action`, `actor_name`, `actor_id`, `target_name`, `target_id`, `details` |
| Exemptions | `exemptions` | `player` | `name`, `until_at`, `by_id`, `by_name`, `reason`, `created` |
| Players | `players` | `id` | `name`, `last_check` |

Services use `StorageManager.table(type)`; every call is asynchronous and runs in order on the
backend's storage thread. A new type is migrated by `storage migrate` as soon as it is listed in
`RecordType.ALL`.

**Client protocol** (`protocol/Protocol.java`, channel `omodcontrol:check`, protocol version 1).
Every message starts with its type (byte) and the protocol version (short); texts are UTF-8 with an
unsigned-short length and a limit per field; numbers are big-endian.

| Type | Direction | Content |
|---|---|---|
| 1 HELLO | client → server | companion version, loader, loader version, game version |
| 2 CHALLENGE | server → client | 16-byte one-time code, rule version (long) |
| 3 REPORT | client → server | code, part, parts (bytes), count (short), then per entry: kind (byte: 0 mod, 1 resource pack, 2 shader pack), id, version, file name, has-hash (bool) + 64-byte SHA-512, parent mod id |
| 4 VERDICT | server → client | result (byte: 0 OK, 1 FIX, 2 BLOCKED), rule version, deadline (epoch ms), pack URL, count (short), then per action: type (byte: 0 install, 1 update, 2 disable, 3 recommend), required (bool), name, project, version, URL, SHA-512 (hex text), file name |

Client messages stay below 32,767 bytes (at most 150 entries per part, 20 parts). The server drops
anything with another protocol version, an unknown type, a value over its limit or bytes left over.

**Threads (Paper and Folia):** oModControl's own state belongs to the global region thread (Paper:
the main thread). Commands are handed to it; storage futures continue on it with
`threads.global()`. Players are only touched on their own thread through `Threads`. Logins are
checked on Paper's async configuration thread (which may wait): the rules are an immutable snapshot
(`RuleSet`) and the file cache a concurrent map, so they are read from there without hopping
threads. Plugin messages arrive on network threads; each connection's conversation (`Session`) is
synchronized. Modrinth requests run on Java's HTTP threads. A reload that opens another storage
connects in the background while the old one keeps working (the same storage type, e.g. other MySQL
settings, is closed first and locked until the new connection is open), then the new one takes over
on the global thread; the rules and the pack are then read on the storage thread while writes wait and
taken over on the global thread (the rules read before stay in use until then). No game thread waits
for the database (only startup does, before anything ticks); `/mods reload` answers once the new
storage is connected.
