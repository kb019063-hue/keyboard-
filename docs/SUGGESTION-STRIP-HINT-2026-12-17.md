# The empty strip said "Swipe to type" with swipe typing switched off

Audit item 30 · 2026-12-17 · branch `arena/4011c6c6-keyboard`

## What the user was told

The suggestion row keeps its 40 dp band all the time (the owner's *"it still moves when typing"*
fix), and when it has no word, suggestion, message or chip it prints a placeholder. For a field with
nothing before the caret that placeholder was, unconditionally:

> Swipe to type

`SuggestionStripBandPolicy` documents the row as showing *nothing at all* "when word prediction and
swipe typing are both off — those keyboards are built without the row", and the hint as *"the hint
this keyboard already shows in an empty suggestion bar"*. But the policy only ever looked at
`passwordField` and the text before the caret: it never asked whether swiping is enabled, and the bar
hard-coded `R.string.suggestion_strip_hint_swipe`.

## What the keyboard did

Settings → Swipe typing **off** is a supported configuration (word prediction stays on: tapping a
suggestion still works, and so does everything else in the strip). In that state the row is built,
the field is empty, `Placeholder.Hint` is returned, and the strip invites a gesture the keyboard no
longer decodes. A user reading "Swipe to type" concludes the keyboard is broken rather than that
they turned the feature off — the same class of defect as any other promise the build does not keep.

## What changed

* `SuggestionStripBandPolicy.Placeholder.Hint` now carries `swipeTypingEnabled`, and
  `placeholder(passwordField, textBeforeCursor, swipeTypingEnabled)` passes it through. The default
  keeps the long-standing text for any caller with no opinion.
* `SuggestionBar` holds the state (`setSwipeTypingEnabled`, the same pattern `setPasswordMode` uses)
  and `CleverKeysService` pushes it in from the live config next to
  `setAllowSwipeInPasswordMode(_config?.swipe_on_password_fields …)`. The view does **not** read the
  static config: `ConfigSnapshotRatchetTest`'s ARC-072 ceiling only ratchets down, and reaching for
  `Config.globalConfig()` here would have made `SuggestionBar.kt` the 25th consumer — the ratchet
  caught exactly that on the first push.

  The strip then prints **"Swipe to type"** while swiping types and **"Type to see suggestions"**
  when it does not.
* New base-only string `suggestion_strip_hint_type` — untranslated, like the hint it sits beside.

Nothing about the row's height, ownership or the magic-word echo changes; only which sentence the
empty field gets.

## Guard

`src/test/kotlin/tribixbite/cleverkeys/SuggestionStripHintCopyTest.kt` (registered in
`build.gradle`)

* the hint follows the setting for an empty field, and for a field whose text is unreadable (null);
* the setting cannot leak into password mode (`None`) or the last-word echo;
* `SuggestionBar` passes `swipeTypingEnabled = swipeTypingEnabledForHint()`, that helper reads
  `swipe_typing_enabled`, the swipe-off branch uses `R.string.suggestion_strip_hint_type`, and the
  old hard-coded `showPlaceholder(context.getString(R.string.suggestion_strip_hint_swipe)…)` call is
  gone;
* the two sentences say only what their mode does: the swipe hint names swiping, the other does not
  mention swiping at all, and points at typing and suggestions instead.

`SuggestionStripBandPolicyTest`'s existing cases were updated for the parameterised `Hint`.

## Dev note

A placeholder is copy with a precondition. Whenever a string describes an action ("swipe", "tap",
"long-press"), check at render time that the action is still enabled — the settings screen is one
toggle away from making it a lie, and the disabled state is exactly when the text is most visible.

## Verification

`scripts/ci/offline/typecheck.sh setup && --tests`: only the expected unresolved
`Test`/`assert*`/`junit` noise for the new file, nothing new in `SuggestionBar.kt` or
`SuggestionStripBandPolicy.kt`. CI (Build APK, Emulator smoke, full unit-test suite) is the compile
proof.
