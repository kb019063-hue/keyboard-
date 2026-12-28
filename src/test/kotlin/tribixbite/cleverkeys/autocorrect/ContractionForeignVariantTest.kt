package tribixbite.cleverkeys.autocorrect

import android.util.Log
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import com.google.gson.JsonParser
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
import tribixbite.cleverkeys.ContractionBinaryReader
import tribixbite.cleverkeys.ShippedTapDictionary
import tribixbite.cleverkeys.WordPredictor

/**
 * "dart" is a word. So are "sharia", "shias" and "shiism" — and every one of them was a REPLACE
 * key in the English contraction data, mapped to an apostrophised foreign or variant spelling:
 * `dart` → `d'art`, `sharia` → `shari'a`, `shias` → `shi'as`, `shiism` → `shi'ism`.
 *
 * REPLACE is the bucket for keys with **no reading of their own** (its contract, in
 * [tribixbite.cleverkeys.contraction.…] terms: "only where the apostrophe-free form is not a valid
 * word"). These four have a reading. So the base lost its slot: typing `dart` put `d'art` on the
 * bar, and pressing space committed it — the same "the keyboard corrected a correct word" defect as
 * round 33's `lets`, except that `lets` was one word short in a hand-written list while these four
 * were in the wrong bucket in the data.
 *
 * Round 34 removes the four entries from both source-of-truth files and regenerates the two assets
 * derived from them (`contractions.bin`, `contraction_collisions_en.json`). Nothing is reclassified
 * as PAIRED: `d'art` is a French phrase, not a variant an English typist of "dart" wants offered
 * beside the word, so the mapping goes away entirely.
 *
 * Mock runner (`runMockTests`) because `autoCorrect` calls `android.util.Log`; the predictor is an
 * Objenesis instance over the real shipped dictionary and the real alias merge, and the shipped
 * assets are read directly so the premise of every assertion is the file the device loads.
 */
class ContractionForeignVariantTest {

    companion object {
        private const val DICT_DIR = "src/main/assets/dictionaries"

        /** The removed REPLACE keys and the display form each one used to substitute. */
        private val REMOVED = mapOf(
            "dart" to "d'art",
            "sharia" to "shari'a",
            "shias" to "shi'as",
            "shiism" to "shi'ism",
        )

        /** Rank of each base in `en_enhanced.bin` (0 = most common), i.e. how ordinary it is. */
        private val RANKS = mapOf("dart" to 159, "sharia" to 160, "shias" to 198, "shiism" to 226)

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

        private fun jsonFile(name: String): File = File("$DICT_DIR/$name")

        /** A flat `{key: value}` asset as a map (lowercase keys, as the loaders do). */
        private fun flatObject(name: String): Map<String, String> {
            val root = JsonParser.parseString(jsonFile(name).readText()).asJsonObject
            val out = LinkedHashMap<String, String>(root.size() * 2)
            for ((key, value) in root.entrySet()) out[key.lowercase()] = value.asString.lowercase()
            return out
        }

        /** `contraction_collisions_en.json` — `{key: [other language, …]}`. */
        private fun collisions(): Map<String, List<String>> {
            val type = object : TypeToken<Map<String, List<String>>>() {}.type
            return com.google.gson.Gson().fromJson(jsonFile("contraction_collisions_en.json").readText(), type)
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
    fun theFourBasesAreOrdinaryDictionaryWords() {
        // The premise the whole round rests on: these are not typos of the apostrophised form, they
        // are words the dictionary ships as words. Ranks measured on en_enhanced.bin.
        for ((base, rank) in RANKS) {
            assertWithMessage("'%s' must be a shipped dictionary word", base)
                .that(dictionary).containsKey(base)
            assertWithMessage("'%s' rank", base)
                .that(dictionary.getValue(base)).isEqualTo(1_000_000 - rank * 3_900)
        }
    }

    @Test
    fun noSourceOfTruthStillCarriesTheReplacement() {
        val full = flatObject("contractions_en.json")
        val nonPaired = flatObject("contractions_non_paired.json")
        for (base in REMOVED.keys) {
            assertWithMessage("contractions_en.json (the alias source)").that(full).doesNotContainKey(base)
            assertWithMessage("contractions_non_paired.json (the REPLACE table)").that(nonPaired).doesNotContainKey(base)
        }
    }

    @Test
    fun theBinaryTheDeviceLoadsNoLongerCarriesThem() {
        // The device reads the binary, not the JSON, so regenerating it is part of the fix. This is
        // the payload `ContractionManager.loadBinaryContractions` turns into the REPLACE map.
        val payload = ContractionBinaryReader.parse(jsonFile("contractions.bin").readBytes())
        for (base in REMOVED.keys) {
            assertWithMessage("contractions.bin non-paired section").that(payload.nonPaired).doesNotContainKey(base)
            assertWithMessage("contractions.bin must not pair it either").that(payload.paired).doesNotContainKey(base)
        }
        // Nothing else moved: the regenerated store still carries the rest of the REPLACE table.
        assertThat(payload.nonPaired).containsEntry("dont", "don't")
        assertThat(payload.nonPaired).hasSize(116)
    }

    @Test
    fun theCollisionSidecarWasRegeneratedWithTheData() {
        // `dart` and `sharia` used to be demoted for de/sv and es/it/sv users as well as replaced
        // for everyone; the sidecar is derived from the REPLACE table, so it had to move with it.
        // The check script recomputes this file from the shipped lexicons (see
        // scripts/build_contraction_collisions.py --check).
        val sidecar = collisions()
        assertThat(sidecar).doesNotContainKey("dart")
        assertThat(sidecar).doesNotContainKey("sharia")
        // Still a real sidecar, not an emptied file.
        assertThat(sidecar).containsKey("im")
    }

    @Test
    fun theKeyboardKeepsTheWord() {
        // The reported shape: type the word, press space, get the word.
        assertThat(predictor.autoCorrect("dart")).isEqualTo("dart")
        assertThat(predictor.autoCorrect("Dart")).isEqualTo("Dart")
        assertThat(predictor.autoCorrect("sharia")).isEqualTo("sharia")
        assertThat(predictor.autoCorrect("Sharia")).isEqualTo("Sharia")
        assertThat(predictor.autoCorrect("shias")).isEqualTo("shias")
        assertThat(predictor.autoCorrect("shiism")).isEqualTo("shiism")
    }

    @Test
    fun theAliasMapNoLongerCarriesThem() {
        for (base in REMOVED.keys) {
            assertThat(aliases).doesNotContainKey(base)
        }
        // The rest of the table is where it was.
        assertThat(aliases).containsEntry("dont", "don't")
        assertThat(aliases).containsEntry("oclock", "o'clock")
    }

    @Test
    fun realContractionsStillCorrect() {
        assertThat(predictor.autoCorrect("dont")).isEqualTo("don't")
        assertThat(predictor.autoCorrect("Dont")).isEqualTo("Don't")
        assertThat(predictor.autoCorrect("theres")).isEqualTo("there's")
        assertThat(predictor.autoCorrect("couldnt")).isEqualTo("couldn't")
        assertThat(predictor.autoCorrect("im")).isEqualTo("I'm")
        // Round 33: a PAIRED base is left alone.
        assertThat(predictor.autoCorrect("lets")).isEqualTo("lets")
    }
}
