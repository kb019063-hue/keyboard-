# The GIF pane paged the previous category's total (2026-12-17)

Scope: GIF pane. Follows #158 (`EMOJI-RECENTS-UNBOUNDED`).

## The pick

**"A stale result after a load — a pack change or category switch landing between query and paint"**,
i.e. the interleavings `GifGridLoadGate` does not cover. Most of that hypothesis dissolved:

- the gate already makes every *paint* last-request-wins (category, page step, search all take a
  token), and `loadCategory` / `reloadCurrentView` / the search landing each re-check it before
  touching `gifList`, the totals, the pager or the results callback;
- cancelling the previous job covers the remaining window too: every database call is
  `withContext(Dispatchers.IO)`, which re-checks cancellation on resumption, so a superseded load
  throws instead of painting;
- `GifPackChangeSignal.publish` is ordered after `removePack`'s transaction commits, and the removal
  deletes `gif_usage` / `gif_category_map` rows with the gifs, so the count queries and the page
  queries agree afterwards (`getTotalGifCount` = `COUNT(*) FROM gifs` = what `getAllGifs` selects;
  `RECENTLY_USED` counts `gif_usage.use_count > 0` and pages through the same rows);
- the category bar's highlight is taken from `shownCategory()` **on announcement**, and the
  `onCategorySelected` → clear-search → `onCategoryChanged` order inside `GifGroupButtonsBar` means
  the category load always takes the newer token than the cleared-search default view.

The gate covers *what may paint*. It does not cover **what a tap acts on**, and that is where the
real defect was.

## The defect

`GifGridManager` kept one `totalItems` for the whole grid and nothing voided it when the view
changed, while the pager and its arrows stay on screen until the next landing announces itself.
On any pack big enough to paginate:

1. open **All** — 250 GIFs: `totalItems = 250`, pager "1/3", "next" live;
2. tap a 30-GIF category chip — its load starts, but the pager still shows All's numbers, because
   nothing announces a new view until the load lands;
3. tap "next" in that window — `hasNextPage()` is `(0 + 1) * 100 < 250`, true, so `nextPage()`
   starts a page step at offset 100. That step is genuinely the newest request, so it passes the
   gate — and taking a newer token **cancels the category load still in flight**.

The landing paints `getGifsByCategory(category, 100, 100)` for a 30-GIF category: an empty page. So
the grid is blank, the pager still offers three pages of a category that has one, and
`reloadCurrentView` reports no results, so "No GIFs found" never appears either. Every piece of the
fix for that indicator (#139) is bypassed because the arriving request was a *page step* of a view
whose total had already been replaced.

The load gate cannot fix this: the page step is the newest request, and the bug is the number it
validated against, not the order the results arrive in.

## Fix

New pure, main-confined `GifPagingState` (`perPage`-parameterised) owns the totals:

- `viewChanged()` bumps a generation — a chip tap, a new query (cleared included), a pack-change
  refresh;
- `publishTotal(items)` tags the total with the generation of the view that landed;
- `totalsAreCurrent()` is `published generation == current generation`, so a total is trusted only
  while no newer view has been requested;
- `showsPager()` and `hasNextPage(currentPage)` both require `totalsAreCurrent()`.

`GifGridManager` then:

- calls `paging.viewChanged()` **and** `notifyPagination()` in `setCategory()` and in `search()` —
  the pager hides and the arrows go inert while the new view loads, instead of offering a page step
  against the old count;
- publishes through `paging.publishTotal()` in the two landings that establish a total
  (`loadCategory`, the search landing); a page step publishes nothing, so paging keeps working
  (`hasNextPage` is still true across `nextPage()`);
- reads `paging.total` for the page-count math and `paging.showsPager()` for `needsPagination`.

`GifEmptyStatePolicy`'s reference to the field is retargeted at `GifPagingState.total`.

## Guard

`src/test/kotlin/tribixbite/cleverkeys/gif/GifPagingStateTest.kt` (7 tests, pure JVM):

- a fresh view has no pager and no next page;
- a published total drives the arrows, including the last page of 250 at 100 per page, and a
  page-sized view shows no pager;
- **a view change voids the total before the new one lands** — `showsPager()` and
  `hasNextPage(0)` are false while the old 250 is still the last published number (the defect);
- the new view's total takes over, and the following view can paginate again;
- a page step (no `viewChanged()`) keeps paging working;
- an empty view has no pager and no next page;
- source drift: `setCategory()` and `search()` both void and announce, exactly two landings publish a
  total, `hasNextPage()`/`notifyPagination()` route through the state, and no `totalItems` field
  survives.
