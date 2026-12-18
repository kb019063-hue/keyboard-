# "The default" on a theme card — audit, 2026-12-17

**Claim audited:** the Theme Manager's built-in descriptions in `res/values/strings.xml`. Two of
them made the same claim:

| Key | Copy | True? |
| --- | --- | --- |
| `theme_builtin_gboard_desc` | "…Light on a light phone, dark on a dark one — **the default**. Pick Gboard dark or Gboard light to pin one." | yes — `Defaults.THEME = "gboard"` |
| `theme_builtin_harbor_desc` | "Night navy. **The default.**" | **no** |

**Verdict: one stale claim, corrected.** No behaviour change; one string.

## Why Harbor said it, and what it actually is

`harbor` was a default in an earlier release — `Config.PREVIOUS_DEFAULTS` still lists it alongside
`""`, `cleverkeysdark` and `daybreak`, and the migration moves installs carrying those values to
`gboard`. The card's copy was never updated.

In the current build Harbor has a different, real job: it is `ThemeProvider.FALLBACK_THEME_ID`, the
palette painted when a stored theme id cannot be read (an old backup restored, or an active custom
theme deleted). That path exists because a dangling id used to throw from `Keyboard2View`'s
constructor and crash-loop the IME (audit H-2) — so Harbor is the theme a user sees in exactly the
situation where they most need to understand what happened, and its card said something else.

Two cards claiming the default has a small, concrete cost: a user picking a theme cannot tell which
one they will get out of the box.

## Fix

- `theme_builtin_harbor_desc`: "Night navy. **Shown when a saved theme cannot be read.**"
- Nothing else. The Gboard card keeps its claim, which is accurate.

## Tests — `ThemeDefaultClaimTest`

The wording is not the invariant; the *relationship* is:

- **exactly one card claims "the default"**, and it is the theme named by `Defaults.THEME` (read
  from `Config.kt`, so a future default change moves the permission with it);
- **the fallback card says what it is for** — the description of `FALLBACK_THEME_ID` (read from
  `ThemeProvider.kt`) must mention that the saved theme cannot be read, and must not also claim to be
  the default; if the fallback id ever changes, the test points at the copy that has to follow;
- **the default is not a retired one** — `Defaults.THEME` must not appear in `PREVIOUS_DEFAULTS`,
  which is how this drift happened in the first place.

All three were checked against the real files before the test was written (26 built-in descriptions
parsed; one claimant; `gboard`; fallback `harbor`).

## Scope

These descriptions exist only in `res/values/strings.xml` — no locale translates them — so the fix
is one line, and the test reads the same file the picker does.
