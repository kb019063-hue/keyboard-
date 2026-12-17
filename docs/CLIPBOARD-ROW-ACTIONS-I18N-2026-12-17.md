# Clipboard row actions: translated everywhere (2026-12-17)

Follow-up to [`CLIPBOARD-PARTIAL-PASTE-2026-12-17.md`](CLIPBOARD-PARTIAL-PASTE-2026-12-17.md)
and the last open item on the Gboard behaviour map
([`GBOARD-REFERENCE-2026-12-13.md`](GBOARD-REFERENCE-2026-12-13.md), Appendix C).

## The gap

The long-press menu of a clip has twelve labels. Five existed in all 21 shipped locales — "Paste
only …", "Add to Pinned", "Add to Todos", "Merge into one clipping", "Clean up spaces and line
breaks" — and seven existed **only in English**:

`clipboard_action_paste`, `clipboard_action_pin`, `clipboard_action_unpin`,
`clipboard_action_edit`, `clipboard_action_expand` ("Show all"), `clipboard_action_delete`,
`clipboard_action_copy`.

So on a German or Japanese device the menu read "Nur „…“ einfügen" next to "**Pin**", "**Unpin**",
"**Show all**", "**Delete**": Android falls back to `values/` per string, which turns a partially
translated menu into a visibly mixed one. The code was never the problem — every label already went
through `R.string` (`ClipboardHistoryView.showEntryActions`, `ClipboardManager.showSelectionActions`)
— only the resources were missing.

## What changed

The seven labels were translated into all 21 locales, matching the style each file already uses
(infinitive in German/Czech/Russian, imperative in Polish/Romanian/Spanish, nominal in Hungarian,
`I-` verb forms in Filipino, masdar in Persian):

| Key | English | de | ja | pl | fa |
|---|---|---|---|---|---|
| `paste` | Paste | Einfügen | 貼り付け | Wklej | جای‌گذاری |
| `pin` | Pin | Anheften | ピン留め | Przypnij | سنجاق کردن |
| `unpin` | Unpin | Lösen | ピン留めを解除 | Odepnij | برداشتن سنجاق |
| `edit` | Edit | Bearbeiten | 編集 | Edytuj | ویرایش |
| `expand` | Show all | Alle anzeigen | すべて表示 | Pokaż wszystko | نمایش همه |
| `delete` | Delete | Löschen | 削除 | Usuń | حذف |
| `copy` | Copy | Kopieren | コピー | Kopiuj | کپی |

(The full table is the 21 locale files; the columns above are illustrative, not the source of
truth.)

## How it is pinned

`TranslationCoverageDriftTest` gained a `clipboardRowActions` set, added to its `required`
collection, so the existing three checks now cover these keys in all 21 locales:

- presence **and element type** (a `<string>`, not a `<plurals>` — the runtime lookup would break),
- indexed-argument preservation (`clipboard_action_paste_part` keeps its `%1$s` in every locale —
  the partial-paste label would otherwise lose the fragment it names),
- the "not an English copy-paste" threshold (each key is textually different in at least 20 of 21
  locales; the guard requires 12).

On top of that, `everyRowActionInTheSourceIsTranslatedEverywhere` scans
`src/main/kotlin` for `R.string.clipboard_action_*` and asserts the set found is **exactly** the
pinned one. A new row action added to the menu without a translation now fails a test instead of
falling back to English on 21 devices at once.

## Doc corrections made in the same pass

The map understated the fork in two places, and left one Gboard-only row unexplained:

- §5.2 (Organisation) and §6 (Clipboard organisation) listed tags, to-dos, regex search and inline
  editing but omitted the **multi-select bulk actions** the clipboard has shipped since
  2026-10 (`ClipboardBulkPlans`: add to Pinned/Todos, merge, clean, plus the selection's own
  delete button). Both rows now say so.
- Appendix C gains a row for those bulk actions — Gboard has bulk edit/delete, so the relationship
  is *shared*, not fork-only.
- Appendix C's "Save recent screenshots into the tray" row now records **why** the fork does not
  do it: reading recent screenshots needs media access (`READ_MEDIA_IMAGES` /
  `READ_EXTERNAL_STORAGE`), and this app declares no storage permission at all. It is a deliberate
  divergence, not an unbuilt feature.
- The Appendix C long-press row notes that the menu is labelled in all 21 locales as of this
  change.

## Verification

`scripts/ci/offline/typecheck.sh --tests`, then the PR's Build APK, Emulator smoke and full
unit-test suite. The 21 locale files were XML-parsed before pushing (no duplicate names, no
unescaped `&`/`'`, no lost `%1$s`).
