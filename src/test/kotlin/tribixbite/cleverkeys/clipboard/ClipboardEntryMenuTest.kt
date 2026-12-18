package tribixbite.cleverkeys.clipboard

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import tribixbite.cleverkeys.ClipboardTab
import java.io.File

/**
 * Pins the long-press sheet's action set (2026-12-17 audit).
 *
 * The sheet had drifted from the row buttons it was written beside: with the Pinned tab disabled it
 * still offered Pin, storing a copy in a tab the user cannot open, and it never offered Add to
 * Todos even though the row does. [ClipboardEntryMenu] is now the single decision, and this test is
 * the reason it stays one.
 */
class ClipboardEntryMenuTest {

    private fun plan(
        tab: ClipboardTab,
        isMedia: Boolean = false,
        pinnedEnabled: Boolean = true,
        todosEnabled: Boolean = true,
    ) = ClipboardEntryMenu.actionsFor(tab, isMedia, pinnedEnabled, todosEnabled)

    @Test
    fun theHistorySheetOffersEverythingItsRowDoes() {
        assertThat(plan(ClipboardTab.HISTORY)).containsExactly(
            ClipboardEntryAction.PASTE,
            ClipboardEntryAction.SHOW_ALL,
            ClipboardEntryAction.EDIT,
            ClipboardEntryAction.PIN,
            ClipboardEntryAction.ADD_TO_TODOS,
            ClipboardEntryAction.COPY,
            ClipboardEntryAction.DELETE,
        ).inOrder()
    }

    @Test
    fun aDisabledPinnedTabIsNeverAPinTarget() {
        // The audit bug: Pin was offered while `clipboard_pinned_enabled` was off, so the copy was
        // stored in a tab that does not exist for this user — and the "added" pulse fired at a
        // hidden icon. The row button has always been hidden in that state.
        val actions = plan(ClipboardTab.HISTORY, pinnedEnabled = false)
        assertThat(actions).doesNotContain(ClipboardEntryAction.PIN)
        // Everything else the row offers stays.
        assertThat(actions).containsAtLeast(
            ClipboardEntryAction.PASTE, ClipboardEntryAction.EDIT,
            ClipboardEntryAction.ADD_TO_TODOS, ClipboardEntryAction.COPY,
            ClipboardEntryAction.DELETE,
        )
    }

    @Test
    fun aDisabledTodoTabIsNeverATodoTarget() {
        assertThat(plan(ClipboardTab.HISTORY, todosEnabled = false))
            .doesNotContain(ClipboardEntryAction.ADD_TO_TODOS)
        assertThat(plan(ClipboardTab.PINNED, todosEnabled = false))
            .doesNotContain(ClipboardEntryAction.ADD_TO_TODOS)
    }

    @Test
    fun thePinnedSheetUnpinsAndCanStillAddToTodos() {
        assertThat(plan(ClipboardTab.PINNED)).containsExactly(
            ClipboardEntryAction.PASTE,
            ClipboardEntryAction.SHOW_ALL,
            ClipboardEntryAction.EDIT,
            ClipboardEntryAction.UNPIN,
            ClipboardEntryAction.ADD_TO_TODOS,
            ClipboardEntryAction.COPY,
            ClipboardEntryAction.DELETE,
        ).inOrder()
        // Unpin always applies: a row is only in this tab when the tab is enabled.
        assertThat(plan(ClipboardTab.PINNED, pinnedEnabled = false))
            .contains(ClipboardEntryAction.UNPIN)
    }

    @Test
    fun theTodoSheetOffersNoTodoActionOfItsOwn() {
        // `todo_entry` in the Todos tab REMOVES the row, and the row has no add-to-todos button —
        // so offering "Add to Todos" here would delete the clip the user held.
        assertThat(plan(ClipboardTab.TODOS)).containsExactly(
            ClipboardEntryAction.PASTE,
            ClipboardEntryAction.SHOW_ALL,
            ClipboardEntryAction.EDIT,
            ClipboardEntryAction.COPY,
            ClipboardEntryAction.DELETE,
        ).inOrder()
        assertThat(plan(ClipboardTab.TODOS)).doesNotContain(ClipboardEntryAction.ADD_TO_TODOS)
    }

    @Test
    fun mediaClipsLoseEditAndCopyButNeverShowAllOrDelete() {
        val media = plan(ClipboardTab.HISTORY, isMedia = true)
        assertThat(media).doesNotContain(ClipboardEntryAction.EDIT)
        assertThat(media).doesNotContain(ClipboardEntryAction.COPY)
        assertThat(media).containsAtLeast(
            ClipboardEntryAction.PASTE,
            ClipboardEntryAction.SHOW_ALL,
            ClipboardEntryAction.PIN,
            ClipboardEntryAction.DELETE,
        )
    }

    @Test
    fun pasteIsAlwaysFirstAndDeleteAlwaysLast() {
        for (tab in ClipboardTab.values()) {
            for (media in listOf(true, false)) {
                for (pinned in listOf(true, false)) {
                    for (todos in listOf(true, false)) {
                        val actions = ClipboardEntryMenu.actionsFor(tab, media, pinned, todos)
                        assertThat(actions.first()).isEqualTo(ClipboardEntryAction.PASTE)
                        assertThat(actions.last()).isEqualTo(ClipboardEntryAction.DELETE)
                        assertThat(actions.toSet().size).isEqualTo(actions.size)
                    }
                }
            }
        }
    }

    /**
     * The view must render this plan rather than keeping its own copy of the rules, and the
     * partial-paste offers must stay inside the Paste branch — they are content-derived (one offer
     * per detected section) and belong immediately after Paste, where the 2026-12-17 feature put
     * them.
     */
    @Test
    fun theSheetRendersThePlanAndKeepsPartialOffersAfterPaste() {
        val source = File(
            "src/main/kotlin/tribixbite/cleverkeys/clipboard/ClipboardHistoryView.kt"
        ).readText()
        assertThat(source).contains("ClipboardEntryMenu.actionsFor(")
        val pasteBranch = source
            .substringAfter("ClipboardEntryAction.PASTE -> {")
            .substringBefore("ClipboardEntryAction.SHOW_ALL ->")
        assertThat(pasteBranch).contains("R.string.clipboard_action_paste_part")
        assertThat(pasteBranch).contains("R.string.clipboard_action_paste")
        // One place decides the tab's actions: the sheet must not gate a pin itself any more.
        assertThat(source).doesNotContain("ClipboardTab.HISTORY -> offer(R.string.clipboard_action_pin)")
    }
}
