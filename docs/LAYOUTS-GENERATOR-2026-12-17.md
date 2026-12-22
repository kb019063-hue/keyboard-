# The layout catalogue could not be regenerated, and nothing noticed it drifting

*2026-12-17, item 40 of the audit.*

## What was wrong

`res/values/layouts.xml` says, in its own header, *"DO NOT EDIT. This file is generated, run
'gradle genLayoutsList'."* Three things made that untrue at once:

1. **The task could never run.** `genLayoutsList` executed `python3 gen_layouts.py` with
   `workingDir = projectDir`. The script is `tools/gen_layouts.py`; there has never been a copy at
   the repository root.
2. **The failure was swallowed.** `ignoreExitValue = true`, so the missing script produced a task
   that reported success and did nothing. (`genLayoutsList` is a dependency of every `Test` task, so
   this ran — and failed silently — on every test run.)
3. **The output was not reproducible anyway.** Running `python3 tools/gen_layouts.py` by hand
   rewrote the file *differently* from the committed one: the generator emitted a bare
   `<resources>` and a plain `<item>hebr_1_il</item>`, while the committed file carries
   `xmlns:tools` and `tools:ignore="Typos"` on that item — a hand edit that silences lint's Typo
   detector on a layout id. So the one command the header names would have deleted that
   suppression.

Between them, the catalogue has been maintained by hand since it was first written, and the
consequence is silent by construction: `copyLayoutDefinitions` copies **every** file in
`src/main/layouts/` to `res/raw`, so a layout added or renamed without editing the arrays ships in
the APK while the picker never offers it, or offers a stale label and a `@raw/` id that no longer
matches the file beside it.

## The fix

- `tools/gen_layouts.py` now writes the annotation it was missing (`xmlns:tools` on `<resources>`,
  `tools:ignore="Typos"` on the `hebr_1_il` item, held in a named set so a second such id is one
  line). Its output is now **byte-identical** to the committed file — verified by running it and
  diffing.
- `build.gradle`'s `genLayoutsList` invokes `tools/gen_layouts.py` and no longer ignores the exit
  code, so a tree without the catalogue either gets one or fails with the reason.

## Guard

`LayoutCatalogueTest.catalogue_isExactlyWhatTheGeneratorDerivesFromTheLayoutFiles` is the
generator's rule re-implemented over the real tree, in Kotlin, so it runs in the mock tier with no
Python:

- every `<keyboard>` file under `src/main/layouts/` that has a `name` is listed (`numeric` and
  `pin` have none and are deliberately not selectable);
- the order is the generator's: `latn_qwerty_us`, `latn_colemak`, `latn_dvorak`, then every other
  id alphabetically, bracketed by the `system` and `custom` sentinels;
- each label is the layout's **own** `name` attribute, and each id is `@raw/<id>`.

Adding, renaming or relabelling a layout without regenerating the catalogue now fails the suite
instead of shipping a layout nobody can choose.
