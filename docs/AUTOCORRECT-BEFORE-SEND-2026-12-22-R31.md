# The word you send, round 31 (2026-12-22)

Started on `main` at `175d8be`, on a branch of its own. Nothing here was tried on a phone.

## The boundary that was left

Rounds 27–30 covered a word finished by a **space** and by **punctuation**, and what happens when
you undo the correction. One boundary was left, and it is the most common one in a chat: the word
you **send**.

Enter is a key event and the IME action is an editor action. Neither is typed text, so neither ever
reached `handle_text_typed` — and `CommitTrigger` (round 27) deliberately excludes a newline.
`tbe` + Send went out as `tbe`, in exactly the flow where no space, no delimiter and no suggestion
tap can catch it.

There was a reason, and it was written down. `flushPendingTypedWord`'s contract, from the W5
learning audit:

> No autocorrect runs: Enter/finish must not rewrite text, so the word is learned as typed, like a
> space-completed word autocorrect left alone.

That is right for **finish** — closing the keyboard or leaving the field must not edit text the user
has walked away from. It is not right for Enter and Send: the user is still writing that sentence,
and the hook runs *before* the newline or the action goes out, while the editor still ends with the
word.

## Fixed

| # | What was wrong | What happens now |
|---|---|---|
| 1 | **A typo sent with the message was never corrected.** `tbe` + Send committed `tbe`: Enter and the IME action are not typed text, so the correction path never saw the word — and the learn flush then taught that typo to the context and vocabulary models, so the next prediction leaned towards it too. | `correctWordBeforeAction` runs first in `onEditorWordBoundary`, through the same single decision the space bar and the bar highlight use (`resolveSpaceCommit`, memoized). The editor is rewritten from the typed word to the corrected one (`tbe` → `the`) **before** the newline/action is sent, the corrected word is what the learn funnel sees, and the typo is no longer learned. |

Everything that keeps it honest:

- **Finish still never rewrites.** `flushTypedWordOnFinishInput` (field switch, keyboard hidden) is
  untouched; only the Enter/IME-action hook corrects. The narrowed rule is written where the old one
  was.
- **Every typing-path guard applies**: nothing in a password field, nothing in a terminal (`ls` is
  not a word to fix), nothing for an unmerged joiner tail (W7), nothing in a non-prose token
  (`user@tbe` keeps its token), nothing when the tracker's word is not the current word.
- **The editor must still end with the word**: `WordAtCaret.check` refuses to rewrite when the app
  changed the text or the caret moved — the same check the space path makes.
- **No undo state.** A backspace after Enter belongs to the next line; offering to revert a word on
  the previous one would rewrite text the user has left. `setLastAutoInsertedWord`,
  `setLastAutocorrectOriginalWord` and `setLastAutocorrectTrigger` are deliberately not set here.
- `KEEP` (nothing to correct) is the common answer and does nothing: the memoized decision is a
  dictionary lookup the bar already ran.

## Tests

New pure-JVM class `ActionBoundaryCorrectionTest` (registered in `runPureTests`); the handler itself
needs a live `InputConnection` and IME, so what is pinned is the wiring, source-scan the way
`SpaceCommitWiringTest` does it:

- the correction runs **before** the learn flush in `onEditorWordBoundary`;
- **finishing never rewrites**: `flushTypedWordOnFinishInput` does not call the correction at all;
- the correction goes through `resolveSpaceCommit`, refuses `KEEP`, checks the editor with
  `WordAtCaret.check` and rewrites with `WordAtCaret.replace`;
- every guard is present (password, joiner stem, tracker word, terminal, non-prose);
- **no undo state is set** in the function body — asserted as an absence of all four setters;
- the corrected word is what `updateContext` learns, and the pending word is cleared;
- `KeyEventHandler.currentEditorInfo()` exists and is what the correction uses (the hook carries only
  the connection);
- the narrowed rule is documented where the old one was.

## Seen, not changed

- **No bar undo tile for a boundary correction.** The action is about to send the text; an undo
  offer would either be wiped by the action or, worse, survive to the next field.
- **`onExplicitEdit`** (which clears the predictor's context) is unchanged — the correction runs on
  the word boundary hook, not there.
- **Swipe-committed and tapped words** are not touched by this path; they never pass through it.
- **A typo sent on purpose** (in a field where autocorrect is on and the word is not a dictionary
  word) is now corrected. That is the point of the round, and it is the same policy a space has; the
  way to keep an unusual word is to add it to the personal dictionary, exactly as before.

## Not verified

Compiled and unit-tested in CI; the hook ordering is taken from `KeyEventHandler` (both callers
invoke the boundary *before* the newline/action is sent) and the rest is covered by source pins, not
by typing on a phone. `KeyEventHandlerLearningHooksTest` still passes unchanged: the hook signature
did not change.
