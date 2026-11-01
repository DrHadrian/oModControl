# oModControl

Client mod control for our vanilla-like SMP: checks which client mods players use when they join,
with required, allowed and blocked mods managed in-game, and helps players fix their setup instead
of just kicking them.

> **Status: in development.** This version contains the plugin's foundation (commands, storage,
> messages, diagnostics). The mod check itself, the staff tools and the companion client mod follow
> in the next releases; see [CHANGELOG.md](CHANGELOG.md).

## Contents

1. [Overview](#overview)
2. [Installation](#installation)
3. [How it works](#how-it-works)
4. [Commands](#commands)
5. [Permissions](#permissions)
6. [Configuration](#configuration)
7. [Storage](#storage)
8. [Messages & languages](#messages--languages)
9. [Status & troubleshooting](#status--troubleshooting)
10. [Upgrading](#upgrading)
11. [For developers](#for-developers)

## Overview

Planned features (being built in stages):

- A check during login, before the player enters the world, using a small Fabric companion mod.
- Rules per Modrinth project (required, recommended, allowed, blocked), so mod updates need no staff work.
- An approval queue for mods nobody has decided on yet, a report-only mode for the rollout, and player inspection.
- Modpack import and export (`.mrpack`), update commands, and publishing to a Modrinth project.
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

The mod check is not part of this version yet. This section will describe what players and staff
see when it is.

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
| `omodcontrol.command.*` | All player commands | false |
| `omodcontrol.admin.*` | All admin actions | false |
| `omodcontrol.*` | Everything | false |

Recommended setup: give players `omodcontrol.command.*`, admins `omodcontrol.*`.

## Configuration

`plugins/oModControl/config.yml`:

| Option | Type | Default | Description |
|---|---|---|---|
| `config-version` | number | `1` | Layout version of the file. Don't change it. |
| `prefix-name` | text | `Mods` | Name in the chat prefix (`Mods » ...`), 1-32 characters |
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

The same checks run on startup and after `/mods reload` (one summary line in the console).

## Upgrading

No releases with breaking changes yet.

## For developers

**Build and test:** `./gradlew build` runs every test. The MySQL/MariaDB storage tests run when
`OMODCONTROL_TEST_MARIADB` and `OMODCONTROL_TEST_MYSQL` are set to `host:port` of a server with user
`root`, password `test` and a database `omodcontrol_test` (CI provides both); without them they are
skipped. `./gradlew runServer` starts a Paper 26.3 test server with the plugin.

**Storage layout:** every kind of data is a `RecordType` (`storage/RecordType.java`) with its fields
and key. Each backend stores each type the same way:

- SQLite/MySQL: one table `<prefix><type>` with one column per field, the key fields as primary key,
  plus `<prefix>meta` with `schema_version`. Ids are compared case-sensitively in MySQL
  (`utf8mb4_bin`), because Modrinth ids differ only by case.
- YAML: `data/<type>.yml` with a list of entries (one key per field) and `data/meta.yml` with
  `format-version`. Entries that can't be read are kept as they are.

| Type | Table / file | Key | Fields |
|---|---|---|---|
| State values | `state` | `name` | `value` |

Services use `StorageManager.table(type)`; every call is asynchronous and runs in order on the
backend's storage thread. A new type is migrated by `storage migrate` as soon as it is listed in
`RecordType.ALL`.

**Threads (Paper and Folia):** oModControl's own state belongs to the global region thread (Paper:
the main thread). Commands are handed to it; storage futures continue on it with
`threads.global()`. Players are only touched on their own thread through `Threads`.
