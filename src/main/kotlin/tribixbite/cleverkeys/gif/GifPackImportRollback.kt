package tribixbite.cleverkeys.gif

/**
 * Whether a GIF-pack import must be undone, and why.
 *
 * The import writes the pack's rows to the database and then copies its files. Audit E-11 taught
 * the first half of this: a thumbnail copy that fails partway (disk full) used to be swallowed, so
 * a 10 %-complete pack installed as a wall of blank tiles; [ThumbnailImportResult] reports failures
 * now and the import rolls back. The comment on that rollback says "**any** failed copy now rolls
 * the import back too" — but only the thumbnail result was inspected. The full animations are
 * copied in the step *after* the gate and `importFullGifs` returned a bare success count, so a
 * partial animation copy installed silently: the pack looked complete in the grid, and every tap on
 * those tiles fell through `GifInsertPolicy` with no local media to a URL paste or "GIF media
 * unavailable".
 *
 * Pure, so the decision matrix is unit-tested ([GifPackImportRollbackTest]) instead of living
 * inside a suspend function that needs a database and a file system.
 */
object GifPackImportRollback {

    enum class Reason {
        /** The pack's rows landed but not one thumbnail: the grid could never render it. */
        NO_THUMBNAILS,

        /** Some thumbnails failed to copy — the pack would render as partly blank tiles. */
        PARTIAL_THUMBNAILS,

        /** Thumbnails are fine but some full animations failed to copy — taps would find no media. */
        PARTIAL_FULL_GIFS,
    }

    /**
     * @param importedRows number of GIF rows the pack wrote (0 means there is nothing to undo)
     * @param thumbnailsImported thumbnails copied successfully
     * @param thumbnailsFailed thumbnails whose copy threw
     * @param fullGifsFailed full animations whose copy threw (0 when the pack ships none)
     * @return the reason to roll the import back, or null to keep it
     */
    fun reasonFor(
        importedRows: Int,
        thumbnailsImported: Int,
        thumbnailsFailed: Int,
        fullGifsFailed: Int,
    ): Reason? = when {
        importedRows <= 0 -> null
        // Order matters: thumbnails decide whether the pack is usable at all, and a pack with
        // none of them is a different (and older) defect than a partial copy.
        thumbnailsImported == 0 -> Reason.NO_THUMBNAILS
        thumbnailsFailed > 0 -> Reason.PARTIAL_THUMBNAILS
        fullGifsFailed > 0 -> Reason.PARTIAL_FULL_GIFS
        else -> null
    }
}
