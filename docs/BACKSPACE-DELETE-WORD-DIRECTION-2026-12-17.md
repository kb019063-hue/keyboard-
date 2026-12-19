# "Swipe left on backspace" — the wrong direction in 22 languages, audit 2026-12-17

**Claim audited:** `settings_faq_select_delete_a`, the Settings FAQ answer for *"How do I select and
delete text?"*:

> …Release to delete selected text. **Swipe left on backspace deletes the word before cursor.**

**Verdict: a real defect in the help text.** Fixed in the default strings and all 21 translations.

## What the shipped layouts do

Every layout that carries the gesture puts it on the **north-west** slot — five files, all of them
the Latin QWERTY style variants:

```xml
<key width="1.5" c="backspace" ne="delete" nw="delete_last_word"/>      <!-- latn_qwerty_us -->
<key width="1.5" c="backspace" nw="delete_last_word" ne="delete" … />   <!-- gboard/ios/swiftkey -->
```

No layout assigns `w` (straight left) on backspace. A straight-left flick therefore resolves to no
subkey: `resolveNearestShortSwipe` fuzzes ±1 of 16 directions, which is ±22.5°, so `w` cannot reach
`nw` — the gesture lands in the "no subkey accepted" branch and falls through to the word-swipe
fallback. A user following the FAQ got nothing, on every layout, in every language.

The sentence is a Gboard habit: Gboard deletes a word on a straight left swipe from backspace. This
keyboard implements delete-word as a **subkey**, so the borrowed instruction was simply false here.

## The fix

> Swipe **up-left** on backspace deletes the word before the cursor, **on layouts that assign that
> subkey**.

The trailing clause is deliberate: only the five US-style layouts map `delete_last_word`; the six
other layout families that draw a backspace key do not, and the FAQ should not promise a gesture
their layout cannot produce. The rest of the answer was checked and kept — selection-delete is a
short swipe plus hold, the joystick moves by characters on X and lines on Y
(`sendSelectionSteps` → LEFT/RIGHT vs UP/DOWN arrows), and release deletes the selection.

## Tests — `SettingsFaqBackspaceDirectionTest`

- the English answer says **up-left** and no longer says "Swipe left on backspace";
- **every** layout that carries `delete_last_word` carries it on `nw` — if one moves, the copy has to
  be re-read instead of drifting;
- at least one layout still carries the gesture, so the copy cannot outlive the feature;
- all 21 translations keep the answer, none falls back to English, and each keeps the four-sentence
  shape (a translation that dropped the corrected sentence changes the count).

The direction words themselves are not checkable across 21 languages — as with the other FAQ audits,
the test says what it checks rather than implying more.

Verified before writing: the five `nw` attributes and the absence of `w`, the ±1/16 fuzz window in
`resolveNearestShortSwipe`, `delete_last_word → handleDeleteLastWord` semantics ("last auto-inserted
or last typed word"), and all 22 files re-parsed after the edit.
