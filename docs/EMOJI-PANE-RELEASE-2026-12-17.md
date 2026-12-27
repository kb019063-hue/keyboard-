# The emoji manager kept every closed pane's view tree alive — and `cleanup()` had no caller

**Date:** 2026-12-17
**Area:** emoji panel (`emoji/EmojiSearchManager.kt`, `KeyboardReceiver.kt`)
**Class:** lifetime / retention — a singleton bound to a view it never lets go of

## What the code did

`EmojiSearchManager` is a **service-lifetime singleton**:

```kotlin
// #41 v5: Emoji search manager persists across onStartInputView calls
// Only create once; it gets initialized when emoji pane is first opened
if (_emojiSearchManager == null) _emojiSearchManager = EmojiSearchManager()
_receiver?.setEmojiSearchManager(_emojiSearchManager!!)
```

and it binds itself to whichever pane was just inflated:

```kotlin
fun initialize(emojiPane: ViewGroup) {
    searchInput = emojiPane.findViewById(R.id.emoji_search_input)
    clearButton = …; closeButton = …; noResultsView = …
    emojiGrid = …; groupButtonsBar = …
    setupTextWatcher(); setupClearButton(); setupCloseButton()
    isInitialized = true
}
```

`KeyboardReceiver` inflates a **fresh** pane on every `SWITCH_EMOJI` and removes it on close
(`container.removeAllViews()`), calling `emojiSearchManager?.onPaneClosed()`. That method cleared
the query, cleared focus, hid the clear button and showed the grid — and then let the pane go
without telling the manager:

```kotlin
fun onPaneClosed() {
    searchActive = false
    searchInput?.setText(""); searchInput?.clearFocus(); clearButton?.visibility = GONE
    showGrid()
    // …nothing released
}
```

So the singleton kept the closed pane's entire detached tree — the `EmojiGridView` and its adapter
(and whatever cells were realized), the search `EditText` with its `TextWatcher`, the two buttons,
the group bar, the no-results view — reachable until the pane was opened again or the process died.
`isInitialized` also kept claiming a live pane after the pane was gone.

`cleanup()`, which releases exactly those references, had **no caller anywhere in the tree**: not
from the pane close, not from the IME teardown (`KeyboardReceiver.destroy()` released the dictation
controller and, since #133, the GIF grid — but not this).

## Why it matters

An IME process is long-lived by design, and the emoji pane is the most frequently opened pane
(😀 is one key press from every text field). Every open/close cycle inflated a full grid and then
left one behind, so the singleton always pinned a whole detached pane; closing the keyboard or
switching apps did not release it either. And the stale `isInitialized` is not only memory:
`onEmojiInserted()` re-enables search routing when it is true, so a late call could point key
routing at a search field that is no longer on screen.

## Fix

1. One release helper, `releasePaneViews()`: removes the text watcher, nulls all six view
   references, and clears `isInitialized`.
2. `onPaneClosed()` calls it — after the search reset it already did — so a close releases the pane
   it just closed.
3. `cleanup()` delegates to the same helper and additionally drops the callbacks that capture the
   receiver (`onCloseCallback`, `onBrowseCallback`) and the routing flag — for IME teardown.
4. `KeyboardReceiver.destroy()` calls `emojiSearchManager?.cleanup()` next to the dictation and GIF
   releases, so the IME teardown path actually reaches it.

`initialize()` was already re-binding every field and `onPaneOpened()` is guarded by
`isInitialized`, so releasing on close cannot break the next open — both are pinned below.

## Guard

`src/test/kotlin/tribixbite/cleverkeys/EmojiPaneReleaseDriftTest.kt`:

| Test | Pins |
| --- | --- |
| `theReleaseDropsEveryViewTheManagerBinds` | all six fields nulled, watcher removed, `isInitialized = false` |
| `closingThePaneReleasesItsViews` | `onPaneClosed()` calls the release **and** still clears `searchActive` first |
| `theNextOpenRebindsEverythingTheCloseReleased` | `initialize()` re-binds every released field (`findViewById`), sets `isInitialized = true`, re-adds the watcher |
| `cleanupDelegatesInsteadOfKeepingASecondFieldList` | `cleanup()` delegates; it does not keep a second list of references to drift |
| `openingAPaneIsGuardedByInitialization` | `onPaneOpened()` refuses without a live pane |
| `imeTeardownCleansTheManagerUp` | `KeyboardReceiver.destroy()` calls `cleanup()` alongside the dictation and GIF releases |

Bodies are bounded at member indentation, so a nested block's `}` cannot truncate them, and comments
are stripped before matching.

## Not covered here

* `EmojiGridView`'s own deferred writes (`saveLastUsedRunnable`, the `EmojiCompat` init callback)
  are already detached-safe — the callback is unregistered in `onDetachedFromWindow` and the save
  runnable deliberately holds no view reference.
* The GIF pane's equivalent retention was #133 (the grid's loader and scope).
