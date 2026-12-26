package tribixbite.cleverkeys

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import org.junit.Test
import java.io.File
import java.util.Locale

/**
 * Hex colour text that has to survive being read back (round 20).
 *
 * `String.format("#%08X", argb)` formats with the default locale, and Java's `Formatter` writes
 * integer conversions in that locale's own digits: on a Persian, Arabic, Bengali, Devanagari or
 * Nepali device `0x80FF0088` comes out as `#۸۰FF۰۰۸۸`. The custom-theme colour field put that in
 * the box and its own pattern (`#[0-9A-Fa-f]{6,8}`) refused it, so the hex input could be opened
 * but never used, and the colour list showed a value nobody can read. Persian is one of the 23
 * locales this app ships.
 */
class ColorHexTest {

    @Test
    fun `hex text is the same in every locale`() {
        val previous = Locale.getDefault()
        try {
            for (tag in listOf("fa", "ar-EG", "bn", "hi-IN", "ne-NP", "de-CH", "tr-TR", "en-US")) {
                Locale.setDefault(Locale.forLanguageTag(tag))
                assertWithMessage("alpha form under the device locale '%s'", tag)
                    .that(ColorHex.format(0x80FF0088.toInt(), withAlpha = true))
                    .isEqualTo("#80FF0088")
                assertWithMessage("rgb form under the device locale '%s'", tag)
                    .that(ColorHex.formatRgb(0xFF8800AA.toInt()))
                    .isEqualTo("#8800AA")
            }
        } finally {
            Locale.setDefault(previous)
        }
    }

    @Test
    fun `every value is zero padded to six or eight digits`() {
        assertThat(ColorHex.formatRgb(0xFF000000.toInt())).isEqualTo("#000000")
        assertThat(ColorHex.formatRgb(0xFFFFFFFF.toInt())).isEqualTo("#FFFFFF")
        assertThat(ColorHex.format(0x0000000F, withAlpha = true)).isEqualTo("#0000000F")
    }

    @Test
    fun `what format writes, parse reads back`() {
        for (argb in listOf(0x80FF0088.toInt(), 0xFF112233.toInt(), 0x00000000, 0xFFFFFFFF.toInt())) {
            val text = ColorHex.format(argb, withAlpha = true)
            assertWithMessage("round trip of %s", text).that(ColorHex.parse(text)).isEqualTo(argb)
        }
    }

    @Test
    fun `the accepted spellings of a hex colour`() {
        val opaque = 0xFF8800AA.toInt()
        // Six digits are opaque, like CSS; '#' and case are optional.
        assertThat(ColorHex.parse("#8800AA")).isEqualTo(opaque)
        assertThat(ColorHex.parse("8800AA")).isEqualTo(opaque)
        assertThat(ColorHex.parse("#8800aa")).isEqualTo(opaque)
        assertThat(ColorHex.parse("  #8800AA  ")).isEqualTo(opaque)
        // Eight digits carry their own alpha.
        assertThat(ColorHex.parse("#808800AA")).isEqualTo(0x808800AA.toInt())
    }

    /** The keyboard itself types these digits when the device language uses them. */
    @Test
    fun `digits from the device language are understood`() {
        assertThat(ColorHex.parse("#۸۸۰۰AA")).isEqualTo(0xFF8800AA.toInt()) // Persian
        assertThat(ColorHex.parse("#٨٨٠٠AA")).isEqualTo(0xFF8800AA.toInt()) // Arabic-Indic
        assertThat(ColorHex.parse("#৮৮০০AA")).isEqualTo(0xFF8800AA.toInt()) // Bengali
        assertThat(ColorHex.parse("#８８００AA")).isEqualTo(0xFF8800AA.toInt()) // full width
    }

    @Test
    fun `anything else is not a colour`() {
        for (text in listOf(null, "", "#", "#12345", "#1234567", "#123456789", "#GGGGGG", "red", "#12 34 56")) {
            assertWithMessage("'%s' is not a hex colour", text).that(ColorHex.parse(text)).isNull()
        }
    }

    /**
     * The class is Compose code and cannot be driven here, so this pins that the screen uses the
     * locale-free helper (the pattern round 18 used for the dictionary search).
     */
    @Test
    fun `the theme screen writes and reads hex through the helper`() {
        val source = File("src/main/kotlin/tribixbite/cleverkeys/activities/ThemeSettingsActivity.kt")
        check(source.exists()) { "${source.path} not found — drift test must run with project root as CWD." }
        val text = source.readText()

        assertWithMessage("the colour list shows the helper's text")
            .that(text).contains("ColorHex.formatRgb(color.toArgb())")
        assertWithMessage("the colour editor's box is filled by the helper")
            .that(text).contains("ColorHex.format(currentColor.toArgb(), withAlpha = true)")
        assertWithMessage("and what is typed into it is read by the helper")
            .that(text).contains("ColorHex.parse(newText)")
        assertWithMessage("nothing formats a hex colour with the default locale any more")
            .that(text).doesNotContain("String.format(\"#%0")
    }
}
