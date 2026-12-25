package tribixbite.cleverkeys.clipboard

/**
 * Tag identity for the clipboard tag panel. Pure, so it is unit-tested rather than drift-tested.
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
}
