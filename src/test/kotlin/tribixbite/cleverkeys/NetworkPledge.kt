package tribixbite.cleverkeys

/**
 * The app's published no-network pledge, as data (2026-12-17 audit).
 *
 * `release notes v1.0.0 — "Complete privacy (no network access)"` is the most user-visible claim
 * this app makes, and it is a claim about the *artifact*: no network permission beyond the one the
 * system speech recogniser needs, and no network client in the app's own code.
 *
 * Two things were wrong with how it was guarded:
 *
 *  - The only test that checked it, [ReleasePackagingDriftTest], is **skipped in this fork** —
 *    its `@Before` calls [UpstreamArtefacts.require] for `fastlane/` and the F-Droid recipe, which
 *    are not vendored here. So the pledge was unenforced exactly where the code ships.
 *  - That skipped test's permission allowlist predates 2026-11-04: it still expected three
 *    permissions while the manifest declares five (INTERNET and RECORD_AUDIO were added that day,
 *    with their rationale written into the manifest). Had the artefacts returned, the check would
 *    have failed on a decision the owner had already made and documented.
 *
 * The lists live here so both tests read the same data: [NetworkPledgeTest] is the copy that
 * always runs, and [ReleasePackagingDriftTest] keeps the packaging-level checks around it.
 */
object NetworkPledge {

    /**
     * Every `<uses-permission>` the release manifest may declare, with the reason recorded in
     * `AndroidManifest.xml` next to each. A new entry here is a deliberate act: the test fails
     * until someone adds it *and* can say why the app needs it.
     */
    val ALLOWED_PERMISSIONS = setOf(
        // Haptics.
        "android.permission.VIBRATE",
        // 2026-11-04 (owner decision): the mic key hands audio to the DEVICE's speech recogniser,
        // and a recogniser that proxies recognition under the caller's UID needs this to answer.
        // Nothing in this app's own source opens a socket — pinned by NETWORK_API_PATTERNS below.
        "android.permission.INTERNET",
        // Dictation capture, only while a session is running.
        "android.permission.RECORD_AUDIO",
        // The system personal dictionary the suggestion pipeline reads.
        "android.permission.READ_USER_DICTIONARY",
        // Self-defined signature permission (I-8) gating the pre-26 debug receivers.
        "tribixbite.cleverkeys.permission.SET_DEBUG_MODE",
    )

    /**
     * Connectivity-OBSERVING permissions. These stay forbidden even after INTERNET was allowed:
     * nothing in the app enumerates networks or reads link state, and asking for that ability
     * would contradict the pledge in a way the recogniser does not.
     */
    val FORBIDDEN_PERMISSIONS = listOf(
        "android.permission.ACCESS_NETWORK_STATE",
        "android.permission.ACCESS_WIFI_STATE",
        "android.permission.CHANGE_NETWORK_STATE",
        "android.permission.CHANGE_WIFI_STATE",
    )

    /**
     * Network client APIs. Deliberately narrow — `Uri.parse` + `ACTION_VIEW` (the links in the
     * About screen) hands a URL to the browser and is not network access by this app, so it is
     * not listed.
     */
    val NETWORK_APIS = listOf(
        "java.net.URL",
        "java.net.Socket",
        "java.net.HttpURLConnection",
        "HttpURLConnection",
        "openConnection(",
        "okhttp3",
        "retrofit2",
        "java.net.DatagramSocket",
        "javax.net.ssl",
        "java.net.InetAddress",
    )

    /**
     * Word-boundary-anchored when the pattern ends in a word character, so `java.net.URL` cannot
     * substring-match `java.net.URLDecoder` — a pure string transform with no network capability
     * (this bit the D-2 percent-decode once already).
     */
    val NETWORK_API_PATTERNS: List<Regex> = NETWORK_APIS.map { api ->
        Regex(Regex.escape(api) + if (api.last().isLetterOrDigit()) """\b""" else "")
    }

    /** Declared `<uses-permission>` names, with XML comments stripped first. */
    fun declaredPermissions(xml: String): Set<String> {
        val withoutComments = xml.replace(Regex("""<!--[\s\S]*?-->"""), "")
        return Regex("""<uses-permission[^>]*android:name="([^"]+)"""")
            .findAll(withoutComments)
            .map { it.groupValues[1] }
            .toSet()
    }

    /**
     * Lines of production Kotlin that call a network API, as `path:line: pattern`. Comments are
     * stripped before matching, so the audit notes that *name* these APIs do not count.
     */
    fun networkApiOffenders(sourceRoot: java.io.File = java.io.File("src/main/kotlin")): List<String> {
        val offenders = mutableListOf<String>()
        check(sourceRoot.isDirectory) { "${sourceRoot.path} not found (wrong CWD?)" }
        sourceRoot.walkTopDown().filter { it.isFile && it.extension == "kt" }.forEach { file ->
            file.readLines().forEachIndexed { index, line ->
                val code = line.substringBefore("//")
                for (api in NETWORK_API_PATTERNS) {
                    if (api.containsMatchIn(code)) offenders += "${file.path}:${index + 1}: ${api.pattern}"
                }
            }
        }
        return offenders
    }
}
