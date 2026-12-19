package tribixbite.cleverkeys

import com.google.common.truth.Truth.assertWithMessage
import org.junit.Test
import java.io.File

/**
 * The README's mechanically checkable claims — audit 2026-12-17.
 *
 * The README is the first thing a contributor reads and the only place several promises live: the
 * toolchain versions, the six Python generators the build shells out to, the clipboard defaults
 * table, and "no source file opens a socket". None of it was pinned by a test, so every claim could
 * drift silently — and one already had: the generator list said `normalize_apk.py`, which is not at
 * the repo root (`scripts/normalize_apk.py`), so a reader following it got "No such file".
 *
 * Each assertion below reads the *source of truth* (the wrapper properties, `build.gradle`,
 * `Config.kt`, the workflows) and then requires the README to say the same thing. Drift in either
 * direction fails: change the SDK and the README must follow; change the README and it must still
 * be true.
 *
 * Claims deliberately NOT checked here: APK size, class counts ("~65-class subset", "22 classes"),
 * because they are approximations whose exact value depends on how the filters expand; and
 * anything about upstream's repository.
 */
class ReadmeClaimTest {

    private fun read(path: String): String {
        val file = File(path)
        check(file.exists()) { "${file.path} not found — drift test must run with project root as CWD." }
        return file.readText()
    }

    private fun readme(): String = read("README.md")

    @Test
    fun theToolchainLineSaysWhatTheBuildSays() {
        val readme = readme()
        val wrapper = read("gradle/wrapper/gradle-wrapper.properties")
        val gradle = Regex("""gradle-([\d.]+)-bin\.zip""").find(wrapper)!!.groupValues[1]
        val build = read("build.gradle")
        val agp = Regex("""id 'com\.android\.application' version '([\d.]+)'""")
            .find(build)!!.groupValues[1]
        val kotlin = Regex("""id 'org\.jetbrains\.kotlin\.android' version '([\d.]+)'""")
            .find(build)!!.groupValues[1]
        // The DSL lines only: `build.gradle` also *discusses* minSdk 21 in an ARC-113 comment.
        val compileSdk = Regex("""(?m)^\s*compileSdk (\d+)\s*$""").find(build)!!.groupValues[1]
        val minSdk = Regex("""(?m)^\s*minSdk (\d+)\s*$""").find(build)!!.groupValues[1]

        for ((label, value) in listOf(
            "Gradle" to gradle,
            "AGP" to agp,
            "Kotlin" to kotlin,
            "compileSdk" to compileSdk,
            "minSdk" to minSdk,
        )) {
            assertWithMessage("the README must state $label $value, as the build does")
                .that(readme).contains("$label $value")
        }
        assertWithMessage("the README's Java target line is gone")
            .that(readme).contains("Java 11 target")
    }

    @Test
    fun everyBuildTimeScriptIsListedAndExistsThere() {
        val readme = readme()
        val scripts = listOf(
            "scripts/generate_binary_dict.py",
            "scripts/generate_binary_contractions.py",
            "scripts/generate_settings_search_index.py",
            "scripts/generate_compose_bin.py",
            "tools/check_layout.py",
            "scripts/normalize_apk.py",
        )
        val missing = mutableListOf<String>()
        for (script in scripts) {
            if (!File(script).isFile) missing += "$script: no such file"
            if (!readme.contains(script)) missing += "$script: not named in the README"
        }
        assertWithMessage("every generator the build shells out to must exist at the path the " +
            "README gives it").that(missing).isEmpty()
        assertWithMessage("the README still lists a bare normalize_apk.py, which is not at the " +
            "repo root").that(readme).doesNotContain("`normalize_apk.py`")
    }

    @Test
    fun theClipboardDefaultsTableMatchesConfig() {
        val readme = readme()
        val config = read("src/main/kotlin/tribixbite/cleverkeys/Config.kt")
        val constants = listOf(
            "CLIPBOARD_HISTORY_LIMIT",
            "CLIPBOARD_HISTORY_DURATION",
            "CLIPBOARD_MAX_ITEM_SIZE_KB",
            "CLIPBOARD_LIMIT_TYPE",
            "CLIPBOARD_PINNED_ENABLED",
            "CLIPBOARD_TODO_ENABLED",
        )
        val offenders = mutableListOf<String>()
        for (name in constants) {
            val match = Regex("""const val $name = "?(-?[\w]+)"?""").find(config)
            if (match == null) {
                offenders += "$name: no Defaults constant"
                continue
            }
            val value = match.groupValues[1]
            val row = readme.lines().firstOrNull { it.contains("`$name`") }
            if (row == null || !row.contains("`$value`")) {
                offenders += "$name: README says ${row ?: "nothing"}, Config says $value"
            }
        }
        // The size limit is named inside the limit-type row rather than getting its own.
        val sizeLimit = Regex("""const val CLIPBOARD_SIZE_LIMIT_MB = "?(\d+)"?""")
            .find(config)!!.groupValues[1]
        assertWithMessage("the README must state CLIPBOARD_SIZE_LIMIT_MB = $sizeLimit")
            .that(readme).contains("CLIPBOARD_SIZE_LIMIT_MB = $sizeLimit")
        assertWithMessage("the README's clipboard table contradicts Config.Defaults")
            .that(offenders).isEmpty()
    }

    @Test
    fun nothingInMainOpensASocketOrAnHttpConnection() {
        val forbidden = Regex(
            """java\.net\.Socket|DatagramSocket|ServerSocket|HttpURLConnection|okhttp|OkHttp|""" +
                """\.openConnection\(|InetAddress|WebSocket"""
        )
        val offenders = File("src/main").walkTopDown()
            .filter { it.isFile && (it.extension == "kt" || it.extension == "java") }
            .mapNotNull { file ->
                val hit = forbidden.find(file.readText())
                if (hit == null) null else "${file.path}: ${hit.value}"
            }
            .toList()
        assertWithMessage("src/main opens a socket or an HTTP connection — the README promises no " +
            "source file does").that(offenders).isEmpty()
        assertWithMessage("the README no longer makes the promise this test enforces")
            .that(readme()).contains("no source file\nopens a socket")
    }

    @Test
    fun theDebugKeystoreIsStillCommitted() {
        assertWithMessage("debug.keystore is gone; the README says successive builds install as " +
            "upgrades because it is committed").that(File("debug.keystore").isFile).isTrue()
        assertWithMessage("the README no longer mentions the committed keystore")
            .that(readme()).contains("committed `debug.keystore`")
    }

    @Test
    fun theWorkflowsTheReadmeNamesExistAndKeepTheirTriggers() {
        val readme = readme()
        assertWithMessage("the README names build-apk.yml").that(readme).contains("build-apk.yml")
        assertWithMessage("the README names full-test-suite.yml")
            .that(readme).contains("full-test-suite.yml")

        val build = read(".github/workflows/build-apk.yml")
        assertWithMessage("build-apk.yml no longer runs on every push to a session branch")
            .that(build).contains("'arena/**'")
        assertWithMessage("build-apk.yml no longer builds on main")
            .that(build).contains("- main")

        val suite = read(".github/workflows/full-test-suite.yml")
        assertWithMessage("the full suite lost its nightly schedule")
            .that(Regex("""cron: '[^']+'""").containsMatchIn(suite)).isTrue()
        assertWithMessage("the full suite no longer runs on pull requests")
            .that(suite).contains("pull_request:")
        assertWithMessage("the full suite no longer runs on every merge to main")
            .that(suite).contains("- main")
    }
}
