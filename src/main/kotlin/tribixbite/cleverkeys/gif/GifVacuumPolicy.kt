package tribixbite.cleverkeys.gif

/**
 * Whether a pack removal is worth rewriting the GIF database (2026-12-17 audit).
 *
 * `GifDatabase.removePack` used to run `VACUUM` at the end of every removal, unconditionally and
 * before anything told the rest of the app what had happened:
 *
 *  - `VACUUM` rewrites the **entire** database file — for this schema that is the `gifs` table plus a
 *    content-synced FTS4 index, which is what a 130k-GIF pack set produces — on the single connection
 *    every GIF query shares. Any GIF search, page step or the pane's own pack-change refresh that
 *    arrives meanwhile waits behind the exclusive lock.
 *  - It ran *inside* `removePack`, so the manager published [GifPackChangeSignal] (and the settings
 *    screen refreshed its pack list and toasted "removed") only after the rewrite finished: the grid
 *    kept showing the removed pack's tiles, and every DB user stalled, for the whole rewrite.
 *  - It ran even for a removal that freed a few kilobytes, where the rewrite is all cost and no
 *    reclaim. A *replace* (the same code path, before re-importing) freed pages that the incoming
 *    pack's rows reuse anyway — the file does not need rewriting for that.
 *
 * SQLite reuses free pages before growing the file again, so reclaiming early is never required for
 * correctness; it only matters when a large share of the file became free. This policy decides that
 * share, and the caller ([GifPackManager.removePack]) reclaims *after* publishing the change, through
 * `GifDatabase.reclaimSpace()`.
 *
 * Pure, so the threshold is unit-tested ([GifVacuumPolicyTest]) instead of living in a comment.
 */
object GifVacuumPolicy {

    /**
     * Share of the pre-removal table that must have been freed for a full rewrite to pay for itself.
     *
     * A rewrite costs a whole-file write; the reclaim is only the freed part. Below ~20% the file is
     * mostly rewritten to save a tail, and the removal is better left to SQLite's freelist — which is
     * exactly what a removal of one small pack out of several looks like.
     */
    const val MIN_FREED_PERCENT = 20

    /**
     * Whether to rewrite the file after a removal that deleted [freedGifs] rows and left
     * [remainingGifs] behind.
     *
     * Nothing freed (an unknown pack, a pack with no GIFs of its own) never reclaims, and a removal
     * of everything always does. Long arithmetic: a pack set is not near `Int.MAX_VALUE`, but the
     * comparison is a product and must not be able to wrap into a false answer.
     */
    fun shouldReclaim(freedGifs: Int, remainingGifs: Int): Boolean {
        if (freedGifs <= 0) return false
        val before = freedGifs.toLong() + remainingGifs.toLong()
        if (before <= 0) return false
        return freedGifs.toLong() * 100 >= before * MIN_FREED_PERCENT
    }
}
