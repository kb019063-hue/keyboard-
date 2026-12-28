# The emoji recents write dropped every tap but the first of a burst (2026-12-17)

Scope: emoji pane. Follows #159 (`GIF-STALE-PAGE-TOTAL`).

## The pick, and why nothing shipped for it

This round's pick was **"the GIF search reports a stale count when the query is cleared"** —
`GifGridManager.search()`'s blank branch calls `onResultsChanged(query, gifList.size)` right after
`loadDefaultView` has already reported the landed category total.

It is untidy, but there is no reachable defect behind it, and shipping a "fix" for it would have been
a cosmetic change:

- the count it reports is exactly what the adapter is showing at that instant (`gifList` *is* the
  adapter's list), so it cannot disagree with the screen it describes;
- it cannot describe a superseded landing either. Every newer view request cancels `searchJob` — the
  job the blank branch runs in — so `loadDefaultView`'s paints can only be rejected if a newer token
  exists, and the only paths that take a token without cancelling `searchJob` are `nextPage()` /
  `previousPage()`, which are void while a view change is unanswered since #159;
- its magnitude is a page size where `GifEmptyStatePolicy` documents a result-set size, but the pane
  consumes only zero-ness (`showsEmptyState(count)`), and that is the same at either end.

Recorded so it is not "found" again. (Two adjacent observations, also unshipped: `getResultCount()`
has no production caller and exists only as the trap its own KDoc warns about, and the search landing
reports `gifList.size` where it already computed the true hit count in `total`.)

## The defect shipped

`EmojiGridView.scheduleSaveLastUsed()` snapshotted the recents payload **after** its debounce guard:

```kotlin
private fun scheduleSaveLastUsed() {
    if (saveScheduled) return          // ← second selection of a burst stops here
    saveScheduled = true
    pendingSavePrefs = ...
    pendingSaveSet = lastUsed.map { ... }.toSet()
    MAIN_HANDLER.postDelayed(saveLastUsedRunnable, 500)
}
```

So the queued write carried the history **as it was when the window was armed**, and the runnable —
which deliberately holds no view reference — had nothing else to write. Tap 😀 and then 😂 inside the
500 ms window and stop: the write at the deadline persisted `{😀}`, while `lastUsed` (in memory)
held both. 😂 stayed in recents for the rest of the session and was **gone after the IME process
restarted**, with no error and nothing to notice. Three or more taps in a burst persisted only the
first.

The debounce itself is right — one write per burst, 500 ms after the first selection, on a
process-wide handler so a detach cannot swallow it (that was the earlier fix). What was wrong was
freezing the payload: coalescing the *writes* must not coalesce the *state* they carry.

## Fix

Snapshot on every selection, then keep the existing guard for arming:

```kotlin
pendingSavePrefs = ...
pendingSaveSet = lastUsed.map { (emoji, count) -> "$count-${emoji.kv().getString()}" }.toSet()

if (saveScheduled) return
saveScheduled = true
...
MAIN_HANDLER.postDelayed(saveLastUsedRunnable, 500)
```

One queued write per burst, 500 ms after the first tap, containing every selection made up to the
moment it fires. `saveLastUsedRunnable`'s KDoc is corrected — the payload is snapshotted per
selection, not "when the debounce is armed".

## Guard

`EmojiRecentsPolicyTest.theQueuedWriteCarriesTheLatestSelection` (source drift, since the write needs
a live view and a real Handler): both payload assignments precede `if (saveScheduled) return`, the
payload is derived from the live `lastUsed` map, and the deadline is still one
`MAIN_HANDLER.postDelayed(saveLastUsedRunnable, 500)` after the guard.
