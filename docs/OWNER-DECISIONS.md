# Owner decisions — 2026-10-26

This file is the handoff for the next person, human or agent. The owner asked for these
things by name. Do not undo them because an older screenshot, an older default, or an
upstream CleverKeys habit disagrees.

## Install the current app

The phone installs the **debug** APK. It upgrades in place (same debug keystore, application
id `tribixbite.cleverkeys.debug`). Do not tell the owner to uninstall first.

Direct download, any phone from about 2017 onward:

https://github.com/kb019063-hue/keyboard-/releases/download/dev-builds/keyboard-arm64-v8a.apk

The rolling release page, which also has the 32-bit and emulator builds, is
https://github.com/kb019063-hue/keyboard-/releases/tag/dev-builds

That URL is overwritten by every green `Build APK` run. The file names stay the same.
`keyboard-armeabi-v7a.apk` is the old 32-bit phone. `keyboard-x86_64.apk` is the emulator.
GitHub Actions is the compiler: this sandbox cannot build an APK.

## The layout must match the Gboard screenshot

The reference is the owner's own Gboard (Gboard 16 on Android, portrait, number row ON)
and it is described here in words because the on-device screenshots that used to sit in
the tree are stale and have been removed:

- one toolbar row of seven commands, mic on the right
- a plain `1234567890` row
- lowercase QWERTY, with Gboard's single corner hint per letter
- bottom row `?123`, comma, emoji, space, period, action/enter
- keys are separate rounded tiles with a visible gap, not one continuous slab
- one pitch for every row: the digit row and the space-bar row are the same height as a letter
  row, as on Gboard (2026-11-28)
- the number-row preference decides both ways, including on the Gboard-style layout, which carries
  its own digit row (2026-11-28)
- the number row is ON out of the box — "Numbers Only", the same plain ten-key row the reference
  Gboard draws — so a fresh install shows digits; the setting can still hide it, and a stored
  choice always wins over the default (2026-12-17)
- an all-caps field (`TYPE_TEXT_FLAG_CAP_CHARACTERS`) opens in caps lock; a new field never
  inherits the previous field's shift (2026-11-28)
- the space bar prints the language only while a second language is in use, which is when Gboard
  does (2026-11-28)

The "before" state was the dense PC-style layout (Ctrl/Fn bottom row, symbols on every
letter); it is not the target.

Shipped arrangement, file `src/main/layouts/latn_qwerty_us_gboard_style.xml`:

- one toolbar of seven commands, mic last
- a plain `1234567890` row
- lowercase QWERTY with no printed corner clutter
- bottom row `?123`, comma, emoji, space, period, enter

English subtypes in `res/xml/method.xml`, including `en-GB` and `en-GH`, name that layout.
`en-GB` still carries `£`. `en-GH` carries `₵`. When no subtype resolves,
`KeyboardComponentGraph` loads `R.raw.latn_qwerty_us_gboard_style`, **not** the dense
`latn_qwerty_us`. `tools/check_layout.py` fails `preBuild` if that chain drifts.

An upgraded install whose `layouts` preference is still exactly `["latn_qwerty_us"]` or
`["latn_qwerty_gb"]` is re-pointed once by `GboardDefaultLayoutMigration`. The marker key
is `gboard_default_layout_migration_v1`. Never rename it. A custom layout, a second layout,
or any other named choice is left alone.

Not copied from the photograph, on purpose: Google's icons and artwork, the word "English"
on the space bar (that key must type a space), and a hardcoded search magnifier (the action
key already swaps when the field is a search field).

## The owner rejected the purple default

They called the deep-purple theme AI slop and asked for blue, or a cool red, and for more
than two themes they can switch between. Purple is still in the picker as
"Mr. Brown's Keyboard Dark". It is no longer the default.

`ThemeDefaultMigration` (marker `theme_harbor_default_v1`) moved that one stored value to
Harbor in 2026-10-26. Never rename that marker.

## The look must be Gboard's (2026-10-30)

The owner's verdict on the shipped appearance: the arrangement was Gboard's but the keyboard
"still doesn't look like it". Their Gboard (Gboard 16, portrait, number row on) draws:

- separate rounded tiles with a real gap between them, never one continuous slab
- a see-through field: the app behind stays visible through the keys
- white letters, one small corner hint per letter, a blue action key
- seven toolbar commands with the mic last

`Defaults.THEME` is now `gboard` — one id with a light and a dark variant, resolved from the
system night mode exactly the way `monet` resolves its pair. The styles are `GboardLight` and
`GboardDark`, and what they add to the attribute set is `keyGap` (3dp, drawn inside the key cell
so the touch target does not shrink) and `blurRadius` (24dp, applied by the service on API 31+;
below that, and wherever the OEM disables cross-window blur, the translucent scrim carries the
look on its own).

Two migrations now exist and both markers are permanent:

| Marker | Moves | Leaves alone |
|---|---|---|
| `theme_harbor_default_v1` | `cleverkeysdark` → the then-default | everything else |
| `theme_gboard_default_v1` | `""`, `cleverkeysdark`, `harbor`, `daybreak` → `gboard` | every deliberate pick, including `monet*`, decorative and custom themes |

Not copied, still: Google's icons, typeface and artwork. The glass is geometry and alpha, not
asset art. `ThemeProvider.FALLBACK_THEME_ID` stays `harbor` (the landing spot when a *custom*
theme is deleted), so `CustomThemePrefPolicy.FALLBACK_SWIPE_TRAIL_COLOR` still matches Harbor.

| Id | Name | What it is |
|---|---|---|
| `gboard` | Gboard (glass) | Rounded tiles with a gap, see-through, light or dark with the system. **Default.** |
| `harbor` | Harbor | Night navy, white letters. |
| `daybreak` | Daybreak | Cool daylight blue, white keys. |
| `signal` | Signal | Black field, electric-blue letters, light key when pressed. |
| `ember` | Ember | Charcoal keys with a lacquer-red edge. Not a flat red fill. |
| `kiln` | Kiln | Warm clay paper. Red only on the pressed key. |

A new built-in theme is not done until all of these agree: `res/values/themes.xml`,
`Config.builtInThemeStyleId`, `ThemeProvider.BUILT_IN_THEME_IDS`,
`ThemeProvider.getBuiltInColorScheme`, `ThemeSettingsActivity.BUILTIN_THEMES`, and a
`theme_builtin_*` string pair. `LayoutThemeBindingConfigTest` fails if the two id lists
diverge. `CustomThemePrefPolicy.FALLBACK_SWIPE_TRAIL_COLOR` must match Harbor's trail
(`0xFF9CC7FF`) while Harbor is the fallback id.

The comparison sheet (`docs/theme-wardrobe.png`) used to be checked in; it is a stale
render, is no longer in the tree, and is regenerated on demand with
`python3 tools/render_theme_wardrobe.py`. The coloured enter key in that render is the
press/accent colour, drawn so the accent is visible. On device the enter key uses the same
resting colour as the other keys until it is pressed, except Ember and Signal, whose
coloured edges are real borders.

## English is the only language that matters (2026-11-01)

The owner said it plainly: *"the only language I care about is English. So don't bother wasting your
time on anything not on English."*

What that does and does not mean:

- **Stop work on translations.** No native-speaker review pass, no re-translating, no researching
  register or terminology per locale. The 21 `res/values-<locale>/` files are **best-effort machine
  translation** and that is their intended standard; each block added for the command palette says so
  in its own XML comment.
- **The tests still have to pass**, because they are what stops a *missing* English string from
  reaching the UI as a blank button. `CommandCatalogLocalizationTest` requires every catalog string to
  exist in every locale, and `TranslationLengthTest` caps length. When one of them goes red, the fix
  is "put a sensible string there", not "learn the language".
- **Never let a locale story block English work**, and never spend a CI run on it.
- If the owner ever adds a language, that is when a speaker gets involved — not before.

## Speed changes the owner has NOT yet ruled on (2026-11-12)

The owner asked for the keyboard to stop being slow, laggy and late. These were chosen by the
agent to that end, without asking, and none has been tried on the phone. They are listed here so
that nobody mistakes them for the owner's wishes, and nobody undoes one without knowing why it
is there. Write-up: [`KEYBOARD-LATENCY-2026-11-12.md`](KEYBOARD-LATENCY-2026-11-12.md).

| Change | To reverse it |
|---|---|
| The APK that CI builds is not debuggable (same id, keystore and versionCode; installs over the old one). | `-PckDebuggable=true` or `LOCAL_BUILD=true` |
| The suggestion band stays open while a field that has text is typed in; it closes when the field is emptied or another field takes focus. "Always visible" is untouched. | `StripBandLatch` in `SuggestionStripPolicy.kt` |
| A letter that extends a word no longer makes the keyboard re-read the app's text at once; that waits for a 1.5 s pause. First letters, spaces, Backspace, suggestions, swipes and caret moves are as before. | pass `afterTypedLetter = false` in `CleverKeysService.onUpdateSelection` |
| The keyboard writes down when it is created and when it is let go of: times only, 120 lines, a private file that is not backed up. Shown on the Keyboard speed card. | remove the two `ProcessStartLog` calls in `CleverKeysService` |
| The settings drawer's list of sections scrolls. | not something to reverse: sections at the end could not be reached |
| The English contraction tables are read from a binary store instead of being parsed from 154 KB of JSON with `org.json` on the main thread at every cold start. The JSON stays the source of truth and the store is regenerated from it at build time; the same mappings, in the same order, reach the same places. | ship a V1 store (no pairing structure), which makes the loader read the JSON again, exactly as before |

If the owner says the band should close at every space again, or that anything here feels worse,
that is a decision and it moves up into the sections above.

## Bugs already fixed — do not reintroduce

Full write-up: [`BUG-AUDIT-2026-10-25.md`](BUG-AUDIT-2026-10-25.md).

The one that looked like "the toolbar does nothing": `KeyboardToolbar.createIconButton`
used to make the inner `ImageView` clickable, so it ate `ACTION_UP` and the wrapper's
click never fired. The wrapper owns the click. The icon is not clickable.

The offline smoke fake (`scripts/ci/offline/fakeadb.py`) must model **seven** toolbar
buttons with the mic last. The old ten-button model made the harness test the wrong
geometry. `scripts/ci/emulator-smoke.sh` uses `TB_N=7`.

`focus_activity()` in the smoke script exists because an emulator launcher ANR killed
Quickstep and left focus checks failing with no dialog to dismiss. Do not delete it
because a green run no longer shows that failure. `in_front()` beside it exists because the
same launcher's dead window can stay the system's focused window for a whole run while the
app is on screen (runs 43278438056 and 43285608845 failed on that and nothing else): when
the focused window names something else, the resumed activity and this app's nodes on
screen decide. A run that meets a "not responding" dialog names whose it was in a `Latency`
notice (`anr first-dialog`).

## Where the design notes live

- Layout and Gboard alignment: [`PHASE4-POLISH-DESIGN.md`](PHASE4-POLISH-DESIGN.md) parts 5, 7, 8, 9.
- Clipboard look (2026-11-25): [`CLIPBOARD-GBOARD-LOOK-2026-11-25.md`](CLIPBOARD-GBOARD-LOOK-2026-11-25.md).
- Suggestion strip spacing (2026-11-25): [`SUGGESTION-STRIP-2026-11-25.md`](SUGGESTION-STRIP-2026-11-25.md).
- One row above the keys, no pill, dividers, circular mic (2026-11-25, owner's Gboard
  comparison): [`SUGGESTION-ROW-2026-11-25.md`](SUGGESTION-ROW-2026-11-25.md).
- Autocorrect at a boundary — a word finished by punctuation corrects like one finished by
  space (2026-12-22, owner: "if I type a single delimiter like a bracket, it fixes it too"):
  [`AUTOCORRECT-ON-DELIMITER-2026-12-22-R27.md`](AUTOCORRECT-ON-DELIMITER-2026-12-22-R27.md).
- Typing mistakes in general — which slip classes the space bar already corrects, and the
  misspellings the bundled dictionary contained so that nothing could (2026-12-22, owner: "what I
  fully want is that the keyboard correct typos and mistakes"):
  [`AUTOCORRECT-MISSPELLINGS-IN-DICTIONARY-2026-12-22-R28.md`](AUTOCORRECT-MISSPELLINGS-IN-DICTIONARY-2026-12-22-R28.md).
- Slips that dropped a space — `alot` is two words, and the keyboard committed `lot`
  (2026-12-22, the last class named but unfixed by the round-28 sweep):
  [`AUTOCORRECT-TWO-WORD-SLIPS-2026-12-22-R29.md`](AUTOCORRECT-TWO-WORD-SLIPS-2026-12-22-R29.md).
- Backspace right after a correction — one press undoes it whether a space or a bracket finished
  the word (2026-12-22, the wart round 27 named and left):
  [`AUTOCORRECT-BACKSPACE-UNDO-2026-12-22-R30.md`](AUTOCORRECT-BACKSPACE-UNDO-2026-12-22-R30.md).
- The word you send — Enter and the IME action correct it before the newline/action goes out;
  finishing the field still never rewrites text (2026-12-22, narrowing round 27's
  "Enter/finish must not rewrite" to its finish half):
  [`AUTOCORRECT-BEFORE-SEND-2026-12-22-R31.md`](AUTOCORRECT-BEFORE-SEND-2026-12-22-R31.md).
- The strip does not offer mistakes — the dictionary-resident misspellings can no longer be
  suggested either, only corrected (2026-12-22, the half round 28 named and left):
  [`PREDICTION-MISSPELLING-FILTER-2026-12-22-R32.md`](PREDICTION-MISSPELLING-FILTER-2026-12-22-R32.md).
- A word that is already right is never rewritten — "he lets me know" stopped becoming "he let's me
  know", and a paired contraction stays offered next to the word instead of replacing it
  (2026-12-22, the inverse of rounds 28–32):
  [`CONTRACTION-LETS-2026-12-22-R33.md`](CONTRACTION-LETS-2026-12-22-R33.md).
- The contraction data no longer rewrites English words into foreign spellings — "dart" stopped
  becoming "d'art", and the shipped binary and collision sidecar moved with it (2026-12-22, the lead
  round 33 measured and left):
  [`CONTRACTION-FOREIGN-VARIANTS-2026-12-22-R34.md`](CONTRACTION-FOREIGN-VARIANTS-2026-12-22-R34.md).
- A word the keyboard will split is not offered whole, and a word you added yourself is never
  split — "everytime" stopped appearing in the strip for a space bar that writes "every time"
  (2026-12-22, the step round 32 named and left, plus the missing user-word exemption):
  [`TWO-WORD-SLIPS-2026-12-22-R35.md`](TWO-WORD-SLIPS-2026-12-22-R35.md).
- The strip hides a word only when the keyboard would really rewrite it — with autocorrect off, in
  incognito, or with the correction's own word disabled, the strip shows it again (2026-12-22, the
  mirror rounds 32 and 35 had made too simple):
  [`PREDICTION-FILTER-MIRRORS-BOUNDARY-2026-12-22-R36.md`](PREDICTION-FILTER-MIRRORS-BOUNDARY-2026-12-22-R36.md).
- The two-word slip is offered while it is still being typed — "in fact" for "infac", "every time"
  for "everyt" — once the prefix names exactly one slip, and only where the space bar would split it
  (2026-12-22, the chip rounds 32–36 kept naming):
  [`SPLIT-COMPLETION-2026-12-22-R37.md`](SPLIT-COMPLETION-2026-12-22-R37.md).
- Rejecting a split — undoing it or deleting it — unlearns the word the split taught, not the phrase
  it wrote (2026-12-22, the rollback half of round 37's learning rule):
  [`SPLIT-UNDO-ROLLBACK-2026-12-22-R38.md`](SPLIT-UNDO-ROLLBACK-2026-12-22-R38.md).
- A correction may not commit a word the keyboard refuses to offer — "untilll" writes "until" and
  "infactt" writes "in fact", not the table keys they collapse onto (2026-12-22, the direction rounds
  28–36 never asked):
  [`CORRECTION-TABLES-ON-THE-WAY-OUT-2026-12-22-R39.md`](CORRECTION-TABLES-ON-THE-WAY-OUT-2026-12-22-R39.md).
- A table rule counts as shipped only when the space bar has been driven with the shipped
  dictionary, not when `autoCorrect` answers a string — the seam between rounds 28–39 is where every
  integration mistake of the campaign lived (2026-12-22, round 40):
  [`CAMPAIGN-COMPOSITION-2026-12-22-R40.md`](CAMPAIGN-COMPOSITION-2026-12-22-R40.md).
- A token that is not prose — a digit, or one of `./:@#?&=%~\` — is never autocorrected, on the
  swipe bar as much as at the space or Enter: `x86` and `node.js` are the user's words, not typos
  (2026-12-22, round 41, the last correction site that lacked the guard):
  [`NON-PROSE-ON-THE-SWIPE-2026-12-22-R41.md`](NON-PROSE-ON-THE-SWIPE-2026-12-22-R41.md).
- A password field is never corrected, on the swipe bar as much as by typing — the opt-in that
  lets a user swipe a password in must not have the keyboard "fix" it (`hunter` is not `hunted`);
  2026-12-22, round 42, the one correction site a password field could reach:
  [`PASSWORD-ON-THE-SWIPE-2026-12-22-R42.md`](PASSWORD-ON-THE-SWIPE-2026-12-22-R42.md).
- The bar's undo of a split rolls back the word the split taught, like the other two undo entries
  (2026-12-22, round 43, a regression pin with an end-to-end test):
  [`BAR-UNDO-OF-A-SPLIT-2026-12-22-R43.md`](BAR-UNDO-OF-A-SPLIT-2026-12-22-R43.md).
- Two open items are blocked, not shipped (2026-12-22, round 44): the Arabic attached-prefix change
  waits on an Arabic evaluation the code's own TODO names and the repo does not contain; the
  dictionary rebuild reproduces the shipped word list but changes every word's rank (wordfreq
  source), so it needs an owner decision first (corrected in round 45):
  [`OPEN-ITEMS-BLOCKERS-2026-12-22-R44.md`](OPEN-ITEMS-BLOCKERS-2026-12-22-R44.md).
- Round 45 corrects round 44 and records a larger gap: 53 of 71 `docs/*.md` paths cited from source and
  scripts are not in this checkout, including all of `docs/eval/`, which holds the shipped tuning's
  rationale. Where those docs live is an owner decision:
  [`DICTIONARY-REBUILD-CHECK-2026-12-22-R45.md`](DICTIONARY-REBUILD-CHECK-2026-12-22-R45.md).
- Which build is installed — version name and version file name their commit (2026-11-28, owner:
  "the version has always been the same"): [`BUILD-STAMP.md`](BUILD-STAMP.md).
- Key pitch, shift, popups, space bar and the number-row switch (2026-11-28, the sweep the owner
  asked for after the one-row fixes): [`KEY-SURFACE-AUDIT-2026-11-28.md`](KEY-SURFACE-AUDIT-2026-11-28.md).
- Agent conventions, including the layout and theme rules: [`../AGENTS.md`](../AGENTS.md).
- CI storage limits: [`CI-STORAGE.md`](CI-STORAGE.md).
