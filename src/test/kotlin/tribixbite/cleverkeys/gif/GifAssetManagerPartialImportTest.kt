package tribixbite.cleverkeys.gif

import android.content.Context
import android.util.Log
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkAll
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import java.io.File
import tribixbite.cleverkeys.AtomicFileWrite

/**
 * Audit E-11 (2026-09-06) — a PARTIAL thumbnail copy must be visible to the caller.
 *
 * `importThumbnails` swallowed per-file copy failures (log-and-continue), returning only
 * the success count — so a disk-full ENOSPC partway through a big pack produced
 * `thumbCount = k > 0`, sailed past GifPackManager's ARC-038 `thumbCount == 0` rollback
 * gate, and the import returned Success with the remaining tiles blank and no
 * user-visible signal. The importer now returns [ThumbnailImportResult] (imported AND
 * failed counts) and GifPackManager rolls back whenever `failed > 0`.
 *
 * Real file IO against a temp tree (same tier as GifPackThumbnailValidationTest); the
 * failing copy is provoked by pre-creating the destination path as a NON-EMPTY DIRECTORY,
 * which `copyTo(overwrite = true)` cannot delete — the same catch branch ENOSPC lands in.
 *
 * RED (pre-fix): the failure was unrepresentable — importThumbnails returned Int (the
 * success count), so this contract did not compile; the pre-fix behavior it replaces
 * (partial import reported as plain success) is documented in the audit finding.
 */
class GifAssetManagerPartialImportTest {

    private val objenesis = org.objenesis.ObjenesisStd()

    private lateinit var root: File
    private lateinit var filesDir: File
    private lateinit var srcThumbs: File
    private lateinit var manager: GifAssetManager

    @Before
    fun setup() {
        mockkStatic(Log::class)
        every { Log.d(any(), any<String>()) } returns 0
        every { Log.i(any(), any<String>()) } returns 0
        every { Log.w(any(), any<String>()) } returns 0
        every { Log.e(any(), any<String>(), any()) } returns 0
        every { Log.e(any(), any<String>()) } returns 0

        root = createTempDir(prefix = "gif-partial-import")
        filesDir = File(root, "files").apply { mkdirs() }
        srcThumbs = File(root, "thumbs").apply { mkdirs() }

        val context = mockk<Context>()
        every { context.filesDir } returns filesDir

        // Private constructor + android-typed enclosing class: allocate and seed (the
        // KeyboardReceiverPaneHostTest idiom).
        manager = objenesis.newInstance(GifAssetManager::class.java)
        val ctxField = GifAssetManager::class.java.getDeclaredField("context")
        ctxField.isAccessible = true
        ctxField.set(manager, context)
    }

    @After
    fun teardown() {
        root.deleteRecursively()
        unmockkAll()
    }

    private fun srcThumb(id: Long) {
        File(srcThumbs, "%06d.webp".format(id)).writeBytes(byteArrayOf(1, 2, 3))
    }

    @Test
    fun partialCopyFailureIsCounted() = runBlocking {
        srcThumb(1); srcThumb(2); srcThumb(3)

        // Make id 2's DESTINATION un-writable: a non-empty directory at the target path.
        val blockedDest = File(filesDir, Gif.getPartitionedPath(Gif.THUMBS_DIR, 2L))
        blockedDest.mkdirs()
        File(blockedDest, "occupant").writeBytes(byteArrayOf(9))

        val result = manager.importThumbnails(srcThumbs)

        assertWithMessage(
            "a failed thumbnail copy must surface in the result — swallowing it is how a " +
                "disk-full import shipped a mostly-blank pack as Success (audit E-11)"
        ).that(result.failed).isEqualTo(1)
        // Round 82: the written ids are what the renderability prune decides from — the blocked one
        // must not be in the set just because its name was in the archive. (Not the last statement:
        // this test's body is `= runBlocking { }`, and `containsExactly` returns `Ordered`, which
        // would make the test method return non-void and JUnit would reject the whole class.)
        assertThat(result.ids).containsExactly(1L, 3L)
        assertThat(result.imported).isEqualTo(2)
    }

    @Test
    fun leftoverCountingSeesWhatAPartialDeleteLeftBehind() {
        // Round 83: `deleteRecursively()` reports failure as a boolean nobody read, so "remove all"
        // could claim success over a directory that was still there. The count is taken after the
        // attempt instead.
        val mediaRoot = File(root, "gifs")
        assertThat(GifAssetManager.countGifMediaFiles(File(root, "absent"))).isEqualTo(0)
        mediaRoot.mkdirs()
        assertThat(GifAssetManager.countGifMediaFiles(mediaRoot)).isEqualTo(0)

        File(mediaRoot, "thumbs/000").mkdirs()
        File(mediaRoot, "thumbs/000/000001.webp").writeBytes(byteArrayOf(1))
        File(mediaRoot, "full/000").mkdirs()
        File(mediaRoot, "full/000/000001.webp").writeBytes(byteArrayOf(1))
        assertThat(GifAssetManager.countGifMediaFiles(mediaRoot)).isEqualTo(2)

        File(mediaRoot, "thumbs").deleteRecursively()
        assertThat(GifAssetManager.countGifMediaFiles(mediaRoot)).isEqualTo(1)
    }

    @Test
    fun aZeroByteThumbnailCountsAsMissing() {
        // Round 82: the prune decides from `hasThumbnailFile`. A copy killed between create and
        // write leaves a zero-byte file that decodes to nothing, so "exists" is not enough — the
        // row would still be a blank tile.
        val dest = File(filesDir, Gif.getPartitionedPath(Gif.THUMBS_DIR, 42L))
        assertThat(manager.hasThumbnailFile(42L)).isFalse()

        dest.parentFile?.mkdirs()
        dest.writeBytes(ByteArray(0))
        assertThat(manager.hasThumbnailFile(42L)).isFalse()

        dest.writeBytes(byteArrayOf(1, 2, 3))
        assertThat(manager.hasThumbnailFile(42L)).isTrue()
    }

    @Test
    fun anAnimationForAGifThePackDoesNotListIsNotCopied() = runBlocking {
        // Round 81: the copier used to place every well-named webp in full/, including animations
        // for GIFs the pack's own table does not list. importPack can only claim membership rows,
        // so such a file had no claim on it: no removal ever orphaned it (removePack deletes what
        // its rows claim) and nothing else scans the media directory. Real IO, because the point is
        // whether the bytes landed.
        val srcFull = File(root, "full").apply { mkdirs() }
        File(srcFull, "000001.webp").writeBytes(byteArrayOf(1, 1))
        File(srcFull, "000002.webp").writeBytes(byteArrayOf(2, 2))
        File(srcFull, "cover.webp").writeBytes(byteArrayOf(3))

        val result = manager.importFullGifs(srcFull, memberIds = setOf(1L))

        assertThat(result.imported).isEqualTo(1)
        assertThat(result.failed).isEqualTo(0)
        assertThat(File(filesDir, Gif.getPartitionedPath(Gif.FULL_DIR, 1L)).isFile).isTrue()
        assertWithMessage("an unclaimable animation is media no removal can reclaim")
            .that(File(filesDir, Gif.getPartitionedPath(Gif.FULL_DIR, 2L)).exists()).isFalse()

        // The membership set is the only filter: list the id and it is copied like any other.
        val second = manager.importFullGifs(srcFull, memberIds = setOf(1L, 2L))
        assertThat(second.imported).isEqualTo(2)
        assertThat(File(filesDir, Gif.getPartitionedPath(Gif.FULL_DIR, 2L)).isFile).isTrue()
    }

    @Test
    fun aCopyThatFailsHalfwayLeavesNoFile() {
        val src = File(root, "5.webp").apply { writeBytes(ByteArray(64)) }
        val dest = File(filesDir, "5.webp")

        val failure = runCatching {
            GifAssetManager.copyWhole(src, dest) { _, to ->
                to.writeBytes(ByteArray(10))
                throw java.io.IOException("ENOSPC")
            }
        }.exceptionOrNull()

        assertThat(failure).isInstanceOf(java.io.IOException::class.java)
        assertWithMessage("a cut-off animation would be offered as the GIF").that(dest.exists()).isFalse()

        GifAssetManager.copyWhole(src, dest)
        assertThat(dest.length()).isEqualTo(64L)
    }

    @Test
    fun aFailedFullAnimationCopyKeepsTheInstalledAnimation() {
        val src = File(root, "6.webp").apply { writeBytes(byteArrayOf(1, 2, 3)) }
        val dest = File(filesDir, "6.webp").apply { writeBytes(byteArrayOf(9, 9, 9)) }

        val failure = runCatching {
            GifAssetManager.copyWhole(src, dest) { _, staging ->
                staging.writeBytes(byteArrayOf(4, 5))
                throw java.io.IOException("ENOSPC")
            }
        }.exceptionOrNull()

        assertThat(failure).isInstanceOf(java.io.IOException::class.java)
        assertThat(dest.readBytes()).isEqualTo(byteArrayOf(9, 9, 9))
    }

    @Test
    fun aFailedThumbnailCopyKeepsTheInstalledThumbnail() {
        // Round 24: the importer used `copyTo(overwrite = true)`, which truncates the destination
        // first — so a copy cut short replaced a working thumbnail with a truncated one, and the
        // grid drew a blank tile. The old thumbnail must survive instead.
        val src = File(root, "7.webp").apply { writeBytes(byteArrayOf(1, 2, 3)) }
        val dest = File(filesDir, "7.webp").apply { writeBytes(byteArrayOf(9, 9, 9, 9)) }
        // Make the atomic write's scratch path unusable: the same catch branch ENOSPC lands in.
        File(filesDir, "7.webp" + AtomicFileWrite.SCRATCH_SUFFIX).mkdirs()

        val failure = runCatching { GifAssetManager.copyThumbnail(src, dest) }.exceptionOrNull()

        assertThat(failure).isInstanceOf(java.io.IOException::class.java)
        assertWithMessage("the thumbnail that was on screen is still the one on screen")
            .that(dest.readBytes()).isEqualTo(byteArrayOf(9, 9, 9, 9))
    }

    @Test
    fun aFailedThumbnailCopyWithNoDestinationLeavesNoFile() {
        val src = File(root, "8.webp").apply { writeBytes(byteArrayOf(1, 2, 3)) }
        val dest = File(filesDir, "8.webp")
        File(filesDir, "8.webp" + AtomicFileWrite.SCRATCH_SUFFIX).mkdirs()

        runCatching { GifAssetManager.copyThumbnail(src, dest) }

        assertWithMessage("a cut-off thumbnail would still be drawn, as a blank tile")
            .that(dest.exists()).isFalse()
        assertWithMessage("and no scratch file was left behind")
            .that(File(filesDir, "8.webp" + AtomicFileWrite.SCRATCH_SUFFIX).isFile).isFalse()
    }

    @Test
    fun aCleanThumbnailCopyIsByteForByte() {
        val bytes = ByteArray(256) { (it % 251).toByte() }
        val src = File(root, "9.webp").apply { writeBytes(bytes) }
        val dest = File(filesDir, "9.webp")
        GifAssetManager.copyThumbnail(src, dest)
        assertThat(dest.readBytes()).isEqualTo(bytes)
        assertWithMessage("no scratch file is left beside it")
            .that(File(filesDir, "9.webp" + AtomicFileWrite.SCRATCH_SUFFIX).exists()).isFalse()
    }

    @Test
    fun theImporterNoLongerCopiesThumbnailsInPlace() {
        val src = File("src/main/kotlin/tribixbite/cleverkeys/gif/GifAssetManager.kt").readText()
        assertWithMessage("thumbnails are copied through the all-or-nothing helper")
            .that(src).contains("copyThumbnail(srcFile, destFile)")
        assertWithMessage("and no in-place overwrite of a thumbnail is left")
            .that(src.contains("srcFile.copyTo(")).isFalse()
    }

    @Test
    fun aPackNeedsRoomBeforeTheOldOneIsRemoved() {
        assertThat(GifPackManager.hasRoomFor(neededBytes = 100, freeBytes = 100, freedBytes = 0)).isTrue()
        assertThat(GifPackManager.hasRoomFor(neededBytes = 100, freeBytes = 99, freedBytes = 0)).isFalse()
        // Replacing gives the old pack's space back.
        assertThat(GifPackManager.hasRoomFor(neededBytes = 100, freeBytes = 40, freedBytes = 60)).isTrue()
    }

    @Test
    fun cleanCopyReportsZeroFailures() = runBlocking {
        srcThumb(10); srcThumb(11)

        val result = manager.importThumbnails(srcThumbs)

        assertThat(result).isEqualTo(
            ThumbnailImportResult(imported = 2, failed = 0, ids = setOf(10L, 11L))
        )
    }
}
