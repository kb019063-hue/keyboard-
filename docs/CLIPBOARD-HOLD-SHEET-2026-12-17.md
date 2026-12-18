# The clipboard hold sheet: one plan, the tab's actions (2026-12-17)

Audit of the long-press sheet (`ClipboardHistoryView.showEntryActions`) — the surface Gboard's
difference map calls *"Long-press item actions"*
([`GBOARD-REFERENCE-2026-12-13.md`](GBOARD-REFERENCE-2026-12-13.md), Appendix C).

## The defects

The sheet was written beside the row buttons rather than from the same rules, and had drifted:

1. **Pin was offered while the Pinned tab was disabled.** `clipboard_pinned_enabled = false` hides
   the Pinned tab and the row's pin button, but the sheet still listed *Pin*. Choosing it stored a
   copy in a table the user has no way to open, and the "added to Pinned" pulse fired at a tab icon
   that is not on screen. The bulk-action list has gated on the same switch since 2026-10
   (`ClipboardBulkPlans.actionsFor`); the sheet never did.
2. **Add to Todos was missing.** The row buttons offer it in History and Pinned whenever the to-do
   tab is enabled, so the action existed only as a small icon — on the surface that exists to make
   row actions discoverable.

## The fix

A pure plan, [`ClipboardEntryMenu`](../src/main/kotlin/tribixbite/cleverkeys/clipboard/ClipboardEntryMenu.kt),
decides the sheet's actions for `(tab, isMedia, pinnedEnabled, todosEnabled)`; the view renders
exactly that list. Order is stable: **Paste**, (partial-paste offers, content-derived), **Show all**,
**Edit**, then the tab's own action(s), **Copy**, **Delete**.

| Tab | Tab-specific actions |
|---|---|
| History | `Pin` (only when the Pinned tab is enabled), `Add to Todos` (only when the to-do tab is enabled) |
| Pinned | `Unpin` (always: the row is here, so the tab is on), `Add to Todos` (when enabled) |
| Todos | none — `todo_entry` in this tab *removes* the row, so "Add to Todos" here would delete the clip the user held |

Media clips keep **Show all** (the only way to see an image whole) and **Delete**, and lose **Edit**
(inline editing is text-only) and **Copy** (the OS clipboard takes text here).

## Deliberately not added

- **Tags** and the to-do tab's **done/status** buttons stay row-only. Tags opens a panel rather than
  performing an action, and status cycling has no honest one-line menu label.
- The sheet still does not paste media (`Paste` for a media clip goes through `commitContent`, which
  the row's paste button already covers; the sheet's Paste is the same call).

## Tests

`clipboard/ClipboardEntryMenuTest` — per-tab action lists in order, the two switch gates (the audit
bug), Unpin-stays-with-Pinned-off, the Todos tab never offering "Add to Todos", media losing
Edit/Copy, Paste-first/Delete-last and no duplicates across every flag combination, plus a
source-scan test that the view renders the plan and keeps the partial-paste offers inside the Paste
branch. Registered in `build.gradle` `pureTestClasses`.

`ClipboardPartialPasteWiringTest` continues to pass unchanged: the fragment offers are still in the
sheet, still labelled with the fragment, still paste only the fragment.
