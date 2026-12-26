package tribixbite.cleverkeys

/**
 * Which word a list row shows, for the Dictionary Manager's two RecyclerView adapters
 * (round 23, 2026-12-22).
 *
 * Both adapters bound their rows from `holder.bindingAdapterPosition` instead of the `position`
 * argument the framework passes to `onBindViewHolder`. That position is not the one being bound:
 *
 *  - it is `NO_POSITION` for a holder that is not attached to a RecyclerView yet — which is the
 *    normal state of a holder being bound by the prefetch path;
 *  - it is the holder's *last known* position, which a `notifyDataSetChanged()` invalidates.
 *    `BaseWordAdapter.setWords` uses exactly that call, on purpose and for performance: the whole
 *    50,000-word list is swapped wholesale, so there is no granular change to map positions
 *    through, and a holder's remembered position can still be an index of the list that was just
 *    replaced.
 *
 * The toggle adapter then did `currentList[adapterPosition]` with no bounds check — the sibling
 * editable adapter had one (`adapterPosition - 1 < currentList.size`), which is how a later edit
 * to one of them could reintroduce a crash in the other. Filtering 50k words down to a handful
 * while a layout pass is in flight is precisely when the remembered position is out of range, and
 * the result was `IndexOutOfBoundsException` in a screen the user opened to manage their words.
 *
 * The rule now lives here, in one place, with no Android types: bind the row the framework asked
 * for, and treat any position that does not name a word as "nothing to show" rather than as an
 * index. The editable list reserves row 0 for its "+ Add word" button, so its rows are offset by
 * one — the offset that made the two adapters drift apart in the first place.
 */
object WordRowPolicy {

    /**
     * The word at [row] of a list that has no offset row (the Active/Disabled tabs), or null when
     * [row] is negative (which is what `RecyclerView.NO_POSITION` is) or past the end.
     */
    fun wordAt(words: List<DictionaryWord>, row: Int): DictionaryWord? = words.getOrNull(row)

    /**
     * The word at [row] of the editable list, whose row 0 is the "+ Add word" button and whose
     * rows 1..n are the words, or null for the button row and for any row past the end.
     */
    fun wordForEditableRow(words: List<DictionaryWord>, row: Int): DictionaryWord? {
        if (row <= 0) return null
        return words.getOrNull(row - 1)
    }
}
