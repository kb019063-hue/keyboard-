# Autocorrect wiring, terminal detection, and the editing-command sweep (2026-12-17)

Three follow-ups from the audit line. All three came back **clean** — recorded here so the next audit
does not redo them, and one of them now has the test it never had.

## 1. "The highlighted entry IS what space commits" — holds, but only the pieces were tested

The Pixel report of 2026-10-11 was a real product bug: typing `Helo` highlighted `Hello`, and space
committed `Help`. The bar displayed its first ranked entry while space ran a different ranker
(`WordPredictor.autoCorrect`); on 2,780 real misspellings they disagreed **2,053** times
(`docs/eval/2026-10-11-dropped-double-autocorrect.md` §2.5). The fix routed both through
`SpaceCommitResolver.resolve` and had the bar arrange itself around `BarHighlightPlanner`.

Audited now: the wiring is exactly as documented.

| Fact | Verified |
|---|---|
| One decision | `SpaceCommitResolver.resolve(` appears **once** in main — inside `SuggestionHandler.resolveSpaceCommit` |
| Two consumers | the space press (`resolveSpaceCommit(completedWord, inTermuxApp, stemUnmerged)`) and the bar (`resolveSpaceCommit(partial, inTerminal, isStemUnmerged(partial))`) |
| Space writes the resolver's string | dispatches on `SpaceCommit.Kind` and uses `spaceCommit.commit` for both CAPITALIZE_I and AUTOCORRECT — it never calls the ranker itself |
| Bar paints the resolver's answer | `BarHighlightPlanner.plan(…, spaceCommit)` → `plan.highlightIndex` |
| The pre-check cannot leak | `wouldCorrect` appears twice: computed, and used only as the "post even with an empty bar" gate |
| Folded setting | `autocorrectEnabled = config.autocorrectEffective` — incognito closes it (this session's earlier audit), and the raw preference appears nowhere in the helper. **Corrected 2026-12-22 in round 42:** password fields do NOT close this fold (`autocorrectEffective` is `IncognitoPolicy.allows(autocorrect_enabled, incognito_enabled)`, nothing else); they are closed one step earlier, by `handleRegularTyping`'s password return and `correctWordBeforeAction`'s flag. The swipe-path autocorrect asked neither and kept correcting — see [`PASSWORD-ON-THE-SWIPE-2026-12-22-R42.md`](PASSWORD-ON-THE-SWIPE-2026-12-22-R42.md) |

What was missing was a test for the *wiring*: `SpaceCommitPreviewTest` drives the resolver and the
planner, so re-adding `autoCorrect(...)` to the space path, or letting the bar rank its own
highlight, would have kept every test green. `autocorrect/SpaceCommitWiringTest` pins the six rows
above.

## 2. Blind/terminal field detection — holds, one detector

`TerminalUtils.editorKind` is the single detector (user's custom list → built-in terminals and
Termux/AnotherTerm heuristics → known remote-input packages → any `TYPE_NULL` editor), and both
consumers ask it with the same custom-package list:

- `KeyEventHandler.isTerminalStyleEditor()` — every no-rewrite branch in the IME;
- `SuggestionHandler.isTerminalEditor(editorInfo)` — the no-rewrite branches in the bar and the
  commit path (wrapped in `try`/`catch` because `EditorInfo` arrives from another process).

Two names, one function: both call `TerminalUtils.isTerminalApp`. No gap.

## 3. Every editing command the user can bind has a handler

All **31** `KeyValue.Editing` values have a branch in `KeyEventHandler.handleEditingKey` (checked by
enumeration, not by eye) — no command that a layout can bind and that silently does nothing. The
`when` also carries an `else`, but it is not reachable from any declared value; the enumeration is
what guarantees that, and it is the check to repeat if the enum grows.

## Not changed

Nothing. This document is a verification record plus one new test; no production behaviour changed.
