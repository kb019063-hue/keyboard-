# The GIF grid let the slowest load win

*2026-12-17, gif/emoji panel pass.*

## The defect

`GifGridManager` (the IME's GIF grid) has three ways to start a load:

| trigger | path |
|---|---|
| a category chip | `setCategory` → `scope.launch { loadCategory(category) }` |
| a page step | `nextPage`/`previousPage` → `scope.launch { reloadCurrentView() }` |
| the search field | `search` → `searchJob = scope.launch { … }` |
| open | `init` → `scope.launch { loadDefaultView() }` |

Each load assigns `totalItems` and `gifList` and then calls `adapter.notifyDataSetChanged()`. The
database half runs inside `GifDatabase`'s own `withContext(Dispatchers.IO)`, and **cancelling a job does
not stop a query that is already on the IO dispatcher** — cancellation is only observed when the
coroutine resumes. So two loads genuinely race, and whichever query finished last painted:

- tapping **All** right after **Recently used** left All's (much larger) result on screen while the
  category bar highlighted the newer chip — the tiles under the chip belonged to the other category;
- a page step that completed late painted page *n* of the previous category, against the current
  category's page count;
- on open, the `loadDefaultView` fallback (Recently used → All) could land after a chip the user had
  already tapped and repaint the grid with the default view.

The file already knew about this class of hazard, but only in one direction: `searchJob` exists so
"a pending debounced search must not overwrite the category view", and `setCategory` cancels it.
Nothing guarded category-vs-category, page-vs-category, or the init load.

## The fix

Last-request-wins, in a small pure gate:

```kotlin
class GifGridLoadGate {
    private var current = 0
    fun begin(): Int = ++current              // start a load, take its token
    fun isCurrent(token: Int): Boolean = token == current   // may this result paint?
}
```

`GifGridManager` keeps the single `loadJob` and cancels it before starting the next load, but the
**token** is what actually decides: `loadCategory`, `reloadCurrentView` and the search branch each
fetch into locals, then check `loadGate.isCurrent(token)` *before* touching `gifList`/`totalItems`/
the adapter. A superseded load still finishes its query; it simply cannot paint. `loadDefaultView`
carries the token across its two-step fallback, so the fallback cannot run for a load that has already
been superseded.

Cancellation stays (it frees the query and drops the resumption), but correctness no longer depends on
it being observed in time.

## Guard

`GifGridLoadGateTest` — a pure unit test, not a drift test, because the gate is a plain counter:

- every `begin()` yields a strictly newer token, and `started` counts them;
- only the newest token is current, so the older category's result is discarded;
- the reported shape directly: *All* taken first (slow query) and *Recently used* taken second; when
  the slow one lands last it must not paint;
- a page step is invalidated by a later category tap;
- a fresh gate has no current load (`isCurrent(0)` is false, so a zero token can never paint).

`GifGridLoadGate` is confined to the grid's main-dispatcher scope, which is why a plain counter is
sufficient here and no atomics are involved.
