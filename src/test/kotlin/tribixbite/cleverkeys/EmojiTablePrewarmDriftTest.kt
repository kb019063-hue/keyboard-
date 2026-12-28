package tribixbite.cleverkeys

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import java.io.File

/**
 * The emoji table was parsed on the main thread the first time the pane opened (2026-12-17 audit).
 *
 * `res/raw/emojis.txt` is ~50 KB and ~4,100 entries: one [Emoji] object with its [KeyValue] each,
 * a `stringMap` insert per entry, and the group-index line split into sub-lists. `Emoji.init` did
 * all of that from `EmojiGridView`'s constructor — on the main thread, while the user was waiting
 * for the pane to appear after pressing the key — and it was the last piece of pane-open work still
 * on the UI thread: the keyword index that powers emoji *search* is prewarmed off-main from
 * `CleverKeysService.onCreate`, thumbnails are decoded off-main, glyph support is memoised.
 *
 * This pins the three properties that make the move safe and effective:
 *
 *  - the parse happens once, published whole (locals, then a volatile flag written last), so a
 *    background prewarm and a main-thread pane open can never race into a half-built table;
 *  - [Emoji.prewarm] does the parse on `Dispatchers.IO` and is called at service start, next to the
 *    keyword index's prewarm;
 *  - both pane entry points still call `Emoji.init`, so a process where the prewarm has not
 *    finished (or never ran) is slow, not broken.
 *
 * A `Resources`-backed parse cannot run in a JVM test, so this is a source scan, in the convention
 * of [EmojiKeywordIndexLifecycleTest].
 */
class EmojiTablePrewarmDriftTest {

    private val emoji = code(readSource("emoji/Emoji.kt"))

    @Test
    fun theParseIsPublishedWholeAndOnce() {
        val init = emoji.substringAfter("fun init(res: Resources)").substringBefore("\n        }")

        // Double-checked, with a volatile flag read first and written last.
        assertThat(emoji).contains("@Volatile\n        private var initialized = false")
        assertThat(emoji).contains("synchronized(initLock)")
        assertThat(init.substringBefore("synchronized(initLock)")).contains("if (initialized) return")
        assertThat(init.substringAfter("synchronized(initLock)")).contains("if (initialized) return")

        // Built into locals, published at the end: a parse that throws leaves nothing behind.
        assertThat(init).contains("val loadedAll = mutableListOf<Emoji>()")
        assertThat(init).contains("all.addAll(loadedAll)")
        assertThat(init).doesNotContain("all.add(e)")
        assertThat(init.indexOf("initialized = true"))
            .isGreaterThan(init.indexOf("groups.addAll(loadedGroups)"))
    }

    @Test
    fun prewarmParsesOffTheMainThread() {
        val prewarm = emoji.substringAfter("fun prewarm(res: Resources)").substringBefore("\n        }")

        assertThat(prewarm).contains("Dispatchers.IO")
        assertThat(prewarm).contains("launch { init(res) }")
        // Idempotent: a second call after the parse is a no-op.
        assertThat(prewarm).contains("if (initialized) return")
    }

    @Test
    fun theServiceWarmsTheTableNextToTheKeywordIndex() {
        val service = code(readSource("../CleverKeysService.kt"))

        val index = service.indexOf("EmojiKeywordIndex.prewarm(this)")
        val table = service.indexOf("Emoji.prewarm(resources)")
        assertThat(index).isAtLeast(0)
        assertThat(table).isAtLeast(0)
        // Same warm-up block at service start: the index is useless as a head start if the table it
        // resolves against is parsed later, on the pane's thread.
        assertThat(table).isGreaterThan(index)
        assertThat(table - index).isLessThan(400)
    }

    @Test
    fun everyPaneEntryPointStillInitialises() {
        // A missed prewarm must cost a parse, never a blank pane or an IndexOutOfBounds from an
        // empty `groups`.
        for (path in listOf("emoji/EmojiGridView.kt", "emoji/EmojiGroupButtonsBar.kt")) {
            assertThat(code(readSource(path))).contains("Emoji.init(context.resources)")
        }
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
