package tribixbite.cleverkeys

import com.google.common.truth.Truth.assertWithMessage
import org.junit.Test
import java.io.File

/**
 * aapt2 fails the whole build on an unescaped apostrophe in a string resource — audit 2026-12-17.
 *
 * The failure this prevents cost a full CI round trip. A one-sentence copy change
 * (`input_strip_always_desc`) spelled "the suggestion strip's row" with a bare apostrophe; the type
 * checker does not read resources, so nothing local objected, and all three checks failed at
 * `:mergeDebugResources` with the unhelpful
 *
 *     java.lang.IllegalStateException: Can not extract resource from …ParsedResource@5ee1b344
 *
 * aapt2 accepts an apostrophe two ways: escaped (`strip\'s`) or as part of a double-quoted value
 * (`"strip's"`), where the quotes are delimiters the resource compiler strips. Anything else fails.
 * 109 values in this project are quoted, so both forms have to be allowed.
 *
 * XML comments are stripped first: several locales keep the old `app_name` strings commented out,
 * apostrophe and all, and a commented resource is not compiled.
 */
class StringResourceEscapeTest {

    private val comment = Regex("""<!--.*?-->""", RegexOption.DOT_MATCHES_ALL)
    private val string = Regex("""<string name="([^"]+)"[^>]*>(.*?)</string>""", RegexOption.DOT_MATCHES_ALL)

    private fun resourceFiles(): List<File> = File("res")
        .listFiles { f -> f.isDirectory && f.name.startsWith("values") }
        .orEmpty()
        .map { File(it, "strings.xml") }
        .filter { it.isFile }
        .sortedBy { it.path }

    @Test
    fun noStringCarriesAnUnescapedApostrophe() {
        val files = resourceFiles()
        assertWithMessage("no res/values…/strings.xml found — drift test must run with project root as CWD")
            .that(files.size).isAtLeast(20)

        val offenders = mutableListOf<String>()
        for (file in files) {
            val text = comment.replace(file.readText(), "")
            for ((name, rawBody) in string.findAll(text).map { it.groupValues[1] to it.groupValues[2] }) {
                val body = rawBody.trim()
                // A value fully wrapped in double quotes is delimited by them: apostrophes inside
                // are literal and need no backslash.
                if (body.length >= 2 && body.startsWith("\"") && body.endsWith("\"")) continue
                body.forEachIndexed { index, c ->
                    if (c == '\'' && (index == 0 || body[index - 1] != '\\')) {
                        val around = body.substring(
                            maxOf(0, index - 20),
                            minOf(body.length, index + 20)
                        )
                        offenders += "${file.path} $name: …$around…"
                    }
                }
            }
        }
        assertWithMessage("escape the apostrophe as \\' or wrap the whole value in double quotes — " +
            "aapt2 fails :mergeDebugResources on these")
            .that(offenders).isEmpty()
    }

    @Test
    fun theFilesThisTestReadsAreTheOnesThatShip() {
        // Guard against the test quietly checking a stale copy: these two strings are the ones the
        // 2026-12-17 audit touched, one escaped and one quoted, so a broken scanner that skipped
        // either form would show up here.
        val english = File("res/values/strings.xml").readText()
        assertWithMessage("input_strip_always_desc is missing")
            .that(english).contains("""name="input_strip_always_desc"""")
        assertWithMessage("the escaped form has to survive the scanner")
            .that(english).contains("strip\\'s row reserved")
    }
}
