package tribixbite.cleverkeys

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import java.io.File

/**
 * Unit tests for [ClipboardQuickPastePolicy] and its wiring into the idle suggestion strip.
 */
class ClipboardQuickPastePolicyTest {

    @Test
    fun shouldOfferRespectsPrivacyFreshnessAndStripOccupancyGates() {
        val now = 1_000_000L
        val fresh = ClipboardQuickPastePolicy.Clip(id = 1L, text = "482910", timestampMs = now - 10_000L)

        // Happy path
        assertThat(
            ClipboardQuickPastePolicy.shouldOffer(
                clip = fresh,
                nowMs = now,
                historyEffective = true,
                isPasswordField = false
            )
        ).isTrue()

        // Privacy gates
        assertThat(
            ClipboardQuickPastePolicy.shouldOffer(
                clip = fresh,
                nowMs = now,
                historyEffective = false,
                isPasswordField = false
            )
        ).isFalse()
        assertThat(
            ClipboardQuickPastePolicy.shouldOffer(
                clip = fresh,
                nowMs = now,
                historyEffective = true,
                isPasswordField = true
            )
        ).isFalse()
        assertThat(
            ClipboardQuickPastePolicy.shouldOffer(
                clip = fresh.copy(isPrivate = true),
                nowMs = now,
                historyEffective = true,
                isPasswordField = false
            )
        ).isFalse()

        // Blank, expired, or future-dated clip
        assertThat(
            ClipboardQuickPastePolicy.shouldOffer(
                clip = fresh.copy(text = "   \n "),
                nowMs = now,
                historyEffective = true,
                isPasswordField = false
            )
        ).isFalse()
        assertThat(
            ClipboardQuickPastePolicy.shouldOffer(
                clip = fresh.copy(timestampMs = now - ClipboardQuickPastePolicy.MAX_AGE_MS - 1L),
                nowMs = now,
                historyEffective = true,
                isPasswordField = false
            )
        ).isFalse()
        assertThat(
            ClipboardQuickPastePolicy.shouldOffer(
                clip = fresh.copy(timestampMs = now + 1L),
                nowMs = now,
                historyEffective = true,
                isPasswordField = false
            )
        ).isFalse()

        // Dismissed or consumed
        assertThat(
            ClipboardQuickPastePolicy.shouldOffer(
                clip = fresh,
                nowMs = now,
                historyEffective = true,
                isPasswordField = false,
                dismissedId = 1L
            )
        ).isFalse()
        assertThat(
            ClipboardQuickPastePolicy.shouldOffer(
                clip = fresh,
                nowMs = now,
                historyEffective = true,
                isPasswordField = false,
                consumedId = 1L
            )
        ).isFalse()

        // Strip busy
        assertThat(
            ClipboardQuickPastePolicy.shouldOffer(
                clip = fresh,
                nowMs = now,
                historyEffective = true,
                isPasswordField = false,
                hasSuggestions = true
            )
        ).isFalse()
        assertThat(
            ClipboardQuickPastePolicy.shouldOffer(
                clip = fresh,
                nowMs = now,
                historyEffective = true,
                isPasswordField = false,
                isShowingMessage = true
            )
        ).isFalse()
        assertThat(
            ClipboardQuickPastePolicy.shouldOffer(
                clip = fresh,
                nowMs = now,
                historyEffective = true,
                isPasswordField = false,
                hasInlineAutofill = true
            )
        ).isFalse()
    }

    @Test
    fun formatPreviewCollapsesWhitespaceAndTruncatesWithEllipsis() {
        assertThat(ClipboardQuickPastePolicy.formatPreview("  hello\n\tworld  ")).isEqualTo("hello world")
        val longText = "https://example.com/a/very/long/copied/path/that/exceeds/the/preview/limit"
        val formatted = ClipboardQuickPastePolicy.formatPreview(longText, maxChars = 20)
        assertThat(formatted.length).isAtMost(20)
        assertThat(formatted).endsWith("…")
    }

    @Test
    fun quickPasteStateHandlesDismissConsumeExpiryAndNewerClip() {
        val state = ClipboardQuickPastePolicy.QuickPasteState()
        val now = 500_000L

        assertThat(state.record("secret", now, isPrivate = true)).isNull()
        assertThat(state.record("   ", now)).isNull()
        assertThat(state.currentEligible(now)).isNull()

        val first = state.record("first clip", now)!!
        assertThat(state.currentEligible(now + 1_000L)).isEqualTo(first)

        // Dismiss hides the dismissed clip until a new clip arrives.
        state.dismiss(first.id)
        assertThat(state.currentEligible(now + 2_000L)).isNull()

        val second = state.record("second clip", now + 3_000L)!!
        assertThat(state.currentEligible(now + 3_000L)).isEqualTo(second)

        // Consume hides the pasted clip.
        state.consume(second.id)
        assertThat(state.currentEligible(now + 4_000L)).isNull()

        // Expiry clears stale clips.
        val third = state.record("third clip", now + 5_000L)!!
        assertThat(
            state.currentEligible(now + 5_000L + ClipboardQuickPastePolicy.MAX_AGE_MS + 1L)
        ).isNull()
        assertThat(third.text).isEqualTo("third clip")

        // Clear drops everything immediately.
        state.record("fourth clip", now + 6_000L)
        state.clear()
        assertThat(state.currentEligible(now + 6_000L)).isNull()
    }

    @Test
    fun clearIfMatchesDropsMatchingClipIgnoringWhitespaceAndKeepsOthers() {
        val state = ClipboardQuickPastePolicy.QuickPasteState()
        val now = 700_000L

        val first = state.record("  delete me  ", now)!!
        assertThat(state.clearIfMatches("different")).isFalse()
        assertThat(state.currentEligible(now)).isEqualTo(first)

        // Trimmed comparison matches ClipboardDatabase.addClipboardEntry()'s stored content.
        assertThat(state.clearIfMatches("delete me")).isTrue()
        assertThat(state.currentEligible(now)).isNull()
        assertThat(state.clearIfMatches("delete me")).isFalse()
    }

    @Test
    fun currentEligibleHonorsTighterMaxAgeWithoutExtendingDefaultCap() {
        val state = ClipboardQuickPastePolicy.QuickPasteState()
        val now = 900_000L

        val clip = state.record("otp 123456", now)!!
        // A longer TTL never extends beyond MAX_AGE_MS.
        assertThat(
            state.currentEligible(now + ClipboardQuickPastePolicy.MAX_AGE_MS + 1L, maxAgeMs = Long.MAX_VALUE)
        ).isNull()

        // A shorter TTL expires the clip early.
        val shortClip = state.record("otp 654321", now)!!
        assertThat(state.currentEligible(now + 30_000L, maxAgeMs = 60_000L)).isEqualTo(shortClip)
        assertThat(state.currentEligible(now + 60_001L, maxAgeMs = 60_000L)).isNull()
        assertThat(clip.text).isEqualTo("otp 123456")

        // A zero TTL never offers a clip even at age 0.
        state.record("ephemeral", now)
        assertThat(state.currentEligible(now, maxAgeMs = 0L)).isNull()
    }

    @Test
    fun suggestionStripPolicyCountsClipboardChipAsOccupied() {
        assertThat(
            SuggestionStripPolicy.occupied(
                hasSuggestions = false,
                hasMessage = false,
                hasInlineView = false,
                hasClipboardChip = true
            )
        ).isTrue()
    }

    @Test
    fun quickPasteChipIsWiredAcrossServiceAndBar() {
        val history = File("src/main/kotlin/tribixbite/cleverkeys/clipboard/ClipboardHistoryService.kt").readText()
        val db = File("src/main/kotlin/tribixbite/cleverkeys/clipboard/ClipboardDatabase.kt").readText()
        val bar = File("src/main/kotlin/tribixbite/cleverkeys/SuggestionBar.kt").readText()
        val service = File("src/main/kotlin/tribixbite/cleverkeys/CleverKeysService.kt").readText()

        assertThat(history).contains("_quickPasteState.record(")
        assertThat(history).contains("_quickPasteState.clear()")
        assertThat(history).contains("_quickPasteState.clearIfMatches(")
        assertThat(history).contains("_database.isActiveHistoryEntryPrivate(processed.trim())")
        assertThat(history).contains("tab == ClipboardTab.HISTORY && oldContent != newContent")
        assertThat(history).contains("maxAgeMs = getHistoryTtlMs()")
        assertThat(history).contains("fun recentQuickPasteClip(")
        assertThat(db).contains("ORDER BY \$COLUMN_TIMESTAMP DESC, \$COLUMN_ID DESC LIMIT 1")
        assertThat(bar).contains("fun setClipboardQuickPasteChip(")
        assertThat(bar).contains("clipboard_quick_paste_dismiss")
        assertThat(service).contains("ClipboardHistoryService.setQuickPasteListener")
        assertThat(service).contains("ClipboardHistoryService.clearQuickPasteState()")
        assertThat(service).contains("bar.setClipboardQuickPasteChip(")
        assertThat(service).contains("hasInlineAutofill = bar.isShowingInlineAutofill()")
        assertThat(bar).contains("if (currentSuggestions.isNotEmpty() || clipboardChipView != null || isInlineAutofillMode)")
        assertThat(bar).doesNotContain("maxWidth = dpToPx(context, 220)")
    }
}
