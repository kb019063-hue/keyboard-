# "This keyboard keeps them indefinitely" — audit, 2026-12-17

**Claim audited:** `README.md`'s "Why this exists" — *"Gboard's clipboard keeps ~5 snippets and
drops the oldest. This keyboard keeps them indefinitely."* — together with the defaults table right
below it (`CLIPBOARD_HISTORY_LIMIT = 0`, `CLIPBOARD_HISTORY_DURATION = -1`).

**Verdict: the claim holds.** It held by coincidence, though, and nothing tested it. One decision
point extracted, five gates routed through it, five regression tests added. No behaviour changed.

## What the artifact actually does

Every path that can delete an unpinned history row, and the gate in front of it:

| Deletion path | Gate | Default |
| --- | --- | --- |
| `ClipboardDatabase.cleanupExpiredEntries()` | `reconcileExpiredEntries` / `clearExpiredAndGetHistory` / `onDurationSettingChanged` / `set_history_enabled` — all four asked `ttlMs == Long.MAX_VALUE` inline | duration `-1` → `getHistoryTtlMs()` = `Long.MAX_VALUE` → none of them delete |
| `ClipboardDatabase.applySizeLimit(count)` | `pruneByCountAndCleanMedia(maxHistorySize)` — `if (maxHistorySize <= 0) return` | count `0` → returns immediately |
| `ClipboardDatabase.applySizeLimitBytes(bytes)` | size mode only (`CLIPBOARD_LIMIT_TYPE = count` by default) | not reached |
| `ClipboardDatabase` content-keyed delete | re-copying identical content replaces the row (dedupe, not loss) | n/a |
| `ClipboardDatabase` clear-all | the user's Clear action | n/a |

So at shipped defaults nothing deletes by age or by count. The claim is accurate — including its
sub-clauses, since `cleanupExpiredEntries()` is genuinely skipped and `rescueExpiredEntries()` runs
instead, re-stamping rows that carry the pre-2026 TTL.

## Why it was worth an audit anyway

The claim rested on five hand-written comparisons across two files against two sentinels
(`0` for count, `-1` minutes / `Long.MAX_VALUE` TTL for duration). Three ways it could have broken
silently, all invisible to the suite:

- a `>=` where `> 0` belongs — `0` means "Unlimited" in the settings slider (range 0..500), so that
  single character deletes the user's whole history at the default setting;
- a new deletion caller that does not know about the sentinel at all;
- a `Config.kt` change that moves the default and leaves the README's table — the front door, and
  the place users tune the app from — describing the old model.

## Fix

- **`ClipboardRetentionPolicy`** (production, pure): `countLimitPrunes(0) == false`,
  `durationExpires(-1) == false`, `ttlExpires(Long.MAX_VALUE) == false`, and
  `keepsEverythingIndefinitely(countLimit, durationMinutes)` — the README sentence as a predicate.
  The sentinels are named constants, not literals at call sites.
- **`ClipboardHistoryService`** asks it at all five gates (count prune, startup reconcile, list read,
  mid-session duration change, history re-enable). No comparison against a raw sentinel is left in
  the service; the strings that used to spell them out are gone.
- **`ClipboardRetentionTest`**: the defaults delete nothing; any real limit still deletes (a policy
  that answered "no" to everything would pass the first test while breaking the settings);
  `Config.kt`'s two strings and their `_FALLBACK`s agree with the policy's sentinel; the README
  table still promises the same values; and the service contains exactly five policy gates and no
  re-spelled comparisons.

## Honest limits

- The deletion paths themselves are still SQLite calls in `ClipboardDatabase`, outside the pure
  test's reach — the tests pin *when* they are called, not what the SQL does with a row.
- A user who sets a finite duration keeps entries already stamped with a longer TTL until their own
  expiry; shortening the setting governs new clips. That is unchanged here and is worth knowing
  when reading the settings copy ("How long entries persist before auto-deletion").
