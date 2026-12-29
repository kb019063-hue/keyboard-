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
