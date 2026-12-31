package tribixbite.cleverkeys.clipboard

/**
 * Tag identity for the clipboard tag panel — and for the two places that ask a different question
 * about tags: the tag FILTER ([matches]) and the tag LIST behind the filter dialog's checkboxes
 * ([distinct]). Pure, so it is unit-tested rather than drift-tested.
 *
 * The panel lowercases what the user types (`"Work"` → `"work"`), but tags also arrive verbatim
 * from v3 backups (`ClipboardDatabase` import writes `tags` straight into the column), so a stored
 * tag may be `"Work"` while a typed one is `"work"`. Comparing tags with `==` therefore let one
 * entry hold both spellings, and offered a suggestion chip for a tag the entry already carried —
 * tapping it added the duplicate. Identity here is case-insensitive; the stored spelling is what
 * gets displayed and saved, so an imported `"Work"` keeps its capital.
 */
object TagIdentity {

    /** The stored form of a freshly typed tag: surrounding space is noise, case is not identity. */
    fun normalize(raw: String): String = raw.trim().lowercase()

    /** Whether [a] and [b] name the same tag. */
    fun same(a: String, b: String): Boolean = a.equals(b, ignoreCase = true)

    /** Whether [tag] is already among [tags], ignoring case. */
    fun contains(tags: Collection<String>, tag: String): Boolean = tags.any { same(it, tag) }

    /**
     * The tags worth offering for an entry that already carries [current]: everything in [known]
     * that the entry does not already have, by [same]. Keeps the spellings [known] provided.
     */
    fun suggestions(known: Collection<String>, current: Collection<String>): Set<String> =
        known.filterNot { candidate -> contains(current, candidate) }.toSet()

    /**
     * Whether an entry carrying [tags] passes a tag FILTER of [selected] tags — the rule
     * `ClipboardHistoryView.applyFilter` applies to every row.
     *
     * The second consumer of tag identity, and it was left exact-match when the panel was fixed:
     * the filter dialog's checkboxes are built from the stored spellings, so an entry tagged
     * `"Work"` (a v3 backup writes tags verbatim) was hidden by a `"work"` filter and vice versa —
     * the tag was on the entry, was selectable in the dialog, and still returned nothing.
     *
     * An empty [selected] is no filter at all (everything passes, as the raw `tags.isNotEmpty()`
     * guard did); a non-empty one never matches an entry with no tags. [matchAll] is the dialog's
     * AND mode, otherwise OR.
     */
    fun matches(tags: Collection<String>, selected: Collection<String>, matchAll: Boolean): Boolean {
        if (selected.isEmpty()) return true
        return if (matchAll) selected.all { contains(tags, it) } else selected.any { contains(tags, it) }
    }

    /**
     * One name per tag identity, for the tag lists that are shown as a single chip per tag —
     * [tribixbite.cleverkeys.clipboard.ClipboardDatabase.getAllPinnedTags] and its To-do sibling,
     * which feed the filter dialog and the panel's suggestions.
     *
     * Both used to collect the stored spellings into a plain set, so `"Work"` and `"work"` came
     * back as two chips that each matched half the entries. Surrounding space is noise ([normalize]),
     * a blank tag is not a tag, and the surviving spelling is chosen deterministically — the
     * lexicographically first of the group — because the rows are read without an ORDER BY and a
     * chip whose label changes between two openings of the dialog reads as a second tag.
     */
    fun distinct(tags: Iterable<String>): Set<String> {
        val byIdentity = LinkedHashMap<String, String>()
        for (raw in tags) {
            val spelled = raw.trim()
            if (spelled.isEmpty()) continue
            val identity = normalize(spelled)
            val kept = byIdentity[identity]
            if (kept == null || spelled < kept) byIdentity[identity] = spelled
        }
        return byIdentity.values.toSet()
    }
}
