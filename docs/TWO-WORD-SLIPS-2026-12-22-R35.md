# The strip offered the joined form of a two-word slip — round 35 (2026-12-22)

Started on `main` at `0dcf611`, on a branch of its own. Nothing here was tried on a phone.

## Where this came from

Round 32 ended with the next step already named, and round 34 left the same paragraph standing:

> **Two-word slips are still offered.** `everytime`, `infact`, `inspite`, `thankyou` are dictionary
> words, so the strip can complete a prefix to the joined form the space bar then splits — the same
> trap round 32 removed for misspellings, one table further on.

That is this round. Four of the fourteen `SplitCorrections` entries are dictionary words, and each
is the **only** word under its own prefix, which is the worst shape a trap can take: the strip had
exactly one thing to show, it was a word the keyboard would not keep, and tapping it produced the
split plus an armed undo it never asked for.

The half that checked this claim against the assets found something else as well: the split table had
**no user-word exemption**. Every other table has one — `autoCorrect` step 0.5 for a hand-added
`untill` (round 28), `replaceModeContractionFor` for a hand-added contraction base, the new
`isRewrittenAtBoundary` for the strip (round 32). So a user who added `everytime` to their own
dictionary got the strip offering it and the space bar taking it apart — the keyboard overriding the
one signal that says "I want this word".

Both halves are in this round because they are the same question: what does the keyboard do with a
joined form it is not going to keep?

## Fixed

| # | What was wrong | What happens now |
|---|---|---|
| 1 | **The strip offered the joined form of a two-word slip.** Typing `infac` put `infact` in the bar; the next space committed `in fact`. Same for `inspit`/`inspite`, `thankyo`/`thankyou`, `everyt`/`everytime` (beside a real completion, `everything`). | `WordPredictor`'s candidate filter — round 32's, which already drops the dictionary's misspellings — now also drops a candidate whose lowercase form is a `SplitCorrections` key. It is the same place (after scoring, before the ranking) so the primary, secondary and fuzzy sources are all covered. |
| 2 | **A two-word slip the user added by hand was still split.** `SpaceCommitResolver` asked the table with no user-word check, so the keyboard rewrote a word the user had explicitly put in their dictionary — while the strip kept offering it. | `SpaceCommitResolver.resolve` takes an `isUserWord` predicate (defaulted to `false`, i.e. the old behaviour for every existing caller) and skips the split for a word it answers true for. `SuggestionHandler` passes the same lookup its contraction guard uses, `isUserWordIgnoringCase`, so the strip's highlight and the space press agree for user words too. The split is gated off, not the correction: the word falls through to `autoCorrect`, which applies its own user-word exemption. |

`everyt` is the interesting case in both halves: `everything` is a real completion and must survive
while `everytime` goes, which is what the test pins.

## Tests

New `PredictionSplitSlipFilterTest` (mock runner — `predictInternal` calls `android.util.Log` and
`android.os.Trace`), over the real shipped dictionary and prefix index:

- the four joined forms are shipped words (`everytime` at rank 153, frequency 403,300);
- for `infac`, `inspit`, `thankyo`: `wordsUnder(prefix)` is asserted to be **exactly** the joined
  form first, so the absence cannot pass vacuously, then the strip is asked and does not offer it;
- `everyt` has two words under it, and the strip now shows `everything` and not `everytime`;
- a hand-added `thankyou` **is** offered again (the user-word exemption, matching the resolver
  change);
- ordinary completions are untouched (`hel` → `help`/`held`, `the` → `the`).

`SplitCorrectionsTest` gained the resolver half:

- `aWordTheUserAddedIsKeptRatherThanSplit` — `everytime` and `alot` keep as typed when the predicate
  says they are the user's, a capitalised `Alot` too (the predicate sees the typed case, as the
  contraction guard does), and a user word still reaches the ordinary correction, which owns its own
  exemption;
- `theResolverDoesNotAskAboutUserWordsForOtherKeys` — the predicate gates the split, not the typed
  word: `teh` is still corrected to `the` even when everything "is a user word";
- the existing source pins were updated in the same commit: the split condition is now
  `if (split != null && !isNonProse() && !isUserWord(typed))`, and a new pin requires
  `SuggestionHandler` to pass the `isUserWordIgnoringCase` lookup — a defaulted predicate nobody
  supplies would be a gate that silently never fires.

## Seen, not changed

- **The strip could offer the split instead.** `every time` in one chip, which is what the space
  commits, is the ideal answer; it is a bigger change than it looks because a suggestion is inserted,
  re-cased, learned and possibly autocorrected as ONE token downstream (the split commit path
  deliberately avoids that by writing two words through `WordAtCaret`). Recorded as the next step
  rather than smuggled in.
- **The sweep still answers a split key when the split is off.** With autocorrect enabled the table
  answers first; in a URL/email token, in a terminal, or for a user word, the single-word sweep runs
  and may have its own opinion (`alot` → `lot`). That ordering is round 29's and unchanged.
- **The other ten entries are unaffected.** They are not dictionary words, so the strip never had a
  candidate for them; only the filter's table reference covers them, and the ordinary correction
  still applies as before.

## Not verified

Compiled and unit-tested in CI; the strip and the resolver are driven on the JVM against the shipped
assets, but nothing here was typed on a phone.
