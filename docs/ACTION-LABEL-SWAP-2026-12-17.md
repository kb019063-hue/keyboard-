# A custom action label switched the Enter swap off — audit, 2026-12-17

**Claim audited:** `input_enter_always_newline_desc` — *"In multi-line fields, Enter adds a new line
even when the app shows Send or Search; swipe Enter up-right for the app's action. Single-line
fields such as search boxes keep their action."*

**Verdict: a real defect in `EditorInfoHelper.extractActionInfo`, fixed.**

## The defect

```kotlin
if (info.actionLabel != null) {
    return EditorActionInfo(…, swapEnterActionKey = false)   // ← before any decision
} else {
    val swapEnterActionKey = shouldSwapEnterActionKey(info.imeOptions, info.inputType, enterAlwaysNewline)
```

Any app that sets `EditorInfo.actionLabel` — its *own* word for the action, "Tweet", a custom
"Send" — got `swap = false` unconditionally, and `shouldSwapEnterActionKey` was never consulted.
Two consequences:

1. The second sentence of the string above was false for those fields: a **single-line** field with
   a custom label had its action demoted to the Enter key's up-right swipe instead of keeping it on
   Enter. The preference's own rule ("single-line fields keep their action") never ran.
2. The label's *origin* silently decided layout behaviour. The app naming `IME_ACTION_SEND` got the
   action on Enter when the preference is off; the app naming the same thing via `actionLabel` did
   not. Nothing in the UI explains that difference, because there is no reason for it.

## The fix

The decision is made once, from the field alone, before the label is chosen:

```kotlin
val swapEnterActionKey =
    shouldSwapEnterActionKey(info.imeOptions, info.inputType, enterAlwaysNewline)
```

So custom labels now behave exactly like standard actions:

| Field | Preference | Result |
| --- | --- | --- |
| multi-line (chat composer), custom label | ON | no swap — Enter types a newline, the label waits on the up-right swipe |
| multi-line, custom label | OFF | swap — the label takes Enter, exactly as for `IME_ACTION_SEND` |
| single-line (search box), custom label | either | swap — the label keeps Enter, as the copy promises |
| `IME_FLAG_NO_ENTER_ACTION` | either | no swap (unchanged) |

`LayoutModifier` already handled this correctly and needed no change: when swapped, the Enter key
becomes the labelled action key and the `action` subkey becomes Enter, so the newline is one swipe
away rather than lost.

## Tests — `CustomActionLabelSwapTest`

- the swap is computed **exactly once** and **before** the `actionLabel` branch — a second call or a
  branch-local rule fails the test;
- no branch hardcodes `swapEnterActionKey = false` again;
- `LayoutModifier` still hands the newline back (`getKeyByName("enter")` / `makeActionKey(label)`),
  which is what makes swapping safe;
- the preference still protects multi-line composers, and a single-line field still keeps its action
  — checked through the same pure function the label branch now calls.

A source-level test for the branch is deliberate, not laziness: `EditorInfo` exposes public
**fields** (`actionLabel`), so Kotlin compiles a direct field read that MockK cannot stub, and the
stub `EditorInfo()` constructor throws under JVM unit tests. The rule itself stays covered
behaviourally by `EditorInfoHelperEnterSwapTest`.

Verified before writing: the pure-function calls in all four table rows, the two `LayoutModifier`
branches, and that `shouldSwapEnterActionKey` appears exactly once in `extractActionInfo`.
