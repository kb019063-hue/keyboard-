# Password fields and the learning funnel (2026-12-17)

Audit of the password-field policy, the last "fold exists but a consumer may read raw" surface.

## What was wrong

Two separate notions of "secret field" existed and only one of them was folded into the learning
switch:

- `SuggestionBar.isPasswordField(info)` — a careful check of **all four** standard variations (text,
  visible text, web text, numeric PIN). Used to hide suggestions and show the eye toggle.
- `LearningGate.fieldAllowsPersonalizedLearning(imeOptions)` — the field's `IME_FLAG_NO_PERSONALIZED_LEARNING`
  only. Almost **no** password field sets that flag; it exists for browser private tabs.

So the learning funnel's switch knew nothing about password fields. The primary word-commit path
compensated with a local guard (`if (!inPasswordField) updateContext(processedWord)`), but the funnel
has other entries — joiner stems, suggestion commits, replacements, rollbacks — each of which had to
remember the check individually. One that forgets writes the field's content into the on-device
context LM and the personalization vocabulary.

The fork's own code already asserted the intent: `rollbackRejectedWord`'s KDoc describes *"a word
whose learn was suppressed (password, incognito, master off)"*. That was true for the path it named
and by convention elsewhere, not by construction.

## The fix

One decision, in `LearningGate` (pure JVM), used by both switches:

```kotlin
fun isPasswordInputType(inputType: Int): Boolean            // all four variations
fun fieldAllowsPersonalizedLearning(imeOptions, inputType)  // own flag AND NOT a password field
```

- `SuggestionBar.isPasswordField(info)` now delegates to `isPasswordInputType`, so the suggestion
  switch and the learning switch can never disagree about what a secret field is — and the mirrored
  `InputType` bits are pinned against the platform constants in `LearningGateTest`.
- `CleverKeysService.onStartInputView` passes `info.inputType` as well as `info.imeOptions`. Every
  existing consumer of the flag then closes for password fields with no further edits:
  `SuggestionHandler.setFieldPersonalizedLearningAllowed`, `addWordToContext`,
  `canReplaceLearningCommit`, `rollbackCommittedWord`, adaptation reads, and the next-word
  `TierGate`.

## What the fold closes, and what it cannot be seen to close

`fieldAllowsPersonalizedLearning = false` also disables *read* paths — the learned next-word tier,
adaptation-based re-ranking, the dynamic context boost. In a password field none of those surface
anything: suggestions are hidden and autocorrect does not run, so the change is invisible in normal
use. It is recorded here because a future reader will wonder why password mode disables the learned
tier at all.

## Untouched, deliberately

- `PredictionContextTracker.shouldSyncForInputType` keeps its own, broader filter (it also skips URL,
  email and all numeric classes) — a different question from "may we learn".
- `KeyEventHandler`'s Acode cursor-move workaround keeps its raw bit test: it is about `setSelection`
  reliability in one editor, not privacy.
- `SwipeCorrectionTracker`'s offer path already carried a password guard of its own
  (`swipeCorrectionsAllowed`); it now also benefits from the folded flag rather than relying on it.

## Doc correction

`GBOARD-REFERENCE-2026-12-13.md` claimed *"The fork does not appear to inspect the host app's
private-field flag"*. It has since 2026-08-06 (M5), and `LearningWiringDriftTest` pins it — an
under-claim is as wrong as an over-claim, so the paragraph now states both signals, the single fold,
and what the manual toggle adds on top. The summary row records per-field suppression for both.

## Tests

`LearningGateTest` (pure, registered): every variation recognised from the platform constants, the
non-secret lookalikes (email, URI, normal text, plain number, phone) rejected, and the truth table for
`fieldAllowsPersonalizedLearning(imeOptions, inputType)` — password without the flag closes, flag plus
password closes, ordinary field unaffected. `ContextLearningBoundaryTest` and
`LearningWiringDriftTest` updated to the two-argument call, plus a drift assertion that
`SuggestionBar.isPasswordField` delegates (one implementation, not two).
