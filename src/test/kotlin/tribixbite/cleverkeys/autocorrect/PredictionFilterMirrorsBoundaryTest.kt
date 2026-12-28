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
 * The strip's "a boundary will rewrite this" filter has to mirror the boundary's ACTUAL decision,
 * not a simplified one.
 *
 * Rounds 32 and 35 added the filter and extended it to the split table; both versions hid a word
 * whenever a table contained it. The boundary asks two more questions first:
 *
 *  - `SpaceCommitResolver` only consults a table when `config.autocorrectEffective` is true — the
 *    setting **and** incognito, folded in [tribixbite.cleverkeys.IncognitoPolicy]. With autocorrect
 *    off, or suspended by incognito, the space bar keeps every word;
 *  - `autoCorrect` step 0.5 does not rewrite a known misspelling when the user disabled the
 *    **canonical** spelling: disabling `until` takes that word out of the vocabulary, and `untill`
 *    is then kept rather than corrected.
 *
 * So with autocorrect off the strip hid `infact` (the joined form of `in fact`) and `untill` from a
 * keyboard that would have written both — the bar claiming a rewrite the next space would not make.
 * Round 36 asks the same two questions the boundary asks.
 *
 * Mock runner (`runMockTests`) — `predictInternal` calls `android.util.Log` and `android.os.Trace`
 * unconditionally — over the real shipped dictionary and prefix index.
 */
class PredictionFilterMirrorsBoundaryTest {

    companion object {
        private lateinit var predictor: WordPredictor
        private lateinit var config: Config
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
            config = org.objenesis.ObjenesisStd().newInstance(Config::class.java)
            setConfig()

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

        private fun setConfig() {
            config.autocorrect_enabled = true
            config.incognito_enabled = false
            config.autocorrect_min_word_length = 2
            config.autocorrect_char_match_threshold = 0.65f
            config.autocorrect_max_length_diff = 2
            config.autocorrect_confidence_min_frequency = FrequencyFloor.SLIDER_MIN
            config.autocorrect_prefix_length = 0
        }

        private fun wordsUnder(prefix: String): List<String> =
            dictionary.keys.filter { it.startsWith(prefix) }
    }

    @Before
    fun resetState() {
        setConfig()
        setField("disabledWords", mutableSetOf<String>())
        setField("customAndUserWords", emptySet<String>())
    }

    /** Every typed form either table rewrites — the misspellings and the joined two-word slips. */
    private fun allTableWords(): List<String> =
        (KnownMisspellings.entries().keys + SplitCorrections.entries().keys).toList()

    @Test
    fun theTwoPremises() {
        // Premises from the shipped assets: each table word exists in the dictionary under its own
        // prefix, and each lookup is as narrow as the test needs it to be.
        assertThat(wordsUnder("until")).containsExactly("until", "untill")
        assertThat(wordsUnder("infac")).containsExactly("infact")
        assertThat(SplitCorrections.fixFor("infact")).isEqualTo("in fact")
        assertThat(KnownMisspellings.targetFor("untill")).isEqualTo("until")
    }

    @Test
    fun withAutocorrectOffNothingIsHidden() {
        // SpaceCommitResolver: `if (autocorrectEnabled)` — nothing else is consulted, so the typed
        // word is kept. The strip must show what the keyboard would write.
        config.autocorrect_enabled = false
        assertThat(allTableWords().filter { predictor.isRewrittenAtBoundary(it) }).isEmpty()
        // End to end, on the case the three-place row can show: `infac` has one exact candidate
        // (`infact`) and no fuzzy neighbour, so nothing evicts it and the row is honest.
        assertThat(predictor.predictWords("infac")).contains("infact")
    }

    @Test
    fun incognitoSuspendsTheFilterToo() {
        // Incognito folds into the same getter (IncognitoPolicy.allows), so the boundary keeps the
        // word there as well; the filter reads the folded value, not the raw preference.
        config.autocorrect_enabled = true
        config.incognito_enabled = true
        assertThat(allTableWords().filter { predictor.isRewrittenAtBoundary(it) }).isEmpty()
        assertThat(predictor.predictWords("infac")).contains("infact")
    }

    @Test
    fun everyTableEntryIsGatedByTheSwitch() {
        // The switch is not a per-word rule: with autocorrect on and nothing disabled, every entry
        // in both tables is exactly what the boundary would rewrite.
        val words = allTableWords()
        assertThat(words).hasSize(KnownMisspellings.entries().size + SplitCorrections.entries().size)
        assertThat(words.filter { !predictor.isRewrittenAtBoundary(it) }).isEmpty()
    }

    @Test
    fun disablingTheCanonicalSpellingKeepsTheTypedForm() {
        // Step 0.5's own exception: `until` is disabled, so it is never written — and then `untill`
        // is not corrected either. Hiding it would hide a word the keyboard keeps.
        setField("disabledWords", mutableSetOf("until"))
        val words = predictor.predictWords("until")
        assertThat(words).doesNotContain("until") // the disabled word itself is gone
        assertThat(words).contains("untill")
    }

    @Test
    fun withAutocorrectOnTheFilterStillFires() {
        // The regression half: the ordinary case must be unchanged.
        assertThat(predictor.predictWords("infac")).doesNotContain("infact")
        // `contains`, not `containsExactly`: with the second word gone the two typo-tolerant
        // neighbours fill the rest of the three-place row.
        assertThat(predictor.predictWords("until")).contains("until")
        assertThat(predictor.predictWords("until")).doesNotContain("untill")
    }

    @Test
    fun aDisabledWordDoesNotResurrectASplitSlip() {
        // The disabled check is the misspelling table's own rule (step 0.5). The split path has no
        // such rule — SpaceCommitResolver splits whatever the table holds — so disabling the halves
        // must not put the joined form back in the strip.
        setField("disabledWords", mutableSetOf("fact", "time"))
        assertThat(predictor.predictWords("infac")).doesNotContain("infact")
    }

    @Test
    fun aUserWordIsStillExemptInEveryState() {
        setField("customAndUserWords", setOf("infact"))
        assertThat(predictor.predictWords("infac")).contains("infact")
        config.autocorrect_enabled = false
        assertThat(predictor.predictWords("infac")).contains("infact")
    }
}
