# The User tab's enable switch deleted the word on the tap

*2026-12-17, item 42 of the audit.*

## What the switch looked like, and what it did

Dictionary Manager shows three tabs with an enable switch per row, and one editable tab. The switch
is honest on **Active** and **Disabled**: `DisabledDictionarySource.setWordEnabled` writes a flag
into the per-language disabled-words set, `WordPredictor` reads that set before offering a word, and
flipping it back restores the word.

On the **User** tab the same switch was something else. `UserDictionarySource.toggleWord(word,
enabled = false)` calls `contentResolver.delete(UserDictionary.Words.CONTENT_URI, …)` — a permanent
removal from Android's user dictionary:

- **No confirmation.** The row's switch is a single tap; the delete went through before the row
  could show itself off. The delete button on the Custom tab asks first, for the same destruction
  (`dict_delete_word_title` / `dict_delete_word_message`).
- **No way back.** The switch cannot be switched on again because the row is gone, and `toggleWord(word,
  enabled = true)` had nothing to enable.
- **It has to be a delete.** Android's user dictionary has no disabled state, and `WordPredictor`
  deliberately lets words the user added override the disabled set (Issue #72: a word you added must
  not be silently suppressed by an old entry), so there is no flag to write instead.

That last point is why this was not fixed by "disable instead of delete": the alternative is either
deleting, or a promise the predictor does not keep. What was wrong is that the *irreversible* action
was reachable from an unconfirmed tap that reads as reversible.

## The fix

`WordTogglePolicy` (new, pure) states the meaning per tab and direction:

| tab | turning on | turning off |
|---|---|---|
| Active / Disabled | `TOGGLE` | `TOGGLE` |
| User | `NOTHING` | `DELETE_AFTER_CONFIRMATION` |

`WordListFragment.toggleWord` dispatches on it: the User tab's "off" now opens the same
`dict_delete_word_title` / `dict_delete_word_message` dialog the delete button uses, and dismissing
it reloads the row so the switch snaps back to the state the undeleted word still has
(`deleteWord` gained an optional `onCancel`). The other two tabs are unchanged.

## Guard

`WordTogglePolicyTest` pins the table (off on User = confirmed delete; on = nothing; other tabs =
toggle) and the wiring: the fragment must call `WordTogglePolicy.actionFor`, its toggle body must
contain the confirmation branch and the shared `deleteWord` dialog, and `UserDictionarySource` must
still delete on toggle — the reason the confirmation exists. If that ever becomes a real disable,
the test fails and is revisited rather than quietly keeping an extra dialog in the way.
