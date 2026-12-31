package tribixbite.cleverkeys.gif

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import java.io.File

/**
 * "Remove all GIF data" must leave a state the app can act on, whatever fails (round 83).
 *
 * The sequence used to be: delete every thumbnail and animation, then delete the database, then
 * untick the panel and tell the grid — each step's failure unread. `File.deleteRecursively()` reports
 * failure as a boolean nobody looked at, so "all removed" could be printed over a directory that was
 * still there, and a database that survived the second step left every row pointing at media that no
 * longer existed: blank tiles that still tapped through to "GIF media unavailable", with
 * `isPackInstalled()` still true — so re-importing the pack was refused as already installed, and the
 * one button that could repair it had just hidden itself by disabling the panel.
 *
 * Three properties are pinned here:
 *
 * 1. **the database goes first**, and only a *verified* deletion lets the media step run — rows gone
 *    with media left over is invisible and reclaimable, media gone with rows left over is the trap;
 * 2. **it cannot run beside an import** — `clearAll()` deletes every replacement snapshot in the
 *    cache, and a live snapshot is the only copy of a pack an import is replacing (the same lock the
 *    import holds, and the same one a snapshot restore now takes);
 * 3. **the tail always runs once the rows are gone** — panel disabled, singletons released, grid
 *    told — because otherwise the UI keeps offering a store that no longer exists.
 */
class GifRemoveAllRecoveryTest {

    private val manager = code(readSource("gif/GifPackManager.kt"))
    private val database = code(readSource("gif/GifDatabase.kt"))
    private val assets = code(readSource("gif/GifAssetManager.kt"))

    private val removeAll: String = manager
        .substringAfter("suspend fun removeAll() = withContext(Dispatchers.IO) {")
        .substringBefore("\n    fun getInstalledPacks(")

    @Test
    fun theDatabaseIsDeletedBeforeAnyMediaAndOnlyWhenVerified() {
        val rows = removeAll.indexOf("database.removeAllData()")
        val media = removeAll.indexOf("assetManager.clearAll()")
        assertThat(rows).isAtLeast(0)
        assertThat(media).isGreaterThan(rows)

        // The result is the file system's, not the call's: no media is touched unless it said gone.
        assertThat(removeAll).contains("val rowsGone = try {")
        val abort = removeAll.indexOf("if (!rowsGone) {")
        assertThat(abort).isGreaterThan(rows)
        assertThat(abort).isLessThan(media)
        assertThat(removeAll.substringAfter("if (!rowsGone) {").substringBefore("}"))
            .contains("throw IOException(")
        // ...and the caller learns, so the pack list it shows stays true.
        assertThat(manager).contains("import java.io.IOException")
    }

    @Test
    fun aRemovalCannotRunBesideAnImportOrARestore() {
        assertThat(removeAll).contains("importLock.withLock {")
        val restore = manager.substringAfter("suspend fun restoreSnapshot(directoryName: String)")
            .substringBefore("\n    fun openDownloadsPage(")
        assertThat(restore).contains("importLock.withLock {")
        // An import takes the same lock (round 78), which is what makes the snapshot sweep safe.
        assertThat(manager).contains("importLock.withLock { importPackLocked(uri, replaceExisting) }")
    }

    @Test
    fun theTailRunsEvenWhenTheMediaStepFails() {
        val tail = removeAll.substringAfter("} finally {")
        assertThat(tail).isNotEmpty()
        assertThat(tail).contains("GifDatabase.release()")
        assertThat(tail).contains("GifAssetManager.release()")
        assertThat(tail).contains("set_gif_enabled(false)")
        assertThat(tail).contains("publishPackChange(\"removeAll\")")
        // The tail is the *first* thing that happens after the media step, not a later statement a
        // thrown exception could skip.
        assertThat(removeAll.indexOf("} finally {"))
            .isGreaterThan(removeAll.indexOf("assetManager.clearAll()"))
        // What survived is reported rather than assumed away.
        assertThat(removeAll).contains("GIF file(s) survived the clear")
    }

    @Test
    fun bothHalvesAnswerFromTheFileSystem() {
        val removeAllData = database.substringAfter("fun removeAllData(): Boolean {")
            .substringBefore("\n    @Synchronized")
        assertThat(removeAllData).contains("return !dbFile.exists()")
        // A close() that throws must not leave the file undeleted, so it is caught, not trusted.
        assertThat(removeAllData).contains("Could not close the GIF database before deleting it")

        val clearAll = assets.substringAfter("suspend fun clearAll(): Int = withContext(Dispatchers.IO) {")
            .substringBefore("\n    companion object {")
        assertThat(clearAll).contains("countGifMediaFiles(")
        assertThat(clearAll).contains("leftovers")
        val counter = assets.substringAfter("internal fun countGifMediaFiles(root: File): Int {")
            .substringBefore("\n        internal fun copyThumbnail(")
        assertThat(counter).contains("if (!root.exists()) return 0")
        assertThat(counter).contains("count { it.isFile }")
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
