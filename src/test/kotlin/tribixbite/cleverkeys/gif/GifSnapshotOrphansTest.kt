package tribixbite.cleverkeys.gif

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import java.io.File

/**
 * A restore must not leave the packs it dropped on disk (round 85).
 *
 * `restoreDatabaseSnapshot` replaces the **whole GIF database** with the snapshot's copy — that is
 * what makes a restore a rollback. Any pack imported after the snapshot was taken has no rows in it,
 * so the restore removes that pack from the library while its thumbnails and animations stay in the
 * shared media directory. Nothing acts on files without rows: `removePack` walks rows, the vacuum is
 * database-only, the snapshot sweep is cache-only — and the pack that owned them is no longer listed,
 * so the user cannot even remove it to reclaim them.
 *
 * [GifSnapshotOrphans] is the decision, pure and tested here: which packs disappeared, and which of
 * their ids no surviving row still names. The restoration in `GifPackManager` records the memberships
 * *before* it restores, because that is the only moment they can be read.
 */
class GifSnapshotOrphansTest {

    @Test
    fun thePacksTheSnapshotDoesNotKnowAreTheVanishedOnes() {
        assertThat(
            GifSnapshotOrphans.vanishedPacks(
                installedBefore = listOf("a.pack", "b.pack", "c.pack"),
                installedAfter = setOf("a.pack"),
            )
        ).containsExactly("b.pack", "c.pack")
        // Nothing dropped: the ordinary restore.
        assertThat(
            GifSnapshotOrphans.vanishedPacks(listOf("a.pack"), setOf("a.pack"))
        ).isEmpty()
        assertThat(GifSnapshotOrphans.vanishedPacks(emptyList(), emptySet())).isEmpty()
    }

    @Test
    fun onlyIdsNoSurvivingRowNamesLoseTheirMedia() {
        // 3 is shared with a pack the snapshot knows: its tile still renders, so its files stay.
        assertThat(
            GifSnapshotOrphans.orphanedMediaIds(
                vanishedGifIds = listOf(1L, 2L, 3L, 2L),
                survivingGifIds = setOf(3L),
            )
        ).containsExactly(1L, 2L)
        assertThat(
            GifSnapshotOrphans.orphanedMediaIds(emptyList(), emptySet())
        ).isEmpty()
        assertThat(
            GifSnapshotOrphans.orphanedMediaIds(listOf(4L), setOf(4L))
        ).isEmpty()
    }

    // ── the wiring ───────────────────────────────────────────────────────────

    private val manager = code(readSource("gif/GifPackManager.kt"))
    private val database = code(readSource("gif/GifDatabase.kt"))

    private val restore: String = manager
        .substringAfter("suspend fun restoreSnapshot(directoryName: String)")
        .substringBefore("\n    fun openDownloadsPage(")

    @Test
    fun theMembershipsAreRecordedBeforeTheDatabaseIsReplaced() {
        // After `backup.restore()` the rows of the dropped packs are already gone, so the only moment
        // they can be read is before it.
        val recorded = restore.indexOf("val membershipsBefore = try {")
        val restoreCall = restore.indexOf("backup.restore()")
        assertThat(recorded).isAtLeast(0)
        assertThat(recorded).isLessThan(restoreCall)
        assertThat(restore).contains("database.getInstalledPacks().associate { it.packId to database.packGifIds(it.packId) }")
        // The reclaim happens once the restored database is in place.
        assertThat(restore).contains("reclaimMediaOfVanishedPacks(membershipsBefore)")
        assertThat(restore.indexOf("reclaimMediaOfVanishedPacks(membershipsBefore)"))
            .isGreaterThan(restoreCall)
    }

    @Test
    fun theReclaimAsksTheRestoredDatabaseAndDeletesOnlyWhatItLost() {
        val helper = manager.substringAfter("private suspend fun reclaimMediaOfVanishedPacks(")
            .substringBefore("\n    private suspend fun pruneUnrenderable(")
        assertThat(helper).contains("GifSnapshotOrphans.vanishedPacks(membershipsBefore.keys, installedAfter)")
        assertThat(helper).contains("database.existingGifIds(candidateIds)")
        assertThat(helper).contains("GifSnapshotOrphans.orphanedMediaIds(candidateIds, surviving)")
        // Deleting media is the ordinary removal path, so a shared id's other owner is respected by
        // the same code that has always done it.
        assertThat(helper).contains("assetManager.removeThumbnails(orphaned)")
        // A failure leaves the leftover files (the pre-round-85 state) instead of failing the restore.
        assertThat(helper).doesNotContain("throw ")
        assertThat(helper).contains("Could not read the GIF packs after restoring")
        assertThat(helper).contains("Could not check which GIF rows survived the restore")
    }

    @Test
    fun theSurvivingRowsAreAskedInBoundedStatements() {
        val query = database.substringAfter("fun existingGifIds(gifIds: Collection<Long>): Set<Long> {")
            .substringBefore("\n    // ==================== PACK QUERIES")
        assertThat(query).contains("if (gifIds.isEmpty()) return emptySet()")
        assertThat(query).contains("SELECT gif_id FROM gifs WHERE gif_id IN (\$placeholders)")
        assertThat(query).contains("chunked(FULL_CLAIM_CHUNK)")
        assertThat(query).contains("dbHelper.readableDatabase")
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
