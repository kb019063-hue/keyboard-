# Gboard dark is a choice — theme fix 2026-11-28

The owner, after installing the key-surface build:

> Check the themes, the one I am using (when I chose it, it said it is the gboard dark color, the one
> gboard is using right now, but no it is light mode instead)

## What was actually wrong

There was one Gboard entry in the Theme Manager, id `gboard`, and it was a **pair**: its style was
resolved from the phone's light/dark mode (`builtInThemeStyleId`: `gboard` → `GboardLight` on a light
phone, `GboardDark` on a dark one). That is the right shape for an out-of-box default — the keyboard
should look at home on the phone — and the wrong shape for a deliberate choice, because **Gboard
has its own appearance setting**. The owner's Gboard is dark; his phone is in light mode; those two
facts do not have to agree, and the keyboard had no way to express the second one.

The chip made it worse than a missing feature. `ThemeSettingsActivity.BUILTIN_THEMES` draws each
theme's chip from three colours, and the `gboard` entry's three colours were the **dark** pair's
(`0xFF1A1C1F` field, `0xFF3C4043` key, white ink) — the comment above them even said so: "Swatch
colours are the DARK variant of the glass pair". So the picker showed Gboard's dark keyboard, the
description said "light or dark with the system", and choosing it on a light phone produced the light
keyboard. Nothing was lying exactly, but everything pointed the wrong way.

## The fix

Three entries, and each one promises only its own look:

| id | name | style | chip |
| --- | --- | --- | --- |
| `gboard` | Gboard (follows the phone) | `GboardLight` / `GboardDark` by the phone | neutral grey — it promises no palette |
| `gboarddark` | Gboard dark | `GboardDark`, always | the dark pair |
| `gboardlight` | Gboard light | `GboardLight`, always | the light pair |

- `Config.builtInThemeStyleId` maps the two pinned ids straight to their styles, ignoring
  `systemLight`. `ThemeProvider.BUILT_IN_THEME_IDS` and the Theme Manager's list both carry them (the
  two lists are drift-pinned against each other), and `ThemeProvider.getBuiltInColorScheme` learned
  `gboardlight` — before this it only had the dark half, so the theme creator and the swipe-trail
  colour would have been handed the dark palette for a light theme.
- The descriptions say which one stays dark. The `gboard` description now says "Light on a light
  phone, dark on a dark one… Pick Gboard dark or Gboard light to pin one", and its chip is the
  neutral grey that promises neither.
- The styles themselves were checked: `GboardDark` really is `isLightTheme=false` with white ink and
  `#C4141619` field; `GboardLight` really is `isLightTheme=true` with `#1F1F1F` ink and the `#F2E7EAEE`
  field. The complaint was about selection, not about either palette — but a copy-pasted colour is
  exactly how a "dark" theme starts rendering light, so `GboardThemeChoiceTest` pins both blocks.

`ThemeStyleMapTest.everyExplicitBuiltInTheme_ignoresTheSystemMode` picks the two new ids up on its
own (it iterates every built-in id except the two pairs), and `gboardPinnedIds_areTheTwoHalvesByName`
names them.

## If the owner still sees light

Two things to check before touching code again:

1. **App info → version.** `2.0.0-dev.<the fix's commit>`. An older build still follows the phone.
2. **Which entry is selected.** The Theme Manager's list marks the current id. "Gboard dark" must be
   ticked; "Gboard (follows the phone)" will give light on a light phone by design.

If "Gboard dark" is ticked and the keyboard is still light, the bug has moved past the pickers (now
pinned by tests) into the application path: `Config.getThemeId` reads the stored name every refresh,
`recomputeActiveTheme` caches the resolved style id, and `CleverKeysService.inflate_view` wraps the
keyboard in `ContextThemeWrapper(this, activeStyle)`. A stale `_currentViewThemeId` there is the one
way the old style survives — the picker kills the process precisely so it does not.

## Not changed

- The default for a fresh install is still the system-following pair (`""` and `gboard`), which is
  what the 2026-10-30 decision asked for.
- No theme was renamed and no stored `theme` value was migrated: an install that says `gboard` keeps
  saying `gboard`, and keeps the behaviour it had.
