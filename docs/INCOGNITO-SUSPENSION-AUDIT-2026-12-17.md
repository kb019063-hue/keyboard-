# Incognito: the four promises, and where each is kept (2026-12-17)

The Gboard map's Incognito row claims the fork's manual switch suspends **learning, autocorrect,
swipe-final autocorrect, auto-capitalisation and clipboard-history capture**. This is the audit of
that claim against the code. Verdict: **all five hold** — and the wiring, not the policy, is what
this PR had to check, because reading the user's raw preference instead of the folded getter is a
one-word edit that silently re-enables a feature under incognito.

## The funnel

`IncognitoPolicy.allows(userPreference, incognito) = userPreference && !incognito` — incognito can
only ever **suspend**, never enable, and the user's own setting is never rewritten. `Config` folds it
into five computed reads, so no caller has to remember the incognito half:

| Suspended | Folded getter | Behavioural readers (verified) |
|---|---|---|
| Learning | `learningEffective` | `SuggestionHandler` (adaptation, swipe corrections, word learning), `WordPredictor` (adaptation, context-LM, next-word) |
| Autocorrect | `autocorrectEffective` | `SuggestionHandler` (correct + space-commit decisions), `WordPredictor` |
| Swipe-final autocorrect | `swipeFinalAutocorrectEffective` | `SuggestionHandler` |
| Auto-capitalisation | `autocapEffective` | `Autocapitalisation`, `SuggestionHandler` |
| Clipboard-history capture | `clipboardHistoryEffective` | `ClipboardHistoryService`: `addClip`, `processClipUri`, `addMediaClip` |

None of those files reads the raw preference (`on_device_learning_enabled`, `autocorrect_enabled`,
`swipe_final_autocorrect_enabled`, `autocapitalisation`, `clipboard_history_enabled`) — checked by
scan, not by eye.

`PrivacyManager.canCollectSwipeData` cannot use `Config` (it reads main prefs directly from a path
with no IME), so it applies the fold by hand:

```kotlin
IncognitoPolicy.allows(
    mainPrefs.getBoolean("on_device_learning_enabled", …),
    mainPrefs.getBoolean("incognito_enabled", …),
)
```

## Deliberate non-suspensions (recorded, not changed)

- **Private copy keeps working.** Decision #4: the monitoring preference governs the OS clipboard
  listener. `addClip` is gated; `addPrivateClip` is not, and neither is the shared `storeClip` body —
  exactly so a privacy-focused user can run with monitoring off and private copy as the only capture
  route. Pinned by test, because the tempting "tidy" refactor (gating inside `storeClip`) would
  break it.
- **Existing history stays readable.** Incognito suspends capture; it does not hide or wipe what was
  already recorded.
- **Per-field incognito is separate.** `IME_FLAG_NO_PERSONALIZED_LEARNING` (Chrome private tabs,
  password fields) is honoured independently in `LearningGate` — already covered by
  `LearningWiringDriftTest` (M5).
- **The indicator is transient by decision.** `toggleIncognito` writes the preference and shows one
  suggestion-strip message; there is no persistent badge (maintainer decision 2026-11-11: no Toast
  on Android 13+, and unlike one-handed mode there is no geometry change to notice). The state *is*
  visible while the More Tools panel is open.

## One wording correction in the map

The row said "manual **session** toggle", which reads as *ends with the session*. It does not: it is
a saved preference, persisted until toggled off. Both Incognito rows now say so, and the surrounding
paragraph states the persistence and the transient indicator rather than leaving a reader to infer
either.

## Tests

`IncognitoSuspensionTest` (registered in `pureTestClasses`):

1. the five getters exist and all delegate to one fold, which is AND-with-not;
2. learning readers use `learningEffective` and never the raw pref;
3. autocorrect (both flavours) likewise;
4. `Autocapitalisation` reads `autocapEffective`, not the raw field;
5. clipboard capture reads `clipboardHistoryEffective` (≥5 sites) and never `.clipboard_history_enabled`;
6. Decision #4: `addClip` is gated, `addPrivateClip` and `storeClip` are not;
7. `PrivacyManager` folds incognito by hand on its direct-prefs path.
