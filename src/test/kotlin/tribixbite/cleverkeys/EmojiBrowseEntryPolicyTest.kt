package tribixbite.cleverkeys

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import java.io.File

/**
 * Guards [EmojiBrowseEntryPolicy] and the browse entry points that use it.
 *
 * The defect: the emoji grid's own construction already refused to open on an empty "recents"
 * group (`if (lastUsed.isEmpty()) 0 else GROUP_LAST_USE`), but `EmojiSearchManager` overrode it in
 * three places — the blank-query branch, `clearSearch()`, `onPaneOpened()` — with an unconditional
 * `setEmojiGroup(GROUP_LAST_USE)`. A user with **no emoji history** (a fresh install, or after
 * clearing app data) therefore opened the pane onto an empty grid:
 *
 *  - `getLastEmojis()` is built from `lastUsed`, which is empty, so the adapter had no cells;
 *  - `emoji_no_results` is only ever armed by a *search*, so nothing explained the blank pane; and
 *  - the category bar highlighted 🕙 recents, because it follows `currentGroup()`.
 *
 * The recents chip also exists from the first launch, so tapping it was a second blank-pane path.
 * This is the emoji twin of the GIF pane's empty-category bug (#139).
 *
 * The rule is tested directly; the Android views cannot be instantiated here, so the wiring is
 * pinned as a source drift check.
 *
 * Runs with the project root as CWD (same convention as `TestRunnerListDriftTest`).
 */
class EmojiBrowseEntryPolicyTest {

    private fun source(relativePath: String): String {
        val file = File(relativePath)
        check(file.exists()) {
            "$relativePath not found at ${file.absolutePath} — drift test must run with project root as CWD."
        }
        return file.readText()
    }

    /** Strips `//` line comments so a documented call cannot satisfy a code assertion. */
    private fun code(text: String): String =
        text.lines().joinToString("\n") { line ->
            val idx = line.indexOf("//")
            if (idx >= 0 && !line.substring(0, idx).contains("\"://")) line.substring(0, idx) else line
        }

    private val gridPath = "src/main/kotlin/tribixbite/cleverkeys/emoji/EmojiGridView.kt"
    private val managerPath = "src/main/kotlin/tribixbite/cleverkeys/emoji/EmojiSearchManager.kt"
    private val barPath = "src/main/kotlin/tribixbite/cleverkeys/emoji/EmojiGroupButtonsBar.kt"

    // ── the rule ─────────────────────────────────────────────────────────────

    @Test
    fun withHistoryTheBrowseEntryIsRecents() {
        assertThat(EmojiBrowseEntryPolicy.entryGroup(true, recentlyUsedGroup = -1, firstGroup = 0))
            .isEqualTo(-1)
    }

    @Test
    fun withoutHistoryTheBrowseEntryIsTheFirstGroup() {
        // A fresh install must not open on the empty recents group.
        assertThat(EmojiBrowseEntryPolicy.entryGroup(false, recentlyUsedGroup = -1, firstGroup = 0))
            .isEqualTo(0)
    }

    @Test
    fun theRuleCarriesNoHiddenGroupIds() {
        // Ids are parameters, not constants: the policy must not assume -1/0.
        assertThat(EmojiBrowseEntryPolicy.entryGroup(false, recentlyUsedGroup = 7, firstGroup = 3))
            .isEqualTo(3)
        assertThat(EmojiBrowseEntryPolicy.entryGroup(true, recentlyUsedGroup = 7, firstGroup = 3))
            .isEqualTo(7)
    }

    // ── the wiring ───────────────────────────────────────────────────────────

    @Test
    fun theGridResolvesTheEntryGroupThroughOneFunnel() {
        val lines = code(source(gridPath)).lines()

        val entry = lines.indexOfFirst { it.contains("fun showBrowseEntry()") }
        assertThat(entry).isAtLeast(0)
        // Bound at member indentation: `setEmojiGroup`'s own body contains nested blocks whose
        // closing braces are deeper than four spaces.
        val entryBody = lines.drop(entry).takeWhile { it != "    }" }.joinToString("\n")
        assertThat(entryBody).contains("setEmojiGroup(GROUP_LAST_USE)")

        // 2026-12-17: `setEmojiGroup` now delegates to `applyGroup` (the grid keeps one adapter and
        // swaps its list), so the resolution lives in the funnel both entry points share.
        val setGroup = lines.indexOfFirst { it.contains("fun setEmojiGroup(group: Int)") }
        assertThat(setGroup).isAtLeast(0)
        val setGroupBody = lines.drop(setGroup).takeWhile { it != "    }" }.joinToString("\n")
        assertThat(setGroupBody).contains("applyGroup(group, ")

        val applyGroup = lines.indexOfFirst { it.contains("private fun applyGroup(") }
        assertThat(applyGroup).isAtLeast(0)
        val groupBody = lines.drop(applyGroup).takeWhile { it != "    }" }.joinToString("\n")
        // The resolution lives in the funnel every chip tap and pane open goes through…
        assertThat(groupBody).contains("EmojiBrowseEntryPolicy.entryGroup(")
        assertThat(groupBody).contains("hasRecentEmojis()")
        // …and the list is chosen from the RESOLVED group, or the funnel would still paint recents.
        assertThat(groupBody).contains("if (shownGroup == GROUP_LAST_USE)")
        assertThat(groupBody).doesNotContain("if (group == GROUP_LAST_USE) {")
    }

    @Test
    fun theGridsConstructionNoLongerInlinesTheRule() {
        val body = code(source(gridPath))
        // One place decides this; the inline init expression was the rule's second copy.
        assertThat(body).doesNotContain("setEmojiGroup(if (lastUsed.isEmpty()) 0 else GROUP_LAST_USE)")
        assertThat(body).contains("showBrowseEntry()")
    }

    @Test
    fun everyManagerBrowseEntryUsesTheGridsRule() {
        val manager = code(source(managerPath))

        // The three entry points (blank query, clearSearch, onPaneOpened) all forced recents.
        assertThat(manager).doesNotContain("setEmojiGroup(EmojiGridView.GROUP_LAST_USE)")
        val calls = manager.lines().count { it.contains("showBrowseEntry()") }
        assertThat(calls).isAtLeast(3)
    }

    @Test
    fun theCategoryBarFollowsTheGroupActuallyShown() {
        val bar = code(source(barPath))
        val tap = bar.lines().indexOfFirst { it.contains("grid.setEmojiGroup(groupId)") }
        assertThat(tap).isAtLeast(0)
        // Selecting the raw tapped id would highlight recents while the grid shows the first group.
        // A few lines, because the explanation sits between the tap and the re-sync.
        val afterTap = bar.lines().drop(tap).take(8).joinToString("\n")
        assertThat(afterTap).contains("setSelectedGroup(grid.currentGroup())")
        assertThat(afterTap).doesNotContain("setSelectedGroup(groupId)")
    }
}
