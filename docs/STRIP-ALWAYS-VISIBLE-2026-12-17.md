# "Always Show Suggestion Strip" changed nothing — audit, 2026-12-17

**Claim audited:** `input_strip_always_desc` — *"Keep the strip's space reserved even when there is
nothing to suggest. Off gives the band to the keys until a suggestion, message or autofill chip
needs it."*

**Verdict: a real defect — the switch was inert.** Fixed by making the preference an input to the
row-ownership decision, which is what its description promises.

## The defect

The preference `suggestion_strip_always_visible` was read into `Config`, echoed in the settings
screen, and consumed by exactly one thing: the service's own preference-change handler, which
re-laid-out the row — using a decision that never looked at it:

```kotlin
val stripTakesRow = occupied || !toolbarCanFill      // applyStripHeight
```

So turning the switch ON changed nothing on screen, and turning it OFF changed nothing either. The
code said so itself, in a KDoc paragraph that outlived it:

> neither the `always visible` preference nor `StripBandLatch` is consulted here any more … the
> preference is a user's stated wish for a keyboard whose height never moves — which is now what
> every keyboard does.

Two things are wrong with that. A switch whose only effect is a re-layout that reaches the same
answer is a lie on the settings screen. And the description was wrong in both directions: OFF did
*not* "give the band to the keys" — since 2026-11-28 the band is one row shared by the strip and the
toolbar, and an empty strip hands the row to the **toolbar**, never to the keys.

## The fix

The row's owner is now a pure decision in [SuggestionStripPolicy.stripTakesRow], with the switch as
its third input:

| Strip has content | A toolbar exists | Always Show | Row goes to |
| --- | --- | --- | --- |
| yes | either | either | the strip, with the toolbar's two end commands in it |
| no | yes | **on** | the strip — its hint keeps the row |
| no | yes | off | the toolbar |
| no | **no** | either | the strip (collapsing would leave nothing above the keys) |

Default is OFF (`Defaults.SUGGESTION_STRIP_ALWAYS_VISIBLE = false`), so nothing changes for anyone
who never touches the switch: the shipped behaviour is the third row. Turning it on now does what it
says — the hint keeps its place and the toolbar does not take the row. The preference-change handler
that already re-ran the layout is now actually effective, and the pane-close path
(`restoreRowAfterPane`) reads the same decision.

## Copy

> Keep the suggestion strip's row reserved even when there is nothing to suggest: the hint keeps its
> place and the toolbar never takes that row. Off lets the toolbar take the row when the strip is
> empty, until a suggestion, message or autofill chip needs it.

"the *row*", not "the band … to the keys": the band is one row shared with the toolbar, and the keys
never receive it. The string exists only in the default resources — it had no translations, which is
why this audit touched one file rather than 22.

## Tests

- **`SuggestionStripPolicyTest`** — two new cases pin all four rows of the table above, including
  the one that matters for a keyboard with the toolbar switched off.
- **`SuggestionBarPaletteTest.theBandAboveTheKeysIsOneRowNotTwo`** — the existing source-level guard
  that pinned the old expression now pins the delegation instead, plus the fact that the switch is
  one of the decision's inputs. It would have failed on the old code the moment the switch was
  supposed to matter, which is exactly why it was updated rather than deleted.

Verified before writing: the old expression, every reader of the preference (the settings screen,
the service handler, and nothing else), the KDoc that admitted the switch was dead, and the extracted
`applyStripHeight` body the palette test scans.
