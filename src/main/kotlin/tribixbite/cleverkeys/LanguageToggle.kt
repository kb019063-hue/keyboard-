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

    /**
     * The four language slots once [code] has no dictionary left (its pack was deleted).
     *
     * Left selected, it gave a keyboard with no suggestions while the dropdown, which no longer
     * lists it, showed its first entry as chosen (round 15). The selection goes back to the
     * default, a second language that lost its dictionary becomes "none", and neither side of
     * the primary toggle is left pointing at the language that was deleted.
     *
     * @property primary the primary language afterwards.
     * @property primaryAlt the alternate of the primary toggle afterwards — never [code], and
     *   not equal to [primary] when another language is known ([available]).
     * @property secondary the second language afterwards, [none] when it was [code].
     * @property secondaryAlt its alternate, likewise [none] when it was [code].
     * @param available the languages that still have a dictionary, best first. With it the
     *   toggle lands on one the keyboard can actually load; without it (a caller that has no
     *   list) the two defaults are the only candidates, and when those two ARE the deleted
     *   language and the new primary the alternate falls back to the default primary.
     */
    data class Deselected(
        val primary: String,
        val primaryAlt: String,
        val secondary: String,
        val secondaryAlt: String,
    )

    fun deselect(
        code: String,
        primary: String,
        primaryAlt: String,
        secondary: String,
        secondaryAlt: String,
        none: String,
        available: List<String> = emptyList(),
    ): Deselected {
        val newPrimary = if (primary != code) {
            primary
        } else {
            otherThan(setOf(code), listOf(Defaults.PRIMARY_LANGUAGE, Defaults.PRIMARY_LANGUAGE_ALT) + available)
        }
        val newPrimaryAlt = if (primaryAlt != code && primaryAlt != newPrimary) {
            primaryAlt
        } else {
            otherThan(
                setOf(code, newPrimary),
                listOf(primaryAlt, Defaults.PRIMARY_LANGUAGE_ALT, Defaults.PRIMARY_LANGUAGE) + available,
            )
        }
        return Deselected(
            primary = newPrimary,
            primaryAlt = newPrimaryAlt,
            secondary = if (secondary == code) none else secondary,
            secondaryAlt = if (secondaryAlt == code) none else secondaryAlt,
        )
    }

    /** The first candidate that is not blank and not in [excluded]; the default when none is. */
    private fun otherThan(excluded: Set<String>, candidates: List<String>): String =
        candidates.firstOrNull { it.isNotBlank() && it !in excluded } ?: Defaults.PRIMARY_LANGUAGE
}
