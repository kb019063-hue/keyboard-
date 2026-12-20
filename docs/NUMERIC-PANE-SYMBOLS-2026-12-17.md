# The ?123 pane carries the symbols the letters no longer do (2026-12-17)

The owner's model of the keyboard, stated verbatim:

> look at gboard. All the letters have one symbol when you hold the letter. The rest are
> found by pressing the number option to switch where you can find all the symbols. That
> is how I want mine… Like j=+, v=:

The letters half of that model was already shipped and is guarded
(`docs/GBOARD-HOLD-SYMBOLS-2026-12-17.md`, `StyleLayoutsTest`): on the default
`latn_qwerty_us_gboard_style.xml` every letter carries exactly one north-east hint —
`j`→`+`, `v`→`:`, `k`→`(`, `t`→`[`, and so on — so the letters page is deliberately thin.

That makes the second half load-bearing, and it did not hold. `src/main/layouts/numeric.xml`
(the `?123` pane: `switch_numeric` → `R.raw.numeric` → `LayoutManager.loadNumpad`) kept the
dense placement it inherited from the "print everything" era, where nine symbols lived in
corners and one was printed per key. Calm rendering (`CornerLabelPolicy`, the shipped
default) draws **at most one corner per key, and only on a key whose centre types a
character**; it prefers north-east, then north-west, south-east, south-west.

So a symbol parked on a cell whose centre is a command — `loc esc`, `loc tab`, `space`,
`enter` — was invisible twice over: no corner is drawn there (the centre is not a
character), and holding the key does not open the subkey popover (the popover needs a key
that types something). Seven symbols were in that state, and the default layout can type
them **nowhere else**:

| symbol | where it was | visible before? | now |
| --- | --- | --- | --- |
| `~` | `loc esc` cell north-east → `4` north-east | no (no hint, no popover) | drawn on `4` |
| `|` | `loc tab` cell north-east → `5` north-east | no | drawn on `5` |
| `\` | `loc tab` cell south-east → `6` north-east | no | drawn on `6` |
| `±` | `enter` cell north-west → `0` north-east | no | drawn on `0` |
| `√` | `*` north-west (under the printed `×`) → `2` north-east | no | drawn on `2` |
| `Σ` | `+` north-east, shadowed by `$` → `3` north-east | no | drawn on `3` |
| `÷` | `/` south-east, shadowed by `%` → `/` north-east | no | drawn on `/` |

Everything else on the pane (`!`, `=`, `"`, `'`, `_`, `#`, `%`, `:`, `;`, `<`, `{`, `}`)
keeps a hidden corner on purpose: the letters page already types it, so the corner is a
shortcut for people who swipe, not the only route to the glyph. `%` in particular moved
from the printed north-west slot of `/` to the shadowed one, because `÷` has no other home.

## What did not change

- No key value, width, shift or row height changed; the pane is still four rows of seven /
  seven / six / five cells, `bottom_row="false"`, `numpad_height="true"`, so the split
  keyboard's row maths (`SplitConfig.PREF_GAP_PERCENT`, `Keyboard2View:1560`) and
  `NumpadKeySizeTest` / `KeyRowPitchTest` are untouched.
- `loc esc` and `loc tab` still govern the Extra Keys checkboxes (both default ON), still
  materialise in place, and `loc switch_greekmath`'s `#77` strip behaviour is unchanged
  (`NumericPaneGreekmathRemovalTest`).
- `inverse_numpad` (7↔1, 9↔3) and the `map_digit` script option only touch the digit
  centres, which did not move.
- Nothing was removed from the reachable set: letters page ∪ pane still contains every
  printable ASCII character except A–Z.

## The regression guard

`src/test/kotlin/tribixbite/cleverkeys/NumericPaneSymbolVisibilityTest.kt` runs both files
through the real parser (`KeyboardData.load_string_exn`, kxml2 substituted for the
off-device `android.util.Xml` stub) and asserts:

1. every symbol the pane carries but the letters page does not is a **printed** slot —
   the corner `CornerLabelPolicy` draws on a character-centred key;
2. `~`, `|`, `\` and `±` are printed on `4`, `5`, `6` and `0` respectively;
3. no symbol with no other home sits on a command-centred cell;
4. no symbol appears twice on the pane (the parser keys a key's values by `KeyValue`, so a
   duplicate silently loses a position);
5. letters page + pane still cover every printable ASCII character besides A–Z.

All five fail on the pre-fix file — `~ | \ ± √ Σ ÷` are the seven that report as
"exists only on the ?123 pane but never drawn".
