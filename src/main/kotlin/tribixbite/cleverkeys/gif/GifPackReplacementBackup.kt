package tribixbite.cleverkeys.gif

import android.content.Context
import java.io.File
import java.io.IOException

/**
 * Recoverable state for replacing one installed GIF pack.
 *
 * The database snapshot restores rows and memberships. Media is snapshotted only for IDs claimed
 * by the old pack or present in the incoming thumbnail/full-animation directories: those are the
 * only files the replacement can remove or overwrite. Shared IDs are included deliberately.
 */
internal class GifPackReplacementBackup private constructor(
    private val context: Context,
    private val database: GifDatabase,
    private val directory: File,
    private val databaseSnapshot: File,
    private val media: List<MediaEntry>,
) {

    private data class MediaEntry(
        val destination: File,
        val backup: File?,
        /** A non-file occupant must survive a failed import, not be mistaken for a new file. */
        val preserveExisting: Boolean,
    )

    companion object {
        fun create(
            context: Context,
            database: GifDatabase,
            packId: String,
            packName: String,
            thumbsDir: File,
            fullDir: File,
        ): GifPackReplacementBackup {
            // Round 78: named and described by the shared helpers, so a snapshot that outlives the
            // import can be attributed to its pack and reclaimed by a later one (or by "remove all
            // GIF data") instead of sitting in the cache as an anonymous copy of a whole pack.
            val createdAt = System.currentTimeMillis()
            val directory = File(
                context.cacheDir,
                gifReplacementSnapshotName(createdAt, System.nanoTime()),
            )
            if (!directory.isDirectory && !directory.mkdirs() && !directory.isDirectory) {
                throw IOException("Could not create GIF replacement snapshot directory")
            }
            writeGifReplacementSnapshotManifest(directory, packId, packName, createdAt)
            try {
                val ids = (
                    database.packGifIds(packId) + mediaIds(thumbsDir) + mediaIds(fullDir)
                    ).toSet()
                val databaseSnapshot = File(directory, "database.db")
                database.snapshotDatabase(databaseSnapshot)
                val entries = ids.flatMap { id ->
                    listOf(true, false).map { thumbnail ->
                        val base = if (thumbnail) Gif.THUMBS_DIR else Gif.FULL_DIR
                        val destination = File(context.filesDir, Gif.getPartitionedPath(base, id))
                        val kind = if (thumbnail) "thumbs" else "full"
                        val backup = File(directory, "media/$kind/$id.webp")
                        when {
                            destination.isFile -> {
                                backup.parentFile?.let {
                                    if (!it.isDirectory && !it.mkdirs() && !it.isDirectory) {
                                        throw IOException("Could not create GIF media snapshot directory")
                                    }
                                }
                                destination.copyTo(backup, overwrite = true)
                                MediaEntry(destination, backup, preserveExisting = false)
                            }
                            destination.exists() -> MediaEntry(destination, null, preserveExisting = true)
                            else -> MediaEntry(destination, null, preserveExisting = false)
                        }
                    }
                }
                return GifPackReplacementBackup(
                    context, database, directory, databaseSnapshot, entries,
                )
            } catch (e: Exception) {
                directory.deleteRecursively()
                throw e
            }
        }

        /**
         * Rebuild a backup for a snapshot that outlived its import (round 79).
         *
         * Round 78 left these directories identifiable and reclaimable but not restorable: the only
         * way to [restore] one was the local variable inside the import that made it. Everything a
         * restore needs is on disk, so the entries are reconstructed from it —
         * [gifSnapshotRestoreCopies] maps each `media/<kind>/<id>.webp` back to the partitioned path
         * the importer writes, which is where the grid reads it.
         *
         * A reconstructed entry always has a snapshot file; nothing here deletes a live file the
         * snapshot does not hold (a file the failed import created and this copy never saw is left
         * alone — there is no evidence it was ours).
         */
        fun fromLeftover(
            context: Context,
            database: GifDatabase,
            directory: File,
        ): GifPackReplacementBackup {
            val databaseSnapshot = File(directory, "database.db")
            if (!databaseSnapshot.isFile) {
                throw IOException("GIF replacement snapshot has no database copy")
            }
            val media = gifSnapshotRestoreCopies(directory, context.filesDir)
                .map { (backup, destination) ->
                    MediaEntry(destination, backup, preserveExisting = false)
                }
            return GifPackReplacementBackup(
                context, database, directory, databaseSnapshot, media,
            )
        }

        private fun mediaIds(directory: File): Set<Long> {
            if (!directory.isDirectory) return emptySet()
            return directory.walkTopDown()
                .filter { it.isFile && it.extension == "webp" }
                .mapNotNull { it.nameWithoutExtension.toLongOrNull() }
                .toSet()
        }
    }

    /**
     * Restore every media entry and **the whole database**, attempting both even if one part fails.
     *
     * The whole-database form is the fallback: a snapshot written before round 78 carries no manifest
     * pack id, so there is no way to scope the restore ([restorePack] is the normal path since round
     * 86). The failed-import rollback also uses it, where every pack in the snapshot is the pack being
     * replaced.
     */
    fun restore() {
        restoreMediaAnd { database.restoreDatabaseSnapshot(databaseSnapshot) }
    }

    /**
     * Restore the media and only [packId]'s rows (round 86).
     *
     * A replacement snapshot exists to undo one interrupted pack replacement; copying the whole
     * database back also undid every pack imported since it was taken (round 85 reclaimed the media
     * that left behind). This keeps every other pack exactly as it is.
     */
    fun restorePack(packId: String) {
        restoreMediaAnd { database.restorePackSnapshot(databaseSnapshot, packId) }
    }

    /** Media first, then [restoreDatabase]; both are attempted, and both may fail independently. */
    private fun restoreMediaAnd(restoreDatabase: () -> Unit) {
        var failure = restoreMedia()
        try {
            restoreDatabase()
        } catch (e: Exception) {
            failure = if (failure == null) e else failure.also { it.addSuppressed(e) }
        }
        failure?.let { throw IOException("Could not completely restore replaced GIF pack", it) }
    }

    /** Put every recorded media entry back as it was, answering the first failure (if any). */
    private fun restoreMedia(): Exception? {
        var failure: Exception? = null
        for (entry in media) {
            try {
                if (entry.preserveExisting) continue
                val backup = entry.backup
                if (backup?.isFile == true) {
                    GifAssetManager.copyWhole(backup, entry.destination)
                } else if (entry.destination.exists()) {
                    val removed = if (entry.destination.isDirectory) {
                        entry.destination.deleteRecursively()
                    } else {
                        entry.destination.delete()
                    }
                    if (!removed) {
                        throw IOException("Could not remove replacement media ${entry.destination.name}")
                    }
                }
            } catch (e: Exception) {
                failure = if (failure == null) e else failure.also { it.addSuppressed(e) }
            }
        }
        return failure
    }

    /** Location retained when a restore itself could not complete. */
    val snapshotPath: String get() = directory.absolutePath

    /** Discard the snapshot only after a successful import or a successful restore. */
    fun delete() {
        directory.deleteRecursively()
    }
}
