package tribixbite.cleverkeys

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import org.junit.Test
import java.io.File

/**
 * "Complete privacy (no network access)" — the pledge, enforced where the code ships
 * (2026-12-17 audit).
 *
 * [ReleasePackagingDriftTest] states this promise but **skips itself in this fork**: its `@Before`
 * requires `fastlane/` and the F-Droid recipe, neither of which is vendored here. So the app's most
 * user-visible claim was checked nowhere that runs, and the skipped copy's permission allowlist had
 * also gone stale (three entries; the manifest declares five since the 2026-11-04 recogniser
 * decision). This class is the always-on half: the artifact this repository produces, against the
 * data in [NetworkPledge].
 *
 * Project root as CWD, like the other repo-scanning tests.
 */
class NetworkPledgeTest {

    private val manifest = File("AndroidManifest.xml")

    private fun read(path: String): String {
        val file = File(path)
        check(file.exists()) { "${file.path} not found — drift test must run with project root as CWD." }
        return file.readText()
    }

    @Test
    fun theReleaseManifestDeclaresExactlyTheRecordedPermissions() {
        val declared = NetworkPledge.declaredPermissions(read("AndroidManifest.xml"))
        assertWithMessage(
            "a permission the pledge does not account for: if the app needs it, add it to " +
                "NetworkPledge.ALLOWED_PERMISSIONS with the reason the manifest gives"
        ).that(declared).isEqualTo(NetworkPledge.ALLOWED_PERMISSIONS)
    }

    @Test
    fun nothingObservesConnectivity() {
        val declared = NetworkPledge.declaredPermissions(read("AndroidManifest.xml"))
        for (forbidden in NetworkPledge.FORBIDDEN_PERMISSIONS) {
            assertWithMessage("the pledge forbids $forbidden — nothing here observes the network")
                .that(declared).doesNotContain(forbidden)
        }
    }

    @Test
    fun theDebugOverlayAddsNoPermission() {
        // The overlay merges into the debug APK; an instrumented-test convenience must not be able
        // to become a shipped capability.
        val overlay = File("src/debug/AndroidManifest.xml")
        if (!overlay.isFile) return
        assertThat(NetworkPledge.declaredPermissions(overlay.readText())).isEmpty()
    }

    @Test
    fun productionCodeCallsNoNetworkApi() {
        // A missing INTERNET permission would not even stop this: the app asks for it now, for the
        // recogniser. The claim that survives is the stronger one — no client in this source.
        val offenders = NetworkPledge.networkApiOffenders()
        assertWithMessage(
            "production Kotlin must not reference a network API — the INTERNET permission is for " +
                "the system speech recogniser, not for a client in this app"
        ).that(offenders).isEmpty()
    }

    @Test
    fun noNetworkClientLibraryIsOnTheCompileClasspath() {
        // A dependency would bring the API the previous test bans, but not the import text it
        // greps for (`Retrofit`, `OkHttpClient` live in their own namespaces).
        val build = read("build.gradle")
        for (library in listOf("com.squareup.okhttp3", "com.squareup.retrofit2", "com.android.volley", "io.ktor")) {
            assertWithMessage("$library is a network client and contradicts the pledge")
                .that(build).doesNotContain(library)
        }
    }

    @Test
    fun noUserFacingStringDeniesTheNetworkPermission() {
        // Until 2026-12-17 the language-pack row told the user, in all 21 locales, that importing
        // packs needs "no internet permission". That was true when it was written and false from
        // 2026-11-04, when INTERNET arrived for the recogniser — a claim in the settings UI
        // contradicted by the app's own manifest. The copy now says what actually holds (the
        // keyboard never fetches packs itself), and this pins it: while INTERNET is declared, no
        // user-facing string may mention the Internet at all without someone reviewing the wording.
        val manifest = read("AndroidManifest.xml")
        if ("android.permission.INTERNET" !in manifest) return
        val offenders = mutableListOf<String>()
        File("res").listFiles { file -> file.isDirectory && file.name.startsWith("values") }
            .orEmpty()
            .mapNotNull { File(it, "strings.xml").takeIf(File::isFile) }
            .sortedBy { it.path }
            .forEach { file ->
                Regex("""<string name="([^"]+)">(.*?)</string>""", RegexOption.DOT_MATCHES_ALL)
                    .findAll(file.readText())
                    .forEach { match ->
                        val name = match.groupValues[1]
                        val text = match.groupValues[2]
                        if (text.contains("internet", ignoreCase = true)) {
                            offenders += "${file.path}: $name"
                        }
                    }
            }
        assertWithMessage(
            "a user-facing string discusses the Internet while the app declares INTERNET — " +
                "review the wording against the recogniser exception"
        ).that(offenders).isEmpty()
    }

    @Test
    fun theRecogniserExceptionIsRecordedWhereTheManifestDeclaresIt() {
        // The pinned reason, not just the permission: if someone keeps INTERNET but rewrites the
        // rationale away, the next reader loses the only place that says why an offline keyboard
        // asks for it.
        val xml = read("AndroidManifest.xml")
        val block = xml.substringBefore("<uses-permission android:name=\"android.permission.INTERNET\"/>")
            .takeLast(1200)
        assertThat(block).contains("speech recogniser")
    }
}
