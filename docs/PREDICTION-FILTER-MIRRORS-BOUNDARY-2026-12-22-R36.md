# The strip hid words the keyboard would keep — round 36 (2026-12-22)

Started on `main` at `a937182` (round 35 merged), on a branch of its own. Nothing here was tried on a
phone.

## The defect this closes

Rounds 32 and 35 built one rule: **the strip must not offer a word a boundary will rewrite.** Round
35's closing note claimed the mirror was complete for the tables it covers. It was not — the filter
mirrored *table membership*, and the boundary asks two more questions before it consults a table:

| the boundary's question | where it lives | what the strip did |
|---|---|---|
| Is autocorrect on at all? | `SpaceCommitResolver`: `if (autocorrectEnabled)` — nothing else is consulted otherwise | hid the word anyway |
| Is the correction's target itself disabled? | `autoCorrect` step 0.5: a known misspelling whose **canonical** spelling the user disabled is not rewritten | hid the word anyway |

Both are real, and both make the strip lie in the *conservative* direction: it silently withheld a
word the space bar would have kept.

- **Autocorrect off.** Typing `infac` showed nothing, while the space bar would have committed
  `infact` — the joined form is only an error because the space bar says so, and with autocorrect off
  it says nothing. Same for `untill`, and for the other twelve table entries.
- **Incognito.** `config.autocorrectEffective` is `IncognitoPolicy.allows(autocorrect_enabled,
  incognito_enabled)`, so incognito suspends autocorrect too — the same hole, in the mode where a
  user is most likely to be watching what the keyboard does.
- **A disabled canonical spelling.** Disabling `until` in the Dictionary Manager removes it from the
  vocabulary; `untill` is then *kept* (`autoCorrect` step 0.5 skips the rewrite, and step 1 finds the
  word in the dictionary). The strip hid `untill` all the same, so the user's own dictionary setting
  produced a bar that offered neither spelling.

## Fixed

| # | What was wrong | What happens now |
|---|---|---|
| 1 | **The strip's rewrite filter consulted only the tables.** It hid `infact`, `untill` and the rest whenever the table contained them — with autocorrect switched off, with incognito on, and when the user had disabled the word the correction would write. | `isRewrittenAtBoundary` now asks the same two questions the boundary asks, in the same order: `config.autocorrectEffective` first (setting **and** incognito, folded in `IncognitoPolicy`, exactly the getter `SpaceCommitResolver` gates on), then the user-word exemption (unchanged), then — for the misspelling table only — step 0.5's disabled-target exception. The split table keeps its own rule, because `SpaceCommitResolver` has no disabled-word check for splits: disabling `fact` must not put `infact` back in the strip. |

## Tests

New `PredictionFilterMirrorsBoundaryTest` (mock runner — `predictInternal` calls `android.util.Log`
and `android.os.Trace`), over the real shipped dictionary and prefix index:

- **premises from the asset**: `until` has exactly `until` and `untill` under it; `infac` has exactly
  `infact`; `infact` is a `SplitCorrections` key; `untill` is a `KnownMisspellings` key;
- **autocorrect off** → `infact` and `untill` are offered again;
- **incognito on** (autocorrect still enabled in the preference) → the same, because the filter reads
  the folded value rather than the raw field;
- **`until` disabled** → `untill` is offered and `until` itself is not;
- **the regression half** → with autocorrect on and nothing disabled, `infact` stays hidden and
  `until` is the only misspelling-free answer under its prefix (`contains`, not `containsExactly`:
  with the second word gone the candidate count drops below `FULL_ROW_FOR_FUZZY`, so the
  typo-tolerant path fills the remaining slots);
- **a disabled word does not resurrect a split slip** → disabling `fact`/`time` leaves `infact`
  hidden, which is what the resolver does with splits;
- **the user-word exemption holds in every state**.

## Seen, not changed

- **`autoCorrect` still rewrites a split in a disabled-word context.** The split path has no
  disabled-word rule at all (round 29's design); this round only keeps the strip honest about that,
  rather than inventing a rule the commit path does not have.
- **The strip could offer the split form** (`every time` in one chip) — still the follow-up named by
  rounds 32, 34 and 35, and still a bigger change than it looks: a suggestion is inserted, re-cased,
  learned and possibly autocorrected as ONE token downstream, and the injection would need the
  main-thread prose/terminal flags the split gate uses.
- **Round 32's and 35's own test classes still pass unchanged**, because they run with autocorrect on
  and nothing disabled — the state in which the filter is supposed to fire.

## Not verified

Compiled and unit-tested in CI; the filter is driven through the production prediction entry point
against the shipped assets, but nothing here was typed on a phone.
