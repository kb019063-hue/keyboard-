# Dead GIF animation-cache plumbing that read like a live download path

**Date:** 2026-12-17
**Area:** GIF panel (`gif/GifAssetManager.kt`, `gif/Gif.kt`)
**Class:** dead plumbing (the repo's ARC-084/ARC-085/ARC-099 family), plus the docs that kept it
looking alive

## What the code had

Three public members of the GIF model had **zero callers**, in production and in every test:

```kotlin
// GifAssetManager
suspend fun cacheFullAnimation(gif: Gif, data: ByteArray): Boolean   // "Save a downloaded animation"
suspend fun cacheFullAnimation(gif: Gif, input: InputStream): Boolean

// Gif
fun getCacheFile(context: Context, gif: Gif): File                    // "Used when GIFs need to be
                                                                     //  shared via FileProvider"
```

and they were not merely unused — they described a capability the app does not have:

* **Nothing fetches an animation on demand.** `gifs/full/` is written by exactly one place, the pack
  import (`importFullGifs`), because packs ship their animations. A tap hands `insertGif` the
  imported file directly.
* **Nothing shares through a cache-dir copy.** `commitGifMedia`/`copyGifMediaToClipboard` and the
  long-press "Copy GIF" all give FileProvider the imported file under `filesDir/gifs/full/`.
  `getCacheFile` would have created `cacheDir/gifs/` — a directory nothing evicts, while
  `clearAll()` (the "Clear everything" path) clears `filesDir/gifs` and `gif_packs` only. So had it
  ever been wired, it would have leaked one file per shared GIF forever.

The surrounding docs made the dead surface look live: the `Gif` header said the full animation is
"downloaded on-demand", the asset-manager header said "cached on use", and `openThumbnail` promised
"null if thumbnail not downloaded yet". All three described a network cache that was never built,
in a file whose real behaviour is "everything comes from a pack you imported".

This is the same shape as the audit's ARC-084/085/099 findings: reachable-by-linker,
unreachable-by-execution, and invisible to the compiler because the class is behind a blanket
`-keep`.

## What was done

* Deleted both `cacheFullAnimation` overloads and `getCacheFile`.
* Left a TOMBSTONE comment in each place — the repo's convention (`DeadPlumbingDriftTest`): say what
  was there, why it was dead, and what a real implementation would have to own.
* Corrected the three doc claims ("imported from the pack" / "has not been imported"), so the
  remaining code stops advertising a download path.
* Kept `Gif.fileName`: it *is* referenced (by `GifTest`, which pins the `%06d.webp` naming the pack
  pipeline writes), it is a pure derived accessor, and it is the canonical spelling of that name.
* Retargeted the one test that had been pinning the deleted function:
  `AtomicFileWriteTest.theAnimationCacheIsAllOrNothing` counted two `AtomicFileWrite.write(file)`
  calls inside `cacheFullAnimation`. The invariant it existed for — *no GIF file write bypasses the
  all-or-nothing helper* — is about writers, not about that function, so it is now
  `noGifFileWriterBypassesTheHelper`: `GifAssetManager` still uses `AtomicFileWrite.write(`, and has
  no `FileOutputStream(` and no `copyTo(destFile, overwrite = true)` (the truncate-then-copy shape
  round 24 removed).

## Guard

A new case in `src/test/kotlin/tribixbite/cleverkeys/DeadPlumbingDriftTest.kt`
(`the dead GIF animation-cache surface is gone`) scans every executable line of `src/main/kotlin`
for `cacheFullAnimation` or `getCacheFile`. Comment-only lines are exempt — that is what lets the
tombstones name the deleted symbols while a real re-introduction (an executable line) fails the
test. The assertion message says why it must not come back: without a fetch path the functions can
only be dead again.

## Not covered here

* `Gif.isAvailable` is a model field with a comment ("Whether GIF data has been downloaded") that
  nothing reads and nothing sets — the same shape one level down. It is part of the data class the
  pack-import pipeline constructs, so removing it is a model change rather than plumbing cleanup.
* `cacheDir/gif_pack_import_*` is correctly removed in `importPackFromUri`'s `finally`.
