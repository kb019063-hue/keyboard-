package tribixbite.cleverkeys

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import java.io.File

/**
 * Clearing the emoji search field repopulated the grid (2026-12-17 audit).
 *
 * `EmojiSearchManager`'s text watcher is the *typing* path: it runs the search for what the user
 * wrote. But the manager also cleared the field for its own reasons, and every one of those ran the
 * watcher, i.e. a full grid population — a group filter over every cell, a glyph probe per emoji not
 * already cached, an adapter update and a results report — for text nobody typed:
 *
 *  - **on close**, immediately before [EmojiSearchManager.releasePaneViews] dropped the whole tree:
 *    waste on the main thread in the very frame that hands the keyboard back;
 *  - **on the clear button** ([EmojiSearchManager.clearSearch]), which then restored browsing *again*
 *    explicitly: two populations per tap;
 *  - **on a category tap**, where the browse entry that clear painted was overwritten by the chosen
 *    group in the next statement.
 *
 * [EmojiSearchManager.setQuerySilently] is the fix: the manager's own clears go through it, the
 * watcher ignores them, and the paint that follows (or the teardown) is the only one that runs.
 *
 * A live field cannot be driven from a JVM test, so the wiring is pinned by source scan (the
 * convention of [EmojiEmptyStatePolicyTest] and [EmojiPaneReleaseDriftTest]).
 */
class EmojiSearchSilentClearDriftTest {

    private val manager = code(readSource("emoji/EmojiSearchManager.kt"))

    @Test
    fun theSilentSetterSuppressesTheWatcher() {
        val setter = manager.substringAfter("private fun setQuerySilently(").substringBefore("\n    }\n")
        assertThat(setter).contains("updatingFieldSilently = true")
        assertThat(setter).contains("input.setText(text)")
        // Restored even if the field throws (a detached TextView, a bad span).
        assertThat(setter).contains("finally")
        assertThat(setter).contains("updatingFieldSilently = false")

        val watcher = manager.substringAfter("override fun afterTextChanged(s: Editable?) {")
            .substringBefore("\n            }\n")
        assertThat(watcher).contains("if (updatingFieldSilently) return")
        // ...and the guard precedes the search, or it suppresses nothing.
        assertThat(watcher.indexOf("if (updatingFieldSilently) return"))
            .isLessThan(watcher.indexOf("onSearchQueryChanged(query)"))
    }

    @Test
    fun theManagersOwnClearsGoThroughIt() {
        for (site in listOf(
            "fun clearSearch()",
            "fun onPaneClosed()",
            "fun onCategorySelected()",
        )) {
            val body = manager.substringAfter(site).substringBefore("\n    }\n")
            assertThat(body).contains("setQuerySilently(\"\")")
            // The shape that repopulated the grid through the watcher.
            assertThat(body).doesNotContain("setText(\"\")")
        }
        // Cleared in exactly one place, so a future caller cannot invent another spelling.
        assertThat(Regex("setText\\(\"\"\\)").findAll(manager).count()).isEqualTo(0)
    }

    @Test
    fun clearingRestoresBrowsingExactlyOnce() {
        val clear = manager.substringAfter("fun clearSearch()").substringBefore("\n    }\n")
        // The restore is this path's OWN paint (silent clear above, one showBrowseEntry below),
        // rather than the watcher's plus a duplicate.
        assertThat(clear).contains("showBrowseEntry()")
        assertThat(Regex("showBrowseEntry\\(\\)").findAll(clear).count()).isEqualTo(1)
        assertThat(clear).doesNotContain("onSearchQueryChanged(")
    }

    @Test
    fun typingStillRunsTheSearch() {
        // The watch path must stay the watcher's: these are text the user wrote, or a swipe's
        // replacement of it, and the search has to run for them.
        assertThat(manager.substringAfter("fun appendToSearch(").substringBefore("\n    }\n"))
            .contains("input.setText(newText)")
        assertThat(manager.substringAfter("fun backspaceSearch(").substringBefore("\n    }\n"))
            .contains("input.setText(newText)")
        assertThat(manager.substringAfter("fun replaceSearchText(").substringBefore("\n    }\n"))
            .contains("input.setText(newText)")
        // A pre-filled query on open is a search the user asked for.
        assertThat(manager).contains("searchInput?.setText(initialQuery)")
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
