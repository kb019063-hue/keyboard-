package tribixbite.cleverkeys.customization

import android.content.Context
import android.util.Log
import android.widget.Toast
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
import org.junit.Assert.assertThrows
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
 * Real manager over a temp folder; the save is made to fail where a full disk makes it fail,
 * at the scratch file the new file is written to.
 */
class ShortSwipeSaveFailureTest {

    private lateinit var scratch: File
    private lateinit var context: Context
    private lateinit var manager: ShortSwipeCustomizationManager
    private lateinit var toast: Toast
    private val toasted = mutableListOf<String>()
    private var notified = 0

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
        mockkStatic(Toast::class)
        // Every toast made is written down, in the order it was shown.
        val made = mockk<Toast>(relaxed = true)
        every { made.setText(any<String>()) } answers { toasted += firstArg<String>() }
        every { Toast.makeText(any(), any<CharSequence>(), any()) } answers {
            toasted += secondArg<CharSequence>().toString()
            made
        }
        toast = made

        scratch = Files.createTempDirectory("ck-shortswipe-save-failure").toFile()
        context = mockk()
        every { context.filesDir } returns scratch
        every { context.applicationContext } returns context
        manager = newManager().also { runBlocking { it.setMapping(existing) } }
        manager.addChangeListener { notified++ }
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

    /** From now on the file cannot be written: a folder stands where its scratch file goes. */
    private fun makeSavingFail() {
        assertThat(File(scratch, stored.name + ".tmp").mkdirs()).isTrue()
    }

    private fun whatIsOnDisk(): List<ShortSwipeMapping> =
        newManager().also { runBlocking { it.loadMappings() } }.getAllMappings()

    @Test
    fun aNewMappingThatCannotBeSavedIsReportedAndNotKeptInMemory() {
        makeSavingFail()

        val outcome = runBlocking { manager.saveMapping(added) }

        assertThat(outcome).isEqualTo(ShortSwipeCustomizationManager.SaveOutcome.FAILED)
        assertThat(manager.getAllMappings()).containsExactly(existing)
        assertThat(manager.getMapping("b", SwipeDirection.SW)).isNull()
        assertThat(whatIsOnDisk()).containsExactly(existing)
        assertWithMessage("nothing changed, so the keyboard was not told to redraw").that(notified).isEqualTo(0)
    }

    @Test
    fun aChangedMappingThatCannotBeSavedKeepsThePreviousOne() {
        makeSavingFail()

        val outcome = runBlocking { manager.saveMapping(ShortSwipeMapping.textInput("a", SwipeDirection.NE, "#", "#")) }

        assertThat(outcome).isEqualTo(ShortSwipeCustomizationManager.SaveOutcome.FAILED)
        assertThat(manager.getMapping("a", SwipeDirection.NE)).isEqualTo(existing)
    }

    @Test
    fun aRemovalThatCannotBeSavedIsReportedAndTheMappingStays() {
        makeSavingFail()

        val outcome = runBlocking { manager.deleteMapping("a", SwipeDirection.NE) }

        assertThat(outcome).isEqualTo(ShortSwipeCustomizationManager.SaveOutcome.FAILED)
        assertThat(manager.getAllMappings()).containsExactly(existing)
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
        assertThat(whatIsOnDisk()).containsExactly(existing, added)
        assertThat(runBlocking { manager.deleteMapping("b", SwipeDirection.SW) })
            .isEqualTo(ShortSwipeCustomizationManager.SaveOutcome.REMOVED)
        assertThat(runBlocking { manager.deleteMapping("b", SwipeDirection.SW) })
            .isEqualTo(ShortSwipeCustomizationManager.SaveOutcome.NOTHING_TO_REMOVE)
        assertThat(runBlocking { manager.deleteAllMappings() })
            .isEqualTo(ShortSwipeCustomizationManager.SaveOutcome.REMOVED)
        assertThat(whatIsOnDisk()).isEmpty()
        assertThat(notified).isEqualTo(3)
    }

    @Test
    fun anImportThatCannotBeSavedThrowsAndChangesNothing() {
        makeSavingFail()

        assertThrows(IOException::class.java) {
            runBlocking { manager.importFromMappings(listOf(added), merge = true) }
        }

        assertThat(manager.getAllMappings()).containsExactly(existing)
        assertThat(whatIsOnDisk()).containsExactly(existing)
    }

    @Test
    fun theOlderCallsThatChangeOneMappingThrowWhenItIsNotSaved() {
        makeSavingFail()

        assertThrows(ShortSwipeCustomizationManager.MappingNotSavedException::class.java) {
            runBlocking { manager.setMapping(added) }
        }
        assertThrows(ShortSwipeCustomizationManager.MappingNotSavedException::class.java) {
            runBlocking { manager.removeMapping("a", SwipeDirection.NE) }
        }
        assertThrows(ShortSwipeCustomizationManager.MappingNotSavedException::class.java) {
            runBlocking { manager.removeMappingsForKey("a") }
        }

        assertThat(manager.getAllMappings()).containsExactly(existing)
        assertThat(whatIsOnDisk()).containsExactly(existing)
    }

    @Test
    fun aToastConfirmsOnlyAChangeThatWasMade() {
        val failed = "message for resource ${saveMessage(ShortSwipeCustomizationManager.SaveOutcome.FAILED)}"
        val nothing = "message for resource ${saveMessage(ShortSwipeCustomizationManager.SaveOutcome.NOTHING_TO_REMOVE)}"
        assertWithMessage("the failure message is not the 'nothing to remove' one").that(failed).isNotEqualTo(nothing)
        every { context.getString(any()) } answers { "message for resource ${firstArg<Int>()}" }

        toastSaveOutcome(context, ShortSwipeCustomizationManager.SaveOutcome.SAVED, "Mapped N -> y")
        toastSaveOutcome(context, ShortSwipeCustomizationManager.SaveOutcome.REMOVED, "Removed NE subkey")
        toastSaveOutcome(context, ShortSwipeCustomizationManager.SaveOutcome.FAILED, "Mapped N -> y")
        toastSaveOutcome(context, ShortSwipeCustomizationManager.SaveOutcome.NOTHING_TO_REMOVE, "Removed NE subkey")

        assertThat(toast).isNotNull()
        assertWithMessage("a change that was not saved must not read like one that was")
            .that(toasted)
            .containsExactly("Mapped N -> y", "Removed NE subkey", failed, nothing).inOrder()
    }
}
