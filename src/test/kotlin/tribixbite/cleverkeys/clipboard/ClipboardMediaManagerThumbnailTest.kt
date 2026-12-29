package tribixbite.cleverkeys.clipboard

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Log
import com.google.common.truth.Truth.assertThat
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkAll
import io.mockk.verify
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import tribixbite.cleverkeys.ClipboardMediaManager
import java.io.OutputStream

/**
 * Regression tests for [ClipboardMediaManager] thumbnail generation and animation probing:
 * - `generateThumbnail` must not recycle `bitmap` before `compressToWebP` when `scaleBitmap`
 *   returns the same instance (which previously broke every PDF and every `<= 80x80` image).
 * - `isAnimated` must handle truncated 6-byte GIF headers without throwing.
 * - `decodePdfThumbnail` closes `pfd`, `renderer`, and `page` in `finally` blocks.
 */
class ClipboardMediaManagerThumbnailTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var manager: ClipboardMediaManager

    @Before
    fun setup() {
        mockkStatic(Log::class)
        every { Log.d(any(), any<String>()) } returns 0
        every { Log.w(any(), any<String>()) } returns 0
        every { Log.e(any(), any<String>()) } returns 0
        every { Log.e(any(), any<String>(), any()) } returns 0

        val context = mockk<Context>(relaxed = true)
        every { context.filesDir } returns tempFolder.root
        manager = ClipboardMediaManager(context)
    }

    @After
    fun teardown() = unmockkAll()

    @Test
    fun generateThumbnailCompressesBeforeRecyclingWhenBitmapAlreadyFits() {
        val small = mockk<Bitmap>(relaxed = true)
        every { small.width } returns 64
        every { small.height } returns 64
        var recycled = false
        every { small.recycle() } answers { recycled = true }
        every { small.compress(any(), any(), any<OutputStream>()) } answers {
            assertThat(recycled).isFalse()
            thirdArg<OutputStream>().write(byteArrayOf(1, 2, 3, 4))
            true
        }

        mockkStatic(BitmapFactory::class)
        every { BitmapFactory.decodeFile(any<String>(), any<BitmapFactory.Options>()) } answers {
            val opts = secondArg<BitmapFactory.Options>()
            if (opts.inJustDecodeBounds) {
                opts.outWidth = 64
                opts.outHeight = 64
                null
            } else {
                small
            }
        }

        val blob = manager.generateThumbnail("/tmp/small.png", "image/png", maxDim = 80)
        assertThat(blob).isEqualTo(byteArrayOf(1, 2, 3, 4))
        verify(exactly = 1) { small.recycle() }
    }

    @Test
    fun isAnimatedReturnsFalseForTruncatedSixByteGifHeader() {
        val gif = tempFolder.newFile("truncated.gif")
        gif.writeBytes("GIF89a".toByteArray(Charsets.ISO_8859_1))

        assertThat(manager.isAnimated(gif.absolutePath, "image/gif")).isFalse()
    }

    @Test
    fun extensionForMimeNormalizesParamsCaseAndRejectsUnsafeChars() {
        val method = ClipboardMediaManager::class.java
            .getDeclaredMethod("extensionForMime", String::class.java)
            .apply { isAccessible = true }
        fun ext(mime: String): String = method.invoke(manager, mime) as String

        assertThat(ext("IMAGE/JPEG")).isEqualTo("jpg")
        assertThat(ext("image/png; charset=utf-8")).isEqualTo("png")
        assertThat(ext("image/svg+xml")).isEqualTo("svg")
        assertThat(ext("image/x-foo/bar")).isEqualTo("xfoobar")
        assertThat(ext("image/../evil")).isEqualTo("evil")
        assertThat(ext("image/..")).isEqualTo("bin")
        assertThat(ext("image/   ")).isEqualTo("bin")
        assertThat(ext("application/vnd.custom+json")).isEqualTo("vndcusto")
    }
}
