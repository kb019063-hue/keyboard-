package tribixbite.cleverkeys

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import tribixbite.cleverkeys.langpack.LanguagePackManager

/**
 * Audit guard for the language-pack importer's size refusals (2026-12-17).
 *
 * The importer enforces three different limits and each one is shown to the user in a sentence
 * that names a unit — MiB for the model and the total extraction budget, KiB for every other
 * member. The budget refusal used to be reported as a member failure for a pseudo-member "ZIP"
 * with a hard-coded `64 * 1024` (bytes, the literal used for the 64 KiB manifest cap two lines
 * above) pushed into a KiB slot, so a user whose pack expanded past the budget read
 *
 *     ZIP is larger than the 65536 KiB limit.
 *
 * 65536 KiB *is* 64 MiB, so the sentence was accidentally right — an artefact of 64 × 1024
 * coinciding with 64 MiB in KiB — but the number was not derived from the budget at all, and the
 * budget refusal was attributed to the archive's own size rather than to what it unpacks to.
 *
 * These tests pin the unit chain (`LIMIT in bytes → number in the unit the sentence names`) and the
 * one-source-of-truth budget, so the three arms cannot drift apart again.
 */
class LanguagePackBudgetCopyTest {

    private val text = EnglishResourceText

    private val source: String by lazy {
        File("src/main/kotlin/tribixbite/cleverkeys/langpack/LanguagePackManager.kt").readText()
    }

    // ── the budget refusal says what actually happened, in the unit it names ──────────────

    @Test
    fun budgetRefusalNamesTheMiBBudgetNotAKiBByteCount() {
        assertEquals(
            "ZIP is larger than the 64 MiB limit.",
            PackImportFailure.ExtractedTooLarge(LanguagePackManager.MAX_TOTAL_EXTRACT_MIB).render(text),
        )
    }

    @Test
    fun theBudgetConstantIsTheNumberTheSentencePrints() {
        assertEquals("64 MiB is the extraction budget", 64L * 1024 * 1024, LanguagePackManager.MAX_TOTAL_EXTRACT_BYTES)
        assertEquals("MiB is bytes / (1024 * 1024)", 64, LanguagePackManager.MAX_TOTAL_EXTRACT_MIB)
        // The old message's number, kept as documentation of why it looked plausible: the budget
        // expressed in KiB is exactly the byte count of 64 KiB.
        assertEquals(65536L, LanguagePackManager.MAX_TOTAL_EXTRACT_BYTES / 1024)
    }

    @Test
    fun budgetRefusalIsNoLongerReportedAsAMemberFailureForAPseudoMember() {
        assertFalse(
            "the extraction budget must not be reported as a member limit: $source",
            source.contains("MemberTooLarge(\"ZIP\""),
        )
        assertTrue(
            "the extractor must name the budget failure explicitly",
            source.contains("PackImportFailure.ExtractedTooLarge(MAX_TOTAL_EXTRACT_MIB)"),
        )
    }

    // ── the per-member arms keep their own units ──────────────────────────────────────────

    @Test
    fun memberRefusalsAreConvertedToKiBBeforeRendering() {
        val calls = Regex("""MemberTooLarge\(\s*[^,]+,\s*([^)]*)\)""").findAll(source).toList()
        assertTrue("expected at least one MemberTooLarge call site", calls.isNotEmpty())
        for (call in calls) {
            val argument = call.groupValues[1]
            assertTrue(
                "a KiB slot must receive a converted limit, not raw bytes: $argument",
                Regex("""/\s*1024""").containsMatchIn(argument),
            )
            assertFalse(
                "a byte literal in a KiB slot is the 1024× bug: $argument",
                argument.contains("*"),
            )
        }
    }

    @Test
    fun memberRefusalStillRendersKiB() {
        assertEquals(
            "dictionary.bin is larger than the 16384 KiB limit.",
            PackImportFailure.MemberTooLarge("dictionary.bin", 16384).render(text),
        )
    }

    @Test
    fun modelRefusalStillRendersMiB() {
        assertEquals(
            "model.onnx is larger than the 64 MiB limit.",
            PackImportFailure.ModelTooLarge("model.onnx", 64).render(text),
        )
    }

    // ── the budget has exactly one definition ────────────────────────────────────────────

    @Test
    fun theExtractionBudgetIsDeclaredOnceAndUsedForTheRemainingAllowance() {
        val literal = "64L * 1024 * 1024"
        assertEquals(
            "the 64 MiB budget must be written exactly once, in its declaration",
            1,
            Regex(Regex.escape(literal)).findAll(source).count(),
        )
        assertTrue(
            "the per-member remaining allowance must come from the budget constant",
            source.contains("val remaining = MAX_TOTAL_EXTRACT_BYTES - extractedBytes"),
        )
    }
}
