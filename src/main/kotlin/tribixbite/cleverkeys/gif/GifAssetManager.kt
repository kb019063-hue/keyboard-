package tribixbite.cleverkeys.gif

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.drawable.Drawable
import android.net.Uri
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import tribixbite.cleverkeys.AtomicFileWrite
import java.io.File
import java.io.IOException
import java.io.InputStream

/**
 * Manages GIF file storage with partitioned subdirectory layout.
 *
 * Storage layout (partitioned by id÷1000 to stay under 1000 files/dir):
 * - {filesDir}/gifs/thumbs/{partition}/{id}.webp  (static first-frame thumbnails)
 * - {filesDir}/gifs/full/{partition}/{id}.webp    (animated WebP, imported from the pack)
 *
 * No assets bundled in APK — all data imported from user-downloaded pack ZIPs.
 */
class GifAssetManager private constructor(private val context: Context) {

    private val gifsBaseDir: File by lazy {
        File(context.filesDir, "gifs").also { it.mkdirs() }
    }

    // Resolve a partitioned file from a Gif object
    private fun thumbFile(gif: Gif): File = File(context.filesDir, gif.getThumbnailPath())
    private fun fullFile(gif: Gif): File = File(context.filesDir, gif.getFullPath())

    // Resolve a partitioned file from a raw gif ID
    private fun thumbFileById(id: Long): File = File(context.filesDir, Gif.getPartitionedPath(Gif.THUMBS_DIR, id))
    private fun fullFileById(id: Long): File = File(context.filesDir, Gif.getPartitionedPath(Gif.FULL_DIR, id))

    /**
     * What is on disk for one GIF's animation: whether the file exists and when it was written
     * (round 80).
     *
     * A pack that ships an animation writes this file during its own import, so the modification
     * time is evidence of *which* import last delivered it — see [GifFullClaimEvidence]. `0` means
     * the platform could not answer, which the rule treats as no evidence rather than as old.
     */
    fun fullFileState(gifId: Long): GifMediaFileState {
        val file = fullFileById(gifId)
        val exists = file.exists()
        return GifMediaFileState(exists = exists, modifiedAt = if (exists) file.lastModified() else 0L)
    }

    /**
     * Whether one GIF's thumbnail is really on disk, by id (round 82).
     *
     * Same predicate [hasThumbnail] uses on a [Gif]: present **and** non-empty. A zero-byte file is
     * what a copy killed between create and write leaves behind, and it decodes to nothing, so it
     * counts as missing here — a tile bound to it would be blank either way.
     */
    fun hasThumbnailFile(gifId: Long): Boolean {
        val file = thumbFileById(gifId)
        return file.exists() && file.length() > 0
    }

    /**
     * Check if a thumbnail exists on disk.
     */
    fun hasThumbnail(gif: Gif): Boolean {
        val file = thumbFile(gif)
        return file.exists() && file.length() > 0
    }

    /**
     * Check if the full animation exists on disk (cached).
     */
    fun hasFullAnimation(gif: Gif): Boolean {
        val file = fullFile(gif)
        return file.exists() && file.length() > 0
    }

    /**
     * Get the URI for the thumbnail (for image loaders like Coil).
     * Returns null if the thumbnail has not been imported.
     */
    fun getThumbnailUri(gif: Gif): Uri? {
        val file = thumbFile(gif)
        return if (file.exists() && file.length() > 0) Uri.fromFile(file) else null
    }

    /**
     * Get the URI for the full animation.
     * Returns null if not available.
     */
    fun getFullAnimationUri(gif: Gif): Uri? {
        val file = fullFile(gif)
        return if (file.exists() && file.length() > 0) Uri.fromFile(file) else null
    }

    /**
     * Get the File for the full animation (for sharing/commitContent).
     * Returns null if not available.
     */
    fun getGifFile(gif: Gif): File? {
        val file = fullFile(gif)
        return if (file.exists() && file.length() > 0) file else null
    }

    /**
     * Load thumbnail as Drawable (synchronous, for adapters).
     */
    fun loadThumbnailSync(gif: Gif): Drawable? {
        val file = thumbFile(gif)
        return if (file.exists()) {
            try {
                Drawable.createFromPath(file.absolutePath)
            } catch (e: Exception) {
                null
            }
        } else null
    }

    /**
     * Load thumbnail as InputStream.
     */
    fun openThumbnail(gif: Gif): InputStream? {
        val file = thumbFile(gif)
        return try {
            if (file.exists()) file.inputStream() else null
        } catch (e: Exception) {
            null
        }
    }

    /**
     * Load full animation as InputStream.
     */
    fun openFullAnimation(gif: Gif): InputStream? {
        val file = fullFile(gif)
        return try {
            if (file.exists()) file.inputStream() else null
        } catch (e: Exception) {
            null
        }
    }

    // TOMBSTONE (2026-12-17): `cacheFullAnimation(gif, ByteArray)` and
    // `cacheFullAnimation(gif, InputStream)` lived here. Nothing called either one, in this app or
    // in any test: the only thing that ever puts an animation into `gifs/full/` is the pack import
    // ([importFullGifs]), and a tap hands `insertGif` the imported file directly. Their KDoc said
    // "save a downloaded animation", which is what kept them looking like live plumbing on an
    // on-demand fetch path that does not exist. Do not restore them without that fetch.

    /**
     * Import thumbnails from an extracted pack directory.
     * Handles both flat layout (thumbs/000001.webp) and partitioned layout (thumbs/000/000001.webp).
     *
     * Audit E-11: per-file copy failures are COUNTED, not just logged. A disk-full ENOSPC
     * partway through a large pack used to be invisible (the old Int return was just the
     * success count), so a 10%-copied import sailed past the ARC-038 zero-thumbnail gate
     * and installed a wall of mostly-blank tiles. [GifPackManager] now rolls the import
     * back when [ThumbnailImportResult.failed] > 0.
     *
     * @return imported/failed counts
     */
    suspend fun importThumbnails(sourceThumbsDir: File): ThumbnailImportResult = withContext(Dispatchers.IO) {
        if (!sourceThumbsDir.exists() || !sourceThumbsDir.isDirectory) {
            return@withContext ThumbnailImportResult(0, 0)
        }

        var count = 0
        var failed = 0
        val written = HashSet<Long>()
        sourceThumbsDir.walkTopDown()
            .filter { it.isFile && it.extension == "webp" }
            .forEach { srcFile ->
                val idStr = srcFile.nameWithoutExtension
                val id = idStr.toLongOrNull() ?: return@forEach
                val destFile = thumbFileById(id)
                destFile.parentFile?.mkdirs()
                try {
                    // All-or-nothing (round 24). `copyTo(overwrite = true)` truncated the
                    // destination first, so a copy cut short — a process kill mid-import, a full
                    // disk, an unreadable source — left a truncated .webp where a working
                    // thumbnail had been, and the grid rendered it as a blank tile. The sibling
                    // full-animation import right below already copied through a helper; this one
                    // did not.
                    copyThumbnail(srcFile, destFile)
                    count++
                    // Round 82: the ids that actually landed, so the caller can tell a pack that
                    // lists a GIF it ships no thumbnail for (two names for one id make the file
                    // count lie, and `gif_count` is optional anyway).
                    written.add(id)
                } catch (e: Exception) {
                    failed++
                    Log.w(TAG, "Failed to import thumbnail $idStr: ${e.message}")
                }
            }
        Log.i(TAG, "Imported $count thumbnails ($failed failed) from ${sourceThumbsDir.absolutePath}")
        ThumbnailImportResult(count, failed, written)
    }

    /**
     * Import full animated GIF files from an extracted pack directory.
     * Handles both flat layout (full/000001.webp) and partitioned layout (full/000/000001.webp).
     *
     * Audit E-11's other half: this used to return only a success count, so a copy that failed
     * partway (disk full mid-pack) was indistinguishable from a complete one — the pack installed
     * with animations missing, and every tap on those tiles fell back to "GIF media unavailable".
     * Failures are counted now, exactly like [importThumbnails], so the caller can roll back, and
     * the first exception is kept so the refusal can name the real reason.
     *
     * Round 81: only ids the pack has a row for are copied ([GifPackAnimationClaims.copyableId]).
     * A file the database can never claim is invisible to every removal — `removePack` orphans what
     * its rows claim — so copying it would leave media on disk that no installed pack explains and
     * nothing can reclaim.
     *
     * @param memberIds the GIF ids this pack has a membership row for
     * @return imported/failed counts and the first failure, if any
     */
    suspend fun importFullGifs(
        sourceFullDir: File,
        memberIds: Set<Long>,
    ): FullGifImportResult = withContext(Dispatchers.IO) {
        if (!sourceFullDir.exists() || !sourceFullDir.isDirectory) {
            return@withContext FullGifImportResult(0, 0, null)
        }

        var count = 0
        var failed = 0
        var unattributable = 0
        var firstFailure: Exception? = null
        sourceFullDir.walkTopDown()
            .filter { it.isFile && it.extension == "webp" }
            .forEach { srcFile ->
                // Same predicate the importer claims with (round 76), narrowed to the ids this pack
                // can claim at all (round 81): a file the copier skips must not be claimed, and a
                // file that cannot be claimed must not be copied.
                val id = GifPackAnimationClaims.copyableId(srcFile.name, memberIds)
                if (id == null) {
                    if (GifPackAnimationClaims.idOf(srcFile.name) != null) unattributable++
                    return@forEach
                }
                val idStr = srcFile.nameWithoutExtension
                val destFile = fullFileById(id)
                destFile.parentFile?.mkdirs()
                try {
                    copyWhole(srcFile, destFile)
                    count++
                } catch (e: Exception) {
                    failed++
                    if (firstFailure == null) firstFailure = e
                    Log.w(TAG, "Failed to import full GIF $idStr: ${e.message}")
                }
            }
        Log.i(
            TAG,
            "Imported $count full GIFs ($failed failed, $unattributable not claimed by this pack) " +
                "from ${sourceFullDir.absolutePath}"
        )
        FullGifImportResult(count, failed, firstFailure)
    }

    /**
     * Remove thumbnail and full animation files for specific GIF IDs.
     * Cleans up empty partition directories afterward.
     */
    suspend fun removeThumbnails(gifIds: List<Long>) = withContext(Dispatchers.IO) {
        removeFiles(gifIds, thumb = true, full = true)
    }

    /**
     * Remove only full animated GIF files (keep thumbnails).
     * Used when a pack providing full GIFs is removed but another pack still
     * references the same gif_ids for thumbnail browsing.
     */
    suspend fun removeFullGifs(gifIds: List<Long>) = withContext(Dispatchers.IO) {
        removeFiles(gifIds, thumb = false, full = true)
    }

    private fun removeFiles(gifIds: List<Long>, thumb: Boolean, full: Boolean) {
        val partitionDirs = mutableSetOf<File>()
        for (id in gifIds) {
            if (thumb) {
                val thumbF = thumbFileById(id)
                if (thumbF.exists()) {
                    thumbF.parentFile?.let { partitionDirs.add(it) }
                    thumbF.delete()
                }
            }
            if (full) {
                val fullF = fullFileById(id)
                if (fullF.exists()) {
                    fullF.parentFile?.let { partitionDirs.add(it) }
                    fullF.delete()
                }
            }
        }
        // Clean up empty partition subdirectories
        for (dir in partitionDirs) {
            if (dir.exists() && dir.isDirectory && (dir.listFiles()?.isEmpty() == true)) {
                dir.delete()
            }
        }
        Log.i(TAG, "Removed files for ${gifIds.size} GIFs (thumb=$thumb, full=$full)")
    }

    /**
     * Get total storage used (thumbs + full animations) in bytes.
     */
    fun getTotalStorageUsed(): Long {
        return gifsBaseDir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
    }

    /**
     * Get count of available thumbnails (walks partitioned subdirectories).
     */
    fun getThumbnailCount(): Int {
        val thumbsBase = File(context.filesDir, Gif.THUMBS_DIR)
        return thumbsBase.walkTopDown().filter { it.isFile && it.extension == "webp" }.count()
    }

    /**
     * Get count of cached full animations (walks partitioned subdirectories).
     */
    fun getCachedCount(): Int {
        val fullBase = File(context.filesDir, Gif.FULL_DIR)
        return fullBase.walkTopDown().filter { it.isFile && it.extension == "webp" }.count()
    }

    /**
     * Clear everything — thumbnails, full animations, pack downloads.
     * Called when user removes all GIF data.
     */
    suspend fun clearAll(): Int = withContext(Dispatchers.IO) {
        gifsBaseDir.deleteRecursively()
        val packDir = File(context.filesDir, "gif_packs")
        if (packDir.exists()) packDir.deleteRecursively()
        // Round 78: a replacement snapshot is a whole pack's media sitting in the cache, and it
        // survived this call — "Remove all GIF data" left a copy of the removed pack behind, where
        // getTotalStorageUsed() never counted it. Nothing can be live here (that would be an import
        // in flight while the user clears all GIF data), so every one of them goes.
        val snapshots = deleteStaleGifReplacementSnapshots(context.cacheDir)
        if (snapshots.isNotEmpty()) {
            Log.i(TAG, "Cleared ${snapshots.size} GIF replacement snapshot(s): $snapshots")
        }
        // Round 83: `deleteRecursively()` reports its failure as a boolean nobody read, so "remove
        // all" could print success over a directory that was still there. The count is what is
        // actually left on disk, measured after the attempt.
        val leftovers = countGifMediaFiles(File(context.filesDir, "gifs")) +
            countGifMediaFiles(packDir)
        Log.i(TAG, "Cleared all GIF storage ($leftovers file(s) left behind)")
        leftovers
    }

    companion object {
        /**
         * Copy one thumbnail to [dest] all-or-nothing: the old thumbnail survives a failed copy
         * instead of being replaced by a truncated one (round 24, [AtomicFileWrite]).
         *
         * Throws on failure so [importThumbnails]' existing per-file catch still counts it —
         * `GifPackManager` rolls the whole import back when any copy failed (audit E-11).
         */
        /**
         * Regular files still under [root], or `0` when it is gone (round 83).
         *
         * The measurement "remove all GIF data" reports: a `deleteRecursively()` that returned false
         * used to be indistinguishable from one that emptied the tree. Walks without following
         * anything and counts files only, so an empty directory tree counts as cleared.
         */
        internal fun countGifMediaFiles(root: File): Int {
            if (!root.exists()) return 0
            return root.walkTopDown().count { it.isFile }
        }

        internal fun copyThumbnail(src: File, dest: File) {
            val written = AtomicFileWrite.write(dest) { out ->
                src.inputStream().use { it.copyTo(out) }
            }
            if (!written) throw IOException("could not copy ${src.name} to ${dest.name}")
        }

        /**
         * Copy [src] to [dest] all-or-nothing. The producer first writes a unique sibling staging
         * file; only a complete copy is then renamed over [dest] through [AtomicFileWrite]. Thus a
         * failed copy leaves both a previous animation and the absence of one exactly as they were.
         *
         * The [copy] parameter remains a test seam with its original `(source, destination)` shape;
         * it receives the staging file, never the live destination.
         */
        internal fun copyWhole(
            src: File,
            dest: File,
            copy: (File, File) -> Unit = { from, to -> from.copyTo(to, overwrite = true) },
        ) {
            val absolute = dest.absoluteFile
            val parent = absolute.parentFile ?: throw IOException("GIF destination has no parent")
            if (!parent.isDirectory && !parent.mkdirs() && !parent.isDirectory) {
                throw IOException("could not create GIF destination directory")
            }
            val staging = File.createTempFile("gif-", ".staging", parent)
            try {
                copy(src, staging)
                val written = AtomicFileWrite.write(absolute) { out ->
                    staging.inputStream().use { it.copyTo(out) }
                }
                if (!written) throw IOException("could not replace ${absolute.name}")
            } finally {
                staging.delete()
            }
        }

        private const val TAG = "GifAssetManager"

        // Process-lifetime singleton holding only the applicationContext (see getInstance),
        // so it never leaks an Activity/Service. release() clears it when GIF is disabled.
        @SuppressLint("StaticFieldLeak")
        @Volatile
        private var instance: GifAssetManager? = null

        fun getInstance(context: Context): GifAssetManager {
            return instance ?: synchronized(this) {
                instance ?: GifAssetManager(context.applicationContext).also { instance = it }
            }
        }

        /** Release singleton (call when GIF panel is disabled or all data removed). */
        fun release() {
            synchronized(this) {
                instance = null
            }
        }
    }
}

/** On-disk state of one GIF's animation file (round 80). */
data class GifMediaFileState(
    val exists: Boolean,
    /** Modification time in milliseconds, or `0` when unknown. */
    val modifiedAt: Long
)

/**
 * Audit E-11: outcome of a thumbnail import — successes AND per-file failures, so a
 * partial copy (disk full mid-pack) is detectable instead of masquerading as success.
 */
data class ThumbnailImportResult(
    val imported: Int,
    val failed: Int,
    /** The GIF ids whose thumbnail this import wrote (round 82). */
    val ids: Set<Long> = emptySet(),
)

/**
 * Audit E-11 (full animations): outcome of a full-GIF import — successes AND per-file failures,
 * plus the first exception so a rollback can report the real cause (storage full, unreadable
 * member) through the localized [tribixbite.cleverkeys.PackImportFailure].
 */
data class FullGifImportResult(
    val imported: Int,
    val failed: Int,
    val firstFailure: Exception? = null,
)
