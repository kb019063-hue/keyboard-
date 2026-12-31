# The tag filter compared tags exactly, and the tag list offered one chip per spelling

*2026-12-24, follow-up to [CLIPBOARD-TAG-IDENTITY-2026-12-17.md](CLIPBOARD-TAG-IDENTITY-2026-12-17.md).*

## The defect

The tag panel's case-insensitive identity (`TagIdentity`) was applied to the *panel* and nowhere
else. Two other consumers still compared raw strings:

| site | comparison | consequence |
|---|---|---|
| `ClipboardHistoryView.applyFilter` | `it in entry.tags` / `tags.all { it in entry.tags }` | a filter for `work` hides the entry a backup spelled `Work` |
| `ClipboardDatabase.getAllPinnedTags` / `getAllTodoTags` | `mutableSetOf` of the stored spellings | the filter dialog offers `Work` **and** `work`, each matching only the entries spelled its way |
| `ClipboardManager.showFilterDialog` | `isChecked = tag in selectedTags` | a filter saved as `work` leaves the folded `Work` chip unchecked while it still filters |

Tags only got mixed case from one place — `importFromJSON` writes the exported `tags` JSON straight
into the column, so a v3 backup can carry `"Work"`, while the panel stores what a user types
(`"work"`). So the bug needs a restore first, and then reads as "the tag is on the entry, the tag is
in the dialog, and filtering by it returns nothing" — the same shape as the panel bug it followed,
in the place a user is most likely to blame the *clipboard* rather than the tag.

## The fix

Two more rules in `TagIdentity`, both pure:

```kotlin
fun matches(tags: Collection<String>, selected: Collection<String>, matchAll: Boolean): Boolean {
    if (selected.isEmpty()) return true
    return if (matchAll) selected.all { contains(tags, it) } else selected.any { contains(tags, it) }
}

fun distinct(tags: Iterable<String>): Set<String>   // one name per identity, deterministic spelling
```

`applyFilter` calls `matches` (empty selection = no filter, exactly as the old `tags.isNotEmpty()`
guard meant); the two tag-list queries call `distinct`; the dialog checks a chip with
`TagIdentity.contains(selectedTags, tag)`.

`distinct` keeps the **lexicographically first** spelling of each group rather than the first one
read, because both queries run without an `ORDER BY`: a chip label that flipped between two openings
of the dialog would look like a second tag. Surrounding space is noise (`normalize`), and a blank tag
is not a tag.

Stored spellings are still preserved — `Work` keeps its capital in the chip and in the tag panel.
Identity and display stay separate concerns, as in the previous fix.

## Where this still differs from the panel

The panel's suggestion list and the filter dialog now agree on identity, but neither *rewrites* the
stored tags of an entry: an entry may still hold `Work` while another holds `work`. That is
deliberate (a restore must not silently rewrite the user's backup data); both spellings are shown,
filtered and matched as one tag.

## Tests

`TagIdentityTest` (JVM):

- `matches`: the reported case (`["Work"]` vs `{"work"}`, OR and AND), OR/AND semantics across case,
  empty selection passing everything, and an untagged entry matching nothing;
- `distinct`: folding across case and surrounding space, determinism across read orders, blank tags;
- drift pins for the three call sites, so the wiring cannot rot back to `==` while the pure rules
  stay green.

`ClipboardDatabaseTest.tagListFoldsSpellingsOfTheSameTag` (device) exercises the real tables: two
pinned rows tagged `Work` and `work` yield one name, and so do two To-do rows.
