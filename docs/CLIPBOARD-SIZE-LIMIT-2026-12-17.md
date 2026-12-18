# The size-based history limit deleted the newest clips (2026-12-17)

Audit of the "rule tested, application untested" kind. `ClipboardSizeLimitPolicy` did not exist;
the arithmetic lived inside `ClipboardDatabase.applySizeLimitBytes`, and it ran backwards.

## The defect

```kotlin
// before: accumulate from the OLDEST and delete everything after the crossing point
ORDER BY timestamp ASC
do {
    totalSize += rowDbSize + mediaFileSize
    if (totalSize > maxSizeBytes) idsToDelete.add(id)   // ← the NEW rows
} while (cursor.moveToNext())
```

With a 5 MB limit and ten 1 MB clips — 1 MB each, oldest first — the running total passes 5 MB at
the sixth clip, so clips six to ten are deleted and clips one to five stay. The history keeps the
oldest content and **discards every clip the user copies once the budget is full**; in practice size
mode became "the first N clips you ever copy, forever".

Three things said the opposite:

- the method's own KDoc: *"Remove oldest history entries until total history size is under maxSizeMB"*;
- its count-based sibling `applySizeLimit`, which has always deleted `ORDER BY timestamp ASC LIMIT n`
  — the oldest rows;
- every clipboard manager the user has met.

Count mode is the default (`clipboard_limit_type`), so this only bit users who chose the size limit —
where it bit hard, because a full history then silently refuses new content.

## The fix

The direction of eviction is now a pure policy,
[`ClipboardSizeLimitPolicy`](../src/main/kotlin/tribixbite/cleverkeys/clipboard/ClipboardSizeLimitPolicy.kt):

```kotlin
evictionsOldestFirst(sizesOldestFirst, maxBytes)  // drop from the old end until the rest fits
survivorsOldestFirst(sizesOldestFirst, maxBytes)  // always a contiguous SUFFIX
```

`applySizeLimitBytes` collects `(id, size, mediaPath)` in `ORDER BY timestamp ASC` and deletes the
first `evictions` ids, so the surviving set is the newest run of clips that fits. Boundary semantics
are unchanged: a total exactly at the limit keeps everything (the comparison stays `>`), sizes are
still measured server-side with `LENGTH(CAST(content AS BLOB))` plus the on-disk media size, media
cleanup still only deletes a file when no other table references it, and the `Pair(entriesDeleted,
mediaPaths)` contract is untouched.

Not changed, deliberately: a *single* clip larger than the whole budget still cannot be kept (the
policy evicts it like any other row) — the per-item cap (`clipboard_max_item_size_kb`) is the tool
for that, and it rejects at capture with a message rather than evicting silently.

## Tests

`clipboard/ClipboardSizeLimitPolicyTest` (registered in `pureTestClasses`) pins the direction rather
than just the count: ten 1 MB clips in a 5 MB budget evict five **and the survivors are the last
five** — the assertion the old code fails. Plus: inclusive boundary, survivors always a contiguous
suffix across every budget, an oversized clip that cannot stay, the degenerate zero/negative budget,
monotonicity as the budget shrinks, and a source check that the database deletes the ids the policy
names and no longer keeps a running total of its own.

## Related claim already audited

The per-item cap itself (`storeClip`) rejects oversized text with `private_copy_too_large` and a
toast instead of truncating; `readTextFromUri` truncates instead. The asymmetry is intentional —
capture from the OS clipboard has no user to warn, a stream read does — and is left as is.
