package tribixbite.cleverkeys.gif

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import java.io.File

/**
 * A pack that declares more GIFs than it ships thumbnails for installed as a success (2026-12-17
 * audit).
 *
 * ARC-038 / #149 rejected a pack with **no** thumbnails, and audit E-11 rolled back when thumbnails
 * *failed* to copy. Nothing counted them: `hasImportableThumbnails` is an "at least one `.webp` with
 * a numeric id" test, and [GifPackImportRollback] only sees copy results. A pack declaring 100 GIFs
 * with 3 thumbnails therefore passed every gate — 100 rows written, 3 files copied, zero failures,
 * `Success` — and the grid showed 97 blank tiles.
 *
 * [GifPackCompleteness] is the missing arithmetic; this pins it and the pre-flight placement of the
 * gate (before the duplicate check and the replace-removal, so a refused pack writes no row and
 * destroys no installed pack). The file-walking half is pinned against real directories in
 * [GifPackThumbnailValidationTest].
 */
class GifPackCompletenessTest {

    @Test
    fun aPackThatCoversEveryGifItDeclaresIsComplete() {
        assertThat(GifPackCompleteness.missingThumbnails(declaredGifs = 100, importableThumbnails = 100))
            .isEqualTo(0)
        assertThat(GifPackCompleteness.isComplete(100, 100)).isTrue()

        // More thumbnails than GIFs is fine: shared ids, extra sizes, older exports.
        assertThat(GifPackCompleteness.missingThumbnails(100, 130)).isEqualTo(0)
        assertThat(GifPackCompleteness.isComplete(3, 5)).isTrue()
    }

    @Test
    fun aShortPackReportsExactlyWhatWouldBeBlank() {
        assertThat(GifPackCompleteness.missingThumbnails(declaredGifs = 100, importableThumbnails = 3))
            .isEqualTo(97)
        assertThat(GifPackCompleteness.isComplete(100, 3)).isFalse()

        // One short is short: the boundary is coverage, not a ratio.
        assertThat(GifPackCompleteness.missingThumbnails(100, 99)).isEqualTo(1)
        assertThat(GifPackCompleteness.isComplete(100, 99)).isFalse()

        // Nothing shipped is the old ARC-038 case, still reported (and still rejected).
        assertThat(GifPackCompleteness.missingThumbnails(100, 0)).isEqualTo(100)
    }

    @Test
    fun aPackThatDeclaresNothingIsNotJudged() {
        // `gif_count` is optional in the manifest; when it is absent there is nothing to compare
        // against, and the post-import rollback policy still decides.
        assertThat(GifPackCompleteness.missingThumbnails(declaredGifs = 0, importableThumbnails = 0))
            .isEqualTo(0)
        assertThat(GifPackCompleteness.isComplete(0, 0)).isTrue()
        assertThat(GifPackCompleteness.missingThumbnails(-5, 0)).isEqualTo(0)
    }

    @Test
    fun theGateRunsBeforeAnythingIsWritten() {
        val manager = code(readSource("gif/GifPackManager.kt"))

        // Counted, not "any".
        assertThat(manager).contains("val importableThumbs = countImportableThumbnails(")
        assertThat(manager).contains("GifPackCompleteness.missingThumbnails(")
        assertThat(manager).contains("PackImportFailure.GifIncompletePack(")

        // Placed before the duplicate check and before Step 5's replace-removal, so a refused pack
        // never writes a DB row and never deletes an installed pack.
        val gate = manager.indexOf("GifPackCompleteness.missingThumbnails(")
        assertThat(gate).isAtLeast(0)
        assertThat(gate).isLessThan(manager.indexOf("val extractedSize = calculateExtractedSize("))
        assertThat(gate).isLessThan(manager.indexOf("if (replaceExisting && database.isPackInstalled("))

        // The counter stops at the declared count: proving coverage must not walk a 130k-file dir.
        assertThat(manager).contains("countImportableThumbnails(thumbsDir, manifest.gifCount)")
        val counter = manager.substringAfter("internal fun countImportableThumbnails(")
            .substringBefore("\n        }\n")
        assertThat(counter).contains("if (count >= limit) return count")
        // ...and the old zero-check is expressed through it, so the two cannot disagree about what
        // an "importable thumbnail" is.
        val hasImportable = manager
            .substringAfter("internal fun hasImportableThumbnails(thumbsDir: File): Boolean =")
            .trim()
        assertThat(hasImportable).startsWith("countImportableThumbnails(thumbsDir, limit = 1) > 0")
    }

    @Test
    fun theRefusalNamesTheShortfallInTheUsersLanguage() {
        val strings = readSourceRoot("res/values/strings.xml")
        val line = strings.lines().firstOrNull { it.contains("name=\"gif_pack_error_incomplete_pack\"") }
        assertThat(line).isNotNull()
        // Two counts, both used by GifIncompletePack's render().
        assertThat(line!!).contains("%1\$d")
        assertThat(line).contains("%2\$d")
        assertThat(line).contains("incomplete")

        val failure = code(readSource("../PackImportFailure.kt"))
        assertThat(failure).contains("R.string.gif_pack_error_incomplete_pack, missingGifs, declaredGifs")
    }

    // ── helpers ──────────────────────────────────────────────────────────────

    private fun readSource(relative: String): String {
        val file = File("src/main/kotlin/tribixbite/cleverkeys", relative)
        check(file.isFile) {
            "${file.path} not found — drift test must run with the project root as CWD."
        }
        return file.readText()
    }

    private fun readSourceRoot(relative: String): String {
        val file = File(relative)
        check(file.isFile) { "${file.path} not found — drift test must run with CWD at the project root." }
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
