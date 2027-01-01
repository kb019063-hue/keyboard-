# The word boundary swept the dictionary twice: reuse the sweep the worker is already running (2026-12-17)

The report, on trying the installed build: *"It's kinda laggy and slowish."* No logs, no device, no
emulator here — so this round took the one place the project has already **measured** per key and
fixed the part of it that ran on the main thread.

## What the numbers already say

`docs/KEYBOARD-LATENCY-2026-11-12.md` (finding 7) is the measurement this round starts from:

| work per typed letter | measured on the CI runner |
|---|---|
| handling the touch | under 1 ms |
| drawing the keys | about as long |
| the bar's dictionary search **plus** the correction sweep | **35 ms mean, 249 ms worst** |

So the thing a person feels is not the key: it is the correction sweep, and it is the largest
per-key piece of work by a wide margin. That document went on to name a second consequence it
*read* and did not fix:

> One more consequence, also read and not seen: when space is pressed on a misspelt word before the
> worker has finished that word, the sweep runs on the main thread instead (`AutocorrectMemo.get`
> computes on a miss).

That is the defect this round fixes.

## The defect

`AutocorrectMemo` exists so that a word boundary reuses the sweep the prediction worker ran for the
same word. A hit is a volatile read. A **miss** computes `WordPredictor.autoCorrect` inline — on
whatever thread asked.

Who asks:

- the bar's worker, speculatively, for the word being typed (`updatePredictionsForCurrentWord`);
- the bar's *post* back to the main thread — always a hit, it runs after the worker's own sweep;
- **the space bar / the punctuation that finishes a word / Enter**, on the main thread
  (`resolveSpaceCommit`), through the same memo.

The memo only helps if the worker got there **first**. Type faster than a sweep takes and the worker
is still busy: the boundary is a miss, and the main thread runs the whole sweep itself — for the
same word, with the same predictor instance and the same settings, that the worker is at that very
instant already sweeping. The answer was never in doubt; the work was simply done twice, once on the
thread that also has to draw the key.

The code shows the two computations genuinely overlap. In `handleRegularTyping` the commit decision
(`resolveSpaceCommit`, line ~3544) runs **before** the in-flight prediction task is cancelled
(`predictionTasks.cancelCurrent()`, inside the `AUTOCORRECT` branch that the decision itself opens).
Until that line the worker's task for the same word is still running, uninterruptible inside the
sweep, and its result was going to be published into the memo anyway.

## The fix

Three small pieces, no change to what any boundary commits:

- **`AutocorrectMemo.publishing(...)`** — what the worker uses. Same as before, and while `compute`
  runs it publishes that key (word + predictor instance + settings fingerprint) as in flight.
- **`AutocorrectMemo.getReusing(...)`** — what every commit path uses. Memo hit; else, if the same
  key is in flight right now, **that** result, awaited for at most `REUSE_WAIT_NANOS` = **33 ms (two
  60 Hz frames)**; else the sweep here, exactly as before.
- The in-flight key is cleared in a `finally`, so a cancelled or throwing sweep cannot leave a stale
  marker behind. There is **no lock on the fast path**: a volatile read for a hit, a volatile read
  for the in-flight key, and the wait is a `parkNanos` the worker never has to signal.

`SuggestionHandler` now splits the two sides explicitly (`memoizedAutoCorrectOnWorker`,
`memoizedAutoCorrectForCommit`), and `SpaceCommitResolver.resolve` is handed the commit side. The
non-waiting `get` entry point is gone, so there is nothing to regress back to by accident.

**Why this is not a behaviour change.** The reused value is produced by the same function from the
same key — same word, same `Predictor` instance, same fingerprint of every setting `autoCorrect`
reads. A hit and a reuse return the same string; a timeout falls through to today's code. What
changes is only *how many times* the sweep runs and on which thread.

**The honest cost.** In the case where the worker is sweeping a *different* word, nothing is waited
for (the key does not match) — today's behaviour exactly. In the case where it is sweeping the same
word but takes longer than two frames, the boundary waits 33 ms and then sweeps anyway: at most
+33 ms on top of today's cost, against saving the whole sweep whenever the worker is anywhere near
done. A two-frame ceiling is the point at which waiting is no longer cheaper than the frame it is
trying to save, so it is the ceiling this uses, and a test pins it.

**What is deliberately not done.** The sweep itself is not made cheaper and the memo is not warmed
earlier in the worker's task: both change what autocorrect *decides*, and the evaluation corpora
behind those thresholds (`src/test/kotlin/tribixbite/cleverkeys/autocorrect/*Eval.kt`) are not in
this repository, so a change there cannot be re-scored here. Finding 7's first half — the 35 ms
itself — is still open, and the same holds for its third consequence: a boundary with nothing in
flight still sweeps on the main thread, because the answer is needed *before* the space is committed
and deferring the commit would reorder the user's text.

## Tests

`src/test/kotlin/tribixbite/cleverkeys/autocorrect/AutocorrectMemoReuseTest.kt` (registered in
`pureTestClasses`):

| case | asserts |
|---|---|
| a memo hit | returns the entry, sweeps 0 times, waits 0 times |
| nothing in flight | sweeps here at once, waits 0 times |
| the worker is sweeping the same word | takes **its** result, sweeps 0 times on the caller |
| the worker's sweep outlives the budget | returns the inline result, waits ≈ the budget and no more |
| a different word in flight | waits 0 times, computes |
| a different settings fingerprint | waits 0 times, computes |
| a zero budget | waits 0 times, computes |
| the budget | exactly two frames, slice ≤ budget |
| the wiring (source scan) | the commit path uses `getReusing`, the worker uses `publishing`, the bar's sweep is the publishing one, and no non-waiting entry point exists |

Existing tests touched, not weakened: `SpaceCommitPreviewTest` drives the same memo assertions
through `getReusing` (the entry point the space path now uses), and `SpaceCommitWiringTest`'s slice
anchor moved to `memoizedAutoCorrectOnWorker` because the helper it used to cut on no longer exists.

Before pushing, the memo was also compiled and run standalone against the same toolchain
`scripts/ci/offline/typecheck.sh` uses (JRE + Kotlin compiler), with all nine behavioural scenarios
passing, including the real timed-out wait (20 ms budget, returned at 20 ms).

## Verification, and what it cannot show

- `scripts/ci/offline/typecheck.sh --tests`: no new diagnostics.
- CI: green; the suite's counts are in the PR.
- The emulator smoke test taps `a sad lad had a salad` at 0.7 s per key, so its `touch=`/`predict=`
  figures will not move — at that speed the worker always finishes first and the boundary already
  hit. The case this fixes is typing at speed, which only the phone has.
- The number to look at on the phone is `touch=avg/max` on the Keyboard speed card (Settings →
  Information & Actions): the sweep now shows up there only when the worker had nothing to reuse.
  Nothing here is claimed about how much of the owner's *"laggy and slowish"* this is; it is the one
  measured main-thread cost of typing that could be removed without changing what the keyboard
  decides.
