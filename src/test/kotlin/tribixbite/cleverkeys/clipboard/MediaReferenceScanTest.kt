package tribixbite.cleverkeys.clipboard

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import java.io.File
import org.junit.Test

/**
 * A clipboard media-path scan that could not finish used to be reported as a *partial* set, and the
 * one thing every caller of that set does is DELETE what is not in it.
 *
 * `ClipboardDatabase.getReferencedMediaPaths` wrapped three per-table queries in one `try` and
 * caught into the set it was filling, so a failure on the second table (`pinned_entries`) returned
 * the first table's paths as if they were the whole answer. `cleanupOrphans` then deleted every
 * pinned image on disk. If the database could not be opened at all — a locked or damaged file, a
 * full disk — the set was empty and the sweep deleted **every** clipboard image, on that start and
 * on each start after it, while the rows that pointed at them stayed.
 *
 * [MediaReferenceScan] separates "read and found nothing" (an answer: a fresh install's stale files
 * may go) from "could not read" (`null`: nobody may delete). These tests pin that distinction and
 * the call shapes that keep it — a nullable scan at every site that deletes or packs, and a
 * [ClipboardMediaManager.cleanupOrphans] that refuses to run without one.
 */
class MediaReferenceScanTest {

    private fun source(path: String): String {
        val file = File(path)
        assertWithMessage("$path missing — run the tests from the project root").that(file.isFile).isTrue()
        return file.readText()
    }

    // ── the pure rule ─────────────────────────────────────────────────────────────────────────

    @Test
    fun theTablesThatWereReadAreUnioned() {
        val combined = MediaReferenceScan.combine(
            listOf(
                setOf("clipboard_media/00/a.png", "clipboard_media/01/b.png"),
                setOf("clipboard_media/00/c.webp"),
                emptySet(),
            )
        )
        assertThat(combined).isEqualTo(
            setOf("clipboard_media/00/a.png", "clipboard_media/01/b.png", "clipboard_media/00/c.webp")
        )
    }

    /** The reported shape: the clipboard table answered, the pinned table did not. */
    @Test
    fun aTableThatCouldNotBeReadVoidsTheWholeScan() {
        val combined = MediaReferenceScan.combine(
            listOf(
                setOf("clipboard_media/00/history.png"),
                null,
                setOf("clipboard_media/02/todo.png"),
            )
        )
        assertWithMessage("a partial scan reached the deleting sweep")
            .that(combined).isNull()
    }

    @Test
    fun everyTableFailingIsAlsoNoAnswer() {
        assertThat(MediaReferenceScan.combine(listOf(null, null, null))).isNull()
    }

    @Test
    fun nothingScannedIsNotTheSameAsNothingReferenced() {
        assertThat(MediaReferenceScan.combine(emptyList())).isNull()
    }

    /** A fresh install: all three tables read, all empty. Its stale files may still be swept. */
    @Test
    fun anEmptyStoreStillHasAnAnswer() {
        val combined = MediaReferenceScan.combine(listOf(emptySet(), emptySet(), emptySet()))
        assertThat(combined).isEqualTo(emptySet<String>())
        assertThat(MediaReferenceScan.authorisesDeletion(combined)).isTrue()
    }

    @Test
    fun deletionIsNeverAuthorisedByAMissingScan() {
        assertThat(MediaReferenceScan.authorisesDeletion(null)).isFalse()
        assertThat(MediaReferenceScan.authorisesDeletion(emptySet())).isTrue()
        assertThat(MediaReferenceScan.authorisesDeletion(setOf("clipboard_media/00/a.png"))).isTrue()
    }

    // ── the call shapes that keep the rule ────────────────────────────────────────────────────

    @Test
    fun theDatabaseScansEachTableSeparatelyAndReportsFailureAsNull() {
        val db = source("src/main/kotlin/tribixbite/cleverkeys/clipboard/ClipboardDatabase.kt")
        assertWithMessage("the scan API must stay nullable — an empty set authorises deletion")
            .that(db).contains("fun mediaPathsInUseOrNull(includePrivate: Boolean): Set<String>?")
        assertThat(db).contains("MediaReferenceScan.combine(perTable)")
        assertThat(db).contains("private fun scanTableMediaPaths(")
        assertWithMessage("the shared try/catch that hid a failed table is back")
            .that(db).doesNotContain("Error collecting referenced media paths")
    }

    @Test
    fun theSweepRefusesToRunWithoutAScan() {
        val media = source("src/main/kotlin/tribixbite/cleverkeys/clipboard/ClipboardMediaManager.kt")
        assertThat(media).contains("fun cleanupOrphans(referencedPaths: Set<String>?)")
        assertThat(media).contains("MediaReferenceScan.authorisesDeletion(referencedPaths)")
        assertWithMessage("cleanupOrphans skipped its guard")
            .that(media).contains("Orphan cleanup skipped")
    }

    @Test
    fun theStartupSweepUsesTheNullableScan() {
        val service = source("src/main/kotlin/tribixbite/cleverkeys/clipboard/ClipboardHistoryService.kt")
        assertThat(service).contains("mediaPathsInUseOrNull(includePrivate = true)")
        assertWithMessage("the startup sweep went back to the empty-set fallback")
            .that(service).doesNotContain("getAllReferencedMediaPaths()")
    }

    @Test
    fun theBackupPacksFailRatherThanDropTheirFiles() {
        val backup = source("src/main/kotlin/tribixbite/cleverkeys/BackupRestoreManager.kt")
        assertWithMessage("both export packers must scan through the nullable API")
            .that(Regex("mediaPathsInUseOrNull\\(includePrivate = enc\\.willEncrypt\\)").findAll(backup).count())
            .isEqualTo(2)
        assertWithMessage("a failed media scan must fail the export instead of writing a backup without it")
            .that(Regex("refusing to write a backup that is missing its files").findAll(backup).count())
            .isEqualTo(2)
    }
}
