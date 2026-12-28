package tribixbite.cleverkeys.gif

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import java.io.File

/**
 * `GifDatabase.removePack` ran `VACUUM` at the end of every removal, unconditionally, before anything
 * was told the pack was gone (2026-12-17 audit).
 *
 * That rewrites the whole database file — `gifs` plus a content-synced FTS4 index, which is what a
 * 130k-GIF pack set produces — on the single connection every GIF query shares. The publish that the
 * grid and the settings list wait on came *after* it, so removing a large pack left the removed pack's
 * tiles on screen and stalled every other GIF query for the duration, and a five-row removal paid the
 * same rewrite to reclaim a few kilobytes.
 *
 * The rewrite is now a separate `GifDatabase.reclaimSpace()`, called by `GifPackManager.removePack`
 * **after** the change is published and only when this policy says the removal freed enough to be
 * worth it. A replace never reclaims: the incoming pack's rows reuse the freed pages.
 */
class GifVacuumPolicyTest {

    @Test
    fun nothingFreedNeverReclaims() {
        assertThat(GifVacuumPolicy.shouldReclaim(freedGifs = 0, remainingGifs = 130_000)).isFalse()
        assertThat(GifVacuumPolicy.shouldReclaim(freedGifs = -5, remainingGifs = 10)).isFalse()
        assertThat(GifVacuumPolicy.shouldReclaim(freedGifs = 0, remainingGifs = 0)).isFalse()
    }

    @Test
    fun aSmallRemovalDoesNotRewriteTheFile() {
        // One small pack out of a big set: the freelist is the right place for a few thousand rows.
        assertThat(GifVacuumPolicy.shouldReclaim(freedGifs = 5, remainingGifs = 130_000)).isFalse()
        assertThat(GifVacuumPolicy.shouldReclaim(freedGifs = 4_999, remainingGifs = 100_000)).isFalse()
        // 19% of the pre-removal table is still below the line.
        assertThat(GifVacuumPolicy.shouldReclaim(freedGifs = 19, remainingGifs = 81)).isFalse()
    }

    @Test
    fun aRemovalThatFreedAFifthOrMoreReclaims() {
        // Exactly 20% of 100 rows.
        assertThat(GifVacuumPolicy.shouldReclaim(freedGifs = 20, remainingGifs = 80)).isTrue()
        assertThat(GifVacuumPolicy.shouldReclaim(freedGifs = 21, remainingGifs = 79)).isTrue()
        assertThat(GifVacuumPolicy.shouldReclaim(freedGifs = 65_000, remainingGifs = 65_000)).isTrue()
    }

    @Test
    fun removingEverythingReclaims() {
        assertThat(GifVacuumPolicy.shouldReclaim(freedGifs = 130_000, remainingGifs = 0)).isTrue()
        assertThat(GifVacuumPolicy.shouldReclaim(freedGifs = 1, remainingGifs = 0)).isTrue()
    }

    @Test
    fun hugeCountsCannotWrapTheComparison() {
        // The comparison is a product; it is done in Long so a pathological count cannot flip it.
        assertThat(GifVacuumPolicy.shouldReclaim(Int.MAX_VALUE, Int.MAX_VALUE)).isTrue()
        assertThat(GifVacuumPolicy.shouldReclaim(1, Int.MAX_VALUE)).isFalse()
    }

    @Test
    fun theRewriteHappensAfterThePublishAndNeverInsideRemovePack() {
        val db = code(readSource("gif/GifDatabase.kt"))
        val manager = code(readSource("gif/GifPackManager.kt"))

        // The rewrite is its own call, and the removal path no longer ends with one.
        assertThat(db).contains("suspend fun reclaimSpace()")
        val removePack = db.substringAfter("suspend fun removePack(").substringBefore("\n    }\n")
        assertThat(removePack).doesNotContain("VACUUM")
        assertThat(db.substringAfter("suspend fun reclaimSpace()").substringBefore("\n    }"))
            .contains("VACUUM")

        // The manager publishes first, then asks the policy once, then (maybe) reclaims.
        val managerRemove = manager.substringAfter("suspend fun removePack(").substringBefore("\n    }\n")
        val publishAt = managerRemove.indexOf("publishPackChange(")
        val policyAt = managerRemove.indexOf("GifVacuumPolicy.shouldReclaim(")
        val reclaimAt = managerRemove.indexOf("database.reclaimSpace()")
        assertThat(publishAt).isAtLeast(0)
        assertThat(policyAt).isGreaterThan(publishAt)
        assertThat(reclaimAt).isGreaterThan(policyAt)
        assertThat(Regex("GifVacuumPolicy\\.shouldReclaim\\(").findAll(manager).count()).isEqualTo(1)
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
