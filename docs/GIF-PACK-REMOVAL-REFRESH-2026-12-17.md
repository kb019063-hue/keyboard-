# Removing a pack left its tiles on screen, still tappable

**Date:** 2026-12-17
**Area:** GIF panel (`gif/GifGridView.kt`, `gif/GifPackManager.kt`, new `gif/GifPackChangeSignal.kt`)
**Class:** stale state — a mutation in one surface never reached the live view

## What the code did

The GIF pane loads its tiles once, when it is opened:

```kotlin
loadJob = scope.launch { loadDefaultView(loadGate.begin()) }
```

Everything after that only ever *replaces* that list from a tap inside the pane — a category chip
(`setCategory`), a page step (`nextPage`/`previousPage`), a search keystroke. Nothing re-reads the
grid because of a change made outside it.

Pack removal lives on the same process's Settings side:

```
SettingsGifHandlers.performGifRemovePack   (IO)
  → GifPackManager.removePack
      → GifDatabase.removePack        — deletes memberships, orphaned gifs, category map, usage
      → GifAssetManager.removeThumbnails / removeFullGifs — deletes the files
```

No signal goes the other way. So with the GIF pane open on a category that belonged to the removed
pack:

* the tiles stayed in `gifList`, so they stayed on screen;
* their thumbnails had just been deleted, so they rendered blank;
* tapping one ran `insertGif` → `GifInsertPolicy.decide(hasLocalMedia = false, …)`, which lands on
  `COMMIT_URL_TEXT` (pastes a Giphy URL) or `NONE` ("GIF media unavailable") — for a tile the user
  can still see and tap, whose pack they just removed;
* `totalItems` still counted the deleted rows, so pagination kept offering pages that no longer
  existed.

The IME only *hides* its view while Settings is in front; `onStartInputView` does not reload the
pane, and neither `closeOpenPane()` nor the pane's own `init` runs again. So "come back to the text
field" is exactly when the user saw the orphaned tiles.

The mirror case was the same defect in the other direction: installing a pack while the grid was
open left it invisible until the pane was reopened.

## Fix

A new process-wide signal, `GifPackChangeSignal` — the mutation surface publishes, the live view
subscribes:

* **Publish** from every `GifPackManager` mutator: `removePack`, `removeAll`, and the success path of
  `importPackFromUri` (rolled-back imports do not publish — nothing changed).
* **Subscribe** in `GifGridManager.init`, released in `destroy()` (which #133 now actually calls), so
  a closed grid is not pinned by the signal.
* On publish the grid **re-reads what it is showing from page 1**:

  ```kotlin
  private fun refreshAfterPackChange() {
      scope.launch {                       // publish arrives on Settings' IO thread
          currentPage = 0
          if (currentSearchQuery.isNotBlank()) search(currentSearchQuery)
          else setCategory(currentCategory)
      }
  }
  ```

  Both entry points refresh `totalItems` as they reload — a removal shrinks the result set, and a
  stale count is what leaves pagination offering a page past the end. The hop onto `scope` is not
  cosmetic: the publish comes from `Dispatchers.IO`, and every piece of grid state (including
  `GifGridLoadGate`, which #131 documents as main-thread-confined) is main-confined.

Signal semantics, each pinned by a test:

| Behaviour | Why it matters here |
| --- | --- |
| publish over a **snapshot** | a grid closing (unsubscribing) mid-publish must not skip a still-open one |
| a throwing listener is **isolated and counted** | one broken consumer must not abort a pack removal after its DB write but before file cleanup; the count is returned so `GifPackManager` can log it instead of losing it |
| the unregister handle is **idempotent** and drops *every* registration of that callback | a double subscribe cannot leave a permanently-firing grid |
| no Android types | `android.util.Log` is a throwing stub under the pure-JVM runner, so the object stays log-free and the publisher logs |

## Guard

`src/test/kotlin/tribixbite/cleverkeys/gif/GifPackChangeSignalTest.kt` — 8 behaviour tests on the
signal (empty publish, one call per publish, idempotent unsubscribe, unsubscribe leaves siblings,
all registrations of a callback dropped, snapshot during publish, throwing listener isolated, reset)
plus 2 drift tests on the wiring:

* `everyPackMutatorPublishesTheChange` — `removePack`, `removeAll` and `importPackFromUri` each call
  `publishPackChange`, and that helper really calls `GifPackChangeSignal.publish()`.
* `theLiveGridSubscribesAndReleasesTheSubscription` — the grid subscribes in `init`, the refresh
  hops onto `scope`, resets the page and re-uses the real `search`/`setCategory` paths, and
  `destroy()` releases the subscription **before** cancelling the scope.

Comments are stripped before matching, so a documented call cannot satisfy a code assertion.

## Not covered here

* The tap itself is still not revalidated against the database at insert time; the refresh closes
  the window rather than eliminating it (a tap between removal and the reload still lands on the
  `GifInsertPolicy` fallback, which does report "GIF media unavailable").
* Categories that only existed in a removed pack stay in the category bar (the bar is static).
