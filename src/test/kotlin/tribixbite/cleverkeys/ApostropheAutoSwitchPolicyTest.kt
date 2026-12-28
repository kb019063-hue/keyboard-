package tribixbite.cleverkeys

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import java.io.File

/**
 * Unit tests for [ApostropheAutoSwitchPolicy] and its wiring into typing + settings.
 */
class ApostropheAutoSwitchPolicyTest {

    @Test
    fun switchesBackAfterApostropheFollowingALetterOnSpecialLayout() {
        for (apo in listOf("'", "’")) {
            assertThat(
                ApostropheAutoSwitchPolicy.shouldSwitchToText(
                    enabled = true,
                    isKeyRepeat = false,
                    text = apo,
                    isInSpecialLayout = true,
                    isInlineFieldActive = false,
                    inputType = 0x00000001, // TYPE_CLASS_TEXT
                    textBeforeApostrophe = "n",
                )
            ).isTrue()
        }
        assertThat(
            ApostropheAutoSwitchPolicy.shouldSwitchToText(
                enabled = true,
                isKeyRepeat = false,
                text = "'",
                isInSpecialLayout = true,
                isInlineFieldActive = false,
                inputType = 0, // unspecified
                textBeforeApostrophe = "é",
            )
        ).isTrue()
    }

    @Test
    fun skipsWhenDisabledRepeatingNormalLayerInlineNumericOrNonContraction() {
        fun check(
            enabled: Boolean = true,
            isKeyRepeat: Boolean = false,
            text: CharSequence? = "'",
            isInSpecialLayout: Boolean = true,
            isInlineFieldActive: Boolean = false,
            inputType: Int = 0x00000001,
            before: CharSequence? = "t",
        ) = ApostropheAutoSwitchPolicy.shouldSwitchToText(
            enabled, isKeyRepeat, text, isInSpecialLayout, isInlineFieldActive, inputType, before
        )

        assertThat(check(enabled = false)).isFalse()
        assertThat(check(isKeyRepeat = true)).isFalse()
        assertThat(check(text = "\"")).isFalse()
        assertThat(check(text = "'s")).isFalse()
        assertThat(check(text = null)).isFalse()
        assertThat(check(isInSpecialLayout = false)).isFalse()
        assertThat(check(isInlineFieldActive = true)).isFalse()
        assertThat(check(inputType = ApostropheAutoSwitchPolicy.INPUT_TYPE_CLASS_NUMBER)).isFalse()
        assertThat(check(inputType = ApostropheAutoSwitchPolicy.INPUT_TYPE_CLASS_PHONE)).isFalse()
        assertThat(check(inputType = ApostropheAutoSwitchPolicy.INPUT_TYPE_CLASS_DATETIME)).isFalse()
        assertThat(check(before = null)).isFalse()
        assertThat(check(before = "")).isFalse()
        assertThat(check(before = " ")).isFalse()
        assertThat(check(before = "'")).isFalse()
        assertThat(check(before = "5")).isFalse()
    }

    @Test
    fun wiredThroughHandlerReceiverAndConfigDefaults() {
        val handler = File("src/main/kotlin/tribixbite/cleverkeys/KeyEventHandler.kt").readText()
        val receiver = File("src/main/kotlin/tribixbite/cleverkeys/KeyboardReceiver.kt").readText()
        val bridge = File("src/main/kotlin/tribixbite/cleverkeys/wiring/KeyEventReceiverBridge.kt").readText()
        val config = File("src/main/kotlin/tribixbite/cleverkeys/Config.kt").readText()
        val settingsDefaults = File("src/main/kotlin/tribixbite/cleverkeys/backup/SettingsDefaults.kt").readText()
        val resetPolicy = File("src/main/kotlin/tribixbite/cleverkeys/ui/settings/SettingsResetPolicy.kt").readText()

        assertThat(handler).contains("ApostropheAutoSwitchPolicy.shouldSwitchToText(")
        assertThat(handler).contains("recv.handle_event_key(KeyValue.Event.SWITCH_TEXT)")
        assertThat(receiver).contains("override fun isInSpecialLayout(): Boolean = layoutManager.getCurrentSpecialLayout() != null")
        assertThat(bridge).contains("override fun isInSpecialLayout(): Boolean = receiver?.isInSpecialLayout() ?: false")
        assertThat(config).contains("const val AUTO_SWITCH_AFTER_APOSTROPHE = true")
        assertThat(settingsDefaults).contains("\"auto_switch_after_apostrophe\"")
        assertThat(resetPolicy).contains("put(\"auto_switch_after_apostrophe\"")
    }
}
