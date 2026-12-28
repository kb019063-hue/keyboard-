# Undoing a split puts the learning back — round 38 (2026-12-22)

Started on `main` at `8e171b2`, on a branch of its own. Nothing here was tried on a phone.

## Where this came from

Round 37 gave the two-word commit one answer to "what does this teach?": its **last** word.
`SplitCorrections.learnedTokenOf("a lot")` is `"lot"`, and both commit paths learn through it — the
space bar's split and the tapped chip.

That fixed the *learn* side. The **unlearn** side was still naming the phrase.

## The defect

Every undo path passes the committed string to `rollbackRejectedWord`, and both stores it calls
compare against the word they were last taught:

| store | the comparison | after a split it holds | the caller passed |
|---|---|---|---|
| `WordPredictor.rollbackCommittedWord` | `recentWords.last() == normalized` — returns early on a mismatch | `lot` | `a lot` |
| `PredictionContextTracker.rollbackLastWord` | `contextWords.last() != word` — returns false | `lot` | `a lot` |

So the rollback was a no-op in **both** halves, and the undo then learned the original on top of the
correction it had just rejected: the window (and its bigram, and the personalization tally) ended with

```
… → lot      (the rejected split's pair, never removed)
lot → alot   (the restored word)
```

which is precisely the rejected→kept pair W2 exists to prevent (`docs/` learning-system audit,
2026-09-26). Three consumer paths reach the funnel with the phrase:

- **the backspace undo (#110)** — `onAutocorrectUndone("a lot", "alot", …)`;
- **the bar's undo tile** — `handleAutocorrectUndo` rolls back `getLastAutoInsertedWord()`;
- **tapping a different suggestion over the split** — the REPLACE branch rolls back the word it is
  replacing, which for a split is the phrase.

A fourth site never even got that far: the **delete-last-word gesture** compares the word it deleted
(`lot`) with the tracked auto-insert (`a lot`) before calling the funnel, so on a split it never
called it at all — deleting the split left it learned.

Two things were being conflated. The **stored commit** has to stay the phrase: the backspace undo
plan deletes `corrected.length + 1` characters and writes the typed word back, so it needs all five
characters of `a lot `. The **learned word** is one token, `lot`. Round 37 split the two on the way
in; this round splits them on the way out.

## Fixed

| # | What was wrong | What happens now |
|---|---|---|
| 1 | **A reverted split stayed learned.** `rollbackRejectedWord` handed the phrase to both stores; neither matched, so the rejection removed nothing and the undo learned the original on top. | The funnel derives the token once — `SplitCorrections.learnedTokenOf(word)` — and both stores are asked about that. Single words are unchanged (the token is the word). |
| 2 | **Deleting the last word of a split left it learned.** The comparison named the phrase, so the rollback was never called. | The gesture compares the deleted word with the taught token and passes the token on (also to the swipe-undo note, whose word is the one that was in the editor). |

What is deliberately unchanged: the tracked `lastAutoInsertedWord` is still the phrase, and so is the
backspace undo's `deleteCount` — that is editor text, not vocabulary. The bar's undo tile still adds
the typed word (`alot`) to the user's dictionary; with round 35's user-word exemption that means
every later space keeps `alot`, which is what "the user tapped to restore it" has always meant.

## Tests

Two new cases in `LearningFunnelBookkeepingTest` (mock runner; the parts that decide what is learned
are real — `WordPredictor` over a real `ContextModel`/`BigramStore`, a real `PredictionContextTracker`,
and the production commit bodies, with a fake editor):

- **`backspaceUndoOfASplitRollsBackTheWordTheSplitTaught`** — type `alot`, the split writes `a lot`
  and learns `lot`; the undo then reports the phrase, and the test asserts the rejected
  `fix → lot` pair is gone, `fix → alot` is in, the window is exactly `[fix, alot]`, and the
  personalization tally was decremented for `lot` and never asked about `a lot`. It is the two-word
  mirror of the single-word case above it, which already passed — that asymmetry is the bug.
- **`deletingTheLastWordOfASplitRollsBackTheWordItTaught`** — the same commit, then the
  delete-last-word gesture: the gesture deletes ONE word (`lot `, leaving `fix a ` — what a
  word-delete means, and exactly the token the rollback names), and the learn is rolled back.

`RejectedWordRollbackTest`'s source pin moved with the code: the funnel still asks both stores about
one word — now the taught token — and the handler still has exactly one `rollbackCommittedWord` call
site.

## Seen, not changed

- **The dictionary still carries the joined forms** (`everytime`, `infact`, `inspite`, `thankyou`) and
  the 13 misspellings; rounds 32/35/36 keep them out of the bar and step 0.5 out of the commit, and
  `scripts/generate_binary_dict.py` remains the long-term fix nobody has attempted (removing words
  shifts every downstream rank in a 98,181-word asset).
- **The next-word and swipe paths** still do not consult either table; rounds 32–37 measured that the
  shipped LM and swipe assets do not carry those words, so there is nothing to filter there yet.
- **A bar-tap undo of a split is not driven end to end in a test** (that path needs the dictionary
  prompt and a live bar); it goes through the same funnel as the two cases above, which is what the
  source pin holds.

## Not verified

Compiled and unit-tested in CI; the learning state is asserted against the real stores. Nothing here
was typed on a phone.
