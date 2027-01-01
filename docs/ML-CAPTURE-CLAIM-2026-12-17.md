# The swipe capture: the write was already off the main thread; the claim was not earned (2026-12-17, round 90)

Round 90 was picked from a line I wrote in round 89's document: *"`MLDataCollector
.collectAndStoreSwipeData` is called from the same main-thread commit path and does a synchronous
`SwipeMLDataStore.storeSwipeData` (SQLite insert) plus a throttled retention sweep."*

I checked it before building on it. **That sentence is wrong**, and correcting it is the first
result of this round.

## The premise, corrected

- `SwipeMLDataStore.storeSwipeData` queues the insert on the store's own single-threaded executor
  (`_executor.execute { … }`), and the validity check runs *inside* that queued work.
- `storeSwipeDataBatch` and `relabelSwipe` queue the same way, and `performRetentionCleanup` — the
  "throttled retention sweep" — only *schedules* the deletes; the DELETEs run on the executor too.
- `MLDataCollector.maybePerformRetentionCleanup` therefore costs a SharedPreferences read at most
  once a day, not a delete.
- The store's one synchronous write API left, `clearAllData()`, is called from the settings screen
  under `withContext(Dispatchers.IO)`.

So the swipe commit does **not** wait for SQLite. The main-thread cost of the capture is the trace
copy (`SwipeMLData.copyWith` — tens of small objects), which is not a frame. Round 89's document has
been corrected: see the dated note at its end.

`MlCaptureClaimTest` now pins all of that: the four writers must keep queueing on `_executor`, and
the settings path must keep `clearAllData()` off the main thread, so a future edit that moves a
write back onto the caller's thread fails a test instead of quietly costing frames.

## The defect the examination did find

`collectAndStoreSwipeData` returned `true` — and handed the row's trace id to its caller — **before**
the store had decided whether the trace was storable at all:

```kotlin
val mlData = currentSwipeData.copyWith(cleanWord, "user_selection")
mlDataStore.storeSwipeData(mlData)   // queues; refuses !isValid() inside the executor
onStored?.invoke(mlData.traceId)     // …claimed anyway
return true
```

`SwipeMLData.isValid()` needs at least two trace points and two registered keys, a non-empty word
and normalized coordinates. A short flick that the swipe pipeline still treats as a swipe can fail
that, and the refusal is invisible here: it happens later, on the store's thread, and only logs.

Two callers believed the answer:

- **the Swipe Playground** — `PlaygroundTraceRecorder.recordAndBroadcast(…, storedGlobally)` skips
  its own recording when the global path says it stored this swipe. With a false claim, the swipe was
  recorded **nowhere**, and the panel showed nothing, while the settings screen said collection was
  on;
- **the swipe-correction relabel** — the trace id is kept so a later correction relabels exactly that
  row; for a row that never existed the relabel is a documented no-op, so this one cost nothing but
  was equally untrue.

This is the round-81 shape again: a claim that the work happened, made before the work could fail.

## The fix

The collector decides validity itself, before it claims anything, and keeps the store's own check as
defence in depth (the store is a public API with other callers):

```kotlin
if (!mlData.isValid()) { …log if verbose…; return false }
mlDataStore.storeSwipeData(mlData)
onStored?.invoke(mlData.traceId)
```

An unstorable trace now: touches no store, hands out no trace id, returns `false`, and therefore lets
the Playground record the swipe on its own terms. The KDoc's `@return` now says what the value means
— *handed to the store* — and states the remaining honest limit: the insert itself is asynchronous
and can still fail there (logged), which no synchronous return value can promise.

## What this does not claim

- Nothing about the owner's "laggy": the capture was never on the frame path. This round removes a
  false claim, not a stall.
- A write that fails on the executor is still only logged. Making `storedGlobally` mean "the row
  exists" would need the store to report completion, which moves the Playground's decision into a
  callback — a separate change with its own ordering questions.

## Tests

- `MLDataCollectionToggleTest` (existing, mock runner) gains two cases: an unstorable trace is not
  claimed as stored (returns `false`, hands out no trace id, touches no store), and a storable one is
  still claimed normally — the guard must not swallow the common case.
- `MlCaptureClaimTest` (new, `pureTestClasses`): the store's writers stay on its executor; the
  settings clear stays off the main thread; validity is decided before the store call *and* before
  the trace id is handed out, and the refusal is a `return false`; the store still validates; the
  handler asks the collector before it tells the Playground.

## Verification

- `scripts/ci/offline/typecheck.sh --tests`: no new diagnostics.
- Drift assertions replayed against the real files before pushing.
- CI: green; counts in the PR.
