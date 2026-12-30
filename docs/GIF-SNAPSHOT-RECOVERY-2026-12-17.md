# A kept snapshot can now be put back (2026-12-17, round 79)

## The gap this closes

Round 78 made the replacement snapshot honest: named by one helper, described by a `snapshot.txt`
manifest, and reclaimed by the next import and by "Remove all GIF data". It also spelled out what it
was **not** fixing — and the code said so at the point of failure:

> `GIF replacement rollback was incomplete …; snapshot kept at …`

but nothing could ever restore it, because `GifPackReplacementBackup.restore()` is reachable only
through the local variable inside the import that created the snapshot. So a snapshot left by a
killed process — or kept because its own restore failed — could be **found and deleted, never put
back**. "Kept as the only remaining copy of the old pack" was a promise with no code behind it.

Everything a restore needs is on disk: `database.db` (the rows), `media/thumbs/<id>.webp` and
`media/full/<id>.webp` (the files), and the manifest (which pack it is).

## What ships

**Read side — `GifRecoverablePack` + `listGifReplacementSnapshots(cacheDir)`**

Newest first; only directories with the snapshot prefix **and** a `database.db` (a snapshot whose
database did not survive cannot restore rows, so it is not offered — the sweep still reclaims it).
A directory without a manifest is still offered, with `packId`/`packName` `null` and the directory
name as its label: it predates round 78, and hiding it would recreate the dead end. Each entry
carries its `sizeBytes` (the walk happens once, where the listing is built).

**Write side — `GifPackManager.restoreSnapshot(directoryName)`**

1. `gifReplacementSnapshotDirectory(cacheDir, name)` validates the handle. It comes from UI state, so
   it is untrusted: a bare name, no `/`, `\` or `..`, with the snapshot prefix, an existing
   directory, and a `database.db`. Anything else → `Missing`.
2. `GifPackReplacementBackup.fromLeftover(context, database, directory)` rebuilds the backup from the
   snapshot: `gifSnapshotRestoreCopies` maps every `media/<kind>/<id>.webp` back to
   `Gif.getPartitionedPath(kind, id)` — the same path `importFullGifs`/`importThumbnails` write and
   the grid reads — and the entries go through the **same** `restore()` the failed-import path uses
   (media first, then the database, both attempted, failures suppressed and reported).
3. Only after that returns: `delete()` the snapshot and `publishPackChange(...)`, so a live grid
   shows the restored pack without reopening the pane.
4. A failure keeps the snapshot (`GifSnapshotRestoreResult.Failed`), because a restore that failed
   halfway must stay retryable; the next import's sweep is what reclaims it if the user gives up.

A reconstructed restore never deletes a live file the snapshot does not hold: a file the failed
import created and this copy never saw is left alone — there is no evidence it was ours.

**Settings**

`GifPanelSection` lists them above the installed packs (a half-replaced pack is the more urgent
thing on the screen): a bold "Interrupted import" heading, then one row per snapshot reading
*"Replacing “X” was interrupted. The previous pack is still saved and can be put back."* with a
**Restore** button, disabled while an import is running. `refreshInstalledGifPacks()` reads the list
in the same IO hop that reads the packs and the storage figure; `performGifSnapshotRestore()`
restores, re-reads the list (and the storage number, which counts the restored files again) and
toasts the outcome.

Five strings, all 21 shipped locales, identical `%1$s` placeholders — no English fallback, which is
the defect `docs/` records for the clipboard menu.

## Guard test

`GifSnapshotRecoveryTest` (pure JVM, temp directories, registered in `pureTestClasses`):

* listing: newest first by manifest time, only restorable snapshots, `gif_pack_import_*` / unrelated
  dirs / same-named files ignored, missing cache dir → empty;
* a manifest-less snapshot is listed with `null` id and labelled by its directory; the size it
  reports is the walk over its own files; `label` falls back name → id → directory;
* the handle: accepted for a real snapshot, refused for `../…`, `media/../…`, `/data/…`, a directory
  without `database.db`, a non-snapshot directory, an empty name and a missing one;
* the mapping: thumbs and animations map to their partitioned destinations, junk names
  (`cover.webp`, `notes.txt`) are skipped, a snapshot with no media restores nothing;
* wiring: restore uses the validating lookup and `fromLeftover`, deletes only after `restore()`,
  publishes the change, keeps the snapshot on failure; a leftover without a database is refused;
  Settings reads the list on the IO hop, restores through the manager, and gates the row on
  `!gifImportInProgress`.

All assertions were replayed against real directories and the real sources before pushing.

## Files

* `src/main/kotlin/tribixbite/cleverkeys/gif/GifReplacementSnapshots.kt` — `GifRecoverablePack`,
  `GifSnapshotManifest`, `GifSnapshotRestoreResult`, listing, handle validation, restore mapping.
* `src/main/kotlin/tribixbite/cleverkeys/gif/GifPackReplacementBackup.kt` — `fromLeftover`.
* `src/main/kotlin/tribixbite/cleverkeys/gif/GifPackManager.kt` — `recoverableSnapshots`,
  `restoreSnapshot`.
* `src/main/kotlin/tribixbite/cleverkeys/activities/SettingsActivity.kt` — `recoverableGifSnapshots`.
* `src/main/kotlin/tribixbite/cleverkeys/ui/settings/io/SettingsGifHandlers.kt` — listing on the IO
  hop, `performGifSnapshotRestore`.
* `src/main/kotlin/tribixbite/cleverkeys/ui/settings/sections/GifPanelSection.kt` — the section.
* `res/values*/strings.xml` — five strings × 22 files.
* `src/test/kotlin/tribixbite/cleverkeys/gif/GifSnapshotRecoveryTest.kt` — new.
* `VerboseLogRatchetTest` — 243 → 244 for the one line per user-initiated restore.
