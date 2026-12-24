# The Privacy section counted collected swipe data on the main thread

*2026-12-17, item 44 of the audit.*

## The defect

The counts above the Export / View / Delete buttons in Settings → Privacy came from:

```kotlin
val stats = remember(collectedRefreshKey) {
    SwipeMLDataStore.getInstance(this@PrivacySection).getStatistics()
}
```

`remember` runs during composition, on the main thread — and `getStatistics()` is not small: three
separate passes over the swipe table (`COUNT(*)`, `GROUP BY source`, `COUNT(DISTINCT
target_word)`), on rows that each carry a JSON trace blob. The privacy section is where a user with
the collector left on (its default) sees thousands of rows, so opening Settings, expanding the
section after a scroll, or bumping the refresh counter after a Delete blocked the UI thread on
SQLite.

Nothing about this was news to the codebase:

- the **learned-data counts 180 lines above** load the same way through
  `LaunchedEffect(learnedRefreshKey)` + `withContext(Dispatchers.IO)`;
- `loadCollectedDataPage`, which reads the same store, carries the note *"the reads below ran on
  the main thread — lifecycleScope dispatches on Dispatchers.Main.immediate — and none of them is
  small"* and was fixed there.

This block was simply missed.

## The fix

The read moved into `LaunchedEffect(collectedRefreshKey)` on `Dispatchers.IO`, into
`collectedStats` state, with a `collectedStatsLoaded` flag so the section renders **neither** the
totals **nor** the "no swipe data collected" line while the read is in flight — a brief, false "no
data" would be worse than a blank moment. Delete still bumps `collectedRefreshKey`, so the block
re-reads itself instead of recreating the activity (the 2026-09 fix that this one preserves).

## Guard

`PrivacyCollectedStatsOffThreadTest` keeps the shape:
`remember(collectedRefreshKey)` must not come back (that is what composition-time reading looked
like), the read must live inside the `LaunchedEffect` with `withContext(Dispatchers.IO)` **before**
it, and `deleteCollectedData { collectedRefreshKey++ }` must stay wired so a delete still refreshes
the block.
