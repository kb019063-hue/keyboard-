package tribixbite.cleverkeys.customization

import android.content.Context
import android.util.Log
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkAll
import java.io.File
import java.io.IOException
import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test

/**
 * A short swipe that cannot be saved must not be reported as saved.
 *
 * Found in the hunt of round 17. Until then a full disk (or storage that could not be reached)
 * was logged and forgotten: the key drew its new mapping until the app closed, the "Mapped …"
 * message was shown, and after a restart the mapping was gone. The same held for removing one
 * and for "Reset all". Now the mappings in memory are put back, and the caller is told.
 *
 * Real manager over a temp folder. The save is made to fail in the two places a disk makes it
 * fail: at the scratch file the new file is written to (a folder stands in its way), and when
 * the finished scratch file is to take the old file's place (that one answer is mocked).
 *
 * "Drawn" is what `getMappingsForKey` answers, the call the keyboard's draw loop makes for every
 * key of every frame: the new mapping must not stay there once its save has failed.
 *
 * The last test pins which text the screen shows: the deciding code ([toastTextFor]) lives
 * in the manager's file, because this package is compiled here without the app's resources.
 */
class ShortSwipeSaveFailureTest {

    private lateinit var scratch: File
    private lateinit var context: Context
    private lateinit var manager: ShortSwipeCustomizationManager
    private var notified = 0
    private val drawn = mutableListOf<String>()

    private val stored get() = File(scratch, "short_swipe_customizations.json")
    private val existing = ShortSwipeMapping.textInput("a", SwipeDirection.NE, "@", "@")
    private val added = ShortSwipeMapping.textInput("b", SwipeDirection.SW, "y", "y")

    @Before
    fun setup() {
        mockkStatic(Log::class)
        every { Log.d(any(), any<String>()) } returns 0
        every { Log.i(any(), any<String>()) } returns 0
        every { Log.w(any(), any<String>()) } returns 0
        every { Log.e(any(), any<String>()) } returns 0
        every { Log.e(any(), any<String>(), any()) } returns 0
        scratch = Files.createTempDirectory("ck-shortswipe-save-failure").toFile()
        context = mockk()
        every { context.filesDir } returns scratch
        every { context.applicationContext } returns context
        manager = newManager().also { runBlocking { it.setMapping(existing) } }
        manager.addChangeListener { notified++ }
        // What the keyboard would draw on each key right now, as its own per-frame call answers it.
        manager.addChangeListener { drawn += "b:${manager.getMappingsForKey("b").keys} a:${manager.getMappingsForKey("a").keys}" }
    }

    @After
    fun teardown() {
        unmockkAll()
        scratch.deleteRecursively()
    }

    private fun newManager(): ShortSwipeCustomizationManager =
        ShortSwipeCustomizationManager::class.java.getDeclaredConstructor(Context::class.java)
            .apply { isAccessible = true }
            .newInstance(context)

    /** A second manager over the same folder: what a restart of the app would load. */
    private fun whatIsOnDisk(): List<ShortSwipeMapping> =
        newManager().also { runBlocking { it.loadMappings() } }.getAllMappings()

    /** From now on the file cannot be written: a folder stands where its scratch file goes. */
    private fun makeSavingFail() {
        assertThat(File(scratch, stored.name + ".tmp").mkdirs()).isTrue()
    }

    /**
     * From now on the file is written, but cannot take the place of the old one. A folder put
     * where the file goes does NOT do this on Linux: `rename` moves the scratch file into it
     * and answers true, which the first run of these tests found out (round 17).
     */
    private fun makeReplacingTheFileFail() {
        manager.replaceFile = { _, _ -> false }
    }


    @Test
    fun aNewMappingThatCannotBeSavedIsReportedAndNotKeptInMemory() {
        makeSavingFail()

        val outcome = runBlocking { manager.saveMapping(added) }

        assertThat(outcome).isEqualTo(ShortSwipeCustomizationManager.SaveOutcome.FAILED)
        assertThat(manager.getAllMappings()).containsExactly(existing)
        assertThat(manager.getMapping("b", SwipeDirection.SW)).isNull()
        assertThat(manager.getMappingsForKey("b")).isEmpty()
        assertThat(whatIsOnDisk()).containsExactly(existing)
        assertWithMessage("nothing changed, so the keyboard was not told to redraw").that(notified).isEqualTo(0)
        assertThat(drawn).isEmpty()
    }

    @Test
    fun aChangedMappingThatCannotBeSavedKeepsThePreviousOne() {
        makeSavingFail()

        val outcome = runBlocking { manager.saveMapping(ShortSwipeMapping.textInput("a", SwipeDirection.NE, "#", "#")) }

        assertThat(outcome).isEqualTo(ShortSwipeCustomizationManager.SaveOutcome.FAILED)
        assertThat(manager.getMapping("a", SwipeDirection.NE)).isEqualTo(existing)
        assertWithMessage("the key still draws the mapping it had before")
            .that(manager.getMappingsForKey("a").keys.toList()).containsExactly(SwipeDirection.NE)
        assertThat(manager.getMapping("a", SwipeDirection.NE)?.actionValue).isEqualTo("@")
    }

    @Test
    fun aRemovalThatCannotBeSavedIsReportedAndTheMappingStays() {
        makeSavingFail()

        val outcome = runBlocking { manager.deleteMapping("a", SwipeDirection.NE) }

        assertThat(outcome).isEqualTo(ShortSwipeCustomizationManager.SaveOutcome.FAILED)
        assertThat(manager.getAllMappings()).containsExactly(existing)
        assertWithMessage("the key still draws its mapping")
            .that(manager.getMappingsForKey("a").keys.toList()).containsExactly(SwipeDirection.NE)
        assertThat(whatIsOnDisk()).containsExactly(existing)
    }

    @Test
    fun aResetThatCannotBeSavedIsReportedAndNothingIsReset() {
        makeSavingFail()

        val outcome = runBlocking { manager.deleteAllMappings() }

        assertThat(outcome).isEqualTo(ShortSwipeCustomizationManager.SaveOutcome.FAILED)
        assertThat(manager.getAllMappings()).containsExactly(existing)
        assertThat(whatIsOnDisk()).containsExactly(existing)
    }

    @Test
    fun theOnesThatCanBeSavedSaySo() {
        assertThat(runBlocking { manager.saveMapping(added) })
            .isEqualTo(ShortSwipeCustomizationManager.SaveOutcome.SAVED)
        assertWithMessage("a saved mapping is drawn")
            .that(manager.getMappingsForKey("b").keys.toList()).containsExactly(SwipeDirection.SW)
        assertThat(drawn.last()).isEqualTo("b:[SW] a:[NE]")
        assertThat(whatIsOnDisk()).containsExactly(existing, added)
        assertThat(runBlocking { manager.deleteMapping("b", SwipeDirection.SW) })
            .isEqualTo(ShortSwipeCustomizationManager.SaveOutcome.REMOVED)
        assertThat(manager.getMappingsForKey("b")).isEmpty()
        assertThat(runBlocking { manager.deleteMapping("b", SwipeDirection.SW) })
            .isEqualTo(ShortSwipeCustomizationManager.SaveOutcome.NOTHING_TO_REMOVE)
        assertThat(runBlocking { manager.deleteAllMappings() })
            .isEqualTo(ShortSwipeCustomizationManager.SaveOutcome.REMOVED)
        assertThat(whatIsOnDisk()).isEmpty()
        assertThat(notified).isEqualTo(3)
        assertThat(drawn).containsExactly("b:[SW] a:[NE]", "b:[] a:[NE]", "b:[] a:[]").inOrder()
    }

    @Test
    fun aFileThatCannotTakeTheOldOnesPlaceIsAFailedSave() {
        makeReplacingTheFileFail()

        val outcome = runBlocking { manager.saveMapping(added) }

        assertThat(outcome).isEqualTo(ShortSwipeCustomizationManager.SaveOutcome.FAILED)
        assertThat(manager.getAllMappings()).containsExactly(existing)
        assertThat(manager.getMappingsForKey("b")).isEmpty()
        assertThat(whatIsOnDisk()).containsExactly(existing)
        assertThat(File(scratch, stored.name + ".tmp").exists()).isFalse()
    }

    @Test
    fun anImportThatCannotBeSavedThrowsAndChangesNothing() {
        makeSavingFail()

        val failure = runCatching {
            runBlocking { manager.importFromMappings(listOf(added), merge = true) }
        }.exceptionOrNull()
        assertWithMessage("an import that was not saved throws: $failure").that(failure).isInstanceOf(IOException::class.java)

        assertThat(manager.getAllMappings()).containsExactly(existing)
        assertThat(whatIsOnDisk()).containsExactly(existing)
    }

    @Test
    fun theOlderCallsThatChangeOneMappingThrowWhenItIsNotSaved() {
        fun thrownBy(change: suspend () -> Unit): Throwable? = runCatching { runBlocking { change() } }.exceptionOrNull()

        // Armed again before EACH change: the first failed save deletes what stood where the
        // scratch file goes (`scratch?.delete()` in the manager), because an empty folder there
        // can be deleted. The first run of this test found the other two calls succeeding for
        // that reason (round 17).
        makeSavingFail()
        val set = thrownBy { manager.setMapping(added) }
        makeSavingFail()
        val removedOne = thrownBy { manager.removeMapping("a", SwipeDirection.NE) }
        makeSavingFail()
        val removedKey = thrownBy { manager.removeMappingsForKey("a") }
        assertWithMessage("setMapping must throw: $set")
            .that(set).isInstanceOf(ShortSwipeCustomizationManager.MappingNotSavedException::class.java)
        assertWithMessage("removeMapping must throw: $removedOne")
            .that(removedOne).isInstanceOf(ShortSwipeCustomizationManager.MappingNotSavedException::class.java)
        assertWithMessage("removeMappingsForKey must throw: $removedKey")
            .that(removedKey).isInstanceOf(ShortSwipeCustomizationManager.MappingNotSavedException::class.java)

        assertThat(manager.getAllMappings()).containsExactly(existing)
        assertThat(whatIsOnDisk()).containsExactly(existing)
    }

    @Test
    fun onlyAChangeThatWasMadeGetsTheSuccessText() {
        val saved = ShortSwipeCustomizationManager.SaveOutcome.SAVED
        val removed = ShortSwipeCustomizationManager.SaveOutcome.REMOVED
        val failed = ShortSwipeCustomizationManager.SaveOutcome.FAILED
        val nothing = ShortSwipeCustomizationManager.SaveOutcome.NOTHING_TO_REMOVE

        assertThat(toastTextFor(saved)).isEqualTo(ShortSwipeToastText.SUCCESS)
        assertThat(toastTextFor(removed)).isEqualTo(ShortSwipeToastText.SUCCESS)
        assertWithMessage("a change that was not saved must not read like one that was")
            .that(toastTextFor(failed)).isEqualTo(ShortSwipeToastText.FAILED)
        assertThat(toastTextFor(nothing)).isEqualTo(ShortSwipeToastText.NOTHING_TO_REMOVE)
        assertWithMessage("the four outcomes do not all read the same")
            .that(listOf(saved, removed, failed, nothing).map { toastTextFor(it) }.toSet())
            .containsExactly(ShortSwipeToastText.SUCCESS, ShortSwipeToastText.FAILED, ShortSwipeToastText.NOTHING_TO_REMOVE)
    }
}
