# "No emoji found" could sit over results it had just found (2026-12-17)

Scope: emoji pane. Follows #178 (`GIF-PACK-INCOMPLETE-COVERAGE`).

## The defect

`EmojiSearchManager` decided the pane's "No emoji found" message **once per keystroke**, from the
count that keystroke's search returned:

```kotlin
val results = emojiGrid?.searchEmojis(query)
if (results == 0) showNoResults(query) else showGrid()
```

But the grid does not just search — it also **filters what it shows through `isRenderable`** (glyph
support) and **re-filters itself when EmojiCompat's downloadable font settles** (`refilter()` on the
init callback). And while that font is still loading, `EmojiCompatGlyphs.supports()` answers `false`
for everything (it requires `LOAD_STATE_SUCCEEDED`). So:

1. on a device where the font is downloading (first use after install) a search whose matches are
   newer than the system font returns **0** — every match was filtered as unrenderable;
2. the message goes up and the grid is hidden;
3. seconds later the font lands, `refilter()` clears the glyph cache and re-populates the grid with
   those same matches — **and the message stays up over a grid that is no longer allowed to show
   them**.

A "no results" state that outlives its cause, with no second keystroke to correct it: the pane is
stuck showing the message over results until the user types again. The grid owns the decision that
changed (glyph support) and the pane owned the state, with no way to re-ask.

## Fix

- **The grid reports every landing.** New `EmojiGridView.onResultsChanged(query, count)`, invoked
  from `populate()` — the one place the grid's contents change (a search, a category tap, the first
  population, the EmojiCompat re-filter) — with the query the landing belongs to (`null` for a
  category) and how many cells it left.
- **The pane decides from the landing.** New pure `EmojiEmptyStatePolicy.showsNoResults(query,
  count)`: a real (non-blank) query with nothing behind it. A category landing never shows the
  message (it names a query; an empty category is the browse-entry case
  `EmojiBrowseEntryPolicy` already resolves by never opening on an empty recents grid), and clearing
  the search is browsing, not "nothing found".
- `EmojiSearchManager` subscribes (`emojiGrid.onResultsChanged = ::onGridResultsLanded`) and
  `onSearchQueryChanged` no longer decides anything from its keystroke's return value. The callback
  is dropped with the rest of the view references in `releasePaneViews()`, so a closed pane's grid
  cannot call back into a released manager.

Same shape as the GIF pane's E-5 fix (`GifEmptyStatePolicy` + one reporting funnel), for the same
reason: a count that describes a view has to come from the landing that produced that view.

## Guard

`EmojiEmptyStatePolicyTest` (6 tests, pure JVM):

- a real query with zero cells shows the message; a landing with results never does (including the
  re-filter case: same query, now drawable, count 3);
- a category landing (`query == null`) never reports a missing query, with or without cells;
- a cleared/blank query on an empty landing does not either;
- source drift: `populate()` is the only place that invokes `onResultsChanged`, `refilter()` goes
  through `applySearch`/`applyGroup` (so a settle reports), the manager subscribes and routes through
  the policy, `onSearchQueryChanged` no longer contains the `results == 0` decision, and
  `releasePaneViews()` clears the callback.
