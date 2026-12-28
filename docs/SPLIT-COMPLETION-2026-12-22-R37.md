# The strip offers the slip while it is still being typed — round 37 (2026-12-22)

Started on `main` at `9adf9ee`, on a branch of its own. Nothing here was tried on a phone.

## Where this came from

Rounds 32, 34, 35 and 36 each closed with the same paragraph, and round 35 wrote it plainly:

> **The strip could offer the split instead.** `every time` in one chip, which is what the space
> commits, is the ideal answer; it is a bigger change than it looks because a suggestion is inserted,
> re-cased, learned and possibly autocorrected as ONE token downstream.

That is this round. Two things made it smaller than it looked when it was deferred:

1. **A phrase already travels the suggestion path.** Since round 29 the space-commit preview has
   *inserted* `in fact` into the row (`BarHighlightPlanner.plan`) and expected a tap on it to work:
   `Suggestion.parse` reads anything without a protocol prefix as an ordinary `Word`, and the commit
   path replaces the tracked partial with the tapped text. So "one chip that writes two words" is
   already shipped behaviour — what was missing was producing it *before* the whole slip had been
   typed.
2. **Learning was the one real catch**, and it is a three-line fix rather than a redesign: the tap
   path learned the tapped string as one token. Details below.

## What was wrong

Round 35 stopped the bar offering the joined form of a two-word slip. Correct — but it left the
moment before that empty:

| typed | the bar showed | the user was heading for |
|---|---|---|
| `infac` | nothing at all (round 35 removed `infact`; `infac` is not a word) | `in fact` |
| `everyt` | `everything` only | `every time`, as likely as `everything` |
| `than` | `thanks`, `thank`, `thankful` | `thank you` |

The only way to discover the split was to type the entire slip (`infact`) and read the chip the
space-commit preview inserted — the one moment the user no longer needs to be told. Worse, R36's
filter made the `infac` row *empty*, which is the shape round 35 called "the worst shape a trap can
take" from the other side: a bar with nothing in it while the user is three letters from a phrase.

## Fixed

| # | What was wrong | What happens now |
|---|---|---|
| 1 | **The slip was only offered once it had been typed in full.** | New `SplitCompletion` offers the two-word form as a completion chip — `in fact` for `infac`, `every time` for `everyt`, `thank you` for `than` — appended to the row. It is an offer the user taps, never the highlight: space still commits what `SpaceCommitResolver` says, and space does not split a half-typed slip. |
| 2 | **A tapped two-word chip was learned as one token.** `recordSelection("in fact")` put a phrase into a table scored per word, and `updateContext("in fact")` put a space into a unigram context entry — while the space bar's own split learned `a lot` by its last word. | `SplitCorrections.learnedTokenOf` is now the one answer both paths use: the context window and the verified-word receipt get the LAST word (`fact`), and a phrase is not recorded as an adaptation selection at all — the user typed a half-word, not this word. Single-word commits are unchanged (the token is the word). |

## The four conditions on the offer

Each one is a rule from an earlier round, applied to the new chip — which is why the chip cannot
become the thing those rounds removed:

| condition | why |
|---|---|
| **Autocorrect is on** (`config.autocorrectEffective`, so incognito counts) | The chip writes exactly what the boundary would write if the whole slip were typed. With autocorrect off the boundary keeps `infact`, so the bar must not argue with the setting — rounds 32–36's rule, now applied to this chip. |
| **The prefix names exactly one slip** | `inf` is heading for `in fact` *or* `in front`. The bar does not guess; one more letter settles it (`infa`, `infr`). Today the four-letter floor already excludes `inf`, and no four-letter prefix in the table is ambiguous — the rule is there so that adding an entry cannot make the bar pick a phrase arbitrarily. |
| **The slip is not the user's own word** | Round 35's exemption: a hand-added `everytime` is not a slip, so nothing offers to split it. |
| **The token is prose** | The split itself is refused in a URL/email/path token and in a terminal. Same two guards here, so the chip cannot appear where the space bar would have kept the word. The terminal half is the caller's (it already knows); the non-prose read is lazy and runs on the main thread only once a slip matched. |

**Four letters minimum.** `MIN_TYPED_LENGTH = 4`: at three characters the bar is still guessing the
word itself (`alo` → `along`/`alone`/`aloft`; `tha` → `that`/`than`/`thanks`), and a phrase chip there
would be the keyboard inventing intent. A consequence, recorded rather than hidden: the two shortest
slips, `alot` and `abit`, have no four-letter proper prefix, so they get no completion chip — their
only presentation remains the space-commit chip after the slip is typed in full.

The chip carries the typed text's capitalisation onto both words through the same
`SpaceCommitResolver.preserveCapitalization` the boundary uses (`Infa` → `In fact`, `INFA` → `IN FACT`),
and its provenance is `TYPO_CORRECTION` naming the typed text, the same origin the preview's own chip
uses for the same phenomenon. It is dropped when the row already carries the same phrase (a personal
dictionary may hold `in fact` as an entry, and a prediction then carries it). It is appended with the exact-add score convention (listed, not
ranked), so it never displaces a real completion — and if the sweep also has an opinion about the
half-typed word, that correction keeps the highlight while the chip rides along at the end: the two
answer different questions (what SPACE writes, what a TAP writes).

## Tests

New `SplitCompletionTest` (pure JVM — the table and the casing rule are the whole input):

- **exhaustive over the table**: for every slip and every proper prefix of at least four letters, the
  offer is that slip's chip when the prefix names exactly one slip and nothing otherwise; the whole
  slip is never offered (the preview owns it);
- `alot`/`abit` have no completion prefix (the recorded consequence above);
- an ambiguous prefix offers nothing, and one more letter settles it (`infa`/`infr`);
- nothing below four letters, and no chip for a token that is not letters;
- each of the four gates, plus the laziness of the non-prose read (an ordinary word never asks) and
  the fact that the user-word predicate sees the whole slip, not the prefix;
- the chip carries capitalisation onto both words, is exactly two words, and `Suggestion.parse` reads
  it as an ordinary bar `Word` (no new protocol — the tap is the commit path that already exists);
- `SplitCorrections.learnedTokenOf` for phrases, single words, padding and the empty string.

New `SplitCompletionWiringTest` (source scans, project root as CWD): the offer is decided in exactly
one helper, which asks all four questions; the chip counts as "something to show" in the bar's
empty-row early return (without that, `infac` — whose row round 35 emptied — would clear the bar and
never post the chip); the main-thread pass asks the prose guard before showing it; the chip is
appended, scored 0 and named.

`SplitCorrectionsTest`'s pin moved with the code: a split is still learned by its last word, now
through `SplitCorrections.learnedTokenOf`.

## Seen, not changed

- **The swipe paths never see the chip.** It is produced in the tap-typing bar's worker, not in
  `WordPredictor`, so swipe alternates and next-word predictions are untouched — still the open lead
  from rounds 32–36.
- **The dictionary still carries the 13 misspellings** and the joined forms of four slips, so
  prediction would still offer `everytime`/`infact` were it not for rounds 32/35's filter. The
  generator (`scripts/generate_binary_dict.py`) remains the long-term fix, and it is deliberately not
  attempted here: removing words shifts every downstream rank in a 98,181-word asset.
- **`alot` → `a lot` in a terminal is still not offered** (a phrase has no place in a shell token).
  Nothing else rewrites it there either: `SpaceCommitResolver` returns KEEP for a terminal before
  any correction runs, so the word is committed exactly as typed. (This note originally repeated
  round 35's claim that "the single-word sweep runs" in a terminal; it does not — corrected
  2026-12-22 in round 39.)

## Not verified

Compiled and unit-tested in CI. The rule is pure and driven against the real table; the wiring is
pinned by source scans, and the commit path the chip's tap uses is the one the preview's chip has used
since round 29. Nothing here was typed on a phone.
