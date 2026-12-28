# The GIF grid's dead result-count accessor, and a report that was not a landing (2026-12-17)

Scope: GIF pane. Follows #164 (`EMOJI-RECENTS-ORDER`), #159 (`GIF-STALE-PAGE-TOTAL`).

## The defect

`GifGridManager.getResultCount()` had **no caller** — not in production, not in any test:

```kotlin
/** Current result count on this page. */
fun getResultCount(): Int = gifList.size
```

That is the same shape as two earlier rounds in this pane (`Gif.isAvailable`, #154;
`GifAssetManager.cacheFullAnimation` / `Gif.getCacheFile`, #152): public surface with no producer or
consumer, documented as if it were live. Here the KDoc was worse than useless — it named the accessor
as the obvious way to ask "how many results do I have", which is precisely the call that made the
"No GIFs found" indicator permanently stale (audit E-5): the grid's list is whatever the adapter is
showing, so a caller asking right after `search()` returns reads the **previous** view's count, before
the 300 ms debounce and the IO query land. A future reader following that KDoc would reintroduce E-5.

## Fix

The accessor is deleted, with a TOMBSTONE in `GifGridView` recording why and naming what to use
instead: the landed, gate-checked count arrives through `onResultsChanged`, and a view's size for
paging lives in `GifPagingState.total`. The two comments that referenced the symbol
(`KeyboardReceiver`'s E-5 note and the `onResultsChanged` KDoc) now describe the mistake without
pointing at a method that no longer exists.

## The same sweep: reports must be landings, and must be the view's size

Auditing every reporter of that callback turned up two places where the pane's copy of "how many
results are there" was not the number everything else used:

- **The search landing reported `gifList.size`** — the first page's size — although it had just
  computed the hit count into `total` and published *that* to `GifPagingState`. The two differ
  whenever the hits span more than one page (250 hits reported as 100), and `GifEmptyStatePolicy`
  documents the count as the view's result-set size, never the page's. It now reports `total`.
- **The cleared-query branch added a third report of its own**, after `loadDefaultView` had already
  reported through its landings. That one was not made by a landing: it ran even when the gate had
  rejected those paints, so it was the only report in the file that could describe a view no longer
  on screen. It is gone; the branch's landings report for it.

Both reporters that remain are behind `loadGate.isCurrent`, and both pass a view total. This is not
claimed as a user-visible fix: the pane consumes only zero-ness (`showsEmptyState(count)`), which the
audit of #162 established. It removes an internal disagreement between two published copies of the
same number and the one report outside the gate, which is what would turn a future consumer (a
"N results" label) into the E-5 bug again.

## Guard

- `DeadPlumbingDriftTest.the dead GifGridManager getResultCount accessor is gone` — no non-comment
  line in `src/main/kotlin` may name it (the tombstone is a comment, which the scan skips by design).
- `GifEmptyStatePolicyTest.searchLandingsReportTheResultSetSizeNotThePage` — the search landing's
  report is `onResultsChanged?.invoke(query, total)`, and the page-size form cannot return.
- `GifEmptyStatePolicyTest.onlyALandingReportsResults` — exactly two `onResultsChanged?.invoke(`
  sites in the grid (category landing + search landing).
