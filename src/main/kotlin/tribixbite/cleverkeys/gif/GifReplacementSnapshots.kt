package tribixbite.cleverkeys.gif

import java.io.File

/**
 * The replacement snapshot's name, manifest, and reclamation (2026-12-17 audit, round 78).
 *
 * [GifPackReplacementBackup] copies the installed pack's database *and every media file the
 * replacement can overwrite or delete* into `cacheDir/gif_pack_replace_<millis>_<nano>/`, then
 * [GifPackManager] either discards it (the import committed) or puts it back (the import failed).
 * That in-process hand-off is the whole of the recovery story, and it has three holes this file
 * closes:
 *
 * * **Nothing identified a leftover.** The directory name was two timestamps and nothing else, so a
 *   snapshot left by a killed process — or kept on purpose after a failed restore ("it may be the
 *   only remaining copy of the old pack") — could not be attributed to a pack by a human or by any
 *   later version of the app.
 * * **Nothing reclaimed a leftover.** No code in the repository reads that prefix, the OS may drop
 *   it whenever the cache is under pressure (silently destroying the copy the crash path kept),
 *   and the user's own "Remove all GIF data" missed it: [GifAssetManager.clearAll] clears
 *   `filesDir/gifs` and `filesDir/gif_packs`, so a retained snapshot survived the removal of every
 *   GIF in the app — and `getTotalStorageUsed()`, which walks `gifs/`, never counted it.
 * * **Nothing counted.** A full pack's thumbnails plus animations is the largest thing the app
 *   stores; kept in the cache, unreachable, it is invisible on the settings screen that exists to
 *   show exactly that number.
 *
 * So: named by [gifReplacementSnapshotName], described by a one-line-per-field manifest written at
 * creation, and reclaimable by [deleteStaleGifReplacementSnapshots] — from the start of an import
 * (a leftover cannot be live then: imports are serialised by [GifPackManager]'s import lock) and
 * from "remove all GIF data", which must not leave a copy behind.
 *
 * Pure `java.io`, no `android.*`, so the contract is testable under the pure runner (the same shape
 * as `deleteStaleOptimizedModelCache`).
 */

/** Prefix shared by every replacement snapshot directory. Never matches `gif_pack_import_*`. */
internal const val GIF_REPLACEMENT_SNAPSHOT_PREFIX = "gif_pack_replace_"

/** Manifest member inside a snapshot directory. */
internal const val GIF_REPLACEMENT_SNAPSHOT_MANIFEST = "snapshot.txt"

/** Directory name for one snapshot. Milliseconds for a reader, nanoseconds for uniqueness. */
internal fun gifReplacementSnapshotName(nowMillis: Long, nano: Long): String =
    "$GIF_REPLACEMENT_SNAPSHOT_PREFIX${nowMillis}_$nano"

/**
 * Record what a snapshot is for, so a leftover can be named in a log line instead of being an
 * anonymous multi-megabyte directory.
 *
 * One `key=value` per line; newlines and `=` are stripped from the values because the pack name is
 * arbitrary user-visible text and this file must stay one line per field. A failure here is not
 * worth failing an import over: the manifest is diagnostic, the snapshot is not.
 */
internal fun writeGifReplacementSnapshotManifest(
    directory: File,
    packId: String,
    packName: String,
    createdAtMillis: Long,
) {
    if (!directory.isDirectory && !directory.mkdirs() && !directory.isDirectory) return
    val text = buildString {
        appendLine("pack_id=${oneLine(packId)}")
        appendLine("pack_name=${oneLine(packName)}")
        appendLine("created_at=$createdAtMillis")
    }
    runCatching { File(directory, GIF_REPLACEMENT_SNAPSHOT_MANIFEST).writeText(text) }
}

/** The pack a snapshot belongs to, or `null` when there is no manifest (or it is unreadable). */
internal fun readGifReplacementSnapshotPackId(directory: File): String? =
    runCatching {
        File(directory, GIF_REPLACEMENT_SNAPSHOT_MANIFEST).useLines { lines ->
            lines.firstOrNull { it.startsWith("pack_id=") }?.removePrefix("pack_id=")?.ifEmpty { null }
        }
    }.getOrNull()

/**
 * Delete replacement snapshots under [cacheDir] and return the pack ids of those removed (or their
 * directory names when a snapshot carried no manifest).
 *
 * Only directories whose name starts with [GIF_REPLACEMENT_SNAPSHOT_PREFIX] are considered: the
 * import's own extraction directory (`gif_pack_import_*`) and anything else in the cache are left
 * alone. [keep] names the one directory to preserve — the live snapshot — and is `null` when the
 * caller knows none can be live ("remove all GIF data").
 */
internal fun deleteStaleGifReplacementSnapshots(
    cacheDir: File,
    keep: String? = null,
): List<String> {
    val removed = mutableListOf<String>()
    for (entry in cacheDir.listFiles() ?: emptyArray()) {
        if (!entry.isDirectory) continue
        if (!entry.name.startsWith(GIF_REPLACEMENT_SNAPSHOT_PREFIX)) continue
        if (entry.name == keep) continue
        val label = readGifReplacementSnapshotPackId(entry) ?: entry.name
        if (entry.deleteRecursively()) removed.add(label)
    }
    return removed
}

private fun oneLine(value: String): String =
    value.replace('\n', ' ').replace('\r', ' ').replace("=", " ")

/**
 * One snapshot the user can put back (round 79).
 *
 * Round 78 made a leftover snapshot identifiable and reclaimable; the recovery the code kept
 * promising still did not exist — [GifPackReplacementBackup.restore] is reachable only through the
 * import that created it, so a snapshot that outlived a killed process could only ever be deleted.
 * This is what Settings lists: the snapshot's own directory name (its handle), the pack it belongs
 * to, and how big the copy is.
 */
data class GifRecoverablePack(
    /** Directory name under `cacheDir`; the handle a restore is asked for. */
    val directoryName: String,
    /** From the manifest; `null` for a snapshot written before round 78 (or one whose manifest was lost). */
    val packId: String?,
    val packName: String?,
    val createdAtMillis: Long,
    /** Bytes the snapshot holds — the pack's media plus its database copy. */
    val sizeBytes: Long,
) {
    /** What to show the user: the pack's name, then its id, then the directory name. */
    val label: String get() = packName?.takeIf { it.isNotBlank() } ?: packId ?: directoryName
}

/**
 * The snapshots under [cacheDir] that can actually be restored, newest first.
 *
 * A snapshot without its `database.db` cannot put the rows back, so it is not offered (it stays for
 * the sweep to reclaim). A directory without a manifest is still offered — it holds a pack's media
 * and its database — with [GifRecoverablePack.packId] unknown, because refusing to show it would be
 * the same dead end round 78 removed.
 */
internal fun listGifReplacementSnapshots(cacheDir: File): List<GifRecoverablePack> {
    val directories = (cacheDir.listFiles() ?: emptyArray())
        .filter { it.isDirectory && it.name.startsWith(GIF_REPLACEMENT_SNAPSHOT_PREFIX) }
        .filter { File(it, "database.db").isFile }
    return directories.map { dir ->
        val manifest = readGifReplacementSnapshotManifest(dir)
        GifRecoverablePack(
            directoryName = dir.name,
            packId = manifest.packId,
            packName = manifest.packName,
            createdAtMillis = manifest.createdAtMillis,
            sizeBytes = dir.walkTopDown().filter { it.isFile }.sumOf { it.length() },
        )
    }.sortedByDescending { it.createdAtMillis }
}

/** What [GifPackManager.restoreSnapshot] did (round 79). */
sealed class GifSnapshotRestoreResult {
    /** The pack is back: media copied, rows restored, snapshot deleted. Carries its display name. */
    data class Restored(val packLabel: String) : GifSnapshotRestoreResult()

    /** No such snapshot, or a name that is not a snapshot directory. */
    object Missing : GifSnapshotRestoreResult()

    /** The restore started and did not complete; the snapshot is still there to retry. */
    data class Failed(val cause: Exception) : GifSnapshotRestoreResult()
}

/** The manifest fields, as written by [writeGifReplacementSnapshotManifest]. */
internal data class GifSnapshotManifest(
    val packId: String?,
    val packName: String?,
    val createdAtMillis: Long,
)

/** Read a snapshot's manifest; every field is optional and nothing here throws. */
internal fun readGifReplacementSnapshotManifest(directory: File): GifSnapshotManifest =
    runCatching {
        val fields = HashMap<String, String>()
        File(directory, GIF_REPLACEMENT_SNAPSHOT_MANIFEST).useLines { lines ->
            for (line in lines) {
                val at = line.indexOf('=')
                if (at > 0) fields[line.substring(0, at)] = line.substring(at + 1)
            }
        }
        GifSnapshotManifest(
            packId = fields["pack_id"]?.takeIf { it.isNotEmpty() },
            packName = fields["pack_name"]?.takeIf { it.isNotEmpty() },
            createdAtMillis = fields["created_at"]?.toLongOrNull() ?: 0L,
        )
    }.getOrDefault(GifSnapshotManifest(null, null, 0L))

/**
 * The directory a restore was asked for, or `null` when [name] is not one.
 *
 * [name] comes from UI state, so it is treated as untrusted: only a bare directory name that exists
 * directly under [cacheDir], carries the snapshot prefix and holds a database copy is accepted. A
 * path separator or `..` would otherwise let a restore read and write outside the snapshot.
 */
internal fun gifReplacementSnapshotDirectory(cacheDir: File, name: String): File? {
    if (name.isEmpty()) return null
    if (name.contains('/') || name.contains('\\') || name.contains("..")) return null
    if (!name.startsWith(GIF_REPLACEMENT_SNAPSHOT_PREFIX)) return null
    val directory = File(cacheDir, name)
    if (!directory.isDirectory) return null
    if (!File(directory, "database.db").isFile) return null
    return directory
}

/**
 * The files a restore has to copy back, and where they go: `(snapshot file, destination)`.
 *
 * Pure `java.io` so the mapping is testable: the snapshot keeps `media/thumbs/<id>.webp` and
 * `media/full/<id>.webp`, and the destination is the same partitioned path
 * `Gif.getPartitionedPath` gives the importer, so a restored file lands exactly where the grid looks
 * for it.
 */
internal fun gifSnapshotRestoreCopies(directory: File, filesDir: File): List<Pair<File, File>> {
    val copies = mutableListOf<Pair<File, File>>()
    for ((kind, base) in listOf("thumbs" to Gif.THUMBS_DIR, "full" to Gif.FULL_DIR)) {
        val source = File(directory, "media/$kind")
        if (!source.isDirectory) continue
        for (file in source.walkTopDown()) {
            if (!file.isFile || file.extension != "webp") continue
            val id = file.nameWithoutExtension.toLongOrNull() ?: continue
            copies.add(file to File(filesDir, Gif.getPartitionedPath(base, id)))
        }
    }
    return copies
}
