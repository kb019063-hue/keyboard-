# Every emoji pane open re-probed glyph support for the whole group (2026-12-17)

Scope: emoji pane. Follows #182 (`EMOJI-SEARCH-SILENT-CLEAR`).

## The defect

`EmojiGridView.isRenderable` decides whether an emoji will actually draw — `TextPaint.hasGlyph` per
code point for a text emoticon, one shaping pass for a sequence, plus `EmojiCompat.getEmojiMatch` —
and it memoised the answers in `glyphSupport`, a map owned by the **view**. A grid is built on every
pane open and dropped on close (`destroy`-equivalent detach), so:

- the shown group (~200 cells for a category) was probed **again, on the main thread, on every
  open** — in the frame where the user is waiting for the pane;
- a broad search ("a", "e") matches on the order of a thousand emoji, all probed on the keystroke
  that first reaches them, again per pane visit.

The map existed *because* the probe is expensive; it just did not outlive the view that computed it.

Why it could not simply be made global — and what the fix has to key on:

- answers depend on the **typeface** the cells render with (the paint comes from
  `R.style.emojiGridButton` through a `ContextThemeWrapper`, and a theme change gives a different
  font, which is why the cache was per-view at all);
- answers depend on **EmojiCompat's load state**: while its downloadable font is loading,
  `supports()` answers false for everything and the grid deliberately does not cache; when it lands,
  answers flip from false to true. A global map that ignored that would hide emoji the font can now
  draw — exactly the #181 defect the per-view map avoids.

## Fix

New pure `GlyphAnswerCache<K>` — a process-wide memo keyed on both facts:

- **by typeface** (held weakly, so a discarded theme's font is not kept alive);
- **stamped with the EmojiCompat state** it was computed under; a state the cache has not seen
  invalidates everything (`get` misses, the next `put` clears), so no caller has to remember to
  invalidate — the font arriving *is* the invalidation;
- **bounded** on both axes: a bucket stops growing at 2048 answers (the per-view map still serves
  within an open pane, so a miss is cheap), and more than four live typefaces resets it rather than
  accumulating every font the user tried.

`EmojiGridView` gains `internal object EmojiGlyphAnswers` over `GlyphAnswerCache<Typeface>`, and
`isRenderable` now: per-view map → shared memo → probe. The probe result is stored in the memo only
when `!EmojiCompatGlyphs.isLoading()`, the same rule the per-view map already followed, and
`EmojiCompatGlyphs.loadState()` exposes the state with a distinct sentinel (`-1`) for "no EmojiCompat
instance", so "not configured" cannot collide with a platform state.

## Guard

`GlyphAnswerCacheTest` (7 tests, pure JVM):

- answers are memoised per typeface and state (hit, miss, and both answers);
- **a different EmojiCompat state voids everything** — the old entry is gone, not shadowed;
- typefaces do not see each other's answers;
- a bucket stops growing at its cap but can still refresh an entry in place;
- too many live typefaces reset the cache;
- `clear()` empties it and the next state is whatever arrives;
- source drift: `isRenderable` consults the memo **before** probing, after the per-view map, stores
  only under the loading guard, and the state comes from a `loadState()` with the `-1` sentinel.
