# Every GIF tile paint did a filesystem stat on the main thread

**Date:** 2026-12-17
**Area:** GIF panel (`gif/GifGridView.kt`)
**Class:** blocking I/O on the UI thread, once per item

## What the code did

`GifViewHolder.bind()` — the RecyclerView bind, i.e. main thread — checked the filesystem before
issuing its image request:

```kotlin
fun bind(gif: Gif) {
    val thumbFile = File(context.filesDir, gif.getThumbnailPath())

    if (thumbFile.exists()) {
        imageLoader.enqueue(ImageRequest.Builder(context)…build())
    } else {
        imageView.setImageDrawable(null)
    }
}
```

`File.exists()` is a blocking `stat(2)`. This line runs **once per bound tile**:

* a page is `ITEMS_PER_PAGE` = 100 tiles, so one page paint issued 100 stats;
* every scroll-in binds more;
* `notifyDataSetChanged` — fired by every category tap, every page step, every search result, and
  by `#135`'s pack-change refresh — re-binds the visible holders, so each of those is another 100.

On warm storage a stat is microseconds, but on a cold page cache (first open after boot, an IME
process that has just been started, a busy device) it is a real disk round trip, and they are
serialized inside the frame that is meant to put the pane on screen. This is the IME: the process
where jank is felt while the user is trying to type.

The check bought nothing that Coil does not already do better — Coil's file fetcher runs on the
loader's own IO dispatcher and simply fails for a missing file. What the check *was* load-bearing
for is subtler: `notifyDataSetChanged` re-binds a holder **in place**, so without clearing the
drawable a tile whose thumbnail is missing would keep showing the previous GIF's bitmap. (The
recycled-holder case was already handled by `onViewRecycled`.)

## Fix

* Drop the `exists()` check; hand the `File` to Coil directly.
* Clear the target **before** enqueueing, so a re-bound-in-place holder never keeps a stale bitmap —
  covering both the "thumbnail missing" and "request failed" cases, which is what the `else` branch
  did.

Net effect: the same visible behaviour, one frame's worth of blocking disk calls removed, and the
miss handled on Coil's IO thread.

## Guard

`src/test/kotlin/tribixbite/cleverkeys/gif/GifThumbnailBindDriftTest.kt` (a JVM test cannot host a
RecyclerView or a Coil loader, so the invariant is a source scan):

| Test | Pins |
| --- | --- |
| `bindingATileDoesNotTouchTheFilesystem` | no `exists()` / `length()` / `isFile` / `isDirectory` / `listFiles(` / `readBytes(` / `inputStream(` in `bind`; it still loads the real path through `imageLoader.enqueue` |
| `theTargetIsClearedBeforeTheRequest` | `setImageDrawable(null)` happens **before** the enqueue, not after |
| `recyclingStillClearsTheBitmap` | `onViewRecycled` keeps clearing |
| `noOtherGridPathStatsTheDisk` | the file contains no `exists()` at all, so the pattern cannot return elsewhere in the grid |

The member body is bounded at its own indentation (a nested block's brace is deeper and must not
truncate it), and comments are stripped before matching.

## Not covered here

* `KeyboardReceiver.insertGif()` also stats the full animation (`exists()` + `length()`) — but once
  per *tap*, not per tile per paint, and it decides between two very different insert paths, so it
  is not the same defect.
* The grid still allocates one `File` per bind. That is object allocation, not I/O, and Coil keys
  its memory cache on the path string.
