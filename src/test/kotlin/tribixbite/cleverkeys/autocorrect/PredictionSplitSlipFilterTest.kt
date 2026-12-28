package tribixbite.cleverkeys.autocorrect

import android.util.Log
import com.google.common.truth.Truth.assertThat
import io.mockk.every
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import java.util.concurrent.atomic.AtomicReference
import org.junit.AfterClass
import org.junit.Before
import org.junit.BeforeClass
import org.junit.Test
import tribixbite.cleverkeys.Config
import tribixbite.cleverkeys.ShippedTapDictionary
import tribixbite.cleverkeys.WordPredictor

/**
 * The second table that rewrites a typed word is the two-word slip. Round 29 made the space bar
 * split `alot` → `a lot`, `everytime` → `every time`; round 32 stopped the bar offering the
 * *misspellings* a boundary rewrites, and this is the same rule applied to the split table.
 *
 * Four of the fourteen entries are dictionary words, so the strip could complete a prefix to one —
 * and each is the ONLY word under its own prefix, which is the worst shape: the strip had exactly
 * one thing to show, and it was a word the next space would take apart.
 *
 * | typed | the strip offered | the next space committed |
 * |---|---|---|
 * | `infac` | `infact` | `in fact` |
 * | `inspit` | `inspite` | `in spite` |
 * | `thankyo` | `thankyou` | `thank you` |
 * | `everyt` | `everytime` (beside `everything`) | `every time` |
 *
 * Mock runner (`runMockTests`) because `predictInternal` calls `android.util.Log` and
 * `android.os.Trace` unconditionally; the predictor is an Objenesis instance over the real shipped
 * dictionary and prefix index, the same fixture round 32's test uses.
 *
 * **Why these assertions are not vacuous.** `predictWords` returns at most three of 98,181 words, so
 * "the joined form is not offered" only means something if it would otherwise have been in those
 * three. Every case below pins that premise from the shipped asset first.
 */
class PredictionSplitSlipFilterTest {

    companion object {
        private lateinit var predictor: WordPredictor
        private lateinit var dictionary: Map<String, Int>

        /** typed prefix → the joined form the strip used to complete to it. */
        private val CASES = listOf(
            "infac" to "infact",
            "inspit" to "inspite",
            "thankyo" to "thankyou",
        )

        @JvmStatic
        @BeforeClass
        fun setUpClass() {
            mockkStatic(Log::class)
            every { Log.d(any(), any()) } returns 0
            every { Log.i(any(), any()) } returns 0
            every { Log.w(any(), any<String>()) } returns 0
            every { Log.e(any(), any()) } returns 0
            every { Log.e(any(), any(), any()) } returns 0
            mockkStatic(android.os.Trace::class)
            every { android.os.Trace.beginSection(any()) } returns Unit
            every { android.os.Trace.endSection() } returns Unit

            dictionary = ShippedTapDictionary.frequencies()
            val config = org.objenesis.ObjenesisStd().newInstance(Config::class.java)
            config.autocorrect_enabled = true
            config.autocorrect_min_word_length = 2
            config.autocorrect_char_match_threshold = 0.65f
            config.autocorrect_max_length_diff = 2
            config.autocorrect_confidence_min_frequency = FrequencyFloor.SLIDER_MIN
            config.autocorrect_prefix_length = 0

            predictor = org.objenesis.ObjenesisStd().newInstance(WordPredictor::class.java)
            setField("dictionary", AtomicReference(HashMap(dictionary)))
            setField("prefixIndex", AtomicReference(ShippedTapDictionary.prefixIndex()))
            setField("contractionAliases", emptyMap<String, String>())
            setField("customAndUserWords", emptySet<String>())
            setField("disabledWords", mutableSetOf<String>())
            setField("config", config)
            setField("cachedMaxFreqForSize", -1)
            setField("userWordOriginalCase", java.util.concurrent.ConcurrentHashMap<String, String>())
        }

        @JvmStatic
        @AfterClass
        fun tearDownClass() {
            unmockkStatic(android.os.Trace::class)
            unmockkStatic(Log::class)
        }

        private fun setField(name: String, value: Any?) {
            val field = WordPredictor::class.java.getDeclaredField(name)
            field.isAccessible = true
            field.set(predictor, value)
        }

        private fun wordsUnder(prefix: String): List<String> =
            dictionary.keys.filter { it.startsWith(prefix) }
    }

    @Before
    fun resetUserWords() {
        setField("customAndUserWords", emptySet<String>())
    }

    @Test
    fun theJoinedFormsAreShippedDictionaryWords() {
        // The premise the round rests on: the top-3 cap is what makes an absence meaningful, and
        // these words are the sort of thing a corpus-built dictionary carries.
        for ((_, joined) in CASES + ("everyt" to "everytime")) {
            assertThat(dictionary).containsKey(joined)
        }
        assertThat(dictionary.getValue("everytime")).isEqualTo(1_000_000 - 153 * 3_900)
    }

    @Test
    fun aTwoWordSlipsJoinedFormIsNotOffered() {
        for ((prefix, joined) in CASES) {
            // Premise: exactly one word under this prefix, so the strip had nothing else to show.
            assertThat(wordsUnder(prefix)).containsExactly(joined)
            assertThat(predictor.predictWords(prefix)).doesNotContain(joined)
        }
    }

    @Test
    fun theSiblingUnderTheSamePrefixSurvives() {
        // `everyt` differs from the three above: it has a real completion, and that is what the
        // strip should show now.
        assertThat(wordsUnder("everyt")).containsExactly("everything", "everytime")
        val words = predictor.predictWords("everyt")
        assertThat(words).doesNotContain("everytime")
        assertThat(words).contains("everything")
    }

    @Test
    fun aWordTheUserAddedIsStillOffered() {
        // Round 35's other half: the user's own words are exempt from every correction table, and
        // the resolver now agrees (a hand-added `thankyou` is kept on space), so the strip must keep
        // offering it rather than hiding a word the keyboard will write.
        setField("customAndUserWords", setOf("thankyou"))
        assertThat(predictor.predictWords("thankyo")).contains("thankyou")
    }

    @Test
    fun ordinaryCompletionsAreUntouched() {
        // Nothing in the split table is involved here: the filter is keyed on the table, not on a
        // word shape (no "two words joined" heuristic).
        assertThat(predictor.predictWords("hel")).containsAtLeast("help", "held")
        assertThat(predictor.predictWords("the")).contains("the")
    }
}
