# The subkey popover's worked example named the wrong key — 2026-12-17

Audit item 32. Area: Settings → Gesture → "Subkey popover on hold" (`gesture_subkey_popover_desc`),
the sentence that teaches the gesture.

## What the user reads

> Hold a key to show its subkeys around your finger. Let go and the highlighted one is typed —
> **hold k, let go, get a left bracket**. Slide to another to pick that instead, or slide back to
> the middle for the plain letter. […]

The example is the only concrete instruction in the paragraph, and it is the part a user will
actually try. It is wrong.

## What the keyboard does

`SubkeyPopoverState.primary` is "the first slot that holds something, clockwise from north", and
the popover opens with that slot selected, so a hold-and-release types it. On the layout the
keyboard starts on (`latn_qwerty_us`), `k` is defined as

```xml
<key c="k" ne="}" nw="{" sw="[" se="]"/>
```

The walk is north, northeast, east, southeast, south, southwest, west, northwest
(`SwipeDirection.clockwiseFromNorth()`). North and east are empty on `k`, so the **northeast `}`**
is preselected: holding `k` and letting go types `}`. The left bracket the copy promised sits in
the **southwest** slot — one slot away from where the order lands — and no shipped layout gives
`[` for a bare hold-release on `k` (`latn_qwerty_is`/`_mt`/`_julow` give `]` from the southeast).

Worse, the same sentence tells the user to "slide back to the middle for the plain letter", i.e. it
offers two different ways to get two different results while naming a third. A user who holds `k`
looking for `[` gets `}`; a user who reads the second clause and expects the middle to cancel
(nothing) gets `k` typed instead.

## The fix

The example now uses `v`:

> … One is already picked when the popover opens — the first filled slot, counting clockwise from
> the top — and letting go types it: **hold v, let go, get a comma**. …

`v` is `<key c="v" sw=","/>` — a single subkey, so the outcome does not depend on the ordering rule
at all and the example cannot drift out from under the sentence when the walk changes. The
paragraph also now *states* the rule, so a user can predict any key instead of trusting one sample
key. Nothing about the behaviour changed; `,` was always what a hold-release on `v` typed, and `}`
was always what a hold-release on `k` typed.

`SubkeyPopoverState`'s KDoc carried the same mistake as a quote of the original request ("just
holding k … gives the left bracket"). It now keeps the request as the *reason* the preselection
exists and records why `k` is the one key that does not demonstrate it.

## Guard

`src/test/kotlin/tribixbite/cleverkeys/SubkeyPopoverExampleCopyTest.kt`, registered in
`build.gradle`. It does not trust the prose: it parses the sentence, re-reads
`src/main/layouts/latn_qwerty_us.xml`, rebuilds the direction → glyph map for the named key, walks
the same clockwise order and asserts the named symbol is what the key's preselected slot holds. It
also pins:

- the description no longer says "left bracket", and `k` still has `ne="}"` / `sw="["` (the trap,
  kept visible for whoever edits this next);
- `SwipeDirection.clockwiseFromNorth()` is still exactly `listOf(N, NE, E, SE, S, SW, W, NW)` and
  `primary` is still the first filled slot — the two facts the sentence's rule rests on;
- `DWELL_EDIT_MS == 3_000L`, which is what the copy's "rest 3 seconds to edit it" means.

## Known, not fixed here: the 21 translations describe the pre-2026-11-28 behaviour

Every locale still carries the older sentence, which says moving to a subkey and releasing types it
**"or release in the middle to cancel"**. Releasing in the middle has typed the plain letter since
the preselection shipped, so those 21 values are false in a way the English is not — and they also
never mention the preselected slot.

They are left as they are on purpose. Fixing them properly means re-authoring one long sentence in
21 languages (and, for the Slavic/Baltic and Persian/Japanese/Korean wordings, re-deciding how the
"or" clause is attached); deleting only the false clause would leave each locale saying less than
the English, and pasting the English in would be the exact fallback `TranslationCoverageDriftTest`
exists to catch. That is a translation pass, not an audit edit, so it is recorded here rather than
faked.

## Checked and left alone

- `settings_faq_cursor_a` ("long-press the nav key (between spacebar and enter)"): the built-in
  bottom row (`res/xml/bottom_row.xml`) does put the navigation-subkey key between the 4.4-wide
  space bar and `enter`, and `Pointers` opens TrackPoint on a hold of a key with navigation
  subkeys. True as written.
- `settings_faq_numbers_a` / `calibration_how_body` "up to 8 subkey actions per key": matches the
  eight `SwipeDirection` slots.
- `autocorrect_min_word_length_desc` "(2–5 letters)": matches
  `SettingsRanges.AUTOCORRECT_MIN_WORD_LENGTH = 2..5`.
- The timestamp commands' promised formats (`YYYY-MM-DD`, `HH:mm`, `MM/dd/yy`, `h:mm AM/PM`,
  `YYYY-MM-DD'T'HH:mm:ss`): each matches its `DateTimeFormatter`/`SimpleDateFormat` pattern in
  `KeyValue.kt`.
- `cmd_case_cycle_desc` "lower → Title → UPPER": matches `CaseCycle.next`.
