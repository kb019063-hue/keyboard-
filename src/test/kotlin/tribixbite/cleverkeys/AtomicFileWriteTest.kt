package tribixbite.cleverkeys

import com.google.common.truth.Truth.assertWithMessage
import org.junit.After
import org.junit.Test
import java.io.File
import java.io.IOException
import java.nio.file.Files

/**
 * Round 22 (2026-12-22): `AtomicFileWrite` replaces a file's contents all at once or not at all.
 *
 * The bug it exists for: `File.writeText` truncates the target before writing, so the window
 * between the two is a file that is neither the old content nor the new. The custom clipboard
 * ruleset was written that way, by an import path whose own KDoc promises the previous valid file
 * survives every failure — and a JVM that is killed in that window (Android kills background
 * processes without warning) or a disk that fills up destroys exactly the ruleset the copy exists
 * to protect.
 *
 * The tests below are the properties the call sites rely on, not the implementation: after a
 * failed write the old file is byte-for-byte unchanged, no scratch file is left behind, and a
 * reader never sees a partial file. The last two tests pin the call sites to the helper, because
 * going back to an in-place write is silent in every other test in this repo.
 */
class AtomicFileWriteTest {

    private val dir: File = Files.createTempDirectory("atomic-file-write").toFile()

    @After
    fun cleanUp() {
        dir.deleteRecursively()
    }

    private fun target(name: String = "rules.json") = File(dir, name)

    @Test
    fun writesTheNewContentAndLeavesNothingBesideIt() {
        val f = target()
        assertWithMessage("the write should report success")
            .that(AtomicFileWrite.writeText(f, "{\"new\":true}")).isTrue()
        assertWithMessage("the target holds the new content")
            .that(f.readText(Charsets.UTF_8)).isEqualTo("{\"new\":true}")
        assertWithMessage("the scratch file is gone once the rename has happened")
            .that(File(dir, f.name + AtomicFileWrite.SCRATCH_SUFFIX).exists()).isFalse()
        assertWithMessage("nothing else was left in the directory")
            .that(dir.list()!!.toList()).containsExactly(f.name)
    }

    @Test
    fun aFailedWriteLeavesTheOldFileUntouched() {
        val f = target()
        f.writeText("{\"old\":true}")

        val wrote = AtomicFileWrite.write(f) { out ->
            // Half of the new content, then the failure a full disk would produce.
            out.write("{\"new\":".toByteArray(Charsets.UTF_8))
            throw IOException("No space left on device")
        }

        assertWithMessage("a failed write reports false").that(wrote).isFalse()
        assertWithMessage("the old content is still there, byte for byte")
            .that(f.readText(Charsets.UTF_8)).isEqualTo("{\"old\":true}")
        assertWithMessage("the scratch file was cleaned up")
            .that(File(dir, f.name + AtomicFileWrite.SCRATCH_SUFFIX).exists()).isFalse()
    }

    @Test
    fun aFailedWriteCreatesNoFileAtAll() {
        val f = target()
        val wrote = AtomicFileWrite.write(f) { throw IOException("interrupted") }
        assertWithMessage("a failed write reports false").that(wrote).isFalse()
        assertWithMessage("no empty or partial file was left behind").that(f.exists()).isFalse()
        assertWithMessage("and no scratch file either")
            .that(dir.list()!!.toList()).isEmpty()
    }

    @Test
    fun aReaderNeverSeesAPartialFile() {
        val f = target()
        f.writeText("{\"old\":true}")

        var duringWrite: String? = null
        AtomicFileWrite.write(f) { out ->
            out.write("{\"new\":true}".toByteArray(Charsets.UTF_8))
            // The bytes are on their way to the scratch file; the target must not have moved.
            duringWrite = f.readText(Charsets.UTF_8)
        }

        assertWithMessage("the target still held the old content while the new one was written")
            .that(duringWrite).isEqualTo("{\"old\":true}")
        assertWithMessage("and the rename finished the job")
            .that(f.readText(Charsets.UTF_8)).isEqualTo("{\"new\":true}")
    }

    @Test
    fun missingParentDirectoriesAreCreated() {
        val nested = File(File(dir, "url_rules"), "custom.substitutions.json")
        assertWithMessage("the write should succeed through a missing directory")
            .that(AtomicFileWrite.writeText(nested, "[]")).isTrue()
        assertWithMessage("the file is where the reader looks for it")
            .that(nested.readText(Charsets.UTF_8)).isEqualTo("[]")
    }

    @Test
    fun textIsWrittenAsUtf8() {
        val f = target()
        val text = "{\"provider\":\"اسم\",\"note\":\"naïve café — 日本語\"}"
        AtomicFileWrite.writeText(f, text)
        assertWithMessage("every character survives the round trip")
            .that(f.readText(Charsets.UTF_8)).isEqualTo(text)
    }

    @Test
    fun theRulesetCopyIsAllOrNothing() {
        val src = File("src/main/kotlin/tribixbite/cleverkeys/ui/settings/io/SettingsClipboardHandlers.kt").readText()
        assertWithMessage("the ruleset copy goes through AtomicFileWrite")
            .that(src).contains("AtomicFileWrite.writeText(customFile, json)")
        assertWithMessage("the ruleset is no longer written in place (writeText truncates first)")
            .that(src.contains("customFile.writeText(")).isFalse()
        assertWithMessage("a failed copy is reported instead of silently keeping the old rules")
            .that(src).contains("clipboard_rules_save_failed")
    }

    @Test
    fun noGifFileWriterBypassesTheHelper() {
        // Retargeted 2026-12-17: the two `cacheFullAnimation` overloads this used to count were
        // deleted (no callers — see DeadPlumbingDriftTest). The invariant they were pinned for is
        // about WRITERS, not about that one function: every GIF file write must go through the
        // all-or-nothing helper, because `insertGif`/the grid treat any non-empty file as usable.
        val src = File("src/main/kotlin/tribixbite/cleverkeys/gif/GifAssetManager.kt").readText()
        assertWithMessage("the import copies still go through AtomicFileWrite")
            .that(src).contains("AtomicFileWrite.write(")
        assertWithMessage("nothing writes straight into a GIF file any more")
            .that(src.contains("FileOutputStream(")).isFalse()
        assertWithMessage("nothing truncates a GIF destination before the copy finishes")
            .that(src.contains("copyTo(destFile, overwrite = true)")).isFalse()
    }
}
