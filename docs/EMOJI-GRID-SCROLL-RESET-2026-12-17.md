# The emoji grid jumped back to the top when the emoji font finished loading

**Date:** 2026-12-17
**Area:** emoji panel (`emoji/EmojiGridView.kt`, new `emoji/EmojiGridUpdate.kt`)
**Class:** state reset by an unrelated update — the user's scroll position discarded by a rebuild

## What the code did

Every content update built a **new** adapter:

```kotlin
fun setEmojiGroup(group: Int) {
    …
    emojiArray = emojiArray.filter(::isRenderable)
    adapter = EmojiViewAdapter(context, emojiArray, currentCellMetrics)   // setAdapter → back to row 0
}

fun searchEmojis(query: String): Int {
    …
    adapter = EmojiViewAdapter(context, emojiArray, currentCellMetrics)
}
```

`GridView.setAdapter` re-attaches the data and the grid starts from its first row. For a chip tap or
a search keystroke that is exactly right — the result set is entirely different — but the same code
ran for the **EmojiCompat re-filter**:

```kotlin
private val emojiCompatLoaded = object : EmojiCompat.InitCallback() {
    override fun onInitialized() = refilter()
    override fun onFailed(throwable: Throwable?) = refilter()
}

private fun refilter() {
    post {
        glyphSupport.clear()
        shownQuery?.let { searchEmojis(it) } ?: setEmojiGroup(shownGroup)
    }
}
```

`#181` added that on purpose: androidx.emoji2 loads its downloadable font asynchronously, and until
it settles, emoji the font can draw are filtered out as unrenderable. When it finishes — seconds
after the pane opened, on a callback the grid itself posts — the current view is re-applied **with
the same group and the same query**. So a user who had scrolled into the middle of a group to find an
emoji was thrown back to the first row, having touched nothing.

## Fix

One adapter for the life of the grid, its list swapped in place, and an explicit statement of
whether an update should reset the position:

* `EmojiViewAdapter.update(list)` replaces the contents; `notifyDataSetChanged` keeps the scroll.
* `populate(list, update)` is the single funnel: it creates the adapter the first time and updates it
  afterwards, and does `setSelection(0)` **only** when `update.resetScroll`.
* `EmojiGridUpdate` (`GROUP`, `SEARCH`, `FILTER_SETTLED`) is the pure decision — `FILTER_SETTLED` is
  the one case where the view is the same thing the user is already looking at, so the position is
  kept. `setEmojiGroup` → `GROUP`, `searchEmojis` → `SEARCH`, `refilter()` → `FILTER_SETTLED` (now
  through private `applyGroup`/`applySearch`, so the re-filter no longer routes through the
  entry-point methods that mean "the user asked for something new").

Side benefit: a keystroke no longer allocates an adapter (and its `ContextThemeWrapper`).

## Guard

`src/test/kotlin/tribixbite/cleverkeys/EmojiGridUpdateTest.kt`:

| Test | Pins |
| --- | --- |
| `aDifferentViewStartsFromTheTop` | `GROUP` and `SEARCH` reset the scroll |
| `aSettledFilterKeepsThePosition` | `FILTER_SETTLED` does not |
| `theAdapterIsCreatedOnceAndUpdatedInPlace` | exactly **one** `adapter = EmojiViewAdapter(` construction in the file; `populate` updates the existing adapter, gates the reset on `update.resetScroll`, and `update(list)` swaps the list + notifies |
| `eachEntryPointDeclaresItsIntent` | `setEmojiGroup`/`searchEmojis` delegate with `GROUP`/`SEARCH`; `refilter()` uses `FILTER_SETTLED` and no longer calls either entry point |

The drift scan keeps executable lines only — it drops `//` comments *and* KDoc continuation lines,
because `populate`'s own KDoc quotes the construction it is asserting is unique.

## Not covered here

* Restoring an exact pixel offset on a *reset* is not attempted: `setSelection(0)` is the documented
  intent of a reset.
* `searchEmojis` still re-filters the whole group per keystroke; `glyphSupport` memoizes the glyph
  probes, so the steady-state cost is a list pass, not a font query per emoji.
