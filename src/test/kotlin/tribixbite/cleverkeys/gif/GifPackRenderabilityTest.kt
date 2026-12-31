package tribixbite.cleverkeys.gif

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import java.io.File

/**
 * A pack's rows must promise only tiles that can render (round 82).
 *
 * The pack's own `gifs` table decides which rows land, and the thumbnails it carries decide which
 * tiles have anything to draw. Both gates that exist before the copy can be fooled: `gif_count` is
 * optional, and `countImportableThumbnails` counts **files**, so `1.webp` and `000001.webp` count
 * twice for one id. A row that lands without a thumbnail is a blank tile that still taps through to
 * "GIF media unavailable" — the symptom audit E-11 exists to prevent, reached by absence instead of by
 * a failed copy.
 *
 * After the copy the question is decidable without guessing: the ids this import wrote
 * ([ThumbnailImportResult.ids]) against the ids the pack lists, with the disk answering for shared ids
 * another pack already filled. That is [GifPackRenderability], pure and tested here; the prune itself
 * is `GifDatabase.dropUnrenderableGifs`, which answers with the media that lost its owner so
 * `GifPackManager` can delete it (round 81's rule, not a new exception to it).
 */
class GifPackRenderabilityTest {

    private val noneOnDisk: (Long) -> Boolean = { false }

    @Test
    fun aRowWhoseThumbnailWasNeverWrittenCannotRender() {
        val unrenderable = GifPackRenderability.unrenderable(
            packIds = listOf(1L, 2L, 3L),
            writtenIds = setOf(1L, 3L),
            onDisk = noneOnDisk,
        )
        assertThat(unrenderable).containsExactly(2L)
    }

    @Test
    fun aSharedIdAnotherPackAlreadyFilledStays() {
        // The pack listed it, shipped no thumbnail for it, but the file is on disk from another pack
        // sharing the id: the tile draws, so the row is not the pack's to drop.
        val unrenderable = GifPackRenderability.unrenderable(
            packIds = listOf(7L, 8L),
            writtenIds = emptySet(),
        ) { id -> id == 7L }
        assertThat(unrenderable).containsExactly(8L)
    }

    @Test
    fun aCompleteImportPrunesNothingAndAsksTheDiskAboutNothing() {
        var stats = 0
        val unrenderable = GifPackRenderability.unrenderable(
            packIds = listOf(1L, 2L),
            writtenIds = setOf(1L, 2L),
        ) {
            stats++
            true
        }
        assertThat(unrenderable).isEmpty()
        // The set difference settles it; only a shortfall may cost a stat, and there is none.
        assertThat(stats).isEqualTo(0)

        assertThat(
            GifPackRenderability.unrenderable(emptyList(), emptySet(), noneOnDisk)
        ).isEmpty()
    }

    // ── the wiring ───────────────────────────────────────────────────────────

    private val manager = code(readSource("gif/GifPackManager.kt"))
    private val database = code(readSource("gif/GifDatabase.kt"))
    private val assets = code(readSource("gif/GifAssetManager.kt"))

    @Test
    fun thePruneHappensAfterTheRollbackGateAndBeforeThePackIsAnnounced() {
        val gate = manager.indexOf("val rollback = GifPackImportRollback.reasonFor(")
        val prune = manager.indexOf("val pruned = pruneUnrenderable(manifest.packId, thumbResult.ids)")
        val publish = manager.indexOf("publishPackChange(\"importPack(")
        assertThat(gate).isAtLeast(0)
        // A pack that is going to be rolled back must not have rows pruned first — the rollback
        // removes all of them, and a prune in front of it would delete media the rollback needs.
        assertThat(prune).isGreaterThan(gate)
        // The grid must be told once, after the prune, or it paints rows that no longer exist.
        assertThat(publish).isGreaterThan(prune)

        // Round 84 moved the mechanics into one helper both the import and the restore paths call;
        // the import hands it the ids its copy wrote, the restore has nothing written to hand it.
        assertThat(manager).contains("val pruned = pruneUnrenderable(manifest.packId, thumbResult.ids)")
        assertThat(manager).contains("GifPackRenderability.unrenderable(packIds, writtenIds)")
        assertThat(manager).contains("assetManager.hasThumbnailFile(it)")
        // The media that lost its owner is reclaimed in the same call.
        assertThat(manager).contains("assetManager.removeFullGifs(dropped.orphanedFullIds)")
        // And the count the caller sees is what the grid can show, not what the table listed.
        assertThat(manager).contains("gifCount = imported - pruned.orphanedThumbIds.size")
    }

    @Test
    fun theCopyReportsWhatItWrote() {
        val copy = assets.substringAfter("suspend fun importThumbnails(")
            .substringBefore("suspend fun importFullGifs(")
        assertThat(copy).contains("written.add(id)")
        assertThat(copy).contains("ThumbnailImportResult(count, failed, written)")
        assertThat(assets).contains("val ids: Set<Long> = emptySet(),")
        // The predicate a pruned row is judged by: present AND non-empty (a zero-byte file is what a
        // copy killed between create and write leaves behind).
        val thumbState = assets.substringAfter("fun hasThumbnailFile(gifId: Long)")
            .substringBefore("\n    fun hasThumbnail(")
        assertThat(thumbState).contains("thumbFileById(gifId)")
        assertThat(thumbState).contains("file.exists() && file.length() > 0")
    }

    @Test
    fun thePruneOnlyDeletesRowsNothingElseHoldsAndRebuildsTheIndex() {
        val body = database.substringAfter("fun dropUnrenderableGifs(")
            .substringBefore("\n    suspend fun removePack(")
        // Orphans are computed the removal's way: another pack's membership, and another pack's claim.
        assertThat(body).contains("WHERE pack_id != ?")
        assertThat(body).contains("WHERE pack_id != ? AND has_full_gif = 1")
        assertThat(body).contains("DELETE FROM gif_pack_membership WHERE pack_id = ? AND gif_id IN (\$placeholders)")
        // Gif rows only go when no membership is left...
        val orphanBlock = body.substringAfter("if (orphanedIds.isNotEmpty())")
        assertThat(orphanBlock).contains("DELETE FROM gifs WHERE gif_id IN (\$placeholders)")
        assertThat(body.substringBefore("if (orphanedIds.isNotEmpty())")).doesNotContain(
            "DELETE FROM gifs WHERE gif_id IN (\$placeholders)"
        )
        // ...and the content-synced FTS index is rebuilt, exactly as the import does it.
        assertThat(body).contains("INSERT INTO gifs_fts(gifs_fts) VALUES('rebuild')")
        assertThat(body).contains("chunked(FULL_CLAIM_CHUNK)")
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
