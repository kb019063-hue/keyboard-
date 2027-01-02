# The playground's own "recorded" label, from the answer instead of the request (2026-12-17, round 92)

Rounds 90 and 91 took the optimism out of the *global* swipe-capture claim. One layer below it sat
the last one, in `PlaygroundTraceRecorder`:

```kotlin
if (row.isValid()) {
    SwipeMLDataStore.getInstance(context).storeSwipeData(row)
    storedAs = PlaygroundPayload.STORED_PLAYGROUND   // …before the store had done anything
}
```

The playground deliberately writes its own row when the gated global path did not take the swipe, and
its panel renders `recorded: playground` from that label. A refused or failed insert therefore told
the user — on the very screen whose purpose is to show what was captured — that the swipe had been
recorded when nothing had been.

## What changed

`SwipeMLDataStore.storeSwipeData(row) { stored -> … }` (the round-91 outcome) now decides the label:

- **the label comes from the answer.** `PlaygroundPayload.storedAsForOutcome(stored)` — `playground`
  for a committed insert, `none` for a refused or failed one. It is on `PlaygroundPayload` (pure,
  org.json only) so both directions are pinned by a test rather than inferred from a broadcast.
- **the panel is not touched until there is something to say.** The payload is built and sent from
  one local `broadcast(storedAs)`; the store's answer is what calls it. A relaxed store that never
  answers (a write that has not landed) now produces no broadcast at all — previously it produced a
  "recorded: playground" one immediately.
- **a late answer cannot relabel a newer swipe.** Each call claims a sequence number; `broadcast`
  refuses when a newer swipe has already been labelled. Without this, deferring the update would
  have introduced the very race it fixes in the other direction: swipe A's answer landing on top of
  swipe B's panel.
- **the two cases that owe no answer still label immediately**: a swipe the global path already
  stored (`user_selection`), and a capture that is too short to store (`none`). Both are facts known
  at that moment.

Threading: the answer arrives on the store's writer thread, and the broadcast is sent from there —
`sendBroadcast` is thread-safe and the panel receives on its own main thread, so no handler (and no
`Looper` dependency) is introduced into an `object` that unit tests initialise without one.

## What this does not claim

- The window between a committed insert and its callback is still open in the same way round 91
  described: a process killed in between leaves a true row with no panel update. Nothing synchronous
  closes that; what is closed is the *false* label.
- A playground row whose insert is refused is now labelled `none` — the swipe is then genuinely
  recorded nowhere (the global path had already declined it), which is the truth the panel should
  show.
- No frames bought, again: this is about what the screen says, not how fast it says it.

## Tests

- `PlaygroundPayloadTest` (pure): `storedAsForOutcome(true) == playground`, `(false) == none`.
- `PlaygroundRecordingScopeTest` (mock runner): `thePanelIsNotUpdatedBeforeTheStoreAnswers` — the row
  is handed to the store and **no** broadcast has happened yet.
- `MlCaptureClaimTest` (pure): the recorder hands the row to the store *with* the labelling callback,
  no `playground` label exists before that point, `broadcast` carries the stale-answer guard, and the
  two answer-free cases still label immediately.
- Two capture-based cases (`the store's answer updates the panel`, `a stale answer does not
  overwrite a newer swipe`) were written and then dropped: they needed MockK's `capture` on the
  nullable callback parameter, which the offline typecheck cannot resolve (it reports a new
  "cannot infer type parameter 'R'"), so they could not be verified before CI. The decision function
  and the ordering guard are pinned directly instead, and the deferral itself by the mock-tier case.

## Verification

- `scripts/ci/offline/typecheck.sh --tests`: `OK -- no diagnostic that is new to its file`.
- CI, first run: the build job failed at step 14 *Publish rolling dev release* — a `Connect Timeout`
  to `api.github.com` inside `softprops/action-gh-release`. The APKs had built and the advisory
  unit subset passed (1202 run, 0 failed), and the full unit suite on the same commit passed, so the
  red check was infrastructure, not this change. `gh run rerun` is not available to the integration
  (403), so the workflow was re-triggered on a fresh non-empty commit rather than merged on a red
  check — recorded here because "the build is red" and "the release upload timed out" must not look
  the same from the outside.
- CI, second run: green; counts in the PR.
