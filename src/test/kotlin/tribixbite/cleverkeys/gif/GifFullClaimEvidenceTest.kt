package tribixbite.cleverkeys.gif

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import java.io.File

/**
 * The claims written before round 76 can now be proven wrong, and dropped (2026-12-17, round 80).
 *
 * Round 76 fixed the *writer*: `has_full_gif` is claimed per GIF id from what the pack ships. It did
 * not touch the rows already stored, and those are what `removePack` consults:
 *
 * ```sql
 * WHERE pack_id != ? AND has_full_gif = 1   -- "another pack has it, spare the file"
 * ```
 *
 * So a pack imported before round 76 that shipped five animations for two hundred GIFs still claims
 * all two hundred, and its claim is what keeps an animation file alive after the pack that really
 * shipped it is removed — permanently, because nothing else ever looks at those rows.
 *
 * [GifFullClaimEvidence] decides which of those claims are **provably** false from evidence already
 * on the device: a pack that ships an animation writes the file during its own import, so a file
 * older than the claiming pack's install cannot be that pack's work. The rule only clears claims; the
 * file is reclaimed by the ordinary orphan logic of the next removal.
 */
class GifFullClaimEvidenceTest {

    private val minute = GifFullClaimEvidence.MIN_GAP_MS

    @Test
    fun aClaimWithNoFileBehindItIsFalse() {
        // Nothing on disk to protect, whatever the timestamps say.
        assertThat(GifFullClaimEvidence.isProvablyFalse(false, 0L, 0L)).isTrue()
        assertThat(GifFullClaimEvidence.isProvablyFalse(false, 9_000_000L, 1_000L)).isTrue()
    }

    @Test
    fun aFileWrittenBeforeTheClaimingPackWasInstalledIsNotItsWork() {
        val installed = 10 * minute
        assertThat(GifFullClaimEvidence.isProvablyFalse(true, installed - 2 * minute, installed))
            .isTrue()
        // A file delivered by this very import: it is newer than the row that recorded the import.
        assertThat(GifFullClaimEvidence.isProvablyFalse(true, installed + 5_000L, installed))
            .isFalse()
        assertThat(GifFullClaimEvidence.isProvablyFalse(true, installed, installed)).isFalse()
    }

    @Test
    fun theMarginKeepsACopyThatStartedWithTheImport() {
        val installed = 5 * minute
        // Well inside the margin: the file predates the row by less than a minute. Not evidence.
        assertThat(GifFullClaimEvidence.isProvablyFalse(true, installed - 30_000L, installed))
            .isFalse()
        // Exactly at the margin is still not proof; only strictly older is.
        assertThat(GifFullClaimEvidence.isProvablyFalse(true, installed - minute, installed)).isFalse()
        assertThat(GifFullClaimEvidence.isProvablyFalse(true, installed - minute - 1L, installed))
            .isTrue()
    }

    @Test
    fun unknownEvidenceIsNotEvidenceOfALie() {
        // Older databases have no installed_at; some platforms answer 0 for lastModified().
        assertThat(GifFullClaimEvidence.isProvablyFalse(true, 0L, 4 * minute)).isFalse()
        assertThat(GifFullClaimEvidence.isProvablyFalse(true, 4 * minute, 0L)).isFalse()
        assertThat(GifFullClaimEvidence.isProvablyFalse(true, 0L, 0L)).isFalse()
    }

    // ── the wiring ───────────────────────────────────────────────────────────

    private val manager = code(readSource("gif/GifPackManager.kt"))
    private val database = code(readSource("gif/GifDatabase.kt"))
    private val assets = code(readSource("gif/GifAssetManager.kt"))

    @Test
    fun theHealingRunsBeforeTheRemovalQueryAndOnlyClearsClaims() {
        val remove = manager.substringAfter("suspend fun removePack(packId: String)")
            .substringBefore("\n    suspend fun removeAll()")
        // Before, because the removal query is what reads the claims.
        assertThat(remove.indexOf("healFalseFullClaims()"))
            .isLessThan(remove.indexOf("database.removePack(packId)"))

        val heal = manager.substringAfter("private fun healFalseFullClaims(): Int")
            .substringBefore("\n    private fun publishPackChange(")
        assertThat(heal).contains("database.fullClaims()")
        assertThat(heal).contains("database.getInstalledPacks()")
        assertThat(heal).contains("assetManager.fullFileState(claim.gifId)")
        assertThat(heal).contains(
            "GifFullClaimEvidence.isProvablyFalse(state.exists, state.modifiedAt, installed)"
        )
        assertThat(heal).contains("database.clearFullClaims(packId, gifIds)")
        // A pack that is no longer installed cannot have a claim worth healing.
        assertThat(heal).contains("installedAt[claim.packId] ?: continue")
        // Never deletes: clearing is what makes the next removal's orphan logic reclaim the file.
        assertThat(heal).doesNotContain("removeFullGifs(")
        assertThat(heal).doesNotContain("removeThumbnails(")
        assertThat(heal).doesNotContain(".delete()")
    }

    @Test
    fun theClearIsScopedIdempotentAndChunked() {
        assertThat(database).contains("UPDATE gif_pack_membership SET has_full_gif = 0 ")
        assertThat(database).contains("WHERE pack_id = ? AND gif_id IN (\$placeholders) AND has_full_gif = 1")
        assertThat(database).contains("chunked(FULL_CLAIM_CHUNK)")
        assertThat(database).contains("SELECT gif_id, pack_id FROM gif_pack_membership WHERE has_full_gif = 1")
    }

    @Test
    fun theInstallTimeIsRecordedBeforeTheAnimationsAreCopied() {
        // The whole rule rests on this order: `installed_at` is written when the pack's rows are
        // imported, and the animation files are copied afterwards. So a file this pack shipped is
        // always NEWER than its install, and only a file that predates the install can be foreign.
        // If a later change moved the copy first, every shipped file would look foreign and the
        // claims of honest packs would be cleared.
        val imported = manager.indexOf("database.importPack(")
        val copied = manager.indexOf("assetManager.importFullGifs(")
        assertThat(imported).isAtLeast(0)
        assertThat(copied).isAtLeast(0)
        assertThat(imported).isLessThan(copied)
        // And the install row is stamped inside that import, not left to a default of 0.
        assertThat(database).contains("INSERT OR REPLACE INTO installed_packs (pack_id, name, gif_count, installed_at, size_bytes)")
        assertThat(database).contains("val now = System.currentTimeMillis()")
    }

    @Test
    fun theEvidenceComesFromTheFileTheImporterWrote() {
        val state = assets.substringAfter("fun fullFileState(gifId: Long)")
            .substringBefore("\n    fun hasThumbnail(")
        assertThat(state).contains("fullFileById(gifId)")
        assertThat(state).contains("file.lastModified()")
        // Missing file reports 0 rather than a stale timestamp.
        assertThat(state).contains("if (exists) file.lastModified() else 0L")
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
