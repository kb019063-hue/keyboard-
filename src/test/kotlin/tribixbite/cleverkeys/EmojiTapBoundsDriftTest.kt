package tribixbite.cleverkeys

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import java.io.File

/**
 * Pins the tap handler's bounds guard (2026-12-17 audit, round 75).
 *
 * The audit started from "GIF pack queries block the UI thread" and ruled that out: every caller of
 * `GifPackManager.getInstalledPacks()` / `getTotalStorageUsed()` already runs it inside a
 * `withContext(Dispatchers.IO)` block — the settings loader even carries a comment saying so. What
 * the sweep of main-thread work in the emoji/GIF panes did turn up is this: [EmojiGridView.onItemClick]
 * indexed `emojiArray[pos]` with no bounds check, while the long-press handler right below it has
 * always refused the same stale positions.
 *
 * `pos` is not a property of the emoji list; it is the position the `AdapterView` resolved for a
 * gesture. The list can shrink between the DOWN that starts the gesture and the UP that delivers the
 * click: a posted `refilter()` after the EmojiCompat glyph pass replaces the whole group, and a
 * search landing replaces the group with a handful of hits. Indexing a stale position then threw
 * `IndexOutOfBoundsException` out of the click handler, on the IME's main thread, where nothing
 * catches it — the keyboard process dies and gets restarted under the user.
 *
 * A live `GridView` cannot be driven from a JVM test, so the wiring is pinned by source scan (same
 * convention as [EmojiTooltipLifecycleDriftTest]).
 */
class EmojiTapBoundsDriftTest {

    private val source = code(readSource("emoji/EmojiGridView.kt"))

    @Test
    fun theTapRefusesAStalePositionBeforeAnythingElseRuns() {
        val tap = handler("override fun onItemClick(")

        assertThat(tap).contains("if (pos < 0 || pos >= emojiArray.size) return")

        val guard = tap.indexOf("if (pos < 0 || pos >= emojiArray.size)")
        // Before the index that used to throw...
        assertThat(guard).isLessThan(tap.indexOf("emojiArray[pos]"))
        // ...and before the work that came first: a stale tap must not touch the config, hand the
        // key to the app, re-rank the recents or schedule a write.
        assertThat(guard).isLessThan(tap.indexOf("Config.globalConfig()"))
        assertThat(guard).isLessThan(tap.indexOf("EmojiRecentsPolicy.nextRank("))
        assertThat(guard).isLessThan(tap.indexOf("searchManager?.onEmojiSelected()"))
        assertThat(guard).isLessThan(tap.indexOf("scheduleSaveLastUsed()"))
    }

    @Test
    fun theLongPressKeepsTheSameGuard() {
        val longPress = handler("override fun onItemLongClick(")

        // Same range check, plus the view it anchors the bubble to — and `false`, because a refused
        // press must not consume the event.
        assertThat(longPress)
            .contains("if (pos < 0 || pos >= emojiArray.size || view == null) return false")
        assertThat(longPress.indexOf("pos >= emojiArray.size"))
            .isLessThan(longPress.indexOf("emojiArray[pos]"))
    }

    @Test
    fun noHandlerIndexesTheListWithoutAGuard() {
        // Two indexing sites, one per handler; a third would be a new place to forget the guard.
        assertThat(Regex("emojiArray\\[pos\\]").findAll(source).count()).isEqualTo(2)
        // No alternative index form that the two guards above would not cover.
        assertThat(source).doesNotContain("emojiArray.get(pos)")
        assertThat(source).doesNotContain("emojiArray.elementAt(pos)")

        for (signature in listOf("override fun onItemClick(", "override fun onItemLongClick(")) {
            val body = handler(signature)
            assertThat(body.indexOf("pos >= emojiArray.size"))
                .isLessThan(body.indexOf("emojiArray[pos]"))
        }
    }

    // ── helpers ──────────────────────────────────────────────────────────────

    /** The body of one handler, from its signature to the first closing brace at method indent. */
    private fun handler(signature: String): String =
        source.substringAfter(signature).substringBefore("\n    }")

    private fun readSource(relative: String): String {
        val file = File("src/main/kotlin/tribixbite/cleverkeys", relative)
        check(file.isFile) {
            "${file.path} not found — drift test must run with the project root as CWD."
        }
        return file.readText()
    }

    /** Drops comment-only lines, so a documented guard cannot satisfy a code assertion. */
    private fun code(text: String): String =
        text.lines()
            .filterNot { line ->
                val t = line.trim()
                t.startsWith("//") || t.startsWith("*") || t.startsWith("/*")
            }
            .joinToString("\n")
}
