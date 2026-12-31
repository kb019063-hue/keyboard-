package tribixbite.cleverkeys.gif

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import java.io.File
import java.nio.file.Files

/**
 * The replacement snapshot is named, described and reclaimable (2026-12-17 audit, round 78).
 *
 * [GifPackReplacementBackup] copies the installed pack's database **and every media file the
 * replacement may overwrite or delete** into `cacheDir/gif_pack_replace_<millis>_<nano>/`. In-process
 * that snapshot is discarded when the import commits and restored when it fails — but when the
 * process dies mid-import, or when a restore cannot complete (in which case it is kept on purpose as
 * "the only remaining copy"), the directory simply stayed there: two timestamps for a name, nothing
 * saying which pack it belonged to, no code that ever read it, and no user action that could remove
 * it. `clearAll()` — "Remove all GIF data" — cleared `filesDir` and missed it entirely, and the
 * storage figure in settings never counted it.
 *
 * So it now carries a manifest, and a sweep removes leftovers at the start of every import and in
 * `clearAll()`. This test pins both halves: the `java.io` contract, and the wiring that reaches it.
 */
class GifReplacementSnapshotsTest {

    private fun cacheDir(): File =
        Files.createTempDirectory("gif-snapshot-test").toFile().also { it.deleteOnExit() }

    private fun snapshotDir(cache: File, name: String, packId: String?): File {
        val dir = File(cache, name)
        dir.mkdirs()
        // Give it the shape of a real snapshot: a manifest, a database copy and one media file.
        File(dir, "database.db").writeText("db")
        File(dir, "media/thumbs").mkdirs()
        File(dir, "media/thumbs/1.webp").writeText("thumb")
        if (packId != null) {
            writeGifReplacementSnapshotManifest(dir, packId, "Pack $packId", 1_700_000_000_000)
        }
        return dir
    }

    @Test
    fun aSnapshotIsNamedByTheSharedPrefix() {
        val name = gifReplacementSnapshotName(1_700_000_000_000, 42)
        assertThat(name.startsWith(GIF_REPLACEMENT_SNAPSHOT_PREFIX)).isTrue()
        assertThat(name).contains("1700000000000")
        assertThat(name).isNotEqualTo(gifReplacementSnapshotName(1_700_000_000_000, 43))

        // The import's own extraction directory shares the words but not the prefix; a sweep keyed
        // on the prefix must never take it.
        assertThat("gif_pack_import_1700000000000".startsWith(GIF_REPLACEMENT_SNAPSHOT_PREFIX))
            .isFalse()
    }

    @Test
    fun theManifestSaysWhichPackTheSnapshotBelongsTo() {
        val cache = cacheDir()
        val dir = snapshotDir(cache, gifReplacementSnapshotName(1, 2), "demo.pack")

        assertThat(readGifReplacementSnapshotPackId(dir)).isEqualTo("demo.pack")

        // One field per line even when the pack's own name carries separators.
        writeGifReplacementSnapshotManifest(dir, "id=with\nnewline", "Name =\nTwo", 5)
        val lines = File(dir, GIF_REPLACEMENT_SNAPSHOT_MANIFEST).readLines()
        assertThat(lines).hasSize(3)
        assertThat(lines.all { it.count { ch -> ch == '=' } == 1 }).isTrue()
        assertThat(readGifReplacementSnapshotPackId(dir)).isEqualTo("id with newline")
    }

    @Test
    fun withNoManifestAndNoDirectoryTheIdIsUnknownRatherThanAnError() {
        val cache = cacheDir()
        assertThat(readGifReplacementSnapshotPackId(File(cache, "absent"))).isNull()
        val bare = File(cache, gifReplacementSnapshotName(3, 4))
        bare.mkdirs()
        assertThat(readGifReplacementSnapshotPackId(bare)).isNull()
        // An empty pack_id line is not an id.
        File(bare, GIF_REPLACEMENT_SNAPSHOT_MANIFEST).writeText("pack_id=\npack_name=x\n")
        assertThat(readGifReplacementSnapshotPackId(bare)).isNull()
    }

    @Test
    fun theSweepTakesEverySnapshotButTheLiveOneAndNothingElse() {
        val cache = cacheDir()
        val first = snapshotDir(cache, gifReplacementSnapshotName(1, 1), "pack.one")
        val second = snapshotDir(cache, gifReplacementSnapshotName(2, 2), null)
        val live = snapshotDir(cache, gifReplacementSnapshotName(3, 3), "pack.live")
        val extraction = File(cache, "gif_pack_import_1700000000000").also { it.mkdirs() }
        val unrelated = File(cache, "some_other_cache_entry").also { it.mkdirs() }
        val fileWithPrefix = File(cache, gifReplacementSnapshotName(4, 4)).also { it.writeText("x") }

        val removed = deleteStaleGifReplacementSnapshots(cache, keep = live.name)

        // Named by pack id when the manifest is there, by directory name when it is not.
        assertThat(removed).containsExactly("pack.one", second.name)
        assertThat(first.exists()).isFalse()
        assertThat(second.exists()).isFalse()
        assertThat(live.exists()).isTrue()
        assertThat(extraction.exists()).isTrue()
        assertThat(unrelated.exists()).isTrue()
        assertThat(fileWithPrefix.exists()).isTrue()

        // Nothing left to take, and a missing cache directory is not an error.
        assertThat(deleteStaleGifReplacementSnapshots(cache, keep = live.name)).isEmpty()
        assertThat(deleteStaleGifReplacementSnapshots(File(cache, "gone"))).isEmpty()
    }

    @Test
    fun clearAllTakesThemToo() {
        val cache = cacheDir()
        snapshotDir(cache, gifReplacementSnapshotName(5, 5), "pack.kept")

        val removed = deleteStaleGifReplacementSnapshots(cache)

        assertThat(removed).containsExactly("pack.kept")
        assertThat(cache.listFiles()!!.none { it.name.startsWith(GIF_REPLACEMENT_SNAPSHOT_PREFIX) })
            .isTrue()
    }

    // ── the wiring ───────────────────────────────────────────────────────────

    private val backup = code(readSource("gif/GifPackReplacementBackup.kt"))
    private val manager = code(readSource("gif/GifPackManager.kt"))
    private val assets = code(readSource("gif/GifAssetManager.kt"))

    @Test
    fun theSnapshotUsesTheSharedNameAndRecordsItsPack() {
        assertThat(backup).contains("gifReplacementSnapshotName(createdAt, System.nanoTime())")
        assertThat(backup).contains("writeGifReplacementSnapshotManifest(directory, packId, packName, createdAt)")
        // The literal lives in one place only.
        assertThat(backup).doesNotContain("\"gif_pack_replace_\"")
    }

    @Test
    fun everyImportReclaimsLeftoversBeforeItStarts() {
        // One import at a time, which is what makes the sweep below safe.
        assertThat(manager).contains("importLock.withLock { importPackLocked(uri, replaceExisting) }")
        assertThat(manager).contains("private val importLock = Mutex()")

        // Down to the next top-level member; the KDoc that separated them is stripped with the
        // comments, so the cut uses the declaration itself.
        val locked = manager.substringAfter("private suspend fun importPackLocked(")
            .substringBefore("\n    fun openDownloadsPage(")
        assertThat(locked).contains("deleteStaleGifReplacementSnapshots(context.cacheDir)")
        // Before anything is extracted or snapshot: the sweep cannot see this import's own work.
        assertThat(locked.indexOf("deleteStaleGifReplacementSnapshots("))
            .isLessThan(locked.indexOf("gif_pack_import_"))
        assertThat(locked.indexOf("deleteStaleGifReplacementSnapshots("))
            .isLessThan(locked.indexOf("GifPackReplacementBackup.create("))
    }

    @Test
    fun removingAllGifDataLeavesNoCopyBehind() {
        // Round 83 made the call return the leftovers it measured, so the anchor is the signature
        // and the end of the body, not the old Unit-returning form.
        val clearAll = assets.substringAfter("suspend fun clearAll(): Int")
            .substringBefore("\n    companion object {")
        assertThat(clearAll).contains("deleteStaleGifReplacementSnapshots(context.cacheDir)")
        // ...and it happens as part of the same call, not in some later pass.
        assertThat(clearAll.indexOf("deleteStaleGifReplacementSnapshots("))
            .isLessThan(clearAll.indexOf("Log.i(TAG, \"Cleared all GIF storage"))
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
