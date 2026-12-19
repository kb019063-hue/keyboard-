# What "Key Repeat Enabled" also turns off — audit, 2026-12-17

**Claim audited:** the switch copy `input_key_repeat_desc` — *"Allow keys to repeat when
long-pressed"* — and the two Settings-FAQ instructions that depend on it.

**Verdict: a real gap in the copy, fixed.** The switch is also the gate for two documented hold
gestures; turning it off silently removed both, and nothing said so.

## The dependency

Both gestures live inside the key-repeat path in `Pointers.kt`:

```kotlin
if (ptr.hasFlagsAny(FLAG_P_DEFERRED_DOWN)) {
    if (snap.keyrepeat_enabled && hasNavSubkeys) { … FLAG_P_TRACKPOINT_MODE … }   // hold nav key
    if (snap.keyrepeat_enabled && isBackspace)   { … FLAG_P_SELECTION_DELETE_MODE … } // swipe+hold
```

These are the **only** two places either mode is entered, so the setting is a hard gate:

| Gesture | Where users learn it | Effect with repeat off |
| --- | --- | --- |
| Hold the nav key → TrackPoint cursor mode | Settings FAQ ("For precision navigation, long-press the nav key…") | nothing happens |
| Short-swipe backspace, then hold → selection-delete | Settings FAQ ("short swipe on backspace then HOLD…") | nothing happens |

The FAQ says both without a caveat, and the switch described only repeating — so a user who turned
repeat off to stop `aaaa`-style repeats lost precision navigation and selection-delete with no way
to know why. (The subkey popover setting is worded correctly in the same area: *"Replaces key repeat
on letter keys."*)

## Fix

`input_key_repeat_desc` now names what else it controls:

> Allow keys to repeat when long-pressed. **Also required for hold-to-navigate on the nav key and
> for short-swipe-then-hold selection on backspace.**

Applied to the default strings and all 21 translations. No behaviour change: decoupling TrackPoint
from the repeat path is a code change with real risk (the hold timer *is* the repeat timer), and the
honest fix for a copy gap is copy.

## Tests — `KeyRepeatDependencyTest`

- **the gates still exist**: `Pointers.kt` still reads `snap.keyrepeat_enabled` at both hold
  entries — if that changes, the copy is over-claiming and the test says so;
- **the switch says what it also does**: the English description must mention both
  `hold-to-navigate` and `selection on backspace`;
- **every locale carries the second sentence**: each translation must contain at least two sentence
  markers. Length was rejected as the measure — Japanese is 65 characters against English's 143 —
  and a single-clause description has no separator at all.

All assertions were checked against the real files first, and the 22 XML files were re-parsed
afterwards. The Japanese and Persian punctuation in the appended clause was corrected by hand (a
full-width `。` and a plain full stop, not an ASCII `.` or an Urdu `۔`).
