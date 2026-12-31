package tribixbite.cleverkeys.gif

import tribixbite.cleverkeys.ClassifiedIoException
import tribixbite.cleverkeys.IoFailureReason
import tribixbite.cleverkeys.PackImportFailure
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.zip.ZipInputStream

/**
 * Manages GIF pack import, removal, and lifecycle.
 *
 * No internet permission required — packs are distributed as ZIP files via
 * GitHub Releases. Users download in their browser, then import via file picker
 * or Android share intent.
 *
 * Pack ZIP format:
 *   manifest.json     — {pack_id, name, version, gif_count, description}
 *   pack.db           — Mini SQLite with this pack's gifs/categories/FTS rows
 *   thumbs/{part}/    — Thumbnails partitioned by id÷1000, named `{id:06d}.webp`.
 *                       REQUIRED whenever the pack carries GIFs: the grid renders
 *                       thumbnails, so a pack without them installs to blank tiles
 *                       (#149). Enforced at import — see [ERROR_MISSING_THUMBNAILS].
 *
 * Follows the same pattern as LanguagePackManager for consistency.
 */
class GifPackManager private constructor(private val context: Context) {

    private val database: GifDatabase by lazy { GifDatabase.getInstance(context) }
    private val assetManager: GifAssetManager by lazy { GifAssetManager.getInstance(context) }

    /**
     * Serialises pack imports in this process (round 78).
     *
     * The settings screen single-flights its own picker path, but a share intent can start an import
     * while that one is running: two extractions, two replacement snapshots and two sets of DB
     * writes over the same pack. Serialising here also makes the stale-snapshot sweep at the start
     * of an import safe — no snapshot can be live when it runs.
     */
    private val importLock = Mutex()

    /**
     * Import a GIF pack from a ZIP file URI (from file picker or share intent).
     *
     * @param uri Content URI to the ZIP file
     * @param replaceExisting If true, removes existing pack with same ID before importing
     * @return Import result with details
     */
    suspend fun importPackFromUri(
        uri: Uri,
        replaceExisting: Boolean = false
    ): GifPackImportResult = withContext(Dispatchers.IO) {
        // Round 78: one import at a time, in this process. The settings screen has its own
        // single-flight guard, but a share intent can arrive while that import is running - two
        // interleaved extractions, snapshots and DB writes over the same pack, which is exactly the
        // situation the replacement snapshot exists to survive. Serialising here is also what makes
        // the stale-snapshot sweep inside safe: no snapshot can be live when it runs.
        importLock.withLock { importPackLocked(uri, replaceExisting) }
    }

    /** The import itself - [importPackFromUri] runs it under [importLock]. */
    private suspend fun importPackLocked(
        uri: Uri,
        replaceExisting: Boolean,
    ): GifPackImportResult = withContext(Dispatchers.IO) {
        Log.d(TAG, "Importing GIF pack from: $uri")

        // Round 78: a replacement snapshot only means anything during the import that created it.
        // One left by a killed process, or kept after a restore that could not complete, cannot be
        // restored by anything: no code path reads it, and before this round its name did not even
        // say which pack it was. It holds a whole pack's media in the cache, where
        // getTotalStorageUsed() never counts it and the OS may delete it at any moment. Reclaim it
        // here - [importLock] guarantees no snapshot is live at this point - and name whose it was.
        val discarded = deleteStaleGifReplacementSnapshots(context.cacheDir)
        if (discarded.isNotEmpty()) {
            Log.i(TAG, "Discarded ${discarded.size} stale GIF replacement snapshot(s): $discarded")
        }

        val tempDir = File(context.cacheDir, "gif_pack_import_${System.currentTimeMillis()}")
        tempDir.mkdirs()
        var replacementBackup: GifPackReplacementBackup? = null
        var replacementCommitted = false

        try {
            // Step 1: Extract ZIP to temp directory
            val inputStream = context.contentResolver.openInputStream(uri)
                ?: return@withContext GifPackImportResult.Error(
                    PackImportFailure.Io(IoFailureReason.FILE_NOT_FOUND, "Cannot open file")
                )

            extractZipBounded(inputStream, tempDir)

            // Step 2: Validate manifest.json
            val manifestFile = File(tempDir, MANIFEST_FILE)
            if (!manifestFile.exists()) {
                return@withContext GifPackImportResult.Error(PackImportFailure.MissingMember(MANIFEST_FILE))
            }

            val manifest = parseManifest(manifestFile.readText())
                ?: return@withContext GifPackImportResult.Error(PackImportFailure.InvalidMember(MANIFEST_FILE))

            // Step 3: Validate pack.db
            val packDbFile = File(tempDir, PACK_DB_FILE)
            if (!packDbFile.exists() || packDbFile.length() == 0L) {
                return@withContext GifPackImportResult.Error(
                    if (packDbFile.exists()) PackImportFailure.InvalidMember(PACK_DB_FILE)
                    else PackImportFailure.MissingMember(PACK_DB_FILE)
                )
            }

            // Step 3b: Validate thumbs/ (ARC-038 / #149).
            // The grid renders THUMBNAILS; a pack whose DB rows have no thumbnail file behind
            // them installs "successfully" and then shows a wall of blank tiles, with no way for
            // the user to tell that the pack — not the app — is the problem. Checked HERE, before
            // the duplicate check and before Step 5's replace-removal, so a rejected import never
            // writes a DB row and never destroys an already-installed pack.
            val thumbsDir = File(tempDir, THUMBS_DIR)
            if (manifest.gifCount > 0) {
                // ARC-038 rejected a pack with NONE; 2026-12-17 counted them. A pack that declares
                // 100 GIFs and ships 3 thumbnails passed the "any" check, copied three files with
                // no failures, and returned Success with 97 tiles that cannot render — the symptom
                // the zero-check exists for, reached by absence. Counted here, before the duplicate
                // check and the replace-removal, so a refused pack never writes a row and never
                // destroys an installed one.
                val importableThumbs = countImportableThumbnails(thumbsDir, manifest.gifCount)
                if (importableThumbs == 0) {
                    Log.w(TAG, "Pack '${manifest.packId}' declares ${manifest.gifCount} GIFs but carries no thumbnails")
                    return@withContext GifPackImportResult.Error(
                        PackImportFailure.GifNoThumbnails(ERROR_MISSING_THUMBNAILS)
                    )
                }
                val missing = GifPackCompleteness.missingThumbnails(manifest.gifCount, importableThumbs)
                if (missing > 0) {
                    Log.w(
                        TAG,
                        "Pack '${manifest.packId}' declares ${manifest.gifCount} GIFs but ships only " +
                            "$importableThumbs thumbnails ($missing would be blank)"
                    )
                    return@withContext GifPackImportResult.Error(
                        PackImportFailure.GifIncompletePack(
                            missingGifs = missing,
                            declaredGifs = manifest.gifCount
                        )
                    )
                }
            }

            // Step 4: Check for duplicate
            if (database.isPackInstalled(manifest.packId) && !replaceExisting) {
                return@withContext GifPackImportResult.AlreadyInstalled(
                    manifest.packId, manifest.name
                )
            }

            // Step 4b: Is there room? Everything below copies the unpacked files, and Step 5
            // deletes the installed pack before they are in. Running out of storage halfway left
            // the user with neither the old pack nor the new one.
            val extractedSize = calculateExtractedSize(tempDir)
            val freedByReplacing =
                database.getInstalledPacks().firstOrNull { it.packId == manifest.packId }?.sizeBytes ?: 0L
            if (!hasRoomFor(extractedSize, context.filesDir.usableSpace, freedByReplacing)) {
                return@withContext GifPackImportResult.Error(
                    PackImportFailure.Io(IoFailureReason.OUT_OF_SPACE, "Not enough storage for $extractedSize bytes")
                )
            }

            // Step 5: If replacing, preserve the complete old state until the new import commits.
            // Removing the old pack first without this snapshot turns a failed copy into data loss.
            val fullDir = File(tempDir, FULL_DIR)
            if (replaceExisting && database.isPackInstalled(manifest.packId)) {
                replacementBackup = GifPackReplacementBackup.create(
                    context, database, manifest.packId, manifest.name, thumbsDir, fullDir,
                )
                val result = database.removePack(manifest.packId)
                assetManager.removeThumbnails(result.orphanedThumbIds)
                assetManager.removeFullGifs(result.orphanedFullIds)
            }

            // Step 6: Detect if pack includes full animated GIFs
            val hasFullGifs = fullDir.exists() && fullDir.walkTopDown().any {
                it.isFile && it.extension == "webp"
            }
            // Round 76: the DB claim is per GIF id — the ids this pack ships an animation for, by
            // the same rule the copier in Step 9 uses. A pack-wide boolean made every row of a
            // mostly-thumbnail pack claim an animation it never shipped.
            val shippedFullIds = if (hasFullGifs) {
                GifPackAnimationClaims.shippingIds(
                    fullDir.walkTopDown().filter { it.isFile }.map { it.name }.asIterable()
                )
            } else {
                emptySet()
            }

            // Step 7: Import database entries
            val imported = database.importPack(
                packDbFile = packDbFile,
                packId = manifest.packId,
                packName = manifest.name,
                gifCount = manifest.gifCount,
                sizeBytes = extractedSize,
                fullGifIds = shippedFullIds
            )

            // Step 8: Copy thumbnails to app storage
            val thumbResult = if (thumbsDir.exists()) {
                assetManager.importThumbnails(thumbsDir)
            } else {
                ThumbnailImportResult(0, 0)
            }
            val thumbCount = thumbResult.imported

            // Step 8b (ARC-038 safety net): Step 3b can only act on what the manifest DECLARES,
            // and `gif_count` is optional (`optInt(…, 0)`) — a hand-built or truncated manifest
            // that omits it reads as an empty pack and slips through. Here the real numbers are
            // known, so catch the same defect from the other side and UNDO the DB write rather
            // than leave rows the grid cannot render.
            //
            // Step 9: Copy full animated GIFs if present — only the ids this pack has a row for,
            // which is exactly the set importPack could claim above (round 81). A pack whose full/
            // carries animations for GIFs it does not list would otherwise place media nothing
            // claims, and no removal can reclaim what no row mentions.
            val packMemberIds = database.packGifIds(manifest.packId).toSet()
            val fullResult = if (hasFullGifs) {
                assetManager.importFullGifs(fullDir, packMemberIds)
            } else {
                FullGifImportResult(0, 0, null)
            }
            val fullCount = fullResult.imported

            // Audit E-11: a PARTIAL copy (disk full mid-pack) is the same defect at k% — the
            // per-file failures used to be swallowed and only thumbCount == 0 rolled back, so
            // a 10%-complete import returned Success with ~90% blank tiles. That gate only ever
            // looked at thumbnails, though: the full animations are copied above and their
            // failures were discarded, so a pack whose animations were cut short installed
            // silently and every tap on those tiles reported "GIF media unavailable". Both
            // results are decided together now, by a pure policy with its own test.
            val rollback = GifPackImportRollback.reasonFor(
                importedRows = imported,
                thumbnailsImported = thumbCount,
                thumbnailsFailed = thumbResult.failed,
                fullGifsFailed = fullResult.failed,
            )
            if (rollback != null) {
                Log.w(
                    TAG,
                    "Pack '${manifest.packId}' imported $imported rows with $thumbCount thumbnails " +
                        "(${thumbResult.failed} failed) and $fullCount full GIFs " +
                        "(${fullResult.failed} failed) — rolling back ($rollback)"
                )
                val removal = database.removePack(manifest.packId)
                assetManager.removeThumbnails(removal.orphanedThumbIds)
                assetManager.removeFullGifs(removal.orphanedFullIds)
                return@withContext GifPackImportResult.Error(
                    when (rollback) {
                        GifPackImportRollback.Reason.NO_THUMBNAILS ->
                            PackImportFailure.GifNoThumbnails(ERROR_MISSING_THUMBNAILS)
                        GifPackImportRollback.Reason.PARTIAL_THUMBNAILS ->
                            PackImportFailure.GifPartialThumbnails(ERROR_PARTIAL_THUMBNAILS)
                        // Report the real cause (storage full, unreadable member) through the
                        // already-translated IO reasons rather than inventing English-only copy.
                        GifPackImportRollback.Reason.PARTIAL_FULL_GIFS ->
                            fullResult.firstFailure
                                ?.let { PackImportFailure.fromException(it) }
                                ?: PackImportFailure.GifPartialThumbnails(ERROR_PARTIAL_THUMBNAILS)
                    }
                )
            }

            // Round 82: the copies above are the only proof a tile can render. A pack may list GIFs
            // it shipped no thumbnail for — `gif_count` is optional, and two file names can stand for
            // one id — and such a row renders as a blank tile that still taps through to "media
            // unavailable". Drop exactly the rows whose thumbnail is not on disk, and let the
            // database answer with the media that just lost its owner (round 81's rule: a file
            // nothing claims must not be left behind).
            val pruned = pruneUnrenderable(manifest.packId, thumbResult.ids)

            Log.i(
                TAG,
                "Pack '${manifest.packId}' imported: $imported DB, $thumbCount thumbs, $fullCount full GIFs"
            )

            // A new pack must be visible to a grid that is already open (same signal as removal).
            publishPackChange("importPack(${manifest.packId})")
            replacementCommitted = true
            GifPackImportResult.Success(
                packId = manifest.packId,
                name = manifest.name,
                gifCount = imported - pruned.orphanedThumbIds.size
            )
        } catch (e: Exception) {
            Log.e(TAG, "Pack import failed", e)
            GifPackImportResult.Error(PackImportFailure.fromException(e))
        } finally {
            val backup = replacementBackup
            if (backup != null) {
                if (replacementCommitted) {
                    backup.delete()
                } else {
                    val restored = runCatching { backup.restore() }
                    if (restored.isSuccess) {
                        // Round 84: the snapshot put rows back, so the same renderability check runs
                        // here — a pack restored from a snapshot that lost media must not come back
                        // as blank tiles. The pack is named by the snapshot's own manifest: the
                        // import's manifest is out of scope in this `finally`.
                        readGifReplacementSnapshotPackId(File(backup.snapshotPath))?.let {
                            pruneUnrenderable(it, emptySet())
                        }
                        backup.delete()
                    } else {
                        // Keep it for inspection, but be honest about what that is worth: nothing
                        // restores a snapshot outside this call, and a cache directory belongs to
                        // the OS. Round 78 makes the next import (or "remove all GIF data") reclaim
                        // it, with the pack named here - read from the manifest it now carries.
                        val retainedPack =
                            readGifReplacementSnapshotPackId(File(backup.snapshotPath)) ?: "unknown"
                        Log.e(
                            TAG,
                            "GIF replacement rollback was incomplete for pack '$retainedPack'; " +
                                "snapshot kept at ${backup.snapshotPath} until the next import discards it",
                            restored.exceptionOrNull(),
                        )
                    }
                }
            }
            // Clean up temp directory
            tempDir.deleteRecursively()
        }
    }

    /**
     * Snapshots of interrupted or partly-restored pack replacements, newest first (round 79).
     *
     * Round 78 made these directories identifiable and reclaimable, and pointed out the gap that
     * left: nothing could put one back, so "kept as the only remaining copy" was a promise the app
     * could not keep. This is the read side of closing it — Settings lists what [restoreSnapshot]
     * can restore. Empty when there is nothing to recover, which is the normal case.
     */
    suspend fun recoverableSnapshots(): List<GifRecoverablePack> = withContext(Dispatchers.IO) {
        listGifReplacementSnapshots(context.cacheDir)
    }

    /**
     * Put a snapshot's pack back and delete the snapshot (round 79).
     *
     * [directoryName] is [GifRecoverablePack.directoryName] — untrusted input from UI state, so it
     * goes through [gifReplacementSnapshotDirectory], which refuses anything that is not a bare,
     * existing, prefixed directory holding a database copy. The restore itself is the same one the
     * failed-import path uses ([GifPackReplacementBackup.fromLeftover] rebuilds the entries from the
     * snapshot), so media land where the grid reads them before the rows return.
     *
     * On success the live grid is told the pack set changed — the restored pack must appear without
     * reopening the pane — and the snapshot is deleted only after the restore completed.
     */
    suspend fun restoreSnapshot(directoryName: String): GifSnapshotRestoreResult =
        withContext(Dispatchers.IO) {
            // Round 83: under [importLock], like the import that made the snapshot. A restore writes
            // rows *and* media back; running it beside an import (over the same pack) or beside a
            // "remove all" (which deletes every snapshot in the cache) is the half-state the
            // snapshot exists to prevent. The lock is the one the import holds while its snapshot is
            // the only copy of a pack it is replacing.
            importLock.withLock {
                val directory = gifReplacementSnapshotDirectory(context.cacheDir, directoryName)
                    ?: return@withLock GifSnapshotRestoreResult.Missing
                val label = readGifReplacementSnapshotManifest(directory).packName
                    ?: readGifReplacementSnapshotManifest(directory).packId
                    ?: directoryName
                try {
                    val backup = GifPackReplacementBackup.fromLeftover(context, database, directory)
                    // Round 85: the restore replaces the whole GIF database with the snapshot's copy,
                    // so a pack imported since the snapshot was taken loses its rows while its media
                    // stay behind. Record what the library held first; what the restore drops is
                    // reclaimed right after it.
                    val membershipsBefore = try {
                        database.getInstalledPacks().associate { it.packId to database.packGifIds(it.packId) }
                    } catch (e: Exception) {
                        Log.w(TAG, "Could not record the GIF packs before restoring: ${e.message}")
                        emptyMap()
                    }
                    // Round 86: restore only the pack this snapshot names, so packs imported since
                    // it was taken keep their rows and their media. A snapshot without a manifest
                    // pack id cannot be scoped — that one still restores as a whole-database
                    // rollback, which is what round 85's reclaim is for.
                    val restoredPack = readGifReplacementSnapshotManifest(directory).packId
                    if (restoredPack != null) {
                        backup.restorePack(restoredPack)
                    } else {
                        backup.restore()
                    }
                    // Round 84: the snapshot's database says what the pack holds; only the disk says
                    // what the snapshot still carries. Drop the restored rows whose thumbnail is not
                    // there, so a recovery cannot reinstall blank tiles.
                    restoredPack?.let { pruneUnrenderable(it, emptySet()) }
                    reclaimMediaOfVanishedPacks(membershipsBefore)
                    backup.delete()
                    publishPackChange("restoreSnapshot($directoryName)")
                    Log.i(TAG, "Restored interrupted GIF pack from snapshot '$directoryName'")
                    GifSnapshotRestoreResult.Restored(label)
                } catch (e: Exception) {
                    // The snapshot is kept: a restore that failed halfway must stay retryable, and
                    // the next import's sweep is what reclaims it if the user gives up instead.
                    Log.e(TAG, "Could not restore GIF snapshot '$directoryName'", e)
                    GifSnapshotRestoreResult.Failed(e)
                }
            }
        }

    /**
     * Reclaim the media of packs a snapshot restore dropped (round 85).
     *
     * `restoreDatabaseSnapshot` is a whole-database rollback: a pack imported after the snapshot was
     * taken has no rows in the restored copy, so it disappears from the library while its thumbnails
     * and animations stay in the shared directory. Nothing acts on files without rows — `removePack`
     * walks rows, the vacuum is database-only, the snapshot sweep is cache-only — so without this they
     * are unreachable space, and the pack that owned them is not even listed for the user to remove.
     *
     * Only ids the restored database has **no** `gifs` row for are deleted: another pack may list the
     * same id, and a pack the snapshot knows about keeps its rows and its media. Never throws — a
     * failure here leaves the leftover files, which is the state before this round, and it must not
     * fail the restore that just succeeded.
     */
    private suspend fun reclaimMediaOfVanishedPacks(membershipsBefore: Map<String, List<Long>>) {
        if (membershipsBefore.isEmpty()) return
        val installedAfter = try {
            database.getInstalledPacks().map { it.packId }.toSet()
        } catch (e: Exception) {
            Log.w(TAG, "Could not read the GIF packs after restoring: ${e.message}")
            return
        }
        val vanished = GifSnapshotOrphans.vanishedPacks(membershipsBefore.keys, installedAfter)
        if (vanished.isEmpty()) return
        val candidateIds = vanished.flatMap { membershipsBefore[it].orEmpty() }
        if (candidateIds.isEmpty()) return
        val surviving = try {
            database.existingGifIds(candidateIds)
        } catch (e: Exception) {
            Log.w(TAG, "Could not check which GIF rows survived the restore: ${e.message}")
            return
        }
        val orphaned = GifSnapshotOrphans.orphanedMediaIds(candidateIds, surviving)
        if (orphaned.isEmpty()) return
        assetManager.removeThumbnails(orphaned)
        Log.w(
            TAG,
            "Restored snapshot dropped ${vanished.size} pack(s) installed since it was taken; " +
                "reclaimed ${orphaned.size} GIF file(s) that no row refers to any more"
        )
    }

    /**
     * Drop this pack's rows whose thumbnail cannot render, and reclaim the media that loses its owner
     * (round 82), for **every** path that puts rows in front of the grid.
     *
     * A pack's rows promise tiles; a tile needs its thumbnail on disk. The importer prunes what its
     * copy did not write ([writtenIds]); a snapshot restore copied nothing, so the disk is the only
     * witness there — and a snapshot is a *cache directory*, which the OS may evict a file at a time,
     * while the `database.db` beside it still describes the whole pack (round 84). Restoring one
     * without this check is how a "recovery" reinstalls blank tiles that tap through to "GIF media
     * unavailable" and, worse, rows that `removePack` would later protect media for.
     *
     * Never throws: a database that cannot answer leaves the rows as they are, because a failed prune
     * must not fail the import or the restore that called it.
     */
    private suspend fun pruneUnrenderable(packId: String, writtenIds: Set<Long>): RemovePackResult {
        val packIds = try {
            database.packGifIds(packId)
        } catch (e: Exception) {
            Log.w(TAG, "Could not read the GIF ids of '$packId' to check their media: ${e.message}")
            return RemovePackResult(emptyList(), emptyList())
        }
        if (packIds.isEmpty()) return RemovePackResult(emptyList(), emptyList())
        // The decision is a set difference first, and only the difference is stat'ed, because a
        // shared id can already have its thumbnail from another installed pack (that tile renders).
        val unrenderable = GifPackRenderability.unrenderable(packIds, writtenIds) {
            assetManager.hasThumbnailFile(it)
        }
        if (unrenderable.isEmpty()) return RemovePackResult(emptyList(), emptyList())
        return try {
            database.dropUnrenderableGifs(packId, unrenderable).also { dropped ->
                Log.w(
                    TAG,
                    "Pack '$packId': ${unrenderable.size} GIF(s) have no thumbnail on disk; dropped " +
                        "their rows (${dropped.orphanedThumbIds.size} gif row(s), " +
                        "${dropped.orphanedFullIds.size} animation file(s) had no owner left)"
                )
                assetManager.removeFullGifs(dropped.orphanedFullIds)
            }
        } catch (e: Exception) {
            Log.e(TAG, "Could not drop the unrenderable GIF rows of '$packId'", e)
            RemovePackResult(emptyList(), emptyList())
        }
    }

    /**
     * Open the browser to the GitHub Releases page for downloading packs.
     * No INTERNET permission needed — delegates to the system browser.
     */
    fun openDownloadsPage(context: Context) {
        try {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(GITHUB_RELEASES_URL))
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
        } catch (e: Exception) {
            Log.e(TAG, "Cannot open browser: ${e.message}")
        }
    }

    /**
     * Clear the stored animation claims that the files on disk prove false (round 80).
     *
     * Only clears — see [GifFullClaimEvidence] for why that is the safe direction and why the file's
     * modification time is the evidence. Pack rows whose `installed_at` is missing or a file whose
     * mtime cannot be read are left alone: no evidence is not evidence of a lie.
     *
     * Runs before every pack removal, which is the only place these claims have an effect.
     */
    private fun healFalseFullClaims(): Int {
        val claims = try {
            database.fullClaims()
        } catch (e: Exception) {
            Log.w(TAG, "Could not read GIF animation claims: ${e.message}")
            return 0
        }
        if (claims.isEmpty()) return 0
        val installedAt = try {
            database.getInstalledPacks().associate { it.packId to it.installedAt }
        } catch (e: Exception) {
            Log.w(TAG, "Could not read installed GIF packs: ${e.message}")
            return 0
        }

        val falsePerPack = HashMap<String, MutableList<Long>>()
        for (claim in claims) {
            val installed = installedAt[claim.packId] ?: continue
            val state = assetManager.fullFileState(claim.gifId)
            if (!GifFullClaimEvidence.isProvablyFalse(state.exists, state.modifiedAt, installed)) continue
            falsePerPack.getOrPut(claim.packId) { mutableListOf() }.add(claim.gifId)
        }
        if (falsePerPack.isEmpty()) return 0

        var cleared = 0
        for ((packId, gifIds) in falsePerPack) {
            cleared += try {
                database.clearFullClaims(packId, gifIds)
            } catch (e: Exception) {
                Log.w(TAG, "Could not clear ${gifIds.size} false GIF animation claims for '$packId'", e)
                0
            }
        }
        if (cleared > 0) {
            // A warning, not an info line: the state was inconsistent, and the log says so without
            // growing the unguarded-call ratchet for a per-import cold path.
            Log.w(TAG, "Cleared $cleared stale GIF animation claim(s) that no installed pack can back")
        }
        return cleared
    }

    /**
     * Tell any live GIF grid that the installed packs changed.
     *
     * Removal deletes rows *and* files; without this the grid kept rendering the removed pack's
     * tiles (their files already gone, so a tap fell back to a URL commit or "media unavailable")
     * until the pane was reopened. Safe from IO: [GifPackChangeSignal] listeners marshal to their
     * own thread. A failing listener is counted, never thrown into the import/removal result.
     */
    private fun publishPackChange(operation: String) {
        val failures = GifPackChangeSignal.publish()
        if (failures > 0) {
            Log.w(TAG, "$operation: $failures GIF-pack listener(s) failed to refresh — ${GifPackChangeSignal.lastFailure?.message}")
        }
    }

    /**
     * Remove a specific pack — deletes DB entries and orphaned files.
     * Multi-pack safe: only deletes files for gifs not claimed by other packs.
     *
     * Round 80: the claims are healed first, because the removal query below is the only reader of
     * `has_full_gif` that matters. A pack imported before round 76 over-claims every GIF it lists, so
     * its claim is what kept an animation file alive after the pack that really shipped it was
     * removed — for good, because nothing else consults those rows. Healing turns "pinned forever"
     * into "reclaimable by this very removal"; it never deletes anything itself.
     */
    suspend fun removePack(packId: String) = withContext(Dispatchers.IO) {
        val healedClaims = healFalseFullClaims()
        val result = database.removePack(packId)
        assetManager.removeThumbnails(result.orphanedThumbIds)
        if (result.orphanedFullIds.isNotEmpty()) {
            assetManager.removeFullGifs(result.orphanedFullIds)
        }
        Log.i(TAG, "Removed pack '$packId': ${result.orphanedThumbIds.size} thumbs, " +
            "${result.orphanedFullIds.size} full GIFs cleaned, $healedClaims stale claim(s) dropped")

        // Tell the rest of the app first: the grid on screen and the settings list must stop
        // offering a pack that no longer exists, and they must not wait for a file rewrite.
        publishPackChange("removePack($packId)")

        // Reclaim the freed pages only when that is worth rewriting the whole file, and only now.
        // (This used to be a VACUUM inside GifDatabase.removePack — before the publish above — so the
        // grid refreshed and the settings toast appeared only after a full rewrite of a database that
        // can hold 130k GIF rows plus their FTS index, on the connection every GIF query shares.)
        val remaining = runCatching { database.getTotalGifCount() }.getOrDefault(0)
        if (GifVacuumPolicy.shouldReclaim(result.orphanedThumbIds.size, remaining)) {
            database.reclaimSpace()
        }
    }

    /**
     * Remove ALL GIF data — database, thumbnails, everything.
     * Resets gif_enabled to false in Config.
     */
    /**
     * Remove ALL GIF data — the database, the media, and the panel's own state.
     *
     * Round 83: three things used to make a partial failure here unrecoverable.
     *
     * 1. **The files went first.** A database that survived the second step left every row pointing
     *    at media that no longer existed — blank tiles that still tapped through to "GIF media
     *    unavailable" — and `isPackInstalled()` still said yes, so re-importing the same pack was
     *    refused as already installed. The database now goes first and its deletion is *verified*
     *    ([GifDatabase.removeAllData] answers from the file system): rows gone, media leftover, is a
     *    state nothing references and a later import or removal reclaims; media gone, rows leftover,
     *    is the trap. If the database cannot be deleted, nothing is deleted and this throws, so the
     *    caller reports a failure and the pack list stays exactly as it was.
     * 2. **`clearAll()` deletes every replacement snapshot in the cache**, and the comment on that
     *    sweep says nothing can be live during it. That is only true if a removal cannot run while an
     *    import is in flight — so the whole sequence now takes [importLock], the same mutex an import
     *    holds while its snapshot is the only copy of a pack it is replacing.
     * 3. **The tail was unreachable on failure.** Once the rows are gone the rest of the app has to
     *    agree — panel disabled, singletons released, grid told — or the UI keeps offering data that
     *    no longer exists. That tail now runs in a `finally` around the media step.
     */
    suspend fun removeAll() = withContext(Dispatchers.IO) {
        importLock.withLock {
            val rowsGone = try {
                database.removeAllData()
            } catch (e: Exception) {
                Log.e(TAG, "Could not delete the GIF database", e)
                false
            }
            if (!rowsGone) {
                // Nothing has been deleted: the old, consistent state is still here, which is exactly
                // what a retry needs. Saying "removed" here is what left rows without their media.
                throw IOException("The GIF database could not be deleted; no GIF data was removed")
            }
            try {
                val leftovers = assetManager.clearAll()
                if (leftovers > 0) {
                    Log.w(TAG, "$leftovers GIF file(s) survived the clear; no row refers to them")
                }
            } finally {
                // The rows are gone: whatever the media step achieved, everything else must stop
                // referring to a store that no longer exists.
                GifDatabase.release()
                GifAssetManager.release()
                try {
                    tribixbite.cleverkeys.Config.globalConfig().set_gif_enabled(false)
                } catch (e: Exception) {
                    Log.w(TAG, "Could not reset gif_enabled: ${e.message}")
                }
                publishPackChange("removeAll")
            }
            Log.i(TAG, "All GIF data removed")
        }
    }

    /**
     * Get list of installed packs.
     */
    fun getInstalledPacks(): List<InstalledPackInfo> {
        return try {
            database.getInstalledPacks()
        } catch (e: Exception) {
            Log.w(TAG, "Cannot read installed packs: ${e.message}")
            emptyList()
        }
    }

    /**
     * Get total storage used by GIF data (database + files).
     */
    fun getTotalStorageUsed(): Long {
        val dbSize = context.getDatabasePath(GifDatabase.DATABASE_NAME).let {
            if (it.exists()) it.length() else 0L
        }
        val fileSize = assetManager.getTotalStorageUsed()
        return dbSize + fileSize
    }

    // ==================== INTERNAL ====================

    /**
     * A pack archive larger than the importer will extract. An [java.io.IOException] — so nothing
     * that handled the old unbounded read changes behaviour — that carries
     * [IoFailureReason.TOO_LARGE], which `IoFailureClassifier` prefers over the generic
     * "read/write failed" it derives from a plain IOException.
     */
    internal class PackExtractionLimitException(reason: String) :
        ClassifiedIoException(IoFailureReason.TOO_LARGE, "Refusing to extract pack: $reason")

    /**
     * Parse manifest.json into GifPackManifest.
     */
    private fun parseManifest(json: String): GifPackManifest? {
        return try {
            val obj = JSONObject(json)
            GifPackManifest(
                packId = obj.getString("pack_id"),
                name = obj.getString("name"),
                version = obj.optInt("version", 1),
                gifCount = obj.optInt("gif_count", 0),
                description = obj.optString("description", "")
            )
        } catch (e: Exception) {
            Log.e(TAG, "Failed to parse manifest", e)
            null
        }
    }

    /**
     * Calculate total size of extracted files in a directory.
     */
    private fun calculateExtractedSize(dir: File): Long {
        return dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
    }

    companion object {
        private const val TAG = "GifPackManager"
        private const val MANIFEST_FILE = "manifest.json"
        private const val PACK_DB_FILE = "pack.db"
        private const val THUMBS_DIR = "thumbs"
        private const val FULL_DIR = "full"

        /** Can a pack of [neededBytes] be copied in, counting what removing the old one gives back? */
        internal fun hasRoomFor(neededBytes: Long, freeBytes: Long, freedBytes: Long): Boolean =
            freeBytes + freedBytes >= neededBytes

        /**
         * ARC-038: does [thumbsDir] hold at least one thumbnail
         * [GifAssetManager.importThumbnails] would actually copy?
         *
         * The predicate mirrors that importer EXACTLY — a `.webp` file whose base name parses
         * as a numeric id (`thumbs/{partition}/{id:06d}.webp`, per
         * `tools/gif_pipeline/make_pack.py`). An approximation would be worse than nothing
         * here: "the directory exists" and "the directory is non-empty" both pass for a pack
         * whose thumbnails are named in some other scheme, which imports zero and lands the
         * user right back at the blank tiles this is meant to prevent.
         *
         * `walkTopDown().any {}` short-circuits on the first hit, so this does not enumerate a
         * multi-thousand-file pack. In the companion (and `internal`) so the rule is testable
         * against real directory layouts without constructing a manager.
         */
        @androidx.annotation.VisibleForTesting
        internal fun hasImportableThumbnails(thumbsDir: File): Boolean =
            countImportableThumbnails(thumbsDir, limit = 1) > 0

        /**
         * How many thumbnails `GifAssetManager.importThumbnails` would actually copy, up to [limit].
         *
         * Same criterion as the importer — a `.webp` whose base name parses as a numeric id, in
         * either the flat or the partitioned layout — and it stops at [limit] because the only
         * question that needs the count is "does this pack cover the GIFs it declares", which is
         * answered as soon as the count reaches the declared number. Walking the whole directory of
         * a 130k-GIF pack to learn that would cost a second pass over 130k entries.
         */
        internal fun countImportableThumbnails(thumbsDir: File, limit: Int = Int.MAX_VALUE): Int {
            if (!thumbsDir.isDirectory || limit <= 0) return 0
            var count = 0
            for (file in thumbsDir.walkTopDown()) {
                if (file.isFile && file.extension == "webp" &&
                    file.nameWithoutExtension.toLongOrNull() != null
                ) {
                    count++
                    if (count >= limit) return count
                }
            }
            return count
        }

        /**
         * ARC-038 / #149: rejection message for a pack that declares GIFs but ships no
         * importable thumbnails. Named so the wording is pinned by test rather than
         * duplicated at the two rejection sites.
         */
        const val ERROR_MISSING_THUMBNAILS =
            "Legacy pack format — this pack has no thumbnails, so its GIFs cannot be shown. " +
                "Download a current pack."

        /**
         * Audit E-11: rejection message when thumbnail copies FAILED partway (disk full).
         * The import is rolled back so the grid never shows a partially-blank pack.
         */
        const val ERROR_PARTIAL_THUMBNAILS =
            "Import failed partway through copying thumbnails (storage full?). " +
                "The pack was not installed — free up space and try again."

        /**
         * Extract a pack ZIP into [destDir]: path traversal refused per entry, and two bounds on
         * what the archive may expand to (see [MAX_ENTRIES] and [MAX_EXTRACTED_BYTES]).
         *
         * In the companion so the bounds can be exercised with a real ZIP stream
         * (`GifPackThumbnailValidationTest`) without constructing a manager.
         *
         * Two bounds, both borrowed from `langpack.LanguagePackManager`'s importer, which has had
         * them since the v1.1.96 OOM fix:
         *
         *  - **Entry count**, because a bomb of empty entries costs almost nothing to build.
         *  - **Bytes written**, because a ZIP's declared sizes are attacker-controlled and
         *    `ZipInputStream.copyTo` is unbounded: a 1 MB download can expand until the cache
         *    partition is full, and the importer runs from a file picker on a user-chosen file.
         *
         * Each entry is streamed in fixed-size chunks, so peak memory never scales with what the
         * archive claims to hold. The bytes that failed the cap stay in the temp directory, which
         * the caller deletes on every failure path.
         */
        @androidx.annotation.VisibleForTesting
        internal fun extractZipBounded(
            inputStream: java.io.InputStream,
            destDir: File,
            // Injectable so a test can pin both bounds on a few kilobytes instead of a gigabyte.
            maxBytes: Long = MAX_EXTRACTED_BYTES,
            maxEntries: Int = MAX_ENTRIES,
        ) {
            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
            var entries = 0
            var written = 0L
            ZipInputStream(inputStream).use { zis ->
                var entry = zis.nextEntry
                while (entry != null) {
                    if (++entries > maxEntries) {
                        throw PackExtractionLimitException("more than $maxEntries entries")
                    }
                    val destFile = File(destDir, entry.name)

                    // Path traversal protection. `base + File.separator` so a sibling whose name
                    // merely STARTS with the destination's name is not treated as inside it.
                    val base = destDir.canonicalPath
                    val target = destFile.canonicalPath
                    if (target != base && !target.startsWith(base + File.separator)) {
                        Log.w(TAG, "Skipping path traversal attempt: ${entry.name}")
                        entry = zis.nextEntry
                        continue
                    }

                    if (entry.isDirectory) {
                        destFile.mkdirs()
                    } else {
                        destFile.parentFile?.mkdirs()
                        FileOutputStream(destFile).use { fos ->
                            while (true) {
                                val read = zis.read(buffer)
                                if (read <= 0) break
                                written += read
                                if (written > maxBytes) {
                                    throw PackExtractionLimitException(
                                        "more than $maxBytes bytes extracted"
                                    )
                                }
                                fos.write(buffer, 0, read)
                            }
                        }
                    }

                    zis.closeEntry()
                    entry = zis.nextEntry
                }
            }
        }

        /**
         * More entries than this and the archive is refused. A shipped pack is one manifest, one
         * database and one small thumbnail per GIF; 250k leaves room for the largest pack the
         * pipeline builds (a 130k-GIF pack, see [hasImportableThumbnails]) and no more.
         */
        private const val MAX_ENTRIES = 250_000

        /**
         * More extracted bytes than this and the archive is refused. Thumbnails are ~2-4 KB
         * WebPs, so a 130k-GIF pack is a few hundred MB; 1 GiB refuses a bomb long before the
         * cache partition, which is shared with the rest of the app, is in trouble.
         */
        private const val MAX_EXTRACTED_BYTES = 1024L * 1024 * 1024

        const val GITHUB_RELEASES_URL =
            "https://github.com/tribixbite/CleverKeys/releases/tag/CleverKeys-GIF"

        // Process-lifetime singleton holding only the applicationContext (see getInstance),
        // so it never leaks an Activity/Service. release() clears it when GIF is disabled.
        @SuppressLint("StaticFieldLeak")
        @Volatile
        private var instance: GifPackManager? = null

        fun getInstance(context: Context): GifPackManager {
            return instance ?: synchronized(this) {
                instance ?: GifPackManager(context.applicationContext).also { instance = it }
            }
        }

        fun release() {
            synchronized(this) {
                instance = null
            }
        }

        /** Format bytes as human-readable string. */
        fun formatBytes(bytes: Long): String = when {
            bytes >= 1_000_000_000 -> "%.1f GB".format(bytes / 1_000_000_000.0)
            bytes >= 1_000_000 -> "%.1f MB".format(bytes / 1_000_000.0)
            bytes >= 1_000 -> "%.0f KB".format(bytes / 1_000.0)
            else -> "$bytes B"
        }
    }
}

/** GIF pack manifest data (from manifest.json inside ZIP). */
data class GifPackManifest(
    val packId: String,
    val name: String,
    val version: Int = 1,
    val gifCount: Int = 0,
    val description: String = ""
)

/** Result of a pack import operation. */
sealed class GifPackImportResult {
    data class Success(val packId: String, val name: String, val gifCount: Int) : GifPackImportResult()
    data class AlreadyInstalled(val packId: String, val name: String) : GifPackImportResult()
    /** A refused import; [failure] renders the localized reason, [message] is the English log text. */
    data class Error(val failure: PackImportFailure) : GifPackImportResult() {
        val message: String get() = failure.logMessage
    }
}
