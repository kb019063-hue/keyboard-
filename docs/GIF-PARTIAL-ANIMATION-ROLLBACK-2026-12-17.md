# A pack whose animations were only half-copied installed as if it were complete

**Date:** 2026-12-17
**Area:** GIF pack import (`gif/GifAssetManager.kt`, `gif/GifPackManager.kt`, new
`gif/GifPackImportRollback.kt`)
**Class:** unchecked partial write — a rollback that inspected one of the two copies it guards

## What the code did

Importing a pack writes the rows to the database, then copies the files. Audit E-11 hardened the
first copy: `importThumbnails` counts per-file failures (`ThumbnailImportResult(imported, failed)`),
and the import rolls back when any thumbnail failed. Its own comment claims the general case:

```kotlin
// Audit E-11: a PARTIAL copy (disk full mid-pack) is the same defect at k% — the
// per-file failures used to be swallowed and only thumbCount == 0 rolled back, so
// a 10%-complete import returned Success with ~90% blank tiles. Any failed copy
// now rolls the import back too.
if (imported > 0 && (thumbCount == 0 || thumbResult.failed > 0)) { …roll back… }
```

It was not true. The full animations are copied in the **next** step, and `importFullGifs` returned
a bare success count — its per-file failures were logged and discarded:

```kotlin
// Step 9: Copy full animated GIFs if present
val fullCount = if (hasFullGifs) assetManager.importFullGifs(fullDir) else 0
```

So a pack whose animations were cut short (storage full mid-copy, an unreadable member) **installed
successfully**: every tile rendered — the thumbnails are fine — and every tap on one of them ran
`GifInsertPolicy` with `hasLocalMedia = false`, landing on a URL paste or the "GIF media
unavailable" message. The user had no way to tell a working pack from this one, and no way to fix it
short of removing and re-importing.

That is E-11 one step too late: the same defect, in the copy the rollback did not look at.

## Fix

1. `importFullGifs` now reports what happened, exactly like the thumbnail import:
   `FullGifImportResult(imported, failed, firstFailure)` — failures counted, and the first exception
   kept so the refusal can name the real cause.
2. The rollback decision is one pure policy, `GifPackImportRollback.reasonFor(importedRows,
   thumbnailsImported, thumbnailsFailed, fullGifsFailed)`, returning `NO_THUMBNAILS`,
   `PARTIAL_THUMBNAILS`, `PARTIAL_FULL_GIFS` or nothing:
   * thumbnails are decided first — a pack with none is the older, more fundamental defect and must
     keep saying so;
   * then thumbnail failures (E-11's case);
   * then animation failures (this case).
3. `GifPackManager` copies thumbnails **and** animations, asks the policy once, and rolls back on
   any reason — same cleanup as before (`database.removePack` + orphan file deletes), which already
   removes the half-copied animations because they belong to the same orphaned ids.
4. The refusal for a partial animation copy is `PackImportFailure.fromException(firstFailure)`, i.e.
   the **already-translated** IO reason ("Not enough storage", …). No new English-only user-facing
   string is introduced: the repo's own audit precedent treats untranslated copy as a defect, and
   the cause is better described by the classifier than guessed.

## Guard

`src/test/kotlin/tribixbite/cleverkeys/gif/GifPackImportRollbackTest.kt`:

| Test | Pins |
| --- | --- |
| `anImportThatWroteNoRowsHasNothingToUndo` | nothing imported → no rollback, whatever the copy counts say |
| `aPackWithNoThumbnailsIsRefused` | zero thumbnails → `NO_THUMBNAILS` |
| `aPartialThumbnailCopyIsRefused` | E-11's case |
| `aPartialFullAnimationCopyIsRefused` | **the defect**: animations failed → rollback |
| `thumbnailsDecideBeforeFullAnimations` | precedence, so the message stays about the real blocker |
| `aCompleteImportIsKept` | complete pack (with and without animations) → keep |
| `theFullImportReportsItsFailures` | `importFullGifs` returns `FullGifImportResult` with `failed` and `firstFailure`; the bare-`Int` signature cannot come back |
| `theManagerDecidesWithBothResults` | the manager passes both failure counts to the policy, and the old thumbnails-only condition is gone |

Registered in `pureTestClasses` (scan: 540 declared / 541 registered, 0 unregistered).

## Not covered here

* The thumbnail half of the same copy loop counts failures but does not keep the first exception, so
  its refusal keeps the fixed `ERROR_PARTIAL_THUMBNAILS` sentence. Aligning it is cosmetic.
* Nothing detects a *silently missing* animation after a successful import (e.g. a pack that
  declares `has_full_gif` but ships no `full/` members); that is a manifest-validation question, not
  a copy-integrity one.
