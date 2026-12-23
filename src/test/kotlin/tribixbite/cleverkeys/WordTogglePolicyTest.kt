package tribixbite.cleverkeys

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import java.io.File
import org.junit.Test

/**
 * The User tab's enable switch used to delete the word (audit 2026-12-17).
 *
 * `UserDictionarySource.toggleWord(word, enabled = false)` removes the word from
 * `UserDictionary.Words`: Android's user dictionary has no disabled state, and `WordPredictor`
 * lets user-added words override the disabled set on purpose (Issue #72), so there is nothing to
 * write instead. But the row rendered a plain switch, and the delete happened on the tap — no
 * confirmation, no undo, and the word was gone before the row could show it off. The delete
 * button on the Custom tab, for the same destruction, asks with
 * `dict_delete_word_title` / `dict_delete_word_message`.
 *
 * [WordTogglePolicy] makes that meaning explicit and this test pins both halves: the table, and
 * the fact that the fragment routes through it (a table nothing calls would fix nothing).
 *
 * Runs with the project root as CWD (the repository's drift-test convention).
 */
class WordTogglePolicyTest {

    private fun read(path: String): String {
        val file = File(path)
        check(file.exists()) { "${file.path} not found — drift test must run with project root as CWD." }
        return file.readText()
    }

    /** Off on the User tab is a delete, so it must go through the confirmation. */
    @Test
    fun switchingAUserWordOffIsADeleteThatNeedsConfirming() {
        assertThat(WordTogglePolicy.actionFor(isUserTab = true, turningOn = false))
            .isEqualTo(WordSwitchAction.DELETE_AFTER_CONFIRMATION)
    }

    /** There is no flag to set for a user word, so "on" writes nothing and deletes nothing. */
    @Test
    fun switchingAUserWordOnDoesNothing() {
        assertThat(WordTogglePolicy.actionFor(isUserTab = true, turningOn = true))
            .isEqualTo(WordSwitchAction.NOTHING)
    }

    /** Active and Disabled keep the reversible flag in both directions. */
    @Test
    fun theOtherTabsToggleInBothDirections() {
        for (turningOn in listOf(true, false)) {
            assertWithMessage("turningOn=$turningOn on a non-user tab must stay a reversible toggle")
                .that(WordTogglePolicy.actionFor(isUserTab = false, turningOn = turningOn))
                .isEqualTo(WordSwitchAction.TOGGLE)
        }
    }

    /**
     * The wiring: the fragment must consult the table and must not reach `dataSource.toggleWord`
     * with the User tab's "off". The `UserDictionarySource` half is pinned too, because it is the
     * reason the confirmation exists — if that ever becomes a real disable, this test should fail
     * and be revisited rather than silently keep an extra dialog.
     */
    @Test
    fun theFragmentRoutesTheUserTabsSwitchThroughThePolicy() {
        val fragment = read("src/main/kotlin/tribixbite/cleverkeys/WordListFragment.kt")
        assertThat(fragment).contains("WordTogglePolicy.actionFor(")
        val toggleBody = fragment
            .substringAfter("private fun toggleWord(")
            .substringBefore("private fun deleteWord(")
        assertWithMessage("the User tab's switch no longer routes through the confirmation")
            .that(toggleBody).contains("WordSwitchAction.DELETE_AFTER_CONFIRMATION")
        assertWithMessage("the confirmation branch must call the shared deleteWord dialog")
            .that(toggleBody).contains("deleteWord(")

        val source = read("src/main/kotlin/tribixbite/cleverkeys/DictionaryDataSource.kt")
        val userSource = source
            .substringAfter("class UserDictionarySource(")
            .substringBefore("companion object")
        assertWithMessage(
            "UserDictionarySource.toggleWord no longer deletes — the User tab's switch may now be " +
                "a real disable, so WordTogglePolicy and this test must be revisited"
        ).that(userSource).contains("if (!enabled) deleteWord(word)")
    }
}
