# The bar's undo of a split rolls back what the split taught (R43, 2026-12-22)

## Why this needed a test

A split commit (`infact ` → `in fact `) teaches one word, its last token (`fact`), since round 38.
Undoing it has three entry points, and each rolls back through a different call:

| undo entry | call | covered before R43 |
|---|---|---|
| backspace undo (#110) | `KeyEventHandler` → `onAutocorrectUndone` | yes, `LearningFunnelBookkeepingTest` one-press undo |
| delete-last-word | `deleteLastWord` → `rollbackRejectedWord(taught)` | yes, `deletingTheLastWordOfASplit…` |
| **bar tile tap** | `onSuggestionSelected(original, isManualSelection = true)` → `handleAutocorrectUndo` | **no** |

The bar tile is the entry the user sees most, and it is the only one that writes the original back
through `handleAutocorrectUndo`, so it had no end-to-end guard against passing the phrase
(`in fact`) to the rollback instead of the token.

## The test

`aBarTapOnASplitsOriginalUndoesItAndRollsBackTheWordItTaught` (`LearningFunnelBookkeepingTest`):

1. type `infact ` on the shipped dictionary → editor `we in fact `, window `[we, fact]`;
2. tap `infact` on the bar → editor `we infact `, window `[we, infact]`, `bigram(we→fact) == 0`,
   `bigram(we→infact) == 1`.

## Status

This is a regression pin: the code path it exercises already handles the token correctly (R38).
It was not shown red first; its value is that the bar entry now has the same guard as the others.
