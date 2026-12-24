package tribixbite.cleverkeys

import android.content.ContentResolver
import android.net.Uri
import java.io.FileNotFoundException
import java.io.OutputStream

/**
 * Open [uri] to write a whole new file over whatever it holds.
 *
 * Two things the plain `openOutputStream(uri)?.use { }` got wrong for an export:
 *  - its mode is "w", which does not promise to truncate. Saving over a longer file could leave the
 *    old file's tail after the new content, and a backup like that cannot be read back.
 *  - a null stream skipped the block, so the export wrote nothing and reported success.
 *
 * A provider may refuse "wt"; the plain mode is then better than no export.
 */
fun ContentResolver.openForExport(uri: Uri): OutputStream {
    val stream = try {
        openOutputStream(uri, "wt")
    } catch (e: FileNotFoundException) {
        openOutputStream(uri)
    } catch (e: IllegalArgumentException) {
        openOutputStream(uri)
    } catch (e: UnsupportedOperationException) {
        openOutputStream(uri)
    }
    return stream ?: throw ClassifiedIoException(
        IoFailureReason.FILE_NOT_FOUND, "Could not open the file for writing"
    )
}

/**
 * MIME type to register an exported file under. MediaStore appends the type's own extension when
 * the name does not already have it, so a ZIP saved as JSON would come out as `backup.zip.json`.
 */
internal fun exportMimeType(fileName: String): String =
    when (fileName.substringAfterLast('.', "").lowercase(java.util.Locale.ROOT)) {
        "json" -> "application/json"
        "zip" -> "application/zip"
        else -> "application/octet-stream"
    }
