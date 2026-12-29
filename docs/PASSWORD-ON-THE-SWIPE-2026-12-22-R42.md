# A password is never corrected, on the swipe bar too (R42, 2026-12-22)

## The defect

Nothing may rewrite what the user enters in a password field. That promise is kept by three
different mechanisms, and each of them covers a different entry point:

| entry point | how the refusal is made |
|---|---|
| typing (`handleRegularTyping`) | returns on `isPasswordMode` before any table is consulted, so the space path is never reached |
| Enter / IME action (`correctWordBeforeAction`) | refuses on `isPasswordMode` outright |
| the bar | never painted in a password field (`excluded = isPasswordMode \|\| SuggestionBar.isPasswordField(...)`) |
| **swipe auto-insert** | **nothing** — only the terminal and non-prose guards |

The swipe path is the one entry point a password field can reach, because it is the one the user
*opts into* there (`swipe_on_password_fields`). They do so precisely because a password is usually
not a word, so the decoder is the only way to enter it by gesture at all — and then the last thing
the keyboard does before writing it is ask the predictor to "correct" it. `hunter` arrives as
`hunted`, a digit-free password such as `letmein` or `hunter` is not caught by the non-prose guard,
and the user sees a password they did not type, in a field where nothing else is corrected at all.

Round 41 fixed the same site's non-prose hole. This is the neighbouring one: the refusal list at
`onSuggestionSelected`'s final autocorrect was terminal, non-prose — and no password state.

## The fix

`inPasswordField` was already computed in this method for the learn funnel (W8), but **after** the
autocorrect block. It is now read once, above it, and both consumers use it:

```kotlin
val inPasswordField = isPasswordMode || SuggestionBar.isPasswordField(editorInfo)
...
if (config.swipeFinalAutocorrectEffective && ... != null &&
    !isTerminalEditor(editorInfo) &&
    !inPasswordField &&
    !AutocorrectContextGuard.isNonProseContext(processedWord)
) { ... }
```

Both halves of the detection are kept (`isPasswordMode` from `onStartInputView`, and the live
`EditorInfo` for the moment before it arrives), the same pair the swipe entry's D2 guard uses.

## Tests

`LearningFunnelBookkeepingTest`, in the W8 (password) section, driving the real swipe auto-insert
(`handleSwipePredictionResults` → `onSuggestionSelected(isManualSelection = false)`):

| test | asserts |
|---|---|
| `aSwipedPasswordIsNeverCorrectedOnItsWayIn` | `swipe_on_password_fields` on, `autoCorrect("hunter") == "hunted"` → editor is `hunter ` |
| `theSameSwipeInAnOrdinaryFieldIsStillCorrected` | the same stub in an ordinary field → editor is `hunted ` |

The second is the control: without it, a guard that refused every swipe would pass the first test.

## The audit this corrects

`docs/AUTOCORRECT-WIRING-AUDIT-2026-12-17.md` says of the space path's gate:

> `autocorrectEnabled = config.autocorrectEffective` — incognito and password fields close it

The first half is right; the second is not. `Config.autocorrectEffective` is
`IncognitoPolicy.allows(autocorrect_enabled, incognito_enabled)` — **incognito only**. Password
fields never close that fold; they are closed one step earlier, by `handleRegularTyping`'s own
return and by `correctWordBeforeAction`'s flag. That difference is exactly why the swipe path, which
asks none of those questions, kept correcting: the fold the audit described does not exist to be
inherited. The audit line now carries the correction in place.

## Seen, not changed

* **`BlindFieldPolicyTest` still sets `swipe_final_autocorrect_enabled` without mirroring the
  `swipeFinalAutocorrectEffective` fold** (round 41's note). Its `tap()` helper passes
  `isManualSelection = true`, which skips this block anyway, so turning the fold on there needs its
  own case rather than a rider.
* **A password's *learning*** is already refused by W8 and covered; only the correction was missing.
* **The dictionary asset** (13 misspellings, 4 joined forms) and the **Arabic one-letter prefixes**
  remain as in rounds 39–41.
