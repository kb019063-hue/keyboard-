# "Both languages contribute to swipe predictions" — only under CTC, audit 2026-12-17

**Claim audited:** `settings_faq_switch_language_a` —

> The toggle subkeys cycle between them, and **both languages contribute to swipe predictions when
> Multi-Language mode is enabled.**

**Verdict: true only under the CTC engine with a script-compatible secondary.** The answer now says
so. Fixed in all 22 files.

## What the code does

`CtcEngineAdapter.decodeAsync(…, secondaryLanguage)` merges the two slates and filters the secondary
first:

```kotlin
val secondary = secondaryLanguage
    ?.takeIf { it != "none" && it != language && supportsLanguage(it) }
    ?.takeIf { it sharesEmissionAlphabet(language) }
```

so the secondary only joins the slate when the engine serves it, a lexicon exists for it, and it
shares the primary's emission alphabet — the comment is explicit that "a Latin secondary alongside a
Cyrillic primary is not a dual-language slate the app declined to build". The merged ranks come from
`CtcRankMerger`.

`GeometricEngineAdapter.decodeAsync(…)` has no secondary parameter at all — it decodes one
`language`, the one the dictionary manager reports. Geometric is the engine that serves every layout
and language CTC cannot, so for those users the promise was simply false.

## The fix

> The toggle subkeys cycle between them, and both languages contribute to swipe predictions while
> Multi-Language mode is on **and the CTC engine can decode both (the Geometric engine decodes the
> primary language only)**.

The engine names stay untranslated in every locale — they are the labels the Prediction Engine
setting shows.

## Not a contradiction with the weight slider

`multilang_secondary_weight_desc` says "Prediction weight for the secondary dictionary while typing
(0.5–1.5). **Swipe suggestions are unaffected.**" That is also true, and the two coexist: the weight
is a per-language prediction weight, while *whether the secondary is in the slate at all* is the
decoder's business (`CtcRankMerger` records the decision as ARC-018). Checked, left alone.

## Tests — `SettingsFaqMultiLanguageSwipeTest`

- the geometric signature still takes a single `language` and **no** `secondaryLanguage` — if it
  ever gains one, the caveat can be softened deliberately rather than by drift;
- CTC still takes a secondary and still gates it on `sharesEmissionAlphabet(`;
- the English answer names the condition and both engines;
- every locale keeps both engine names (the only translation-invariant part of the sentence) and
  none is left in English.

Verified before writing: both adapter signatures, the four `takeIf` gates on the secondary, the
`CtcRankMerger` weight note, and all 22 files re-parsed after the edit. The Czech line first read
"geometrický model" instead of the untranslated engine name; the locale assertion in the test is
what caught it, so the copy was corrected rather than the check relaxed.
