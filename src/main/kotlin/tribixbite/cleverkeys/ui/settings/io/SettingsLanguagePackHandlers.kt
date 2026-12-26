package tribixbite.cleverkeys.ui.settings.io

import android.net.Uri
import android.widget.Toast
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import tribixbite.cleverkeys.CleverKeysService
import tribixbite.cleverkeys.Config
import tribixbite.cleverkeys.DirectBootAwarePreferences
import tribixbite.cleverkeys.LanguageAvailability
import tribixbite.cleverkeys.LanguageDisplayNames
import tribixbite.cleverkeys.LanguageToggle
import tribixbite.cleverkeys.R
import tribixbite.cleverkeys.ResourcesResultText
import tribixbite.cleverkeys.SettingsActivity
import tribixbite.cleverkeys.langpack.ImportResult
import tribixbite.cleverkeys.langpack.LanguagePackManager
import tribixbite.cleverkeys.langpack.LanguagePackManifest
import tribixbite.cleverkeys.swipe.CtcInstalledPacks
import tribixbite.cleverkeys.ui.settings.saveSetting

/**
 * Detect available V2 binary dictionaries for language selection: the bundled
 * `<code>_enhanced.bin` dictionary assets plus installed language packs. Shared with Layout
 * Manager's per-layout language picker through [LanguageAvailability] (GH #186/#61).
 *
 * @return List of language codes (e.g., ["es", "fr", "de"])
 */
internal fun SettingsActivity.detectAvailableV2Dictionaries(): List<String> {
    val languages = LanguageAvailability.availableLanguages(this)
    android.util.Log.i(SettingsActivity.TAG, "Available V2 dictionaries: $languages")
    return languages
}

internal fun SettingsActivity.refreshAvailableSecondaryLanguages() {
    // Lists the bundled dictionary assets and every installed pack's directory: disk work, so
    // off the main thread (round 21 — loadCurrentSettings() runs this from the Settings
    // activity's main-thread start-up).
    lifecycleScope.launch {
        val languages = withContext(Dispatchers.IO) { detectAvailableV2Dictionaries() }
        availableSecondaryLanguages = languages
    }
}

/**
 * The distinct languages bound to a layout (Layout Manager, GH #186/#61) — the user's entry
 * choice or the layout XML's `language` default, exactly as the keyboard resolves them — for
 * the Multi-Language note that such a binding replaces these settings while its layout is
 * active (2026-10-08 audit). Parsing the few configured layouts is cheap; on failure the note
 * is simply not shown.
 */
internal fun SettingsActivity.refreshBoundLayoutLanguages() {
    // Parses every configured layout's XML: disk work, so off the main thread (round 21 —
    // loadCurrentSettings() runs this from the Settings activity's main-thread start-up).
    lifecycleScope.launch {
        val languages = withContext(Dispatchers.IO) {
            try {
                tribixbite.cleverkeys.prefs.LayoutsPreference.loadLayoutsWithBindings(resources, prefs)
                    .languages.filterNotNull().distinct()
            } catch (e: Exception) {
                android.util.Log.w(SettingsActivity.TAG, "Could not read layout language bindings", e)
                emptyList()
            }
        }
        boundLayoutLanguages = languages
    }
}

/**
 * Display name for a dictionary language code in the app's UI language, e.g. "Spanish (Español)"
 * under English and "Spanyol (Español)" under Hungarian; the "none" sentinel is the translated
 * "None". Replaces a hand-written English table (device finding 2026-09-29, fa/hu) — see
 * [LanguageDisplayNames].
 */
internal fun SettingsActivity.getLanguageDisplayName(code: String): String =
    if (code == LanguageDisplayNames.NONE) getString(R.string.common_none)
    else LanguageDisplayNames.displayName(code, resources.configuration.locales[0])

/**
 * Outcome of the last language-pack import, as shown under the Import button.
 *
 * Typed for the same reason as [GifImportStatus]: the section used to colour the line with
 * `status.startsWith("Error")`, which silently breaks the moment the message is translated.
 * The variant decides the colour; [message] is pure, translatable copy.
 */
sealed interface LanguagePackImportStatus {
    val message: String

    /** A successful import. Rendered in the primary colour. */
    data class Imported(override val message: String) : LanguagePackImportStatus

    /** A failed import; [message] is the reason. Rendered in the error colour. */
    data class Failed(override val message: String) : LanguagePackImportStatus
}

internal fun SettingsActivity.importLanguagePack() {
    languagePackImportStatus = null
    try {
        languagePackImportLauncher.launch(arrayOf("application/zip", "application/x-zip-compressed", "*/*"))
    } catch (e: Exception) {
        toastFilePickerFailed(e)
    }
}

internal fun SettingsActivity.performLanguagePackImport(uri: Uri) {
    val _self = this
    lifecycleScope.launch {
        try {
            val manager = LanguagePackManager.getInstance(_self)
            // Unzips, validates and installs a whole dictionary: never on the main thread.
            when (val result = withContext(Dispatchers.IO) { manager.importLanguagePack(uri) }) {
                is ImportResult.Success -> {
                    val words = result.manifest.wordCount
                    languagePackImportStatus = LanguagePackImportStatus.Imported(
                        resources.getQuantityString(
                            R.plurals.multilang_pack_imported_status, words, result.manifest.name, words
                        )
                    )
                    refreshInstalledLanguagePacks()
                    refreshAvailableSecondaryLanguages()
                    CleverKeysService.onLanguagePackChanged(result.manifest.code)
                    Toast.makeText(
                        _self,
                        getString(R.string.multilang_pack_imported_toast, result.manifest.name),
                        Toast.LENGTH_SHORT
                    ).show()
                    // Measure the new pack for CTC eligibility now, off the main thread, rather
                    // than leaving it to the first swipe's background scheduler: the user is
                    // here, the file is hot, and the swipe-engine card can then tell them the
                    // truth immediately. Idempotent — the swipe path reads the same cached
                    // verdict. See CtcImportedPackSupport for what is being measured and why.
                    val code = result.manifest.code
                    withContext(Dispatchers.IO) { CtcInstalledPacks.evaluateNow(_self, code) }
                }
                is ImportResult.Error -> {
                    // Typed reason → localized text; the English log text stays in logcat.
                    android.util.Log.w(SettingsActivity.TAG, "Language pack import refused: ${result.message}")
                    val reason = result.failure.render(ResourcesResultText(resources))
                    languagePackImportStatus = LanguagePackImportStatus.Failed(reason)
                    Toast.makeText(
                        _self,
                        getString(R.string.common_import_failed_detail, reason),
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
        } catch (e: Exception) {
            android.util.Log.e(SettingsActivity.TAG, "Language pack import failed", e)
            val detail = ioFailureText(e)
            languagePackImportStatus = LanguagePackImportStatus.Failed(detail)
            Toast.makeText(_self, getString(R.string.common_import_failed_detail, detail), Toast.LENGTH_SHORT).show()
        }
    }
}

internal fun SettingsActivity.deleteLanguagePack(code: String) {
    val _self = this
    lifecycleScope.launch {
        try {
            val manager = LanguagePackManager.getInstance(_self)
            if (withContext(Dispatchers.IO) { manager.deletePack(code) }) {
                // Drop the CTC eligibility verdict with the pack. A later reimport of the same
                // language could otherwise restore identical bytes whose mtime happens to match
                // the stored fingerprint and inherit a stale measurement.
                CtcInstalledPacks.invalidate(_self, code)
                refreshInstalledLanguagePacks()
                refreshAvailableSecondaryLanguages()
                if (!LanguageAvailability.isAvailable(_self, code)) deselectLanguage(code)
                // Still selectable: the bundled dictionary takes over from the deleted pack.
                CleverKeysService.onLanguagePackChanged(code)
                Toast.makeText(_self, getString(R.string.multilang_pack_deleted), Toast.LENGTH_SHORT).show()
            }
        } catch (e: Exception) {
            android.util.Log.e(SettingsActivity.TAG, "Language pack delete failed", e)
            Toast.makeText(
                _self,
                getString(R.string.common_delete_failed_detail, ioFailureText(e)),
                Toast.LENGTH_SHORT
            ).show()
        }
    }
}

/**
 * Stop using [code], whose dictionary is gone. Left selected, it gave a keyboard with no
 * suggestions while the dropdown, which no longer lists it, showed its first entry as chosen.
 */
private fun SettingsActivity.deselectLanguage(code: String) {
    val deselected = LanguageToggle.deselect(
        code = code,
        primary = primaryLanguage,
        primaryAlt = primaryLanguageAlt,
        secondary = secondaryLanguage,
        secondaryAlt = secondaryLanguageAlt,
        none = LanguageDisplayNames.NONE,
        available = detectAvailableV2Dictionaries(),
    )
    if (deselected.primary != primaryLanguage) {
        primaryLanguage = deselected.primary
        saveSetting("pref_primary_language", primaryLanguage)
    }
    if (deselected.primaryAlt != primaryLanguageAlt) {
        primaryLanguageAlt = deselected.primaryAlt
        saveSetting("pref_primary_language_alt", primaryLanguageAlt)
    }
    if (deselected.secondary != secondaryLanguage) {
        secondaryLanguage = deselected.secondary
        saveSetting("pref_secondary_language", secondaryLanguage)
    }
    if (deselected.secondaryAlt != secondaryLanguageAlt) {
        secondaryLanguageAlt = deselected.secondaryAlt
        saveSetting("pref_secondary_language_alt", secondaryLanguageAlt)
    }
}

/**
 * Read an installed pack's NOTICE.txt off the main thread and hand it to [onLoaded] on the
 * main thread: the text (capped by [LanguagePackManager.readNotice]) or null when the pack kept
 * none — packs built before 2026-09-27, or imported by an app version that dropped the member.
 */
internal fun SettingsActivity.loadLanguagePackNotice(code: String, onLoaded: (String?) -> Unit) {
    val manager = LanguagePackManager.getInstance(this)
    lifecycleScope.launch {
        val text = withContext(Dispatchers.IO) { manager.readNotice(code) }
        onLoaded(text)
    }
}

internal fun SettingsActivity.refreshInstalledLanguagePacks() {
    // Scans every pack directory, reads its manifest and validates its dictionary: disk work,
    // off the main thread (round 21 — loadCurrentSettings() runs this from the Settings
    // activity's main-thread start-up, once per installed pack).
    lifecycleScope.launch {
        val read = withContext(Dispatchers.IO) {
            try {
                val manager = LanguagePackManager.getInstance(this@refreshInstalledLanguagePacks)
                val packs = manager.getInstalledPacks()
                // gh #184: an installed pack the loader refuses (e.g. over the word cap) says so.
                val problems = packs.mapNotNull { pack ->
                    manager.installedDictionaryProblem(pack.code)?.let { pack.code to it }
                }.toMap()
                packs to problems
            } catch (e: Exception) {
                emptyList<LanguagePackManifest>() to emptyMap<String, tribixbite.cleverkeys.PackImportFailure>()
            }
        }
        installedLanguagePacks = read.first
        languagePackProblems = read.second
    }
}
