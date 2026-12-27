# `Gif.isAvailable` was permanently `true` and read by nothing

**Date:** 2026-12-17
**Area:** GIF model (`gif/Gif.kt`, `gif/GifDatabase.kt`)
**Class:** dead model state — a field with no producer and no consumer, kept visible by a test

## What it was

```kotlin
data class Gif(
    …
    val packId: Int = 0,             // Pack this GIF belongs to (0 = default/core)
    val isAvailable: Boolean = true,  // Whether GIF data has been downloaded
    …
)
```

Nothing ever set it, and nothing ever read it:

* the only place a `Gif` is built in production is `GifDatabase.cursorToGif`, and it passes id,
  width, height, duration, file size, pack id and search text — **not** `isAvailable`;
* every other construction is a `.copy(categories = …)` of that row;
* the schema has no `is_available` column (`grep is_available src/main` → nothing), so nothing could
  have produced a non-default value even after this app gained a network permission.

So the field was `true` for every GIF that ever existed in this app, and no code path branched on
it. The only thing that kept it visible was `GifTest`, which asserted the default
(`assertThat(gif.isAvailable).isTrue()`) and that the constructor accepted `false`.

## Why it matters

It is a trap with a specific shape. The obvious way to implement "don't show tiles whose media is
missing" — or to fix the blank-tile cases this hunt keeps finding — is to filter on
`!gif.isAvailable`. That filter compiles, reads naturally against the comment, and **never filters
anything**, because the flag is constant `true`. The same shape as ARC-097, where dead plumbing was
described by its own KDoc as *the* production mechanism.

The app's real answer to that question is on disk: `GifAssetManager.hasThumbnail(gif)` and
`hasFullAnimation(gif)` (and, for a tap, `GifInsertPolicy` with `hasLocalMedia`).

## What was done

* Deleted the field from the data class.
* Removed its two assertions and its constructor argument from `GifTest`.
* Left a TOMBSTONE in `Gif`'s KDoc: what it was, why it could only ever be `true`, that only a test
  kept it visible, and what to use instead. This is the record that stops someone "restoring" it
  when they need a media-presence answer.

No migration: there is no column, so removing the field cannot desynchronise the schema, and every
`Gif(...)` construction in the tree uses named arguments (verified), so no positional argument
shifts.

## Guard

A new case in `DeadPlumbingDriftTest` — `the dead Gif isAvailable field is gone` — scans
**executable** lines of the `gif` package for `\bisAvailable\b`. The name is legitimate elsewhere
(`ThemeProvider.isAvailable`, `LanguageAvailability.isAvailable`,
`LayoutThemeBinding`'s parameter), so the scan is scoped to the package that held the dead field;
comment-only lines are exempt, which lets the tombstone name it.

## Not covered here

* A genuine "media missing" flag is a different feature: it would need a producer (an import-time
  or lazily-computed check) and a consumer that hides or repairs the tile — and the pack-import
  integrity work (`#146`, E-11) exists to make such a state rare in the first place.
