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
 * The other half of round 28's finding: the bundled tap dictionary lists `untill`, `occured`,
 * `wierd` and ten more misspellings as **words**, and round 28 only stopped them being
 * *committed* (every boundary corrects them). The bar could still offer them — typing `unti` puts
 * `untill` in the strip next to `until`, and tapping it writes the misspelling.
 *
 * Round 32 filters them out of the candidate set after scoring and before the ranking, so the
 * primary, secondary and fuzzy sources are all covered. This drives the REAL predictor over the
 * REAL shipped dictionary and prefix index, the same fixture the autocorrect harness uses.
 *
 * Mock runner (`runMockTests`), not the pure one: `predictInternal` calls `android.util.Log` and
 * `android.os.Trace` unconditionally and the stub bodies throw.
 */
class PredictionMisspellingFilterTest {

    companion object {
        private lateinit var predictor: WordPredictor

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

            val dict = ShippedTapDictionary.frequencies()
            val config = org.objenesis.ObjenesisStd().newInstance(Config::class.java)
            config.autocorrect_enabled = true
            config.autocorrect_min_word_length = 2
            config.autocorrect_char_match_threshold = 0.65f
            config.autocorrect_max_length_diff = 2
            config.autocorrect_confidence_min_frequency = FrequencyFloor.SLIDER_MIN
            config.autocorrect_prefix_length = 0

            predictor = org.objenesis.ObjenesisStd().newInstance(WordPredictor::class.java)
            setField("dictionary", AtomicReference(dict))
            setField("prefixIndex", AtomicReference(ShippedTapDictionary.prefixIndex()))
            setField("contractionAliases", emptyMap<String, String>())
            setField("customAndUserWords", emptySet<String>())
            setField("disabledWords", mutableSetOf<String>())
            setField("config", config)
            setField("cachedMaxFreqForSize", -1)
            // Objenesis skips field initialisers: every `val` the prediction path reads must be set.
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
    }

    @Before
    fun resetUserWords() {
        setField("customAndUserWords", emptySet<String>())
    }

    @Test
    fun aDictionaryResidentMisspellingIsNotOffered() {
        // The premise: both are words in the shipped dictionary, and `until` is the far more
        // frequent one — so the strip is where the user would meet the wrong one.
        val words = predictor.predictWords("unti")
        assertThat(words).contains("until")
        assertThat(words).doesNotContain("untill")
    }

    @Test
    fun theOtherMeasuredMisspellingsAreNotOfferedEither() {
        for ((prefix, correct, wrong) in listOf(
            Triple("ocur", "occurred", "occured"),
            Triple("occurr", "occurring", "occuring"),
            Triple("accomod", "accommodate", "accomodate"),
            Triple("wier", "weird", "wierd"),
            Triple("tommor", "tomorrow", "tommorow"),
            Triple("publical", "publicly", "publically"),
        )) {
            val words = predictor.predictWords(prefix)
            assertThat(words).contains(correct)
            assertThat(words).doesNotContain(wrong)
        }
    }

    @Test
    fun theUsersOwnWordIsStillOffered() {
        // A word added by hand is the user's decision; the correction table exempts it too.
        setField("customAndUserWords", setOf("untill"))
        assertThat(predictor.predictWords("unti")).contains("untill")
    }

    @Test
    fun ordinaryCompletionsAreUntouched() {
        assertThat(predictor.predictWords("hel")).contains("hello")
        assertThat(predictor.predictWords("the")).contains("the")
    }
}
