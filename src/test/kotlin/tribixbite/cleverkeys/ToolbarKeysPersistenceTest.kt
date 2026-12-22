package tribixbite.cleverkeys

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import org.junit.Test

/**
 * The toolbar's stored value has to survive the round trip the settings screen performs on every
 * edit: `Config.toolbar_keys` → `ToolbarConfig.parse` → the button list → `serialize` → back into
 * the preference → `KeyboardToolbar.applyFromConfig` parses it again.
 *
 * Two ways it did not, both found 2026-12-17:
 *
 * 1. **The toolbar could not be emptied.** `ToolbarSection`'s remove button stores the remaining
 *    list, so removing the last button stored `""`. `parse("")` treats a blank value as "never
 *    configured" and returns `DEFAULT_KEYS` — so the keyboard rebuilt the default seven buttons
 *    while the settings screen, holding the list it had just saved, showed its "no buttons yet"
 *    text. `KeyboardToolbar.applyFromConfig` already handles an empty list (it hides the row), and
 *    the empty-state string is used nowhere else, so "no buttons" was meant to be reachable. It
 *    now has a stored form of its own, [ToolbarConfig.NO_KEYS].
 * 2. **The picker offered a button that can never appear.** It listed
 *    `CommandRegistry.ALL_COMMANDS`, which contains the `removed` placeholder; `parse` drops that
 *    placeholder, so picking "Removed" closed the sheet having added nothing.
 *
 * These tests are the contract between the two: anything the screen can write, `parse` reads back
 * unchanged, and anything the picker offers, `parse` accepts.
 */
class ToolbarKeysPersistenceTest {

    /**
     * Removing every row must leave zero rows. The stored value cannot be the empty string: that
     * already means "absent", and answering "absent" with the default seven is how the buttons
     * came back.
     */
    @Test
    fun emptyingTheToolbarStaysEmpty() {
        val stored = ToolbarConfig.serialize(emptyList<String>())
        assertWithMessage(
            "an empty button list serialized to \"$stored\", the value parse() reads as " +
                "\"never configured\" and answers with the default buttons"
        ).that(stored).isNotEmpty()
        assertWithMessage("the toolbar cannot be emptied: parse() handed the defaults back")
            .that(ToolbarConfig.parse(stored)).isEmpty()
    }

    /** An install that never touched the toolbar — every upgrade — keeps the default buttons. */
    @Test
    fun anUnsetPreferenceStillMeansTheDefaultButtons() {
        for (raw in listOf(null, "", "   ", "\n")) {
            assertWithMessage("absent/blank preference $raw must mean the defaults, not a hidden row")
                .that(ToolbarConfig.parse(raw)).isEqualTo(ToolbarConfig.DEFAULT_KEYS)
        }
    }

    /** A value whose every token is unknown is still "unreadable", not "empty on purpose". */
    @Test
    fun aCorruptValueStillFallsBackToTheDefaults() {
        assertThat(ToolbarConfig.parse("not_a_command,,unknown")).isEqualTo(ToolbarConfig.DEFAULT_KEYS)
    }

    /**
     * The picker may not offer what `parse` refuses, or the user picks a button and nothing
     * appears. This is the assertion that would have caught `removed` being listed.
     */
    @Test
    fun everyButtonThePickerOffersSurvivesParse() {
        val offered = ToolbarConfig.availableKeys()
        assertThat(offered).isNotEmpty()
        assertThat(offered).containsNoDuplicates()
        val dead = offered.filter { name -> ToolbarConfig.parse(name) != listOf(name) }
        assertWithMessage("the picker offers buttons parse() rejects, so picking one adds nothing: $dead")
            .that(dead).isEmpty()
    }

    /**
     * `removed` is a valid short-swipe slot value (it means "blank this slot") but never a button,
     * and [ToolbarConfig.NO_KEYS] must not collide with any command name.
     */
    @Test
    fun theRemovedPlaceholderAndTheEmptyMarkerAreNotButtons() {
        assertThat(ToolbarConfig.availableKeys()).doesNotContain("removed")
        assertThat(ToolbarConfig.availableKeys()).doesNotContain(ToolbarConfig.NO_KEYS)
        assertThat(ToolbarConfig.parse("undo,removed,undo"))
            .containsExactly("undo").inOrder()
    }

    /** Order is the user's arrangement; duplicates are not representable in the row. */
    @Test
    fun aRoundTripKeepsOrderAndDropsDuplicates() {
        val keys = listOf("undo", "config", "undo", "voice_typing")
        assertThat(ToolbarConfig.parse(ToolbarConfig.serialize(keys)))
            .containsExactly("undo", "config", "voice_typing").inOrder()
    }
}
