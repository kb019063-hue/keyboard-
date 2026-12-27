package tribixbite.cleverkeys.clipboard

/**
 * How the clipboard's three media-path scans combine into one answer — and when there is no answer
 * at all.
 *
 * `ClipboardDatabase.getReferencedMediaPaths` asks three tables (`clipboard_entries`,
 * `pinned_entries`, `todo_entries`) which files they still point at. The sweep used to `try` the
 * whole loop at once and `catch` into the partial `mutableSetOf` it was filling. A failure on the
 * second table therefore produced a set that looked authoritative but was missing that table's
 * files, and [ClipboardMediaManager.cleanupOrphans] deletes every file that is *not* in the set it
 * is given: a transient `SQLiteDatabaseLockedException` (or a database whose `media_path` column a
 * half-finished upgrade never added) silently deleted the user's pinned images, and — if the
 * database could not be opened at all, so not one table was scanned — every clipboard image on the
 * device, on the next start, every time.
 *
 * The distinction that fixes it is between "the scan ran and found nothing" and "the scan did not
 * run". The first is a real answer (a fresh install has no clips; its stale files may go) and must
 * stay [emptySet]. The second is `null`, and no caller may delete on it.
 *
 * Pure so it is unit-tested rather than drift-tested.
 */
object MediaReferenceScan {

    /**
     * Combine one result per table: the union of the tables that were read, or `null` as soon as
     * any table's scan failed.
     *
     * `null` is contagious on purpose. A caller that deletes files cannot use a set that is merely
     * the best effort so far, and a caller that packs a backup cannot tell an absent file from an
     * unreadable table either.
     *
     * An empty [perTableResults] is also `null`: nothing scanned is not the same as nothing
     * referenced, and an empty list would otherwise read as "delete everything".
     */
    fun combine(perTableResults: List<Set<String>?>): Set<String>? {
        if (perTableResults.isEmpty()) return null
        if (perTableResults.any { it == null }) return null
        val union = LinkedHashSet<String>()
        for (table in perTableResults) {
            table?.let(union::addAll)
        }
        return union
    }

    /**
     * Whether a scan may be used to decide what to delete.
     *
     * Named rather than left as `!= null` at each call site so the rule has one home: a partial or
     * missing scan never authorises a delete.
     */
    fun authorisesDeletion(scan: Set<String>?): Boolean = scan != null
}
