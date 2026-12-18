package tribixbite.cleverkeys

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import org.junit.Test
import java.io.File

/**
 * The manual incognito toggle suspends learning, autocorrect, auto-capitalisation, swipe-final
 * autocorrect and clipboard history (2026-12-17 audit).
 *
 * [IncognitoPolicyTest] proves the fold — `userPreference && !incognito` — and
 * [LearningWiringDriftTest] proves the *per-field* flag (`IME_FLAG_NO_PERSONALIZED_LEARNING`) is
 * honoured. Neither proves the toggle's half: that every behavioural site reads the folded
 * `*Effective` getter instead of the user's raw preference. Reading the raw field is a one-word edit
 * that silently re-enables the feature under incognito, with no compile error and no failing test —
 * this file is the test.
 *
 * Source scans, project root as CWD (the same convention as [LearningWiringDriftTest]).
 */
class IncognitoSuspensionTest {

    private fun readSource(path: String): String {
        val file = File("src/main/kotlin/tribixbite/cleverkeys/$path")
        check(file.exists()) { "${file.path} not found — drift test must run with project root as CWD." }
        return file.readText()
    }

    @Test
    fun theFoldIsAppliedAtEveryPrefItSuspends() {
        val config = readSource("Config.kt")
        // One getter per suspended preference, each delegating to the same fold.
        assertThat(Regex("IncognitoPolicy\\.allows\\(").findAll(config).count()).isEqualTo(5)
        for (getter in listOf(
            "val learningEffective: Boolean",
            "val autocorrectEffective: Boolean",
            "val swipeFinalAutocorrectEffective: Boolean",
            "val autocapEffective: Boolean",
            "val clipboardHistoryEffective: Boolean",
        )) {
            assertThat(config).contains(getter)
        }
        // And incognito may only ever suspend, never enable: the policy is AND-with-not.
        assertThat(readSource("IncognitoPolicy.kt"))
            .contains("fun allows(userPreference: Boolean, incognito: Boolean): Boolean = userPreference && !incognito")
    }

    @Test
    fun learningReadsTheFoldedGate() {
        for (path in listOf("SuggestionHandler.kt", "WordPredictor.kt")) {
            val source = readSource(path)
            assertWithMessage("$path must read learningEffective, not the raw preference")
                .that(source).contains("learningEffective")
            assertThat(source).doesNotContain("on_device_learning_enabled")
        }
    }

    @Test
    fun autocorrectReadsTheFoldedGate() {
        for (path in listOf("SuggestionHandler.kt", "WordPredictor.kt")) {
            val source = readSource(path)
            assertWithMessage("$path must read autocorrectEffective").that(source)
                .contains("autocorrectEffective")
            assertThat(source).doesNotContain("autocorrect_enabled")
            assertThat(source).doesNotContain("swipe_final_autocorrect_enabled")
        }
    }

    @Test
    fun autoCapitalisationReadsTheFoldedGate() {
        val autocap = readSource("Autocapitalisation.kt")
        assertThat(autocap).contains("Config.globalConfig().autocapEffective")
        assertThat(autocap).doesNotContain("autocapitalisation")
    }

    @Test
    fun clipboardHistoryCaptureReadsTheFoldedGate() {
        val service = readSource("clipboard/ClipboardHistoryService.kt")
        // The two capture entry points and both media paths are gated on the folded flag.
        assertThat(Regex("clipboardHistoryEffective").findAll(service).count()).isAtLeast(5)
        // A raw read would look like `.clipboard_history_enabled`; the pref SURFACE (the settings
        // setter, `set_clipboard_history_enabled`) is the user's own write and stays.
        assertThat(service).doesNotContain(".clipboard_history_enabled")
    }

    /**
     * Decision #4, pinned: the preference governs OS-clipboard *monitoring*. Private copy is an
     * explicit user action with its own gate, so it survives history being off — and must keep
     * surviving, or `addPrivateClip` would silently stop working for exactly the user who turned
     * monitoring off for privacy.
     */
    @Test
    fun privateCopyStaysOutsideTheMonitoringGate() {
        val service = readSource("clipboard/ClipboardHistoryService.kt")
        val addClip = service.substringAfter("fun addClip(clip: String?)")
            .substringBefore("fun addPrivateClip(")
        assertThat(addClip).contains("clipboardHistoryEffective == false")
        val addPrivate = service.substringAfter("fun addPrivateClip(text: String?, sourcePackage: String?)")
            .substringBefore("private fun storeClip(")
        assertThat(addPrivate).doesNotContain("Effective")
        // storeClip itself is the shared body and must not re-gate: it would gate private copy too.
        val store = service.substringAfter("private fun storeClip(")
            .substringBefore("private fun applyHistoryLimits(")
        assertThat(store).doesNotContain("clipboardHistoryEffective")
    }

    /**
     * The privacy manager reads main prefs directly (no Config in that path), so it has to apply
     * the fold by hand — otherwise its notification would report learning as live during incognito.
     */
    @Test
    fun theDirectPrefsPathFoldsIncognitoByHand() {
        val manager = readSource("PrivacyManager.kt")
        assertThat(manager).contains("IncognitoPolicy.allows(")
        assertThat(manager).contains("mainPrefs.getBoolean(\"incognito_enabled\"")
    }
}
