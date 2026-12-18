package tribixbite.cleverkeys.clipboard

import tribixbite.cleverkeys.ClipboardTab

/**
 * Which actions the long-press sheet offers for one clip (2026-12-17 audit).
 *
 * The sheet was written beside the row buttons rather than from the same rules, and drifted from
 * them in two ways:
 *
 *  - **It offered Pin in the History tab even when the Pinned tab was disabled.** The row's pin
 *    button is hidden in that case (`clipboard_pinned_enabled`), and the Pinned tab itself is not
 *    shown, so holding a clip and choosing Pin stored a copy the user had no way to see — while the
 *    "added to Pinned" pulse fired on a tab icon that is not on screen. [ClipboardBulkPlans] has
 *    gated its bulk actions on the same two switches since 2026-10; the sheet now does the same.
 *  - **It omitted Add to Todos**, which the row buttons offer in both History and Pinned whenever
 *    the to-do tab is enabled. The sheet is the discoverable surface (the row buttons are small
 *    icons), so an action that exists only as an icon button is half-shipped.
 *
 * Pure policy: the view renders exactly this list, so what the sheet offers is testable without an
 * Android view. Partial-paste offers ("Paste only “…”") are content-derived and inserted right after
 * [Action.PASTE] by the view; they are not part of this plan.
 *
 * Deliberately not in the sheet: Tags, and the to-do tab's done/status buttons. They stay row-only —
 * Tags opens a panel rather than performing an action, and status cycling has no honest menu label.
 */
enum class ClipboardEntryAction { PASTE, SHOW_ALL, EDIT, PIN, UNPIN, ADD_TO_TODOS, COPY, DELETE }

object ClipboardEntryMenu {

    /**
     * The sheet's actions for [tab], in display order. [pinnedEnabled] and [todosEnabled] are the
     * user's tab switches: an action whose destination tab is off is never offered. Media clips get
     * no Edit (inline editing is text-only) and no Copy (the OS clipboard takes text here); Show all
     * is offered for them because expanding the row is the only way to see an image whole.
     */
    fun actionsFor(
        tab: ClipboardTab,
        isMedia: Boolean,
        pinnedEnabled: Boolean,
        todosEnabled: Boolean,
    ): List<ClipboardEntryAction> = buildList {
        add(ClipboardEntryAction.PASTE)
        add(ClipboardEntryAction.SHOW_ALL)
        if (!isMedia) add(ClipboardEntryAction.EDIT)
        when (tab) {
            ClipboardTab.HISTORY -> {
                // Same gate as the row's pin button, and for the same reason: with the Pinned tab
                // off there is nowhere for the copy to appear.
                if (pinnedEnabled) add(ClipboardEntryAction.PIN)
                if (todosEnabled) add(ClipboardEntryAction.ADD_TO_TODOS)
            }
            ClipboardTab.PINNED -> {
                // A row is only in the Pinned tab when that tab is enabled, so Unpin always applies.
                add(ClipboardEntryAction.UNPIN)
                if (todosEnabled) add(ClipboardEntryAction.ADD_TO_TODOS)
            }
            ClipboardTab.TODOS -> Unit
        }
        if (!isMedia) add(ClipboardEntryAction.COPY)
        add(ClipboardEntryAction.DELETE)
    }
}
