package tribixbite.cleverkeys

import android.text.InputType
import android.view.inputmethod.EditorInfo
import com.google.common.truth.Truth.assertWithMessage
import org.junit.Test
import java.io.File

/**
 * An app's own action label must not change the Enter/Action swap — audit 2026-12-17.
 *
 * `extractActionInfo` used to short-circuit: any field with `EditorInfo.actionLabel` set got
 * `swapEnterActionKey = false`, unconditionally, *before* `shouldSwapEnterActionKey` was ever
 * consulted. The field's shape (multi-line or not) and the #139 preference were both ignored.
 *
 * That contradicts `input_enter_always_newline_desc`, which promises "single-line fields such as
 * search boxes keep their action", and it makes the label's origin — a custom "Tweet" vs a standard
 * `IME_ACTION_SEND` — decide layout behaviour it has no business deciding. The decision is now made
 * once, before the label is chosen.
 *
 * Why a source-level test for the branch: `EditorInfo` has public **fields**, not getters, so a
 * MockK mock cannot stub `actionLabel` (Kotlin compiles it to a direct field read) and the stub
 * `EditorInfo()` constructor throws in JVM tests. The rule itself is covered behaviourally by
 * [EditorInfoHelperEnterSwapTest]; what is checked here is that both branches still route through
 * it, and that the layout can still give Enter its newline back.
 */
class CustomActionLabelSwapTest {

    private fun read(path: String): String {
        val file = File(path)
        check(file.exists()) { "${file.path} not found — drift test must run with project root as CWD." }
        return file.readText()
    }

    @Test
    fun theSwapIsDecidedOnceBeforeTheLabelBranch() {
        val helper = read("src/main/kotlin/tribixbite/cleverkeys/EditorInfoHelper.kt")
        val decision = "shouldSwapEnterActionKey(info.imeOptions, info.inputType, enterAlwaysNewline)"
        assertWithMessage("extractActionInfo no longer decides the swap from the field")
            .that(helper).contains(decision)
        assertWithMessage("the swap is decided exactly once — a second call means one branch has " +
            "its own rule again")
            .that(Regex(Regex.escape(decision)).findAll(helper).count()).isEqualTo(1)
        assertWithMessage("the swap decision is made before the label is chosen")
            .that(helper.indexOf(decision) < helper.indexOf("if (info.actionLabel != null)"))
            .isTrue()
    }

    @Test
    fun noBranchHardcodesTheSwapOff() {
        val helper = read("src/main/kotlin/tribixbite/cleverkeys/EditorInfoHelper.kt")
        assertWithMessage("a branch hardcodes swapEnterActionKey = false again — a custom label " +
            "must not be able to switch the swap off")
            .that(helper).doesNotContain("swapEnterActionKey = false")
    }

    @Test
    fun theLayoutCanStillGiveEnterItsNewlineBack() {
        // Swapping for custom-labelled fields is only safe because the modifier hands the newline
        // back: the Enter key becomes the action key, and the `action` subkey becomes Enter.
        val modifier = read("src/main/kotlin/tribixbite/cleverkeys/LayoutModifier.kt")
        assertWithMessage("the action key no longer turns into Enter when swapped")
            .that(modifier).contains("""return KeyValue.getKeyByName("enter")""")
        assertWithMessage("Enter no longer turns into the action key when a label is present")
            .that(modifier).contains("return KeyValue.makeActionKey(label)")
    }

    @Test
    fun thePreferenceStillProtectsMultiLineComposers() {
        // The label branch now delegates here, so this is the behaviour a custom-labelled chat
        // composer gets: with #139 on, the custom label stays on the swipe and Enter types a
        // newline; with it off, the label takes the Enter position like any standard action.
        val chatComposer = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
        assertWithMessage("pref ON, multi-line: no swap (Enter types a newline)")
            .that(EditorInfoHelper.shouldSwapEnterActionKey(
                EditorInfo.IME_ACTION_SEND, chatComposer, enterAlwaysNewline = true
            )).isFalse()
        assertWithMessage("pref OFF, multi-line: swap, exactly like a standard Send action")
            .that(EditorInfoHelper.shouldSwapEnterActionKey(
                EditorInfo.IME_ACTION_SEND, chatComposer, enterAlwaysNewline = false
            )).isTrue()
        assertWithMessage("a single-line custom-labelled search box keeps its action on Enter")
            .that(EditorInfoHelper.shouldSwapEnterActionKey(
                EditorInfo.IME_ACTION_SEARCH, InputType.TYPE_CLASS_TEXT, enterAlwaysNewline = true
            )).isTrue()
    }
}
