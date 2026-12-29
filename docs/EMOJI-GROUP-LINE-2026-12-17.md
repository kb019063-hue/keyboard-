# The emoji table's group line is parsed, not trusted (2026-12-17, round 77)

## The defect

`res/raw/emojis.txt` is one emoji per line, a blank line, then one line of group boundaries:

```
…4070 emoji…
0 171 2589 2749 2880 3099 3184 3450 3674 3944 3951
```

`Emoji.init` read that line inline, and every consumer assumed it had worked:

```kotlin
val tokens = groupLine.split(" ")
var last = 0
for (i in 1 until tokens.size) {
    val next = tokens[i].toInt()                       // NumberFormatException on any bad byte
    loadedGroups.add(loadedAll.subList(last, next))    // IndexOutOfBoundsException past the end
    last = next                                        // repeated offset → an EMPTY group
}
```

The `catch` around the whole parse caught **`IOException` only**, and the consumers indexed as if the
table were always there:

* `EmojiGroupButtonsBar.init` → `Emoji.getEmojisByGroup(i)[0]` to label each chip;
* `EmojiGridView.textEmoticons` → `Emoji.getEmojisByGroup(Emoji.getNumGroups() - 1)`, where
  `getNumGroups() - 1` is **-1** when the table never loaded, so `groups[-1]`;
* `Emoji.getEmojisByGroup` itself → `groups[groupIndex]`, unchecked.

So one malformed boundary line reached the IME's main thread three ways: `"0 5 x 12"` threw
`NumberFormatException` out of `init` into the service's prewarm coroutine or the bar's constructor;
`"0 5 5 12"` produced a zero-length group that the bar's `[0]` then indexed; `"0 5 12"` on a
10-emoji table made `subList(5, 12)` throw one line lower. `IOException` — a missing or unreadable
resource — was logged and swallowed, leaving `groups` empty and `getNumGroups() == 0`, which is what
`groups[-1]` in the grid's lazy `textEmoticons` then hit the first time a pane populated.

The failure mode of a damaged emoji table is therefore *the keyboard dying when the emoji key is
pressed*, in every variant. That is what this round removes.

## The fix

**`EmojiGroupOffsets.parse(groupLine, total)`** — a total function, no `toInt()` in the caller:

| input | result |
| --- | --- |
| `null` (file ended before the line) | no groups — as before |
| `total <= 0` | no groups |
| fewer than two tokens (`""`, `"7"`, `"  "`) | one group, `[0, total)` — as before |
| boundaries not integers, not strictly ascending, `<= 0`, or `>= total` | one group, `[0, total)` |
| a valid line | one range per cut, plus the tail to `total` |

A boundary at `total` is refused rather than honoured: it can only produce a trailing empty group,
which is exactly what the bar's `[0]` would crash on. The first token stays ignored (the parse has
always started its cursor at 0, whatever the line began with).

Degrading to **one group of everything** is deliberate: the emoji list itself is intact — only the
cut points are untrustworthy — so the pane still browses and inserts, it just cannot offer
categories. An empty pane would be the worse answer, and a crash is not an answer at all.

Around it:

* `Emoji.init` now catches `Exception` (the comment says why: this is a hand-parsed resource, so the
  defect classes are not limited to `IOException`), and still publishes everything last, so a
  half-built table is never visible.
* `Emoji.getEmojisByGroup(i)` is **total** — `groups.getOrNull(i) ?: emptyList()` — because every
  caller is pane construction or population and ran before anything checked the table was there.
* `EmojiGroupButtonsBar` labels a chip with `getEmojisByGroup(i).firstOrNull() ?: continue`: a group
  with nothing in it gets no chip.
* `EmojiGridView.textEmoticons` needed no edit — with a total accessor, `-1` is `emptyList()`.

## Guard test

`EmojiGroupOffsetsTest` (pure JVM, registered in `pureTestClasses`):

* the shipped line cuts 4070 emoji into 11 groups — contiguous, non-empty, covering every index;
* the **real** `res/raw/emojis.txt` is read and its line parsed against its own count, so a table that
  grows without new boundaries fails in CI instead of mislabelling a chip;
* `null` / `total <= 0` → no groups; a single-token line → one group;
* every malformed shape above → one group, no exception, no empty range;
* drift: `init` parses through `EmojiGroupOffsets`, has no `tokens[i].toInt()` / `subList(last, next)`,
  catches `Exception`, no longer imports `java.io.IOException`; the accessor is `getOrNull`-based; the
  bar uses `firstOrNull() ?: continue` and has no `[0]`.

All assertions were replayed against the real sources first — which is how the group count was
corrected from 10 to 11 (ten boundaries, plus the tail) before the round shipped.

## Files

* `src/main/kotlin/tribixbite/cleverkeys/emoji/EmojiGroupOffsets.kt` — new.
* `src/main/kotlin/tribixbite/cleverkeys/emoji/Emoji.kt` — parse through it, catch `Exception`, total
  accessor, unused import dropped.
* `src/main/kotlin/tribixbite/cleverkeys/emoji/EmojiGroupButtonsBar.kt` — `firstOrNull() ?: continue`.
* `src/test/kotlin/tribixbite/cleverkeys/EmojiGroupOffsetsTest.kt` — new.
