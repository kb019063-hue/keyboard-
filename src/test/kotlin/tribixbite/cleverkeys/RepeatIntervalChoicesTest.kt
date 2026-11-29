package tribixbite.cleverkeys

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import org.junit.Test

/**
 * The repeat-interval ladder (2026-11-28).
 *
 * The owner asked for the space between repeated keystrokes to be choosable — "50ms, or 35, 45" —
 * after being told the shipped value was 25 ms. It was already a setting, a 25..200 ms slider in
 * 5 ms steps, which is exactly why he had not found it: a slider shows one number and no landmarks.
 * [RepeatIntervalChoices] is the short ladder the settings screen now offers.
 *
 * What must hold: the numbers he named are on it; a value chosen on the old slider survives an
 * upgrade instead of being rounded to something else; and nothing can offer an interval the config
 * reader would clamp away.
 */
class RepeatIntervalChoicesTest {

    @Test
    fun theNumbersTheOwnerAskedForAreOnTheLadder() {
        assertThat(RepeatIntervalChoices.LADDER).containsAtLeast(25, 35, 45, 50)
    }

    @Test
    fun theLadderIsItsOwnDisplayOrderAndStaysInsideTheSharedRange() {
        val ladder = RepeatIntervalChoices.LADDER
        assertWithMessage("a ladder that is not ascending would show 100 above 25")
            .that(ladder).isInOrder()
        assertWithMessage("every offered interval must survive Config's clamp")
            .that(ladder.all { it in SettingsRanges.LONGPRESS_INTERVAL }).isTrue()
        assertWithMessage("the default (25 ms) must be offered")
            .that(ladder.first()).isEqualTo(Defaults.LONGPRESS_INTERVAL)
    }

    @Test
    fun aValueStoredOffTheLadderKeepsItsOwnRow() {
        // Chosen on the old slider, which allowed any multiple of 5: 60 must not silently become
        // 50 or 75 when the user next opens the screen.
        val options = RepeatIntervalChoices.optionsFor(60)
        assertWithMessage("the stored value stays selectable").that(options).contains(60)
        assertThat(options).isInOrder()
        assertThat(options).containsAtLeast(25, 35, 45, 50)
    }

    @Test
    fun aValueOutsideTheRangeIsNotAddedBackIn() {
        assertThat(RepeatIntervalChoices.optionsFor(5)).isEqualTo(RepeatIntervalChoices.LADDER)
        assertThat(RepeatIntervalChoices.optionsFor(1000)).isEqualTo(RepeatIntervalChoices.LADDER)
    }

    @Test
    fun theSelectedRowIsTheStoredValue() {
        val options = RepeatIntervalChoices.optionsFor(45)
        assertThat(RepeatIntervalChoices.indexOf(45, options)).isEqualTo(2)
        assertWithMessage("an absent value must not select row -1 (an invalid index)")
            .that(RepeatIntervalChoices.indexOf(60, options)).isEqualTo(0)
    }

    @Test
    fun theLabelsSayWhichNumbersMatter() {
        assertWithMessage("Gboard's own interval must be recognisable")
            .that(RepeatIntervalChoices.label(50)).contains("Gboard")
        assertWithMessage("the default must be recognisable")
            .that(RepeatIntervalChoices.label(25)).contains("fastest")
        assertWithMessage("a middle value stays bare so the list does not shout")
            .that(RepeatIntervalChoices.label(45)).isEqualTo("45 ms")
    }
}
