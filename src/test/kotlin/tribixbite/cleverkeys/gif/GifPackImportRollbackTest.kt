package tribixbite.cleverkeys.gif

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import java.io.File

/**
 * Guards [GifPackImportRollback] and the full-animation half of the E-11 rollback.
 *
 * Audit E-11 made a partially-copied *thumbnail* set roll the import back, and the comment on that
 * gate claims "any failed copy now rolls the import back too". It did not: `importFullGifs`
 * returned a bare success count (per-file failures were only logged), and the full animations are
 * copied in the step *after* the gate, so a pack whose animations were cut short by a full disk
 * installed successfully — the grid showed every tile, and each tap on one of them fell through
 * `GifInsertPolicy` with no local media to a URL paste or "GIF media unavailable".
 *
 * The decision matrix is pure and tested here; the wiring (a full import that reports failures, and
 * a manager that consults the policy with them) is pinned as a source drift check.
 *
 * Runs with the project root as CWD (same convention as `TestRunnerListDriftTest`).
 */
class GifPackImportRollbackTest {


    // ── the decision ─────────────────────────────────────────────────────────

    @Test
    fun anImportThatWroteNoRowsHasNothingToUndo() {
        assertThat(
            GifPackImportRollback.reasonFor(
                importedRows = 0, thumbnailsImported = 0, thumbnailsFailed = 0, fullGifsFailed = 3
            )
        ).isNull()
    }

    @Test
    fun aPackWithNoThumbnailsIsRefused() {
        assertThat(
            GifPackImportRollback.reasonFor(
                importedRows = 120, thumbnailsImported = 0, thumbnailsFailed = 0, fullGifsFailed = 0
            )
        ).isEqualTo(GifPackImportRollback.Reason.NO_THUMBNAILS)
    }

    @Test
    fun aPartialThumbnailCopyIsRefused() {
        assertThat(
            GifPackImportRollback.reasonFor(
                importedRows = 120, thumbnailsImported = 118, thumbnailsFailed = 2, fullGifsFailed = 0
            )
        ).isEqualTo(GifPackImportRollback.Reason.PARTIAL_THUMBNAILS)
    }

    @Test
    fun aPartialFullAnimationCopyIsRefused() {
        // The defect: this used to install, leaving taps with nothing to insert.
        assertThat(
            GifPackImportRollback.reasonFor(
                importedRows = 120, thumbnailsImported = 120, thumbnailsFailed = 0, fullGifsFailed = 7
            )
        ).isEqualTo(GifPackImportRollback.Reason.PARTIAL_FULL_GIFS)
    }

    @Test
    fun thumbnailsDecideBeforeFullAnimations() {
        // A pack with no thumbnails is the older, more fundamental defect: it is unusable even if
        // every animation copied, and its refusal message must say so.
        assertThat(
            GifPackImportRollback.reasonFor(
                importedRows = 120, thumbnailsImported = 0, thumbnailsFailed = 0, fullGifsFailed = 7
            )
        ).isEqualTo(GifPackImportRollback.Reason.NO_THUMBNAILS)
        assertThat(
            GifPackImportRollback.reasonFor(
                importedRows = 120, thumbnailsImported = 119, thumbnailsFailed = 1, fullGifsFailed = 7
            )
        ).isEqualTo(GifPackImportRollback.Reason.PARTIAL_THUMBNAILS)
    }

    @Test
    fun aCompleteImportIsKept() {
        assertThat(
            GifPackImportRollback.reasonFor(
                importedRows = 120, thumbnailsImported = 120, thumbnailsFailed = 0, fullGifsFailed = 0
            )
        ).isNull()
        // …including the layout every thumbnail-only pack produces (no animations to copy).
        assertThat(
            GifPackImportRollback.reasonFor(
                importedRows = 42, thumbnailsImported = 42, thumbnailsFailed = 0, fullGifsFailed = 0
            )
        ).isNull()
    }

    // ── the wiring ───────────────────────────────────────────────────────────

    private fun source(relativePath: String): String {
        val file = File(relativePath)
        check(file.exists()) {
            "$relativePath not found at ${file.absolutePath} — drift test must run with project root as CWD."
        }
        return file.readText()
    }

    private fun code(text: String): String =
        text.lines().joinToString("\n") { line ->
            val idx = line.indexOf("//")
            if (idx >= 0 && !line.substring(0, idx).contains("\"://")) line.substring(0, idx) else line
        }

    @Test
    fun theFullImportReportsItsFailures() {
        val assetManager = code(source("src/main/kotlin/tribixbite/cleverkeys/gif/GifAssetManager.kt"))

        assertThat(assetManager).contains("suspend fun importFullGifs(")
        assertThat(assetManager).contains("): FullGifImportResult")
        // A bare Int let a partial copy masquerade as success.
        assertThat(assetManager).doesNotContain("suspend fun importFullGifs(sourceFullDir: File): Int")

        val declared = assetManager.lines().indexOfFirst { it.contains("data class FullGifImportResult(") }
        assertThat(declared).isAtLeast(0)
        val decl = assetManager.lines().drop(declared).take(5).joinToString("\n")
        assertThat(decl).contains("val failed: Int")
        assertThat(decl).contains("val firstFailure: Exception?")
    }

    @Test
    fun theManagerDecidesWithBothResults() {
        val lines = code(source("src/main/kotlin/tribixbite/cleverkeys/gif/GifPackManager.kt")).lines()

        val call = lines.indexOfFirst { it.contains("GifPackImportRollback.reasonFor(") }
        assertThat(call).isAtLeast(0)
        val args = lines.drop(call).take(6).joinToString("\n")
        assertThat(args).contains("thumbnailsFailed = thumbResult.failed")
        assertThat(args).contains("fullGifsFailed = fullResult.failed")

        // The old gate inspected thumbnails only — the claim in its own comment was false.
        assertThat(lines.none { it.contains("thumbCount == 0 || thumbResult.failed > 0") }).isTrue()
    }

    @Test
    fun databaseSnapshotDoesNotCloseTheSharedHelper() {
        val database = source("src/main/kotlin/tribixbite/cleverkeys/gif/GifDatabase.kt")
        val snapshot = database.substringAfter("fun snapshotDatabase(")
            .substringBefore("fun restoreDatabaseSnapshot(")
        val restore = database.substringAfter("fun restoreDatabaseSnapshot(")
            .substringBefore("fun packGifIds(")

        assertThat(snapshot).contains("ATTACH DATABASE")
        assertThat(snapshot).doesNotContain("dbHelper.close()")
        assertThat(restore).contains("INSERT INTO main.")
        assertThat(restore).contains("VALUES('rebuild')")
        assertThat(restore).doesNotContain("dbHelper.close()")
    }

    @Test
    fun replacementSnapshotIncludesSharedAndIncomingMediaIds() {
        val backup = source("src/main/kotlin/tribixbite/cleverkeys/gif/GifPackReplacementBackup.kt")

        assertThat(backup).contains("database.packGifIds(packId)")
        assertThat(backup).contains("mediaIds(thumbsDir)")
        assertThat(backup).contains("mediaIds(fullDir)")
    }

    @Test
    fun replacementSnapshotsBeforeRemovalAndRestoresOnFailure() {
        val manager = source("src/main/kotlin/tribixbite/cleverkeys/gif/GifPackManager.kt")
        val create = manager.indexOf("GifPackReplacementBackup.create(")
        val remove = manager.indexOf("database.removePack(manifest.packId)")
        assertThat(create).isAtLeast(0)
        assertThat(remove).isAtLeast(0)
        assertThat(create).isLessThan(remove)
        assertThat(manager).contains("backup.restore()")
        assertThat(manager).contains("replacementCommitted = true")
    }
}
