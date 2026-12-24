# Two GIF pack imports could run at once

*2026-12-17, item 43 of the audit.*

The rotation replay of the share intent (round 15, #11 — "Rotating Settings after sharing a GIF
pack to it started the same import again") was found independently here and then dropped when this
branch merged `origin/main`, where it was already fixed. This is what remained after merging.

## The defect

`performGifPackImport` set `gifImportInProgress = true` and **never read it**. The only reader was
`GifPanelSection`, which disables its own Import button — so that one entry point was guarded by the
UI and nothing else was.

The **share** entry points are not the section's button: `handleGifPackShareIntent` is called from
`onCreate` (a fresh share) and `onNewIntent` (a share arriving while the screen is open), and it
called `performGifPackImport` unconditionally. Share a second pack while the first is still
unpacking and a second run starts over the same packs directory:

- step 5 of `GifPackManager.importPackFromUri` **removes an installed pack before copying the new
  one** (the same step round 16 made space-safe), so an interleaved pair can leave neither;
- the first run's `finally` clears `gifImportInProgress` under the second, which re-enables the
  section's Import button — a third start while two are running;
- `gifImportStatus` shows whichever run finished last, next to a toast for the other.

## The fix

A single-flight guard at the top of `performGifPackImport`, before the flag is set:

```kotlin
if (gifImportInProgress) {
    android.util.Log.w(SettingsActivity.TAG, "GIF pack import already running; ignoring $uri")
    return
}
gifImportInProgress = true
```

The second share is dropped and logged rather than raced; the status line still says "importing",
and the user can share again when the first run reports. The replace path is unaffected: the
"already installed — replace?" dialog is answered after the first run's `finally`, so the flag is
clear by then.

## Guard

`GifImportSingleFlightTest` keeps the guard where it has to be: in `performGifPackImport`, **before**
`gifImportInProgress = true` (a guard after it could never fire), as the only assignment of that
flag, with the `finally` reset still in place, and with the share handler going through the guarded
function rather than calling `importPackFromUri` itself.
