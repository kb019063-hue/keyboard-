package tribixbite.cleverkeys.clipboard

import com.google.common.truth.Truth.assertWithMessage
import org.junit.Test

/**
 * A text clip longer than the per-item limit is cut without leaving half a character behind
 * (round 18).
 *
 * The clip is read from a content URI through a stream and cut at the limit with a plain
 * `substring(0, maxChars)`. When the cut landed between the two halves of a surrogate pair — an
 * emoji, any character outside the Basic Multilingual Plane — the stored clip ended in a lone high
 * surrogate. Android stores that happily and the half character then travelled with every paste,
 * To-do entry and backup of that clip.
 */
class ClipboardTextLimitTest {

    private val emoji = "\uD83D\uDE00" // U+1F600, two chars: high, low

    @Test
    fun aCutThatWouldSplitAPairKeepsNeitherHalf() {
        val text = "ab" + emoji + "cd"
        assertWithMessage("cutting between the halves keeps the text before the emoji")
            .that(ClipboardTextLimit.cut(text, 3).toString()).isEqualTo("ab")
        assertWithMessage("and nothing of the emoji").that(ClipboardTextLimit.cut(text, 3).toString())
            .doesNotContain("\uD83D")
    }

    @Test
    fun aCutThatEndsOnThePairKeepsTheWholeEmoji() {
        val text = "ab" + emoji + "cd"
        assertWithMessage("the pair is whole when both halves are kept")
            .that(ClipboardTextLimit.cut(text, 4).toString()).isEqualTo("ab$emoji")
    }

    @Test
    fun anOrdinaryCutKeepsExactlyTheCharactersAskedFor() {
        assertThat1(ClipboardTextLimit.cut("hello world", 5).toString(), "hello")
        assertWithMessage("a limit at or beyond the whole text cuts nothing")
            .that(ClipboardTextLimit.cut("hello", 5).toString()).isEqualTo("hello")
        assertWithMessage("a limit of zero keeps nothing")
            .that(ClipboardTextLimit.cut("hello", 0).toString()).isEmpty()
    }

    private fun assertThat1(actual: String, expected: String) =
        assertWithMessage("cut to the requested length").that(actual).isEqualTo(expected)
}
