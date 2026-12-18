package tribixbite.cleverkeys.clipboard.sanitize

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import org.junit.Test
import tribixbite.cleverkeys.ClipboardEntry
import tribixbite.cleverkeys.clipboard.ClipboardBulkPlans
import java.io.File

/**
 * "Pastes from Mr. Brown's Keyboard panel are always sanitized" — the settings note under URL
 * handling (`clipboard_url_handling_note`), audited 2026-12-17.
 *
 * The note says cleaning "runs when Mr. Brown's Keyboard saves a clip to its history". Two paths
 * save text: a capture (`storeClip`, shared by [addClip] and [addPrivateClip]) and **Merge**, which
 * joins selected clippings into one new history row. Merge inserted its text straight into the
 * database, so a merged row could carry tracking parameters into the panel — the one save path the
 * promise did not cover.
 *
 * The engine was never the problem; the wiring was. [addMergedClip] now passes the joined text
 * through the same sanitizer a capture uses.
 */
class ClipboardMergeSanitizationTest {

    private fun read(path: String): String {
        val file = File(path)
        check(file.exists()) { "${file.path} not found — drift test must run with project root as CWD." }
        return file.readText()
    }

    private fun trackingRuleset() = RulesetParser.fromJson(
        """
        {
          "providers": {
            "globalRules": { "urlPattern": ".*", "rules": ["utm_source", "fbclid"] }
          }
        }
        """.trimIndent()
    )

    private fun clip(content: String, ts: Long) =
        ClipboardEntry(content, ts, rowId = ts)

    @Test
    fun aMergePlanCarriesTheUrlsExactlyAsTheRowsHoldThem() {
        // Why the wiring matters: planMerge joins raw row text. It does not (and should not)
        // sanitize — it is a pure planner — so whatever the rows hold reaches the new row unless
        // the service cleans it on the way in.
        val decision = ClipboardBulkPlans.planMerge(
            listOf(
                clip("https://example.com/a?utm_source=news&fbclid=x", 1),
                clip("https://example.com/b?keep=1", 2),
            ),
            limitBytes = null,
        )
        val plan = (decision as ClipboardBulkPlans.MergeDecision.Ready).plan

        assertThat(plan.text).contains("utm_source=news")
        assertThat(plan.text).contains("fbclid=x")

        // …and this is what the service now does to that text before storing it.
        val stored = RulesetUrlSanitizer(trackingRuleset()).process(plan.text)
        assertThat(stored).doesNotContain("utm_source")
        assertThat(stored).doesNotContain("fbclid")
        assertThat(stored).isEqualTo(
            "https://example.com/a\nhttps://example.com/b?keep=1"
        )
    }

    @Test
    fun aCleanMergeIsLeftAlone() {
        // Sanitizing must not rewrite text that holds nothing to strip — a merge of plain text
        // has to stay byte-identical, newlines included.
        val plan = (ClipboardBulkPlans.planMerge(
            listOf(clip("first line", 1), clip("second line", 2)),
            limitBytes = null,
        ) as ClipboardBulkPlans.MergeDecision.Ready).plan
        assertThat(RulesetUrlSanitizer(trackingRuleset()).process(plan.text))
            .isEqualTo("first line\nsecond line")
    }

    @Test
    fun everyHistoryTextInsertGoesThroughTheSharedSanitizer() {
        val service = read(
            "src/main/kotlin/tribixbite/cleverkeys/clipboard/ClipboardHistoryService.kt"
        )

        assertWithMessage("the sanitizer must be applied in exactly one helper")
            .that(Regex("""private fun sanitizedForStorage\(""").findAll(service).count())
            .isEqualTo(1)

        // Two text inserts: a capture and a merge. Both must store the sanitized value.
        assertWithMessage("expected two text inserts into clipboard_history")
            .that(Regex("""_database\.addClipboardEntry\(""").findAll(service).count())
            .isEqualTo(2)
        assertThat(service).contains("_database.addClipboardEntry(processed,")
        assertThat(service).contains("_database.addClipboardEntry(merged,")
        assertWithMessage("a raw merge plan must never reach the database")
            .that(service).doesNotContain("addClipboardEntry(plan.text")
        assertWithMessage("the merge path must call the sanitizer, not just copy its comment")
            .that(Regex("""val merged = sanitizedForStorage\(plan\.text\)""").containsMatchIn(service))
            .isTrue()
    }
}
