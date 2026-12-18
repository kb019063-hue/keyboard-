package tribixbite.cleverkeys.clipboard

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import org.junit.Test
import java.io.File

/**
 * The private-clipboard exposure gate, as a registry (2026-12-17 audit).
 *
 * Private copy exists so that a clip's plaintext never reaches the OS clipboard — readable by the
 * foreground app, other clipboard managers and system processes. Two places in the app may put a
 * stored clip's text there anyway, and both ask first (`copyEntryToSystemClipboard` for a private
 * row, `exposeEditSelection` for a cut/copy inside a private entry's inline editor). Every other
 * `setPrimaryClip` in the app writes something that is NOT a stored clipping.
 *
 * That was documented but untested. This test is the registry: a new `setPrimaryClip` anywhere in
 * main fails here until the author records why it cannot carry private content — which is the
 * moment to notice that it can.
 */
class PrivateClipboardExposureGateTest {

    private val root = File("src/main/kotlin")
    private val historyViewPath = "src/main/kotlin/tribixbite/cleverkeys/clipboard/ClipboardHistoryView.kt"

    /**
     * Every file in main that writes the OS clipboard, and why a private entry's content cannot
     * reach that write. Editing this map is the audit step.
     */
    private val writers = mapOf(
        "KeyEventHandler.kt" to
            "media paste fallback (returns false for a private entry before the write) and the " +
            "process-text result the user explicitly asked to copy",
        "KeyboardReceiver.kt" to
            "GIF actions only: the GIF's URL, its file URI and its keywords — never a stored clip",
        "clipboard/ClipboardHistoryService.kt" to
            "the URL-sanitizer write-back and the clipboard clear, both driven by the SYSTEM " +
            "clipboard's own text; privateCopy/addPrivateClip never write at all",
        "clipboard/ClipboardHistoryView.kt" to
            "the gated path: copyEntryToSystemClipboard (confirms for a private row), " +
            "exposeEditSelection (confirms while editing a private entry) and the confirm dialog's " +
            "positive branch",
        "ui/settings/SettingsInfoCards.kt" to "version string and key-speed diagnostics",
        "ui/settings/SettingsDialogs.kt" to "swipe-trace JSON the user tapped Copy on",
        "activities/SwipeDebugActivity.kt" to "debug trace text for one swipe",
    )

    private fun source(path: String): String {
        val file = File(path)
        check(file.exists()) { "${file.path} not found — drift test must run with project root as CWD." }
        return file.readText()
    }

    /** The text of one member function, cut at the next member declaration (4-space indent). */
    private fun bodyOf(source: String, signature: String): String {
        val start = source.indexOf(signature)
        check(start >= 0) { "`$signature` not found — was the method renamed?" }
        val rest = source.substring(start + signature.length)
        val next = Regex("\n {4}[a-zA-Z@]").find(rest)
        return if (next == null) rest else rest.substring(0, next.range.first)
    }

    private fun writesClipboard(text: String) =
        text.contains("setPrimaryClip(") || Regex("\\.primaryClip\\s*=").containsMatchIn(text)

    @Test
    fun everyClipboardWriterInMainIsRecordedWithAReason() {
        val unrecorded = ArrayList<String>()
        for (file in root.walkTopDown().filter { it.isFile && it.extension == "kt" }) {
            if (!writesClipboard(file.readText())) continue
            val key = file.path.removePrefix("src/main/kotlin/tribixbite/cleverkeys/")
            if (key !in writers) unrecorded += key
        }
        assertWithMessage(
            "a new setPrimaryClip needs an audit row: can the text it writes be a private " +
                "clipping's content? If yes, route it through the private-exposure confirmation"
        ).that(unrecorded).isEmpty()
    }

    @Test
    fun theRegistryHasNoStaleRows() {
        for ((key, reason) in writers) {
            val file = File("src/main/kotlin/tribixbite/cleverkeys/$key")
            assertWithMessage("$key is recorded but no longer exists").that(file.exists()).isTrue()
            assertWithMessage("$key is recorded but no longer writes the clipboard — drop the row")
                .that(writesClipboard(file.readText())).isTrue()
            assertThat(reason.length).isGreaterThan(20)
        }
    }

    @Test
    fun aStoredClipsTextLeavesTheHistoryViewOnlyThroughTheGate() {
        val file = source(historyViewPath)
        val copyEntry = bodyOf(file, "fun copyEntryToSystemClipboard(")
        val confirm = bodyOf(file, "fun confirmPrivateExposure(")
        val write = bodyOf(file, "fun writeToSystemClipboard(")

        // The confirm-if-private branch: ask first, write only in the else branch and only after
        // the user said yes (the dialog's positive button).
        assertThat(copyEntry).contains("if (entry.isPrivate)")
        assertThat(copyEntry.substringBefore("} else {")).contains("confirmPrivateExposure(entry.content)")
        assertThat(copyEntry.substringAfter("} else {")).contains("writeToSystemClipboard(entry.content)")
        assertThat(confirm).contains("writeToSystemClipboard(text)")
        // The writer itself takes the text from its caller — it must never decide on its own.
        assertThat(write).contains("setPrimaryClip(")

        // Exactly one call site in the non-private branch plus the confirmed one: any third caller
        // would be a new path onto the OS clipboard and has to go through this test.
        val calls = Regex("writeToSystemClipboard\\(").findAll(file).count()
        assertThat(calls).isEqualTo(3) // declaration + copyEntryToSystemClipboard + confirm dialog
    }

    @Test
    fun theInlineEditorsCutAndCopyAreGatedToo() {
        val expose = bodyOf(source(historyViewPath), "fun exposeEditSelection(")
        assertThat(expose).contains("if (editingIsPrivate)")
        assertThat(expose.substringBefore("} else {")).doesNotContain("setPrimaryClip(")
        assertThat(expose.substringAfter("} else {")).contains("setPrimaryClip(")
    }

    @Test
    fun thePrivateCopyPathNeverWritesTheSystemClipboard() {
        val service = source("src/main/kotlin/tribixbite/cleverkeys/clipboard/ClipboardHistoryService.kt")
        for (signature in listOf("fun privateCopy(", "fun addPrivateClip(")) {
            assertWithMessage("$signature must not put the clip on the OS clipboard")
                .that(writesClipboard(bodyOf(service, signature))).isFalse()
        }
    }
}
