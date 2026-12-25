package tribixbite.cleverkeys

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pure JVM policy tests for [TextEditPanel]. */
class TextEditPanelTest {

    @Test
    fun `grid is a balanced 3x3 D-pad with SelectToggle in the center`() {
        assertEquals(3, TextEditPanel.GRID_ROWS.size)
        assertTrue(TextEditPanel.GRID_ROWS.all { it.size == 3 })
        assertEquals(TextEditPanel.Cell.SelectToggle, TextEditPanel.GRID_ROWS[1][1])
        assertEquals(
            TextEditPanel.Cell.Command(TextEditPanel.Action.UP),
            TextEditPanel.GRID_ROWS[0][1]
        )
        assertEquals(
            TextEditPanel.Cell.Command(TextEditPanel.Action.LEFT),
            TextEditPanel.GRID_ROWS[1][0]
        )
        assertEquals(
            TextEditPanel.Cell.Command(TextEditPanel.Action.RIGHT),
            TextEditPanel.GRID_ROWS[1][2]
        )
        assertEquals(
            TextEditPanel.Cell.Command(TextEditPanel.Action.DOWN),
            TextEditPanel.GRID_ROWS[2][1]
        )
    }

    @Test
    fun `bottom bar holds Cut, Copy, Paste and Backspace`() {
        assertEquals(
            listOf(
                TextEditPanel.Action.CUT,
                TextEditPanel.Action.COPY,
                TextEditPanel.Action.PASTE,
                TextEditPanel.Action.BACKSPACE,
            ),
            TextEditPanel.BOTTOM_ACTIONS
        )
    }

    @Test
    fun `every action appears exactly once across the grid and bottom bar`() {
        val gridActions = TextEditPanel.GRID_ROWS.flatten()
            .filterIsInstance<TextEditPanel.Cell.Command>()
            .map { it.action }
        val allPlaced = gridActions + TextEditPanel.BOTTOM_ACTIONS
        assertEquals(TextEditPanel.Action.values().toSet(), allPlaced.toSet())
        assertEquals(allPlaced.size, allPlaced.toSet().size)
    }

    @Test
    fun `only movement actions extend selection when Select mode is active`() {
        val movement = setOf(
            TextEditPanel.Action.UP,
            TextEditPanel.Action.DOWN,
            TextEditPanel.Action.LEFT,
            TextEditPanel.Action.RIGHT,
            TextEditPanel.Action.LINE_START,
            TextEditPanel.Action.LINE_END,
        )
        for (action in TextEditPanel.Action.values()) {
            assertEquals("$action isMovement", action in movement, TextEditPanel.isMovement(action))
            assertFalse("$action selecting=false", TextEditPanel.extendsSelection(action, selecting = false))
            assertEquals(
                "$action selecting=true",
                action in movement,
                TextEditPanel.extendsSelection(action, selecting = true)
            )
        }
    }

    @Test
    fun `only arrows and backspace repeat while held`() {
        val repeating = setOf(
            TextEditPanel.Action.UP,
            TextEditPanel.Action.DOWN,
            TextEditPanel.Action.LEFT,
            TextEditPanel.Action.RIGHT,
            TextEditPanel.Action.BACKSPACE,
        )
        for (action in TextEditPanel.Action.values()) {
            assertEquals("$action repeatsOnHold", action in repeating, TextEditPanel.repeatsOnHold(action))
        }
        assertTrue(TextEditPanel.REPEAT_DELAY_MS > TextEditPanel.REPEAT_INTERVAL_MS)
        assertTrue(TextEditPanel.REPEAT_INTERVAL_MS > 0L)
    }
}
