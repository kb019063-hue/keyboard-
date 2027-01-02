# "Stored" now means the row exists (2026-12-17, round 91)

Round 90 made the swipe capture refuse an unstorable trace *before* it claimed anything. This round
finishes the sentence: the remaining way a claim could be untrue was the write itself.

## The hole

`SwipeMLDataStore.storeSwipeData` queues its insert. Until now it had no way to say what happened,
so every caller could report at most *"handed over"* — `MLDataCollector` returned `true`,
`SuggestionHandler` stored that as `storedGlobally`, and the Swipe Playground used it to decide
whether to write its own row:

```kotlin
if (!storedGlobally && swipeData != null) { …store an own row… }
storedAs = if (storedGlobally) STORED_GLOBAL else STORED_PLAYGROUND
```

An insert that failed on the executor (disk full, a database error, a duplicate trace id) was
logged there and nothing else. The playground had already been told "the global path took this one",
so it skipped its own row: **the swipe was recorded nowhere and the panel said it had been stored**.
Same shape as the last two rounds, one layer lower: the claim outran the work.

## The fix: an outcome, from the only place that knows

`storeSwipeData(data, onResult)`. `onResult` is `true` when the insert committed and `false` when the
row was refused — invalid, a duplicate trace id, or the insert threw. It runs on the store's writer
thread (or immediately, on the caller's thread, for a row refused before queueing), so callers post
UI work. A throwing callback is logged and swallowed: it must not be able to kill the serialized
writer that every later insert queues behind.

`MLDataCollector.collectAndStoreSwipeData` passes the callback straight through — it does not wrap,
soften or invent an outcome — and its own `Boolean` keeps the meaning round 90 gave it: *handed to
the store*. The trace id is still handed out synchronously, because it is the row's identity, not a
report that the row exists.

`SuggestionHandler` now names the difference:

```kotlin
val handedToStore = mlDataCollector.collectAndStoreSwipeData(…, onStored = { storedTraceId = it },
    onResult = { stored -> mainHandler.post { if (debugMode && !passwordField)
        PlaygroundTraceRecorder.recordAndBroadcast(…, storedGlobally = stored) } })
if (!handedToStore && debugMode && !passwordField) { …recorder with storedGlobally = false… }
```

So the playground's duplicate-avoidance now follows the row that exists. When the global insert
fails, the playground writes its own row and the panel says `STORED_PLAYGROUND`; when it succeeds,
the panel says `STORED_GLOBAL` and no second row is written. The not-handed-over path (no capture,
not a swipe, password field) is unchanged and still synchronous.

Cost on the swipe path: one `Handler.post` per captured swipe, and only when the playground is on.

## What this still does not claim

- **`PlaygroundTraceRecorder` itself** still writes its own row and reports `STORED_PLAYGROUND`
  immediately after handing it over — the same optimism, one layer down, in a debug-only session.
  Making that one truthful means deferring its broadcast too; its tests drive the recorder
  synchronously, so it is a change of its own.
- The write can still fail *after* a `true`, if the app is killed between the commit and the
  callback. Nothing synchronous can close that window; the callback closes the one that matters —
  the write that is refused.
- No device measurement: this round buys no frames. It buys the truth about a row.

## Tests

- `MLDataCollectionToggleTest` (existing, mock runner): a store that never answers leaves the
  caller's outcome unclaimed — the collector cannot invent one, and its return value still means
  only "handed over".
- `MlCaptureClaimTest` (existing, `pureTestClasses`) gains two source pins: the store's outcome is
  the only truthful report (`notifyStored(onResult, false)` before queueing, `stored = true` only
  inside `if (rowId != -1L)`, reported after the write, callback failures swallowed), the collector
  forwards the callback unchanged (`storeSwipeData(mlData, onResult)`), and the playground is called
  from the outcome on the main thread with `storedGlobally = stored`, the synchronous call being the
  not-handed-over case with `storedGlobally = false`.
- Existing store mocks across `MLDataCollectionToggleTest`, `PlaygroundRecordingScopeTest`,
  `SwipeMLRelabelStoreTest`, `SwipeCorrectionOfferTest`, `LearningFunnelBookkeepingTest` were moved
  to the new arity rather than left matching a call that no longer happens — a `verify` on the old
  shape would have passed while proving nothing.

## Verification

- `scripts/ci/offline/typecheck.sh --tests`: `OK -- no diagnostic that is new to its file`.
- CI: green; counts in the PR.
