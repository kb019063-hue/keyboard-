package tribixbite.cleverkeys.swipe

import android.content.Context
import io.mockk.every
import io.mockk.mockk
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** The swipe engines keep a language's contractions until its installed pack changes. */
class LanguagePackStampTest {

    @get:Rule val folder = TemporaryFolder()

    @Test
    fun `importing, replacing and deleting a pack each change the stamp`() {
        val context = mockk<Context>()
        every { context.filesDir } returns folder.root
        val dictionary = File(folder.root, "langpacks/fr/dictionary.bin")

        val none = LanguagePackStamp.of(context, "fr")
        assertEquals(none, LanguagePackStamp.of(context, "fr"))

        dictionary.parentFile!!.mkdirs()
        dictionary.writeBytes(ByteArray(10))
        dictionary.setLastModified(1_000_000L)
        val first = LanguagePackStamp.of(context, "fr")
        assertNotEquals(none, first)

        dictionary.setLastModified(2_000_000L)
        assertNotEquals("same size, newer file", first, LanguagePackStamp.of(context, "fr"))

        dictionary.delete()
        assertEquals(none, LanguagePackStamp.of(context, "fr"))
        assertNotEquals(none, LanguagePackStamp.of(context, "de"))
    }
}
