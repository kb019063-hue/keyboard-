package tribixbite.cleverkeys.swipe

import android.content.Context
import java.io.File

/**
 * Cache key for data read from a language's installed pack.
 *
 * The swipe engines cached a language's contractions by its code alone, so importing a newer pack
 * for that language kept the old contractions until the app restarted. Every pack carries a
 * `dictionary.bin`, and an import replaces it, so its size and time identify the installed pack.
 */
internal object LanguagePackStamp {
    fun of(context: Context, language: String): String {
        val dictionary = File(context.filesDir, "langpacks/$language/dictionary.bin")
        return "$language:${dictionary.length()}:${dictionary.lastModified()}"
    }
}
