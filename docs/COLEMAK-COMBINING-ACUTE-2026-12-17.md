# Colemak's `w` corner typed a space with an accent on it (2026-12-17)

`src/main/layouts/latn_colemak.xml` — the shipped "Colemak" layout — carried this key:

```xml
<key key0="w" key1="loc accent_grave"  key2=" ́"  key3="~" />
```

`key2` is `U+0020` (space) followed by `U+0301` (COMBINING ACUTE ACCENT). Two characters,
one of them invisible.

## Why that matters

`key2` is the **north-east** corner, and north-east is the slot calm rendering prints
(`CornerLabelPolicy.PRIORITY` starts there) and the slot the subkey popover preselects. So
on the Colemak layout:

- the `w` key drew a stray floating accent in its corner label, offset by the invisible
  space;
- swiping (or holding and releasing) north-east committed `" \u0301"` — a space, and then a
  combining mark that **attaches to that space**, not to the letter before it. The accent
  lands on nothing, the text gains an invisible extra space, and the letter the user meant
  to accent stays plain.

The file already agrees the acute is a named key: `q` carries `loc accent_aigu` on the same
row, and `KeyValue` has a whole `combining_*` family for exactly this (gh #187) with
`combining_aigu` = `U+0301`. The two-character value is inherited verbatim from upstream
Unexpected Keyboard (`srcs/layouts/latn_colemak.xml` there has the same `key2=" ́"`), so it
was never a decision of this fork's.

## The fix

```xml
<key key0="w" key1="loc accent_grave"  key2="combining_aigu"  key3="~" />
```

Same codepoint, no space. `combining_aigu` is a `Kind.Char` key whose value is `U+0301` and
whose label is the key font's dotted-circle glyph (`0xE150`), so the corner now prints a
proper accented circle and the swipe commits a combining mark that attaches to the previous
letter — which is what a combining mark is for. TalkBack already describes it through
`KeyLabels.describeChar` → `key_descr_combining` ("combining mark"), not by echoing the
glyph.

Nothing else about the layout changed: `loc accent_grave` on the north-west, `~` on the
south-west, the rest of the rows and every width.

## Why nothing caught it

`tools/check_layout.py` (run at every preBuild) *does* see it:

```
latn_colemak: Some keys contain whitespaces, unexpected:  ́
```

That goes to `check_layout.output` as a **warning**, and no test reads that file. It is the
only warning in that list which is a genuine defect rather than a false positive — the other
whitespace entry, `latn_qwerty_us_julow`, is that layout's word-shortcut contract (`"we "`,
commit the word and a space), and the "missing ASCII punctuation" warnings on the Arabic,
Devanagari, Kannada and Hebrew layouts describe ASCII punctuation those layouts replace with
their own script's marks (`؟` rather than `?`).

## The guard

`src/test/kotlin/tribixbite/cleverkeys/LayoutSlotWhitespaceTest.kt` (registered in
`build.gradle`), over the same strict-XML, both-notations parse used by
`LayoutKeyValueUniquenessTest`:

1. no shipped layout or pane puts whitespace in a slot value — **every** file except
   `latn_qwerty_us_julow` (red on `latn_colemak.xml` before the fix);
2. the exception keeps its contract: each whitespace value is a non-empty word followed by
   exactly one trailing space, with no second space;
3. Colemak's `w` north-east is `combining_aigu` and its north-west is still
   `loc accent_grave`;
4. `combining_aigu` really is `Kind.Char` with value `U+0301`, and that value is not
   whitespace.
