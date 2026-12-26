package tribixbite.cleverkeys

import com.google.common.truth.Truth.assertWithMessage
import org.junit.Test
import java.io.File

/**
 * What the Dictionary Manager's search box finds (round 18).
 *
 * The box answered from a 1..3-character PREFIX index filtered by `contains`, so a query only
 * found words that started with its first three characters. Typing `berry` found `berry` and
 * never `strawberry`; `play` never found `display`. It looked like a working search — the list did
 * show words — and only words that happened to start with the query were ever reachable.
 *
 * [WordSearch] is the rule; the source scan below pins that `MainDictionarySource.searchWords`
 * actually uses it, because the class itself needs Android assets and cannot be driven here.
 */
class WordSearchTest {

    private fun word(text: String) = DictionaryWord(
        word = text,
        frequency = 200,
        source = WordSource.MAIN,
    )

    private val dictionary = listOf(
        "berry", "strawberry", "blackberry", "play", "display", "playful",
        "photograph", "graphic", "grape", "abracadabra",
    ).map { word(it) }

    private fun found(query: String): List<String> =
        WordSearch.filter(dictionary, query.lowercase()).map { it.word }

    @Test
    fun aQueryFindsTheWordItSitsInside() {
        assertWithMessage("'berry' must find the word it is part of")
            .that(found("berry")).containsAtLeast("berry", "strawberry", "blackberry")
        assertWithMessage("'play' must find 'display'").that(found("play")).contains("display")
        assertWithMessage("'graph' must find 'photograph'").that(found("graph")).contains("photograph")
    }

    @Test
    fun aQueryOfOneOrTwoLettersMatchesOnlyTheStartOfAWord() {
        // Every word contains a single letter somewhere; a list of 60,000 rows is not an answer.
        assertWithMessage("'be' finds the words that begin with it")
            .that(found("be")).containsExactly("berry")
        assertWithMessage("and not the ones that only contain it")
            .that(found("be")).doesNotContain("blackberry")
        assertWithMessage("'berry' still requires the whole word to be looked at")
            .that(WordSearch.needsWholeList("berry")).isTrue()
        assertWithMessage("but 'be' does not").that(WordSearch.needsWholeList("be")).isFalse()
    }

    @Test
    fun theCaseOfTheQueryAndOfTheWordDoesNotMatter() {
        val upper = DictionaryWord(word = "BERTIE", frequency = 200, source = WordSource.MAIN)
        assertWithMessage("a lowercase query finds an uppercase word")
            .that(WordSearch.matches(upper.word, "bert")).isTrue()
        assertWithMessage("and the index path agrees")
            .that(WordSearch.matches(upper.word, "be")).isTrue()
        assertWithMessage("a word that does not contain it is not a hit")
            .that(WordSearch.matches("strawberry", "logan")).isFalse()
    }

    /**
     * Round 20: typing one more letter re-scans only what the previous letter found. Every word
     * that contains a longer query contains its shorter beginning, so nothing can be missed.
     */
    @Test
    fun aLongerQueryLooksOnlyWhereTheShorterOneFoundHits() {
        val corpus = listOf("bert", "bertie", "berry", "strawberry", "blackberry", "zebra").map { word(it) }
        val be = WordSearch.filter(corpus, "be")   // bert, bertie, berry
        val base = WordSearch.searchBase(WordSearch.Hits("be", be), "bert")

        assertWithMessage("the extension reuses the shorter query's hits").that(base).isNotNull()
        assertWithMessage("and they are fewer than the whole dictionary")
            .that(base!!.size).isLessThan(corpus.size)
        val narrowed = WordSearch.filter(base, "bert").map { it.word }
        assertWithMessage("the result is what a full scan would have found")
            .that(narrowed).isEqualTo(WordSearch.filter(corpus, "bert").map { it.word })
        assertWithMessage("which is both words that carry it").that(narrowed)
            .isEqualTo(listOf("bert", "bertie"))
    }

    @Test
    fun nothingIsReusedWhenTheQueryDoesNotExtendThePreviousOne() {
        val hits = WordSearch.Hits("bert", listOf(word("bert"), word("bertie")))
        assertWithMessage("backspace").that(WordSearch.searchBase(hits, "ber")).isNull()
        assertWithMessage("the same query again").that(WordSearch.searchBase(hits, "bert")).isNull()
        assertWithMessage("a different query").that(WordSearch.searchBase(hits, "play")).isNull()
        assertWithMessage("no previous query at all").that(WordSearch.searchBase(null, "bert")).isNull()
        assertWithMessage("an extension is reused")
            .that(WordSearch.searchBase(hits, "bertie")).isNotNull()
    }

    @Test
    fun theSearchActuallyUsesTheRule() {
        val source = File("src/main/kotlin/tribixbite/cleverkeys/DictionaryDataSource.kt")
        check(source.exists()) { "${source.path} not found — drift test must run with project root as CWD." }
        val text = source.readText()
        val at = text.indexOf("override suspend fun searchWords(query: String)")
        check(at >= 0) { "MainDictionarySource.searchWords not found — was it renamed?" }
        val body = text.substring(at, minOf(at + 3000, text.length))

        assertWithMessage("a query that can sit inside a word scans the whole cached list")
            .that(body).contains("WordSearch.needsWholeList(lowerQuery)")
        assertWithMessage("and the scan runs off the main thread")
            .that(body).contains("withContext(Dispatchers.IO) { WordSearch.filter(")
        assertWithMessage("the index path uses the same rule, so the two cannot disagree")
            .that(body).contains("WordSearch.matches(it.word, lowerQuery)")
        assertWithMessage("a longer query scans the previous hits, not the whole list")
            .that(body).contains("WordSearch.searchBase(substringHits, lowerQuery)")
        assertWithMessage("and a reloaded dictionary drops a search that describes the old list")
            .that(text).contains("private fun installCachedWords")
        assertWithMessage("the stored hits are cleared with the cache")
            .that(text).contains("substringHits = null")
    }
}
