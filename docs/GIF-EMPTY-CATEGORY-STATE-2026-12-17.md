# An empty GIF category was a blank grid — and a stale "No GIFs found" could sit over a full one

**Date:** 2026-12-17
**Area:** GIF panel (`gif/GifGridView.kt`, `KeyboardReceiver.kt`, new `gif/GifEmptyStatePolicy.kt`)
**Class:** missing state report (one landing path never told the UI it landed)

## What the code did

`GifGridManager` reports every landed view through one callback, and the pane turns that into the
"No GIFs found" indicator:

```kotlin
gifGrid?.onResultsChanged = { query, count ->
    noResults?.visibility = if (query.isNotEmpty() && count == 0) View.VISIBLE else View.GONE
}
```

Two things were wrong with the *supply* side, not the copy:

1. Only `search()` ever invoked it. `loadCategory()` — the landing behind **every** category chip
   tap, every page reset, the pane's opening view (`loadDefaultView`) and its
   recently-used → all fallback — never reported anything.
2. The receiver's rule additionally required a **non-empty query**, so even a report from a category
   could not have shown the message.

The visible consequences, in both directions:

* **Empty category → blank grid.** Fresh install with no packs, or a category whose only pack was
  just removed (`#135` now re-reads the grid on pack change; this is the state it lands in when the
  last pack is gone). Nothing on screen explains it, and the pagination bar is hidden, so the pane
  looks broken rather than empty.
* **Stale message over a populated grid.** Search for something with no hits → the message shows.
  Tap a category that has GIFs: the previous search state is never cleared by the category landing,
  and the chip tap's own `search("")` pass reports the *recently-used* count, which on a fresh
  install is 0 — so "No GIFs found" stays up while a full grid of GIFs is painted underneath it.

Both are the same defect: a view landing that does not report itself, so the indicator reflects
whichever path reported last instead of what is on screen.

## Fix

* `loadCategory()` reports on landing, with the **category total** (`totalItems`), after the adapter
  and pagination have been updated:

  ```kotlin
  onResultsChanged?.invoke(currentSearchQuery, total)
  ```

* The receiver's rule moves into a pure seam, `GifEmptyStatePolicy.showsEmptyState(resultCount)`,
  and the query gate is gone — emptiness is a property of what landed, not of how it was requested.

The subtlety the seam documents is *which* count: the size of the result set the view represents (a
category's total, a search's hit count), never the current page's size. A page is empty whenever the
user pages past the end of a populated category, or a removal shrinks the list under the current
page — that is not an empty library, and showing "No GIFs found" there would be a new bug.

The indicator's copy needed no change: the layout's `gif_no_results` is already the query-independent
"No GIFs found", and the GIF pane — unlike the emoji pane's `emoji_no_results_query` — never quoted a
query.

## Guard

`src/test/kotlin/tribixbite/cleverkeys/gif/GifEmptyStatePolicyTest.kt`:

| Test | Pins |
| --- | --- |
| `anEmptyResultSetShowsTheEmptyState` | 0 → visible |
| `aNonEmptyResultSetDoesNotShowIt` | 1 and a full page → hidden |
| `anEmptyPageOfANonEmptyViewIsNotAnEmptyView` | a populated view whose current page is empty → hidden |
| `categoryLandingsReportTheirSize` | `loadCategory` invokes the callback **with the total**, not the page size |
| `theReceiverRoutesThroughThePolicy` | the receiver uses the policy and no longer re-derives `query.isNotEmpty() && count == 0` |
| `theIndicatorTextFitsBothCases` | `gif_no_results` stays query-free copy, so it reads correctly for a category |

Comments are stripped before matching, so a documented call cannot satisfy a code assertion.

## Not covered here

* The emoji pane has its own `emoji_no_results` / `emoji_no_results_query` pair and its own
  reporting path; if it has the same category gap it is a separate find.
* `reloadCurrentView` (page steps) still does not refresh `totalItems`; with this change it also does
  not report, so a paged-past-the-end view keeps whatever indicator state the last landing left —
  which is the correct state (hidden), but the stale total is a separate defect.
