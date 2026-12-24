package tribixbite.cleverkeys

/** Pure rules for the quick language toggle (`primaryLangToggle`). */
object LanguageToggle {

    /**
     * The language the primary toggle switches to from [current].
     *
     * The stored alternate is Spanish until the user picks one, so choosing Spanish as the primary
     * language left both sides of the toggle equal: the key announced "Spanish" and changed
     * nothing, while Settings showed another language as the alternate. The toggle now goes to
     * English in that case, or to Spanish when English is the current language.
     */
    fun alternatePrimary(current: String, stored: String): String = when {
        stored != current -> stored
        current != Defaults.PRIMARY_LANGUAGE -> Defaults.PRIMARY_LANGUAGE
        else -> Defaults.PRIMARY_LANGUAGE_ALT
    }
}
