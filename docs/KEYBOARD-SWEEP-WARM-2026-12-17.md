# Warm the sweep at the head of the worker task (2026-12-17, round 88)

Round 87 taught the word boundary to reuse a correction sweep the prediction worker was still
running, for at most two frames. That only pays off if the worker has *started* the sweep. It had
not: `updatePredictionsForCurrentWord` ran the dictionary search first and swept **last**, so at the
moment a space/punctuation boundary asked, the answer either did not exist yet or had just been
started — and round 87's wait, or the boundary itself, paid for it.

This round moves the sweep to the head of the task.

## Why the ordering is the whole problem

The worker task on a typed letter was, in order:

1. `predictWordsWithContext(partial, context)` — the prefix search, the longer of the two jobs;
2. contraction/ranking work and the bar's rows;
3. the correction sweep (`memoizedAutoCorrect`, now `publishing`) — **35 ms mean, 249 ms worst**
   (`docs/KEYBOARD-LATENCY-2026-11-12.md` finding 7);
4. the post back to the main thread.

So the sweep finished, in the best case, just before the *next* keystroke arrived — which is exactly
when the word it describes stops being the word at the caret. A word boundary needs the sweep for
the word as it stands now, and by then the only sweep the worker had ever done was for a shorter
prefix. Nothing before step 4 can use the sweep's result; nothing before the boundary can use the
search's ordering either.

## What changed

- `SuggestionHandler.updatePredictionsForCurrentWord`: the task now warms the sweep first —

  ```kotlin
  if (config.autocorrectEffective && !inTerminal) {
      warmAutocorrectOnWorker(predictionCoordinator.getWordPredictor(), partial)
      if (Thread.currentThread().isInterrupted) return@cancelAndSubmit
  }
  ```

  The gate is the one that stood in front of the late sweep (`wouldCorrect`), unchanged: no sweep
  with autocorrect off, none in a terminal. An interrupted task stops **after** the sweep rather
  than going on to search for a word that has already been superseded — the warm answer is still
  there for the boundary.
- The late read stays where it was: `wouldCorrect` still has to exist for the post's "nothing to
  offer" decision, and it is now a memo hit (same key, same value), not a second sweep.
- The sweep keeps round 87's `publishing` contract, so `getReusing` on the boundary sees it as soon
  as it is in flight.

### The trap this move sets, and how it is avoided

The step order was not arbitrary in one respect. `predictInternal` begins with `checkAndReload()`,
which consumes the dictionary's "something changed" signal and re-reads the user's word and
disabled-word lists. The sweep used to run *after* that, so it judged a just-added or just-disabled
word on the **new** dictionary. A sweep moved in front of the search would judge it on the old one —
and round 87 then makes that answer the one the boundary commits: a wrong word, not just slow work.

So the warm-up consumes the signal itself, before it sweeps:

```kotlin
predictor.consumePendingDictionaryReload()   // the search's own first step
predictor.autoCorrect(w)
```

`Predictor.consumePendingDictionaryReload()` is new, defaulted to `Unit`, and `WordPredictor`
implements it as `checkAndReload()` — the same call, in the same order, that the search used to make
before the sweep. It is reached from exactly one place in the handler (the warm-up), worker-thread
only, like the search.

The default is deliberately a `Unit` hook and not "a sweep with the reload folded in". The consumer
tests drive this code through a MockK `Predictor` (`TypedBarHighlightHandlerTest` and its siblings),
and a mock answers an unstubbed *value*-returning method with `""` — a folded-in sweep would have put
an empty correction in the memo and the boundary would have committed it. That is not a test-only
concern: it is what the first CI run of this round did (`highlighted(...) expected: help but was an
empty string`). A no-op hook cannot corrupt a result, and the sweep the harness does stub still
decides the word.

## Cost, honestly

- **Work per task is unchanged in the steady state.** The same single sweep runs per started task;
  what changes is *which* sweep it is — the one for the word at the caret now, not the one for a
  prefix the user has already left behind.
- **A task cancelled during its own sweep pays a sweep nobody reads.** With the sweep last, a task
  superseded during the search was abandoned before reaching it. This is the price of the move, and
  it is bounded by the sweep itself; the sweep is uninterruptible either way (it has no interruption
  checks), so the difference is only whether a cancelled task reaches it.
- **The strip is not delayed.** The post happens after the whole task in both orders; nothing between
  search and post is user-visible before the post.
- **The sweep is still 35 ms mean / 249 ms worst.** This round does not make it cheaper; it makes the
  answer exist earlier. Finding 7's first half is still open, and the evaluation corpora behind the
  sweep's thresholds are not in this repository, so it cannot be re-scored here.

## Tests

`src/test/kotlin/tribixbite/cleverkeys/autocorrect/WarmSweepOrderingTest.kt` (registered in
`pureTestClasses`), five source-scan cases:

| case | asserts |
|---|---|
| the sweep runs before the search | the warm-up's index is before the first `predictWordsWithContext` in the task |
| the gate is the old one | `config.autocorrectEffective && !inTerminal` wraps the warm-up, an interrupted task does not then search, and the late `wouldCorrect` read still exists |
| the reload is consumed first | `consumePendingDictionaryReload()` precedes `predictor.autoCorrect(w)` inside the warm-up, and the warm-up publishes |
| the hook is the search's own first step | the `WordPredictor` override is `checkAndReload()`; the handler reaches the hook from exactly one place |
| implementations without a dictionary | the interface default is `Unit` (a stand-in cannot corrupt a sweep's result) |

Nothing here is a behavioural test of the sweep's *decisions* — the ordering is a property of the
wiring, and the repository's convention for wiring is a source scan (`SpaceCommitWiringTest`), which
is what this is.

## Verification

- `scripts/ci/offline/typecheck.sh --tests`: no new diagnostics.
- The drift assertions above were replayed against the real files before pushing (order, gate, the
  reload hook's position, single handler occurrence, and round 87's own slices).
- CI: the first run failed exactly as the trap above predicts — five `TypedBarHighlightHandlerTest`
  cases highlighted `""` because the reload-aware *sweep* was folded into one method and MockK
  answered it with `""` — and `SpaceCommitWiringTest` counted `wouldCorrect` twice more because two
  of this round's comments spelled the name. The reload is now a `Unit` hook and those comments say
  "the late read"; green after that, counts in the PR.
- Honest limit: the emulator smoke test taps at 0.7 s per key, so for it the worker always finishes
  first in either ordering and its `predict=`/`touch=` figures will not move. The case this fixes is
  typing at speed; the phone's Keyboard speed card (`touch=avg/max`, and `predict=` for the strip)
  is what would show it.
