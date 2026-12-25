package tribixbite.cleverkeys.clipboard

import com.google.common.truth.Truth.assertWithMessage
import org.junit.Test
import java.io.File

/**
 * What a clipboard file of an OLD format does to a picture, and what a ZIP import reports about
 * the entries it dropped (round 15, fix 16).
 *
 * ## What was wrong
 *  1. A clipboard file of export version 1 or 2 copies every pinned and To-do entry into the
 *     history as well (that is what "COPY semantics" means for those formats). The copy was
 *     written with the text only, so a pinned PICTURE came back into the history as a text row
 *     whose content was the file's display name — tapping it pasted "image.png".
 *  2. A clipboard ZIP import never passed on how many entries were dropped by the per-array
 *     limit, so a restore that silently left entries out reported nothing about them. The plain
 *     JSON import did report it.
 *
 * ## How it is tested
 * `ClipboardDatabase.importFromJSON` needs Android's SQLite, so this is a source pin, in the
 * style of [ClipboardPrivacyInvariantTest] next to it: it reads the statements where they are
 * written and fails the moment a later edit drops the two columns again, or the count.
 */
class ClipboardLegacyImportCopyTest {

    private val dbPath = "src/main/kotlin/tribixbite/cleverkeys/clipboard/ClipboardDatabase.kt"
    private val backupPath = "src/main/kotlin/tribixbite/cleverkeys/BackupRestoreManager.kt"

    private fun source(path: String): String {
        val file = File(path)
        check(file.exists()) { "${file.path} not found — drift test must run with project root as CWD." }
        return file.readText()
    }

    /** The text of one member function, cut at the next member declaration (4-space indent). */
    private fun bodyOf(source: String, signature: String): String {
        val start = source.indexOf(signature)
        check(start >= 0) { "`$signature` not found — was the method renamed?" }
        val rest = source.substring(start + signature.length)
        val next = Regex("\n {4}[a-zA-Z@]").find(rest)
        return if (next == null) rest else rest.substring(0, next.range.start)
    }

    @Test
    fun theHistoryCopyOfAnOldPinnedOrTodoEntryKeepsItAPicture() {
        val db = source(dbPath)

        for (signature in listOf("fun importPinnedEntries(", "fun importTodoEntries(")) {
            val body = bodyOf(db, signature)
            val copy = body.substring(body.indexOf("val historyValues"))
            assertWithMessage("$signature: the history copy carries the mime type")
                .that(copy).contains("put(COLUMN_MIME_TYPE, mimeType)")
            assertWithMessage("$signature: and the file the picture is in")
                .that(copy).contains("if (mediaPath != null) put(COLUMN_MEDIA_PATH, mediaPath)")
        }
    }

    @Test
    fun aClipboardZipImportPassesOnTheEntriesDroppedByTheLimit() {
        val backup = source(backupPath)

        assertWithMessage("the ZIP path reports the per-array cap like the JSON path does")
            .that(bodyOf(backup, "fun importClipboardHistoryZip(uri: Uri)"))
            .contains("result.truncatedCount = importResult[4]")
        assertWithMessage("and the plain JSON path still does")
            .that(bodyOf(backup, "fun importClipboardHistory(uri: Uri)"))
            .contains("result.truncatedCount = importResult[4]")
    }
}
