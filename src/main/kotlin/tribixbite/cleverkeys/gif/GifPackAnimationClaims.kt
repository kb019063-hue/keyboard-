package tribixbite.cleverkeys.gif

/**
 * Which GIFs a pack's `full/` directory can actually deliver (2026-12-17 audit, round 76).
 *
 * [GifDatabase]'s `gif_pack_membership.has_full_gif` is a **per-(gif, pack) claim**: "removing this
 * pack may delete this GIF's animation, and no other installed pack can put it back". [GifDatabase.removePack]
 * reads it twice — once to pick the animation files it may delete, once to spare the ones another
 * installed pack still claims.
 *
 * It used to be written pack-wide: [GifDatabase.importPack] flagged **every** row of a pack with the
 * single boolean "this archive contains at least one animation". A pack that ships 5 animations for
 * 200 GIFs therefore claimed all 200. Nothing was broken while that pack stayed installed, but the
 * claim lies about provenance, and provenance is the only thing `removePack` can act on:
 *
 * * remove the pack that *did* ship GIF 100's animation while the over-claiming pack still lists
 *   GIF 100 → the file is spared, and it stays on disk forever with no installed pack able to
 *   explain it: a thumbnail-and-animation directory the storage number counts and nothing can
 *   reclaim ([GifVacuumPolicy] only vacuums the database, [GifAssetManager.clearAll] only on
 *   "remove all");
 * * the reverse: the pack is gone, its animation file is not, and the next tap on that tile plays
 *   an animation from a pack the user removed.
 *
 * The honest claim is the set of ids the copier will actually place, so the predicate lives here and
 * both sides use it: [GifAssetManager.importFullGifs] to decide what to copy, and
 * [GifDatabase.importPack] to decide what to claim. Keep them identical — a claim for a file the
 * copier skips pins that file forever.
 */
internal object GifPackAnimationClaims {

    /** The animation extension the copier accepts, matched exactly as [java.io.File.getExtension] does. */
    private const val ANIMATION_EXTENSION = "webp"

    /**
     * The GIF id a full-animation file name stands for, or `null` when the copier would skip it.
     *
     * Same rule as `importFullGifs`: a `webp` file whose name (without extension) parses as a GIF
     * id. `123.webp` → `123`; `notes.txt`, `12.PNG`, `cover.webp` and `packdb.webp` → `null`.
     */
    fun idOf(fileName: String): Long? {
        val at = fileName.lastIndexOf('.')
        if (at < 0) return null
        if (fileName.substring(at + 1) != ANIMATION_EXTENSION) return null
        return fileName.substring(0, at).toLongOrNull()
    }

    /** The ids a pack ships an animation for, given its `full/` directory's file names. */
    fun shippingIds(fileNames: Iterable<String>): Set<Long> {
        val ids = HashSet<Long>()
        for (name in fileNames) idOf(name)?.let(ids::add)
        return ids
    }
}
