# In-keyboard Unicode Fonts Tool (2026-12-24)

Adds an offline **Fonts** picker inside the keyboard's Tools panel so the user can switch typed
Unicode text styles instantly without leaving the current app.

## Decisions locked with the owner
- **Type:** Unicode text fonts (changes the actual characters committed to any app — works
  offline, no extra permissions, no bundled `.ttf` files).
- **Interaction:** Tapping a font selects it immediately and jumps straight back to typing.
  Long-pressing any font card previews a full sample sentence in the top preview strip without
  leaving the picker; each card also renders its own live sample.
- **Persistence:** Stored in SharedPreferences under `text_font_style` (`Defaults.TEXT_FONT_STYLE`,
  classified in `SettingsDefaults.kt` for backup/restore). Stays active across apps and restarts
  until switched back to `Normal`.
- **Scope:** Applies to typed text and suggestions/swipes/autocorrect. Keeps clipboard paste and
  dictation plain. Automatically suspends to `Normal` in password, email, URL, numeric, phone,
  datetime, terminal, and inline search/tag fields.

## Architecture
- `TextFontStyle.kt` — pure Kotlin lookup tables (17 styles including `Normal`, explicit BMP
  Letterlike overrides for Unicode math block holes, `reverseToPlain`, and UTF-16 boundary helpers
  for surrogate pairs and combining marks).
- `FontsPanelView.kt` — theme-matched pane hosted in `contentPaneContainer` (same lifecycle and
  `isBuiltFor(theme)` contract as `MoreToolsPanelView`).
- `MoreToolsPanel` / `MoreToolsPanelView` — adds `Key.FONTS` in row 3, slot 2 (10 tools total:
  5 switches, 5 launchers).
- `KeyEventHandler.kt` / `SuggestionHandler.kt` / `PredictionContextTracker.kt` — prediction,
  learning, and autocap stay on plain ASCII; styling is applied only at the `InputConnection`
  boundary, and deletion lengths use exact editor UTF-16 offsets (plus one-tap deletion for
  combining-mark styles).
