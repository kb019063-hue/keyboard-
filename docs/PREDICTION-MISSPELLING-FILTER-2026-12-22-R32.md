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
dictionary and prefix index, the same fixture the autocorrect harness uses:

- `unti` offers `until` and **not** `untill` — the positive assertion is there so a broken harness
  cannot pass vacuously;
- the same for `ocur`/`occurred`, `occurr`/`occurring`, `accomod`/`accommodate`, `wier`/`weird`,
  `tommor`/`tomorrow`, `publical`/`publicly`;
- a hand-added `untill` **is** offered again (the user's decision wins);
- ordinary completions are untouched (`hel` → `hello`, `the` → `the`).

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
