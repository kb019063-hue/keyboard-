# The FAQ named a card that is in a different screen — audit 2026-12-17

**Claim audited:** every "Settings → …" path in the Settings FAQ. The numbers answer was wrong.

## The defect

`settings_faq_numbers_a` ended with:

> Use **Settings → Activities → Customize Per-Key Actions** to add your own subkey assignments.

`ActivitiesSection` shows Dictionary Manager, Theme Manager, Extra Keys, Layout Manager, **Short
Swipe Calibration** and What's New. There is no *Customize Per-Key Actions* card in it — that card
lives one screen deeper, inside `ShortSwipeCalibrationActivity`. The FAQ named a section that does
not contain the card, so a user following it scanned Activities, found nothing matching, and had
nowhere to go.

The card is real; only the path was wrong. Now:

> Use **Settings → Activities → Short Swipe Calibration → Customize Per-Key Actions** to add your own
> subkey assignments.

Every locale builds that path from **its own** three labels — `activities_section_title`,
`activities_calibration_title`, `calibration_customize_title` — using the arrow the locale already
uses (`→`, or `←` for Persian), so the corrected answer reads natively instead of carrying English
card names.

## The other paths, checked and left alone

| Claim | Verified against |
| --- | --- |
| Settings → Multi-Language (Primary and Secondary) | `🌐 Multi-Language` section; rows `Primary Language` / `Secondary Language` |
| Settings → Multi-Language → Language Packs | `multilang_packs_header` = "Language Packs", rendered in `MultiLanguageSection` |
| Settings → Swipe Typing → Prediction Engine | `👆 Swipe Typing` section; row `swipe_engine_mode_title` = "Prediction Engine" |
| swipe NORTHEAST on Q for '1' | `latn_qwerty_us.xml`: `<key c="q" ne="1" …>`; NE is the `ne` slot |

## Tests — `SettingsFaqNavigationPathTest`

- **the card is still elsewhere**: `ActivitiesSection.kt` must not reference
  `calibration_customize_title`, `ShortSwipeCalibrationActivity.kt` must, and Activities must still
  open the calibration screen. If the card is ever promoted into the section, this fails and the
  middle hop can be dropped deliberately instead of the copy drifting.
- **the English answer names every hop**, and the old single-hop path is gone.
- **every locale names both labels, in order** — using that language's own
  `activities_calibration_title` and `calibration_customize_title`, which makes the check
  translation-independent rather than a guess about 21 renderings of "Short Swipe Calibration".

Verified before writing: the Activities card list, the card's host activity, all three label
strings in all 22 files, and all 22 files re-parsed after the edit.
