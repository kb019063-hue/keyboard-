# Two layout-spec drifts, and the rule behind them (2026-12-17)

`KeyboardData.getKeys()` builds a `Map<KeyValue, KeyPos>`, and `KeyValue` equality is by
value. Two slots carrying the same thing therefore leave **one** position behind — the
later row overwrites the earlier one. Every layout header says so ("`KeyboardData.getKeys()`
is keyed by value, so a duplicate silently loses one position"), and every symbol that
would have been duplicated was moved somewhere else instead — the Gboard-style layout's
`f`/`h` and `e`/`c` hints, for instance, carry the nearest *distinct* symbol
(`docs/GBOARD-HOLD-SYMBOLS-2026-12-17.md`).

Nothing enforced it, and two things had drifted.

## 1. The Greek/Math pane repeated `⌀`

`res/xml/greekmath.xml` put `⌀` (diameter) on `υ`'s north-west corner **and** on `ϡ`'s.
One of the two never had a `getKeys()` position.

`ϡ` (sampi) now carries `≈` (approximately equal), which no pane offered at all — check:
`?123` has `≠ ≡ ≤ ≥` on `± ÷ × Σ √ ∞ π` and the letters page has none of them. So the fix
turns a repeat into a symbol the keyboard could not type before, which is the same
"nearest distinct symbol" substitution the Gboard-style hints use.

## 2. The default layout's header promised two gestures it deliberately lacks

`src/main/layouts/latn_qwerty_us_gboard_style.xml` is the shipped default. Its "How the
Gboard features map onto CleverKeys keys" section said:

- *"Comma: swipe up for emoji … settings, clipboard, GIF and the keyboard picker sit on its
  other corners."* The comma's up corner is **empty**, and settings is not there.
- *"Period: Gboard's hold-period punctuation popup becomes ? ! ' - : on its corners."* The
  period has **no corners at all**.

Both are impossible under the value-keyed rule, not merely unimplemented:

- The emoji switch already stands on its own key (`switch_emoji` is that key's centre on
  the bottom row). A second `switch_emoji` on the comma's north corner would be dropped —
  and the bottom row's emoji key is what Gboard draws, so the emoji key wins.
- `? ! ' - :` are the `ne` hints of M, N, V, F and E (that is the sentence immediately
  above, in the same header). Adding them to the period would duplicate five hints and
  cost one position of each pair.

`loc config` is a placement marker and appears once (on `?123`'s west corner); the header's
own rule is that each placement value appears once, so it cannot also sit on the comma.

The section now says what the file does and why, so the next person to "fix" the comma or
the period reads the reason before making an edit that would silently delete a hint.

## What pins it

`src/test/kotlin/tribixbite/cleverkeys/LayoutKeyValueUniquenessTest.kt` (registered in
`build.gradle`), over a **strict** XML parser and the real attribute grammar of both
notations (`c`/`nw`/`ne`/… and `key0`…`key8`, with the `\x` escape and `loc ` markers
excluded):

1. no shipped layout or pane repeats a value — all 89 `src/main/layouts/*.xml` plus the five
   `res/xml` fragments (`numpad`, `greekmath`, the two number rows, the bottom row). Red
   before the fix on `greekmath.xml`;
2. the guarded file set has not quietly shrunk (a filter that stops seeing files would make
   test 1 pass for the wrong reason);
3. the five hints the header says moved onto letters are on those letters (`m`→`?`, `n`→`!`,
   `v`→`:`, `f`→`-`, `e`→`'`), and each of `? ! : - ' , .` plus `switch_emoji` occupies
   exactly one slot;
4. the comma's corners are the ones the header names (`change_method` north-west,
   `switch_clipboard` south-west, `switch_gif` south-east, `switch_back_clipboard` south),
   its up corner stays empty, and the emoji key exists once;
5. the period carries no corners at all.

Strict parsing is deliberate: an XML comment may not contain `--`, which is how `numeric.xml`
broke `NumpadKeySizeTest` earlier the same day while the keyboard's own kxml2 parser accepted
the file.
