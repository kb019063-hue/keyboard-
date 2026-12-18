# Private clips and the OS clipboard: the whole write inventory (2026-12-17)

Private copy promises that a clip's plaintext never reaches the OS clipboard — readable by the
foreground app, other clipboard managers and system processes. The gate that keeps that promise
lives in the clipboard pane, but the *promise* is about every clipboard write in the app. This is
the audit of all of them: which can carry a stored clip's content, which cannot, and what now stops
the list from drifting.

## The inventory

`setPrimaryClip(` / `.primaryClip =` in `src/main` — seven files, thirteen write sites:

| File | Site | What it writes | Can it carry a private clip? |
|---|---|---|---|
| `clipboard/ClipboardHistoryView.kt` | `copyEntryToSystemClipboard` → `writeToSystemClipboard` | a stored entry's text | **Only after the user confirms**: `if (entry.isPrivate) confirmPrivateExposure(...)` |
| " | `exposeEditSelection` | text cut/copied out of the inline editor | **Only after the user confirms**: `if (editingIsPrivate) confirmPrivateExposure(...)` |
| " | `writeToSystemClipboard` | — (the writer itself) | Reached only from the two gated paths above and the dialog's positive button |
| `KeyEventHandler.kt` | media paste fallback (~:285) | a media entry's `content://` URI | **No**: returns `false` for a private entry before the write ("refusing system-clipboard fallback") |
| " | process-text result (~:1321) | the text a Transform produced, when it could not be inserted into the field | No: a fresh public copy the user asked for, not a stored entry |
| `clipboard/ClipboardHistoryService.kt` | URL-sanitizer write-back (~:624) | the *system* clipboard's own text, sanitized | No: the read came from the OS clipboard, not from history |
| " | `clearPrimaryClipboard` (~:1207) | an empty clip (pre-API-28 fallback for `clearPrimaryClip`) | No content |
| `KeyboardReceiver.kt` | ×5 (GIF URL, GIF file URI, GIF keywords; two code paths) | GIF panel data | **No — structurally unreachable.** None of these closures can see a `ClipboardEntry`; the values come from `Gif`, `Gif.getGiphyUrl()`, `getKeywords()` and a `FileProvider` URI |
| `ui/settings/SettingsInfoCards.kt` | ×2 | version string, key-speed diagnostics | No |
| `ui/settings/SettingsDialogs.kt` | trace card | swipe-trace JSON the user tapped Copy on | No |
| `activities/SwipeDebugActivity.kt` | debug export | one swipe's trace text | No |

The private-copy write path itself never writes: `ClipboardHistoryService.privateCopy` and
`addPrivateClip` do not call `setPrimaryClip` at all, so a private clip is stored and never
exposed — only an explicit Copy on it (History/Pinned/Todos sheet, inline editor) reaches the
confirmation, and that dialog is the one place the plaintext can be released.

**The `KeyboardReceiver` verdict in one line:** the five sites are the GIF panel's Copy URL / Copy
GIF / Copy keywords actions, duplicated across the select-and-insert path and the long-press popup.
They write GIF data or a file URI; no code path hands any of them a history entry, private or not.

## Recorded caveat (not fixed, by design)

The process-text path copies the *field's* text after a Transform. If the field's content arrived by
pasting a private clip, that text is by then ordinary field content — it was pasted where the user
chose to paste it. Extending the private flag through the editor and every transform's output would
be a much larger claim (and the flag does not survive `commitText`), so it is out of scope and
recorded here rather than implied.

## What now keeps this true

`clipboard/PrivateClipboardExposureGateTest` (registered in `pureTestClasses`) makes the inventory
executable:

1. every file in `src/main` that writes the clipboard must be a row in the test's registry **with a
   reason** — a new write fails the build until someone answers "can this carry private content?";
2. no row may go stale (file deleted, or no longer writing);
3. `copyEntryToSystemClipboard` asks in the private branch and writes only in the `else` branch;
   `confirmPrivateExposure` is the only other caller of the writer (exactly three occurrences of
   `writeToSystemClipboard(`, the declaration included);
4. `exposeEditSelection` writes only in the `else` branch of `if (editingIsPrivate)`;
5. `privateCopy` and `addPrivateClip` contain no clipboard write at all.
