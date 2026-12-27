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
half where the keyboard does real harm: tap out `until` and the strip lists `until` **and**
`untill` — the only two words under that prefix — and tapping the second one writes a misspelling
that the correction layer will not touch, because the dictionary calls it a word.

**A correction to round 28's note.** It said `untill` is "rank 180 of 255 — not rare enough to fall
out of a three-slot bar", implying `unti` showed it. Measured on the asset, `unti` has **ten** words
and `untill` is **fourth** behind `until` (80), `untitled` (170) and `untimely` (174) — so the
three-slot bar never showed it there. The real damage is on longer prefixes where the misspelling is
the *only* word the dictionary can offer: `wier` → `wierd`, `tommo` → `tommorow`, `occure` →
`occured`, `milleniu` → `millenium`. There the strip had exactly one thing to show, and it was wrong.

## Fixed

| # | What was wrong | What happens now |
|---|---|---|
| 1 | **The suggestion bar offered the misspellings the bundled dictionary carries.** They could no longer be *committed* (round 28), but they could still be *suggested*: `until` → `until`, `untill`; `wier` → `wierd` (the only word under it); `tommo` → `tommorow`; `occure` → `occured`. Tapping one wrote it. | `predictInternal` drops known misspellings from the candidate set **after scoring and before the ranking**, so the primary prefix walk, the secondary dictionary and the typo-tolerant fuzzy search are all covered in one place. The user's own words are exempt, exactly as in the correction table and in the disabled-word check beside it. |

`autoCorrect` still sees the whole dictionary — this is a filter on what is *offered*, not on what
is *understood*: the correction path needs the entry to know that `untill` is a word the keyboard
would otherwise keep, and it needs it to be able to correct it.

## Tests

New `PredictionMisspellingFilterTest` (mock runner — `predictInternal` calls `android.util.Log` and
`android.os.Trace` unconditionally), driving the **real** `WordPredictor` over the **real** shipped
dictionary and prefix index, the same fixture the autocorrect harness uses.

The first two CI runs of this class were red, and the reasons are worth keeping, because both are
things a reader would otherwise assume:

- **`predictWords` returns at most three** of 98,181 words (`MAX_PREDICTIONS_TYPING = 3`). My first
  draft asserted `hel` → `hello`; `hello` (rank 114) is *fourth*, behind `help`, `held`, `hell`.
  "The misspelling is not offered" is only evidence if it would otherwise have been in those three,
  so every absence assertion is now paired with a premise read from the shipped asset.
- **The typo-tolerant path takes two of those three slots on weak prefixes.** `shouldSearchFuzzy`
  runs when fewer than five exact candidates exist (`FULL_ROW_FOR_FUZZY`) or the best of them is
  below the dictionary's 5 % frequency (485,200 here), and `selectTopCandidates` *evicts the
  lowest-scoring exact entry* to honour `FUZZY_RESERVED_SLOTS`. So for three exact candidates
  (`gramme`: `grammer` 191, `grammes` 219, `gramme` 227) the third slot is not the third word — the
  run returned `[grammes, trammel, grammar]`. Similarly `accomm` has seven exact candidates but its
  best (454,000) is under the floor, so fuzzy runs there too. My "the correction is still offered"
  assertion was reading a ranking that the reservation had already changed.

The tests now:

- `theMisspellingIsTheOnlyWordUnderItsPrefix` — ten prefixes (`occure`, `occurin`, `accomodatio`,
  `tommo`, `wier`, `publicall`, `dissapointe`, `embarasse`, `milleniu`, `prefered`) have **exactly
  one** dictionary word under them, and it is the misspelling. `containsExactly(wrong)` pins that
  premise first: before round 32 the strip had nothing else it could have shown.
- `aDictionaryResidentMisspellingIsNotOffered` — `until` and `untill` are the **only** two words
  under `until`, so the bar had two slots for exactly those two; `until` is asserted present in the
  same call. (This replaced a `unti` case that turned out to be vacuous — see the correction above.)
- `misspellingsSharingAPrefixWithTheirCorrectionAreNotOffered` — under `accomo` **both** words are
  misspellings; under `gramme` the misspelling outranks both real words and `grammes` is asserted to
  survive, which is what scopes the filter (and where the reservation bites is recorded, not relied on).
- `ordinaryCompletionsAreUntouched` — `hell` → `hell`/`hello` (the two most frequent of the 34 words
  under it) and `the` → `the`.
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
