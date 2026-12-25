package tribixbite.cleverkeys

import com.google.common.truth.Truth.assertWithMessage
import org.junit.Test
import java.io.File

/**
 * Mirrors [MoreToolsPanelA11yDriftTest] for the code-built [FontsPanelView]: both header icon
 * buttons must announce localized labels, and theme changes must rebuild the kept panel instead
 * of reusing stale colours.
 */
class FontsPanelA11yDriftTest {

    private val viewSource by lazy { File(VIEW).readText() }

    @Test
    fun `back and close buttons announce localized labels`() {
        val backBlock = blockFor("val backWrapper = FrameLayout(context).apply {")
        val closeBlock = blockFor("val wrapper = FrameLayout(context).apply {")

        assertWithMessage("back button must carry a localized contentDescription")
            .that(LOCALIZED_LABEL.containsMatchIn(backBlock)).isTrue()
        assertWithMessage("close button must carry a localized contentDescription")
            .that(LOCALIZED_LABEL.containsMatchIn(closeBlock)).isTrue()
    }

    @Test
    fun `fonts panel built for another theme is rebuilt, not reused`() {
        val receiver = File("src/main/kotlin/tribixbite/cleverkeys/KeyboardReceiver.kt").readText()
        val open = receiver.substringAfter("private fun showFontsPanel(")
            .substringBefore("container.removeAllViews()")

        assertWithMessage("showFontsPanel must check the keyboard's current theme")
            .that(open).contains("val theme = keyboardView.getTheme()")
        assertWithMessage("kept fontsPanel is reused only when built for that theme")
            .that(open).contains("(fontsPanel as? FontsPanelView)?.takeIf { it.isBuiltFor(theme) }")
        assertWithMessage("replacement FontsPanelView must receive the current theme")
            .that(open).contains("FontsPanelView(context, theme)")
        assertWithMessage("identity check must compare Theme instances")
            .that(viewSource).contains("fun isBuiltFor(candidate: Theme?): Boolean = theme === candidate")
    }

    private fun blockFor(anchor: String): String {
        val start = viewSource.indexOf(anchor)
        assertWithMessage("could not find '$anchor'").that(start).isAtLeast(0)
        val end = viewSource.indexOf("\n        }", start)
        assertWithMessage("could not delimit block '$anchor'").that(end).isGreaterThan(start)
        return viewSource.substring(start, end)
    }

    private companion object {
        const val VIEW = "src/main/kotlin/tribixbite/cleverkeys/FontsPanelView.kt"
        val LOCALIZED_LABEL = Regex(
            """contentDescription\s*=\s*context\.getString\(R\.string\.[a-z0-9_]+\)"""
        )
    }
}
