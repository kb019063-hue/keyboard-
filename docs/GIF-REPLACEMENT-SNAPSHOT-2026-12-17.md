# A replacement snapshot outlived everything it was for (2026-12-17, round 78)

## What the code does today

`GifPackManager.importPackFromUri`, replacing an installed pack:

1. `GifPackReplacementBackup.create(...)` copies the pack's **database** and **every media file the
   replacement can overwrite or delete** into `cacheDir/gif_pack_replace_<millis>_<nano>/`
   (`packGifIds(packId)` + whatever ids the incoming `thumbs/` and `full/` dirs carry);
2. the old pack is removed — rows, thumbnails, animations;
3. the new pack is imported;
4. `finally`: commit → `backup.delete()`; failure → `backup.restore()` (media first, then the
   database snapshot), and on success delete, on failure **keep it** — "it may be the only remaining
   copy of the old pack".

Steps 1–4 are sound: the media set is exactly what can be overwritten or deleted, and the restore
re-copies media before the rows so the two agree.

The problem is after step 4.

## The defect

**A snapshot that survives the import is dead weight that nothing could ever find, use, or remove.**

* **Unidentifiable.** The directory name was two timestamps. Given
  `cacheDir/gif_pack_replace_1766000000000_8123/` — a full pack's database, thousands of thumbnails
  and the animations — neither a human nor any version of the app could say which pack it belonged to.
* **Unrestorable.** The keep-on-failure path logs "snapshot retained at …" and nothing reads it:
  `GifPackReplacementBackup.restore()`, `delete()` and `snapshotPath` are reachable only through the
  local variable inside the import call that created it. So the retained copy cannot be restored —
  the exact thing the code says it is keeping it for.
* **Unreclaimable — including by the user.** No code enumerates that prefix;
  `GifAssetManager.clearAll()` ("Remove all GIF data") deletes `filesDir/gifs` and
  `filesDir/gif_packs` and **left every snapshot behind**; and `getTotalStorageUsed()` walks
  `gifs/`, so the settings screen that exists to show GIF storage never counted it. A whole pack can
  sit in the cache, invisible, after the user removed all GIF data.
* **Not even reliably there.** It lives in `cacheDir`, which the OS deletes under pressure without
  asking — so the "only remaining copy" could vanish precisely when it was needed.

Any process death between `create()` and `delete()`/`restore()` produces the same leftover, which is
how most of them are made.

## The fix

* **Named and described.** `GifReplacementSnapshots.kt` owns the prefix
  (`gif_pack_replace_`), the name (`gifReplacementSnapshotName`) and a one-line-per-field
  `snapshot.txt` manifest (pack id, pack name, timestamp; newlines and `=` stripped, so an arbitrary
  pack name cannot break the format). `GifPackReplacementBackup.create` now takes the pack name and
  writes it, so a leftover can be attributed and named in a log line —
  `readGifReplacementSnapshotPackId` is what the retained-snapshot log uses.
* **Reclaimed.** `deleteStaleGifReplacementSnapshots(cacheDir, keep = …)` deletes only directories
  with the prefix (never the import's `gif_pack_import_*` extraction dir, never unrelated cache
  entries, never a regular file with a matching name), returns the pack id — or directory name when
  there is no manifest — and is called from:
  * the **start of every import**, before any extraction or snapshot. This is safe because imports
    are now serialised in-process by a `Mutex` (`GifPackManager.importLock`), which also fixes a
    latent race: the settings screen single-flights its own path, but a share intent could start a
    second import mid-flight, interleaving two extractions, two snapshots and two sets of DB writes
    over the same pack. Two `return@withContext`-per-function bodies became
    `importPackFromUri` (lock) + `importPackLocked` (the original body, unchanged);
  * **`GifAssetManager.clearAll()`**, so "Remove all GIF data" leaves no copy of the pack behind.
* **Said plainly.** The retained-snapshot log now names the pack and states that the next import
  discards it. That is the honest trade: a snapshot that no code path can restore is not a backup,
  it is storage. (Restoring one would need the pack chosen by the user, not silent healing by a
  later import — a feature, not this round.)

## Guard test

`GifReplacementSnapshotsTest` (pure JVM, temp directories, registered in `pureTestClasses`):

* the name carries the shared prefix, the millisecond timestamp, and stays unique per
  nanosecond — and the import's own `gif_pack_import_*` name does **not** match it;
* the manifest round-trips a pack id, keeps one `=` per line even for a pack whose name contains
  newlines and `=`, and yields `null` for a missing dir, a missing manifest, or an empty `pack_id=`;
* the sweep deletes prefixed directories (labelled by pack id, or by name when there is no
  manifest), **keeps** the `keep` directory, and leaves `gif_pack_import_*`, unrelated cache
  directories and same-named regular files alone; a missing cache dir is empty, not an error;
* wiring: the backup uses the shared name and writes the manifest (and the literal prefix no longer
  appears in the backup file); `importPackFromUri` runs under the mutex and the sweep precedes both
  the extraction and the snapshot creation; `clearAll` sweeps before its final log.

All assertions were replayed against real directories and the real sources before pushing.

## Files

* `src/main/kotlin/tribixbite/cleverkeys/gif/GifReplacementSnapshots.kt` — new (prefix, name,
  manifest, sweep; pure `java.io`, the same shape as `deleteStaleOptimizedModelCache`).
* `src/main/kotlin/tribixbite/cleverkeys/gif/GifPackReplacementBackup.kt` — shared name, pack name in
  `create`, manifest written.
* `src/main/kotlin/tribixbite/cleverkeys/gif/GifPackManager.kt` — import mutex, `importPackLocked`,
  start-of-import sweep, honest retained-snapshot log.
* `src/main/kotlin/tribixbite/cleverkeys/gif/GifAssetManager.kt` — `clearAll` sweeps snapshots.
* `src/test/kotlin/tribixbite/cleverkeys/gif/GifReplacementSnapshotsTest.kt` — new.
