package tribixbite.cleverkeys

import android.content.ContentResolver
import android.net.Uri
import com.google.common.truth.Truth.assertThat
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.FileNotFoundException

/** [openForExport]: an export replaces the whole file, or it fails out loud. */
class ExportFileTest {

    private val uri: Uri = mockk()
    private val resolver: ContentResolver = mockk()

    @Test
    fun theOldFileIsTruncated() {
        val out = ByteArrayOutputStream()
        every { resolver.openOutputStream(uri, "wt") } returns out

        assertThat(resolver.openForExport(uri)).isSameInstanceAs(out)
        verify(exactly = 0) { resolver.openOutputStream(uri) }
    }

    @Test
    fun aProviderThatRefusesTheTruncatingModeIsWrittenPlainly() {
        for (refusal in listOf(FileNotFoundException(), IllegalArgumentException(), UnsupportedOperationException())) {
            val out = ByteArrayOutputStream()
            every { resolver.openOutputStream(uri, "wt") } throws refusal
            every { resolver.openOutputStream(uri) } returns out

            assertThat(resolver.openForExport(uri)).isSameInstanceAs(out)
        }
    }

    @Test
    fun aFileThatCannotBeOpenedIsAnError() {
        every { resolver.openOutputStream(uri, "wt") } returns null

        assertThrows(ClassifiedIoException::class.java) { resolver.openForExport(uri) }
    }

    @Test
    fun theFileTypeFollowsTheName() {
        assertThat(exportMimeType("settings.json")).isEqualTo("application/json")
        assertThat(exportMimeType("full-backup.ZIP")).isEqualTo("application/zip")
        assertThat(exportMimeType("full-backup.zip.ckenc")).isEqualTo("application/octet-stream")
        assertThat(exportMimeType("noextension")).isEqualTo("application/octet-stream")
    }
}
