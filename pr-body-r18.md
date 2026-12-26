## Round 18: the leads round 17 left, on a tree that moved under them

Five other pull requests had merged since round 17 (#114 Unicode Fonts tool, #115/#117 auto-space
fixes, #116 Tools and Mic on an empty strip, #118 dictionary and learning changes, #119 Text
Editing D-pad), so this branch was rebased on that state and the leads were re-checked against it —
one of them (the dictionary search) had a half-fix in place that looked complete and was not.
Nothing was tried on a phone.

### What was wrong

| # | What the user saw | Now |
|---|---|---|
| 1 | **The Dictionary Manager's search box only found words that START with the query.** It answered from a 1..3-letter prefix index filtered by `contains`, so `berry` found `berry` and never `strawberry`; `play` never found `display`. The list still showed words, which is why it looked like it worked. | From three letters a query matches anywhere in a word, and that scan runs off the main thread. One- and two-letter queries still match only the start of a word (every word contains a single letter somewhere, and 60,000 rows is not an answer). |
| 2 | A custom theme the store refused to write (full disk) was shown as saved and was gone after a restart — the round-17 defect, in the theme store this time. | The write commits; a refusal returns false, so the screen does not show a theme that is not there. |
| 3 | One custom theme this app could not parse was dropped on load and therefore erased by the next save; when the whole stored list could not be parsed, the next save replaced **every theme the user had made**. | An entry that cannot be parsed is written back exactly as it was stored, and the text of a list that could not be read at all is copied to `themes_unreadable` in the same commit that first writes over it. |
| 4 | A text clip that arrived as a content URI and was longer than the per-item limit was cut at a plain character index. When the cut landed between the halves of an emoji, the stored clip ended in a lone high surrogate — half a character travelled with every later paste, To-do entry and backup of that clip. | `ClipboardTextLimit.cut` never keeps half a surrogate pair. |
| 5 | Exporting the performance statistics from Settings opened the file, gathered the numbers and wrote it all **on the main thread**: slow or full storage froze Settings while it ran. | The file work runs on the IO dispatcher; only the toast is on the main thread. |

### Tests

- New: `WordSearchTest` (the rule, plus a source pin that `MainDictionarySource.searchWords` uses
  it — the class itself needs Android assets), `theme/CustomThemeDamagedStoreTest` (the real
  `CustomThemeManager` over `MockSharedPreferences`), `clipboard/ClipboardTextLimitTest`, and a case
  in `SettingsStartAndBackgroundWorkTest` for the export.

### What the new tests found in the fixes themselves

- `CustomThemeDamagedStoreTest` was red first because the two fields the fix added were declared
  AFTER the state flow whose initialiser reads the store, so they were still null when
  `loadCustomThemes` ran. Kotlin initialises properties in declaration order; they now sit above it.
- Its second red test asserted that a refused commit leaves the stored text unchanged. It does not:
  a commit whose disk write fails still applies its values in memory (`docs/TEST-PITFALLS.md`,
  pitfall 14). What the user is told is what the test checks now.
- Its third red test was the test's own fault: it stored a theme's JSON as a STRING inside the
  array, so the readable theme came back as unparseable and the case proved nothing.

### CI

- `8f2d6e1`: Build APK ✅ (suite and emulator runs cancelled by the next push).
- `a190e5c`: Build APK ✅, emulator ✅, suite ❌ 5440 run, 2 failed (the two findings above).
- `7679414`: Build APK ✅, suite ❌ 5440 run, 1 failed (the third finding above).
- **`8058625` (final head): Build APK 51900502071 ✅, Emulator smoke 51900502111 ✅,
  Full unit-test suite 51900507985 ✅ 5440 run, 0 failed, 131 skipped, 516 classes.**
- 21 classes still skip their own checks because upstream artefacts are absent (unchanged list).

### Seen, not changed

- `GifAssetManager.cacheFullAnimation` writes straight to the final file, so a failed write leaves a
  partial animation that `hasFullAnimation` counts as cached — and it has **no callers at all**, so
  the "full animation is cached on first use" path is dead: a GIF is shared from its thumbnail.
- `MainDictionarySource.searchWords` is one pass over ~98k cached words per keystroke from three
  letters up. Fine in practice (a few milliseconds, off the main thread); a trigram index would make
  it independent of dictionary size.
- `SettingsDropdown` indexes `options[selectedIndex]`; every current caller guarantees a non-empty
  list, so it is a latent hazard rather than a live crash.

Docs: `docs/BUG-HUNT-2026-12-22-R18.md`.
