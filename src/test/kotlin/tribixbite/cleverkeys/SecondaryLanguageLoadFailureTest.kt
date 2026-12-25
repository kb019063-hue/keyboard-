package tribixbite.cleverkeys

import android.util.Log
import com.google.common.truth.Truth.assertWithMessage
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import io.mockk.verify
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.objenesis.ObjenesisStd

/**
 * A second language that fails to load must leave NO second language behind (round 15, fix 6).
 *
 * ## What was wrong
 * The user switched the second language from Spanish to a language whose dictionary could not
 * be read (a language pack removed between the setting and the load, a damaged pack, a bundled
 * language this build does not carry). The load answered "nothing" and the previous Spanish
 * dictionary stayed in place: the bar and the autocorrect went on offering Spanish words under a
 * setting that named another language, until the keyboard process was killed.
 *
 * ## How it is tested
 * The REAL `WordPredictor.loadSecondaryDictionaryAsync` runs. The predictor is allocated without
 * its constructor (Objenesis) and only the fields this path touches are seeded — the same
 * harness as `WordPredictorFuzzyTypingTest`. `context` stays null, which is exactly the "cannot
 * read any dictionary" answer of `buildSecondaryDictionary`; the loader is a mock that runs the
 * work inline, because the real one builds `Handler(Looper.getMainLooper())` in a field
 * initialiser, an android.jar stub that throws on the JVM (see `ImeTeardownExecutorShutdownTest`).
 */
class SecondaryLanguageLoadFailureTest {

    private lateinit var predictor: WordPredictor
    private lateinit var loader: AsyncDictionaryLoader

    @Before
    fun setUp() {
        mockkStatic(Log::class)
        every { Log.d(any(), any<String>()) } returns 0
        every { Log.i(any(), any<String>()) } returns 0
        every { Log.w(any(), any<String>()) } returns 0
        every { Log.e(any(), any<String>()) } returns 0
        every { Log.e(any(), any<String>(), any()) } returns 0

        predictor = ObjenesisStd().newInstance(WordPredictor::class.java)

        // The worker, inline: the task's result (the publishing step) runs right after it.
        loader = mockk(relaxed = true)
        every { loader.runOffMain(any()) } answers {
            val work: () -> Runnable? = firstArg()
            val publish: Runnable? = work.invoke()
            publish?.run()
            Unit
        }

        setField("closed", false)
        setField("asyncLoader", loader)
        setField("secondaryIndex", spanish())
        setField("secondaryLanguageCode", "es")
        // context, publishedLexiconLanguage, config: left null on purpose.
    }

    @After
    fun tearDown() = unmockkStatic(Log::class)

    @Test
    fun aSecondLanguageThatCannotBeLoadedUnloadsTheOneBeforeIt() {
        var told = false

        predictor.loadSecondaryDictionaryAsync("zz", Runnable { told = true })

        assertWithMessage("the previous second language is gone, not left offering its words")
            .that(predictor.hasSecondaryDictionary()).isFalse()
        assertWithMessage("and the keyboard says it has none")
            .that(secondaryLanguageCode()).isEqualTo("none")
        assertWithMessage("the caller is still told that the load is over").that(told).isTrue()
    }

    @Test
    fun turningTheSecondLanguageOffUnloadsItOnTheCallersThread() {
        var told = false

        predictor.loadSecondaryDictionaryAsync("none", Runnable { told = true })

        assertWithMessage("gone before the call returns, so the next keystroke has no second language")
            .that(predictor.hasSecondaryDictionary()).isFalse()
        assertThatNone()
        assertWithMessage("the caller is told at once").that(told).isTrue()
        assertWithMessage("nothing was handed to the loader thread")
            .that(runCatching { verify(exactly = 0) { loader.runOffMain(any()) } }.exceptionOrNull()).isNull()
    }

    // ------------------------------------------------------------------ harness

    private fun assertThatNone() =
        assertWithMessage("the keyboard says it has no second language")
            .that(secondaryLanguageCode()).isEqualTo("none")

    private fun secondaryLanguageCode(): String {
        val field = WordPredictor::class.java.getDeclaredField("secondaryLanguageCode")
        field.isAccessible = true
        return field.get(predictor) as String
    }

    private fun spanish() = NormalizedPrefixIndex().apply {
        addWord("hola", 200)
        addWord("gracias", 150)
    }

    private fun setField(name: String, value: Any?) {
        val field = WordPredictor::class.java.getDeclaredField(name)
        field.isAccessible = true
        field.set(predictor, value)
    }
}
