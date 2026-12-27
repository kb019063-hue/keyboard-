# Autocorrect on a delimiter, round 27 (2026-12-22)

Started from the owner's report, on `main` at `f2e1fb8`, on a branch of its own. Nothing here was
tried on a phone.

## The report

> In the popular keyboard, if I type `tbe` and then press **space**, it fixes it to `the` without me
> tapping the suggestion. And if I type a **single delimiter like a bracket**, it fixes it too.
> I hope mine does that.

Two halves, and they turned out to be different answers.

- **Space already worked.** Typing `tbe` then space commits `the` — the correction is decided at
  `SpaceCommitResolver` and written back over the word plus its space. `AutoCorrectEndToEndTest`
  now pins the owner's exact word (`tbe` → `the`, `Tbe` → `The`) against the real shipped
  dictionary, so that half is a test rather than a claim.
- **A delimiter did not.** Typing `tbe` then `(` left `tbe(` in the field.

## Why a delimiter did not correct

Every single non-letter character arrives on the same typing path — `text.length == 1 &&
!text[0].isLetter()` — and that path decided what to commit with `if (text == " ")`, everything else
falling through to `SpaceCommit(KEEP, …)`. For `(`, `)`, `.`, `,`, `"` the keyboard still *learned*
the word (`updateContext`, `rememberVerifiedWord`, `rawLearnToken`) and still recorded swipe offers;
it simply never asked whether the word was a typo. The gate was literal, and it named one character.

The reason it was literal is the arithmetic behind it: the trigger character is **already in the
editor** when the handler runs, so the rewrite deletes `word.length + 1` and writes the corrected
word back — the old code wrote `"$corrected "`, a space, because a space was the only trigger.

## Fixed

| # | What was wrong | What happens now |
|---|---|---|
| 1 | **A word finished by punctuation was never checked for a typo.** `tbe(` stayed `tbe(`, `tbe.` stayed `tbe.` — the word was ended, the correction was not looked for, because the typing path asked `text == " "`. | `CommitTrigger` (pure, [tested](#tests)) names the characters that both finish a word and may carry its correction, and the typing path asks it instead of the space bar. The same `SpaceCommitResolver` answer the bar highlighted is reused — so autocorrect-off, terminals, incognito/non-prose tokens, joiner stems (`stemUnmerged`), the user's `disabledWords` and the ranking budget all behave exactly as they do at a space. The character the user typed is put back unchanged: `tbe(` → `the(`, never `the (`. The Issue #72 I-word fix (`i(` → `I(`) rides the same rewrite. |
| 2 | **The undo tile would have deleted the user's bracket.** The bar offers the typed word back after a correction, and the undo deletes `word + 1` characters and writes `"$original "` — a space. For `the(` that would have dropped the `(`, and for the *lookup* (`deletionOf(… withSpace = true)`) it matched nothing at all, so tapping the tile did nothing. | `CommitTrigger.closingTriggerOf` + `WordAtCaret.deletionOfWordBeforePunctuation` find the punctuation that closed the word, and the undo deletes it with the word and writes the original back **with that same character**: `the(` → tap → `tbe(`. The space path is untouched (a space is deliberately not a "closing trigger" there — it has its own, older branch). |

### Which characters

`CommitTrigger.CORRECTION_PUNCTUATION` = sentence and clause punctuation `. , ! ? ; :`, brackets
`( ) [ ] { }` (both directions — `see (this)` finishes the word before the bracket as surely as
`(this)` does), and quotes `" ' ’ ‘ “ ” „ « »`.

Everything else is left alone on purpose:

- **digits** — `tbe5`, `h264`, version strings;
- **address / code / maths symbols** `@ / \ _ = + * # % & | ~ ^ $ < > -` — correcting `tbe` inside
  `user@tbe` or `tbe/` is the silent corruption the non-prose guard exists to prevent, and widening
  the trigger set is not the way to fix a missing correction;
- **letters** and **multi-character input** (a paste, a composed emoji): there is no single
  character to put back, and the emoji case would mis-slice a surrogate pair;
- **newline**: Enter is its own key event, and correcting across a newline in a message field is not
  what the bar offered either.

The `'` in the quote group is harmless for the joiner rule: an apostrophe or hyphen *inside* a word
is routed before this decision (W7), and a joiner with no word before it reaches a `currentWordLength
> 0` guard, so no correction is attempted there.

## Tests

New pure-JVM class `CommitTriggerTest` (registered in `runPureTests`), 11 tests: the space bar, the
punctuation, brackets both ways and the typographic quotes trigger; digits, the twenty code symbols,
letters, the empty string, a two-character string and an emoji do not; the trigger character is put
back unchanged (`the(` is not `the (`); `closingTriggerOf` finds the closing character and refuses a
space, a longer word (`them(`), trailing text (`the(l`), a bare word and a symbol that cannot trigger;
plus pinning tests over `SuggestionHandler.kt` and `WordAtCaret.kt` so the path cannot silently
return to `if (text == " ")` or to a hardcoded trailing space.

`WordAtCaretTest` gains the deletion the undo needs: `deletionOfWordBeforePunctuation` returns
`4 to '('` for `see the(`, ignores case (`THE}` → `}`), and refuses a space, a longer word
(`them(`), a symbol that cannot trigger (`the@`) and a bare word.

`AutoCorrectEndToEndTest` gains the owner's exact case against the real shipped dictionary:
`autoCorrect("tbe") == "the"`, `autoCorrect("Tbe") == "The"` (mock runner — `autoCorrect` logs
through `android.util.Log`).

## Seen, not changed

- **Backspace-undo across punctuation is two presses.** `backspace_undo_autocorrect` reverts when the
  corrected word is immediately before the caret (`the ` or a dropped space). After `the(` the first
  backspace deletes `(` and the second one reverts the correction. Nothing is lost and nothing is
  learned wrongly, but it is not the one-press revert of the space case; making it one press needs
  the trigger stored with the correction (a new `IReceiver` method and bridge forwarding) — worth a
  round of its own if the owner wants it.
- **Non-prose tokens keep their guards.** `CommitTrigger` decides *when to ask*; whether the answer
  is a correction is still `SpaceCommitResolver` → `WordPredictor.autoCorrect`, which already
  declines valid words, `disabledWords`, learned words and over-budget edits. No gate was loosened.
- **Auto-capitalisation after sentence punctuation** is untouched: this changes what happens to the
  **word before** the `.`, not what is typed after it.

## Not verified

Compiled and unit-tested in CI; the behaviour was reasoned from the source and covered by pure tests
and the dictionary-backed end-to-end test, not typed on a device. The one thing a phone would settle
quickly: whether the terminal / incognito / password exclusions still feel right when the trigger is
a bracket (they are the same code path, so they should).
