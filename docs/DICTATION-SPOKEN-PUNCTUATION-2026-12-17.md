# Dictation: spoken punctuation (2026-12-17)

Predecessors: [`DICTATION-NO-MATCH-2026-11-04.md`](DICTATION-NO-MATCH-2026-11-04.md) (recogniser
language negotiation), [`DICTATION-LANGUAGE-AND-WATCHDOG-2026-11-09.md`](DICTATION-LANGUAGE-AND-WATCHDOG-2026-11-09.md)
(session watchdog), [`CLIPBOARD-PARTIAL-PASTE-2026-12-17.md`](CLIPBOARD-PARTIAL-PASTE-2026-12-17.md)
(the previous Gboard-behaviour delta, and the shape this note copies).

## The gap

The Gboard behaviour map listed exactly one voice behaviour as Gboard-only that this keyboard could
implement without a network:

> `| Voice | Advanced punctuation and correction commands | Yes, device-dependent | Not as a keyboard feature | Gboard-only |`
> — [`GBOARD-REFERENCE-2026-12-13.md`](GBOARD-REFERENCE-2026-12-13.md), Appendix C

Everything else in that row's family needs something the fork will not add. Correction commands
("delete that", "change the last word to…") are a language-model feature served by Google. Rich
formatting commands are cloud voice typing. Sign-to-text is a camera plus Gemini. But *spoken
punctuation* — saying "period" and getting `.` — is a fixed word list and a string transform. Gboard
does it; this keyboard committed the word "period" to the field, because `DictationController`
committed whatever the recogniser returned. (Correction, 2026-12-22: it read the transcript under
`EXTRA_RESULTS`, a name recognisers do not use for a listener, so in practice it committed nothing.
See `docs/BUG-HUNT-2026-12-22-R16.md`.)

## What shipped

A settings switch, **Input behaviour → Spoken Punctuation**, stored as
`voice_typing_spoken_punctuation`, **default off**.

Off by default is the design decision, not timidity: "a period of rest" is an ordinary English
sentence, and an always-on converter turns it into "a. of rest". The switch's own description says
so in all 22 language files, so nobody enables it without knowing the trade.

The command set (whole words, case-insensitive):

| Spoken | Written |
|---|---|
| `period`, `full stop` | `.` |
| `comma` | `,` |
| `question mark` | `?` |
| `exclamation mark`, `exclamation point` | `!` |
| `colon` | `:` |
| `semicolon`, `semi colon` | `;` |
| `newline`, `new line` | line break |
| `new paragraph` | blank line |

## The rules

[`SpokenPunctuation`](../src/main/kotlin/tribixbite/cleverkeys/voice/SpokenPunctuation.kt) is pure
Kotlin with three promises, each pinned by a test:

1. **A command is a whole word, never a fragment.** `periodic`, `comma separated` and
   `question marks` stay words; so does a token that merely starts with a command, like `period,`.
2. **Nothing converts at the start of an empty field.** An utterance that opens with "period" into
   an empty field keeps the word, because a leading `,` is always a surprise. When the field already
   holds text the same utterance converts and attaches to it (rule 4).
3. **A command never doubles a symbol.** "done period period" is `done.`, and "hello, comma world"
   is `hello, world` — the existing comma is kept and nothing is added on top of it. The rule also
   reads across the seam, so a field ending in "." plus "period" adds nothing.
4. **A transcript that opens with a command attaches to the field, not to nothing.** Field "Hello"
   and transcript "comma world" commit `, world`, giving "Hello, world"; the joining space the
   controller would have inserted is part of what the transform sees, so it is consumed by the same
   rule that strips the space before a mid-sentence symbol.

Spacing: the symbol replaces the space before it and the transcript's own spacing after it
survives, so "hello comma world" is `hello, world` — not `hello , world`, not `hello,world`. A line
command also consumes the whitespace that follows it, so "first line new line second" does not
start the second line with a stray space. A two-word command has to be spoken in one breath: a line
break between its words ends the phrase, so `full\nstop` is never treated as "full stop" (found by a
20 000-transcript fuzz: "full newline stop" became `full\nstop`, and a second pass would have
converted that pair the first pass had not).

## Where it hangs

| Link | File |
|---|---|
| The transform | `voice/SpokenPunctuation.kt` (`apply`) |
| The flag, default | `voice/VoiceTypingConfig.kt` (`PREF_SPOKEN_PUNCTUATION`, `DEFAULT_SPOKEN_PUNCTUATION`), `Config.kt` (`Defaults.VOICE_TYPING_SPOKEN_PUNCTUATION`) |
| The switch | `ui/settings/sections/InputBehaviorSection.kt` |
| Setting state | `activities/SettingsActivity.kt`, both load paths in `ui/settings/SettingsPersistence.kt` |
| Reset / backup | `ui/settings/SettingsResetPolicy.kt`, `backup/SettingsDefaults.kt` |
| The press | `KeyboardReceiver.kt` reads the key with `Config.safeGetBoolean` and passes it to `DictationController.press(...)` |
| The commit | `DictationController.commit()` — guarded by the session's flag, and the *only* caller; it passes the text **as committed** (joining space included) plus the field's text before the cursor |

The transform sits at `commit()`, the single funnel every transcript reaches the field through
(final result, best-partial fallback, self-test), so a setting can never half-apply to one path.
It is read at the press, not at the commit: toggling the switch during a session cannot
half-convert a transcript, the next press picks the new value up.

## Audit, 2026-12-17 (the seam)

The first shipped version transformed the transcript alone. That is right in the middle of a
sentence and wrong at its start: with "Hello" already in the field, saying *"comma world"* committed
`" comma world"` and produced **"Hello comma world"** — the word, not the comma. The transform never
saw the field, so rule 2 could not tell "the start of an utterance" from "the start of the text".

Fixed by giving the transform the field's text before the cursor:

- the field counts as content, so a leading command converts;
- the field's last visible character seeds rule 3, so `"Done." + "period"` adds nothing;
- the joining space is prepended to the transcript *before* transforming (and that string is what
  gets committed), so the space before an opening symbol is stripped exactly like a mid-sentence one.

Pinned by `aCommandThatOpensTheUtteranceAttachesToTheTextAlreadyInTheField`,
`anEmptyFieldStillKeepsALeadingCommandAsAWord` and `theFieldsLastSymbolIsNotDoubled`, plus a 20 000
transcript × 9 field-state fuzz (idempotent, no unbounded growth, no crash).

One caveat is honest rather than fixed: if the field already ends with a **space** the symbol lands
after it (`"Hello , world"`). Removing that space would mean deleting text the keyboard did not just
type (`deleteSurroundingText`), which is a bigger promise than a stray space is worth; the common
case — a field ending in a word — is exact.

## Not done, deliberately

- **Correction commands** ("delete that", "capitalise…", "replace…"). Server-side language
  understanding; no offline analogue in this repository, and inventing a fragile local one would
  mis-edit text the user meant.
- **Rich formatting commands** ("bullet list", "bold"). Tied to Gboard's cloud voice typing.
- **Automatic punctuation** (a model that inserts commas from prosody). Requires a model and a
  latency budget the dictation path does not have; the recogniser already returns some punctuation
  on its own and that is passed through untouched.
- **Quote and bracket commands.** They need an opening/closing state machine; the punctuation set
  above covers what people dictate.

## Tests

- `voice/SpokenPunctuationTest` — 34 assertions over the command table, spacing, the three rules,
  fragments, case, and text with no commands (including the documented "a period of rest" trade).
- `voice/SpokenPunctuationWiringTest` — the constant and default; the typed backup seed; that a
  settings reset clears the key; both settings load paths; the switch's writer and the activity's
  state; that the mic key reads the key type-safely and passes it to `press`; that the transform is
  applied exactly once, behind the flag, in `commit()`; and that all 22 string files name the
  switch.

Both are registered in `build.gradle` (`pureTestClasses`).

## Verification

`scripts/ci/offline/typecheck.sh --tests` locally, then CI on the PR: Build APK, Emulator smoke and
the full unit-test suite.
