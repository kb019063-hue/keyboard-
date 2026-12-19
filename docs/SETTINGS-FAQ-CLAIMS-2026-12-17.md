# Settings FAQ claims — audit, 2026-12-17

Two claims in the Settings FAQ that a reader can check against the code. One was false; the other
was a number nobody can verify.

## Finding 1 — "re-copying … won't duplicate **or reorder** it"

**False in the second half.** `ClipboardDatabase.addClipboardEntry` detects the duplicate and, by
design since **#108** (`// #108: Move duplicate to top by updating its timestamp instead of
ignoring`), *updates* the existing row instead of rejecting it:

```kotlin
put(COLUMN_TIMESTAMP, currentTime)          // → the row jumps to the top of History
put(COLUMN_EXPIRY_TIMESTAMP, expiryTimestamp)  // → and gets the current duration's deadline
put(COLUMN_IS_PRIVATE, …)                   // #156 sticky-privacy merge
```

So a re-copied clip does not duplicate — and it *does* move. The instrumented test says it plainly:
*"#108: Duplicate entries are moved to top (timestamp updated), not rejected."*

The FAQ's parenthetical — *"(tip: use search instead)"* — was premised on the false half: the
suggestion only makes sense if the entry stayed where it was.

**Fixed in all 22 files** (default + 21 locales), as "…won't add a duplicate — the existing entry
moves to the top" and its translation per language. The move is worth stating, not just deleting:
it is user-visible (History reorders under the user's finger) and it is what makes the feature
pleasant.

## Finding 2 — "119 text emoticons (kaomoji)"

**Unverifiable, and probably wrong.** The emoticon block in `Emoji.kt` holds 135 name→value pairs
over **117 distinct** emoticons (13 values carry several search names). The picker does not read
that block directly — `EmojiGridView` classifies entries from `stringMap` — so the number the user
sees matches neither 117 nor 119. A count that no single source supports is worse than no count: it
invites a reader to think the list is auditable.

**Fixed in all 22 files**: the numeral is gone; the copy still says the picker includes text
emoticons (kaomoji), which is true and stable.

## Tests — `SettingsFaqClaimTest`

- **the FAQ describes the rule that exists**: `addClipboardEntry` still refreshes the duplicate's
  timestamp, the English answer says the entry "moves to the top", and it no longer says "reorder"
  or carries the "use search instead" tip;
- **no locale repeats the denial**: every translated answer is checked for a parenthetical tip —
  the one clause all 21 translations of the false half shared (matched over the twelve phrasings
  actually present: `tip`, `Tipp`, `ヒント`, `팁`, `dica`, `sfat`, `совет`, `порада`, `mẹo`,
  `wskazówka`, `提示`, `نکته`, `padoms`, `consejo`, `astuce`, `ipucu`);
- **no numeric emoticon claim in any locale** (Latin, Persian and full-width digits);
- **both answers still exist everywhere** (22 files; the emoji answer in at least 15), so the tests
  cannot go green by absence.

All assertions were checked against the real files before the test was written, and all 22 XML files
were re-parsed afterwards to confirm they are still well-formed.

## Why the translations were done

The false claim was translated into every locale that has the FAQ, so fixing English alone would
have left twenty-one languages telling users something the app does not do. Each locale got a
targeted, minimal edit — the false clause replaced by the true one, the tip removed — rather than a
rewritten paragraph.
