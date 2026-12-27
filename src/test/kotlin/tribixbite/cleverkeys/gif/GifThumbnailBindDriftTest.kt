package tribixbite.cleverkeys.gif

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import java.io.File

/**
 * Drift guard for the GIF grid's thumbnail bind path.
 *
 * `GifViewHolder.bind()` used to stat the filesystem before every request:
 *
 * ```kotlin
 * val thumbFile = File(context.filesDir, gif.getThumbnailPath())
 * if (thumbFile.exists()) { …enqueue… } else { imageView.setImageDrawable(null) }
 * ```
 *
 * That runs once per bound tile — up to `ITEMS_PER_PAGE` (100) per paint, and again on every
 * scroll-in and on every reload (`notifyDataSetChanged` from a category tap, a page step or the
 * pack-change refresh). `File.exists()` is a blocking stat, so a page paint issued 100 blocking
 * filesystem calls on the IME's main thread — in the process where jank is felt while the user is
 * typing.
 *
 * The existence check bought nothing Coil does not already do on its own IO dispatcher: a missing
 * file fails the request, and the target stays as it is. What the check *was* needed for — not
 * showing the previous GIF's bitmap in a holder that is re-bound in place — is now an explicit
 * clear before the request, which is cheap and main-thread safe.
 *
 * Pinned as a source scan because the grid needs real views and a real Coil loader.
 *
 * Runs with the project root as CWD (same convention as `TestRunnerListDriftTest`).
 */
class GifThumbnailBindDriftTest {

    private val grid: String by lazy {
        val file = File("src/main/kotlin/tribixbite/cleverkeys/gif/GifGridView.kt")
        check(file.exists()) {
            "GifGridView.kt not found at ${file.absolutePath} — drift test must run with project root as CWD."
        }
        file.readText()
    }

    /** Strips `//` line comments so a documented call cannot satisfy a code assertion. */
    private fun code(text: String): String =
        text.lines().joinToString("\n") { line ->
            val idx = line.indexOf("//")
            if (idx >= 0 && !line.substring(0, idx).contains("\"://")) line.substring(0, idx) else line
        }

    /**
     * Body of the member whose declaration line contains [needle], bounded at that member's own
     * indentation — a nested block's closing brace is deeper and must not end it.
     */
    private fun bodyOf(text: String, needle: String): String {
        val lines = text.lines()
        val start = lines.indexOfFirst { it.contains(needle) }
        assertThat(start).isAtLeast(0)
        val terminator = " ".repeat(lines[start].takeWhile { it == ' ' }.length) + "}"
        return lines.drop(start).takeWhile { it != terminator }.joinToString("\n")
    }

    /** Calls that touch the filesystem, or block, on the calling thread. */
    private val blockingCalls = listOf(
        "exists()", ".length()", ".isFile", ".isDirectory", ".listFiles(", "readBytes(", "inputStream(",
    )

    @Test
    fun bindingATileDoesNotTouchTheFilesystem() {
        val bind = bodyOf(code(grid), "fun bind(gif: Gif)")

        for (call in blockingCalls) {
            assertThat(bind).doesNotContain(call)
        }
        // It still renders the real thumbnail, through Coil's own IO.
        assertThat(bind).contains("gif.getThumbnailPath()")
        assertThat(bind).contains("imageLoader.enqueue(")
    }

    @Test
    fun theTargetIsClearedBeforeTheRequest() {
        val bind = bodyOf(code(grid), "fun bind(gif: Gif)")
        val clear = bind.indexOf("setImageDrawable(null)")
        val enqueue = bind.indexOf("imageLoader.enqueue(")

        assertThat(clear).isAtLeast(0)
        assertThat(enqueue).isAtLeast(0)
        // A holder re-bound in place by notifyDataSetChanged must not keep the previous bitmap if
        // this tile has no thumbnail, so the clear has to happen first.
        assertThat(clear).isLessThan(enqueue)
    }

    @Test
    fun recyclingStillClearsTheBitmap() {
        val recycled = bodyOf(code(grid), "override fun onViewRecycled(")

        assertThat(recycled).contains("setImageDrawable(null)")
    }

    @Test
    fun noOtherGridPathStatsTheDisk() {
        // One stat per tile is what this fixes; a second one added elsewhere in the grid would
        // reintroduce the same jank, so the whole file is held to the rule.
        assertThat(code(grid)).doesNotContain("exists()")
    }
}
