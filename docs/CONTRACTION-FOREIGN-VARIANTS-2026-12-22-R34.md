# "d'art" for "dart" — round 34 (2026-12-22)

Started on `main` at `c0d9997` (round 33 merged), on a branch of its own. Nothing here was tried on
a phone.

## Where this came from

Round 33 ended with the next lead already measured:

> **The English contraction table carries French-phrase keys whose bare forms are real words.**
> `dart` → `d'art`, `sharia` → `shari'a`, `shias` → `shi'as`, `shiism` → `shi'ism`. […] Those are
> classified **non-paired**, so the bar replaces them too — fixing them means changing the
> contraction data.

That is this round. Round 33 fixed `lets`, where the *code* carried a hand-written copy of a
classification the data already made. These four are the opposite: the code was right to believe the
data, and the data was wrong.

## What was wrong

A `contractions_<lang>.json` entry is **REPLACE** mode: the key is an alias with no reading of its
own, so the display form substitutes for it and keeps its slot. That contract is stated in
`ContractionInjectionPolicy` and enforced nowhere for English beyond curation.

These four bases have a reading. They are ordinary dictionary words:

| key | was replaced by | rank in `en_enhanced.bin` (0 = most common) |
|---|---|---|
| `dart` | `d'art` | 159 |
| `sharia` | `shari'a` | 160 |
| `shias` | `shi'as` | 198 |
| `shiism` | `shi'ism` | 226 |

And the replacement targets are not English contractions at all — they are the apostrophised forms of
French phrases (`d'Artagnan`, `coup d'état`) and of Arabic transliterations whose *standard English
spellings* are the bare forms. So the keyboard did two wrong things at once: typing `dart` put
`d'art` in the strip, and pressing space committed it.

## Fixed

| # | What was wrong | What happens now |
|---|---|---|
| 1 | **Four REPLACE keys mapped ordinary English words to foreign/variant apostrophised spellings.** `dart` → `d'art`, `sharia` → `shari'a`, `shias` → `shi'as`, `shiism` → `shi'ism`, on both the bar (the strip substituted the display form) and the boundary (`autoCorrect` step 0). | The four entries are removed from both source-of-truth files (`contractions_non_paired.json`, `contractions_en.json`) and both derived assets are regenerated: `contractions.bin` (the store the device reads instead of the JSON) and `contraction_collisions_en.json` (the cross-language demotion sidecar, which listed `dart` for de+sv users and `sharia` for es+it+sv). The words keep their slots and are no longer offered a variant — nothing is reclassified as PAIRED, because `d'art` is not something an English typist of "dart" wants beside the word. |

Both regenerations are reproducible and were verified before and after the edit: re-running
`scripts/generate_binary_contractions.py` on the unmodified inputs reproduces the shipped
`contractions.bin` **byte for byte**, and `scripts/build_contraction_collisions.py --check` reports
no drift after the regeneration (10 colliding keys → 8, all four REPLACE tables unchanged elsewhere).

## Tests

New `ContractionForeignVariantTest` (mock runner — `autoCorrect` calls `android.util.Log`), reading
the shipped assets directly so every premise is the file the device loads:

- the four bases really are shipped dictionary words, at the ranks above (frequency
  `1 000 000 − rank · 3 900`);
- `contractions_en.json`, `contractions_non_paired.json` and `contraction_pairings.json` no longer
  carry them;
- **the binary the device actually loads** no longer carries them, and still carries the rest of the
  table (`dont` → `don't`, 116 non-paired entries);
- the collision sidecar was regenerated with the data (`dart`/`sharia` gone, `im` still there);
- `autoCorrect` returns `dart`, `Dart`, `sharia`, `Sharia`, `shias`, `shiism` unchanged;
- the alias map no longer carries them; real contractions still correct (`dont`, `Dont`, `theres`,
  `couldnt`, `im`), and round 33's `lets` stays `lets`.

Two pins moved with the data, each with the reason inline:

- `BundledContractionDataTest` — the English file is 115 keys (was 119), and now also asserts the
  four bases are absent from both the full table and the REPLACE table;
- `StaticLmAssetDriftTest` — the English REPLACE alias map is 102 keys (was 106).

## Why the existing invariant could not catch this

`BundledContractionDataTest` already has the right-sounding pin — *"no replace-mode key is a common
word of its own language"* — and it covers **de, fr, it only**. It cannot be extended to English:
the commonest English REPLACE keys (`dont` and `im` at rank 113, `cant` at 128, `wont` at 137,
`theres` at 145) are precisely the ones that must stay, because they are how people type the
contraction on a keyboard without an apostrophe key. Frequency is the wrong signal for English —
**word-ness** is, and the JVM has no attestation source for English (the collision generator's own
header: "the JVM has no hunspell"). So the English REPLACE table is curated by hand, which is why
these four got their own hand decision rather than a general rule.

## Seen, not changed

- **`cant` and `wont` stay REPLACE.** Both are words, both are overwhelmingly typed meaning the
  contraction, and the curated data lists them deliberately (round 33 recorded the same call). Same
  for `heres`, `whos`, `hows` and the rest of the dropped-apostrophe family: they have no reading of
  their own.
- **`norwester` → `nor'wester` and `entracte` → `entr'acte` stay.** `nor'wester`/`entr'acte` are the
  standard spellings of the same word rather than a different word, so the mapping is a
  normalisation of a rare variant — not the damage this round is about.
- **The other `d'…` keys stay** (`darezzo`, `dazur`, `destaing`, `detat`, `detre`, `doeuvre`,
  `dêtre`, `hapenny`): their bare forms are not English words, so nothing correct is destroyed.
- **The dictionary generator is still the deeper fix for rounds 28–32.** This round changed
  contraction data, not the tap lexicon.

## Not verified

Compiled and unit-tested in CI against the shipped assets through the production entry point
(`autoCorrect`, the function the space path calls) and the shipped binary payload; not typed on a
phone.
