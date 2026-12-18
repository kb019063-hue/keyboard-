# Paste as plain text: deterministic, in every editor (2026-12-17)

Found while auditing the editing commands the Gboard map claims to share
([`GBOARD-REFERENCE-2026-12-13.md`](GBOARD-REFERENCE-2026-12-13.md), Appendix C: *"Paste as plain
text — Command available — Shared in substance; different entry point"*).

## The defect

`KeyValue.Editing.PASTE_PLAIN` — the **Paste Plain** catalogue command, the `pasteAsPlainText`
extra key and its legacy spelling — was implemented as:

```kotlin
KeyValue.Editing.PASTE_PLAIN -> handlePaste(android.R.id.pasteAsPlainText)
    // -> conn.performContextMenuAction(android.R.id.pasteAsPlainText)
```

`android.R.id.pasteAsPlainText` is an **optional** `InputConnection` id:

| Editor | Implements it? |
|---|---|
| Stock `EditText` (`TextView.onTextContextMenuItem`) | yes |
| Blink — Chrome, WebView, most in-app browsers | **no** (handles paste/cut/copy/selectAll/undo/redo) |
| Compose (`StatelessInputConnection`) | **no** (same set) |

In the second and third rows the command was a **silent no-op**: a key that responds to touch and
types nothing — the class this repository audits for by name (ARC-085, the `textAssistMenu`
removal).

The obvious fix — call the id, check whether the text changed, fall back — is not safe:
`performContextMenuAction` returns **void**, and Blink/Compose complete a paste on another thread.
An unchanged field immediately after the call is indistinguishable from a paste that has not landed
yet, so a fallback would paste **twice** on exactly the editors it was meant to help.

## The fix

`PASTE_PLAIN` now commits the clip's coerced text through the `InputConnection`, the same route the
terminal and blind-field paste already used:

```kotlin
KeyValue.Editing.PASTE_PLAIN -> pastePlainText()   // -> commitClipText()
```

- "Plain text" is precisely "the clip's text, with no formatting", so committing `coerceToText` is
  the definition of the command, not an approximation of it;
- it needs nothing from the editor, so it works in `EditText`, Blink, Compose and blind remote
  fields alike;
- it is undoable like any other IME commit;
- no editor id is called, so there is no asynchronous second paste to guard against.

Ordinary **Paste** is untouched: it still uses `performContextMenuAction(android.R.id.paste)`, which
handles paste in Blink and Compose and preserves the editor's own rich-text handling where it exists.

## Tests

- `BlindFieldPolicyTest.plainPasteCommitsTheClipTextInAnOrdinaryEditorToo` — an ordinary editor gets
  `commitText("clip text", 1)` and **no** `performContextMenuAction(pasteAsPlainText)`.
  `ordinaryPasteStillUsesTheEditorMenu` keeps the ordinary-paste contract in one test of its own;
  `pasteKeysCommitTheClipTextToABlindField` already covered both keys in a blind field.
- `EditingCommandParityTest.pasteAsPlainTextMappingCommitsTheClipTextAndNeverTrustsTheEditorId` —
  the mapping surface commits the clip text and issues no editor id; the existing
  layout-vs-mapping parity test compares the two surfaces as before.

## Not changed, deliberately

- **Inline clipboard editor.** With the IME's own edit field open, `pasteAsPlainText` is still a
  no-op like the other editing keys that have no inline equivalent (share, replace, cursor jumps) —
  the field already has `PASTE`, which routes to `pasteToClipboardEdit`.
- **Feedback on an empty clipboard.** Both plain paste and the terminal paste stay silent when there
  is nothing to paste; the command's failure mode is "nothing happened", never a wrong edit.
- The Gboard row's *different entry point* (Gboard uses a long-press shortcut / beta button, the
  fork uses a command) is a real interaction difference and is still recorded as such.
