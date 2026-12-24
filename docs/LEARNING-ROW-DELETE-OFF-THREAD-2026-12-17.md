# The learning-data browse dialogs bumped their reload key from a background thread

*2026-12-17, follow-up to item 44 of the audit.*

## The defect

`Settings → Learning data` has two per-row browsers: *Browse phrases* (`LearnedPhraseBrowserDialog`)
and *Browse words* (`LearnedWordBrowserDialog`). Each row has a delete button. Both did this:

```kotlin
TextButton(onClick = {
    Thread {
        BigramStore.getInstance(context).removeBigram(row.language, row.word1, row.word2)
        TrigramStore.getInstance(context).removeContinuationsOf(row.language, row.word1, row.word2)
        loadKey++            // Compose state, written from a non-composition thread
    }.start()
})
```

`loadKey` is a `mutableIntStateOf` and the only thing that re-runs `LaunchedEffect(loadKey) { rows =
… }`. Compose observes a state write when it reaches the composition's dispatcher; a write performed
on an arbitrary `Thread` is not reliably seen, so the reload that should follow a per-row delete did
not always run. The row the user had just deleted stayed in the dialog — with its store entry
already gone — until the dialog was dismissed and reopened, and a second tap on it was a silent
no-op. The list therefore disagreed with the store for the lifetime of the dialog.

The same composable already knew better. The bulk paths two hundred lines above (*Forget phrases*,
*Forget words*) end their worker with `runOnUiThread { refreshKey++ }`, and every other state write
in the file happens on the main thread. The per-row deletes were the outlier.

## The fix

Both deletes now run in the dialog's own coroutine scope:

```kotlin
val scope = rememberCoroutineScope()
…
TextButton(onClick = {
    scope.launch {
        withContext(Dispatchers.IO) {
            BigramStore.getInstance(context).removeBigram(row.language, row.word1, row.word2)
            TrigramStore.getInstance(context).removeContinuationsOf(row.language, row.word1, row.word2)
        }
        loadKey++        // back on the composition's dispatcher
    }
})
```

Beyond fixing the visibility bug this drops two raw threads (unbounded, and not cancelled if the
dialog closes mid-delete) in favour of a scope tied to the dialog's lifetime, and matches the
`LaunchedEffect` + `Dispatchers.IO` shape the rows already load through.

The ARC-004 trigram cascade and the single reload key are unchanged: one delete still performs
exactly one reload.

## Guard

`LearningDataRowDeleteOffThreadTest` slices each dialog's body out of `LearningDataSection.kt` and
asserts, per dialog:

- no `Thread` at all — the shape of the bug;
- exactly one `scope.launch {`, one `rememberCoroutineScope()`, one `loadKey++`;
- the `loadKey++` sits after the `withContext(Dispatchers.IO)` block that performs the delete, i.e.
  the key is written once the delete has returned and on the composition dispatcher.

A fourth test keeps the neighbouring bulk clears honest (`runOnUiThread { refreshKey++ }` twice), and
a fifth pins the keyed reload (`LaunchedEffect(loadKey)` twice) plus both empty-state strings, so
deleting the last row still renders the empty message rather than a stale list.

Drift tests, in this repository's usual style for Compose code: they run with the project root as
CWD.
