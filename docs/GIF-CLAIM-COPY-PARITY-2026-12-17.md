# Claims and copies must name the same GIF ids (round 81, 2026-12-17)

## What the round was asked to prove

Round 81's brief was "a claim must not survive a failed copy": `importFullGifs` counts per-file
failures, and the suspicion was that a pack keeps `has_full_gif = 1` for ids whose animation copy
threw.

**It does not, and the reason is worth recording.** `GifPackManager` decides the fate of the whole
import from both copy results together:

```kotlin
val rollback = GifPackImportRollback.reasonFor(
    importedRows = imported,
    thumbnailsImported = thumbCount,
    thumbnailsFailed = thumbResult.failed,
    fullGifsFailed = fullResult.failed,
)
```

`reasonFor` returns `PARTIAL_FULL_GIFS` for **any** full-animation failure, and that branch calls
`database.removePack(manifest.packId)` before returning `Error` — so the rows, and with them every
claim, are deleted in the same call that noticed the failure. `copyWhole` is atomic
(`AtomicFileWrite`), so a failed copy also leaves the previous file intact rather than a truncated
one. There is no completed-import path on which a claim outlives a counted failed copy: the claim is
written in Step 7, the copy happens in Step 9, and a failure in Step 9 removes the rows.

## The real divergence, in the other direction

The claim is written from **intent** (the names in the extracted `full/` directory), and the copy is
driven by the **same names** — but neither is restricted to the GIF ids the pack actually has rows
for. `importPack` claims with

```sql
UPDATE gif_pack_membership SET has_full_gif = 1 WHERE pack_id = ? AND gif_id IN (...)
```

so a claim can only exist for a membership row. The copier has no such restriction: it places every
`NNN.webp` it finds. A pack whose `full/` carries an animation for a GIF its own `gifs` table does not
list — a rebuilt or hand-built pack that kept the source media, the same artefact
`GifPackCompleteness` exists to contemplate — therefore writes a file that **no claim covers**:

- `removePack` deletes what its rows claim and orphan; an unclaimed file is not in either set, so
  every removal leaves it;
- nothing else scans the media directory (`GifVacuumPolicy` is database-only; `clearAll` runs only on
  "remove all GIF data"), so the file is on disk forever, counted by the storage number and
  explained by no installed pack;
- if another installed pack happens to list that id, its tile silently gains an animation that pack
  never shipped — and keeps it after the pack that did ship it is removed.

That is the mirror image of the round-76 leak (a file that outlives its claim): here a file outlives
**every** claim. Both are the same defect — claim and copy decided by different sets.

## The fix

One set decides both sides: **shipped ∩ membership**.

- `GifPackAnimationClaims.copyableId(fileName, memberIds)` — the round-76 name predicate, narrowed to
  ids the pack has a row for; `copyableIds` is the set form used by the copier.
- `GifAssetManager.importFullGifs(sourceFullDir, memberIds)` — the membership set is a required
  parameter (no overload can copy without deciding), and files it refuses are counted in the existing
  `Log.i` line as "N not claimed by this pack".
- `GifPackManager` reads `database.packGifIds(packId)` right after the rows are written and passes
  exactly that set to the copier — the same rows `importPack` claimed from.

A pack whose `full/` matches its table (the normal case) copies and claims exactly what it did before.

## What this round looked at and did not need to change

- `copyWhole` / `AtomicFileWrite`: a failed copy leaves no partial file and keeps the installed one
  (`GifAssetManagerPartialImportTest`).
- The rollback of a *replacement*: media and rows are snapshotted together
  (`GifPackReplacementBackup.create`) and restored together, so restored claims match restored media.
- `GifPackImportRollback.reasonFor`'s `importedRows <= 0` early exit: with no rows there are no claims.
- Round 80's heal covers the remaining direction (a claim whose file is missing or older than the
  claiming pack).

## Tests

- `GifPackAnimationClaimsTest` — purely: `copyableId` accepts only ids in the membership set, still
  drops non-GIF names, and `copyableIds` is the intersection; wiring: the manager reads the pack's ids
  *after* `database.importPack(` and passes that exact set, the copier takes it as a parameter, and the
  refusal count reaches the log. The round-76 assertion that named `idOf(srcFile.name)` is updated to
  the narrowed predicate, with the reason in the comment.
- `GifAssetManagerPartialImportTest` — real IO in a temp tree: `full/000001.webp` (a member) and
  `full/000002.webp` (not a member) → only 1 lands in the media directory, `imported == 1`,
  `failed == 0`; widening the set to both ids copies both. This is the evidence, not a source grep.
- `VerboseLogRatchetTest` unaffected: the copier's existing `Log.i` gained a field, no new call.
