# "Remove all GIF data" must leave a state the app can act on (round 83, 2026-12-17)

## What it used to do

```kotlin
assetManager.clearAll()      // thumbnails, animations, gif_packs, replacement snapshots
database.removeAllData()     // close() + delete the database file
GifDatabase.release(); GifAssetManager.release()
Config.set_gif_enabled(false)
publishPackChange("removeAll")
```

Each step's failure was unread, and the order was the wrong way round.

- `File.deleteRecursively()` reports failure as a **boolean nobody looked at**, so "All GIF data
  removed" could be printed over a `gifs/` directory that was still there.
- If the database survived the second step, every row was left pointing at media that no longer
  existed: blank tiles that still tapped through to "GIF media unavailable" (the symptom rounds 81–82
  exist to prevent), **plus** `isPackInstalled()` still true — so re-importing the pack was refused as
  `AlreadyInstalled`, and the one button that repairs it had just hidden itself by disabling the panel.
- The tail (`release`, `set_gif_enabled(false)`, publish) sat after both destructive steps with no
  `try`/`finally`, so a throw skipped it: rows gone, panel still enabled, grid never told, singletons
  still holding a closed helper.
- And `removeAll` did not take `importLock`, although `clearAll()` deletes **every** replacement
  snapshot in the cache and two comments in the file assert the opposite invariant — the sweep is only
  safe while no import is in flight ("*[importLock] guarantees no snapshot is live at this point*").
  A "remove all" concurrent with a replacing import deleted the live snapshot, so that import's
  rollback had nothing left to restore — the exact data loss the snapshot exists to prevent.

## What it does now

1. **The database goes first, and its deletion is verified.** `GifDatabase.removeAllData()` now returns
   `Boolean`, answered by the file system (`return !dbFile.exists()`) rather than by the call's own
   success; `close()` is attempted in its own `try`/`catch` so a close failure cannot leave the file
   behind undetected. `removeAll` only deletes media when that came back true, and otherwise throws
   `IOException` — nothing has been deleted, the old consistent state is intact, and the caller shows
   the failure toast while the pack list stays true.
   The two half-states are not equally bad, which is why the order matters: *rows gone, media left*
   is invisible and a later import/removal reclaims it (round 81's rule); *media gone, rows left* is
   the trap above.
2. **It cannot run beside an import or a restore.** The whole sequence holds `importLock`, the same
   mutex `importPackFromUri` holds while its replacement snapshot is the only copy of the pack being
   replaced. `restoreSnapshot` (round 79) takes it too now — it writes rows *and* media back, so
   running it beside an import, or beside a removal that sweeps the cache, is the same race.
3. **The tail always runs once the rows are gone.** `release`, `set_gif_enabled(false)` and
   `publishPackChange` sit in a `finally` around the media step, so a media failure leaves the app
   agreeing with reality: panel off, grid told, no live references to a store that no longer exists.
4. **Leftovers are counted, not assumed away.** `GifAssetManager.clearAll()` returns the number of
   regular files still under `gifs/` and `gif_packs/` after the attempt
   (`countGifMediaFiles`, a plain walk); `removeAll` logs `Log.w` when it is not zero. It cannot fix a
   failed unlink, but it no longer claims a clean sweep it did not achieve.

## Looked at, not changed

- Replacement snapshots in `cacheDir` are already swept here (round 78) — the gap was the race, not the
  sweep.
- Import extraction temp directories are removed by the import's own `finally`, and `removeAll` cannot
  observe them under the lock.
- `installed_packs`, `gif_usage` and the FTS shadow tables live in the same database file, so the
  verified deletion covers them.
- `GifPackManager`'s `database`/`assetManager` are `by lazy` and keep the released instances; their
  helpers reopen on demand (`getWritableDatabase()` after `close()`), so a later call builds the empty
  store rather than failing — left as is, since re-resolving them would need the lazy to become a
  function.

## Tests

`GifRemoveAllRecoveryTest` (pure, registered in `pureTestClasses`):

- `database.removeAllData()` precedes `assetManager.clearAll()`; `rowsGone` gates it, and the abort
  path throws `IOException` before any media is touched; the import of `java.io.IOException` is pinned;
- `removeAll` **and** `restoreSnapshot` take `importLock`, and the import still takes
  `importLock.withLock { importPackLocked(...) }`;
- the `finally` tail contains `GifDatabase.release()`, `GifAssetManager.release()`,
  `set_gif_enabled(false)` and `publishPackChange("removeAll")`, and starts after the media step;
- `removeAllData` returns `!dbFile.exists()` and catches its own `close()`;
- `clearAll` returns the leftover count from `countGifMediaFiles`, which answers `0` for a missing root
  and counts files only.

`GifAssetManagerPartialImportTest` (real IO, temp tree): `countGifMediaFiles` counts the files in a
populated `thumbs/`+`full/` tree, drops to one when a subtree is deleted, and is `0` for an absent root
— the measurement the removal now reports.

`VerboseLogRatchetTest` unaffected: the new lines are `Log.w`/`Log.e` (not counted), and the existing
`Log.i` summary gained a field.
