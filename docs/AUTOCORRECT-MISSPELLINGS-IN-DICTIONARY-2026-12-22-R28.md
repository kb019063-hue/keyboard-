# Typing mistakes, round 28 (2026-12-22)

Started from the owner's clarification on `main` at `90786b8`, on a branch of its own. Nothing here
was tried on a phone.

> `tbe` → `the` was an example though it's not only the thing. Another example `imporrt` `import`.
> What I fully want is that the keyboard correct typos and mistakes.

Two questions are hiding in that: *does the correction generalise past the word that started it?*
and *what mistakes does it still not reach at all?* The first is a claim to verify, the second is
where the defect was.

## 1. It generalises — verified, not asserted

Nothing in the correction path names a word. `CommitTrigger` (round 27) decides **when** to ask;
the answer is always `WordPredictor.autoCorrect`, which is the whole typo engine: the
doubled-letter collapse (step 1.4), the dropped-double margin (step 1.45) and the neighbouring-key
sweep. `AutoCorrectEndToEndTest.typingSlipClasses_allCorrectOnSpace` pins one real example of each
class on the shipped `en_enhanced.bin` with the shipped knobs, and every one of them already
commits correctly:

| Slip | Typed → committed |
|---|---|
| doubled letter, mid-word | `imporrt` → `import` |
| doubled letter, at the end | `committ` → `commit` |
| swapped pair | `teh`, `waht`, `wrold`, `langauge`, `recieve`, `thier`, `yuo` |
| one wrong key | `tbe` → `the` |
| missing letter | `becuse`, `somthing` |
| dropped double | `adress`, `helo`, `tomorow`, `begining` |
| extra letter | `abnout` → `about` |
| capitalisation | `Imporrt` → `Import`, `Teh` → `The`, `IMPORRT` → `IMPORT` |

The doubled-letter cases are the structural step 1.4: removing one half of `rr` gives a dictionary
word, and that is an exact letter match at edit distance 1, so it wins outright (`imporrt` →
`import`, `committ` → `commit`). The dropped doubles go through 1.45's frequency margin
(`helo` → `hello`); the swapped pairs and single wrong keys go through the sweep.

## 2. The gap: misspellings the dictionary itself contains

Step 1 of `autoCorrect` returns the typed word unchanged when the dictionary has it — right for
real words, and fatal for the misspellings the corpus let into the asset. Those are the **only**
mistakes no boundary, rule or eval could ever reach: they never reach one, because they are "valid
vocabulary".

Measured on the shipped asset (98,181 words, parsed with the production `BinaryDictionaryParser`
layout): of 115 curated common English misspellings, **17 are words in `en_enhanced.bin`**, and 13
of those are unambiguously wrong spellings of a 1.6–2.9× more frequent canonical word:

| Typed (in the dictionary) | Committed | Frequency, typed → canonical |
|---|---|---|
| `untill` | `until` | 298,000 → 688,000 |
| `occured` | `occurred` | 274,600 → 535,900 |
| `occuring` | `occurring` | 227,800 → 446,200 |
| `accomodate` | `accommodate` | 223,900 → 454,000 |
| `accomodation` | `accommodation` | 212,200 → 457,900 |
| `tommorow` | `tomorrow` | 204,400 → 602,200 |
| `wierd` | `weird` | 247,300 → 571,000 |
| `publically` | `publicly` | 259,000 → 493,000 |
| `grammer` | `grammar` | 255,100 → 477,400 |
| `dissapointed` | `disappointed` | 235,600 → 512,500 |
| `embarassed` | `embarrassed` | 223,900 → 457,900 |
| `millenium` | `millennium` | 247,300 → 407,200 |
| `prefered` | `preferred` | 212,200 → 500,800 |

The rest of the 115 are correctable already, because the asset does **not** contain them
(`recieve`, `definately`, `wich`, `seperate`, `adress`, `imporrt`, …) — which is why the ordinary
rules handle them.

## Fixed

| # | What was wrong | What happens now |
|---|---|---|
| 1 | **A misspelling inside the bundled dictionary could never be corrected.** `untill` + space committed `untill`, `occured` stayed `occured`, at every boundary and with any setting. The dictionary's own contents outranked every correction rule, so the 13 words above (and any like them) were unreachable. | `KnownMisspellings` (pure, curated, 13 entries) is consulted **before** step 1's in-dictionary short-circuit and returns the canonical spelling, carrying the typed capitalisation (`Untill` → `Until`, `UNTILL` → `UNTIL`). The user's own words still win (a hand-added "Grammer" stays, exactly as step 0's contraction aliases keep a hand-added word), a canonical spelling the user disabled is not offered, and autocorrect off means off. |

## Tests

New pure-JVM class `KnownMisspellingsTest` (registered in `runPureTests`):

- the table is small (≤ 32), lowercase letters only, never maps a word to itself, has no shared
  targets and no chains;
- **exactly the 13 measured entries** — the set is pinned, so adding one is a deliberate edit with
  a measurement behind it;
- `targetFor` is case-insensitive; real words (`calender`, `wether`), two-word answers
  (`everytime`, `alot`), correctly spelled words and ordinary typos are all `null`;
- source pins: the table is consulted **before** the in-dictionary short-circuit, the user-word
  guard is there, the disabled-target guard is there, and capitalisation is carried on the answer.

`AutoCorrectEndToEndTest` (mock runner, the real shipped dictionary):

- every entry of the table corrects, plus `Untill` → `Until` and `UNTILL` → `UNTIL`;
- the exclusions are pinned as kept: `calender`, `wether`, `everytime`;
- a hand-added `untill` is kept; a disabled `until` means `untill` is kept; autocorrect off keeps it;
- the typing-slip class table from §1.

## Seen, not changed

- **Prediction still offers them.** `untill` and friends are words in the tap dictionary, so the
  suggestion bar can still complete a prefix to one. Fixing that means fixing the asset, not the
  correction path.
- **The asset is the real fix.** These 13 rows are a stop-gap: the proper change is the dictionary
  generator dropping corpus misspellings (`scripts/generate_binary_dict.py`'s source list), which
  would also stop them being predicted. Out of scope for a behaviour fix, and it would move every
  frequency the evals are pinned to.
- **Real words stay.** `calender` (a machine that presses paper) and `wether` (a castrated ram) are
  the commonest misspellings of `calendar` and `whether`, and rewriting a word a user may have
  meant on purpose is worse than leaving a slip alone.
- **Two-word corrections are not attempted.** `everytime` → `every time`, `alot` → `a lot`,
  `aswell`, `atleast`, `incase`, `infront`: the correction path writes one word back, and splitting
  a token needs its own display and undo rules.
- **`DroppedDoubleMarginEval`'s `occured` probe** now reports the table's answer as its baseline
  instead of the step-1 keep. That eval is env-gated and skipped in CI; its gate is about the
  dropped-double rule, not about dictionary-resident words.

## Not verified

Compiled and unit-tested in CI; the dictionary measurement above was made against the shipped asset
with the production parser's byte layout, not by typing on a phone.
