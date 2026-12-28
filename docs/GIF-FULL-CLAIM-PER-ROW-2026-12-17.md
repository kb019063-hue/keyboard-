# `has_full_gif` is a per-GIF claim, not a pack-wide one (2026-12-17, round 76)

## The defect

`gif_pack_membership` carries one flag per (gif, pack) pair:

```sql
CREATE TABLE IF NOT EXISTS gif_pack_membership (
    gif_id INTEGER NOT NULL,
    pack_id TEXT NOT NULL,
    has_full_gif INTEGER DEFAULT 0,
    PRIMARY KEY (gif_id, pack_id)
)
```

`removePack()` reads it twice, and both reads are about **provenance** — *may I delete this
animation file, and can an installed pack put it back?*

```sql
-- what this pack's removal may delete
WHERE m.pack_id = ? AND m.has_full_gif = 1
  AND m.gif_id NOT IN (SELECT gif_id FROM gif_pack_membership
                       WHERE pack_id != ? AND has_full_gif = 1)
-- and, symmetrically, what other packs keep alive
```

`importPack()` wrote it pack-wide:

```kotlin
val hasFullInt = if (hasFullGifs) 1 else 0          // hasFullGifs = "the archive has any *.webp"
db.execSQL("INSERT OR IGNORE INTO gif_pack_membership (gif_id, pack_id, has_full_gif)
            SELECT gif_id, ?, ? FROM pack_db.gifs", arrayOf(packId, hasFullInt))
```

So a pack shipping **5 animations for 200 GIFs claimed all 200**. Nothing breaks while that pack
stays installed — but the claim is what removal acts on, so:

* remove the pack that really shipped GIF 100's animation while the over-claiming pack is still
  installed and lists GIF 100 → the file is *spared* (the over-claim reads as "another pack has
  it"), and it stays on disk **forever**: no installed pack can explain it, `removePack` will never
  select it again, and neither `GifVacuumPolicy` (database only) nor `VACUUM` can reclaim a file
  the storage number still counts. Only "remove all GIF data" clears it;
* the mirror image: after the providing pack is gone, its animation file survives and the over-
  claiming pack's tiles can still animate from a pack the user removed.

The same flag is what "re-import this pack to get animations back" would have to trust, and E-11's
`GifPackImportRollback` reasoning assumes it means what it says.

## The fix

The honest claim is *the set of ids the copier will actually place*, and the copier already has an
exact rule: a `webp` file whose stem parses as a GIF id (`importFullGifs` skips anything else).
That rule now lives in one place — `GifPackAnimationClaims.idOf` / `shippingIds` — used by both
sides:

* `GifAssetManager.importFullGifs` copies with it (`idOf(srcFile.name) ?: return@forEach`);
* `GifPackManager` computes `shippedFullIds` from the extracted `full/` directory and passes them to
  `GifDatabase.importPack(fullGifIds = shippedFullIds)`, replacing the `hasFullGifs: Boolean`
  parameter;
* `GifDatabase.importPack` inserts every membership row **unclaimed** (`SELECT gif_id, ?, 0`), clears
  any stale flag for that pack (`UPDATE … SET has_full_gif = 0 WHERE pack_id = ?` — scoped to the
  pack, so another pack's rows are never touched), then flips exactly the shipped ids:

```kotlin
for (chunk in fullGifIds.toList().chunked(FULL_CLAIM_CHUNK)) {   // 500, same bound as removePack
    db.execSQL(
        "UPDATE gif_pack_membership SET has_full_gif = 1 " +
            "WHERE pack_id = ? AND gif_id IN ($placeholders)",
        arrayOf(packId, *chunk.map { it.toString() }.toTypedArray())
    )
}
```

`has_full_gif = 1` now means "this pack put this animation on disk", so removing the last pack that
did reclaims the file, and a file another installed pack really provides is still spared.

## Guard test

`GifPackAnimationClaimsTest` (pure JVM — registered in `pureTestClasses`):

* the predicate: `123.webp` → 123, `0007.webp` → 7; `cover.webp`, `packdb.webp`, `123.PNG`,
  `123.WEBP`, `12.3.webp`, `.webp`, `123`, `""` → none (exactly what the copier skips);
* `shippingIds` over a directory listing, with junk names and duplicates;
* wiring: the signature takes ids not a boolean; rows are inserted `0`; the reset precedes the
  flip; the flip is scoped to `pack_id` and chunked; the manager passes `fullGifIds =`; the copier
  uses the shared predicate and no longer parses ids itself; `removePack` still trusts only the
  per-row flag (and reads no `File(`).

All assertions were replayed against the real sources before pushing.

## Residual, stated

Installs made **before** this change keep their over-claimed rows until that pack is imported again
(replacement re-derives every flag). A one-time repair cannot do better than the data allows: once
the file is on disk, nothing records which pack put it there, so "flag = file exists" would preserve
exactly the wrong claims with extra steps. The write path is the only honest place to fix this, and
it now does.

Related, from #190 (another session, same area): `GifPackReplacementBackup` snapshots media for
`database.packGifIds(packId)` — every id the pack lists — so it does not depend on this flag and
needed no change.

## Files

* `src/main/kotlin/tribixbite/cleverkeys/gif/GifPackAnimationClaims.kt` — new: one predicate, two
  callers.
* `src/main/kotlin/tribixbite/cleverkeys/gif/GifDatabase.kt` — `fullGifIds` parameter, per-row claim
  write, schema comment, `FULL_CLAIM_CHUNK`.
* `src/main/kotlin/tribixbite/cleverkeys/gif/GifPackManager.kt` — derives the ids from `full/`.
* `src/main/kotlin/tribixbite/cleverkeys/gif/GifAssetManager.kt` — copies via the shared predicate.
* `src/androidTest/.../GifDatabaseScaleInstrumentedTest.kt` — call sites updated.
* `src/test/kotlin/tribixbite/cleverkeys/gif/GifPackAnimationClaimsTest.kt` — new.
