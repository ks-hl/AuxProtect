# Importing and exporting the database

AuxProtect can copy its whole database between MySQL and SQLite:

```
/ap export <file> [-confirm]     MySQL -> SQLite file
/ap import <file> [-confirm]     SQLite file -> MySQL
```

Use it to move an existing server from SQLite to MySQL, to move back, or to copy a database to
another server.

## Requirements

* MySQL must be enabled and connected (`MySQL.use: true`) for **both** commands, because the live
  database they copy to or from is the MySQL one.
* Both commands are console-only and need the `auxprotect.sql` permission, so they are started from
  the server console (Spigot and Velocity).
* The file lives in `plugins/AuxProtect/database/`. The name may only contain letters, numbers,
  `.`, `-` and `_`, and must start with a letter or number; `.db` is appended when the name has no
  dot. Path separators are rejected.
* The file's schema version must be exactly the version the running plugin uses. Files written by
  an older AuxProtect first have to be migrated: start AuxProtect on that file once in SQLite mode,
  let it migrate, then export it again.

## Switching from MySQL to SQLite

1. On the MySQL server, run `/ap export mydb` from the console. The file ends up at
   `plugins/AuxProtect/database/mydb.db`. Logging is paused while it runs.
2. Stop the server and set `MySQL.use: false` in `plugins/AuxProtect/config.yml`.
3. AuxProtect's live SQLite file is `plugins/AuxProtect/database/auxprotect.db` (Spigot
   `AuxProtectSpigot.java`, Velocity `AuxProtectVelocity.java`). While the server is stopped, copy
   the export over that name (replacing any existing `auxprotect.db`).
4. Start the server. It opens the copied database; nothing else is needed.

## Switching from SQLite to MySQL

1. While the server still runs in SQLite mode, run `/ap export mydb` from the console.
2. Set `MySQL.use: true` with your connection details, then restart the server.
3. From the console run `/ap import mydb -confirm` (or `/ap import mydb.db -confirm`). Without
   `-confirm` the import refuses whenever any AuxProtect table still holds a row, and tells you the
   command to rerun.

## What `-confirm` does

* `export` refuses to overwrite an existing file unless `-confirm` is given; without it the
  existing file is left untouched.
* `import` refuses to replace a MySQL database that holds data unless `-confirm` is given, and tells
  you the exact command to rerun. Importing an empty installation (tables created, no logged rows)
  needs no confirmation.
* An export is written to a temporary file and moved into place only after the copy succeeded, so an
  existing export file is never left half-written.

## What happens while a transfer runs

* Logging is paused: new entries queue in memory and are written after an export. After an import
  the queue is discarded, because the cached uids and the tables it referred to were replaced.
* Only one transfer may run at a time; a second command reports that another one is running.
* The whole copy runs on a background thread, so the server keeps running.

## What is copied

* The table list is discovered at run time from the source database: every table whose name starts
  with the configured AuxProtect prefix is copied, except the migration lock table and temporary
  migration tables. A table added by a future AuxProtect version is therefore covered automatically.
* The destination schema is created from AuxProtect's own DDL, so it matches a fresh installation of
  the same version (including indexes).
* Tables that the destination platform does not have (for example Spigot-only tables when importing
  into Velocity) are skipped and listed in the summary instead of failing the transfer.

## If something goes wrong

* An import replaces every AuxProtect table of the MySQL database. If it fails half way, the MySQL
  data is incomplete; rerun the same command with `-confirm`.
* Take an offline backup (`mysqldump`) before the first import. Exports are also worth keeping:
  they are plain SQLite files and can be opened with any SQLite tool.
* The transfer is covered by automated tests between two SQLite databases only. It has not been
  tested against a real MySQL server in CI, so try it on a copy of the database first.
