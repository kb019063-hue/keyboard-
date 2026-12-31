package tribixbite.cleverkeys.clipboard

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import java.io.File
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

    // ── The tag FILTER: the second consumer of tag identity (2026-12-24) ──────────────────
    //
    // `ClipboardHistoryView.applyFilter` compared the dialog's checkbox text against each row's
    // tags with `in` (exact match), and `getAllPinnedTags`/`getAllTodoTags` built the checkbox
    // list from the stored spellings. An entry tagged "Work" by a v3 backup was therefore hidden
    // by the "work" chip the panel had just written for another entry — and the dialog offered
    // one chip per spelling, each matching only half of the entries carrying that tag.

    /** The reported case: the filter says "work", the entry says "Work". It must match. */
    @Test
    fun theFilterMatchesATagStoredInAnotherCase() {
        assertWithMessage("an entry tagged \"Work\" was hidden by a \"work\" filter")
            .that(TagIdentity.matches(listOf("Work"), setOf("work"), matchAll = false)).isTrue()
        assertThat(TagIdentity.matches(listOf("work"), setOf("WORK"), matchAll = false)).isTrue()
        assertThat(TagIdentity.matches(listOf("Work"), setOf("work"), matchAll = true)).isTrue()
    }

    @Test
    fun theFilterKeepsItsOrAndSemantics() {
        val entry = listOf("Work", "travel")
        // OR: one of the selected tags is enough.
        assertThat(TagIdentity.matches(entry, setOf("work", "home"), matchAll = false)).isTrue()
        // AND: every selected tag must be on the entry, still ignoring case.
        assertThat(TagIdentity.matches(entry, setOf("work", "TRAVEL"), matchAll = true)).isTrue()
        assertThat(TagIdentity.matches(entry, setOf("work", "home"), matchAll = true)).isFalse()
        assertThat(TagIdentity.matches(entry, setOf("home", "ideas"), matchAll = false)).isFalse()
    }

    @Test
    fun anEmptyFilterPassesEverythingAndAnUntaggedEntryMatchesNothing() {
        assertThat(TagIdentity.matches(listOf("Work"), emptySet(), matchAll = false)).isTrue()
        assertThat(TagIdentity.matches(emptyList(), emptySet(), matchAll = true)).isTrue()
        assertThat(TagIdentity.matches(emptyList(), setOf("work"), matchAll = false)).isFalse()
        assertThat(TagIdentity.matches(emptyList(), setOf("work"), matchAll = true)).isFalse()
    }

    /** One name per tag identity, so the dialog shows one chip per tag rather than one per spelling. */
    @Test
    fun tagListsFoldSpellingsOfTheSameTag() {
        assertThat(TagIdentity.distinct(listOf("Work", "work", "home")))
            .containsExactly("Work", "home")
        assertThat(TagIdentity.distinct(listOf("work", "Work"))).containsExactly("Work")
        assertThat(TagIdentity.distinct(listOf("  Work  ", "work"))).containsExactly("Work")
    }

    /** The surviving spelling does not depend on the order the rows were read in. */
    @Test
    fun theFoldedSpellingIsDeterministic() {
        val a = TagIdentity.distinct(listOf("travel", "Travel", "TRAVEL"))
        val b = TagIdentity.distinct(listOf("TRAVEL", "travel", "Travel"))
        assertThat(a).containsExactly("TRAVEL")
        assertThat(b).isEqualTo(a)
    }

    @Test
    fun blankTagsAreNotTags() {
        assertThat(TagIdentity.distinct(listOf("", "  ", "work"))).containsExactly("work")
        assertThat(TagIdentity.distinct(emptyList())).isEmpty()
    }

    // ── Wiring ───────────────────────────────────────────────────────────────────────────
    //
    // The rules above only matter if the two remaining consumers actually call them. Drift test,
    // in this repository's style for Android-side code: the view and the database cannot be
    // exercised on the JVM, so what is pinned is that they go through [TagIdentity].

    private fun source(relativePath: String): String {
        val file = File(relativePath)
        check(file.exists()) {
            "${file.path} not found — drift test must run with project root as CWD."
        }
        return file.readText()
    }

    @Test
    fun theTagFilterComparesThroughTagIdentity() {
        val text = source("src/main/kotlin/tribixbite/cleverkeys/clipboard/ClipboardHistoryView.kt")
        assertWithMessage(
            "applyFilter compares the filter's tags with an exact `in` again, so a filter for " +
                "\"work\" misses the entry a backup tagged \"Work\""
        ).that(text.contains("it in entry.tags")).isFalse()
        assertWithMessage("the tag filter no longer goes through TagIdentity.matches")
            .that(Regex("""TagIdentity\.matches\(entry\.tags,""").findAll(text).count()).isEqualTo(1)
    }

    /** The dialog's checkboxes are built from the folded list, so they must check by identity. */
    @Test
    fun theFilterDialogLightsUpAChipStoredInAnotherCase() {
        val text = source("src/main/kotlin/tribixbite/cleverkeys/clipboard/ClipboardManager.kt")
        assertWithMessage(
            "the dialog compares a stored selection with a chip label exactly, so a filter " +
                "saved as \"work\" leaves the \"Work\" chip unchecked while it still filters"
        ).that(text.contains("isChecked = tag in selectedTags")).isFalse()
        assertThat(text.contains("isChecked = TagIdentity.contains(selectedTags, tag)")).isTrue()
    }

    @Test
    fun theTagListsAreFoldedByTagIdentity() {
        val text = source("src/main/kotlin/tribixbite/cleverkeys/clipboard/ClipboardDatabase.kt")
        assertWithMessage(
            "getAllPinnedTags/getAllTodoTags collect raw spellings again, so the filter dialog " +
                "offers \"Work\" and \"work\" as two chips"
        ).that(Regex("""TagIdentity\.distinct\(""").findAll(text).count()).isEqualTo(2)
    }
}
