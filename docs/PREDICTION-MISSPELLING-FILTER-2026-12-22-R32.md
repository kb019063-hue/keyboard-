# The strip offering mistakes, round 32 (2026-12-22)

Started on `main` at `7eff302`, on a branch of its own. Nothing here was tried on a phone.

## The other half of round 28

Round 28 measured the shipped tap dictionary against 115 curated common misspellings and found 17
of them **in** the asset — as words. It fixed the half that mattered most: `KnownMisspellings`
answers before the in-dictionary short-circuit, so `untill`, `occured`, `wierd` and ten more are
corrected at every boundary instead of being kept forever.

It said what was left, in "seen, not changed":

> **Prediction still offers them.** `untill` and friends are words in the tap dictionary, so the
> suggestion bar can still complete a prefix to one. Fixing that means fixing the asset, not the
> correction path.

The asset is not fixable from here (the `.bin` is generated), but the *offering* is. And it is the
half where the keyboard does real harm: type `unti` and the strip lists `until` **and** `untill`
(rank 180 of 255 — not rare enough to fall out of a three-slot bar), and tapping the second one
writes a misspelling that the correction layer will not touch, because it is a "word".

## Fixed

| # | What was wrong | What happens now |
|---|---|---|
| 1 | **The suggestion bar offered the misspellings the bundled dictionary carries.** They could no longer be *committed* (round 28), but they could still be *suggested*: `unti` → `until`, `untill`; `occurr` → `occurring`, `occuring`; `wier` → `weird`, `wierd`. Tapping one wrote it. | `predictInternal` drops known misspellings from the candidate set **after scoring and before the ranking**, so the primary prefix walk, the secondary dictionary and the typo-tolerant fuzzy search are all covered in one place. The user's own words are exempt, exactly as in the correction table and in the disabled-word check beside it. |

`autoCorrect` still sees the whole dictionary — this is a filter on what is *offered*, not on what
is *understood*: the correction path needs the entry to know that `untill` is a word the keyboard
would otherwise keep, and it needs it to be able to correct it.

## Tests

New `PredictionMisspellingFilterTest` (mock runner — `predictInternal` calls `android.util.Log` and
`android.os.Trace` unconditionally), driving the **real** `WordPredictor` over the **real** shipped
dictionary and prefix index, the same fixture the autocorrect harness uses.

The first CI run of this class was red, and the reason is worth keeping: **`predictWords` returns at
most three** of 98,181 words (`MAX_PREDICTIONS_TYPING`), so "the misspelling is not offered" proves
nothing unless the misspelling would otherwise have been in those three — and my first draft asserted
completions that rank fourth (`hel` → `hello`, behind `help`, `held`, `hell`) and "corrections" that
do not share the typed prefix at all (`accomod` → `accommodate`; the real spelling is `accomm…`).
Both read as failures of the filter and were failures of the test.

Every absence assertion is now paired with a premise read from the shipped asset in the same test:

- `theMisspellingIsTheOnlyWordUnderItsPrefix` — ten prefixes (`occure`, `occurin`, `accomodatio`,
  `tommo`, `wier`, `publicall`, `dissapointe`, `embarasse`, `milleniu`, `prefered`) have **exactly
  one** dictionary word under them, and it is the misspelling. Before round 32 the strip had nothing
  else it could have shown; `containsExactly(wrong)` pins that premise first.
- `aDictionaryResidentMisspellingIsNotOffered` — `until` (rank 80) and `untill` (180) are the only
  two words under `unti`; `until` is asserted present in the same call.
- `misspellingsSharingAPrefixWithTheirCorrectionAreNotOffered` — under `accomo` **both** words are
  misspellings; under `gramme` the misspelling outranks the two real words, and `grammes`/`gramme`
  are asserted to survive, which is what scopes the filter.
- `theCorrectSpellingsAreStillOffered` — `until`→`until`, `accomm`→`accommodation`/`accommodate`.
- `ordinaryCompletionsAreUntouched` — `hell`→`hell`/`hello` (the two most frequent of the 34 words
  under it) and `the`→`the`.
- `theUsersOwnWordIsStillOffered` — a hand-added `untill` comes back.

## Seen, not changed

- **The asset still carries them.** The proper fix remains the dictionary generator
  (`scripts/generate_binary_dict.py`'s source list); this round removes the harm without moving any
  frequency the evals are pinned to.
- **Next-word candidates are not filtered.** They come from the user's own learned history and the
  static bigram asset, not from the tap dictionary's prefix walk; the learned half is already
  cleaner since round 31 stopped learning a typo that was sent.
- **Swipe decoding** is untouched: it decodes a trace, it does not pick from this candidate list.
- **A user who wants `untill`** adds it to the personal dictionary once and it is offered and
  committed as typed — the same escape hatch every other level has.

## Not verified

Compiled and unit-tested in CI; the behaviour is asserted against the shipped asset through the
production prediction entry point, but not typed on a phone.
