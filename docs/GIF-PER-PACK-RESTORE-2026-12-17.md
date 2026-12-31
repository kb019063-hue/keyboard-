# A restore puts back one pack, not the library (round 86, 2026-12-17)

## The defect the last two rounds worked around

`GifPackReplacementBackup.restore()` finished with `database.restoreDatabaseSnapshot(...)`, which is a
whole-database rollback: it empties every live table and copies the snapshot's. Round 84 pruned the
rows whose media the snapshot no longer had; round 85 reclaimed the media of the packs the restore
dropped. Both were correct, and both were cleaning up after a restore that did far more than the
feature is for.

The function is "undo an interrupted **replacement of pack X**". Nothing about that needs the other
packs' rows — and a snapshot can be days old, kept because its rollback failed. Restoring it therefore:

- removed every pack imported since the snapshot from the library,
- deleted their media (round 85),
- and rolled `gif_usage`, `categories` and `packs` back for the whole app.

## The fix

`GifDatabase.restorePackSnapshot(snapshot, packId)` — same discipline as the shipped whole-database
restore (ATTACH, one transaction, FTS rebuild, DETACH) with everything scoped to one pack:

| step | statement |
|---|---|
| refuse if the snapshot never held the pack | `SELECT COUNT(*) FROM gif_snapshot.gif_pack_membership WHERE pack_id = ?` → `IOException` |
| drop the live pack | memberships by `pack_id`; `gifs`, `gif_category_map`, `gif_usage` only for ids **no surviving membership lists**; `installed_packs` by `pack_id`; `packs` by `name` |
| put the snapshot's copy back | `packs (name, gif_count)`; `categories`; `gifs` for the snapshot's membership ids; `gif_pack_membership` for `pack_id`; `gif_category_map` for those ids; `installed_packs` for `pack_id` |

Details that matter:

- **explicit column lists** on both sides of every copy (like `importPack`), so the restore does not
  depend on the snapshot having the same column *order*; `SELECT *` is deliberately absent;
- `gifs.pack_id` is **resolved through the live `packs` lookup** (`SELECT pack_id FROM main.packs
  WHERE name = ?`) instead of copied, so this pack's integer id cannot collide with one another pack
  received since the snapshot was taken;
- `INSERT OR IGNORE` for `gifs` and `gif_category_map`: `importPack` gives a shared GIF row to the first
  pack that provided it, and a restore must not move another pack's row to this pack;
- **`gif_usage` is not restored** — recents are the user's, not the pack's;
- the snapshot is checked *before* anything is deleted: a snapshot that never held the pack would
  otherwise be a pack removal dressed as a restore.

`GifPackReplacementBackup` splits media from database (`restoreMedia()`), exposing `restorePack(packId)`
next to the old `restore()`. `restoreSnapshot` uses `restorePack` whenever the snapshot's manifest
names a pack, and keeps the whole-database form for snapshots written before round 78 (no pack id ⇒
nothing to scope by) — the only case where round 85's media reclaim still has work to do.
`importPackLocked`'s failed-import rollback keeps `restore()`, which is correct there: it holds
`importLock` from before its own snapshot, so the snapshot's whole database *is* the state it must
return to.

## Risk, stated plainly

This is a new SQL path and this tree cannot execute SQLite in tests (the GIF database needs a real
Android `Context`; the suite pins it with source-level drift guards). It is therefore written to the
shipped code's shape — the same transaction, the same table order, the same column lists the import
uses — and pinned by `GifPackRestoreScopeTest`, which asserts each scoping clause, the refusal, the
absence of `SELECT *`, and that `gif_usage` is left alone. A schema mismatch (a snapshot from an app
version whose `packs` table has no `gif_count`) fails the same way the whole-database restore already
would.

## Tests

`GifPackRestoreScopeTest` (pure, registered in `pureTestClasses`):

- only this pack's rows are deleted, and only gif rows with no surviving membership; the
  whole-database form (which does contain `for (table in SNAPSHOT_TABLES.reversed())`) is untouched
  and still used for the fallback;
- only this pack's rows come back, with explicit column lists, the `packs` lookup, `OR IGNORE` for
  shared gifs, no `gif_usage` insert, and an FTS rebuild;
- the "snapshot holds no rows" check precedes the first delete and throws `IOException`;
- `GifPackReplacementBackup.restorePack` delegates to `restorePackSnapshot` and `restore()` to
  `restoreDatabaseSnapshot`, both after the media pass; `restoreSnapshot` reads the manifest pack id
  once and scopes with it, falling back to the whole-database form when it is absent.

`GifSnapshotRecoveryTest` re-anchored on the new call shape.
