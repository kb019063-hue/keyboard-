# Emoji tap: bounds guard before indexing (2026-12-17, round 75)

## The pick, and why it was ruled out

The round was picked as "GIF pack queries block the UI thread": `GifPackManager.getInstalledPacks()`
(SQLite index query), `GifPackManager.getTotalStorageUsed()` → `GifAssetManager.getTotalStorageUsed()`
(`walkTopDown()` over the whole `gifs/` tree, two syscalls per file, hundreds of thousands of files
for a full pack) and `GifDatabase.getTotalGifCount()` are all non-suspend members.

Audited every caller before touching anything:

| member | callers | thread |
| --- | --- | --- |
| `GifPackManager.getInstalledPacks()` | `SettingsGifHandlers.refreshInstalledGifPacks()` | `withContext(Dispatchers.IO)` |
| `GifPackManager.getTotalStorageUsed()` | `SettingsGifHandlers.refreshInstalledGifPacks()` | `withContext(Dispatchers.IO)` |
| `GifDatabase.getTotalGifCount()` | `GifPackManager.removePack()` | already inside that method's IO block |
| `GifDatabase.getInstalledPacks()` | `GifPackManager.importPack()` | inside its own IO block |
| `GifAssetManager.getThumbnailCount()` / `getCachedCount()` | none outside `gif/` | — |

**No main-thread caller exists.** The single UI entry point is a `lifecycleScope.launch` that puts
both reads inside `withContext(Dispatchers.IO)` and even carries a comment explaining the walk's cost
— it is round 21's fix, still in place. The claim is dead; nothing shipped for it.

## What the sweep did find

`EmojiGridView.onItemClick` indexed `emojiArray[pos]` with **no bounds check**:

```kotlin
override fun onItemClick(parent: AdapterView<*>?, v: View, pos: Int, id: Long) {
    val config = Config.globalConfig()
    val emoji = emojiArray[pos]        // ← threw on a stale position
```

The long-press handler **directly below it has always guarded**:

```kotlin
override fun onItemLongClick(parent: AdapterView<*>?, view: View?, pos: Int, id: Long): Boolean {
    if (pos < 0 || pos >= emojiArray.size || view == null) return false
```

`pos` is not a property of the emoji list — it is the position the `AdapterView` resolved for a
gesture, and the list can shrink between the `DOWN` that starts the gesture and the `UP` that
delivers the click:

* the EmojiCompat settle pass posts a `refilter()`, which calls `populate()` with a **new** group
  (recents pruned, search results re-filtered by glyph support — often fewer cells);
* a search landing replaces a 200-cell group with a handful of hits.

The tap then reached `emojiArray[150]` on a 3-element list. That throws `IndexOutOfBoundsException`
out of the click handler — through `AdapterView.performItemClick` and the input dispatch — on the
IME's main thread, where nothing catches it: the keyboard process dies and is restarted under the
user, mid-sentence. It also ran `Config.globalConfig()` and the recents re-rank first, so a stale tap
could reorder history before failing.

## The fix

The long-press guard, moved to the top of the tap handler:

```kotlin
if (pos < 0 || pos >= emojiArray.size) return

val config = Config.globalConfig()
val emoji = emojiArray[pos]
```

Nothing else runs for a stale tap: no config lookup, no key event to the app, no recents re-rank,
no scheduled write. Both handlers now refuse the same positions the same way.

## Guard test

`EmojiTapBoundsDriftTest` (pure JVM, registered in `pureTestClasses`) — a live `GridView` cannot be
driven from a JVM test, so the wiring is pinned by source scan:

1. the tap's guard exists, and precedes `emojiArray[pos]`, `Config.globalConfig()`,
   `EmojiRecentsPolicy.nextRank(`, `searchManager?.onEmojiSelected()` and `scheduleSaveLastUsed()`;
2. the long-press handler keeps its full guard (`pos < 0 || pos >= emojiArray.size || view == null`
   → `return false`) and its ordering;
3. exactly two `emojiArray[pos]` sites exist in the file, each guarded, and no alternative index
   form (`get(pos)` / `elementAt(pos)`) has appeared.

Every assertion was replayed against the real source before pushing (comment-stripped, order
assertions on real offsets).

## Files

* `src/main/kotlin/tribixbite/cleverkeys/emoji/EmojiGridView.kt` — guard added to `onItemClick`.
* `src/test/kotlin/tribixbite/cleverkeys/EmojiTapBoundsDriftTest.kt` — new.
* `build.gradle` — test registered in `pureTestClasses` (564 declared / 564 registered).

## Not done, deliberately

* `getTotalGifCount()` stays non-suspend: its only caller is already off the main thread, and adding
  `suspend` would ripple through `removePack`'s publish-then-reclaim sequence for no user-visible gain.
* `has_full_gif=1` written for every row of a pack that ships any animation (`GifDatabase.importPack`)
  remains open — main has since grown a `GifPackReplacementBackup` path in that area, so it needs a
  fresh look rather than a drive-by change.
