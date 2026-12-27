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
 *
 * **Why these assertions are not vacuous.** `predictWords` returns at most
 * `MAX_PREDICTIONS_TYPING = 3` of 98,181 words, so "the misspelling is absent" is only evidence if
 * the misspelling *would* otherwise have been in those three. Every "absent" assertion below is
 * paired with a measured premise read from the shipped asset itself:
 *
 *  - [theMisspellingIsTheOnlyWordUnderItsPrefix] — the prefix has exactly ONE dictionary word
 *    under it, so before round 32 the strip had nothing else it could have shown;
 *  - [misspellingsSharingAPrefixWithTheirCorrectionAreNotOffered] — the prefix's only words are
 *    the misspellings (`accomo`), or the misspelling outranks its correct neighbours and ordinary
 *    words under the same prefix are then shown untouched (`gramme`);
 *  - [aDictionaryResidentMisspellingIsNotOffered] — `until` (rank 80) and `untill` (rank 180) are
 *    the only two words under `unti`, and `until` is asserted present in the same call.
 */
class PredictionMisspellingFilterTest {

    companion object {
        private lateinit var predictor: WordPredictor

        /** The same map the predictor holds, kept separately so tests can state premises. */
        private lateinit var dictionary: Map<String, Int>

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

        /** Every dictionary word starting with [prefix], rarest last order does not matter here. */
        private fun wordsUnder(prefix: String): List<String> =
            dictionary.keys.filter { it.startsWith(prefix) }
    }

    @Before
    fun resetUserWords() {
        setField("customAndUserWords", emptySet<String>())
    }

    @Test
    fun aDictionaryResidentMisspellingIsNotOffered() {
        // The headline case, and the only shape where this word pair is proof: `until` and `untill`
        // are the ONLY two words under `until`, so both were candidates and the bar had two slots
        // for them — type the word in full and it was offered next to its own misspelling.
        //
        // Note what is NOT claimed: under `unti` the misspelling is FOURTH (`untitled` 170 and
        // `untimely` 174 outrank it at 180), so it was never in the three slots there. The round-28
        // note calling it "not rare enough to fall out of a three-slot bar" was wrong for `unti`;
        // the ten single-word prefixes in the next test are where the harm actually was.
        assertThat(wordsUnder("until")).containsExactly("until", "untill")

        val words = predictor.predictWords("until")
        assertThat(words).contains("until")
        assertThat(words).doesNotContain("untill")
    }

    @Test
    fun theMisspellingIsTheOnlyWordUnderItsPrefix() {
        for ((prefix, wrong) in listOf(
            "occure" to "occured",
            "occurin" to "occuring",
            "accomodatio" to "accomodation",
            "tommo" to "tommorow",
            "wier" to "wierd",
            "publicall" to "publically",
            "dissapointe" to "dissapointed",
            "embarasse" to "embarassed",
            "milleniu" to "millenium",
            "prefered" to "prefered",
        )) {
            // Premise from the shipped asset: exactly one word under this prefix, so before
            // round 32 the strip could not have shown anything else — it showed the misspelling.
            assertThat(wordsUnder(prefix)).containsExactly(wrong)
            assertThat(predictor.predictWords(prefix)).doesNotContain(wrong)
        }
    }

    @Test
    fun misspellingsSharingAPrefixWithTheirCorrectionAreNotOffered() {
        // `accomo` has two dictionary words and BOTH are misspellings: nothing genuine is lost by
        // dropping them, and nothing genuine can explain the absence.
        assertThat(wordsUnder("accomo")).containsExactly("accomodate", "accomodation")
        val accomo = predictor.predictWords("accomo")
        assertThat(accomo).doesNotContain("accomodate")
        assertThat(accomo).doesNotContain("accomodation")

        // `gramme` has three words and the misspelling outranks both real ones, so it held a slot.
        // Only three exact candidates means the fuzzy path runs too, and its two reserved slots
        // evict the lowest-scoring exact entry — which is `gramme` itself (rank 227). So the claim
        // is the one this round is about: the misspelling is gone and the real words are not.
        assertThat(wordsUnder("gramme")).containsExactly("grammer", "grammes", "gramme")
        assertThat(wordsUnder("gramme").sortedByDescending { dictionary[it] }.first()).isEqualTo("grammer")
        val gramme = predictor.predictWords("gramme")
        assertThat(gramme).doesNotContain("grammer")
        assertThat(gramme).contains("grammes")
    }

    @Test
    fun theUsersOwnWordIsStillOffered() {
        // A word added by hand is the user's decision; the correction table exempts it too.
        setField("customAndUserWords", setOf("untill"))
        assertThat(predictor.predictWords("unti")).contains("untill")
    }

    @Test
    fun ordinaryCompletionsAreUntouched() {
        // Measured against the asset: `hell` (rank 99) and `hello` (114) are the two most frequent
        // of the 34 words under this prefix, and `the` is the most frequent word in the dictionary.
        assertThat(wordsUnder("hell")).containsAtLeast("hell", "hello")
        assertThat(predictor.predictWords("hell")).containsAtLeast("hell", "hello")
        assertThat(predictor.predictWords("the")).contains("the")
    }
}
