# Half the GIF grid's pages were an unordered window

**Date:** 2026-12-17
**Area:** GIF panel (`gif/GifDatabase.kt`)
**Class:** paging correctness — `LIMIT/OFFSET` over a query with no defined order

## How this was found (and what was *not* the defect)

This round started from a different suspicion: that a page step keeps stale totals, because
`GifGridManager.reloadCurrentView` re-fetches the page but never re-reads `totalItems`, so
`hasNextPage()`, `getTotalPages()` and the pagination bar would keep a number the loaded page no
longer matches.

That claim did not survive:

* every **landing** refreshes the total — `loadCategory` sets `totalItems` from
  `getCategoryCount`, and both search branches set it from the hit count;
* a page step does not change the result set, so the total it keeps is still correct;
* the one way the set *can* change under an open pane — a pack installed or removed in Settings — is
  exactly what `#135`'s `GifPackChangeSignal` refresh handles, and it reloads from page 1 through
  `setCategory`/`search`, both of which re-read the count.

So nothing was shipped for it. What the audit of that path *did* turn up is a real defect one layer
down, in the SQL the pages are cut from.

## The defect

`GifGridView` pages with `LIMIT ? OFFSET ?` and the pane tells the user "page 2 of 3". That
arithmetic is only a *window* if the query has a defined order. `GifDatabase` had four paged
queries; two of them had no `ORDER BY` at all:

| Query | Order before |
| --- | --- |
| All (`getAllGifs`) | `ORDER BY g.gif_id` |
| Recently used (`getRecentlyUsedGifs`) | `ORDER BY u.last_used DESC` — ties undefined |
| **Search** (`executeFtsSearch`, `gifs_fts … MATCH`) | **none** |
| **Named category** (`getGifsByCategory`, `gif_category_map`) | **none** |

SQLite may return an unordered result in whatever order its plan produces, and it may produce a
different one for the same query text with a different `OFFSET`. The user-visible consequence is the
classic offset-paging failure: page 2 repeats tiles page 1 already showed, or skips tiles no page
ever shows. Any insert or delete (a pack install) shifts an unordered window as well, and the search
window is the most exposed of all — FTS `MATCH` has no natural row order.

"Recently used" had the other half of the same problem: `last_used` is a millisecond timestamp that
several GIFs legitimately share (a pack restore writes a batch in one pass), so ordering by it alone
leaves ties unresolved — the same duplicate/skip window between pages.

## Fix

```sql
-- search
WHERE fts.search_text MATCH ?
ORDER BY g.gif_id          -- docid == gif_id for the content-synced FTS table
LIMIT ? OFFSET ?

-- named category
WHERE gcm.category_id = ?
ORDER BY g.gif_id
LIMIT ? OFFSET ?

-- recently used
ORDER BY u.last_used DESC, g.gif_id
```

All four paged queries now order by a stable key, and "All" already used the same `g.gif_id`
ordering, so the pages of every view are cut from the same kind of window.

## Guard

`src/test/kotlin/tribixbite/cleverkeys/gif/GifPagedQueryOrderDriftTest.kt` scans every `"""` SQL
literal in `GifDatabase.kt`:

| Test | Pins |
| --- | --- |
| `thePagedQueriesStillExist` | the scan still sees ≥3 paged queries (a broken scan must not pass vacuously) |
| `everyPagedQueryHasADeterministicOrder` | no `LIMIT ? OFFSET ?` without `ORDER BY` |
| `theSearchAndCategoryWindowsOrderByGifId` | the two that were unordered order by `g.gif_id` |
| `theRecentlyUsedWindowBreaksTiesOnGifId` | `last_used DESC, g.gif_id` stays a two-key order |
| `theOrderingContextStaysOutsideTheCommentScan` | the `ORDER BY` is in the SQL, not only in a `//` comment above it |

The SQL cannot be executed in the JVM test runner (SQLite + Android), so the invariant is enforced
textually — which is exact for this property.

## Not covered here

* `GifGridManager.reloadCurrentView` still does not refresh `totalItems`; as of this audit that is
  not a defect (see above), but if a future change starts mutating the GIF set without a landing,
  the page step is where the total will go stale.
* Search paging still re-runs the compound-word fallback per page; `Audit E-3`'s count-based split
  selection makes the two agree, and this change does not touch that logic.
