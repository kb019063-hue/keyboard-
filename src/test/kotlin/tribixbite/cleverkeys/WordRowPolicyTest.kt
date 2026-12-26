package tribixbite.cleverkeys

import com.google.common.truth.Truth.assertWithMessage
import org.junit.Test
import java.io.File

/**
 * Round 23 (2026-12-22): the Dictionary Manager binds the row the framework asked for, and a
 * position that does not name a word shows nothing instead of crashing.
 *
 * The bug: both adapters bound from `holder.bindingAdapterPosition` instead of the `position`
 * argument. That value is `NO_POSITION` before a holder is attached, and is the holder's
 * *remembered* position after a `notifyDataSetChanged()` — which `setWords` calls on purpose,
 * because diffing 50,000 words took ~19 seconds. The toggle adapter then indexed the list with it
 * unguarded (`currentList[adapterPosition]`), so filtering 50k words down to a few while a layout
 * pass was in flight could throw `IndexOutOfBoundsException` in the screen the user opened to
 * manage their words. The editable adapter had a bounds check, which is why only one of them was
 * exposed — and why the rule belongs in one tested place ([WordRowPolicy]) rather than in two.
 */
class WordRowPolicyTest {

    private fun words(n: Int) = (0 until n).map { DictionaryWord("word$it", 100 - it, WordSource.CUSTOM) }

    @Test
    fun everyRowInRangeShowsItsWord() {
        val list = words(3)
        for (row in 0..2) {
            assertWithMessage("row $row")
                .that(WordRowPolicy.wordAt(list, row)).isEqualTo(list[row])
        }
    }

    @Test
    fun aRowPastTheEndShowsNothing() {
        val list = words(3)
        for (row in listOf(3, 4, 100)) {
            assertWithMessage("row $row is past the end of 3 words")
                .that(WordRowPolicy.wordAt(list, row)).isNull()
        }
    }

    @Test
    fun noPositionAndOtherNegativesShowNothing() {
        val list = words(3)
        // RecyclerView.NO_POSITION is -1; that is what an unattached holder reports.
        for (row in listOf(-1, -2, Int.MIN_VALUE)) {
            assertWithMessage("row $row")
                .that(WordRowPolicy.wordAt(list, row)).isNull()
        }
    }

    @Test
    fun aStalePositionFromTheLargerListIsNotACrash() {
        // The reported case: 5,000 words on screen, the filter narrows it to 3, a holder still
        // remembers row 4,999 and is bound — an IndexOutOfBoundsException before the fix.
        val before = words(5000)
        val after = words(3)
        assertWithMessage("the old list still answers at 4,999").that(before[4999]).isNotNull()
        assertWithMessage("the narrowed list answers for that row with nothing, not a throw")
            .that(WordRowPolicy.wordAt(after, 4999)).isNull()
    }

    @Test
    fun anEmptyListBindsNothing() {
        for (row in listOf(-1, 0, 1, 7)) {
            assertWithMessage("row $row of an empty list")
                .that(WordRowPolicy.wordAt(emptyList(), row)).isNull()
        }
    }

    @Test
    fun theEditableListReservesRowZeroForTheAddButton() {
        val list = words(2)
        assertWithMessage("row 0 is the \"+ Add word\" button, not a word")
            .that(WordRowPolicy.wordForEditableRow(list, 0)).isNull()
        assertWithMessage("row 1 is the first word")
            .that(WordRowPolicy.wordForEditableRow(list, 1)).isEqualTo(list[0])
        assertWithMessage("row 2 is the second word")
            .that(WordRowPolicy.wordForEditableRow(list, 2)).isEqualTo(list[1])
        assertWithMessage("row 3 is past the end")
            .that(WordRowPolicy.wordForEditableRow(list, 3)).isNull()
        assertWithMessage("NO_POSITION in the editable list is not the button row")
            .that(WordRowPolicy.wordForEditableRow(list, -1)).isNull()
    }

    @Test
    fun theEditableListWithNoWordsStillHasItsButtonRow() {
        assertWithMessage("the button row is never a word")
            .that(WordRowPolicy.wordForEditableRow(emptyList(), 0)).isNull()
        assertWithMessage("and nothing else in an empty list binds")
            .that(WordRowPolicy.wordForEditableRow(emptyList(), 1)).isNull()
    }

    @Test
    fun bothAdaptersBindThePositionTheyWereGiven() {
        val src = File("src/main/kotlin/tribixbite/cleverkeys/WordListAdapter.kt").readText()
        assertWithMessage("no adapter reads the holder's remembered position while binding")
            .that(src.contains("bindingAdapterPosition")).isFalse()
        assertWithMessage("the toggle adapter goes through the policy")
            .that(src).contains("WordRowPolicy.wordAt(currentList, position)")
        assertWithMessage("the editable adapter goes through the policy")
            .that(src).contains("WordRowPolicy.wordForEditableRow(currentList, position)")
        assertWithMessage("neither indexes the list directly any more")
            .that(src.contains("currentList[")).isFalse()
    }
}
