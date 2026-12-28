# "He let's me know" — round 33 (2026-12-22)

Started on `main` at `8657d40`, on a branch of its own. Nothing here was tried on a phone.

## How it was found

Round 32 stopped the strip *offering* words the boundary would rewrite. The inverse question is
worse: **what does the boundary rewrite that it must not?** Answering it means listing every place a
committed word can be changed, which is three tables — `KnownMisspellings`, `SplitCorrections`, and
the contraction aliases — and then asking, for each entry, whether the typed word was already right.

Contractions looked handled. `SuggestionHandler` transforms every prediction through
`ContractionManager`, and a **paired** base (one where the apostrophe-free form is a word in its own
right) is never replaced in the bar: the variant is injected *alongside* it
(`ContractionInjectionPolicy`). `ContractionInjectionPolicy`'s own KDoc states the consequence:

> The typed key IS a real word (`its`, `well`, `id`), so the literal keeps its slot and the
> contraction is offered ALONGSIDE it — never in place of it. […] remains typeable and
> autocorrect-safe.

For `lets` that last claim was false. The bar kept `lets` and offered `let's` next to it; the space
bar replaced it. Type **"he lets me know"** and press space, and the keyboard commits
**"he let's me know"**.

## Why the two halves disagreed

The bar asks `ContractionManager`, which loads the full table, the curated non-paired table and the
pairing data, and then reclassifies — `loadEnglishBase`: *"paired bases belong ONLY in
pairedContractions"* (2026-07-23).

The boundary's step 0 asks `WordPredictor.contractionAliases`, which is built from the **full** table
(`contractions_en.json`) and constrained only by `REAL_WORD_CONTRACTION_BASES`, eleven hand-listed
words. So the classification that the rest of the pipeline enforces had a second, hand-maintained
copy — and it was one word short.

Measured across the shipped assets:

| asset | what it says about `lets` |
|---|---|
| `contractions_en.json` | maps it — `lets` → `let's` (the full table, used to build the alias map) |
| `contractions_non_paired.json` | **omits it** — it is the only key the full table has and the curated non-paired table does not |
| `contraction_pairings.json` | pairs it — `let's` is one of its variants, i.e. PAIRED |
| `en_enhanced.bin` | ships it as a word: rank 121 of 255, frequency 528,100 |

Of the fifteen English bases the pairing data calls paired, the skip list covered eleven
(`well`, `were`, `hell`, `shed`, `shell`, `wed`, `editors`, `girls`, `readers`, `states`, `whore`).
The four it missed were `hes`, `intl`, `lets`, `shes`. Three of those are not words — they are how
an apostrophe gets dropped on a keyboard without one, and rewriting them to `he's`/`int'l`/`she's` is
the feature working. **`lets` is a word**, and it was the one that got corrected.

## Fixed

| # | What was wrong | What happens now |
|---|---|---|
| 1 | **A correct word was replaced by its contraction at every boundary.** `lets` (verb: "she lets him know") → `let's`, on space, on punctuation, on Enter. The bar showed `lets` with `let's` beside it, so the keyboard offered the choice and then took the other one; the undo prompt afterwards was the only sign. | `lets` joins `REAL_WORD_CONTRACTION_BASES`, so the alias map no longer carries it and `autoCorrect` step 0 does not fire. The word survives, the bar still offers `let's` (paired injection, unchanged), and tapping it still writes the contraction. |

Nothing else moves: the same eleven bases keep their existing exemption, and every base that is not a
word on its own (`dont`, `theres`, `couldnt`, `oclock`, `im`) still corrects exactly as before.

## Tests

New `ContractionRealWordTest` (mock runner — `autoCorrect` calls `android.util.Log`), over the real
shipped dictionary and the real alias merge (`ShippedTapDictionary.withContractionAliases`, which
reads the production skip set by reflection, so the test runs the shipping rule rather than a copy):

- **the evidence, from the assets themselves**: the full table maps `lets` → `let's`; the pairing data
  lists `let's` as one of `lets`' variants; the curated non-paired table omits it; and it is the
  **only** key the full table has that the curated table does not; and it ships at rank 121
  (frequency 528,100);
- `autoCorrect("lets" | "Lets" | "LETS")` returns the word unchanged;
- the alias map no longer carries `lets` (and still carries `dont`);
- the feature still works for bases that are not words: `dont`→`don't`, `Dont`→`Don't`,
  `theres`→`there's`, `couldnt`→`couldn't`, `oclock`→`o'clock`, `im`→`I'm`;
- the contraction is still one tap away: `ContractionInjectionPolicy.injectableVariants("lets",
  ["let's"])` returns `let's`;
- **drift guard**: every base in the skip list must appear in both the full table and the pairing
  data, so an entry added without paired evidence fails rather than silently disabling a correction
  the keyboard should make.

## Seen, not changed

- **`hes`, `shes`, `intl` are paired and left alone.** They are not English words; replacing them is
  the feature. The distinction the round relies on — paired *and* a word in its own right — is a
  judgement about the word, not something the pairing file can tell you.
- **The English contraction table carries French-phrase keys whose bare forms are real words.**
  `dart` → `d'art`, `sharia` → `shari'a`, `shias` → `shi'as`, `shiism` → `shi'ism` (and `norwester`,
  `entracte`). `dart` is rank 159 and `sharia` rank 160 in the shipped dictionary; typing "dart" and
  pressing space commits "d'art" today. Unlike `lets`, the pairing data calls these **non-paired**,
  so the bar replaces them too — fixing them means changing the contraction data (and the bar's
  transform with it), which is a data round with its own drift tests, not a one-line change here.
- **`cant` and `wont` stay non-paired.** Both are words (a cant phrase; his wont), and both are
  overwhelmingly typed meaning the contraction. The curated non-paired table lists them, the pairing
  table does not — the data has made this call deliberately, and the bar offers the contraction
  either way. Changing it is a data decision, recorded here rather than taken.
- **The other languages are untouched.** The pairing file is the English one, and the fr/it pairings
  files share no keys with their typing tables, so the skip list stays an English concern.

## Not verified

Compiled and unit-tested in CI against the shipped assets through the production entry point
(`autoCorrect`, the function the space path calls); not typed on a phone.
