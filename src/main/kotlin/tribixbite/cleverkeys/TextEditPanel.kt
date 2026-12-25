package tribixbite.cleverkeys

/**
 * Pure policy for the dedicated Text Editing D-pad pane opened from the Tools panel.
 *
 * Mirrors Gboard's Text Editing surface: a 3×3 directional pad around a central **Select** toggle,
 * paired with a bottom action bar (Cut / Copy / Paste / Backspace). Pure Kotlin with no Android
 * imports so every movement, selection and repeat rule is testable on the plain JVM.
 */
object TextEditPanel {

    /** One command button on the Text Editing pane. */
    enum class Action {
        UP,
        DOWN,
        LEFT,
        RIGHT,
        LINE_START,
        LINE_END,
        UNDO,
        SELECT_ALL,
        CUT,
        COPY,
        PASTE,
        BACKSPACE,
    }

    /** What occupies a cell in the 3×3 D-pad grid. */
    sealed class Cell {
        data class Command(val action: Action) : Cell()
        object SelectToggle : Cell()
    }

    /** The 3×3 grid rows, top to bottom, left to right. */
    val GRID_ROWS: List<List<Cell>> = listOf(
        listOf(
            Cell.Command(Action.UNDO),
            Cell.Command(Action.UP),
            Cell.Command(Action.SELECT_ALL),
        ),
        listOf(
            Cell.Command(Action.LEFT),
            Cell.SelectToggle,
            Cell.Command(Action.RIGHT),
        ),
        listOf(
            Cell.Command(Action.LINE_START),
            Cell.Command(Action.DOWN),
            Cell.Command(Action.LINE_END),
        ),
    )

    /** Bottom quick-action strip under the D-pad. */
    val BOTTOM_ACTIONS: List<Action> = listOf(
        Action.CUT,
        Action.COPY,
        Action.PASTE,
        Action.BACKSPACE,
    )

    /** Cursor movement actions that extend selection when **Select** mode is active. */
    fun isMovement(action: Action): Boolean = when (action) {
        Action.UP, Action.DOWN, Action.LEFT, Action.RIGHT, Action.LINE_START, Action.LINE_END -> true
        Action.UNDO, Action.SELECT_ALL, Action.CUT, Action.COPY, Action.PASTE, Action.BACKSPACE -> false
    }

    /** Whether dispatching [action] with [selecting] enabled should hold Shift. */
    fun extendsSelection(action: Action, selecting: Boolean): Boolean =
        selecting && isMovement(action)

    /** Actions that repeat continuously while held down. */
    fun repeatsOnHold(action: Action): Boolean = when (action) {
        Action.UP, Action.DOWN, Action.LEFT, Action.RIGHT, Action.BACKSPACE -> true
        Action.LINE_START, Action.LINE_END, Action.UNDO, Action.SELECT_ALL,
        Action.CUT, Action.COPY, Action.PASTE -> false
    }

    /** Initial delay before a held arrow or backspace begins repeating. */
    const val REPEAT_DELAY_MS = 400L

    /** Interval between repeated dispatches while an arrow or backspace is held. */
    const val REPEAT_INTERVAL_MS = 55L
}
