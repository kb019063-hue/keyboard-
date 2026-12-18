package tribixbite.cleverkeys.voice

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import org.junit.Test
import tribixbite.cleverkeys.Defaults
import tribixbite.cleverkeys.backup.PrefValue
import tribixbite.cleverkeys.backup.SETTINGS_DEFAULTS
import tribixbite.cleverkeys.ui.settings.SettingsResetPolicy
import java.io.File

/**
 * The wiring half of spoken punctuation (2026-12-17): [SpokenPunctuationTest] proves the
 * transform, this proves the switch actually reaches the commit.
 *
 * This codebase has been bitten by every link of this chain in isolation — a preference with a
 * reader and no writer (audit F-8), a switch that changes nothing (ARC-085), a default missing
 * from the backup seed (the phase-1..4 ADDED-on-import bug), a reset that forgets a key. A
 * transform nobody can turn on would type the same words as before, so each link is pinned here:
 * the constant, every reader, the writer, the reset, the backup default, the strings, and the one
 * place the transform is applied.
 */
class SpokenPunctuationWiringTest {

    private val mainKotlin = File("src/main/kotlin")
    private val resDir = File("res")

    private fun source(relative: String): String {
        val f = File(mainKotlin, relative)
        assertWithMessage("expected source file: ${f.path} (run from project root)")
            .that(f.isFile).isTrue()
        return f.readText()
    }

    @Test
    fun thePreferenceIsOffByDefault() {
        assertThat(VoiceTypingConfig.PREF_SPOKEN_PUNCTUATION)
            .isEqualTo("voice_typing_spoken_punctuation")
        assertThat(VoiceTypingConfig.DEFAULT_SPOKEN_PUNCTUATION).isFalse()
        assertThat(Defaults.VOICE_TYPING_SPOKEN_PUNCTUATION)
            .isEqualTo(VoiceTypingConfig.DEFAULT_SPOKEN_PUNCTUATION)
    }

    @Test
    fun theBackupSeedCarriesTheTypedDefault() {
        assertThat(SETTINGS_DEFAULTS[VoiceTypingConfig.PREF_SPOKEN_PUNCTUATION])
            .isEqualTo(PrefValue.Bool(VoiceTypingConfig.DEFAULT_SPOKEN_PUNCTUATION))
    }

    @Test
    fun aSettingsResetClearsIt() {
        // It is a classified setting, so "Reset Settings" must return it to default rather than
        // leaving a stale `true` behind.
        assertThat(SettingsResetPolicy.keysToRemove(setOf(VoiceTypingConfig.PREF_SPOKEN_PUNCTUATION)))
            .contains(VoiceTypingConfig.PREF_SPOKEN_PUNCTUATION)
    }

    @Test
    fun bothSettingsLoadPathsReadIt() {
        val persistence = source("tribixbite/cleverkeys/ui/settings/SettingsPersistence.kt")
        val reads = Regex("""VoiceTypingConfig\.PREF_SPOKEN_PUNCTUATION""").findAll(persistence).count()
        assertWithMessage("SettingsPersistence has an initial-load path and a reload path; both must read the key")
            .that(reads).isAtLeast(2)
        assertThat(persistence).contains("voiceTypingSpokenPunctuation")
        assertThat(persistence).contains("Defaults.VOICE_TYPING_SPOKEN_PUNCTUATION")
    }

    @Test
    fun theSwitchWritesItAndTheActivityHoldsItsState() {
        val section = source("tribixbite/cleverkeys/ui/settings/sections/InputBehaviorSection.kt")
        assertThat(section).contains("R.string.voice_typing_spoken_punctuation_title")
        assertThat(section).contains("R.string.voice_typing_spoken_punctuation_desc")
        assertThat(section).contains("saveSetting(VoiceTypingConfig.PREF_SPOKEN_PUNCTUATION, enabled)")

        val activity = source("tribixbite/cleverkeys/activities/SettingsActivity.kt")
        assertThat(activity).contains("voiceTypingSpokenPunctuation")
        assertThat(activity).contains("Defaults.VOICE_TYPING_SPOKEN_PUNCTUATION")
    }

    @Test
    fun theMicKeyReadsThePreferenceAndPassesItToTheSession() {
        val receiver = source("tribixbite/cleverkeys/KeyboardReceiver.kt")
        val read = Regex(
            """Config\.safeGetBoolean\(\s*prefs,\s*VoiceTypingConfig\.PREF_SPOKEN_PUNCTUATION,\s*VoiceTypingConfig\.DEFAULT_SPOKEN_PUNCTUATION\s*\)"""
        )
        assertWithMessage("the mic key must read the preference with Config's type-safe reader")
            .that(read.containsMatchIn(receiver)).isTrue()
        assertThat(receiver).contains("dictation().press(mode, selfTest, voiceImeAvailable, dictationSink, spokenPunctuation)")
    }

    @Test
    fun theTransformIsAppliedAtTheOneCommitFunnel() {
        val controller = source("tribixbite/cleverkeys/voice/DictationController.kt")
        // A defaulted parameter keeps the press call sites honest while allowing the setting in.
        assertThat(controller).contains("spokenPunctuation: Boolean = false")
        assertThat(controller).contains("this.spokenPunctuation = spokenPunctuation")
        assertWithMessage("the transform must be gated by the session's flag, at commit()")
            .that(controller).contains("if (spokenPunctuation) {")
        assertThat(controller).contains("SpokenPunctuation.apply(combined, before.orEmpty())")
        assertWithMessage("the joining space and the field's text must both reach the transform " +
            "(the 2026-12-17 seam fix: a transcript opening with a command attaches to the field)")
            .that(controller).contains("val combined = prefix + text")
        assertThat(controller).contains("val prefix = DictationPolicy.commitPrefix(before)")
        // Only commit() may call the transform: a second call site could half-convert a transcript.
        val callSites = Regex("""SpokenPunctuation\.apply\(""").findAll(controller).count()
        assertThat(callSites).isEqualTo(1)
    }

    @Test
    fun everyLocaleNamesTheSwitch() {
        val locales = resDir.listFiles { f -> f.isDirectory && f.name.startsWith("values") }
            ?.map { it.name }
            ?.filter { name -> name == "values" || File(resDir, "$name/strings.xml").isFile }
            ?.sorted()
            ?: emptyList()
        assertWithMessage("res/values-* directories disappeared — the scan is broken, not the code")
            .that(locales.size).isAtLeast(22)

        val title = Regex("""<string name="voice_typing_spoken_punctuation_title">([^<]+)</string>""")
        val desc = Regex("""<string name="voice_typing_spoken_punctuation_desc">([^<]+)</string>""")
        val missing = mutableListOf<String>()
        locales.forEach { locale ->
            // "values" is a directory like any other here: res/values/strings.xml, not res/strings.xml.
            val path = File(resDir, "$locale/strings.xml")
            val text = path.readText()
            if (title.find(text) == null || desc.find(text) == null) missing += locale
        }
        assertThat(missing).isEmpty()
    }
}
