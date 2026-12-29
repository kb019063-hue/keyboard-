package tribixbite.cleverkeys

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import java.io.File

/**
 * The emoji table's group line is parsed as data, not trusted (2026-12-17 audit, round 77).
 *
 * [Emoji.init] used to read the boundaries inline — `tokens[i].toInt()`, then
 * `subList(last, next)` — and every consumer of the result assumed it had worked. One bad byte in
 * `res/raw/emojis.txt` therefore had three ways into the IME's main thread:
 *
 * * `"0 5 x 12"` → `NumberFormatException`, which escaped `init`'s `IOException`-only catch into
 *   the service's prewarm coroutine or `EmojiGroupButtonsBar`'s constructor;
 * * `"0 5 5 12"` → a zero-length group, and the bar labels each chip from
 *   `Emoji.getEmojisByGroup(i)[0]` → `IndexOutOfBoundsException` while the pane inflates;
 * * `"0 5 12"` on a 10-emoji table → `subList(5, 12)` → the same, one line lower.
 *
 * [EmojiGroupOffsets.parse] never throws: an untrustworthy line degrades to one group holding every
 * emoji (the pane still browses, it just cannot offer categories), and the table's accessors are
 * total so the "table never loaded" state — which `init` now reaches for *any* failure — is a
 * question the empty-state policy can answer instead of an exception.
 */
class EmojiGroupOffsetsTest {

    private val shippedLine = "0 171 2589 2749 2880 3099 3184 3450 3674 3944 3951"

    @Test
    fun theShippedLineCutsEveryEmojiIntoExactlyOneGroup() {
        val ranges = EmojiGroupOffsets.parse(shippedLine, 4070)

        // Ten boundaries, eleven groups: ten cuts plus the tail from 3951 to the end.
        assertThat(ranges).hasSize(11)
        assertThat(ranges.first()).isEqualTo(0 until 171)
        assertThat(ranges.last()).isEqualTo(3951 until 4070)
        assertTiles(ranges, 4070)
    }

    @Test
    fun theShippedTableAndItsLineStillAgree() {
        // The real resource, read the way the parser reads it: emoji lines, a blank line, the
        // group line. A table that grows without updating its boundaries fails here, in CI,
        // rather than as a group bar that labels the wrong chip.
        val file = File("res/raw/emojis.txt")
        check(file.isFile) { "${file.path} not found — drift test must run with the project root as CWD." }
        val lines = file.readLines()
        val blank = lines.indexOf("")
        assertThat(blank).isGreaterThan(0)
        val total = blank
        val line = lines.getOrNull(blank + 1)
        assertThat(line).isNotNull()

        val ranges = EmojiGroupOffsets.parse(line, total)
        assertThat(ranges).hasSize(11)
        assertTiles(ranges, total)
    }

    @Test
    fun nothingToCutUpIsNoGroups() {
        // No group line: the file ended early. No emoji: nothing to cut.
        assertThat(EmojiGroupOffsets.parse(null, 4070)).isEmpty()
        assertThat(EmojiGroupOffsets.parse(shippedLine, 0)).isEmpty()
        assertThat(EmojiGroupOffsets.parse("0 5 10", -3)).isEmpty()
    }

    @Test
    fun aLineWithNoUsableBoundariesIsOneGroup() {
        // Exactly what `"".split(" ")` meant before: no boundaries, one group over everything.
        assertThat(EmojiGroupOffsets.parse("", 12)).containsExactly(0 until 12)
        assertThat(EmojiGroupOffsets.parse("7", 12)).containsExactly(0 until 12)
        assertThat(EmojiGroupOffsets.parse("   ", 12)).containsExactly(0 until 12)
    }

    @Test
    fun anUntrustworthyLineDegradesToOneGroupInsteadOfThrowing() {
        val bad = listOf(
            "0 5 x 12",   // NumberFormatException in the old parse
            "0 5 5 12",   // the zero-length group the bar indexed [0] into
            "0 5 12 9",   // not ascending
            "0 5 99",     // past the end of the table (total 12 → 99)
            "0 -5 10",    // negative
            "0 12",       // boundary at total: a trailing empty group
            "0 1.5 9",    // not an integer
        )
        for (line in bad) {
            val ranges = EmojiGroupOffsets.parse(line, 12)
            assertThat(ranges).containsExactly(0 until 12)
            assertTiles(ranges, 12)
        }
    }

    @Test
    fun theFirstTokenIsIgnoredAsItAlwaysWas() {
        // The cursor has always started at zero whatever the line began with.
        val ranges = EmojiGroupOffsets.parse("3 4 9", 10)
        assertThat(ranges).containsExactly(0 until 4, 4 until 9, 9 until 10)
        assertTiles(ranges, 10)
    }

    // ── the wiring ───────────────────────────────────────────────────────────

    private val emoji = code(readSource("emoji/Emoji.kt"))
    private val bar = code(readSource("emoji/EmojiGroupButtonsBar.kt"))

    @Test
    fun initParsesThroughTheTotalFunctionAndSurvivesAnyFailure() {
        assertThat(emoji).contains("for (range in EmojiGroupOffsets.parse(groupLine, loadedAll.size))")
        assertThat(emoji).doesNotContain("tokens[i].toInt()")
        assertThat(emoji).doesNotContain("subList(last, next)")

        // Any failure ends with an unloaded table, not an exception on the caller's thread.
        assertThat(emoji).contains("} catch (e: Exception) {")
        assertThat(emoji).doesNotContain("catch (e: IOException)")
        assertThat(emoji).doesNotContain("import java.io.IOException")
    }

    @Test
    fun theAccessorsCopeWithAnUnloadedTable() {
        assertThat(emoji).contains("groups.getOrNull(groupIndex) ?: emptyList()")
        assertThat(emoji).doesNotContain("= groups[groupIndex]")

        // The bar cannot label a group it cannot read, and no chip index is unchecked.
        assertThat(bar).contains("Emoji.getEmojisByGroup(i).firstOrNull() ?: continue")
        assertThat(bar).doesNotContain("getEmojisByGroup(i)[0]")
    }

    // ── helpers ──────────────────────────────────────────────────────────────

    /** Every index in `[0, total)` belongs to exactly one range, and no range is empty. */
    private fun assertTiles(ranges: List<IntRange>, total: Int) {
        var next = 0
        for (range in ranges) {
            assertThat(range.first).isEqualTo(next)
            assertThat(range.last).isAtLeast(range.first)
            next = range.last + 1
        }
        assertThat(next).isEqualTo(total)
    }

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
