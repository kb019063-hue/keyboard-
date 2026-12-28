# The long-press tooltip outlived the emoji it named (2026-12-17)

Scope: emoji pane. Follows #168 (`GIF-RESULT-COUNT-DEAD`).

## The defect

`EmojiGridView` shows the emoji's name in a `PopupWindow` bubble on long-press, anchored to the
pressed cell, and takes it down in exactly two ways: its own 2 s timer, and a scroll.

Every *other* way the grid's contents change left the bubble up over a cell that no longer holds that
emoji. `populate()` — the one funnel a group tap, a keystroke in the search box and the EmojiCompat
re-filter all go through (since #157) — rebinds the cells and never touched the tooltip, so:

1. long-press 😀 — the bubble reads "grinning";
2. tap a category chip (the bubble is non-touchable, so the tap lands normally) or type a character;
3. the cell under the bubble is rebound to a different emoji, while the bubble keeps reading
   "grinning" above it for the rest of the 2 s.

It also could not be dismissed cheaply. The manager was `by lazy`, and `onDetachedFromWindow` —
which has to take any open bubble down — dismissed it through that lazy accessor, so the **first
detach of every pane built the `PopupWindow`, its `LinearLayout` and two `TextView`s** (plus a
`GradientDrawable`) purely to dismiss a bubble that had never been created. That is a main-thread
allocation on every pane close, for the majority of users who never long-press at all, and it defeats
the "lazy" intent the field was written with.

## Fix

- **One funnel.** `dismissTooltip()` cancels the auto-dismiss message and dismisses the popup *if a
  manager exists*. A content swap (`populate()`), a scroll and a detach all go through it; nothing
  else touches the handler or the popup on the way down.
- **Created on the first long-press, not before.** The field is `private var tooltipManager:
  EmojiTooltipManager? = null` and `onItemLongClick` constructs it on demand, so the detach path
  dismisses nothing instead of building something to dismiss.
- **The queued auto-dismiss holds the manager, not the view.** `postDelayed({ tooltip.dismiss() },
  TOOLTIP_AUTO_DISMISS_MS)` captures the local manager; the old `{ tooltipManager.dismiss() }` closed
  over `this`, so a pending message kept the grid (and its adapter and emoji list) reachable until it
  fired. The 2 s delay is now the named `TOOLTIP_AUTO_DISMISS_MS`.

`populate()` dismisses **before** it swaps the list, so no cell is rebound under a live bubble.

## Guard

`EmojiTooltipLifecycleDriftTest` (source scan — a live grid cannot be driven from a JVM test, same
convention as `EmojiPaneReleaseDriftTest`):

- `populate()` calls `dismissTooltip()` before `emojiArray = list`;
- the manager is not `by lazy`, the field is nullable, and `EmojiTooltipManager(` appears exactly
  once, inside `onItemLongClick`;
- every dismissal goes through the funnel: exactly one `tooltipManager?.dismiss()`, zero
  `tooltipManager.dismiss()`, and four `dismissTooltip()` occurrences (definition + content swap +
  scroll + detach);
- the auto-dismiss is `postDelayed({ tooltip.dismiss() }, TOOLTIP_AUTO_DISMISS_MS)` and the constant
  is 2000 ms.
