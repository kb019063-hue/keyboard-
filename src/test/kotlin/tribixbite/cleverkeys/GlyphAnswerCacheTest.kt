package tribixbite.cleverkeys

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import java.io.File

/**
 * Glyph-support answers were re-probed on every emoji pane open (2026-12-17 audit).
 *
 * `EmojiGridView.isRenderable` memoised `TextPaint.hasGlyph` / `EmojiCompat.getEmojiMatch` answers in
 * a per-**view** map — and a grid is built on every pane open and thrown away on close. So the whole
 * shown group (~200 cells for a category, and a broad search can match a thousand) was probed again
 * on the main thread each time the pane opened.
 *
 * The answers are not view state: they depend on the **typeface** the cells render with and on
 * **EmojiCompat's load state**. [GlyphAnswerCache] keys on both — typeface held weakly, every entry
 * stamped with the state it was computed under, and a state the cache has not seen voids all of them
 * — so a stale answer (a hidden emoji the font can now draw, or a blank tile it cannot) cannot
 * survive a font change. These tests pin those rules, since a wrong cache here is precisely the #181
 * defect the per-view map was avoiding.
 */
class GlyphAnswerCacheTest {

    /** Stand-ins for a typeface: the cache only needs identity. */
    private val faceA = Any()
    private val faceB = Any()

    private val default = 0
    private val succeeded = 2

    @Test
    fun answersAreMemoisedPerTypefaceAndState() {
        val cache = GlyphAnswerCache<Any>()

        assertThat(cache.get(faceA, "😀", succeeded)).isNull()
        cache.put(faceA, "😀", succeeded, true)
        cache.put(faceA, "🙂", succeeded, false)

        assertThat(cache.get(faceA, "😀", succeeded)).isTrue()
        assertThat(cache.get(faceA, "🙂", succeeded)).isFalse()
        assertThat(cache.get(faceA, "🚀", succeeded)).isNull()
        assertThat(cache.sizeFor(faceA)).isEqualTo(2)
    }

    @Test
    fun aDifferentEmojiCompatStateVoidsEverything() {
        val cache = GlyphAnswerCache<Any>()
        cache.put(faceA, "😀", default, false) // system font cannot draw it yet

        // The downloadable font landing changes the answer — and the whole cache with it.
        assertThat(cache.get(faceA, "😀", succeeded)).isNull()

        cache.put(faceA, "😀", succeeded, true)
        assertThat(cache.get(faceA, "😀", succeeded)).isTrue()
        // The old state's entry is gone, not merely shadowed.
        assertThat(cache.get(faceA, "😀", default)).isNull()
        assertThat(cache.sizeFor(faceA)).isEqualTo(1)
    }

    @Test
    fun typefacesDoNotSeeEachOthersAnswers() {
        val cache = GlyphAnswerCache<Any>()
        cache.put(faceA, "😀", succeeded, true)

        assertThat(cache.get(faceB, "😀", succeeded)).isNull()

        cache.put(faceB, "😀", succeeded, false)
        assertThat(cache.get(faceA, "😀", succeeded)).isTrue()
        assertThat(cache.get(faceB, "😀", succeeded)).isFalse()
    }

    @Test
    fun aBucketStopsGrowingAtItsCap() {
        val cache = GlyphAnswerCache<Any>(maxEntriesPerKey = 2)
        cache.put(faceA, "a", succeeded, true)
        cache.put(faceA, "b", succeeded, true)

        // A third entry is dropped rather than growing the cache without bound...
        cache.put(faceA, "c", succeeded, true)
        assertThat(cache.sizeFor(faceA)).isEqualTo(2)
        assertThat(cache.get(faceA, "c", succeeded)).isNull()

        // ...but an existing entry can still be refreshed in place.
        cache.put(faceA, "a", succeeded, false)
        assertThat(cache.get(faceA, "a", succeeded)).isFalse()
        assertThat(cache.sizeFor(faceA)).isEqualTo(2)
    }

    @Test
    fun tooManyTypefacesResetTheCache() {
        // A theme change per pane open would otherwise accumulate every font the user ever tried.
        val cache = GlyphAnswerCache<Any>(maxKeys = 2)
        cache.put(faceA, "😀", succeeded, true)
        cache.put(faceB, "😀", succeeded, true)

        val faceC = Any()
        cache.put(faceC, "😀", succeeded, false)

        assertThat(cache.get(faceA, "😀", succeeded)).isNull()
        assertThat(cache.get(faceB, "😀", succeeded)).isNull()
        assertThat(cache.get(faceC, "😀", succeeded)).isFalse()
    }

    @Test
    fun clearEmptiesItAndTheNextStateIsWhateverArrives() {
        val cache = GlyphAnswerCache<Any>()
        cache.put(faceA, "😀", succeeded, true)

        cache.clear()

        assertThat(cache.get(faceA, "😀", succeeded)).isNull()
        cache.put(faceA, "😀", default, false)
        assertThat(cache.get(faceA, "😀", default)).isFalse()
    }

    @Test
    fun theGridConsultsTheSharedMemoBeforeProbing() {
        val grid = code(readSource("emoji/EmojiGridView.kt"))

        val isRenderable = grid.substringAfter("private fun isRenderable(emoji: Emoji): Boolean {")
            .substringBefore("\n    }\n")
        val memoAt = isRenderable.indexOf("EmojiGlyphAnswers.get(")
        val probeAt = isRenderable.indexOf("EmojiGlyphSupport.hasDisplayGlyph(")
        assertThat(memoAt).isAtLeast(0)
        // Memo first: the probe is what this exists to avoid.
        assertThat(memoAt).isLessThan(probeAt)
        // Stored only when the answer is stable — the loading-state rule the per-view map follows.
        assertThat(isRenderable).contains("if (!EmojiCompatGlyphs.isLoading())")
        assertThat(isRenderable.indexOf("EmojiGlyphAnswers.put("))
            .isGreaterThan(isRenderable.indexOf("if (!EmojiCompatGlyphs.isLoading())"))
        // The per-view map still short-circuits ahead of both (an open pane never pays for a map hit
        // plus a memo lookup).
        assertThat(isRenderable.substring(0, memoAt)).contains("glyphSupport[emoji]?.let { return it }")

        // The state the answers are stamped with is EmojiCompat's, with a distinct value when there
        // is no instance at all (so "not configured" cannot collide with a platform state).
        assertThat(grid).contains("fun loadState(): Int =")
        assertThat(grid).contains("private const val NOT_CONFIGURED = -1")
    }

    // ── helpers ──────────────────────────────────────────────────────────────

    private fun readSource(relative: String): String {
        val file = File("src/main/kotlin/tribixbite/cleverkeys", relative)
        check(file.isFile) {
            "${file.path} not found — drift test must run with the project root as CWD."
        }
        return file.readText()
    }

    /** Drops comment-only lines, so a documented call cannot satisfy a code assertion. */
    private fun code(text: String): String =
        text.lines()
            .filterNot { line ->
                val t = line.trim()
                t.startsWith("//") || t.startsWith("*") || t.startsWith("/*")
            }
            .joinToString("\n")
}
