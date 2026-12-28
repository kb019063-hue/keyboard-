package tribixbite.cleverkeys

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import java.io.File

/**
 * Unit tests for personal-dictionary text-expansion shortcuts (`UserDictionary.Words.SHORTCUT`).
 */
class UserDictionaryShortcutsTest {

    @Test
    fun tablePrefersExactCaseAndFallsBackToCaseInsensitiveMatch() {
        val table = ShortcutTable.of(
            listOf(
                ShortcutEntry("omw", "On my way!", 250),
                ShortcutEntry("OMW", "ON MY WAY!", 100),
                ShortcutEntry("@@", "me@example.com", 250),
                ShortcutEntry(";sig", "Best regards,", 200),
            )
        )

        assertThat(table.match("omw")?.expansion).isEqualTo("On my way!")
        assertThat(table.match("OMW")?.expansion).isEqualTo("ON MY WAY!")
        assertThat(table.match("Omw")?.expansion).isEqualTo("On my way!")
        assertThat(table.match("@@")?.expansion).isEqualTo("me@example.com")
        assertThat(table.match(";sig")?.expansion).isEqualTo("Best regards,")
        assertThat(table.match("unknown")).isNull()
        assertThat(table.match("")).isNull()
        assertThat(table.match(null)).isNull()
    }

    @Test
    fun tableIgnoresInvalidRowsAndKeepsHigherFrequencyDuplicate() {
        val table = ShortcutTable.of(
            listOf(
                ShortcutEntry("", "empty shortcut", 100),
                ShortcutEntry("ok", "", 100),
                ShortcutEntry("has space", "nope", 100),
                ShortcutEntry("a".repeat(ShortcutMatcher.MAX_SHORTCUT_LENGTH + 1), "too long", 100),
                ShortcutEntry("addr", "Old Address", 100),
                ShortcutEntry("addr", "123 Main St", 250),
                ShortcutEntry("addr", "Lower Freq", 50),
            )
        )

        assertThat(table.match("ok")).isNull()
        assertThat(table.match("has space")).isNull()
        assertThat(table.match("addr")?.expansion).isEqualTo("123 Main St")
    }

    @Test
    fun extractTrailingTokenHandlesSymbolsAndRejectsWhitespaceOrOverlongTokens() {
        assertThat(ShortcutMatcher.extractTrailingToken("@@")).isEqualTo("@@")
        assertThat(ShortcutMatcher.extractTrailingToken("send to @@")).isEqualTo("@@")
        assertThat(ShortcutMatcher.extractTrailingToken("hi\n;sig")).isEqualTo(";sig")
        assertThat(ShortcutMatcher.extractTrailingToken("hi\taddr")).isEqualTo("addr")
        assertThat(ShortcutMatcher.extractTrailingToken("@@ ")).isNull()
        assertThat(ShortcutMatcher.extractTrailingToken("")).isNull()
        assertThat(ShortcutMatcher.extractTrailingToken(null)).isNull()
        assertThat(
            ShortcutMatcher.extractTrailingToken("x".repeat(ShortcutMatcher.MAX_SHORTCUT_LENGTH + 1))
        ).isNull()
    }

    @Test
    fun verifyTriggerBeforeCursorRequiresExactTokenBoundary() {
        assertThat(ShortcutMatcher.verifyTriggerBeforeCursor("@@", "@@")).isTrue()
        assertThat(ShortcutMatcher.verifyTriggerBeforeCursor("hi @@", "@@")).isTrue()
        assertThat(ShortcutMatcher.verifyTriggerBeforeCursor("hi\n@@", "@@")).isTrue()
        assertThat(ShortcutMatcher.verifyTriggerBeforeCursor("user@@", "@@")).isFalse()
        assertThat(ShortcutMatcher.verifyTriggerBeforeCursor("@@ ", "@@")).isFalse()
        assertThat(ShortcutMatcher.verifyTriggerBeforeCursor("@", "@@")).isFalse()
        assertThat(ShortcutMatcher.verifyTriggerBeforeCursor(null, "@@")).isFalse()
    }

    @Test
    fun insertExpansionPrependsAndDeduplicates() {
        val entry = ShortcutEntry("omw", "On my way!", 250)
        val origin = SuggestionMeta(SuggestionOrigin.DICTIONARY_PREFIX)
        val (words, scores, metas) = ShortcutMatcher.insertExpansion(
            words = listOf("own", "On my way!", "one"),
            scores = listOf(500, 100, 50),
            metas = listOf(origin, origin, origin),
            entry = entry,
            originMeta = origin
        )

        assertThat(words).containsExactly("On my way!", "own", "one").inOrder()
        assertThat(scores.first()).isAtLeast(ShortcutMatcher.SHORTCUT_SCORE_FLOOR)
        assertThat(metas).hasSize(3)
    }

    @Test
    fun cacheInvalidatesOnProviderChangeAndStopsCachingWhenObserverStops() {
        val cache = UserDictionaryShortcutCache()
        var reads = 0
        val reader: (String) -> ShortcutTable = {
            reads++
            ShortcutTable.of(listOf(ShortcutEntry("omw", "On my way #$reads", 200)))
        }

        // Without an observer, every read goes straight to the provider and cachedOrNull is null.
        assertThat(cache.shortcuts("en", reader).match("omw")?.expansion).isEqualTo("On my way #1")
        assertThat(cache.cachedOrNull("en")).isNull()
        assertThat(cache.shortcuts("en", reader).match("omw")?.expansion).isEqualTo("On my way #2")
        assertThat(reads).isEqualTo(2)

        // With an observer active, reads are cached until providerChanged().
        cache.observerStarted()
        assertThat(cache.shortcuts("en", reader).match("omw")?.expansion).isEqualTo("On my way #3")
        assertThat(cache.shortcuts("en", reader).match("omw")?.expansion).isEqualTo("On my way #3")
        assertThat(cache.cachedOrNull("en")?.match("omw")?.expansion).isEqualTo("On my way #3")
        assertThat(reads).isEqualTo(3)

        cache.providerChanged()
        assertThat(cache.cachedOrNull("en")).isNull()
        assertThat(cache.shortcuts("en", reader).match("omw")?.expansion).isEqualTo("On my way #4")
        assertThat(reads).isEqualTo(4)

        cache.observerStopped()
        assertThat(cache.cachedOrNull("en")).isNull()
    }

    @Test
    fun shortcutsAreWiredThroughUserDictionaryWordsAndSuggestionHandler() {
        val wordsSource = File("src/main/kotlin/tribixbite/cleverkeys/UserDictionaryWords.kt").readText()
        val handlerSource = File("src/main/kotlin/tribixbite/cleverkeys/SuggestionHandler.kt").readText()

        assertThat(wordsSource).contains("UserDictionary.Words.SHORTCUT")
        assertThat(wordsSource).contains("shortcutCache.providerChanged()")
        assertThat(wordsSource).contains("fun readShortcuts(")
        assertThat(handlerSource).contains("ShortcutMatcher.insertExpansion(")
        assertThat(handlerSource).contains("ShortcutMatcher.extractTrailingToken(")
        assertThat(handlerSource).contains("ShortcutMatcher.verifyTriggerBeforeCursor(")
        assertThat(handlerSource).contains("!SuggestionBar.isPasswordField(editorInfo)")
    }
}
