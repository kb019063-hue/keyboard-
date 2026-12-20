# Hold a letter, get the symbol printed on it — 2026-12-17

Owner's correction, same day as audit item 32. Area: the subkey popover on the default layout.

## What the owner said

> "the hold key or letters where holding k gives you ( or t gives you [ on Gboard is how I wanted
> mine."

So the reference pairing is **K → `(`** and **T → `[`**: hold the letter, let go, type the symbol
the key shows. The keyboard's mechanism already worked this way — the popover preselects the first
filled slot clockwise from the north (`SubkeyPopoverState.primary`), which on a key with a single
north-east hint is exactly the glyph printed in that corner — but the data did not:

| Default layout (`latn_qwerty_us_gboard_style`) | hold K | hold T |
| --- | --- | --- |
| before | `(` ✅ | `|` ❌ |
| after | `(` | `[` |

`latn_qwerty_us_gboard_style` is what a fresh install gets (`GboardDefaultLayoutMigration`, the
2026-10-26 "match the Gboard screenshot" work), so this is the surface the owner actually types on.
Its header records that the per-letter hints were transcribed from his own Gboard in shift state;
the T hint was transcribed as `|`.

## The fix

One attribute in `src/main/layouts/latn_qwerty_us_gboard_style.xml`:

```diff
-    <key c="t" ne="|"/>
+    <key c="t" ne="["/>
```

`ne` is the slot the popover preselects (nothing sits north of it, so the north-first walk stops
there), so a hold on T now types `[` — the same glyph the key prints, which is the property the
copy and the code both rely on.

`[` was previously absent from this layout altogether, even though its partner `]` sat on Y; the
layout now carries the pair. The trade is `|`: it appears nowhere else in the calm layout, so it is
no longer typed from a letter hint there. `|` remains on P and L in the plain `latn_qwerty_us`
(selectable as "QWERTY (US)"). If it should come back into the Gboard layout, the honest way is a
corner that is currently free plus `CornerLabelPolicy`'s blessing — not a second visible hint on a
letter, which `tools/check_layout.py` fails the build over (below).

Everything else in the layout is untouched: K still prints `(`, the rest of the transcribed
Gboard hints are as they were, and no symbol is duplicated (`KeyboardData.getKeys()` is keyed by
value, so a repeat silently drops a position).

## Copy

`gesture_subkey_popover_desc` demonstrates the gesture with that same pairing now:

> … One is already picked when the popover opens — the first filled slot, counting clockwise from
> the top — and letting go types it: **hold t, let go, get a left bracket**. …

Item 32 had moved this example to `v` → comma, which was true but arbitrary; `t` → `[` is true,
is the owner's own reference, and is checked against the layout file.

`SubkeyPopoverState.primary`'s KDoc now explains the print↔hold correspondence (K → `(`, T → `[`)
instead of the "k's northeast `}` wins" note, which described the *plain* layout — `latn_qwerty_us`
still gives k four brackets (`{ } [ ]`), so a hold there still types `}`.

## Guards

`SubkeyPopoverExampleCopyTest` (already registered in `build.gradle`) now reads the **default**
layout and pins:

- K → `(` and T → `[`, and that no other letter prints either glyph (the uniqueness
  `KeyboardData.getKeys()` needs);
- for all 26 letters: exactly one printed hint, that hint's slot is the one the popover
  preselects, and the glyph it holds is what a hold-release types — i.e. **print and hold can never
  disagree again**;
- the worked example in the settings copy recomputes to the key and symbol it names;
- the rule in the sentence still matches `SwipeDirection.clockwiseFromNorth()`,
  `SubkeyPopoverState.primary`, and `DWELL_EDIT_MS == 3_000L` (the "rest 3 seconds");
- the plain layout's k still carries `ne="}"` / `sw="["`, so the reason item 32's example was
  wrong stays visible.

`tools/check_layout.py` runs at preBuild and independently enforces "each letter has exactly one
visible hint, in the north-east" on this layout; the change keeps that check green (verified
locally), and the file's header now records why T carries `[`.
## The other half: where the removed symbols live

One symbol per letter only works if the symbols the letters gave up are findable somewhere
else. They are on the `?123` pane — and that pane had the same kind of defect one layer
down: seven symbols (`~ | \ ± √ Σ ÷`) existed only there, on corners that calm rendering
never draws (command-centred cells: `loc esc`, `loc tab`, `enter`, and corners shadowed by a
printed sibling). Fixed and guarded in the same session:
`docs/NUMERIC-PANE-SYMBOLS-2026-12-17.md`,
`src/test/kotlin/tribixbite/cleverkeys/NumericPaneSymbolVisibilityTest.kt`.
