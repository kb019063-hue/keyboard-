# Emoji recents never forget anything (2026-12-17)

Scope: emoji pane. Follows #157 (`EMOJI-GRID-SCROLL-RESET`).

## What was picked, and what happened to it

The pick for this round was **emoji search cost per keystroke**: `Emoji.searchByName()` runs on the
main thread for every character typed into the search box, and the pane pre-fills that box from the
word before the cursor on every open, so the suspicion was that per-call work there should be
hoisted.

**That claim did not survive the audit, and nothing was shipped for it.** The per-keystroke path is
already built the way a hoist would leave it:

- `EmojiKeywordIndex` is built **once**, off the main thread, from the TSV asset, and published by a
  `@Volatile` write after the complete trie exists (`EmojiKeywordIndex.prewarm`); `search()` walks
  the query prefix and stops at `limit * 2` collected strings. No rebuild, no re-read per call.
- The legacy fallback map is built **once** behind an `isEmpty()` guard (`Emoji.initNameMap`) and
  only scanned when the trie returns fewer than 20 hits, i.e. the substring-matching cases the trie
  (prefix-only) cannot answer.
- `Emoji.getEmojiByString` is a single `stringMap` lookup, and every object the pane holds is the
  **canonical** instance from that map, so nothing is re-allocated per keystroke and identity-keyed
  state (glyph cache, recents) stays consistent.
- Glyph probing is memoised in `glyphSupport` (`EmojiGridView.isRenderable`) — deliberately not
  during an EmojiCompat load, because the answer would be stale; `refilter()` clears the cache when
  the font settles.

So: no CPU defect in the emoji search path. Recorded here so it is not "found" again. (One
*separate* observation was left standing, unshipped: `scheduleSaveLastUsed()` early-returns while a
write is queued, so the queued payload is the state at *arm* time — a second selection inside the
500 ms window is not in the queued snapshot. It only matters if a burst ends the session; it is a
candidate for its own round, not a search defect. Shipped as `EMOJI-RECENTS-WRITE-BURST-2026-12-17`.)

## The defect the audit did expose

`EmojiGridView.GROUP_LAST_USE` — the recents group, and the group the pane *opens on* — had no
upper bound. Its backing `lastUsed` map (`Emoji` → tap count) gains an entry on every selection and
nothing ever removed one:

```kotlin
override fun onItemClick(...) {
    val used = lastUsed[emoji]
    lastUsed[emoji] = (used ?: 0) + 1     // grows forever
    ...
    scheduleSaveLastUsed()
}

private fun scheduleSaveLastUsed() {
    ...
    pendingSaveSet = lastUsed.map { (emoji, count) -> "$count-${emoji.kv().getString()}" }.toSet()
```

Three consequences, all silent:

1. **The recents pane becomes a category grid.** After enough use, every emoji ever tapped is listed
   in recents. The group is a "history" in name only; browsing it is the same as browsing the full
   table, and the whole history is re-sorted by count on every open (`getLastEmojis()`).
2. **Every tap rewrites the whole history.** The debounce snapshots the *entire* map into a
   `Set<String>` on each selection, so the persisted blob (and the per-tap allocation and write)
   grows with the age of the install instead of staying constant.
3. **Every pane open re-parses it.** `loadLastUsed()` splits every stored `"count-emoji"` entry on
   each `EmojiGridView` construction (the pane is recreated on theme changes too).

Recents is displayed sorted by tap count, so the entries that *should* go are exactly the ones at
the bottom of that ordering — the part a user only reaches by scrolling past the useful end.

## Fix

New pure policy `tribixbite.cleverkeys.EmojiRecentsPolicy`:

- `MAX_RECENTS = 80` — eight rows of a ten-column grid: long enough that a heavy user never notices
  an eviction, short enough that the group stays a history (and the persisted set stays 1–2 KB).
- `evicted(counts, max)` returns the emoji **strings** to forget: nothing while the history fits,
  otherwise the lowest counts first, ties kept in the order the caller supplies (the grid passes a
  `LinkedHashMap`, i.e. first-seen order) so eviction is deterministic rather than hash-ordered. A
  non-positive `max` is treated as "no cap" — a misconfigured limit must never wipe the history.
- String identity, not instance identity: `Emoji` is a plain class with no `equals`, and the string
  is the only identity shared by the persisted `"count-emoji"` format and `getEmojiByString()`.

`EmojiGridView.pruneRecents()` applies it at the only two places the history can grow:

- `loadLastUsed()` — an install that accumulated years of taps before the cap is bounded on the
  first pane open (in memory; the trimmed blob is written by the next selection);
- `onItemClick()` — before `scheduleSaveLastUsed()` snapshots the map, so the queued write is
  bounded too.

Nothing else removes entries: filtering the *view* still never touches persistent history, which is
what `Issue118EmojiOverflowTest` pins. A dropped emoji reappears at count 1 if it is used again.

## Guard

`src/test/kotlin/tribixbite/cleverkeys/EmojiRecentsPolicyTest.kt` (6 tests, pure JVM):

- nothing is evicted at or below the cap;
- 500 entries → exactly 420 evicted, survivors are the 80 most-used;
- the least-used entries are the ones forgotten (explicit `max` values);
- equal counts evict from the end of the supplied order, deterministically in both directions;
- a non-positive cap cannot wipe the history;
- source drift: `pruneRecents()` is called from `loadLastUsed()` **and** from `onItemClick()`
  *before* `scheduleSaveLastUsed()`, the cap comes from the policy (no magic number), and
  `lastUsed.keys.removeAll` exists exactly once.
