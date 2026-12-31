package tribixbite.cleverkeys.gif

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import java.io.File

/**
 * A restore puts back **one** pack (round 86).
 *
 * `restoreDatabaseSnapshot` is a whole-database rollback: it empties the live tables and copies the
 * snapshot's, so every pack imported after the snapshot was taken disappeared — round 85 could only
 * reclaim the media that left behind, and the user had to re-import the rest. But a replacement
 * snapshot exists to undo one interrupted *replacement of pack X*: nothing about that needs the other
 * packs' rows.
 *
 * The scoped restore keeps the same shape as the shipped whole-database one (attach, one transaction,
 * FTS rebuild, detach) and replaces only what belongs to the pack: its memberships, its gifs, the
 * category mappings of those gifs, its `packs` and `installed_packs` rows. Column lists are explicit
 * like `importPack`'s, `gifs.pack_id` is resolved through the live `packs` lookup (so this pack's
 * integer id cannot collide with one another pack received since the snapshot), and `gif_usage`
 * is live user data that a restore must not roll back.
 *
 * A snapshot that carries no pack id cannot be scoped, and keeps the whole-database behaviour.
 */
class GifPackRestoreScopeTest {

    private val database = code(readSource("gif/GifDatabase.kt"))
    private val backup = code(readSource("gif/GifPackReplacementBackup.kt"))
    private val manager = code(readSource("gif/GifPackManager.kt"))

    private val scoped: String = database
        .substringAfter("fun restorePackSnapshot(snapshot: File, packId: String) {")
        .substringBefore("\n    private fun quoteIdentifier(")

    @Test
    fun onlyThisPacksRowsAreDeletedAndNothingElseIsWiped() {
        val whole = database.substringAfter("fun restoreDatabaseSnapshot(snapshot: File) {")
            .substringBefore("\n    /**")
        // The whole-database form empties every table; the scoped one must not.
        assertThat(whole).contains("for (table in SNAPSHOT_TABLES.reversed())")
        assertThat(scoped).doesNotContain("SNAPSHOT_TABLES")
        assertThat(scoped).contains("DELETE FROM main.gif_pack_membership WHERE pack_id = ?")
        assertThat(scoped).contains("DELETE FROM main.installed_packs WHERE pack_id = ?")
        assertThat(scoped).contains("DELETE FROM main.packs WHERE name = ?")
        // A gif row only goes when no membership is left — a shared GIF belongs to the other pack.
        assertThat(scoped).contains("AND gif_id NOT IN (SELECT gif_id FROM main.gif_pack_membership)")
    }

    @Test
    fun onlyThisPacksRowsComeBack() {
        assertThat(scoped).contains("FROM gif_snapshot.gif_pack_membership \" +\n                    \"WHERE pack_id = ?")
        assertThat(scoped).contains("FROM gif_snapshot.installed_packs WHERE pack_id = ?")
        assertThat(scoped).contains("SELECT name, gif_count FROM gif_snapshot.packs WHERE name = ?")
        // Explicit column lists on both sides (no SELECT *, which would depend on identical schemas),
        // and the integer pack id resolved from the live lookup instead of copied.
        assertThat(scoped).doesNotContain("SELECT *")
        assertThat(scoped).contains(
            "INSERT OR IGNORE INTO main.gifs \" +\n                    " +
                "\"(gif_id, width, height, duration_ms, file_size, pack_id, search_text, created_at)"
        )
        // A shared GIF row belongs to the first pack that provided it (importPack's rule), so a
        // restore must not move it to this pack.
        assertThat(scoped).doesNotContain("INSERT OR REPLACE INTO main.gifs")
        assertThat(scoped).contains("SELECT pack_id FROM main.packs WHERE name = ?")
        // Recents are the user's, not the pack's: a restore must not roll them back.
        assertThat(scoped).doesNotContain("INSERT INTO main.gif_usage")
        assertThat(scoped).doesNotContain("INSERT OR REPLACE INTO main.gif_usage")
        // The index has to see the restored rows.
        assertThat(scoped).contains("INSERT INTO main.gifs_fts(gifs_fts) VALUES('rebuild')")
    }

    @Test
    fun aSnapshotThatNeverHeldThePackIsRefusedBeforeAnythingIsDeleted() {
        val count = scoped.indexOf("SELECT COUNT(*) FROM gif_snapshot.gif_pack_membership")
        val firstDelete = scoped.indexOf("DELETE FROM main.gif_pack_membership")
        assertThat(count).isAtLeast(0)
        assertThat(count).isLessThan(firstDelete)
        assertThat(scoped).contains("if (inSnapshot <= 0) {")
        assertThat(scoped).contains("throw IOException(\"GIF snapshot holds no rows for pack")
        // Same transaction discipline as the whole-database restore.
        assertThat(scoped).contains("db.beginTransaction()")
        assertThat(scoped).contains("db.setTransactionSuccessful()")
        assertThat(scoped).contains("DETACH DATABASE gif_snapshot")
    }

    @Test
    fun theManagerScopesWhenTheSnapshotNamesThePack() {
        assertThat(backup).contains("fun restorePack(packId: String) {")
        assertThat(backup).contains(
            "restoreMediaAnd { database.restorePackSnapshot(databaseSnapshot, packId) }"
        )
        assertThat(backup).contains("restoreMediaAnd { database.restoreDatabaseSnapshot(databaseSnapshot) }")

        val restore = manager.substringAfter("suspend fun restoreSnapshot(directoryName: String)")
            .substringBefore("\n    fun openDownloadsPage(")
        assertThat(restore).contains("val restoredPack = readGifReplacementSnapshotManifest(directory).packId")
        assertThat(restore).contains("if (restoredPack != null) {")
        assertThat(restore).contains("backup.restorePack(restoredPack)")
        // ...and falls back to the whole-database form when there is no pack id to scope by.
        assertThat(restore).contains("} else {")
        assertThat(restore).contains("backup.restore()")
        assertThat(restore.indexOf("val restoredPack ="))
            .isLessThan(restore.indexOf("backup.restorePack(restoredPack)"))
    }

    // ── helpers ──────────────────────────────────────────────────────────────

    private fun readSource(relative: String): String {
        val file = File("src/main/kotlin/tribixbite/cleverkeys", relative)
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
