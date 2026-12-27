# The emoji pane opened onto an empty grid for anyone with no emoji history

**Date:** 2026-12-17
**Area:** emoji panel (`emoji/EmojiGridView.kt`, `emoji/EmojiSearchManager.kt`,
`emoji/EmojiGroupButtonsBar.kt`, new `emoji/EmojiBrowseEntryPolicy.kt`)
**Class:** wrong initial state — the same rule implemented twice, and the copy that ran was the wrong one

## What the code did

`EmojiGridView`'s construction already knew that the "recents" group is not a real group until
something is in it:

```kotlin
loadLastUsed()
setEmojiGroup(if (lastUsed.isEmpty()) 0 else GROUP_LAST_USE)
```

`EmojiSearchManager` then overrode that in three browse paths — the blank-query branch of the
search watcher, `clearSearch()`, and `onPaneOpened()` — with an unconditional

```kotlin
emojiGrid?.setEmojiGroup(EmojiGridView.GROUP_LAST_USE)
```

and `onPaneOpened()` runs on every open, immediately after the pane is inflated. So for a user with
**no emoji history** — a fresh install, or anyone after clearing app data — the pane opened on the
recents group with nothing in it:

* `getLastEmojis()` is built from `lastUsed`, which is empty, so `emojiArray` is empty and the
  adapter has no cells to draw — a blank pane;
* the "No emoji found…" view (`emoji_no_results`) is only ever armed by a *search*
  (`showNoResults(query)`), so nothing on screen explains the blank; and
* the category bar highlights 🕙 recents, because it follows `EmojiGridView.currentGroup()` — the
  pane actively claims to be showing a group that has nothing in it.

The recents chip also exists from the very first launch, so tapping it was a second path to the same
blank pane. This is the emoji twin of the GIF pane's empty-category defect (#139): a view that
cannot be empty presented as empty and unexplained.

## Fix

One rule, in one place, applied at the one funnel every browse entry goes through.

1. New pure `EmojiBrowseEntryPolicy.entryGroup(hasHistory, recentlyUsedGroup, firstGroup)` — recents
   only when there is history, otherwise the first group. Group ids are parameters, so the policy
   carries no Android or `EmojiGridView` dependency.
2. `EmojiGridView.setEmojiGroup(group)` resolves `GROUP_LAST_USE` through it when `lastUsed` is empty,
   and — critically — **picks the array from the resolved group** (`shownGroup`), not from the
   requested one. Without that, the funnel would resolve the id and still paint `getLastEmojis()`
   (empty).
3. `showBrowseEntry()` is that funnel for browse entry (`setEmojiGroup(GROUP_LAST_USE)`), the grid's
   `init` uses it, and `EmojiSearchManager`'s three sites call it instead of forcing recents.
4. `EmojiGroupButtonsBar` re-syncs its highlight from `currentGroup()` after a tap, so tapping
   recents before first use shows the first group's emoji **and** the matching highlighted chip
   instead of highlighting an empty one.

## Guard

`src/test/kotlin/tribixbite/cleverkeys/EmojiBrowseEntryPolicyTest.kt`:

| Test | Pins |
| --- | --- |
| `withHistoryTheBrowseEntryIsRecents` | history → recents group |
| `withoutHistoryTheBrowseEntryIsTheFirstGroup` | no history → first group |
| `theRuleCarriesNoHiddenGroupIds` | ids are parameters, not baked in |
| `theGridResolvesTheEntryGroupThroughOneFunnel` | `showBrowseEntry` → `setEmojiGroup(GROUP_LAST_USE)`; the funnel uses the policy **and** keys the array off `shownGroup` |
| `theGridsConstructionNoLongerInlinesTheRule` | the duplicate inline expression is gone |
| `everyManagerBrowseEntryUsesTheGridsRule` | all three manager sites call `showBrowseEntry()`; none forces recents |
| `theCategoryBarFollowsTheGroupActuallyShown` | the bar highlights `currentGroup()`, not the tapped id |

Comments are stripped before matching, so a documented call cannot satisfy a code assertion.

## Note for the next person

These classes live in the `emoji/` directory but declare `package tribixbite.cleverkeys` — the flat
package, like `gif/`'s sources do not. A new file in that directory that declares
`package tribixbite.cleverkeys.emoji` compiles fine on its own and is simply unreachable from its
siblings; `scripts/ci/offline/typecheck.sh` caught exactly that during this change.

## Not covered here

* Prefilling the search with the word before the cursor still bypasses browsing entirely (that is a
  search, and its empty state already works).
* If a *non-recents* group ever renders empty (every emoji in it filtered as unrenderable by
  `isRenderable`), the pane still shows a blank grid: the only empty-state string is the
  query-specific `emoji_no_results_query`, and adding a generic one is a localization change, not
  this fix.
