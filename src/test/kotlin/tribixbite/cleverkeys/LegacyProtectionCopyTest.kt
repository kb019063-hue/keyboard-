package tribixbite.cleverkeys

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Audit guard for the Backup & Restore protection-state label (2026-12-17).
 *
 * `BackupPassphraseStore` has three states, and the "legacy" one means the stored backup password is
 * plain base64 in app-private prefs instead of being wrapped by an Android Keystore AES-GCM key.
 * The label said — in all 22 locales — "legacy app-private protection **(Android 5)**", which reads
 * as a statement about the reader's phone. It cannot be:
 *
 *  * `minSdk` is 24 (Android 7.0), and the store only takes the legacy branch below
 *    [android.os.Build.VERSION_CODES.M] (API 23), so **no installable device can enter it** — the
 *    code says so itself ("Unreachable since minSdk 24 (ARC-113)");
 *  * the state can only be *read* from a prefs file written by an older build that ran below API 23
 *    (the wrapped-prefs flag did not exist yet), and those prefs keys are in
 *    `SettingsValidation.INTERNAL_KEYS`, so no settings import can create one either.
 *
 * So the state is about the stored secret's provenance — an older version — not about the device's
 * Android release. The label now says that, in every locale, and these tests keep it that way.
 */
class LegacyProtectionCopyTest {

    private val key = "backup_protection_state_legacy"

    private fun locales(): Map<String, File> =
        File("res").listFiles().orEmpty()
            .filter { it.isDirectory && it.name.startsWith("values") && File(it, "strings.xml").isFile }
            .associate { it.name.removePrefix("values").removePrefix("-") to File(it, "strings.xml") }

    private fun value(locale: String): String {
        val file = locales()[locale] ?: error("no res/values-$locale")
        val match = Regex("""<string name="$key"[^>]*>(.*?)</string>""", RegexOption.DOT_MATCHES_ALL)
            .find(file.readText()) ?: error("$key missing in ${file.path}")
        return match.groupValues[1]
    }

    // ── what the label must not claim ───────────────────────────────────────────────────

    @Test
    fun noLocaleNamesAnAndroidRelease() {
        for (locale in locales().keys) {
            val text = value(locale)
            assertFalse(
                "[$locale] must not tell the reader which Android release they are on: $text",
                Regex("(?i)android\\s*[0-9]").containsMatchIn(text),
            )
            // Persian ships Eastern digits; a version number in any digit set is still a version.
            assertFalse(
                "[$locale] must not carry a version number at all: $text",
                Regex("[0-9\\u06F0-\\u06F9\\u0660-\\u0669]").containsMatchIn(text),
            )
        }
    }

    @Test
    fun theLabelSaysWhereTheOldProtectionComesFromInEveryLocale() {
        val expected = mapOf(
            "" to "older version",
            "cs" to "dřívější verze",
            "de" to "älteren App-Version",
            "es" to "versión anterior",
            "fa" to "نسخه‌ای قدیمی‌تر",
            "fil" to "mas lumang bersyon",
            "fr" to "version antérieure",
            "hu" to "korábbi alkalmazásverzióból",
            "in" to "versi aplikasi yang lebih lama",
            "it" to "versione precedente",
            "ja" to "以前のバージョン",
            "ko" to "이전 앱 버전",
            "lv" to "vecākas lietotnes versijas",
            "nl" to "oudere app-versie",
            "pl" to "wcześniejszej wersji",
            "pt" to "versão anterior",
            "ro" to "versiune anterioară",
            "ru" to "более ранней версии",
            "tr" to "daha eski bir uygulama sürümünden",
            "uk" to "попередньої версії",
            "vi" to "phiên bản trước",
            "zh-rCN" to "旧版应用版本",
        )
        assertEquals("a new locale needs its wording pinned too", locales().keys, expected.keys)
        for ((locale, phrase) in expected) {
            assertTrue(
                "[$locale] must say the protection came from an older version ('$phrase'): ${value(locale)}",
                value(locale).contains(phrase),
            )
            assertTrue(
                "[$locale] must keep the promise that exports are encrypted: ${value(locale)}",
                Regex(
                    "(?i)encrypt|cifr|chiffr|verschlüssel|versleutel|šifr|szyfr|cript|şifre|mã hóa|" +
                        "titkos|kripsi|шифр|رمزگذاری|暗号|암호|已加密",
                ).containsMatchIn(value(locale)),
            )
        }
    }

    // ── why the old claim was impossible ───────────────────────────────────────────────

    @Test
    fun noInstallableDeviceCanEnterTheLegacyState() {
        val buildGradle = File("build.gradle").readText()
        val minSdk = Regex("""(?m)^\s*minSdk\s+(\d+)\s*$""").find(buildGradle)
            ?.groupValues?.get(1)?.toInt()
            ?: error("minSdk not found in build.gradle")
        // 23 = Build.VERSION_CODES.M, the lowest API with the Keystore AES-GCM key the store needs.
        assertTrue("minSdk $minSdk must be >= 23 for the legacy state to be unreachable", minSdk >= 23)

        val store = File(
            "src/main/kotlin/tribixbite/cleverkeys/backup/crypto/BackupPassphraseStore.kt",
        ).readText()
        assertTrue(
            "the store must still gate the Keystore path on API 23 (M)",
            store.contains("sdkInt >= Build.VERSION_CODES.M"),
        )
        assertTrue(
            "the legacy branch must stay documented as unreachable on supported devices",
            // The note is wrapped across comment lines; compare with whitespace flattened.
            store.replace(Regex("\\s+"), " ").contains("Unreachable since minSdk 24"),
        )
    }

    @Test
    fun noSettingsImportCanManufactureTheLegacyState() {
        val validation = File(
            "src/main/kotlin/tribixbite/cleverkeys/backup/SettingsValidation.kt",
        ).readText()
        for (internal in listOf("backup_passphrase_ciphertext", "backup_passphrase_iv")) {
            assertTrue(
                "$internal must stay internal, or a restore could produce an unwrapped passphrase",
                Regex("""INTERNAL_KEYS[\s\S]*"$internal"""").containsMatchIn(validation),
            )
        }
    }

    @Test
    fun theThreeStatesStillReadDifferently() {
        val base = value("")
        val keystore = Regex("""<string name="backup_protection_state_keystore"[^>]*>(.*?)</string>""")
            .find(File("res/values/strings.xml").readText(Charsets.UTF_8))
            ?.groupValues?.get(1)
            ?: error("keystore label missing")
        assertTrue("the two 'Set' labels must stay distinguishable", keystore != base)
        assertTrue("both must still say exports are encrypted", keystore.contains("exports are encrypted"))
        assertTrue("…and so must the legacy one", base.contains("exports are encrypted"))
    }
}
