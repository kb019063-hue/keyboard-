# The campaign, driven end to end (R40, 2026-12-22)

Rounds 28–39 built a set of rules about which typed word may become which committed word:
the two correction tables, the boundary filter, the split chip, the learn/rollback pair, and the
rule that a correction may not land on a word the tables rewrite.

Every one of those rules is tested. Every one of them is tested **on its own**: `autoCorrect`
answers a string, `isRewrittenAtBoundary` answers a boolean, `SplitCompletion.offer` answers a
chip, `rollbackRejectedWord` moves the learn window. Nothing asserted what the user actually
gets — a typed word, through the space bar, with the shipped dictionary underneath, landing in
the editor and in the learn window.

That seam is where every integration mistake of this campaign has lived:

| round | rule | where it broke |
|---|---|---|
| 36 | the strip must not offer a word the boundary rewrites | the filter was computed, then lost — the row still showed the word |
| 37 | a two-word slip is a completion chip | the chip committed, but the learn paired the wrong token |
| 38 | rejecting a split unlearns it | the rollback was handed the phrase, not the token |
| 39 | a correction may not commit a table key | the correction wrote `infact` for `infactt` |

Each was found by reading code against a promise, not by a test. A per-rule test cannot see any
of them, because in each case both rules were individually correct.

## What R40 adds

Four cases in `LearningFunnelBookkeepingTest`, in a new section *rounds 28–39, end to end*. They
drive `SuggestionHandler.handleRegularTyping` with a space, over a predictor whose dictionary is
`ShippedTapDictionary.withContractionAliases()` — the real `en_enhanced.bin` plus the real
contraction aliases — with the instrumented autocorrect knob lockdown. The resolver, the
caret-mismatch check, the commit, the span-free editor, the learn window, the bigram store and the
one-press undo all run for real.

| case | typed | asserted |
|---|---|---|
| a misspelling the tables carry | `untill ` | editor `we until `, learn window `[we, until]` |
| a joined slip | `infact ` | editor `we in fact `, learn window `[we, fact]`, then undo → `[we, infact]`, bigram `we→fact` = 0, `we→infact` = 1 |
| a typo of a joined slip | `infactt ` | editor `we in fact ` — the round-39 rule through the real sweep, not just `autoCorrect` |
| a disabled canonical spelling | `untill ` with `until` disabled | editor `we untill ` — the round-36 exception survives the commit path |

`untill` and `infact` are both **in** the shipped dictionary (that is why they were the campaign's
hard cases), so a case that passes here cannot be passing because the dictionary was empty.

## Why the four

* The first pins the whole misspelling route (step 0.5) as a user experiences it, including that
  the typed form never reaches the editor.
* The second pins the two-word route *and* its undo in one test, because the two halves were
  shipped in different rounds (29/37 and 38) and had never been run together.
* The third is the reason this round exists: round 39 was verified at `autoCorrect`, and the
  commit path is one call further along. It now asserts the committed characters.
* The fourth pins the disabled-canonical exception at the boundary, where round 36's own test
  could only see the filter.

## What the first CI run found

The first run (5797 run, 3 failed, 131 skipped) failed the three cases that reach the real
`autoCorrect` with a NullPointerException on `customAndUserWords` — the harness builds the predictor
with Objenesis, which skips field initialisers, so the three vocabulary sets were `null` and the
sweep's first membership test died. That is a harness fact, not a product one (`WordPredictor`'s
field initialisers run on every real construction); `useShippedDictionary()` now sets
`customAndUserWords`, `disabledWords` and `cachedMaxFreqForSize` explicitly, the way
`AutoCorrectEndToEndTest` does.

The split case (`infact `) passed in that run, which already says something: the two-word route
never needed `autoCorrect`, because `SplitCorrections` answers before the sweep is asked.

The second run is green: **5798 run, 0 failed, 131 skipped in 558 classes**, build and smoke
included. No production code changed, so the composition of rounds 28–39 holds as shipped, and the
four cases now stand guard over it.

## Seen, not changed

* **The bar's chip is not covered here.** The chip is built in the prediction worker, which this
  harness replaces with a mock, so `SplitCompletion.offer` stays covered by its own test. A chip
  that is offered and then contradicted by the space commit would still be invisible.
* **The swipe path still skips `AutocorrectContextGuard.isNonProseContext`** (round 39's note).
  A swipe into a non-prose token is corrected without the non-prose read the space and Enter paths
  make.
* **`scripts/generate_binary_dict.py`** for the 13 misspellings and the 4 joined forms remains
  unrun; the tables do the routing at the boundary instead, and the asset is 98,181 words.
* No production code is expected to change in this round. If a case fails, the failure is the
  finding: it names the seam, and the fix belongs in the production code rather than in the
  assertion — the four expected values above are the promises the earlier rounds already shipped.
