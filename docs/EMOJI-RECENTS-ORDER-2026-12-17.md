# "Recents" was ordered by use count, not by recency (2026-12-17)

Scope: emoji pane. Follows #162 (`EMOJI-RECENTS-WRITE-BURST`), #158 (`EMOJI-RECENTS-UNBOUNDED`).

## The defect

`EmojiGridView.GROUP_LAST_USE` is the group the picker opens on, the one behind the clock chip, and
the FAQ describes the picker as having "categories, recents, search, and text emoticons". Its
history stores one number per emoji, and that number was a **use count**:

```kotlin
val used = lastUsed[emoji]
lastUsed[emoji] = (used ?: 0) + 1                 // onItemClick
...
list.sortByDescending { lastUsed[it] ?: 0 }        // getLastEmojis
```

So the "recents" group was really a *most-used* list wearing a clock icon. Pick 😂 for the first
time just after using 😀 thirty times and 😂 is appended **below every emoji that has been tapped
more often** — at the bottom of the list the user had just opened, specifically to reach the emoji
they had just used. The more established the history, the further down a fresh pick lands, and with
the cap from #158 the same number drove eviction, so a brand-new favourite could be dropped before an
emoji that had not been touched in months.

Nothing displays the number itself (no "used 12 times" anywhere, no other reader of the
`emoji_last_use` pref), so the count had exactly one consumer: the ordering, where it was the wrong
thing to rank by.

## Fix

The number becomes a **recency rank**: one above every rank already in the history when an emoji is
selected.

- `EmojiRecentsPolicy.nextRank(ranks)` = `(ranks.maxOrNull() ?: 0) + 1` — monotonic by
  construction, so "highest rank" *is* "picked most recently", and two entries can never tie.
- `onItemClick` assigns `EmojiRecentsPolicy.nextRank(lastUsed.values)` instead of incrementing.
- `getLastEmojis()` is unchanged (`sortByDescending` on that number) and now means most-recent-first.
- `evicted(...)` is unchanged; its parameter is renamed `ranks`, and the lowest ranks it drops are now
  *the least recently picked* entries rather than the least used ones — which is what a bounded
  "recents" list should forget.

No persisted-format change: entries stay `"rank-emoji"`. A history written by an older build stored
counts in that slot; those numbers are read as ranks, which reproduces exactly the order that build
displayed, and every new selection takes a rank above all of them, so the switch is self-healing from
the first tap. Ranks grow by one per selection and stay far from `Int.MAX_VALUE` (2^31 taps).

## Guard

`EmojiRecentsPolicyTest`:

- `nextRankStartsAtOneAndAlwaysIncreases` — empty history → 1, then always above the current maximum;
- `aSelectionOutranksEverythingAlreadyInTheHistory` — the defect, driven the way the grid drives it:
  30 picks of A, then a first-ever pick of B, then A again — A must outrank B (it was the last pick),
  B must go to the front the moment it is the latest pick, and ranks must stay unique;
- the eviction cases are rephrased in rank terms (`theLeastRecentlyPickedEntriesAreTheOnesForgotten`);
- the source-drift case now also pins `onItemClick` to `EmojiRecentsPolicy.nextRank(lastUsed.values)`
  and asserts the `(used ?: 0) + 1` increment cannot come back.
