# Two sliders, two prices for the same typo — audit, 2026-12-17

**Claim audited:** the two Auto-Correction descriptions that explain a cost by comparing it with
"one wrong neighbouring key".

## The defect

Both strings describe the same reference typo, and they disagreed with each other and with the
shipped defaults:

| String | Said | Truth at the shipped default |
| --- | --- | --- |
| `autocorrect_channel_indel_cost_desc` | "One wrong neighbouring key costs **1**." | **1.2** |
| `autocorrect_channel_max_correction_cost_desc` | "One wrong neighbouring key costs about **1.3**." | **1.2** |

The cost model (`ChannelRanking.kt`) prices a substitution as `1 + s₁ × keyDistance`, and
`KeyAdjacency` normalizes distance so one key pitch is `1/9` (`q ↔ p` is the span). At the shipped
`s₁ = 2.0` (`Config.Defaults.AUTOCORRECT_CHANNEL_DISTANCE_COST`) a neighbour slip therefore costs
`1 + 2.0 × 1/9 = 1.22`. "1" was 18 % low; "1.3" was 6 % high; a user comparing "Missing or extra
letter costs 1.5" against "one neighbour slip costs 1" against "the cutoff ignores corrections past
1.3-ish" was reading three numbers that do not belong to one scale.

## Why a fixed number can never be right

`s₁` is a slider (`0 … 4`). At `0` every wrong key costs the same and a neighbour slip is exactly
`1.0`; at `4` it is `1.44`. Whatever constant the copy carries is wrong for somebody — which also
explains how the two strings drifted apart in the first place.

## The fix

Both descriptions now take the price as `%1$s` and the screen fills it from the ranking's own
weights:

- `KeyAdjacency.ONE_KEY_PITCH` — one key pitch, `1/GRID_SCALE = 1/9`, exposed next to the constant
  it comes from. Every grid, Latin or injected, is normalized by the same span, so the yardstick is
  the same on a Hebrew board as on QWERTY.
- `AutocorrectTuningSliders.neighbourKeyCost(distanceCost)` — `1 + s₁ × ONE_KEY_PITCH`, beside the
  object's existing "plain units" translation (`rankStepsPerWrongKey`).
- `formatNeighbourKeyCost(…)` — one decimal, locale-aware, so German gets "1,2" and English "1.2"
  instead of a translator hand-writing the decimal separator (the old copy had "1,3" in twenty
  locales and "1.3" in four).
- `AutoCorrectionSection` computes it once from `weights.distanceCost` and passes it to both; drag
  the neighbour-key slider and both sentences follow.

All 22 locales keep their own wording and only swap the numeral for the placeholder (Persian's
`۱٫۳` included), so no translated sentence had to be rewritten.

## Tests — `AutocorrectChannelCostCopyTest`

- the arithmetic: `ONE_KEY_PITCH == 1/9`, `neighbourKeyCost(2) == 1.22`, and the printed form is
  `1.2` at defaults — plus `1.0` at `s₁ = 0` and `1.4` at the top of the slider, which is what makes
  the live value worth having;
- every locale's two strings carry exactly one `%1$s` (none hardcodes a price, none has two);
- no locale keeps a decimal price literal beside the placeholder, and the English copy no longer
  says "costs 1." or "1.3";
- both `stringResource` call sites pass the computed value — without the argument the screen would
  print a literal `%1$s`.

Not audited here: the band ranking's `autocorrect_transposition_penalty` trade ("1 − penalty /
length"), which is a ratio of the word length rather than a cost on this scale.
