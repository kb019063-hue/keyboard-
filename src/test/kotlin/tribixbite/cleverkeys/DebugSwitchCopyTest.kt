package tribixbite.cleverkeys

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Audit guard for the Advanced section's "Debug Information" switch (2026-12-17).
 *
 * The switch said — in all 22 locales — "Show detailed logging and **performance metrics**". Its
 * only effect is `Logs.setDebugEnabled`, i.e. a `LogPrinter` on the app tag: flipping it changes
 * exactly two log lines in logcat (the startup `EditorInfo` dump and the config-migration version
 * line). Nothing measures, aggregates or displays performance: `PerformanceProfiler` is gated on
 * `BuildConfig.DEBUG` (not on this pref, and compiled out of release builds) and the user-visible
 * figures live in the Performance Metrics feature, which is its own opt-in
 * (`privacy_collect_performance`) with its own screen. A user who wanted metrics was flipping the
 * wrong switch.
 *
 * The description now says what the switch does. These tests pin the wording *and* the wiring the
 * wording rests on, so a future change to either side fails here instead of in a user's hands.
 */
class DebugSwitchCopyTest {

    /** Locale suffix (`""` = `res/values`) to the word for "system log" its sentence must name. */
    private val logWord = mapOf(
        "" to "system log",
        "cs" to "systémového protokolu",
        "de" to "Systemprotokoll",
        "es" to "registro del sistema",
        "fa" to "گزارش سیستم",
        "fil" to "system log",
        "fr" to "journal système",
        "hu" to "rendszernaplóba",
        "in" to "log sistem",
        "it" to "registro di sistema",
        "ja" to "システムログ",
        "ko" to "시스템 로그",
        "lv" to "sistēmas žurnālā",
        "nl" to "systeemlogboek",
        "pl" to "dzienniku systemowym",
        "pt" to "registro do sistema",
        "ro" to "jurnalul de sistem",
        "ru" to "системный журнал",
        "tr" to "sistem günlüğüne",
        "uk" to "системний журнал",
        "vi" to "nhật ký hệ thống",
        "zh-rCN" to "系统日志",
    )

    /** The performance-metrics claim each locale used to make, in that locale's own words. */
    private val metricsClaim = mapOf(
        "" to "performance metrics",
        "cs" to "metriky výkonu",
        "de" to "Leistungsmetriken",
        "es" to "métricas de rendimiento",
        "fa" to "سنجه‌های کارایی",
        "fil" to "sukatan ng performance",
        "fr" to "métriques de performance",
        "hu" to "teljesítménymutatók",
        "in" to "metrik kinerja",
        "it" to "metriche delle prestazioni",
        "ja" to "パフォーマンス指標",
        "ko" to "성능 지표",
        "lv" to "veiktspējas metriku",
        "nl" to "prestatiegegevens",
        "pl" to "metryki wydajności",
        "pt" to "métricas de desempenho",
        "ro" to "indicatori de performanță",
        "ru" to "метрики производительности",
        "tr" to "performans ölçümlerini",
        "uk" to "метрики продуктивності",
        "vi" to "số liệu hiệu năng",
        "zh-rCN" to "性能指标",
    )

    private fun stringsFile(locale: String): File =
        if (locale.isEmpty()) File("res/values/strings.xml") else File("res/values-$locale/strings.xml")

    private fun readStrings(locale: String): Map<String, String> {
        val text = stringsFile(locale).readText()
        return Regex("""<string name="([^"]+)"[^>]*>(.*?)</string>""", RegexOption.DOT_MATCHES_ALL)
            .findAll(text)
            .associate { it.groupValues[1] to it.groupValues[2] }
    }

    private fun description(locale: String): String =
        readStrings(locale)["settings_debug_desc"] ?: error("settings_debug_desc missing in $locale")

    private fun mainSources(): List<File> =
        File("src/main/kotlin").walkTopDown().filter { it.isFile && it.extension == "kt" }.toList()

    private fun mainSource(vararg tail: String): File =
        File("src/main/kotlin/" + tail.joinToString("/")).also {
            assertTrue("missing source ${it.path}", it.isFile)
        }

    // ── the sentence ─────────────────────────────────────────────────────────────────────

    @Test
    fun englishDescriptionNamesTheSystemLogAndNotMetrics() {
        val base = description("")
        assertTrue("must say where the details go: $base", base.contains("system log"))
        assertTrue("must say why: $base", base.contains("bug reports"))
        assertFalse(
            "the switch measures nothing; metrics are a separate opt-in: $base",
            Regex("(?i)performance|metric").containsMatchIn(base),
        )
    }

    @Test
    fun noLocaleStillPromisesPerformanceMetrics() {
        for ((locale, claim) in metricsClaim) {
            val text = description(locale)
            assertFalse(
                "[$locale] still claims performance metrics: $text",
                text.contains(claim, ignoreCase = true),
            )
            assertFalse(
                "[$locale] left an English 'performance metrics' behind: $text",
                Regex("(?i)performance metrics|Metrics").containsMatchIn(text),
            )
        }
    }

    @Test
    fun everyLocaleNamesItsOwnWordForTheSystemLog() {
        for ((locale, word) in logWord) {
            assertTrue(
                "[$locale] must name the system log ('$word'): ${description(locale)}",
                description(locale).contains(word),
            )
            if (locale.isNotEmpty()) {
                assertFalse(
                    "[$locale] must be translated, not the English sentence",
                    description(locale) == description(""),
                )
            }
        }
    }

    @Test
    fun theDescriptionCoversEveryLocaleThatShips() {
        val shipped = File("res").listFiles().orEmpty()
            .filter { it.isDirectory && it.name.startsWith("values") && File(it, "strings.xml").isFile }
            .map { it.name.removePrefix("values").removePrefix("-") }
            .toSet()
        assertEquals("a new locale needs a sentence pinned here too", emptySet<String>(), shipped - logWord.keys)
        assertEquals("a pinned locale no longer ships", emptySet<String>(), logWord.keys - shipped)
    }

    // ── the wiring the sentence describes ────────────────────────────────────────────────

    @Test
    fun theSwitchOnlyTurnsOnTheDebugLogStream() {
        val persistence = mainSource("tribixbite", "cleverkeys", "ui", "settings", "SettingsPersistence.kt").readText()
        assertTrue(
            "the switch must still be wired to Logs.setDebugEnabled",
            Regex(""""debug_enabled" -> \{[\s\S]{0,200}?Logs\.setDebugEnabled""").containsMatchIn(persistence),
        )
    }

    @Test
    fun onlyTheTwoDocumentedLinesAreWrittenForTheSwitch() {
        val callSites = mainSources()
            .filterNot { it.name == "Logs.kt" }
            .flatMap { file ->
                Regex("""Logs\.(debug_startup_input_view|debug_config_migration|debug|trace)\s*\(""")
                    .findAll(file.readText())
                    .map { "${file.name}: ${it.value}" }
                    .toList()
            }
        assertEquals(
            "the copy enumerates exactly these two lines; add or drop a call site and reword it: $callSites",
            listOf("CleverKeysService.kt: Logs.debug_startup_input_view(", "Config.kt: Logs.debug_config_migration("),
            callSites.sortedBy { it },
        )
    }

    // ── the feature the sentence no longer claims ────────────────────────────────────────

    @Test
    fun noPerformanceMetricsConsumerReadsTheDebugSwitch() {
        val metricsSources = mainSources().filter { file ->
            file.name.contains("PerformanceProfiler") ||
                file.name.contains("SwipePerformanceStats") ||
                file.name.contains("PrivacyManager")
        }
        assertTrue("expected the metrics sources to exist", metricsSources.size >= 3)
        for (file in metricsSources) {
            val text = file.readText()
            assertFalse(
                "${file.name} must not read the debug switch — metrics have their own opt-in",
                text.contains("debug_enabled") || text.contains("debugEnabled"),
            )
        }
    }

    @Test
    fun performanceMetricsAreTheirOwnOptInAndCompiledOutOfRelease() {
        val profiler = mainSource("tribixbite", "cleverkeys", "PerformanceProfiler.kt").readText()
        assertTrue("the profiler is a build-type gate, not a setting", profiler.contains("BuildConfig.DEBUG"))

        val privacy = mainSource("tribixbite", "cleverkeys", "PrivacyManager.kt").readText()
        assertTrue(
            "user-facing performance metrics live behind privacy_collect_performance",
            privacy.contains("privacy_collect_performance"),
        )
        val base = readStrings("")
        assertTrue("the metrics feature has its own title", base.containsKey("privacy_performance_metrics_title"))
        assertTrue("…and its own stats screen", base.containsKey("settings_perf_stats_title"))
    }
}
