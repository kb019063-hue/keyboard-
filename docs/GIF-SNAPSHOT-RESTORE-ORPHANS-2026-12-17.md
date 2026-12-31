# A restore reclaims what it drops (round 85, 2026-12-17)

## The defect round 84 documented and this round fixes

`GifPackReplacementBackup.restore()` ends in `database.restoreDatabaseSnapshot(databaseSnapshot)`,
which replaces the **whole GIF database** with the snapshot's copy — that is what makes a restore a
rollback. A pack imported *after* the snapshot was taken has no rows in that copy, so restoring it:

- removes the pack from the library (`installed_packs`, `gifs`, `gif_pack_membership` all come from
  the snapshot),
- leaves the pack's thumbnails and animations in the shared media directory (`filesDir/gifs/...`),
- and removes the row that the Settings list would have shown, so the user cannot even remove the pack
  to reclaim them.

Nothing acts on files without rows. `removePack` walks rows, `GifVacuumPolicy` is database-only,
`GifAssetManager.clearAll()` runs only on "remove all GIF data", and the snapshot sweep touches only
`cacheDir`. Those files are the round-81 class ("media no claim covers") reached through the recovery
path — except that here the `gifs_fts` index no longer has the text either, so nothing can find them.

## The fix: record what the library holds, then reclaim what the restore dropped

In `GifPackManager.restoreSnapshot`, inside the `importLock` the restore already takes:

1. **Before** `backup.restore()`: read `installed_packs` and each pack's ids
   (`database.packGifIds`) — after the restore those rows no longer exist, so this is the only moment
   they can be read. A failure leaves an empty map, which simply skips the reclaim.
2. **After** the restore (and after round 84's renderability prune): diff the pack ids against the
   restored library (`GifSnapshotOrphans.vanishedPacks`), collect the ids those packs held, and ask
   the restored database which of them still have a `gifs` row (`GifDatabase.existingGifIds`,
   chunked in `FULL_CLAIM_CHUNK` statements). Only ids **no surviving row names** lose their files
   (`GifSnapshotOrphans.orphanedMediaIds`), deleted through the ordinary
   `GifAssetManager.removeThumbnails`.
3. A `Log.w` names how many packs were dropped and how many files were reclaimed.

The rule is deliberately cautious: two packs usually share ids, and every pack the snapshot does know
about keeps its rows, so a shared id is never touched. The helper never throws — a failed reclaim
leaves the files where they were (the state before this round) and must not fail a restore that
succeeded.

The failed-import rollback path in `importPackLocked` restores through the same backup object, but it
holds `importLock` from before the snapshot was taken, so no other pack can have been installed in
between: its vanished set is empty by construction, and it does not run the reclaim.

## Not done, and why

The deeper fix would be a **per-pack** restore (insert only the snapshot's rows for the pack it names,
leaving every other pack's rows and media untouched) instead of replacing the whole database. That is
the right semantics for "restore an interrupted replacement of pack X", but it is a new SQL path in a
class with no runnable database test in this tree (the GIF database needs a real Android `Context`;
the suite covers it with source-level drift guards, not SQL execution). Rewriting the recovery path
without a way to execute it would be the riskier change, so this round makes the whole-database
rollback *consistent* — no unreferenced media, and a log that says what it dropped — and leaves the
per-pack restore as the next step if it is wanted.

## Tests

`GifSnapshotOrphansTest` (pure, registered in `pureTestClasses`):

- `vanishedPacks`: packs present before and absent after; nothing dropped; empty both ways;
- `orphanedMediaIds`: duplicates fold, an id a surviving row names still keeps its media, an id the
  restore lost loses them;
- wiring: the memberships are recorded **before** `backup.restore()` and the reclaim runs **after**
  it; the helper uses `GifSnapshotOrphans.vanishedPacks`, `database.existingGifIds`,
  `orphanedMediaIds` and `assetManager.removeThumbnails(orphaned)`, logs both failure paths, and
  contains no `throw`;
- `existingGifIds` answers `emptySet()` for no ids, asks `gifs`, and chunks its `IN (…)` statements.
