# A restore may bring back rows, but only the disk says which of them can render (round 84, 2026-12-17)

## The boundary

A replacement snapshot is a **cache directory**: `cacheDir/gif_pack_replace_<millis>_<nano>/`, holding
`database.db` and `media/{thumbs,full}/<id>.webp`. That makes it two things that age independently:

- `database.db` describes the whole pack as it was: every `gifs` row and every `gif_pack_membership`
  row, including `has_full_gif` claims;
- `media/` holds only the files that were on disk **at snapshot time**. `create()` skips a destination
  that is not a file — deliberately, so a restore can tell "this file was never ours" from "this file
  was ours and must come back".

Round 79 made the snapshot restorable (`fromLeftover` + `restoreSnapshot` + a Settings row), and round
83 stopped a "remove all" from deleting a live one. Neither closed the question this round asks:
**what if the database says the pack has a thumbnail that `media/` does not?**

That is not hypothetical. The directory is in `cacheDir`, which the OS may evict a file at a time —
`fromLeftover` has no way to tell a complete snapshot from a trimmed one, and it is documented as
reading whatever is there. And a snapshot written by an app version before round 82 can describe rows
whose thumbnail was already missing, because nothing checked that back then (`gif_count` is optional
and duplicate thumbnail names inflate the pre-flight count — round 82's defect).

`backup.restore()` copies the media it has, deletes the destinations it recorded as "not ours", and
then restores the database. Ids the database lists but `media/` no longer holds therefore come back as
rows with **no thumbnail**: blank tiles that still tap through to "GIF media unavailable", and — worse
— rows that `removePack`'s `has_full_gif` queries will later protect animation files for. A "recovery"
that reinstalls exactly the state rounds 80–82 spent three rounds removing.

## The fix: the same rule, one helper, three callers

`GifPackRenderability.unrenderable(packIds, writtenIds, onDisk)` was already the pure rule (round 82).
What was missing was that only the importer applied it. It is now
`GifPackManager.pruneUnrenderable(packId, writtenIds)`, called by every path that puts rows in front
of the grid:

| path | `writtenIds` | why |
|---|---|---|
| pack import | `thumbResult.ids` | the ids the copy actually wrote (round 82) |
| snapshot restore | `emptySet()` | nothing was copied; the disk is the only witness |
| failed-import rollback | `emptySet()` | the snapshot just put rows back; same question, same answer |

The helper drops the unrenderable memberships, deletes the gif rows nothing else lists, rebuilds the
FTS index, and reclaims the animation files that lose their owner — all through
`GifDatabase.dropUnrenderableGifs` (round 82), so there is no second implementation to drift. It
**never throws**: a database that cannot answer leaves the rows as they are, because a failed prune
must not turn a working restore into a failed one. On the rollback path the pack is named by the
snapshot's own manifest (`readGifReplacementSnapshotPackId`), since the import's manifest is out of
scope in that `finally`.

## Looked at, not changed

`database.restoreDatabaseSnapshot` replaces the **whole** GIF database with the snapshot's copy, so
packs installed *after* the snapshot was taken lose their rows while their media stay on disk. That is
the opposite direction (media without rows), it is inherent in restoring a full-database snapshot, and
it needs a media-wide reconciliation rather than a row prune — the leftover files are invisible,
nothing claims them, and "remove all GIF data" (round 83) reclaims them. Recorded here rather than
half-fixed.

## Tests

- `GifSnapshotRecoveryTest.aRestoreDropsRowsTheSnapshotHasNoMediaFor` — the restore reads the pack id
  from the manifest, hands the prune an empty written set, and prunes after `backup.restore()` and
  before `backup.delete()`; the rollback path does the same; the helper reads `packGifIds`, applies
  `GifPackRenderability.unrenderable`, drops through `dropUnrenderableGifs`, reclaims
  `removeFullGifs`, and contains no `throw`.
- `GifPackRenderabilityTest` — the round-82 wiring assertions now point at the shared helper (import:
  `pruneUnrenderable(manifest.packId, thumbResult.ids)`), with the order (rollback gate → prune →
  publish) unchanged.
