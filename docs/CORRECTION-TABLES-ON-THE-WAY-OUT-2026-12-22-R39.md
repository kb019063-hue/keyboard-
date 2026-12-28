# A correction may not write what the tables rewrite — round 39 (2026-12-22)

Started on `main` at `0b6690e`, on a branch of its own. Nothing here was tried on a phone.

## Where this came from

Rounds 28–36 built one rule and applied it everywhere the keyboard *offers* or *commits* a word:

- **round 28** — a curated table for the misspellings the corpus dictionary carries (`untill`,
  `occured`, `wierd`, …), consulted first by `autoCorrect`;
- **round 29/35** — a table for the joined form of a two-word slip (`alot`, `infact`, `thankyou`, …),
  answered by the boundary and exempting the user's own words;
- **round 32/35/36** — the strip may never *offer* a word either table rewrites.

The one place nobody asked was the correction's own **output**. `autoCorrect` chooses a word and
hands it back through `finalizeCorrection` — and the correction path only ever saw the word it
picked. So the doubled final letter of a table key collapsed straight onto the key:

| typed | collapse produced | committed before | committed now |
|---|---|---|---|
| `untilll` | `untill` | `untill` — the misspelling round 28 exists to remove | `until` |
| `infactt` | `infact` | `infact` — the joined form the space bar splits | `in fact` |
| `thankyouu` | `thankyou` | `thankyou` | `thank you` |
| `wierdd` | `wierd` | `wierd` | `weird` |

That is the keyboard writing a word it refuses to offer in the bar, and — for the four joined forms
the dictionary carries — writing a word that a *space press* would have split. The sweep and the
dropped-double step can land on a key the same way; all four correction exits share one funnel, so
the fix is one function.

## Fixed

| # | What was wrong | What happens now |
|---|---|---|
| 1 | **A correction could commit a word either table rewrites.** The elongation collapse (`untilll` → `untill`), the dropped double, the sweep and guard G all returned their winner untouched. | `finalizeCorrection` — the funnel every correction returns through — now asks the tables first (`tableRoutedCorrection`): a misspelling becomes its canonical spelling, a joined form becomes its two words. Both tables' exemptions are honoured on this path too: a word the user added by hand is not a slip, and a canonical spelling the user **disabled** is never written (`until` disabled keeps `untill`), exactly as step 0.5 already decided for the typed form. Casing stays the typed word's, as for any correction (`Infactt` → `In fact`, `INFACTT` → `IN FACT`). |

The two-word answers this produces flow through plumbing rounds 35/37/38 already built: the space
path writes whatever the resolver commits, learning takes the last word (`learnedTokenOf`), the
backspace undo plan deletes `corrected.length + 1` characters, and rejecting it rolls back that same
token.

Deliberately **not** changed: the *typed* word is still answered by the boundary, not by `autoCorrect`
(`SpaceCommitResolver` splits `alot`, step 0.5 corrects `untill`), so `autoCorrect("alot")` still
reports the sweep's own single-word opinion — the reason round 29's table exists, pinned by
`twoWordSlips_theSingleWordCorrectionCannotAnswerThem`. Making `autoCorrect` answer the typed slip too
would be a second place that decides it.

## Tests

New cases in `AutoCorrectEndToEndTest` (mock runner, the real 98k-word shipped dictionary with the
shipped knobs):

- **`theDoubledLetterOfATableKeyLandsOnItsReplacement`** — the four rows above, plus the casing
  variants;
- **`aCorrectedWordIsNeverOneTheTablesRewrite`** — the rule with no word named: for every key in both
  tables, the doubled final letter may not commit the key;
- **`aHandAddedSlipIsNotRewrittenByACorrection`** — `everytime` added by hand stays `everytime`;
- **`aDisabledCanonicalSpellingIsNotWrittenByACorrection`** — with `until` disabled, `untilll`
  commits `untill` rather than a canonical the user turned off.

The existing slip-class table (`typingSlipClasses_allCorrectOnSpace`) and the misspelling/split
boundary cases are unchanged and still pass: this round adds a route, it does not re-rank anything.

## Also corrected, in the docs

Round 37's closing note repeated round 35's claim that in a terminal "the single-word sweep runs and
may have its own opinion (`alot` → `lot`)". It does not: `SpaceCommitResolver` returns KEEP for a
terminal **before** any correction runs, so the word is committed as typed. The note in
`SPLIT-COMPLETION-2026-12-22-R37.md` now says so. `docs/SPLIT-UNDO-ROLLBACK-2026-12-22-R38.md` did not
repeat it.

## Seen, not changed

- **The dictionary still carries them.** `en_enhanced.bin` holds the 13 misspellings and the four
  joined forms; rounds 28–39 keep them out of the offer, the commit and now the correction's answer,
  but the asset itself is unchanged. `scripts/generate_binary_dict.py` remains the long-term fix, and
  it is still not attempted here: 98,181 words with rank-derived frequencies, so removing entries
  moves pinned ranks.
- **The swipe path's final autocorrect** goes through the same funnel, so it inherits the route; it
  does not check the non-prose guard (only the terminal one) — unchanged since rounds 32–38 and
  recorded again.
- **`autoCorrect("everytime")` still returns `everytime`** — a typed joined form is the boundary's
  decision ([`SplitCorrections`] answers before `autoCorrect` is asked) and the existing pin
  documents it.

## Not verified

Compiled and unit-tested in CI against the real dictionary; nothing here was typed on a phone.
