# The Portuguese subtype named a layout that does not exist

*2026-12-17, item 38 of the audit.*

## What was wrong

`res/xml/method.xml` gives every subtype the arrangement it should open with:

```xml
<subtype android:imeSubtypeLocale="pt_BR" … android:imeSubtypeExtraValue=
    "script=latin,default_layout=latn_qwerty_pt,extra_keys=…" />
```

No file named `latn_qwerty_pt.xml` has ever shipped here — not in `src/main/layouts/`, not in the
generated catalogue (`res/values/layouts.xml`), and not upstream either: Unexpected-Keyboard's
`srcs/layouts/` holds `latn_qwerty_br.xml` and no Portuguese-named layout, while its own
`res/xml/method.xml` names `latn_qwerty_pt` for both `pt_PT` and `pt_BR`. The reference is
inherited, and this fork kept the Brazilian subtype only.

What a missing name does is quiet:

1. `SubtypeManager.refreshSubtype` asks `LayoutsPreference.layoutOfString(resources, "latn_qwerty_pt")`.
2. `layoutIdOfName` finds no such entry in `pref_layout_values` and answers `-1`, so
   `layoutOfString` returns **null** — "might happen when the app is downgraded, return the system
   layout".
3. `KeyboardComponentGraph.refreshSubtypeAndLayout` treats the null as "no subtype resolved" and
   loads the locale-less fallback, `R.raw.latn_qwerty_us_gboard_style`.

So a Brazilian-Portuguese user typed on the English Gboard-style arrangement (with the subtype's
Portuguese extra keys bolted on) and never saw the layout the catalogue ships *for them*:
`latn_qwerty_br` — "QWERTY (Brasileiro)", adapted from ABNT NBR 10346, with `ç` as its own key, `~`
on `W`, and the five accent dead keys. Nothing looked broken, which is why it survived: the
fallback is a perfectly usable QWERTY.

## The fix

One name, in `res/xml/method.xml`:

```
default_layout=latn_qwerty_pt  ->  default_layout=latn_qwerty_br
```

The subtype keeps its extra keys. The ones the ABNT layout already carries as dead keys
(`accent_cedille`, `accent_aigu`, `accent_grave`, `accent_circonflexe`, `accent_tilde`) and the
precomposed `ç`, which is a centre key there, are dropped by `LayoutModifier`'s
"extra keys that are not on the layout" pass, so nothing doubles up.

## Guards

`LayoutCatalogueTest` gained two tests:

- `catalogue_everySubtypeDefaultLayoutIsAShippedLayout` — reads `res/xml/method.xml`, takes every
  `<subtype>`'s `default_layout`, and fails listing the offenders when one is absent from
  `pref_layout_values` (or missing altogether). This is the general form of the bug: any future
  rename of a layout file, or any new subtype typed from memory, now fails the suite instead of
  silently falling back.
- `catalogue_portugueseSubtypeUsesTheBrazilianLayout` — pins this one: `pt_BR` names
  `latn_qwerty_br`, and that file is shipped.

Both read files only, so they run in the mock tier like the rest of the class. Portuguese UI
strings (`res/values-pt`) were left alone; the layout id is language-neutral.
