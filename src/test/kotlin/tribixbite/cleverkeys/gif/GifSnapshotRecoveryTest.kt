package tribixbite.cleverkeys.gif

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import java.io.File
import java.nio.file.Files

/**
 * A snapshot kept from an interrupted replacement can be listed and put back (2026-12-17, round 79).
 *
 * Round 78 named these directories and made them reclaimable, and in doing so spelled out the gap it
 * was not closing: [GifPackReplacementBackup.restore] is reachable only through the import that
 * created the snapshot, so a snapshot that outlived a killed process — or one kept because its own
 * restore failed — could be **found and deleted, never restored**. "Kept as the only remaining copy
 * of the old pack" was a promise with no code behind it.
 *
 * This round adds the read side (`listGifReplacementSnapshots`, what Settings shows) and the write
 * side (`GifPackManager.restoreSnapshot`, which rebuilds the backup from disk and runs the same
 * restore the failed-import path uses). Both treat the snapshot's directory name as untrusted UI
 * input and every field of the manifest as optional.
 */
class GifSnapshotRecoveryTest {

    private fun cacheDir(): File =
        Files.createTempDirectory("gif-recovery-test").toFile().also { it.deleteOnExit() }

    private fun snapshot(
        cache: File,
        name: String,
        packId: String? = null,
        packName: String? = null,
        createdAt: Long = 0L,
        withDatabase: Boolean = true,
        thumbIds: List<Long> = listOf(1L),
        fullIds: List<Long> = emptyList(),
    ): File {
        val dir = File(cache, name).also { it.mkdirs() }
        if (withDatabase) File(dir, "database.db").writeText("db")
        thumbIds.forEach { id ->
            File(dir, "media/thumbs").mkdirs()
            File(dir, "media/thumbs/$id.webp").writeText("thumb$id")
        }
        fullIds.forEach { id ->
            File(dir, "media/full").mkdirs()
            File(dir, "media/full/$id.webp").writeText("full$id")
        }
        if (packId != null) {
            writeGifReplacementSnapshotManifest(dir, packId, packName ?: "Pack $packId", createdAt)
        }
        return dir
    }

    // ── what Settings lists ──────────────────────────────────────────────────

    @Test
    fun onlySnapshotsThatCanBePutBackAreListedNewestFirst() {
        val cache = cacheDir()
        snapshot(cache, gifReplacementSnapshotName(1, 1), "older.pack", "Older", createdAt = 100)
        snapshot(cache, gifReplacementSnapshotName(2, 2), "newer.pack", "Newer", createdAt = 300)
        // No database copy: it cannot restore the rows, so it must not be offered (the sweep still
        // reclaims it).
        snapshot(cache, gifReplacementSnapshotName(3, 3), "rows.gone", createdAt = 400, withDatabase = false)
        // Not a snapshot at all.
        File(cache, "gif_pack_import_5").mkdirs()
        File(cache, "some_other_cache_entry").mkdirs()
        File(cache, gifReplacementSnapshotName(4, 4)).writeText("a file, not a directory")

        val listed = listGifReplacementSnapshots(cache)

        assertThat(listed.map { it.packId }).containsExactly("newer.pack", "older.pack").inOrder()
        assertThat(listed.map { it.label }).containsExactly("Newer", "Older").inOrder()
        assertThat(listGifReplacementSnapshots(File(cache, "absent"))).isEmpty()
    }

    @Test
    fun aSnapshotWrittenBeforeRound78IsStillOfferedAndLabelled() {
        val cache = cacheDir()
        val dir = snapshot(cache, gifReplacementSnapshotName(7, 8), thumbIds = listOf(5L))

        val only = listGifReplacementSnapshots(cache).single()

        assertThat(only.packId).isNull()
        assertThat(only.packName).isNull()
        assertThat(only.createdAtMillis).isEqualTo(0L)
        // Nothing to name it by but its own directory — still better than the dead end it was.
        assertThat(only.label).isEqualTo(dir.name)
        assertThat(only.directoryName).isEqualTo(dir.name)
    }

    @Test
    fun theListingCarriesTheSizeSoTheRowCanSayWhatItHolds() {
        val cache = cacheDir()
        val dir = snapshot(cache, gifReplacementSnapshotName(9, 9), "p.pack", "P", 5, thumbIds = listOf(1L, 2L))

        val expected = dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
        val only = listGifReplacementSnapshots(cache).single()

        assertThat(only.sizeBytes).isEqualTo(expected)
        assertThat(only.sizeBytes).isGreaterThan(0L)
    }

    @Test
    fun theLabelFallsBackFromNameToIdToDirectory() {
        assertThat(GifRecoverablePack("dir", "id", "Name", 0, 0).label).isEqualTo("Name")
        assertThat(GifRecoverablePack("dir", "id", null, 0, 0).label).isEqualTo("id")
        assertThat(GifRecoverablePack("dir", null, "   ", 0, 0).label).isEqualTo("dir")
    }

    // ── the name a restore is asked for is untrusted ─────────────────────────

    @Test
    fun onlyABareExistingSnapshotDirectoryIsAccepted() {
        val cache = cacheDir()
        val good = snapshot(cache, gifReplacementSnapshotName(10, 10), "good.pack")
        val noDatabase = snapshot(cache, gifReplacementSnapshotName(11, 11), withDatabase = false)
        File(cache, "other_dir").mkdirs()

        assertThat(gifReplacementSnapshotDirectory(cache, good.name)).isEqualTo(good)
        // Traversal, absolute paths and any directory that is not a snapshot are refused.
        assertThat(gifReplacementSnapshotDirectory(cache, "../gif_pack_replace_1_1")).isNull()
        assertThat(gifReplacementSnapshotDirectory(cache, "media/../${good.name}")).isNull()
        assertThat(gifReplacementSnapshotDirectory(cache, "/data/${good.name}")).isNull()
        assertThat(gifReplacementSnapshotDirectory(cache, noDatabase.name)).isNull()
        assertThat(gifReplacementSnapshotDirectory(cache, "other_dir")).isNull()
        assertThat(gifReplacementSnapshotDirectory(cache, "")).isNull()
        assertThat(gifReplacementSnapshotDirectory(cache, "${good.name}.missing")).isNull()
    }

    // ── where the restored files go ──────────────────────────────────────────

    @Test
    fun everySnapshotMediaFileIsMappedBackToThePathTheGridReads() {
        val cache = cacheDir()
        val filesDir = Files.createTempDirectory("gif-recovery-files").toFile().also { it.deleteOnExit() }
        val dir = snapshot(
            cache, gifReplacementSnapshotName(12, 12), "m.pack",
            thumbIds = listOf(1L, 123_456L), fullIds = listOf(2L),
        )
        // Junk the copier would skip must not be restored over anything.
        File(dir, "media/thumbs").mkdirs()
        File(dir, "media/thumbs/cover.webp").writeText("x")
        File(dir, "media/thumbs/notes.txt").writeText("x")

        val copies = gifSnapshotRestoreCopies(dir, filesDir)

        assertThat(copies.map { it.second.relativeTo(filesDir).path }).containsExactly(
            Gif.getPartitionedPath(Gif.THUMBS_DIR, 1),
            Gif.getPartitionedPath(Gif.THUMBS_DIR, 123_456),
            Gif.getPartitionedPath(Gif.FULL_DIR, 2),
        )
        // Each source is the snapshot's own copy of that id.
        for ((source, destination) in copies) {
            assertThat(source.isFile).isTrue()
            assertThat(source.nameWithoutExtension.toLongOrNull())
                .isEqualTo(destination.nameWithoutExtension.toLongOrNull())
        }
        // A snapshot with no media restores nothing rather than throwing.
        val empty = File(cache, gifReplacementSnapshotName(13, 13)).also { it.mkdirs() }
        assertThat(gifSnapshotRestoreCopies(empty, filesDir)).isEmpty()
    }

    // ── the wiring ───────────────────────────────────────────────────────────

    private val manager = code(readSource("gif/GifPackManager.kt"))
    private val backup = code(readSource("gif/GifPackReplacementBackup.kt"))
    private val handlers = code(readSource("ui/settings/io/SettingsGifHandlers.kt", root = "src/main/kotlin/tribixbite/cleverkeys"))
    private val section = code(readSource("ui/settings/sections/GifPanelSection.kt", root = "src/main/kotlin/tribixbite/cleverkeys"))

    @Test
    fun theRestoreIsTheFailedImportRestoreAndDeletesOnlyAfterItWorked() {
        val restore = manager.substringAfter("suspend fun restoreSnapshot(")
            .substringBefore("\n    /**")
        assertThat(restore).contains("gifReplacementSnapshotDirectory(context.cacheDir, directoryName)")
        assertThat(restore).contains("GifPackReplacementBackup.fromLeftover(context, database, directory)")
        assertThat(restore).contains("backup.restore()")
        // Deleted only after the restore returned, and only on the success path.
        assertThat(restore.indexOf("backup.restore()")).isLessThan(restore.indexOf("backup.delete()"))
        // The live grid has to learn about it, like every other pack mutation.
        assertThat(restore).contains("publishPackChange(")
        assertThat(restore.indexOf("backup.restore()")).isLessThan(restore.indexOf("publishPackChange("))
        // A failure keeps the snapshot: it must stay retryable.
        assertThat(restore).contains("GifSnapshotRestoreResult.Failed(e)")
    }

    @Test
    fun aRestoreDropsRowsTheSnapshotHasNoMediaFor() {
        // Round 84: the snapshot's database describes the whole pack, but the snapshot is a cache
        // directory — the OS may have evicted a media file at a time, and an older app version may
        // have snapshotted rows whose thumbnail was already missing. Restoring that database without
        // the renderability check is how a "recovery" reinstalls blank tiles.
        val restore = manager.substringAfter("suspend fun restoreSnapshot(directoryName: String)")
            .substringBefore("\n    fun openDownloadsPage(")
        // Round 86 restructured the call: the pack id is read once and used for both the scoped
        // restore and the prune.
        assertThat(restore).contains("val restoredPack = readGifReplacementSnapshotManifest(directory).packId")
        assertThat(restore).contains("restoredPack?.let { pruneUnrenderable(it, emptySet()) }")
        // Nothing was copied by a restore, so the disk is the only witness.
        assertThat(restore.indexOf("backup.restore()")).isLessThan(restore.indexOf("pruneUnrenderable("))
        assertThat(restore.indexOf("pruneUnrenderable(")).isLessThan(restore.indexOf("backup.delete()"))

        // The failed-import rollback restores through the same object, and gets the same check.
        assertThat(manager).contains("pruneUnrenderable(it, emptySet())")

        val helper = manager.substringAfter("private suspend fun pruneUnrenderable(")
            .substringBefore("\n    suspend fun removeAll()")
        assertThat(helper).contains("database.packGifIds(packId)")
        assertThat(helper).contains("GifPackRenderability.unrenderable(packIds, writtenIds)")
        assertThat(helper).contains("database.dropUnrenderableGifs(packId, unrenderable)")
        assertThat(helper).contains("assetManager.removeFullGifs(dropped.orphanedFullIds)")
        // A database that cannot answer must not fail the restore that called the prune.
        assertThat(helper).contains("Could not read the GIF ids of '\$packId'")
        assertThat(helper).contains("Could not drop the unrenderable GIF rows of '\$packId'")
        assertThat(helper).doesNotContain("throw ")
    }

    @Test
    fun aLeftoverWithoutItsDatabaseIsNotRestorable() {
        val fromLeftover = backup.substringAfter("fun fromLeftover(").substringBefore("private fun mediaIds(")
        assertThat(fromLeftover).contains("database.db")
        assertThat(fromLeftover).contains("gifSnapshotRestoreCopies(directory, context.filesDir)")
        assertThat(fromLeftover).contains("MediaEntry(destination, backup, preserveExisting = false)")
    }

    @Test
    fun settingsListsAndRestores() {
        assertThat(handlers).contains("manager.recoverableSnapshots()")
        assertThat(handlers).contains("recoverableGifSnapshots = loaded.second")
        assertThat(handlers).contains("GifPackManager.getInstance(_self).restoreSnapshot(directoryName)")
        // The list, the storage figure and the grid all have to reflect the restored pack.
        assertThat(handlers).contains("R.string.gif_recover_restored")

        assertThat(section).contains("if (recoverableGifSnapshots.isNotEmpty())")
        assertThat(section).contains("performGifSnapshotRestore(snapshot.directoryName)")
        // An import in flight is exactly when the row must not be actionable.
        assertThat(section).contains("enabled = !gifImportInProgress")
    }

    // ── helpers ──────────────────────────────────────────────────────────────

    private fun readSource(relative: String, root: String = "src/main/kotlin/tribixbite/cleverkeys"): String {
        val file = File(root, relative)
        check(file.isFile) {
            "${file.path} not found — drift test must run with the project root as CWD."
        }
        return file.readText()
    }

    /** Drops comment-only lines, so a documented call cannot satisfy a code assertion. */
    private fun code(text: String): String =
        text.lines()
            .filterNot { line ->
                val t = line.trim()
                t.startsWith("//") || t.startsWith("*") || t.startsWith("/*")
            }
            .joinToString("\n")
}
