# The subtype table's `script` column disagreed with the layouts it names — and the Korean one cost a keyboard

*2026-12-17, item 39 of the audit.*

## What was wrong

Every `<subtype>` in `res/xml/method.xml` carries a small key=value list:

```xml
<subtype android:imeSubtypeLocale="ko_KR" … android:imeSubtypeExtraValue=
    "script=hangul,default_layout=latn_qwerty_us_gboard_style"/>
```

`script` is not decoration. `SubtypeManager.extra_keys_of_subtype` hands it to
`ExtraKeys.parse(script: String, …)`, which stamps it on every extra key that subtype donates, and
`LayoutModifier` only offers a donated key on a layout whose *own* `script` attribute matches — that
filter is what keeps German `ä` off a Cyrillic board. So the column has one correct value: the
script of the layout the same subtype names.

Seven of the 67 entries disagreed with it. Compared against upstream's table (110 entries, each one
self-consistent), these are fork regressions from the hand-edited rewrite that moved the Latin
subtypes onto the Gboard-style layout:

| locale | declared | layout named | layout declares | user-visible? |
|---|---|---|---|---|
| `ko_KR` | `hangul` | `latn_qwerty_us_gboard_style` | `latin` | **yes** |
| `ru_RU` | `latin` | `cyrl_jcuken_ru` | `cyrillic` | latent |
| `kk_KZ` | `latin` | `cyrl_jcuken_kk` | `cyrillic` | latent |
| `sr_` | `latin` | `cyrl_lynyertz_sr` | `cyrillic` | latent |
| `ka_GE` | `latin` | `georgian_mes` | `georgian` | latent |
| `fa_IR` | *(none)* | `arab_pc_ir` | `persian` | latent |
| `tly_IR` | *(none)* | `arab_hamvaj_tly` | `persian` | latent |

The Korean row is the one a user feels: the subtype hands out a **Latin QWERTY** board, so a Korean
user cannot type Hangul at all, while `hang_dubeolsik_kr.xml` — "두벌식 (Korean)", the Dubeolsik
layout that ships and that the catalogue lists — goes unused. Upstream names exactly that file for
`ko_KR`; the Gboard-style rewrite repointed it along with the Latin languages.

The other six are latent rather than harmless: none of those subtypes donates extra keys *today*,
which is the only reason nothing renders differently. The moment one gains an `extra_keys=` list,
its keys would be stamped with the wrong script and filtered off the very layout they were meant
for. And the two Persian subtypes pass `null` into `ExtraKeys.parse(script: String, …)` — a
non-null Kotlin parameter.

## The fix

Each entry now declares the script of the layout it names, and `ko_KR` names
`hang_dubeolsik_kr`. `el` (declared `greek` while upstream says `latin`) was already correct and is
left alone, as is `pt_BR`'s `latn_qwerty_br` from item 38.

## Guards

Two tests in `LayoutScriptDeclarationTest`, next to the layout-file half of the same invariant:

- `everySubtypeDeclaresTheScriptOfTheLayoutItNames` — reads the real `res/xml/method.xml`, resolves
  each subtype's `default_layout` against `src/main/layouts/`, and fails on a missing script, a
  script that disagrees with the layout's own attribute, or a layout name that has no file. This
  subsumes item 38's dangling-name check at the script level: a subtype whose layout is renamed
  now fails here too.
- `koreanSubtypeUsesTheDubeolsikHangulLayout` — pins this instance by name: `script=hangul`,
  `default_layout=hang_dubeolsik_kr`, and that file exists and declares `hangul`.

Both read files only; they run in the mock tier with the rest of the class.
