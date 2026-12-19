# "Show toolbar" described a row that no longer exists — audit, 2026-12-17

**Claim audited:** the Toolbar section's `toolbar_enable_desc`, the only place the setting explains
itself.

## The defect

It read:

> A row of one-tap buttons **above the suggestions**: undo, **copy, paste, cursor moves** and more.

Both halves were false in the shipped build.

### 1. There is no second row

Since 2026-11-25/28 the toolbar and the suggestion strip are ONE 40 dp band, and
`SuggestionStripPolicy.stripTakesRow` decides who owns it:

```
stripTakesRow = occupied || !toolbarCanFill || alwaysVisible
```

- strip idle → the band collapses to nothing and the toolbar fills it (Gboard's empty-field state);
- strip has content (suggestions, a message, the password toggle, the echoed word) → the strip keeps
  the band and carries two buttons of its own, **More Tools on the left and Voice Typing on the
  right** (`KeyboardToolbar.rowEnds`), while the full row steps aside
  (`KeyboardToolbar.setHiddenForStrip`);
- `Always Show Suggestion Strip` on → the strip keeps the band even when empty, so the toolbar
  buttons never appear at all. A user who switched both on had a toggle that visibly did nothing.

The two-row layout — one row stacked above the strip — is exactly what the owner rejected as "doesn't
look right". The description was never updated from before that change.

### 2. Three of the four named buttons were not on the row

`ToolbarConfig.DEFAULT_KEYS` is `more_tools, undo, select_word, switch_clipboard, config,
switch_gif, voice_typing` — seven buttons, chosen because "redo/copy/paste and the two cursor keys
are all reachable by long-press and swipe on the keys that own them". So `copy`, `paste` and the
cursor moves the copy advertised were absent; `undo` was the only accurate example. The old
HeliBoard-style ten-button default, which did carry them, is where the sentence came from.

## The fix

The description now states the three things a user needs before flipping the switch:

> A one-row toolbar that shares the row above the keys with the suggestions: the buttons fill it
> only while the strip has nothing to show, and once words, a message or the password toggle appear
> the strip keeps the row and carries More Tools (left) and Voice Typing (right) itself. Always Show
> Suggestion Strip keeps the row for the strip even when empty, so the toolbar then stays hidden.
> Defaults: Undo, Select Word, Clipboard History, Settings, More Tools, GIF, Voice Typing — any
> command can be added, up to 12.

The key is English-only (no locale carries `toolbar_enable_desc`), so this is a one-file change.

## Tests — `ToolbarCopyTest`

- the copy no longer says "above the suggestions", and does say the row is shared, names the strip's
  two end buttons, and warns about `Always Show Suggestion Strip`;
- every button the copy names is in `ToolbarConfig.DEFAULT_KEYS`, matched through the labels the
  settings screen shows ("Select Word" → `select_word`, "Settings" → `config`, …);
- the copy names none of the buttons deliberately dropped from the default row (copy, paste, redo,
  cursor);
- `SuggestionStripPolicy.stripTakesRow` still returns the three outcomes the copy describes, and
  `MAX_TOOLBAR_KEYS` is still 12;
- `KeyboardToolbar.rowEnds` still puts More Tools at the start and Voice Typing at the end, so the
  "left/right" half of the sentence stays true.

Changing the default button set or the band policy now fails a test instead of quietly making the
settings text wrong again.
