package tribixbite.cleverkeys

import com.google.common.truth.Truth.assertWithMessage
import org.junit.Test
import java.io.File

/**
 * Mirrors [FontsPanelA11yDriftTest] for the code-built [TextEditPanelView]: header controls carry
 * localized labels, theme changes rebuild the cached panel, hold-to-repeat stops on detach, and
 * touch-dispatched repeating keys do not double-fire in `onClick`.
 */
class TextEditPanelA11yDriftTest {

    private val viewSource by lazy { File(VIEW).readText() }

    @Test
    fun `back and close buttons announce localized labels`() {
        val backBlock = blockFor("val backWrapper = FrameLayout(context).apply {")
        val closeBlock = blockFor("val closeWrapper = FrameLayout(context).apply {")

        assertWithMessage("back button must carry a localized contentDescription")
            .that(LOCALIZED_LABEL.containsMatchIn(backBlock)).isTrue()
        assertWithMessage("close button must carry a localized contentDescription")
            .that(LOCALIZED_LABEL.containsMatchIn(closeBlock)).isTrue()
    }

    @Test
    fun `text edit panel built for another theme is rebuilt, not reused`() {
        val receiver = File("src/main/kotlin/tribixbite/cleverkeys/KeyboardReceiver.kt").readText()
        val open = receiver.substringAfter("private fun showTextEditPanel(")
            .substringBefore("container.removeAllViews()")

        assertWithMessage("showTextEditPanel must check the keyboard's current theme")
            .that(open).contains("val theme = keyboardView.getTheme()")
        assertWithMessage("kept textEditPanel is reused only when built for that theme")
            .that(open).contains("(textEditPanel as? TextEditPanelView)?.takeIf { it.isBuiltFor(theme) }")
        assertWithMessage("replacement TextEditPanelView must receive the current theme")
            .that(open).contains("TextEditPanelView(context, theme)")
        assertWithMessage("identity check must compare Theme instances")
            .that(viewSource).contains("fun isBuiltFor(candidate: Theme?): Boolean = theme === candidate")
    }

    @Test
    fun `repeat runnable stops on detach and resets selection mode on bind`() {
        val detach = viewSource.substringAfter("override fun onDetachedFromWindow()")
            .substringBefore("\n    }")
        assertWithMessage("onDetachedFromWindow must stop active repeat callbacks")
            .that(detach).contains("stopRepeat()")

        val bind = viewSource.substringAfter("fun bind(")
            .substringBefore("\n    }")
        assertWithMessage("bind must reset transient selection mode on every open")
            .that(bind).contains("setSelecting(false)")

        assertWithMessage("repeating touch handler must guard onClick against double-dispatch")
            .that(viewSource).contains("var dispatchedByTouch = false")
    }

    private fun blockFor(anchor: String): String {
        val start = viewSource.indexOf(anchor)
        assertWithMessage("could not find '$anchor'").that(start).isAtLeast(0)
        val end = viewSource.indexOf("\n        }", start)
        assertWithMessage("could not delimit block '$anchor'").that(end).isGreaterThan(start)
        return viewSource.substring(start, end)
    }

    private companion object {
        const val VIEW = "src/main/kotlin/tribixbite/cleverkeys/TextEditPanelView.kt"
        val LOCALIZED_LABEL = Regex(
            """contentDescription\s*=\s*context\.getString\(R\.string\.[a-z0-9_]+\)"""
        )
    }
}
