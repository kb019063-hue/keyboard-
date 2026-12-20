# "Print Every Symbol on Keys" could not print the command symbols

Audit item 29 · 2026-12-17 · branch `arena/ca9354bf-keyboard`

## What the user was told

Settings → Input → **Print Every Symbol on Keys**:

> Show **every corner symbol** each key carries, the way the layout files define them. Off keeps one
> hint per key and leaves the rest to long-press and swipe. Placement markers written as `loc` in a
> layout are never printed either way.

One exclusion, stated plainly. The switch also carries the codebase's own contracts:

* `CornerLabelPolicy.drawn(printAll = true, …)` — *"True is the pre-phase-4 rendering, unchanged,
  bit for bit"*, and *"`print_all_key_symbols` still overrides this — the dense rendering is one tap
  away"*;
* `Keyboard2View`'s draw pass — *"`print_all_key_symbols` restores every label the key carries"*;
* `docs/PHASE4-POLISH-DESIGN.md` §1 — *"A new setting, 'Print every symbol on keys' (default off),
  **restores the dense rendering**"*, and the `loc esc`/`Ctrl`/`Fn` clutter is *"hidden by default,
  **present behind the toggle**"*.

## What the switch did

The draw loop narrowed the slot set **before** the override could see it:

```kotlin
if (cornerKv != null && !k.keyHasFlag(i, KeyboardData.Key.F_LOC) &&
    CornerLabelPolicy.isPrintableCornerKind(cornerKv.getKind())   // unconditional
) presentCorners = presentCorners or (1 shl i)

val calmCorners = CornerLabelPolicy.drawn(snap.print_all_key_symbols, …, presentCorners)
```

`isPrintableCornerKind` admits only characters, strings, compose-pending and Hangul jamo. So the
kind filter applied in *both* modes, and `drawn(printAll = true) → present` could only ever return a
`present` that command corners had already been dropped from. With the setting ON, the keyboard still
did not print `esc` on Q, `home`/`end`/`tab`/`capslock` on shift, `menu`/`page_up`/`page_down` on
backspace, the gear on the comma, the scissors on X, or the materialised `undo`/`cut`/`copy`/`paste`
on Z/X/C/V — the exact clutter PHASE4 §1 says the toggle brings back.

The switch's own name and its description ("every corner symbol", `loc` the only exception) were
therefore false, and so were three internal contracts. The original reason for hiding command icons
— private-use glyphs painting as tofu because the sub-label paint ignored `FLAG_KEY_FONT` — no longer
holds: `Theme.Computed.Key.sublabel_paint(special_font, …)` selects `_special_sublabel_paint`, and
`drawSubLabel` passes `modifiedKv.hasFlagsAny(KeyValue.FLAG_KEY_FONT)`.

## What changed

* `CornerLabelPolicy.printsCorner(printAll, kind, locPlaced)` — the gate in one place:
  `!locPlaced && (printAll || isPrintableCornerKind(kind))`. The override now applies *to the kind
  filter*, and `loc` stays the one exclusion both modes share (the layout grammar's rule).
* `Keyboard2View`'s `presentCorners` loop calls that gate instead of hand-rolling the two checks, so
  the two can no longer drift; the comment now records that command corners return in print-all mode.
* Calm mode is untouched: default off, one hint per character key, none on keys that do something.

## Guard

`src/test/kotlin/tribixbite/cleverkeys/EverySymbolSettingTest.kt` (registered in `build.gradle`)

* print-all restores `Editing`, `Modifier`, `Event`, `Keyevent`, `Slider` and `Macro` corners — the
  row that was broken;
* calm mode still hides them and still shows characters/strings/compose/Hangul;
* `loc` placement is printed in neither mode (the copy's single stated exception);
* calm mode still prints exactly one hint on a character key and none on an action key;
* the draw loop goes through `CornerLabelPolicy.printsCorner(...)`, contains no raw
  `isPrintableCornerKind(cornerKv…)` call, and keeps skipping `F_LOC` itself;
* the settings text still promises "every corner symbol" with `loc` as the only exclusion, and does
  not invent a second one the code no longer implements.

## Dev note

An override that is applied to the *result* of a filter is not an override. If a preference promises
"everything", the pref has to be consulted *inside* the predicate that decides what "everything"
means — and the predicate belongs in the pure policy file, where a test can reach it.

## Verification

`scripts/ci/offline/typecheck.sh setup && --tests`: only the expected unresolved
`Test`/`assert*`/`junit` noise for the new file, and no new diagnostics in `CornerLabelPolicy.kt` or
`Keyboard2View.kt`. `CornerLabelPolicyTest` (the calm table) is unchanged and still pins
`drawn(printAll = true) == present`. CI (Build APK, Emulator smoke, full unit-test suite) is the
compile proof.
