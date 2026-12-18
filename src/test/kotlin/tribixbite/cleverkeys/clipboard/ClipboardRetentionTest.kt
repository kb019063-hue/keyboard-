package tribixbite.cleverkeys.clipboard

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import org.junit.Test
import java.io.File

/**
 * "This keyboard keeps them indefinitely" — the README's headline claim, enforced
 * (2026-12-17 audit).
 *
 * The claim was true, but only because three inline comparisons in
 * `ClipboardHistoryService` happened to agree with two constants in `Config.kt`. Nothing tested
 * it: a `>=` instead of `> 0`, or a new caller that forgot the gate, would have turned the fork's
 * selling point into silent data loss with the suite still green. [ClipboardRetentionPolicy]
 * makes the decision testable, and the service now asks it at every deletion gate.
 */
class ClipboardRetentionTest {

    private fun read(path: String): String {
        val file = File(path)
        check(file.exists()) { "${file.path} not found — drift test must run with project root as CWD." }
        return file.readText()
    }

    @Test
    fun theShippedDefaultsDeleteNothing() {
        assertWithMessage("count limit 0 means Unlimited — it must not prune")
            .that(ClipboardRetentionPolicy.countLimitPrunes(0)).isFalse()
        assertWithMessage("duration -1 means Never expire — it must not expire")
            .that(ClipboardRetentionPolicy.durationExpires(ClipboardRetentionPolicy.NEVER_EXPIRES_MINUTES))
            .isFalse()
        assertWithMessage("the README claim, as a predicate")
            .that(ClipboardRetentionPolicy.keepsEverythingIndefinitely(0, -1)).isTrue()
    }

    @Test
    fun anyRealLimitDoesDelete() {
        // The other half of the predicate: a user who asks for a cap gets one. A policy that
        // answered "no" to everything would pass the test above while breaking the settings.
        assertThat(ClipboardRetentionPolicy.countLimitPrunes(1)).isTrue()
        assertThat(ClipboardRetentionPolicy.countLimitPrunes(500)).isTrue()
        // 0 minutes is a finite duration ("expire immediately"), not the sentinel.
        assertThat(ClipboardRetentionPolicy.durationExpires(0)).isTrue()
        assertThat(ClipboardRetentionPolicy.durationExpires(60)).isTrue()
        assertThat(ClipboardRetentionPolicy.ttlExpires(60_000L)).isTrue()
        assertThat(ClipboardRetentionPolicy.ttlExpires(ClipboardRetentionPolicy.NEVER_EXPIRES_TTL_MS))
            .isFalse()
        assertThat(ClipboardRetentionPolicy.keepsEverythingIndefinitely(50, -1)).isFalse()
        assertThat(ClipboardRetentionPolicy.keepsEverythingIndefinitely(0, 60)).isFalse()
    }

    @Test
    fun theConfigDefaultsAreTheOnesThePolicyIsJudgedAgainst() {
        val config = read("src/main/kotlin/tribixbite/cleverkeys/Config.kt")
        assertWithMessage("CLIPBOARD_HISTORY_LIMIT must stay 0 (Unlimited)")
            .that(config).contains("""const val CLIPBOARD_HISTORY_LIMIT = "0"""")
        assertWithMessage("CLIPBOARD_HISTORY_LIMIT_FALLBACK must agree with the string default")
            .that(config).contains("const val CLIPBOARD_HISTORY_LIMIT_FALLBACK = 0")
        assertWithMessage("CLIPBOARD_HISTORY_DURATION must stay -1 (Never expire)")
            .that(config).contains("""const val CLIPBOARD_HISTORY_DURATION = "-1"""")
        assertWithMessage("CLIPBOARD_HISTORY_DURATION_FALLBACK must agree with the string default")
            .that(config).contains("const val CLIPBOARD_HISTORY_DURATION_FALLBACK = -1")
        assertWithMessage("the sentinel in the policy must be the one Config documents")
            .that(ClipboardRetentionPolicy.NEVER_EXPIRES_MINUTES).isEqualTo(-1)
    }

    @Test
    fun theReadmeTableStillPromisesTheSameTwoDefaults() {
        // Users tune the app from this table; a Defaults change that skipped it would leave the
        // front door describing a retention model the app no longer has.
        val readme = read("README.md")
        val rows = Regex("""(?m)^\|\s*`([A-Z0-9_]+)`\s*\|\s*`([^`]+)`""")
            .findAll(readme)
            .associate { it.groupValues[1] to it.groupValues[2] }
        assertWithMessage("the README clipboard table").that(rows).isNotEmpty()
        assertThat(rows["CLIPBOARD_HISTORY_LIMIT"]).isEqualTo("0")
        assertThat(rows["CLIPBOARD_HISTORY_DURATION"]).isEqualTo("-1")
        assertThat(rows["CLIPBOARD_MAX_ITEM_SIZE_KB"]).isEqualTo("512")
        assertThat(rows["CLIPBOARD_LIMIT_TYPE"]).isEqualTo("count")
    }

    @Test
    fun everyDeletionGateAsksThePolicy() {
        // The gates themselves. These are the exact conditions that used to be written out by
        // hand in five places; each one now delegates, so the sentinel lives in one file.
        val service = read("src/main/kotlin/tribixbite/cleverkeys/clipboard/ClipboardHistoryService.kt")
        assertWithMessage("the service must not re-spell the count gate")
            .that(service).doesNotContain("maxHistorySize <= 0")
        assertWithMessage("the service must not re-spell the duration gate")
            .that(service).doesNotContain("ttlMs == Long.MAX_VALUE) {")
        assertWithMessage("the service must not re-spell the duration gate")
            .that(service).doesNotContain("ttlMs != Long.MAX_VALUE)")
        assertWithMessage("the service must not re-spell the duration gate")
            .that(service).doesNotContain("getHistoryTtlMs() == Long.MAX_VALUE")
        // Five call sites: count prune, startup reconcile, list read, duration change, re-enable.
        val gates = Regex("""ClipboardRetentionPolicy\.""").findAll(service).count()
        assertWithMessage("expected five policy gates in ClipboardHistoryService, found $gates")
            .that(gates).isEqualTo(5)
    }
}
