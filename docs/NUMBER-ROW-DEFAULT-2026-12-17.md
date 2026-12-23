# The default keyboard showed no digits: the number row is now on by default

*2026-12-17, item 37 of the audit. Decision taken by the owner in this session.*

## What was wrong

`latn_qwerty_us_gboard_style.xml` — the layout the keyboard starts with — carries a ten-key digit
row of its own and sets `embedded_number_row="true"` so the optional row is never added twice.
`LayoutModifier.modify_layout` grew a strip path on 2026-11-28: when the `number_row` preference is
`no_number_row` it removes that embedded row (`KeyboardData.withoutRow`, which also recomputes the
layout height). That fix was right — it made the preference decide both ways instead of being dead
on the one layout the app ships.

What nobody set was the *default* of the preference. `Defaults.NUMBER_ROW` was still
`no_number_row`, from before the Gboard-style layout existed, so a fresh install (or any phone
that never touched the setting) took the strip path on the shipped layout. Two days earlier part 5
of the polish had also moved the digit hints off the top letters, because the number row above them
already showed the digits — the same reasoning Gboard uses.

The two changes compose into a keyboard with **no digit on screen at all**: no row (stripped), no
hints on the letters (removed), digits only behind `?123`. The reference Gboard has the number row
switched on, and the design doc says the shipped arrangement includes "a plain `1234567890` row"
(`docs/OWNER-DECISIONS.md`), so the shipped default and the shipped layout contradicted each other.

## The fix

`Defaults.NUMBER_ROW` is `no_symbols` — the "Numbers Only" option, which is Gboard's own plain
ten-key row with no symbol hints. One line of default, no behaviour change to `LayoutModifier`:
the strip path stays exactly as 2026-11-28 left it, and the preference still decides both ways.

Who is affected:

- **Fresh installs** — the Gboard-style layout keeps the row it was built with; the keyboard is one
  row taller, matching the reference.
  *Correction, 2026-12-22:* until round 14 they did not get it. `Config.migrate` ran the old boolean
  migration on a new install and stored `no_number_row` before this default was ever read
  (`Config.migratedNumberRow`, `NumberRowMigrationTest`).
- **Layouts that carry no digit row** (classic QWERTY, Colemak, the iPhone style, the non-Latin
  layouts) — the add path runs instead and inserts `res/xml/number_row_no_symbols.xml`, a plain
  `1234567890` row. That is what the old `number_row` switch did in upstream, and what the
  preference says it will do; the iPhone style keeps its *file* without a row, but the preference
  is global and this default asks for digits. Anyone who prefers the row-less arrangement has the
  setting one tap away, and it is stored from then on.
- **Existing installs** — untouched. A stored value always wins over a default, including the
  `no_number_row` that the old boolean migration writes for anyone who had the row switched off.

## Guards

- `ConfigDefaultsTest.number row default is no_symbols` — the value pin, with the reason.
- `EmbeddedNumberRowTest.theShippedDefaultKeepsItsDigitRow` — the default is not the value that
  strips, and the real `latn_qwerty_us_gboard_style.xml` still parses with a digit row that the
  strict recogniser finds (ten keys, one unit wide, unshifted, digits in row order).
- `EmbeddedNumberRowTest.aLayoutWithoutADigitRowNeverGetsOneStripped` — the recogniser returns −1
  for a letter-only layout and `withoutRow(-1)` is a no-op, so neither path can eat a row that is
  not a digit row.

The strip and add wiring in `LayoutModifier` is already pinned by
`EmbeddedNumberRowTest.theModifierConsultsThePreferenceBothWays`.
