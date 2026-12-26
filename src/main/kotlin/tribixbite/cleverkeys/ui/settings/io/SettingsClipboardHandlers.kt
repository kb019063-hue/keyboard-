package tribixbite.cleverkeys.ui.settings.io

import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import androidx.localbroadcastmanager.content.LocalBroadcastManager
import tribixbite.cleverkeys.AtomicFileWrite
import tribixbite.cleverkeys.R
import tribixbite.cleverkeys.SettingsActivity
import tribixbite.cleverkeys.clipboard.sanitize.RulesetParser
import tribixbite.cleverkeys.clipboard.sanitize.SanitizationConfig
import tribixbite.cleverkeys.ui.settings.saveSetting

/** What the custom sanitisation ruleset file says, read off the main thread (round 21). */
private sealed interface CustomRulesRead {
    /** No ruleset file on disk: the status line falls back to the URI note. */
    data object Absent : CustomRulesRead
    data class Loaded(val providers: Int) : CustomRulesRead
    data class Malformed(val detail: String) : CustomRulesRead
}

/**
 * The status line under the custom-rules picker. Reading and JSON-parsing the file is disk
 * work, so it runs on [Dispatchers.IO] (round 21): this is called from `loadCurrentSettings()`,
 * which the Settings activity runs on the main thread when the screen opens. The row's text
 * still lands on the caller's (main) thread, and a file on disk still wins over the URI note
 * exactly as before.
 */
internal fun SettingsActivity.recomputeCustomRulesStatus() {
    val customFile = SanitizationConfig.customFile(this)
    val uriChosen = clipboardCustomRulesUri != null
    lifecycleScope.launch {
        val read = withContext(Dispatchers.IO) {
            if (!customFile.exists()) {
                CustomRulesRead.Absent
            } else {
                try {
                    CustomRulesRead.Loaded(RulesetParser.fromJson(customFile.readText()).providers.size)
                } catch (e: Exception) {
                    CustomRulesRead.Malformed(e.message.orEmpty())
                }
            }
        }
        clipboardCustomRulesStatus = when (read) {
            is CustomRulesRead.Loaded -> resources.getQuantityString(
                R.plurals.clipboard_rules_providers_loaded, read.providers, read.providers
            )
            is CustomRulesRead.Malformed ->
                // TODO(i18n): the parser's detail message is English.
                getString(R.string.clipboard_rules_saved_malformed, read.detail)
            CustomRulesRead.Absent ->
                if (uriChosen) getString(R.string.clipboard_rules_uri_no_copy) else ""
        }
    }
}

/**
 * Notify the running ClipboardHistoryService that the active sanitization
 * ruleset has changed (toggle flip OR custom-rules import). The service
 * invalidates its cached SanitizationConfig so the next clipboard insert
 * sees the fresh state.
 */
internal fun SettingsActivity.notifySanitizationRulesChanged() {
    LocalBroadcastManager.getInstance(this)
        .sendBroadcast(Intent(SettingsActivity.ACTION_SANITIZATION_RULES_CHANGED))
}

/**
 * SAF picker callback — reads the user-selected JSON, validates by parsing,
 * copies into app private dir for resilience against grant revocation,
 * persists the URI, and broadcasts a cache-invalidation signal.
 *
 * Failure modes:
 *   - Stream open fails → status text + Toast, on-disk copy untouched
 *   - JSON malformed    → status text + Toast, on-disk copy untouched
 *   - 0 providers       → status text only (R.string.clipboard_rules_zero_providers),
 *                         on-disk copy untouched (parser accepted but content useless)
 *   - Copy fails        → status text + Toast (R.string.clipboard_rules_save_failed),
 *                         on-disk copy untouched (round 22: the write is atomic)
 *
 * In every failure case the previous valid file (if any) is retained — including a failure
 * *during* the copy itself, which is why that copy is atomic (round 22): the old code truncated
 * the file first, so a killed process or a full disk left a half-written ruleset and destroyed
 * the valid one. A failed copy now says so (`clipboard_rules_save_failed`) and leaves the old
 * rules in force; the chosen URI is still recorded, so the sanitizer keeps reading it directly
 * while its grant lasts.
 */
internal fun SettingsActivity.handleCustomRulesPicked(uri: Uri) {
    val _self = this
    lifecycleScope.launch {
        try {
            val json = withContext(Dispatchers.IO) {
                contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
                    ?: run {
                        // The URI goes to logcat only; the exception message is shown in the
                        // status line (clipboard_rules_invalid_detail), so it is localized.
                        android.util.Log.w(SettingsActivity.TAG, "Could not open custom rules URI: $uri")
                        throw IOException(getString(R.string.clipboard_rules_open_failed))
                    }
            }

            // Validate by parsing — rejects malformed JSON / unsupported schema.
            val parsed = RulesetParser.fromJson(json)
            if (parsed.providers.size == 0) {
                // Direct write here: recomputeCustomRulesStatus reads on-disk
                // state, but we deliberately did NOT writeText for this branch
                // (parser accepted but content is useless), so the helper has
                // nothing to summarise. This is the one allowed deviation.
                clipboardCustomRulesStatus = getString(R.string.clipboard_rules_zero_providers)
                return@launch
            }

            // Copy to app-private dir for resilience against SAF grant revocation.
            // Round 22: all-or-nothing (AtomicFileWrite), not writeText. writeText truncated the
            // target before writing, so a process kill or a full disk between the two left a
            // truncated ruleset and destroyed the valid one this copy exists to protect — the
            // opposite of the promise in this function's KDoc. A failed copy now leaves the
            // previous ruleset in place and says so, instead of silently disabling the user's
            // clipboard sanitisation.
            val customFile = SanitizationConfig.customFile(_self)
            val copied = withContext(Dispatchers.IO) {
                AtomicFileWrite.writeText(customFile, json)
            }
            if (!copied) {
                // The chosen file is still recorded as the URI below, so the sanitizer keeps
                // reading it directly while the grant lasts; only the private copy is missing.
                clipboardCustomRulesStatus = getString(R.string.clipboard_rules_save_failed)
                Toast.makeText(_self, R.string.clipboard_rules_save_failed, Toast.LENGTH_LONG).show()
                return@launch
            }

            // Persist URI for diagnostics + reload.
            saveSetting("clipboard_custom_rules_uri", uri.toString())
            clipboardCustomRulesUri = uri.toString()
            // Single source of truth for status text — same on-disk file
            // produces the same status regardless of code path (picker
            // success vs. activity recreate). In-session filename display
            // dropped for consistency; user sees the filename in the SAF
            // picker UI itself.
            recomputeCustomRulesStatus()

            notifySanitizationRulesChanged()
        } catch (e: Exception) {
            android.util.Log.w(SettingsActivity.TAG, "Custom rules import failed", e)
            // TODO(i18n): the parser/IO detail message is English.
            clipboardCustomRulesStatus = getString(R.string.clipboard_rules_invalid_detail, e.message.orEmpty())
            Toast.makeText(_self, R.string.clipboard_rules_invalid, Toast.LENGTH_LONG).show()
        }
    }
}

/** The "• Imported: N entries" / "• Skipped: N duplicates" lines shared by both clipboard imports. */
private fun SettingsActivity.clipboardImportCountLines(imported: Int, skipped: Int): List<String> = listOf(
    resources.getQuantityString(R.plurals.clipboard_backup_imported_entries, imported, imported),
    resources.getQuantityString(R.plurals.clipboard_backup_skipped_duplicates, skipped, skipped),
)

internal fun SettingsActivity.exportClipboardHistory() {
    try {
        clipboardExportLauncher.launch(exportName("cleverkeys-clipboard.json", "application/json"))
    } catch (e: Exception) {
        toastFilePickerFailed(e)
    }
}

internal fun SettingsActivity.importClipboardHistory() {
    try {
        clipboardImportLauncher.launch(arrayOf("application/json", "*/*"))
    } catch (e: Exception) {
        toastFilePickerFailed(e)
    }
}

internal fun SettingsActivity.exportClipboardZip() {
    try {
        clipboardZipExportLauncher.launch(
            exportName("cleverkeys-clipboard-full.zip", "application/zip")
        )
    } catch (e: Exception) {
        toastFilePickerFailed(e)
    }
}

internal fun SettingsActivity.importClipboardZip() {
    try {
        clipboardZipImportLauncher.launch(arrayOf("application/zip", "application/x-zip-compressed", "*/*"))
    } catch (e: Exception) {
        toastFilePickerFailed(e)
    }
}

internal fun SettingsActivity.performClipboardExport(uri: Uri, plaintextOptOut: Boolean = false) {
    lifecycleScope.launch {
        backupRestoreViewModel.isProcessing = true
        try {
            backupRestoreManager.encryptionPolicy = exportPolicy(plaintextOptOut)
            val result = withContext(Dispatchers.IO) {
                backupRestoreManager.exportClipboardHistory(uri)
            }
            val parts = buildList {
                add(
                    resources.getQuantityString(
                        R.plurals.clipboard_backup_exported_entries, result.exportedCount, result.exportedCount
                    )
                )
                add(getString(R.string.common_file_name, uri.lastPathSegment.orEmpty()))
                add(getString(R.string.clipboard_backup_json_scope))
                // #156: a plaintext export omits private entries; tell the user how to include them.
                if (result.privateSkipped > 0) {
                    add(
                        resources.getQuantityString(
                            R.plurals.clipboard_backup_private_excluded_export,
                            result.privateSkipped, result.privateSkipped,
                        )
                    )
                }
            }
            showIoResult(
                getString(R.string.clipboard_backup_export_success_title),
                paragraphs(*parts.toTypedArray()),
            )
        } catch (e: Exception) {
            android.util.Log.e(SettingsActivity.TAG, "Clipboard export failed", e)
            showIoFailure(
                R.string.clipboard_backup_export_failed_title, R.string.clipboard_backup_export_failed, e
            )
        } finally {
            backupRestoreViewModel.isProcessing = false
        }
    }
}

internal fun SettingsActivity.performClipboardImport(uri: Uri, retryPassphrase: CharArray? = null) {
    lifecycleScope.launch {
        backupRestoreViewModel.isProcessing = true
        if (retryPassphrase == null) primeImport()
        try {
            val result = withContext(Dispatchers.IO) {
                backupRestoreManager.importClipboardHistory(uri)
            }
            val message = buildString {
                appendLine(getString(R.string.clipboard_backup_import_completed))
                appendLine()
                clipboardImportCountLines(result.importedCount, result.skippedCount).forEach { appendLine(it) }
                if (result.sourceVersion != "unknown") {
                    appendLine(getString(R.string.backup_result_source_version, result.sourceVersion))
                }
                appendLine()
                append(getString(R.string.clipboard_backup_import_merge_note))
            }
            showIoResult(getString(R.string.clipboard_backup_import_success_title), message)
        } catch (e: tribixbite.cleverkeys.BackupRestoreManager.BackupDecryptException) {
            promptForPassphrase(
                e, retryPassphrase,
                R.string.clipboard_backup_import_failed_title, R.string.clipboard_backup_import_failed,
            ) { entered ->
                backupRestoreManager.setImportPassphraseOverride(entered)
                performClipboardImport(uri, entered)
            }
        } catch (e: Exception) {
            android.util.Log.e(SettingsActivity.TAG, "Clipboard import failed", e)
            showIoFailure(
                R.string.clipboard_backup_import_failed_title, R.string.clipboard_backup_import_failed, e
            )
        } finally {
            backupRestoreViewModel.isProcessing = false
        }
    }
}

internal fun SettingsActivity.performClipboardZipExport(uri: Uri, plaintextOptOut: Boolean = false) {
    lifecycleScope.launch {
        backupRestoreViewModel.isProcessing = true
        try {
            backupRestoreManager.encryptionPolicy = exportPolicy(plaintextOptOut)
            val result = withContext(Dispatchers.IO) {
                backupRestoreManager.exportClipboardHistoryZip(uri)
            }
            val message = buildString {
                appendLine(getString(R.string.clipboard_backup_zip_saved))
                appendLine()
                appendLine(getString(R.string.common_file_name, uri.lastPathSegment.orEmpty()))
                appendLine()
                appendLine(
                    resources.getQuantityString(
                        R.plurals.clipboard_backup_zip_entries, result.exportedCount, result.exportedCount
                    )
                )
                appendLine(
                    resources.getQuantityString(
                        R.plurals.clipboard_backup_zip_media_files,
                        result.mediaFilesIncluded, result.mediaFilesIncluded,
                    )
                )
                // #156: a plaintext ZIP omits private entries; tell the user how to include them.
                if (result.privateSkipped > 0) {
                    appendLine()
                    appendLine(
                        resources.getQuantityString(
                            R.plurals.clipboard_backup_zip_private_excluded,
                            result.privateSkipped, result.privateSkipped,
                        )
                    )
                }
                appendLine()
                append(getString(R.string.clipboard_backup_zip_restore_hint))
            }
            showIoResult(getString(R.string.clipboard_backup_zip_export_success_title), message)
        } catch (e: Exception) {
            android.util.Log.e(SettingsActivity.TAG, "Clipboard ZIP export failed", e)
            showIoFailure(
                R.string.clipboard_backup_zip_export_failed_title,
                R.string.clipboard_backup_zip_export_failed,
                e,
            )
        } finally {
            backupRestoreViewModel.isProcessing = false
        }
    }
}

internal fun SettingsActivity.performClipboardZipImport(uri: Uri, retryPassphrase: CharArray? = null) {
    lifecycleScope.launch {
        backupRestoreViewModel.isProcessing = true
        if (retryPassphrase == null) primeImport()
        try {
            val result = withContext(Dispatchers.IO) {
                backupRestoreManager.importClipboardHistoryZip(uri)
            }
            val message = buildString {
                appendLine(getString(R.string.clipboard_backup_zip_import_completed))
                appendLine()
                clipboardImportCountLines(result.importedCount, result.skippedCount).forEach { appendLine(it) }
                appendLine(getString(R.string.backup_result_media_restored, result.mediaFilesRestored))
                if (result.sourceVersion != "unknown") {
                    appendLine(getString(R.string.backup_result_source_version, result.sourceVersion))
                }
                appendLine()
                append(getString(R.string.clipboard_backup_zip_media_restored_note))
            }
            showIoResult(getString(R.string.clipboard_backup_zip_import_success_title), message)
        } catch (e: tribixbite.cleverkeys.BackupRestoreManager.BackupDecryptException) {
            promptForPassphrase(
                e, retryPassphrase,
                R.string.clipboard_backup_zip_import_failed_title, R.string.clipboard_backup_zip_import_failed,
            ) { entered ->
                backupRestoreManager.setImportPassphraseOverride(entered)
                performClipboardZipImport(uri, entered)
            }
        } catch (e: Exception) {
            android.util.Log.e(SettingsActivity.TAG, "Clipboard ZIP import failed", e)
            showIoFailure(
                R.string.clipboard_backup_zip_import_failed_title,
                R.string.clipboard_backup_zip_import_failed,
                e,
            )
        } finally {
            backupRestoreViewModel.isProcessing = false
        }
    }
}
