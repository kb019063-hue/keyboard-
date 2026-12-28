package tribixbite.cleverkeys.gif

/**
 * Whether a GIF pack ships a thumbnail for every GIF it declares (2026-12-17 audit).
 *
 * ARC-038 / #149 taught this importer to reject a pack that ships **no** thumbnails, and audit E-11
 * taught it to roll back when thumbnail *copies* fail. Both are checks on a broken pack — and the
 * arithmetic one, the one that catches a pack that is merely *short*, was missing:
 * `hasImportableThumbnails` answers "does this directory hold at least one `.webp` with a numeric
 * id", and [GifPackImportRollback] only sees the copy results (`imported == 0`, `failed > 0`).
 *
 * So a pack that declares 100 GIFs and ships 3 thumbnails passed every gate: the rows landed, three
 * files were copied with no failures, the import returned `Success`, and the grid showed 97 blank
 * tiles — the exact symptom the earlier two fixes exist to prevent, reached by absence instead of by
 * a failed copy. (A truncated archive usually fails extraction outright; a hand-built or rebuilt
 * pack, which the import already contemplates in its manifest checks, does not have to.)
 *
 * The fix is a pre-flight count: the pack's own declared count against the thumbnails it actually
 * carries, decided *before* the duplicate check and the replace-removal, so a rejected pack never
 * writes a row and never destroys an installed pack.
 *
 * Pure, so the arithmetic is unit-tested ([GifPackCompletenessTest]); the file-walking half lives in
 * `GifPackManager.countImportableThumbnails` and is pinned against real directories in
 * [GifPackThumbnailValidationTest].
 */
object GifPackCompleteness {

    /**
     * How many of the pack's [declaredGifs] would have no thumbnail behind them.
     *
     * A pack that declares nothing, or that ships at least as many importable thumbnails as it
     * declares, has no shortfall — packs are free to ship more (shared ids, extra sizes) and the
     * rollback policy still decides what a *failed copy* means afterwards.
     */
    fun missingThumbnails(declaredGifs: Int, importableThumbnails: Int): Int {
        if (declaredGifs <= 0) return 0
        return (declaredGifs - importableThumbnails).coerceAtLeast(0)
    }

    /** Whether every declared GIF has a thumbnail of its own. */
    fun isComplete(declaredGifs: Int, importableThumbnails: Int): Boolean =
        missingThumbnails(declaredGifs, importableThumbnails) == 0
}
