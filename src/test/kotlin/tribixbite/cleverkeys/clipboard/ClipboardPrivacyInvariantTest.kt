package tribixbite.cleverkeys.clipboard

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import org.junit.Test
import java.io.File

/**
 * The privacy invariants around a stored clipping, pinned as source rules (2026-12-17 audit).
 *
 * The claim under audit was the backup promise — *a private clip's text only ever leaves the device
 * in an encrypted file* — and it holds at every export path (see
 * `docs/CLIPBOARD-PRIVACY-INVARIANTS-2026-12-17.md`). The audit also turned up one **live defect**
 * next to it: the sticky-private *lookup* that feeds pin and add-to-todos could be shadowed by a
 * public row holding the same text, so the copy was stored non-private — contradicting
 * [PrivateClipMergeRule], which the suite already tests but which nobody had checked was actually
 * applied by the query.
 *
 * The database itself needs Android's SQLite, so the rules are pinned where they are written: the
 * SQL and the ContentValues. Cheap, and it fails the moment a later edit re-permits the shadowing.
 */
class ClipboardPrivacyInvariantTest {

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

    // ─── the sticky-private rule the app relies on ────────────────────────────────────────────

    @Test
    fun theStickyLookupCannotBeShadowedByAPublicDuplicate() {
        // PrivateClipMergeRule is "once private, stays private". The lookup has to honour it: it
        // must find the PRIVATE row, not whichever row for that text SQLite happens to return
        // first. Reachable state: dedup merges unexpired rows only, so a private row that expired
        // sits beside a fresh public row with the same content.
        val lookup = bodyOf(source(dbPath), "fun getPrivateMarker(")
        assertWithMessage(
            "getPrivateMarker must filter on is_private = 1 — without it a public row can " +
                "shadow a private one and pin/todo store the copy as non-private"
        ).that(lookup).contains("AND \$COLUMN_IS_PRIVATE = 1")
        // Precedence stays documented: history first, then pinned, then todo.
        val order = lookup.indexOf("TABLE_CLIPBOARD")
        assertThat(order).isAtLeast(0)
        assertThat(lookup.indexOf("TABLE_PINNED")).isGreaterThan(order)
        assertThat(lookup.indexOf("TABLE_TODO")).isGreaterThan(lookup.indexOf("TABLE_PINNED"))
    }

    @Test
    fun theMergeRuleIsWhatBothWritersApply() {
        val db = source(dbPath)
        assertThat(bodyOf(db, "fun addClipboardEntry("))
            .contains("PrivateClipMergeRule.mergeIsPrivate")
        // COPY semantics at the data layer, so a caller that forgets to pass the flag is still safe.
        for (signature in listOf("fun pinEntry(", "fun addTodoEntry(")) {
            val body = bodyOf(db, signature)
            assertThat(body).contains("PrivateClipMergeRule.mergeIsPrivate(sourceIsPrivate, isPrivate)")
            assertThat(body).contains("put(COLUMN_IS_PRIVATE")
        }
    }

    // ─── what a backup writes, and what a restore keeps ───────────────────────────────────────

    @Test
    fun everyClipboardExportExcludesPrivateRowsUnlessItEncrypts() {
        val backup = source(backupPath)
        val exports = Regex("exportToJSON\\(").findAll(backup).toList()
        assertWithMessage("expected the three clipboard export paths (JSON, ZIP, full backup)")
            .that(exports.size).isEqualTo(3)
        for (match in exports) {
            val call = backup.substring(match.range.first, (match.range.first + 120).coerceAtMost(backup.length))
            assertThat(call).contains("includePrivate = enc.willEncrypt")
        }
        // The export packers use the nullable media-path scan (a failed scan must fail the
        // export rather than silently write a backup without its files), so the pin follows that
        // call shape — `mediaPathsInUseOrNull` contains `getReferencedMediaPaths` and a looser
        // pattern would also catch the two post-import housekeeping sweeps.
        val media = Regex("mediaPathsInUseOrNull\\(").findAll(backup).toList()
        assertWithMessage("expected the two media-collecting export paths plus two sweeps")
            .that(media.size).isEqualTo(4)
        val mediaCalls = media.map {
            backup.substring(it.range.first, (it.range.first + 120).coerceAtMost(backup.length))
        }
        for (call in mediaCalls) {
            assertWithMessage("every media scan must state its private-row policy")
                .that(call).contains("includePrivate =")
        }
        assertWithMessage("the two export packers must use willEncrypt, not a fixed true")
            .that(mediaCalls.count { it.contains("includePrivate = enc.willEncrypt") }).isEqualTo(2)
        assertWithMessage("the two cleanup sweeps must see every referenced file, private included")
            .that(mediaCalls.count { it.contains("includePrivate = true") }).isEqualTo(2)
        // `willEncrypt` — not `shouldEncrypt` — is the gate: UI_DEFAULT with no passphrase wants
        // encryption and still writes plaintext, so it must exclude private rows too.
        assertThat(backup).contains("private fun resolveExportEncryption()")
        assertThat(backup).contains("return ExportEncryption(passphrase = null, willEncrypt = false)")
    }

    @Test
    fun thePermissiveDefaultHasNoCaller() {
        // exportToJSON defaults includePrivate = true (it is the raw dump); every production caller
        // must pass the flag explicitly, or a new export surface would leak by omission.
        val db = source(dbPath)
        assertThat(db).contains("fun exportToJSON(textOnly: Boolean = false, includePrivate: Boolean = true)")
        val backup = source(backupPath)
        for (match in Regex("exportToJSON\\([^)]*\\)").findAll(backup)) {
            assertThat(match.value).contains("includePrivate")
        }
    }

    @Test
    fun everyImportKeepsThePrivateMarker() {
        val db = source(dbPath)
        // Each importer writes the marker for the row it inserts...
        assertThat(bodyOf(db, "fun importHistoryEntries(")).contains("put(COLUMN_IS_PRIVATE")
        // ...and the legacy v2 "COPY into history" rows carry it too (2026-12-17 fix). Two writes
        // per importer: its own row plus the history copy.
        for (signature in listOf("fun importPinnedEntries(", "fun importTodoEntries(")) {
            val body = bodyOf(db, signature)
            assertThat(Regex("put\\(COLUMN_IS_PRIVATE").findAll(body).count())
                .isEqualTo(2)
        }
    }
}
