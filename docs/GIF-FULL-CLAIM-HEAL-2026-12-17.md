# Heal legacy animation over-claims (round 80, 2026-12-17)

## The defect

`gif_pack_membership.has_full_gif` says "this pack ships the animation for this GIF". Round 76 fixed
the *writer* — the claim is now taken from the files the pack actually ships, filtered by the same
predicate the copier uses — but it did not touch the rows already stored on devices that imported a
pack before it.

A pre-round-76 import wrote the claim **pack-wide**: the INSERT selected *every* GIF of the pack with
`has_full_gif = 1`. A pack that shipped five animations for two hundred GIFs therefore claimed all
two hundred.

Those rows are the only thing standing between an animation file and deletion. `removePack`'s orphan
query is:

```sql
SELECT m.gif_id FROM gif_pack_membership m
WHERE m.pack_id = ? AND m.has_full_gif = 1
  AND m.gif_id NOT IN (
      SELECT gif_id FROM gif_pack_membership
      WHERE pack_id != ? AND has_full_gif = 1
  )
```

Remove the pack that really shipped the file while an over-claiming pack is still installed, and the
file is spared because the over-claimer "has" it. Nothing ever reclaims it afterwards: the file stays
on disk forever, hidden from every UI that would let you find it. The leak was recorded in round 78's
doc when the snapshot audit walked this path; round 76 left it open because it was not clear the
claims could be told apart without provenance. They can.

## The evidence

A pack that ships an animation writes the file **during its own import**:

- `GifPackManager.importPackFromUri` → `database.importPack(...)` writes `installed_packs.installed_at
  = System.currentTimeMillis()` (Step 7), *then* `assetManager.importFullGifs(fullDir)` copies the
  files (Step 9). `importFullGifs` → `copyWhole` writes the bytes now; nothing in the tree calls
  `setLastModified` (checked: no occurrence in `src/main/kotlin`), so the destination's mtime is the
  copy time, never the archive's.
- Therefore **a file older than the claiming pack's `installed_at` cannot be that pack's work.**

The margin (`MIN_GAP_MS = 60_000`) absorbs the two ways the comparison could go wrong without being
evidence: filesystem timestamp granularity, and a copy that starts in the same second as the row.

The rule (`GifFullClaimEvidence.isProvablyFalse`) is:

| file exists | mtime | `installed_at` | verdict |
|---|---|---|---|
| no | anything | anything | **false claim** — there is nothing to protect |
| yes | `<= 0` | anything | unknown — keep |
| yes | anything | `<= 0` | unknown — keep (older databases have no `installed_at`) |
| yes | `>= installed_at - 60 s` | — | keep (could be this pack's copy) |
| yes | `< installed_at - 60 s` | — | **false claim** — the file predates the pack |

## The fix

- `GifDatabase.fullClaims()` reads every `has_full_gif = 1` row; `clearFullClaims(packId, ids)` turns
  them off in 500-id batches (`AND has_full_gif = 1`, so it is idempotent and reports real changes).
- `GifAssetManager.fullFileState(gifId)` reports `(exists, lastModified)` for one animation, `0` for
  an unreadable time.
- `GifPackManager.healFalseFullClaims()` joins the two via `installed_at`, and runs at the **top of
  `removePack`** — before the removal query, which is the only reader these rows have. Each read is
  individually `try`/`catch`ed: a database that fails to answer leaves the claims untouched and the
  removal proceeds exactly as before.

**It only clears claims; it never deletes a file.** That is the whole safety argument, and it is the
honest answer to "can this be done without provenance": the rule cannot distinguish "pack X really
ships this" from "pack X claimed it" by itself, but it does not need to. Clearing a *true* claim can
only make a file take the ordinary orphan path the next time its real owner's membership disappears —
and a true claim is only cleared when the proof says the file cannot be the claimant's, i.e. when the
claim was never what kept the file alive. The worst case of a mistake here is a file reclaimed one
removal too early *if* the pack that ships it were also removed — which is exactly what removal
already does.

Note the direction of the error: a *stale-but-true* claim (a file re-copied by a newer pack) looks
**newer** than the over-claiming pack's install, so it is kept and the file stays pinned. The rule
converges by leaking, never by deleting something a pack still needs.

Re-importing a pack heals its own rows too: round 76's import zeroes `has_full_gif` for the pack
before re-claiming from the shipped files.

## Tests

`src/test/kotlin/tribixbite/cleverkeys/gif/GifFullClaimEvidenceTest.kt` (pure JVM, registered in
`pureTestClasses`):

- the truth table above, including both unknown cases and the exact `MIN_GAP_MS` boundary (equal is
  kept, one millisecond older is false);
- the wiring: `removePack` heals before `database.removePack`, the heal reads claims + `installed_at`
  + `fullFileState`, calls the rule with those three values, skips packs that are no longer installed,
  and contains no delete call of any kind;
- the assumption: in `GifPackManager`, `database.importPack(` precedes `assetManager.importFullGifs(`,
  and `installed_packs` is stamped with `System.currentTimeMillis()` — if a future change reversed the
  order, every honest pack's claims would be cleared, and this test says so;
- `clearFullClaims` stays scoped, idempotent and batched; `fullFileState` reports `0` for a missing
  file instead of a stale time.

`VerboseLogRatchetTest` is unaffected: the new lines are `Log.w` (not counted) and extend an existing
`Log.i` in `removePack` rather than adding one.

## Verification

- `scripts/ci/offline/typecheck.sh --tests`: no new diagnostics outside the expected
  unresolved-`junit`/`google` noise for a new test file.
- Unit run: see the pull request — the counts are quoted in the round summary, not here.
