# Backspace right after a correction, round 30 (2026-12-22)

Started on `main` at `29f33f7`, on a branch of its own. Nothing here was tried on a phone.

## The wart round 27 left behind

Since round 27 a word finished by punctuation is corrected like a word finished by space: typing
`tbe(` commits `the(`. Round 27's notes said what was still wrong, in "seen, not changed":

> `backspace_undo_autocorrect` reverts when the corrected word is immediately before the caret
> (`the ` or a dropped space). After `the(` the first backspace deletes `(` and the second one
> reverts the correction.

Two presses, in the wrong order, and for the wrong reason. The undo's check was written when the
space bar was the only boundary it knew:

| State | What the check looked for | What `the(` looks like |
|---|---|---|
| space kept | text before the caret ends with `corrected + " "` | no — it ends with `(` |
| space dropped | text before the caret ends with `corrected` | no |

So the undo did nothing, the ordinary backspace deleted the bracket, and — worse — the tracked
correction stayed live. Once the bracket was gone the text *did* end with `the`, the "space dropped"
branch matched, and the **second** press reverted a correction the user had already moved past.

## Fixed

| # | What was wrong | What happens now |
|---|---|---|
| 1 | **A correction carried by punctuation could not be undone by backspace, and its tracking outlived its own character.** `the(` + backspace deleted the bracket and left the correction tracked; the next press then reverted the word instead of deleting a letter. | The character that finished the corrected word is recorded with the correction (`' '` for the space bar, `'('`, `.`, `!` … for punctuation) and travels to the undo through `IReceiver.getLastAutocorrectTrigger()` → `KeyboardReceiver` → `wiring/KeyEventReceiverBridge`. `BackspaceUndoPlan` (pure) decides, from the text before the caret, the corrected word and that character, what one press deletes — so `the(` → `tbe` in **one** press, exactly like `the ` → `tbe`. Once the bracket is gone the tracked correction no longer matches anything and cannot fire. |

The bracket is not written back, because the space is not written back either: the user asked for
the correction to be undone, and they were about to type something else anyway. Every branch the
space bar had is unchanged, including gh #151's "the editor dropped the space" case, and an editor
that reports no text is still left alone.

## Tests

Added to `BackspaceUndoTest` (pure JVM, already registered):

- the trigger is stored on the tracker and cleared by `clearAutocorrectTracking()` and `clearAll()`;
- `BackspaceUndoPlan`'s matrix — space kept → `Undo(4, ' ')`; editor-dropped space → `Undo(3, null)`
  with and without a recorded trigger; punctuation → `Undo(4, null)` for `(`, `.` and `!`;
- **the surprise is pinned as gone**: `see the` with a `(` trigger, and `see the ` with a `(`
  trigger, and `see the)` (a different character where the trigger was) all do nothing;
- other text, an empty corrected word, and an unreadable editor do nothing;
- source pins for the whole wire-up: the `IReceiver` declaration, the `KeyboardReceiver` override,
  the bridge delegation, the handler's use of the plan and `plan.deleteCount`, and
  `SuggestionHandler` recording `text.getOrNull(0)` with the correction.

## Seen, not changed

- **The bar's undo tile** is a separate path (`handleAutocorrectUndo`, `WordAtCaret`) and already
  handles punctuation since round 27; it is untouched here.
- **`BackspaceUndoInstrumentedTest`** is device-only and does not run in CI; the behaviour above is
  covered by the pure plan tests and the source pins, not by an emulator run.
- **A re-typed space after an undo** still re-runs the correction (`the` + space asks the same
  question again) — unchanged, and it is what keeps the bar and the key in agreement.

## Not verified

Compiled and unit-tested in CI; the two-press behaviour being replaced was described from the
source (the plan's matrix), not observed on a device.
