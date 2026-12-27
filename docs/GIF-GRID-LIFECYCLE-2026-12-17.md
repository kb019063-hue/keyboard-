# The GIF grid was never destroyed — one leaked image loader per pane visit

**Date:** 2026-12-17
**Area:** GIF panel (`gif/GifGridView.kt`, `KeyboardReceiver.kt`)
**Class:** resource leak / lifetime bug (not a load race — that was #131)

## What the code did

`KeyboardReceiver` builds the GIF grid per visit, inside the `SWITCH_GIF` branch:

```kotlin
val gifGrid = recyclerView?.let { GifGridManager(context, it, gifColumns) }
```

The value is a **local**: nothing keeps it, and nothing calls `GifGridManager.destroy()`.
A grep for `.destroy()` across the tree found three call sites — the dictation controller
(twice) and `_receiver!!.destroy()` — and none of them touched the grid.

Each `GifGridManager` owns:

* a `CoroutineScope(Dispatchers.Main + SupervisorJob() + crashGuard)` — its load, search and
  pagination jobs, and
* a Coil `ImageLoader` built with `MemoryCache` capped at **32 MB**, plus the loader's own
  dispatcher and threads.

Both are released only by `destroy()`:

```kotlin
fun destroy() {
    scope.cancel()
    imageLoader.shutdown()
}
```

`destroy()` was dead code. The pane's teardown paths —
`closeCurrentPaneRoutingState()` (the ✕ button, a GIF tap, another pane evicting the grid,
`closeOpenPane()`), and `KeyboardReceiver.destroy()` when the IME goes away — only dropped the
reference. The local's listeners die with the removed view, so the grid *object* becomes garbage,
but the loader's cache/threads and any coroutine still mid-flight (a query already inside
`GifDatabase`'s `withContext(Dispatchers.IO)`, a `delay` in the search debounce) are not covered by
that: nothing cancels them, and the shutdown the class already implemented for this purpose never
ran.

## Why it matters

An IME process is deliberately long-lived: the system keeps the keyboard resident and holds it to a
much tighter memory budget than a foreground app — the same reason this class caps its own cache at
32 MB instead of Coil's default ~25 % of RAM. A user browses stickers in short bursts: open the pane,
tap a GIF, close it, repeat. Every one of those visits built a new loader. The cache the class took
pains to bound was bounded *per visit*, and the visits were never released — the opposite of the
intent, in the process where an OOM is most likely to be blamed on the keyboard and where the
keyboard is the thing the user is typing into when it happens.

It is not only memory: an in-flight grid load can still call `adapter.notifyDataSetChanged()` /
`scrollToPosition(0)` / `notifyPagination()` on a `RecyclerView` that was detached several visits
ago (the `#131` gate makes the *newest* load win, but a load whose pane just closed is still
"current" as far as the gate knows).

## Fix

1. **Own the grid.** `KeyboardReceiver` keeps `private var gifGridManager: GifGridManager?` and
   assigns it where the grid is constructed.
2. **Release it on every teardown.** A single idempotent helper:

   ```kotlin
   private fun releaseGifGrid() {
       val grid = gifGridManager ?: return
       gifGridManager = null
       grid.destroy()
   }
   ```

   called from `closeCurrentPaneRoutingState()` (covers the ✕, a GIF tap, a pane switch, any other
   opener evicting the pane, and `closeOpenPane()`), from `KeyboardReceiver.destroy()` (IME
   teardown), and immediately before a new grid replaces an old one.
3. **Do not lose the usage write.** On tap, the grid recorded usage and *then* delivered the GIF:

   ```kotlin
   scope.launch { database.recordGifUsage(gif.id) }
   onGifSelected?.invoke(gif)          // closes the pane → destroy() → scope.cancel()
   ```

   With the grid now actually destroyed, that close happens in the same frame as the tap and would
   have cancelled the write — and the Recently-used ordering (the default view, and what
   `loadDefaultView` falls back from) is exactly what the write feeds. The write now runs on a
   companion-level `usageWriteScope` (`SupervisorJob + Dispatchers.IO`) that belongs to no view,
   carrying its **own** `CoroutineExceptionHandler`: the file already documents that an unguarded
   root-coroutine exception kills the IME process (`recordGifUsage`'s upsert did exactly that on API
   24–28), so detaching the write from the grid must not detach the guard.

## Guard

`src/test/kotlin/tribixbite/cleverkeys/gif/GifGridLifecycleDriftTest.kt` — 8 assertions over the two
files (a JVM test cannot hold a live Coil loader or a detached `RecyclerView`, so this pins the
structure that makes the leak impossible):

| Test | Pins |
| --- | --- |
| `destroyStillReleasesTheScopeAndTheLoader` | `destroy()` still cancels the scope and shuts the loader down |
| `theReceiverOwnsTheLiveGridInAField` | the grid is retained, not a dying local |
| `creatingAGridAssignsTheFieldRightAfterConstruction` | the field is set at construction, not later |
| `releasingTheGridDestroysItAndClearsTheField` | the helper calls `destroy()` and clears the field (idempotence) |
| `everyPaneTeardownReleasesTheGrid` | both teardown paths (`closeCurrentPaneRoutingState`, `destroy`) release |
| `aRepeatedOpenReleasesThePreviousGridFirst` | a second `SWITCH_GIF` without a close cannot leak one |
| `theTapPathUsageWriteDoesNotRideTheGridScope` | the write is not on the cancelled scope |
| `theDetachedWriteScopeKeepsACrashGuard` | the detached scope keeps an exception handler |

Comments are stripped before matching, so a documented call cannot satisfy a code assertion.

## Not covered here

* Removing a pack while its grid is open still leaves the deleted pack's tiles on screen until the
  pane is reopened — a separate defect (tiles whose files are already gone stay tappable).
* The emoji pane's search manager is a service-lifetime singleton by design and is out of scope.
