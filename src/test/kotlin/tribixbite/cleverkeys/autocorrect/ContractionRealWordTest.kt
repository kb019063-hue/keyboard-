package tribixbite.cleverkeys.autocorrect

import android.util.Log
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import io.mockk.every
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import java.io.File
import java.util.concurrent.atomic.AtomicReference
import org.junit.AfterClass
import org.junit.Before
import org.junit.BeforeClass
import org.junit.Test
import tribixbite.cleverkeys.Config
import tribixbite.cleverkeys.ContractionInjectionPolicy
import tribixbite.cleverkeys.ShippedTapDictionary
import tribixbite.cleverkeys.WordPredictor

/**
 * The word "lets" is a verb, and the keyboard replaced it: `autoCorrect` step 0 answers from the
 * contraction ALIAS map, and "he lets me know" + space committed "he let's me know".
 *
 * The contraction data already knew it was wrong for this word. Three shipped assets agree that
 * `lets` is a **paired** base, i.e. one where the apostrophe-free form is a valid word in its own
 * right and the contraction must be offered *alongside* it — never in place of it:
 *
 *  - `contraction_pairings.json` pairs `lets` → `let's` (that file is the PAIRED half);
 *  - `contractions_non_paired.json`, the curated non-paired table, omits `lets` — it is the only
 *    key of `contractions_en.json` that file leaves out;
 *  - `ContractionManager.loadEnglishBase` intersects the two and removes paired bases from its
 *    non-paired map "because paired bases belong ONLY in pairedContractions".
 *
 * `ContractionInjectionPolicy` states the consequence in its own KDoc: a PAIRED base "keeps its
 * slot and remains typeable and autocorrect-safe". For `lets` that promise did not hold, because
 * the alias map is built from the FULL table (`contractions_en.json`) and the only thing standing
 * between a paired base and that map was `WordPredictor.REAL_WORD_CONTRACTION_BASES` — eleven
 * hand-listed words that did not include it. Round 33 adds it.
 *
 * Mock runner (`runMockTests`): `autoCorrect` calls `android.util.Log` unconditionally, and the
 * predictor is an Objenesis instance over the real shipped dictionary and the real alias merge
 * ([ShippedTapDictionary.withContractionAliases], which reads the production skip set by
 * reflection — so this test sees the shipping rule, not a copy of it).
 */
class ContractionRealWordTest {

    companion object {
        private const val DICT_DIR = "src/main/assets/dictionaries"

        private lateinit var predictor: WordPredictor
        private lateinit var config: Config
        private lateinit var dictionary: Map<String, Int>
        private lateinit var aliases: Map<String, String>

        @JvmStatic
        @BeforeClass
        fun setUpClass() {
            mockkStatic(Log::class)
            every { Log.d(any(), any()) } returns 0
            every { Log.i(any(), any()) } returns 0
            every { Log.w(any(), any<String>()) } returns 0
            every { Log.e(any(), any()) } returns 0
            every { Log.e(any(), any(), any()) } returns 0

            // The device's post-load state: en_enhanced.bin plus the contraction alias merge the
            // production loader performs (same fixture as AutoCorrectEndToEndTest).
            val loaded = ShippedTapDictionary.withContractionAliases()
            dictionary = loaded.dictionary
            aliases = loaded.aliases

            config = org.objenesis.ObjenesisStd().newInstance(Config::class.java)
            predictor = org.objenesis.ObjenesisStd().newInstance(WordPredictor::class.java)
            setField("dictionary", AtomicReference(HashMap(loaded.dictionary)))
            setField("prefixIndex", AtomicReference(ShippedTapDictionary.prefixIndex()))
            setField("contractionAliases", loaded.aliases)
            setField("customAndUserWords", emptySet<String>())
            setField("disabledWords", mutableSetOf<String>())
            setField("config", config)
            setField("cachedMaxFreqForSize", -1)
        }

        @JvmStatic
        @AfterClass
        fun tearDownClass() {
            unmockkStatic(Log::class)
        }

        private fun setField(name: String, value: Any?) {
            val field = WordPredictor::class.java.getDeclaredField(name)
            field.isAccessible = true
            field.set(predictor, value)
        }

        /** `contractions_en.json`: bare form → apostrophe form, every language's full table. */
        private fun fullTable(): Map<String, String> {
            val type = object : TypeToken<Map<String, String>>() {}.type
            return Gson().fromJson(File("$DICT_DIR/contractions_en.json").readText(), type)
        }

        /** `contractions_non_paired.json`: the curated REPLACE half (bare form is not a word). */
        private fun curatedNonPaired(): Map<String, String> {
            val type = object : TypeToken<Map<String, String>>() {}.type
            return Gson().fromJson(File("$DICT_DIR/contractions_non_paired.json").readText(), type)
        }

        /** `contraction_pairings.json`: base → its PAIRED variants ("both forms are words"). */
        private fun pairings(): Map<String, List<Map<String, Any>>> {
            val type = object : TypeToken<Map<String, List<Map<String, Any>>>>() {}.type
            return Gson().fromJson(File("$DICT_DIR/contraction_pairings.json").readText(), type)
        }
    }

    @Before
    fun resetConfig() {
        config.autocorrect_enabled = true
        config.autocorrect_min_word_length = 2
        config.autocorrect_char_match_threshold = 0.65f
        config.autocorrect_max_length_diff = 2
        config.autocorrect_confidence_min_frequency = FrequencyFloor.SLIDER_MIN
        config.autocorrect_prefix_length = 0
        config.swipe_debug_detailed_logging = false
    }

    @Test
    fun theThreeShippedAssetsCallLetsAPairedBase() {
        // Premise 1: the full table maps the bare form to the contraction (so the alias loader
        // would have created the rewrite, had nothing stopped it).
        assertThat(fullTable()["lets"]).isEqualTo("let's")
        // Premise 2: the paired data pairs it — this is the file that means "both are words".
        assertThat(pairings().getValue("lets").map { it["contraction"] }).contains("let's")
        // Premise 3: the curated non-paired table leaves it out. It is the only full-table key it
        // omits, which is what makes "lets" the one paired base the skip list could have been
        // derived from and missed.
        assertThat(curatedNonPaired()).doesNotContainKey("lets")
        assertThat(fullTable().keys - curatedNonPaired().keys).containsExactly("lets")
        // Premise 4: it is a word the keyboard ships — rank 121 of 255, frequency 528,100.
        assertThat(dictionary).containsKey("lets")
        assertThat(dictionary.getValue("lets")).isEqualTo(528_100)
    }

    @Test
    fun aCorrectWordIsNoLongerReplacedByItsContraction() {
        // The reported shape: "he lets me know" + space must stay "lets".
        assertThat(predictor.autoCorrect("lets")).isEqualTo("lets")
        assertThat(predictor.autoCorrect("Lets")).isEqualTo("Lets")
        assertThat(predictor.autoCorrect("LETS")).isEqualTo("LETS")
    }

    @Test
    fun theAliasMapNoLongerCarriesThePairedBase() {
        // The map the boundary answers from — not the bar's, which is ContractionManager's.
        assertThat(aliases).doesNotContainKey("lets")
        assertThat(aliases).containsKey("dont")
    }

    @Test
    fun contractionsThatAreNotWordsStillCorrect() {
        // The feature is untouched for every base that is not a word on its own.
        assertThat(predictor.autoCorrect("dont")).isEqualTo("don't")
        assertThat(predictor.autoCorrect("Dont")).isEqualTo("Don't")
        assertThat(predictor.autoCorrect("theres")).isEqualTo("there's")
        assertThat(predictor.autoCorrect("couldnt")).isEqualTo("couldn't")
        assertThat(predictor.autoCorrect("oclock")).isEqualTo("o'clock")
        // I-contractions keep their capitalised form.
        assertThat(predictor.autoCorrect("im")).isEqualTo("I'm")
    }

    @Test
    fun theBarStillOffersTheContraction() {
        // The boundary stops deciding; the strip still offers the choice, which is what PAIRED
        // means (ContractionInjectionPolicy: the base keeps its slot, the variant is appended).
        assertThat(ContractionInjectionPolicy.injectableVariants("lets", listOf("let's")))
            .containsExactly("let's")
    }

    @Test
    fun everySkippedBaseIsBackedByTheContractionData() {
        // The skip list is hand-maintained; this pins it to the data instead of to a memory of the
        // data. A base added without paired evidence fails here rather than silently disabling a
        // correction the keyboard should make.
        val full = fullTable()
        val paired = pairings()
        for (base in ShippedTapDictionary.realWordContractionBases()) {
            assertWithMessage("'%s' is skipped, so it must be in the typed full table", base)
                .that(full).containsKey(base)
            assertWithMessage("'%s' is skipped, so the paired data must list it", base)
                .that(paired).containsKey(base)
        }
    }
}
