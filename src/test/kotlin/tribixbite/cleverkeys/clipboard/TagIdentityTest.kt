package tribixbite.cleverkeys.clipboard

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import org.junit.Test

/**
 * The clipboard tag panel compared tags with `==` while lowercasing what the user typed
 * (audit 2026-12-17).
 *
 * Typed tags go through `trim().lowercase()`, but tags also arrive verbatim from v3 backups — the
 * importer writes the exported `tags` JSON straight into the column — so a stored tag can be
 * `"Work"`. The Add button's duplicate guard (`contains(newTag)`), the suggestion subtraction
 * (`knownTags - currentTags.toSet()`) and the chip list were all exact-match, so:
 *
 *  - an entry could end up carrying both `"Work"` and `"work"` (the guard missed the duplicate),
 *  - the suggestion section offered a chip for a tag the entry already had, in the other case, and
 *    tapping it added the duplicate rather than doing nothing.
 *
 * Identity is now case-insensitive everywhere while the stored spelling is preserved for display.
 */
class TagIdentityTest {

    @Test
    fun typedTagsAreNormalized() {
        assertThat(TagIdentity.normalize("  Work  ")).isEqualTo("work")
        assertThat(TagIdentity.normalize("URGENT")).isEqualTo("urgent")
        assertThat(TagIdentity.normalize("   ")).isEmpty()
    }

    @Test
    fun identityIgnoresCase() {
        assertThat(TagIdentity.same("work", "Work")).isTrue()
        assertThat(TagIdentity.same("work", "works")).isFalse()
        assertThat(TagIdentity.contains(listOf("Work", "home"), "work")).isTrue()
        assertThat(TagIdentity.contains(listOf("Work", "home"), "home")).isTrue()
        assertThat(TagIdentity.contains(emptyList(), "work")).isFalse()
    }

    /** The bug: subtracting tag sets exactly left the other casing behind as a suggestion. */
    @Test
    fun aTagAlreadyOnTheEntryIsNotSuggestedInAnotherCase() {
        val known = setOf("Work", "home", "ideas")
        val current = listOf("work")

        assertWithMessage("an entry that already carries \"work\" is offered \"Work\" again")
            .that(TagIdentity.suggestions(known, current)).doesNotContain("Work")
        assertThat(TagIdentity.suggestions(known, current)).containsExactly("home", "ideas")
    }

    /** Imported spellings survive: suggestions come back exactly as the tag tables stored them. */
    @Test
    fun suggestionsKeepTheStoredSpelling() {
        val known = setOf("Work", "Travel")
        assertThat(TagIdentity.suggestions(known, emptyList())).containsExactly("Work", "Travel")
    }

    @Test
    fun suggestsEverythingWhenTheEntryHasNoTags() {
        val known = setOf("a", "b", "c")
        assertThat(TagIdentity.suggestions(known, emptyList())).containsExactly("a", "b", "c")
        assertThat(TagIdentity.suggestions(emptySet(), listOf("a"))).isEmpty()
    }

    /** A tag on the entry but absent from the known set must not disturb the suggestion list. */
    @Test
    fun unknownCurrentTagsAreIgnored() {
        assertThat(TagIdentity.suggestions(setOf("home"), listOf("never-stored")))
            .containsExactly("home")
    }
}
