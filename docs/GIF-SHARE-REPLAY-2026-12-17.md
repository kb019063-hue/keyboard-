# A shared GIF pack was imported again on every configuration change

*2026-12-17, item 43 of the audit.*

## What happened

`SettingsActivity` is a share target for GIF packs: two `ACTION_SEND` filters and one `ACTION_VIEW`
filter, all for `application/zip` (`Gif pack share intent handling`). The handler is:

```kotlin
internal fun SettingsActivity.handleGifPackShareIntent(intent: Intent?) {
    val uri = when (intent.action) {
        Intent.ACTION_SEND -> intent.getParcelableExtra(Intent.EXTRA_STREAM)
        Intent.ACTION_VIEW -> intent.data
        else -> null
    }
    if (uri != null) performGifPackImport(uri)   // imports, no confirmation
}
```

and `onCreate` called it **unconditionally**. `onCreate` runs again after every configuration
change — rotation, dark mode, font size, split screen, display size — and Android re-delivers the
**same creation intent**. So every one of those re-ran `performGifPackImport` on the ZIP the user
had shared once:

- an installed pack re-opened the *"already installed — replace?"* dialog after each rotation, for
  as long as the screen stayed open;
- a rotation during a running import started a **second concurrent import** of the same file
  (`gifImportInProgress` is set inside the import for rendering, and never checked before starting
  another);
- the ZIP was re-read from its content URI each time, so the cost landed on the settings screen
  that was only being rotated.

`savedInstanceState` was never read anywhere in the activity, so nothing distinguished "the user
shared a pack" from "the system rebuilt this screen".

## The fix

`GifPackShareAction` (new, pure — beside `GifImportStatus` in `SettingsGifHandlers.kt`) answers the
only question the activity needs:

```kotlin
fun mayConsume(isRecreated: Boolean, action: String?): Boolean = !isRecreated && isPackShare(action)
```

`onCreate` now guards the call with it, so a share is consumed once, on a fresh creation. The
**live path is untouched**: a share that arrives while the settings screen is already open still
goes through `onNewIntent`, which is exactly where the system delivers it.

## Guard

`GifPackShareActionTest` pins the table (`SEND`/`VIEW` on a fresh start = consume; the same on a
re-created activity = do not; `MAIN`/none = not a share) and both ends of the wiring: `onCreate`
must ask the policy before calling the handler (the assertion is the guarded statement itself, with
whitespace normalised), and `onNewIntent` must still handle a live share.
