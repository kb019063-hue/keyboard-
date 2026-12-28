# Clearing the emoji search field repopulated the grid (2026-12-17)

Scope: emoji pane. Follows #179 (`EMOJI-EMPTY-STATE-REFILTER`).

## The defect

`EmojiSearchManager`'s text watcher is the **typing** path: `afterTextChanged` runs
`onSearchQueryChanged`, which searches (or, for a blank query, restores the browse entry). But the
manager also cleared the field for its *own* reasons, and every one of those went through the same
watch path — i.e. ran a full grid population (a group filter over every cell, a glyph probe per emoji
not already cached, an adapter update, a results report) for text nobody typed:

- **On close.** `onPaneClosed` cleared the field and then called `releasePaneViews()`, which drops
  the whole view tree. The clear repopulated the grid — hundreds of glyph probes and an adapter
  update — in the very frame that hands the keyboard back, and the result was discarded one statement
  later.
- **On the clear button.** `clearSearch` cleared the field (watcher → restore browse entry) and then
  restored browsing again explicitly: **two full populations per tap**.
- **On a category tap.** `onCategorySelected` cleared the field, which painted the browse entry — and
  the group the user actually tapped painted over it in the next statement.

The cost is per-cell glyph probing (`isRenderable` → `glyphPaint.hasGlyph` / `EmojiCompat`) plus an
adapter swap, on the IME's main thread, at the moments the user is least able to absorb it: closing
the pane, clearing a query, switching category.

## Fix

New `EmojiSearchManager.setQuerySilently(text)`: sets the field's text with `updatingFieldSilently`
held (restored in a `finally`), and `afterTextChanged` returns immediately while it is set. The
manager's own clears go through it —

- `onPaneClosed` — no population at all before teardown;
- `clearSearch` — one population (its own `showBrowseEntry`), not two;
- `onCategorySelected` — none, since the chosen group paints immediately after;
- `onPaneOpened`'s empty-field branch — silent, because its `showBrowseEntry` is the paint.

The typed paths keep plain `setText`, because for them the watcher *is* the point: `appendToSearch`,
`backspaceSearch`, `replaceSearchText` (swipe), and opening the pane with a pre-filled query.

## Guard

`EmojiSearchSilentClearDriftTest` (4 tests, source scan — a live field cannot be driven from a JVM
test):

- the silent setter holds the flag, restores it in `finally`, and the watcher's early return precedes
  its `onSearchQueryChanged` call;
- `clearSearch`, `onPaneClosed` and `onCategorySelected` all use `setQuerySilently("")`, and
  `setText("")` appears nowhere in the file (one spelling, so a future caller cannot reintroduce the
  watch path);
- `clearSearch` restores browsing exactly once and never calls `onSearchQueryChanged` itself;
- `appendToSearch`, `backspaceSearch`, `replaceSearchText` and the pre-filled open still use
  `setText`, so typing still searches.
