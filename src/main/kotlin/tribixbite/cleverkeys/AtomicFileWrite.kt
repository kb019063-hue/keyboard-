package tribixbite.cleverkeys

import java.io.File
import java.io.FileOutputStream
import java.io.IOException

/**
 * Replace a file's contents all at once, or leave the old contents alone (2026-12-22, round 22).
 *
 * `File.writeText` truncates the target *first* and only then writes the bytes. Everything in
 * between is a window where the file on disk is not the old content and not the new content: the
 * process is killed by Android (a background process with no visible activity is killed without
 * warning), the disk fills up, the phone loses power. The user's data is then a truncated file —
 * and the code that reads it, which parses JSON, reports "malformed" and carries on without it.
 *
 * The two files in this app where that is not just inconvenient:
 *
 *  - the custom clipboard sanitisation ruleset (`url_rules/custom.substitutions.json`), whose
 *    import path promises — in its own KDoc — that "in every failure case the previous valid file
 *    (if any) is retained". That was true of a failed *download*, and false of a failed *write*:
 *    the old ruleset was already gone by the time the write could fail. The ruleset is a privacy
 *    control, so losing it silently is the worst case in the app.
 *  - a downloaded GIF animation (`gifs/full/…`), where any non-empty file counts as the animation,
 *    so a half-written one was inserted as a broken image.
 *
 * The fix is the pattern `ShortSwipeCustomizationManager` and `ClipboardMediaManager` already use:
 * write a scratch file beside the target, `fsync` it, then rename it over the target. On POSIX a
 * rename within one directory is atomic, so a reader sees one whole file or the other, never a
 * mixture. Any failure — the producer throwing, a full disk, the rename itself — deletes the
 * scratch file and reports false, and the target is exactly as it was.
 *
 * Pure `java.io`, no Android types, so the failure paths are unit-tested (`AtomicFileWriteTest`)
 * with a temporary directory.
 */
object AtomicFileWrite {

    /** Suffix of the scratch file that sits beside the target until the rename. */
    const val SCRATCH_SUFFIX = ".tmp"

    /**
     * Write [target] through [produce], atomically.
     *
     * [produce] receives the scratch stream and may throw; whatever it has written is discarded
     * when it does. Returns true only when the new content has replaced the old.
     *
     * @param target the file to replace; missing parent directories are created.
     * @param produce writes the new bytes to the given stream (not to [target]).
     */
    fun write(target: File, produce: (FileOutputStream) -> Unit): Boolean {
        val absolute = target.absoluteFile
        val directory = absolute.parentFile ?: return false
        val scratch = File(directory, absolute.name + SCRATCH_SUFFIX)
        return try {
            directory.mkdirs()
            FileOutputStream(scratch).use { out ->
                produce(out)
                out.flush()
                // The rename is only atomic with respect to what reached the storage device
                // once the scratch file's contents have; without this a power cut can leave
                // the renamed file empty.
                out.fd.sync()
            }
            if (!scratch.renameTo(absolute)) {
                throw IOException("could not replace ${absolute.name}")
            }
            true
        } catch (e: Exception) {
            scratch.delete()
            false
        }
    }

    /** [write] for text: UTF-8, no BOM, same all-or-nothing guarantee. */
    fun writeText(target: File, text: String): Boolean =
        write(target) { out -> out.write(text.toByteArray(Charsets.UTF_8)) }
}
