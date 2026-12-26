package tribixbite.cleverkeys

import com.google.common.truth.Truth.assertWithMessage
import org.junit.Test
import java.io.File

/**
 * Round 21 (2026-12-22): the Settings screen's disk-backed summaries are read off the main
 * thread, and the GIF pane's search text never reaches logcat.
 *
 * `SettingsActivity` calls `loadCurrentSettings()` on the main thread while the screen opens.
 * Four of the summaries it refreshes are disk reads, and one of them — the GIF store's size —
 * is a `walkTopDown()` over every thumbnail and cached animation, one `isFile()`/`length()`
 * syscall per entry (tens of thousands of files for a full pack). Reading them inline stalled
 * the screen before it appeared, and the same GIF walk repeated after every import or removal.
 * Each refresh now computes on `Dispatchers.IO` and publishes its result on the caller's
 * thread; this test pins that arrangement, because nothing else in a pure-JVM run can observe
 * which thread a Compose settings handler used.
 *
 * Source scans for the same reason as `SettingsStartAndBackgroundWorkTest`: the handlers are
 * `SettingsActivity` extensions and need a real Activity to call.
 */
class SettingsStartupDiskWorkTest {

    private val root = File("src/main/kotlin/tribixbite/cleverkeys")
    private fun read(rel: String) = File(root, rel).readText()

    /** Body of `fun [Receiver.]name(`, by brace matching from the declaration. */
    private fun functionBody(src: String, name: String): String {
        val start = Regex("""\bfun (?:\w+\.)?$name\(""").find(src)?.range?.first ?: -1
        check(start >= 0) { "fun $name( not found" }
        val open = src.indexOf('{', start)
        var depth = 0
        for (i in open until src.length) {
            when (src[i]) {
                '{' -> depth++
                '}' -> if (--depth == 0) return src.substring(open, i + 1)
            }
        }
        error("unbalanced braces in fun $name(")
    }

    /**
     * [funName] does its disk work ([diskCall]) inside `withContext(Dispatchers.IO)`, and it
     * still publishes [assignment] — so the Compose state is written after the read returns,
     * on the caller's thread.
     */
    private fun assertReadOffMainThread(
        file: String,
        funName: String,
        diskCall: String,
        assignment: String,
    ) {
        val body = functionBody(read(file), funName)
        val io = body.indexOf("withContext(Dispatchers.IO)")
        assertWithMessage("$funName must run its disk read on Dispatchers.IO").that(io).isAtLeast(0)
        val call = body.indexOf(diskCall)
        assertWithMessage("$funName no longer calls $diskCall — update this pin").that(call).isAtLeast(0)
        assertWithMessage("$funName runs $diskCall outside the IO block").that(call).isGreaterThan(io)
        val write = body.indexOf(assignment)
        assertWithMessage("$funName no longer assigns $assignment — update this pin").that(write).isAtLeast(0)
        assertWithMessage("$funName assigns $assignment before the read finishes").that(write)
            .isGreaterThan(io)
        assertWithMessage("$funName does not launch its read, so it still blocks the caller").that(body)
            .contains("lifecycleScope.launch")
    }

    private val gifHandlers = "ui/settings/io/SettingsGifHandlers.kt"
    private val langHandlers = "ui/settings/io/SettingsLanguagePackHandlers.kt"
    private val clipHandlers = "ui/settings/io/SettingsClipboardHandlers.kt"

    @Test
    fun theGifStoreWalkIsOffTheMainThread() {
        // The expensive one: walkTopDown() over thumbs/ and full/, plus the SQLite pack query.
        assertReadOffMainThread(
            gifHandlers, "refreshInstalledGifPacks", "getTotalStorageUsed()", "gifStorageUsed = "
        )
    }

    @Test
    fun theLanguagePackScanIsOffTheMainThread() {
        assertReadOffMainThread(
            langHandlers, "refreshInstalledLanguagePacks", "getInstalledPacks()", "installedLanguagePacks = "
        )
    }

    @Test
    fun theLayoutBindingsAreParsedOffTheMainThread() {
        assertReadOffMainThread(
            langHandlers, "refreshBoundLayoutLanguages", "loadLayoutsWithBindings", "boundLayoutLanguages = "
        )
    }

    @Test
    fun theCustomRulesFileIsReadOffTheMainThread() {
        assertReadOffMainThread(
            clipHandlers, "recomputeCustomRulesStatus", "RulesetParser.fromJson", "clipboardCustomRulesStatus = "
        )
    }

    @Test
    fun theSecondaryLanguageListIsListedOffTheMainThread() {
        assertReadOffMainThread(
            langHandlers, "refreshAvailableSecondaryLanguages", "detectAvailableV2Dictionaries()",
            "availableSecondaryLanguages = "
        )
    }

    /**
     * The screen's own start-up path must not touch the disk itself: every read it needs is one
     * of the five refreshes above. A new inline read here would bring the stall back without
     * failing any other test.
     */
    @Test
    fun openingSettingsDoesNoDiskWorkInline() {
        val loader = functionBody(read("ui/settings/SettingsPersistence.kt"), "loadCurrentSettings")
        val diskCalls = listOf(
            "walkTopDown", "getTotalStorageUsed(", "getInstalledPacks(", "installedDictionaryProblem(",
            "RulesetParser", "loadLayoutsWithBindings", "LanguageAvailability.availableLanguages",
            "readText(", "readBytes(", "listFiles(", ".exists()",
        )
        val inline = diskCalls.filter { loader.contains(it) }
        assertWithMessage("loadCurrentSettings() touches the disk directly: $inline").that(inline).isEmpty()
        // …and it still asks for each summary, so the screen is not silently left blank.
        for (refresh in listOf(
            "refreshInstalledGifPacks()", "refreshInstalledLanguagePacks()",
            "refreshBoundLayoutLanguages()", "recomputeCustomRulesStatus()",
        )) {
            assertWithMessage("loadCurrentSettings() no longer calls $refresh — update this pin")
                .that(loader).contains(refresh)
        }
    }

    /**
     * The GIF pane's search text is what the user typed. The failure paths used to log it
     * verbatim at warn level, ungated, which puts typed text in logcat — the repo's own rule
     * ("never log typed text ungated") and the reason a keyboard shares no such line.
     */
    @Test
    fun theGifSearchTextNeverReachesLogcat() {
        val src = read("gif/GifDatabase.kt")
        val offending = src.lines().filter { line ->
            line.contains("Log.") && line.contains("ftsQuery") &&
                (line.contains("\$ftsQuery") || line.contains("\${ftsQuery"))
        }
        assertWithMessage("GifDatabase logs the user's GIF search text: $offending").that(offending).isEmpty()
        assertWithMessage("the FTS failure paths should still log something")
            .that(src.contains("FTS search failed")).isTrue()
        assertWithMessage("the FTS failure paths should still log something")
            .that(src.contains("FTS count failed")).isTrue()
    }
}
