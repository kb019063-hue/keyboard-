# Removing a GIF pack rewrote the whole database before telling anyone (2026-12-17)

Scope: GIF pane / pack management. Follows #171 (`EMOJI-TABLE-PREWARM`).

## The defect

`GifDatabase.removePack` ended with an unconditional rewrite:

```kotlin
} finally {
    db.endTransaction()
}

try { db.execSQL("VACUUM") } catch (_: Exception) {}
```

Everything around that line made it expensive:

- **It rewrites the entire file.** For this schema that is the `gifs` table plus a content-synced
  FTS4 index — the shape a 130k-GIF pack set produces — on the single connection every GIF query
  shares. A GIF search, a page step, or the pane's own pack-change refresh that arrives meanwhile
  waits behind the exclusive lock.
- **It ran before the change was announced.** `GifPackManager.removePack` calls
  `publishPackChange(...)` only after `database.removePack` returns, and the settings screen awaits
  `manager.removePack(packId)` on the main dispatcher before refreshing its pack list and toasting
  "removed". So the grid kept offering the removed pack's tiles (their thumbnails already deleted)
  for the whole rewrite, the settings list stayed stale, and every GIF query stalled — none of it
  with any progress indicator.
- **It ran for every removal, however small.** Removing a five-row pack from a 130k-row set paid the
  same whole-file write to reclaim a few kilobytes.
- **It also ran on the *replace* path** (`GifPackManager` lines that remove a pack before re-importing
  it), where the freed pages are immediately reused by the incoming pack's rows — a rewrite there
  reclaims nothing at all.

Reclaiming early is never required for correctness: SQLite reuses free pages before growing the file
again. It only matters when a large share of the file became free.

## Fix

- **Out of the removal path.** The `VACUUM` is gone from `GifDatabase.removePack` (tombstone comment
  explains why), replaced by a separate `suspend fun reclaimSpace()` that owns the rewrite, logs the
  outcome and never throws.
- **After the announcement.** `GifPackManager.removePack` now publishes the pack change first, then
  asks the policy once, then reclaims if it says so:
  `publishPackChange(...)` → `GifVacuumPolicy.shouldReclaim(freed, remaining)` →
  `database.reclaimSpace()`.
- **Only when it pays.** New pure `GifVacuumPolicy`: reclaim when the removal freed **at least 20%**
  of the pre-removal table (a rewrite costs a whole-file write; the reclaim is only the freed part).
  Nothing freed, or a small pack out of a large set, leaves the space to the freelist. A *replace*
  never reaches this code, and its freed pages are reused by the incoming rows.

The visible order is now: rows deleted → media deleted → grid and settings told → (possibly) rewrite.

## Guard

`GifVacuumPolicyTest` (6 tests, pure JVM):

- nothing freed never reclaims (0 rows, negative, empty table);
- a small removal does not rewrite (5 of 130k; 19% is still below the line);
- 20% and up reclaims, including exactly one fifth and a 50/50 split;
- removing everything reclaims;
- huge counts cannot wrap the comparison (`Int.MAX_VALUE` both sides; 1 vs `Int.MAX_VALUE`);
- source drift: `removePack` no longer contains `VACUUM`, `reclaimSpace()` does, and inside the
  manager's `removePack` the publish comes before the policy question, which comes before the
  reclaim, with exactly one `shouldReclaim(` call.
