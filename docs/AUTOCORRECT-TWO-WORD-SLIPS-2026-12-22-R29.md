# Slips that dropped a space, round 29 (2026-12-22)

Started on `main` at `c00de7e`, on a branch of its own. Nothing here was tried on a phone.

## Why this was the next gap

Round 28 pinned the typing-slip classes the boundary already corrects and fixed the misspellings
the bundled dictionary carried. It left one class named and unfixed, because the correction needs a
different shape of answer: **slips that dropped a space** — `alot`, `aswell`, `ofcourse`,
`thankyou`, `everytime`.

Every other correction in the keyboard is one word into one word, and the typo engine can only
answer that way. Measured on the shipped `en_enhanced.bin`: `autoCorrect("alot")` = **`lot`** — the
sweep deletes the leading word. So typing `alot` and pressing space committed `lot`: the keyboard
did not leave the slip alone, it silently threw a word away.

## Fixed

| # | What was wrong | What happens now |
|---|---|---|
| 1 | **A slip that dropped a space could only be answered with one word.** `alot` + space committed `lot` (the sweep's nearest single-word answer: one deletion, cost 1.5); `aswell`, `ofcourse`, `eachother`, `noone`, `thankyou` had no two-word answer available at all, and four of them (`everytime`, `infact`, `inspite`, `thankyou`) are *words in the bundled dictionary*, so round 28's short-circuit kept them too. | `SplitCorrections` (pure, curated, 14 entries) answers in `SpaceCommitResolver` **before** the single-word correction. The bar highlight and the space/punctuation path share that resolver, so they still agree on what a boundary commits — the invariant `SpaceCommitWiringTest` exists to protect. The typed capitalisation is carried onto the two words (`Aswell` → `As well`, `NOONE` → `NO ONE`), and every guard that stops a correction stops a split: autocorrect off, terminals, a held joiner's unmerged tail, and a non-prose token (`user@alot` keeps its token). |

The 14 entries, each with both halves in the shipped dictionary: `alot` → `a lot`, `abit` → `a bit`,
`alittle` → `a little`, `aswell` → `as well`, `atleast` → `at least`, `eachother` → `each other`,
`everytime` → `every time`, `infact` → `in fact`, `infront` → `in front`, `incase` → `in case`,
`inspite` → `in spite`, `noone` → `no one`, `ofcourse` → `of course`, `thankyou` → `thank you`.

Deliberately **not** split: `alright`, `anyways`, `already`, `cannot` (standard or accepted single
words — rewriting them would be the keyboard arguing with the dictionary), and `atall`, `aslong`,
`inorder` (rare as joined strings; an entry would be a guess).

## One detail that had to change with it

The correction path learns the committed word for the next-word model. A split commits **two**
words, and the context window holds one word per entry, so `updateContext` now receives
`correctedWord.substringAfterLast(' ')` — `lot`, not `a lot`. The full text still goes to
`setLastAutoInsertedWord`, so the bar's undo and the backspace undo replace the whole `a lot` with
`alot`.

## Tests

New pure-JVM class `SplitCorrectionsTest` (registered in `runPureTests`):

- every answer is exactly two lowercase words, never the key itself; the table stays ≤ 32 entries,
  has no shared answers and no chains;
- the 14 everyday slips are pinned by name (adding one is a deliberate edit);
- `fixFor` is case-insensitive and refuses `alright`, `anyways`, `atall`, `a lot`, `alot ` and
  ordinary typos;
- the resolver commits `a lot` for `alot` **without calling the single-word correction at all**,
  carries capitalisation (`As well`, `NO ONE`), still answers an ordinary typo through
  `autoCorrect`, and keeps every guard: autocorrect off, terminal, unmerged stem, non-prose;
- source pins: the table is asked before `autoCorrect(typed)`, the non-prose guard is on the split,
  and the learning call passes the last word.

`AutoCorrectEndToEndTest` (mock runner, the real dictionary):

- the whole table resolves to its two words through `SpaceCommitResolver` with the real predictor
  behind it, and any wrong row reports what the single-word sweep would have said;
- `autoCorrect("alot") == "lot"` is pinned as the reason the table exists — if the sweep ever
  answers `a lot` itself, that test fails and the table can be retired.

## Seen, not changed

- **The strip renders a two-word entry.** The highlighted correction for `alot` is `a lot` — one
  bar entry containing a space, which is what space and a delimiter will commit. The span and the
  undo tile carry the same text, so nothing diverges; whether the strip's typography likes it is a
  visual question, not a correctness one.
- **Prediction does not suggest splits.** Typing `alot` and stopping shows whatever the bar shows
  today; the split is applied at the boundary, like every other correction.
- **Two-word *insertions* that are not these slips** (`aslong`, `inorder`) are left to the sweep.
- **Swipe-committed and tapped words are not split.** Those paths commit what the user chose; the
  boundary decision is for typed words.

## Not verified

Compiled and unit-tested in CI; the `alot` → `lot` measurement came from the failing probe run on
the shipped dictionary, not from a phone.
