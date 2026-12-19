# Haptic event switches named some of the gestures — audit, 2026-12-17

**Claims audited:** the five per-event descriptions under *Accessibility → Haptic Events*.

**Verdict: two descriptions named only one of the triggers their event is fired from.** Fixed.

An event toggle is not a gesture toggle, but these read as one. Two events fire from more than one
gesture, and in both cases the description pointed at the *wrong* place:

## TrackPoint Mode

> Vibrate when entering cursor mode on nav keys

`TRACKPOINT_ACTIVATE` is raised from exactly two places in `Pointers.kt`, both inside the
deferred-down path:

| Line | Trigger |
| --- | --- |
| ~1597 | `if (snap.keyrepeat_enabled && hasNavSubkeys)` — TrackPoint cursor mode on the nav key |
| ~1620 | `if (snap.keyrepeat_enabled && isBackspace)` — a short backspace swipe that turns into **selection-delete** |

The second is not a nav key and not cursor mode, so the description excluded it outright. A user who
unticked the switch to silence the cursor buzz also silenced the selection buzz, and the text gave
them no reason to expect that. Now:

> Vibrate when entering cursor mode on nav keys, and when a backspace swipe turns into selection

## Long Press

> Vibrate on modifier lock

`LONG_PRESS` is raised from three places: modifier lock (`lockPointer(ptr, HapticEvent.LONG_PRESS)`),
**the subkey popover opening**, and a popover dwell opening the slot editor. The description named
only the first — the popover is the louder of the gestures and was entirely absent. Now:

> Vibrate when a modifier locks, and when the subkey popover opens

## Left alone, deliberately

- **Key Press** ("Vibrate on key tap") — also ticks on popover slot changes. "Key tap" reasonably
  covers a key going down, and the popover only exists on keys that are being pressed.
- **Suggestion Tap**, **Swipe Complete** — single trigger each, accurate.
- **Vibration Feedback** ("Vibrate when keys are pressed") — the master switch, which by design
  silences every event, not just key presses. Under-described but not misleading: pressing a key is
  what a user does to find out.
- **Use System Vibration** ("…built-in haptic pattern (lowest latency). Turn off to set a custom
  duration.") — verified accurate: `vibrate_custom=false` takes the `performHapticFeedback` path
  (lower latency than `Vibrator.createOneShot`), and the duration slider is visible-but-disabled
  until the switch is turned off, exactly as the sentence says.

## Tests — `HapticEventDescriptionTest`

- `TRACKPOINT_ACTIVATE` is still raised from exactly two places, and the second still sits within
  700 characters of `FLAG_P_SELECTION_DELETE_MODE`;
- `LONG_PRESS` is still raised right after `onSubkeyPopoverShow(state)`;
- both English descriptions name every trigger (`backspace` + `nav keys`, `popover` + `modifier lock`);
- all 21 translations keep both keys, none is empty, and none fell back to the English sentence.
  The translations themselves can't be re-verified mechanically — "backspace" and "popover" are not
  translation-invariant — so that is stated rather than faked.

Verified before writing: the two `TRACKPOINT_ACTIVATE` and three `LONG_PRESS` sites, both
adjacency regexes, and all 22 files re-parsed after the edit.
