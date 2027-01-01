# The swipe commit's sweep: what the premise got wrong, and the narrow fix that holds (2026-12-17, round 89)

Round 89 was picked from my own note after round 87: *"the swipe-commit path calls
`predictor.autoCorrect(processedWord)` straight on the main thread, with no memo and no in-flight
reuse — a second unguarded sweep on the UI thread."*

I went and looked. **The "unguarded sweep on the UI thread" part is true, and it is not the lag.**
This document says what the code actually shows, and ships the one part of it that is a defect.

## What the code shows

**The call site is on the main thread — true.** The swipe decode finishes on a worker and posts its
result (`GeometricEngineAdapter.postIfNewest` / `CtcEngineAdapter.postIfNewest`), the commit runs
inside that posted runnable (`handleSwipePredictionResults` → `onSuggestionSelected`), and the sweep
is inside it, behind the `swipeFinalAutocorrectEffective` / password / terminal / non-prose guards.

**But the sweep is not expensive for the words this path commits.** `WordPredictor.autoCorrect`
returns at step 0/0.5/1 — contraction alias, curated misspelling, **"a word the dictionary has is
kept"** — and those are hash lookups. The project's own measurement of the same function says so:
`SpaceCommitPreviewTest`'s latency assertion records *"valid words and 1-3 letter prefixes ≈ 0"*
against *mean ≈ 20 ms, worst ≈ 63 ms* for typo-shaped inputs on the dev JVM (and the CI figure for
the full sweep is 35 ms mean / 249 ms worst, `docs/KEYBOARD-LATENCY-2026-11-12.md` finding 7). A
swipe commit's word is the decoder's own lexicon output, so it is a dictionary word: the main-thread
cost of that call is microseconds.

**And the expensive case cannot be precomputed.** The sweep only runs long for a word the dictionary
lacks — an OOV decoder output, a name, a rare word. That word does not exist before the decode
completes, and the text is written by the very call that needs the answer. Warming it earlier on the
worker (round 88's trick) does not help either: the warm and the commit would start within
milliseconds of each other, and the commit cannot write the word until the sweep returns. The only
shape that would actually remove that stall is to **defer the editor write** until the sweep lands —
which reorders text against anything the user does next, and this path is 300 lines of commit
guards, ML capture and tracking. Not this round, and not silently.

So the round is narrowed to the part that is a real defect.

## The defect that holds

This was the **only** caller of `autoCorrect` on the commit path that bypassed the memo. Everything
else — the typed word at a space/punctuation/Enter boundary, the bar's own highlight — goes through
`AutocorrectMemo`, so the same word's correction is computed once and shared. The swipe commit
recomputed it, and the memo's answer is thrown away right after every commit anyway (the cursor
report that follows clears it), so a repeated commit of the same word — the user swiping their own
name, an OOV word the decoder emits every time — swept on the UI thread on every single commit.

**What changed.** `onSuggestionSelected` now calls
`memoizedAutoCorrectForCommitWithoutWaiting(predictor, processedWord)`, which is the memo's
non-waiting entry point (`AutocorrectMemo.get`: hit, else compute and store here). Round 87's
`getReusing` — the one that waits up to two frames for a worker sweep of the same word — is
deliberately **not** used here, and that distinction is the interesting part:

- a **word boundary** (space, punctuation, Enter) waits, because the worker is at that moment
  sweeping the same typed word and that sweep is 35–249 ms of work being reused;
- the **swipe commit** must not wait, because the worker is sweeping the *typed* partial (if
  anything), not the decoder's word, so the wait would spend two frames to avoid a microsecond.

The waiting variant and the non-waiting variant are both pinned by tests, in the direction they are
used, so neither can be swapped for the other by a later edit.

**What it is worth, honestly.** It removes a duplicate sweep of a word the memo already holds, and it
removes the last second implementation of "final autocorrect" from the commit path (one decision, one
memo, one place to be wrong). It does **not** make the OOV swipe commit faster, and this round claims
nothing about the owner's "laggy" from it.

## What this round did find on the way, and did not do

- **`MLDataCollector.collectAndStoreSwipeData`** was flagged in round 89 as a possible synchronous
  SQLite write. The 2026-12-24 follow-up superseded that premise: `storeSwipeData` schedules its
  insert on the store's single-thread executor, and `performRetentionCleanup` uses the same
  executor. The collector only copies the trace and schedules the work. Its remaining acknowledgement
  defect — reporting an invalid copied trace as stored — was fixed separately in round 90.
- **`rescoreWithContext`** (learned-context rescoring of the swipe slate) also runs on that posted
  main-thread runnable, before the bar is set. `getSwipeContextEvidence` returns without reading the
  learned stores unless both context stores are already resident, so a cold store skips rescoring
  rather than triggering a load. Unmeasured here, so no performance claim is made.
- **Deferring the editor write** to take the OOV sweep off the UI thread: the only real fix for the
  stall this round could not remove. It needs the commit's ordering guards understood first
  (`EditorCommitGuard`, `SwipeCommitControl`, the auto-space/`+1` delete accounting of GH #192), and
  belongs in a round of its own rather than as a side effect of this one.

## Tests

`src/test/kotlin/tribixbite/cleverkeys/autocorrect/SwipeCommitSweepTest.kt` (registered in
`pureTestClasses`):

| case | asserts |
|---|---|
| the commit sweep is memoized and never waits | cold call computes once, parks 0 times; the same word again returns the memo's answer with no second sweep |
| an in-flight sweep is not waited for | with the worker sweeping that exact word, the commit computes here, parks 0 times, and leaves the worker's in-flight marker alone |
| a cold commit sweep claims nothing | `get` is not `publishing`, so a finished sweep is never advertised as in flight |
| only the swipe commit uses the non-waiting entry point | the commit's correction comes from the helper; the helper uses `autocorrectMemo.get`, never `getReusing`; the word boundary keeps `getReusing`; no caller reaches `predictor.autoCorrect` directly |

`AutocorrectMemoReuseTest`'s "no non-waiting entry point exists" assertion from round 87 was updated
to the new intent: the non-waiting entry point exists, and the word boundary must not use it.

## Verification

- `scripts/ci/offline/typecheck.sh --tests`: no new diagnostics.
- The drift assertions were replayed against the real files before pushing (helper wiring in both
  directions, the four remaining direct `predictor.autoCorrect` lambdas, no bare
  `getWordPredictor()?.autoCorrect`).
- CI: green; counts in the PR.
- Honest limit: nothing here is measured on a device, and the emulator smoke test does not exercise
  an OOV swipe commit.
