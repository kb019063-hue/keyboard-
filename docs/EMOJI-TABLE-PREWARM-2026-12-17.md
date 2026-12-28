# The emoji table was parsed on the main thread, at first open (2026-12-17)

Scope: emoji pane. Follows #169 (`EMOJI-TOOLTIP-LIFECYCLE`).

## The defect

`res/raw/emojis.txt` is **~50 KB / ~4,070 entries**. `Emoji.init` turns every line into an `Emoji`
(with its `KeyValue`), inserts it into `stringMap`, then splits the trailing group-index line into
sub-lists. That ran from `EmojiGridView`'s and `EmojiGroupButtonsBar`'s `init` blocks — on the main
thread, the first time the pane was opened, i.e. **while the user was waiting for the pane to appear
after pressing the emoji key**.

It was the last piece of pane-open work still on the UI thread, and the odd one out:

| pane-open work | where it runs |
| --- | --- |
| emoji keyword index (9,800+ keywords) | background, prewarmed from `CleverKeysService.onCreate` |
| GIF thumbnails | Coil, off-main |
| glyph support probing | memoised `glyphSupport`, off the per-keystroke path |
| **emoji table (this)** | **main thread, first open** |

Note the asymmetry in particular: the *index* that powers emoji search was prewarmed at service start,
while the *table* those index results are resolved against (`getEmojiByString`) and that the grid
paginates (`getEmojisByGroup`) was parsed later, on the UI thread.

## Fix

- `Emoji.init` now publishes the table **whole**: the parse builds into locals and only then appends
  them to `all` / `stringMap` / `groups` and sets `initialized = true`. (Before, entries were added to
  the live statics as they were read, so a parse that threw halfway left a partial table that the
  old `if (all.isNotEmpty()) return` guard then froze in place.)
- `initialized` is `@Volatile`, written last under `initLock` and read before it — double-checked
  locking. That is what makes the new concurrency safe: a main-thread `init` that returns early has
  the happens-before edge, so it can never observe a half-built table.
- New `Emoji.prewarm(res)` parses on `Dispatchers.IO`, called from `CleverKeysService.onCreate`
  immediately after `EmojiKeywordIndex.prewarm(this)`. The job is deliberately untracked: it holds
  only the `Resources` it reads (no service, no view), it is one 50 KB read, and it is idempotent —
  if it is abandoned, the pane's own `init` call does the work.
- Both pane entry points keep calling `Emoji.init(context.resources)`, so a process where the prewarm
  has not finished (or never ran) is slower, not broken.

## Guard

`EmojiTablePrewarmDriftTest` (source scan — a `Resources`-backed parse cannot run in a JVM test, same
convention as `EmojiKeywordIndexLifecycleTest`):

- the parse is published whole and once: volatile flag written last, double-checked under
  `synchronized(initLock)`, built into locals, `all.addAll(loadedAll)` with no in-loop `all.add(e)`,
  and `initialized = true` after `groups.addAll(loadedGroups)`;
- `prewarm` dispatches to `Dispatchers.IO`, calls `init(res)`, and no-ops once initialised;
- `CleverKeysService` calls `Emoji.prewarm(resources)` in the same warm-up block as the keyword
  index (asserted by position, so a later refactor cannot silently drop it);
- `EmojiGridView` and `EmojiGroupButtonsBar` still call `Emoji.init(context.resources)`.
