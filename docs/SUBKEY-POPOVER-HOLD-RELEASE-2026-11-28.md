# Hold, let go, get the symbol — subkey popover 2026-11-28

The owner, on the hold-then-select subkey popover:

> I want mine to be like Gboard. Just holding k and then releasing it gives the left bracket.
>
> …on mine, holding them shows plus plus all around until I see the symbol I have to use which I
> have to drag my hands to it while holding.

## What was wrong

`k` on the Gboard-style layout is `<key c="k" ne="("/>` — one subkey, `(`, in its north-east slot.
The popover showed it correctly. Three things made the gesture feel wrong:

1. **The popover opened with nothing selected.** `SubkeyPopoverState.active` started `null` and
   only a real finger movement could select a slot (`SubkeyPopoverGeometry.isArmed` keeps the
   clamped grid from grabbing a slot on drift). So an ordinary hold-and-release typed **nothing**,
   and the `(` existed only for someone willing to steer to it while holding. That "nothing" was
   deliberate — it stopped a hold from inserting something the user never reached for — but it made
   the popover a control you operate rather than a shortcut you lean on.
2. **Seven empty slots drew seven `+` marks.** Most letters carry exactly one subkey, and every
   other cell is an assignable empty slot, drawn as an outline with a `+`. Around one small `(`
   that reads as "plus plus all around", which is exactly what the owner saw.
3. **The neutral middle was a dead zone.** Releasing there did nothing, so there was no way to say
   "never mind, the letter" except lifting off entirely.

## What it does now

- **The primary slot is preselected when the popover opens** — the first slot that holds something
  in `SwipeDirection.clockwiseFromNorth()` order (`N`, `NE`, `E`, …), so `k` opens with `(`
  highlighted enlarged. **Let go and it is typed.** That is the owner's sentence, implemented.
- **Sliding still picks.** Past the arming distance the finger decides, as before; the neutral
  rectangle now means **the plain key** instead of nothing — slide back to the middle, let go, get
  `k`. A tap is still a tap.
- **The empty `+` cells are dimmer and smaller** (outline 28 %, glyph 38 %, 0.34 em). They stay
  because releasing on one opens the assign screen, but they no longer compete with the slot that
  is actually selected.
- **The dwell-to-edit timer still needs a real selection change.** The preselect is not a user
  choice, so resting on it does not open an editor — you slide onto a symbol and rest 3 s, as the
  settings text now says.
- **A release after the press was already spent types nothing.** The dwell editor keeps
  `FLAG_P_POPOVER_MODE` with no state so the release cannot fall through to the tap path; that case
  is now an explicit guard rather than a side effect of the neutral branch.

## Where it lives

- `popover/SubkeyPopoverState.kt` — `primary`, `active` starting there, `track` holding it until armed.
- `Pointers.finishSubkeyPopover` — neutral release emits the held key through `emitSubkeyValue`
  (so autocap, smart punctuation and the rest of the typing pipeline still apply).
- `popover/SubkeyPopoverRenderer.kt` — the dimmer empty-slot affordance.
- `PointersSubkeyPopoverTest` — `holdAndReleaseOnK_typesTheLeftBracket` is the owner's case,
  `thePreselectedSlot_isTheFirstClockwiseFromNorth` the rule, `releaseInTheNeutralZone_typesTheHeldKey`
  the escape back to the plain letter.

## Not changed

The popover is still off for installs that were upgraded across config v5
(`SubkeyPopoverMigration`), and still on for fresh installs. Turning it on is
**Settings → Gesture tuning → Subkey popover on hold**.
