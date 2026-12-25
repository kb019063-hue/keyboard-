# The clipboard tag panel scanned both tag tables on the UI thread, once per chip tap

*2026-12-17, item 44 of the audit (main-thread database work).*

## The defect

`ClipboardTagPanel.populate` builds the tag panel for one pinned or todo entry. Everything it did
ran on the IME's main thread, and its chip-render helper began with a database scan:

```kotlin
fun refreshChips() {
    val allTags = when (tab) {
        ClipboardTab.PINNED -> service.getAllPinnedTags()
        ClipboardTab.TODOS -> service.getAllTodoTags()
        else -> emptySet()
    }
    val unusedTags = allTags - currentTags.toSet()
    …
}
```

`getAllPinnedTags()` / `getAllTodoTags()` are `SELECT tags FROM <table>` plus a JSON parse per row
(`PinnedEntry.tagsFromJson`), so the cost grows with the number of pinned entries, not with the number
of tags. `refreshChips()` was called:

- once from `populate()`, itself called from `ClipboardManager.showTagPanel` on the main thread as
  the user taps an entry, and
- again after **every** chip deletion, every suggestion tap, and every Add.

So the keyboard's UI thread did a full-table read and a per-row JSON parse for each tag interaction.
On an IME a blocked main thread is a blocked keyboard: input events queue behind it, and the tag
panel is used precisely while typing.

## The fix

The scan is kept but run **once per panel open**, on IO:

```kotlin
private val loadScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
private var tagLoadJob: Job? = null
…
renderChips()                       // current tags render immediately from entry.tags
tagLoadJob?.cancel()                // a late result must not paint another entry's panel
tagLoadJob = loadScope.launch {
    val known = withContext(Dispatchers.IO) {
        when (tab) { PINNED -> service.getAllPinnedTags(); TODOS -> service.getAllTodoTags(); else -> emptySet() }
    }
    knownTags = known; tagsLoaded = true; renderChips()
}
```

`renderChips()` is now pure view work over `currentTags` (from the entry) and `knownTags` (from the
finishing scan). The add handlers extend `knownTags` in memory, so suggestions stay correct without a
re-query; before the scan lands the suggestion section stays hidden rather than claiming the tag list
is empty.

Two deliberate choices:

- `Dispatchers.Main.immediate` in the scope, so code after `withContext(Dispatchers.IO)` is already on
  the UI thread and `renderChips()` never touches views from a worker.
- the previous job is cancelled on re-open. Without that, opening the panel for entry A, closing and
  opening it for entry B could land A's scan after B's panel was built and paint A's tags onto B.

## Guard

`ClipboardTagPanelOffThreadTest` slices the synchronous render path out of `ClipboardTagDialog.kt`
and asserts:

- neither `getAllPinnedTags` nor `getAllTodoTags` appears anywhere in that path (the shape of the bug);
- the chips are driven from `knownTags - currentTags.toSet()`;
- each scan is called exactly once in the file, inside `withContext(Dispatchers.IO)` under
  `loadScope.launch`, after `tagLoadJob?.cancel()`, with the result published as `knownTags = known`
  and a re-render — under a `Main.immediate` scope;
- adding a tag extends the in-memory set in both add paths.

Drift test, in this repository's usual style for Android-side code: it runs with the project root as
CWD.
