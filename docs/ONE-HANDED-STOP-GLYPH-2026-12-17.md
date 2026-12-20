# One-handed mode's exit control looked like the side switch — 2026-12-17

Audit item 31. Area: one-handed mode (HeliBoard gap-analysis phase 2), the single control the
mode draws for itself.

## What the user sees

Turn one-handed mode on and the keyboard scales toward the edge you picked and leaves a strip of
the app showing on the other side. In that strip sits one small button — the only way out of the
mode *from the keyboard*, since a user who never put the toggle on their toolbar would otherwise
have to find Settings while their keyboard is half width. The button was drawn with `↔`.

## Why that is wrong

The keyboard has two one-handed actions and they are not the same thing:

| Action | Where it lives | Picture it carries |
| --- | --- | --- |
| Exit one-handed mode | the gap control (`OneHandedRoot`), and the `one_handed_toggle` command | `↔` — the glyph under audit |
| Move the shrunken keyboard to the other edge | the `one_handed_side` command, `Keyboard2View`, `CleverKeysService.switchOneHandedSide` | `1H⇄` (`CommandRegistry.kt:258`) |

`↔` does not read as "leave this". It reads as "this goes both ways", which is exactly what the
*other* action does. The same reading shows up in the design notes the mode was built from:
`docs/PHASE2-ONE-HANDED-DESIGN.md` sums up the interaction design it borrowed from HeliBoard as
"a visible exit control in the gap, and side-flipping as a mirrored arrow" — two affordances, one
of them an arrow, and the arrow belongs to the flip. The shipped control gave the arrow to the
exit.

The failure mode is the annoying one: a user who wants the full-width keyboard back sees an arrow,
decides it means "flip to the other side" (which they do not want), and goes looking for the
toolbar or Settings instead of tapping the thing that would have fixed it in one tap. Tapping it
does work — the handler is `onStopOneHanded` → `CleverKeysService.setOneHandedEnabled(false)` — so
nothing here is broken machinery; the button just advertised the wrong action.

## The fix

`one_handed_stop_symbol` is now `✕`, the close mark the platform uses everywhere else for "leave
this", and the arrows stay with the command that actually flips the side. Three properties of the
old string are deliberately kept:

- It is still a resource, not a literal in `OneHandedRoot` — `HardcodedUiStringTest` treats a
  string assigned to `text` as UI prose that must live in resources.
- It is still `translatable="false"`: a glyph is identical in every locale, like `app_name`, and no
  `res/values-*/strings.xml` overrides it (so no translation can quietly bring `↔` back).
- The control still carries `one_handed_stop_desc` = "Exit one-handed mode" as its
  `contentDescription`. That mattered before the fix and matters more after it: the glyph is now a
  mute cross, and the content description is the only thing TalkBack can say.

No behaviour changed. This is a picture that no longer promises a different action than the one it
performs.

## Guard

`src/test/kotlin/tribixbite/cleverkeys/OneHandedStopGlyphCopyTest.kt`, registered in
`build.gradle`'s test list. It pins:

1. the glyph is `✕`;
2. it is none of the flip arrows (`↔ ⇄ ⇆ ⇋ ⇌ ⇔ ⇕`) and points nowhere;
3. `one_handed_side` is still registered and still carries the arrow symbol `1H\u21C4`, and does
   not carry the exit glyph — the two controls cannot collapse into one picture again;
4. `OneHandedRoot` still binds `text` to the resource and `contentDescription` to the exit text,
   and that text still names the exit;
5. the string is `translatable="false"` and no locale file defines it.

## Checked and left alone

- `one_handed_scale_desc` ("Narrower than 70 makes the suggestions hard to read, so that is the
  floor") matches `OneHandedConfig.MIN_SCALE = 70`; the slider range and `clampScale` agree.
- `one_handed_enable_desc`'s "the width it gives up stays free for the app behind it" holds: the IME
  window keeps full width and `OneHandedRoot` has no background, which is the same reason
  `res/layout/keyboard.xml` documents suppressed overdraw (design doc, "The gap shows the app
  behind").
- The control is hidden when the gap is narrower than its 40 dp width (`applyState`), at
  `MAX_SCALE` or just under it. That is deliberate and documented in the class: the toolbar command
  and Settings both still exit, and drawing it over the keys instead would put a button on top of
  the keyboard. Not treated as a defect.
