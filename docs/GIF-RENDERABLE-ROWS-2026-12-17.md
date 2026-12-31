# A pack's rows must promise only tiles that can render (round 82, 2026-12-17)

## The defect

An import writes two things from two different lists:

- **rows**, one `gifs` row and one `gif_pack_membership` row per entry in the pack's own `gifs` table
  (`GifDatabase.importPack`);
- **files**, one thumbnail per `NNN.webp` the archive's `thumbs/` directory carries
  (`GifAssetManager.importThumbnails`).

Nothing requires the two to agree, and the gates that exist before the copy can both be fooled:

- `GifPackCompleteness.missingThumbnails(declaredGifs, importableThumbnails)` compares the pack's
  **declared** `gif_count` — read with `optInt(…, 0)`, so a pack that omits it declares nothing and
  has no shortfall — against the thumbnails it carries;
- `countImportableThumbnails` counts **files**, so `1.webp` and `000001.webp` count twice for one id.

So a pack can install cleanly with rows whose thumbnail was never in the archive. The grid has no
filter for that: since the round-24 bind rework (`GifThumbnailBindDriftTest` records it) the bind path
no longer stats the file, it hands the path to Coil, a missing file fails the request, and the holder
stays on the blank bitmap it was explicitly cleared to. The tile is still tappable, and a tap falls
through `GifInsertPolicy` to a URL paste or "GIF media unavailable" — the same symptom audit E-11 and
#149 exist to prevent, reached by **absence** instead of by a failed copy, which is why neither gate
sees it.

## The fix: decide after the copy, not before it

After the copy the question is not a prediction. The import knows exactly which ids it wrote, and the
disk answers for the rest:

```kotlin
GifPackRenderability.unrenderable(
    packIds = database.packGifIds(packId),
    writtenIds = thumbResult.ids,
) { assetManager.hasThumbnailFile(it) }
```

- `ThumbnailImportResult` now carries `ids` — the ids whose thumbnail this import wrote (it already
  counted them; it just did not name them).
- A row survives when its id was written by this import **or** its thumbnail is already on disk from
  another pack sharing the id (that tile renders, so dropping the row would lose content).
- Only the shortfall costs a stat: the set difference settles the normal case with no IO.
- `GifAssetManager.hasThumbnailFile(id)` is the same predicate `hasThumbnail(gif)` uses: present
  **and** non-empty, because a copy killed between create and write leaves a zero-byte file that
  decodes to nothing.

`GifDatabase.dropUnrenderableGifs(packId, ids)` deletes this pack's memberships for those ids and,
exactly as `removePack` does, computes which ids no other pack lists and which animations no other
pack claims. Those gif rows, their category mappings and usage are deleted, the content-synced FTS4
index is rebuilt, and the returned [RemovePackResult]-shaped answer lets `GifPackManager` delete the
animation files that just lost their owner — round 81's rule (a file nothing claims must not be left
behind) applied to the rows this round removes. The import then reports `imported - gif rows dropped`
as its count, so the number the caller sees is what the grid can show.

The prune runs **after** the rollback gate and **before** `publishPackChange`: a pack that is about to
be rolled back must not have media deleted on its way out.

## What it does not do

- It does not refuse the import. A pack that ships 198 of 200 thumbnails is usable; dropping the two
  blank tiles is friendlier than rejecting the archive, and the same prune covers the interrupted
  case's leftovers the next time that pack is re-imported.
- It does not run when the importing process dies mid-copy: no code runs then, and the pack keeps its
  blank rows until it is re-imported. `removePack` still cleans its rows and media normally; round 80's
  heal handles its animation claims.
- It does not change `installed_packs.gif_count` (the pack's declared count, shown in Settings) —
  that number keeps its existing meaning.

## Tests

`GifPackRenderabilityTest` (pure, registered in `pureTestClasses`):

- the truth table: a row whose thumbnail was never written cannot render; a shared id another pack
  already filled stays; a complete import prunes nothing **and stats nothing**; an empty pack list is
  empty;
- wiring: the prune sits after `GifPackImportRollback.reasonFor(` and before
  `publishPackChange("importPack(`, it reads `database.packGifIds(...)` and `thumbResult.ids`, the
  imported files' media is reclaimed (`removeFullGifs(dropped.orphanedFullIds)`), and the reported
  count is `imported - pruned.orphanedThumbIds.size`;
- the copier reports `written.add(id)` and `ThumbnailImportResult(count, failed, written)`; the
  half-written case is judged by `file.exists() && file.length() > 0`;
- `dropUnrenderableGifs` computes orphans the removal's way (`WHERE pack_id != ?`, `AND has_full_gif =
  1`), deletes `gifs` rows only inside the `orphanedIds` block, and rebuilds `gifs_fts`.

`GifAssetManagerPartialImportTest` (real IO, temp tree):

- `hasThumbnailFile` is false for a missing file, false for a zero-byte one, true once bytes land;
- the partial-copy test now also pins the written ids (`ids = setOf(1L, 3L)` when id 2's destination is
  an unwritable directory).
