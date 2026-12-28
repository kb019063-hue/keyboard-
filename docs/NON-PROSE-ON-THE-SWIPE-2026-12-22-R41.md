# The swipe path joins the prose guard (R41, 2026-12-22)

## The defect

Three of the four places that ask `autoCorrect` for an answer refused to do it on a token that is
not prose. `AutocorrectContextGuard.isNonProseContext` — a digit or one of `./:@#?&=%~\…` in the
token — was read by

* the space path (`resolveSpaceCommit(...) { isNonProseContext(ic.getTextBeforeCursor(72, 0)) }`),
* the Enter / IME-action path (same read, `correctWordBeforeAction`),
* the bar's preview of what space would commit (`SuggestionHandler.kt:4156`, `:4162`).

The fourth — the final autocorrect applied to a swipe or strip word before it is committed
(`onSuggestionSelected`, `SuggestionHandler.kt:1626`) — knew only about terminals:

```kotlin
if (config.swipeFinalAutocorrectEffective && predictionCoordinator.getWordPredictor() != null &&
    !isTerminalEditor(editorInfo)
) { ... autoCorrect(processedWord) ... }
```

So `ls` in a shell was safe (a terminal is not prose) while `x86`, `node.js` or `w/` in an ordinary
field were not: the sweep was free to rewrite a token the user typed on purpose, and the space bar
would have refused the very same correction one keystroke later. Round 39 noticed this gap and
recorded it as seen-not-changed; this round closes it.

## The fix

One clause, and it reads the **word**, not the editor:

```kotlin
    !isTerminalEditor(editorInfo) &&
    !AutocorrectContextGuard.isNonProseContext(processedWord)
```

The scope difference is deliberate. The space and Enter paths correct *the token the user typed*,
and the editor is where that token lives, so they read it there through `getTextBeforeCursor(72, 0)`
— a lazy read they only make when a correction would actually fire. Here the word being corrected
*is* `processedWord` (the decoder's word, or the strip entry), so passing it to the same guard asks
exactly the same question with no editor round-trip on every commit, and no second definition of
"non-prose" to drift.

Note what the guard does **not** do: it does not look at the text *around* the commit. A prose typo
committed next to `v1.2.` is still corrected. Only the token about to be rewritten decides.

## Tests

`TerminalTypedWordTrackingTest` (mock runner; it already owns the swipe path's terminal guard and
the `autoCorrect` stub map):

| test | asserts |
|---|---|
| `swipeFinalAutocorrectNeverRewritesANonProseWord` | `x86` is committed verbatim, `xbee` never committed |
| `swipeFinalAutocorrectStillRewritesAProseTypo` | `recieve` still commits as `receive` |

The second is the one that keeps the fix honest: a guard that refuses *everything* would pass the
first test and switch the feature off.

## Seen, not changed

* **The terminal guard stays where it is.** Both guards are refusal lists on the same `if`; the
  terminal one is about *where* the word is committed, the non-prose one about *what* the word is.
* **The guard is per token, not per field.** A user word with a `.` in it is refused correction
  everywhere, which is the point — there is no field in which `node.js` should become `nodes`.
* **The strip entry that *extends* the typed word** (`x8` → `x86`) is covered by the same clause,
  because the strip's word is what gets corrected.
* **`scripts/generate_binary_dict.py`** for the 13 misspellings and 4 joined forms remains unrun
  (round 39's note).
* **Arabic attached one-letter prefixes** (`ChannelRanking.kt:27` TODO) remain.

## Why it took until now

The gap was findable by reading two `if` conditions side by side — which is how round 39 found it —
but not by any test: the space path's guard and the swipe path's guard each have their own test, and
each passes. Nothing compared them. R40's end-to-end section exists for this kind of seam; this
round is the first defect the campaign closed *because* that seam was written down.
