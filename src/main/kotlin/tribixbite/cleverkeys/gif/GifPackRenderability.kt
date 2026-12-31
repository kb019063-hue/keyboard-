package tribixbite.cleverkeys.gif

/**
 * Which of a pack's rows can never render (round 82).
 *
 * A membership row promises the grid a tile, and a tile needs its thumbnail on disk. The importer's
 * pre-flight ([GifPackCompleteness]) compares the pack's **declared** `gif_count` with the thumbnails
 * it carries, and both halves of that comparison can be fooled: `gif_count` is optional (`optInt(…,
 * 0)`), and a directory may hold two names for one id (`1.webp`, `000001.webp`) that count twice. So a
 * pack can install with rows whose thumbnail was never inside the archive — the grid binds them
 * through Coil, the request fails, the holder stays on the blank bitmap it was cleared to, and the
 * tile is still tappable and still reports "GIF media unavailable".
 *
 * The answer is not to guess again before the copy: after it, the import knows exactly which ids it
 * wrote, and the disk knows the rest. A row survives when its thumbnail landed **in this import** or
 * is already on disk from another pack sharing the id — anything else cannot render, now or later.
 *
 * Pure, so the truth table is unit-tested ([GifPackRenderabilityTest]) instead of living inside the
 * suspend import; the file half is [GifAssetManager.hasThumbnailFile], pinned against a real tree in
 * [GifAssetManagerPartialImportTest].
 */
internal object GifPackRenderability {

    /**
     * @param packIds every GIF id this pack has a membership row for
     * @param writtenIds the ids whose thumbnail this import actually wrote
     * @param onDisk asks the file system whether an id's thumbnail exists (and is non-empty)
     * @return the ids whose rows cannot render, in the order they appear in [packIds]
     */
    fun unrenderable(
        packIds: Collection<Long>,
        writtenIds: Set<Long>,
        onDisk: (Long) -> Boolean,
    ): List<Long> = packIds.filterNot { id -> id in writtenIds || onDisk(id) }
}
