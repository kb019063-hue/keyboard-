# The tag panel compared tags case-sensitively while lowercasing what the user typed

*2026-12-17, follow-up to the clipboard tag panel work.*

## The defect

`ClipboardTagPanel` normalises a typed tag on the way in:

```kotlin
val newTag = newTagInput.text.toString().trim().lowercase()
```

but tags do not only come from that field. A v3 backup import writes the exported `tags` JSON
straight into the column (`put(COLUMN_TAGS, tags)` in `importFromJSON`), so a stored tag can be
`"Work"`. Everything else in the panel then compared tags with `==`:

| site | comparison | consequence |
|---|---|---|
| Add duplicate guard | `currentTags.contains(newTag)` | typing `work` when the entry already carries `Work` passes the guard, and the entry ends up with both spellings |
| suggestion subtraction | `knownTags - currentTags.toSet()` | the entry is offered a chip for a tag it already has, in the other case |
| chip list | one chip per list element | both spellings render, and both are saved |

So one tag could exist twice on an entry, and the suggestion section recommended a tag that tapping
it would duplicate. Nothing crashed; the tag list just disagreed with the user's intent.

## The fix

Case-insensitive identity in a pure object, `TagIdentity`:

```kotlin
fun normalize(raw: String): String = raw.trim().lowercase()
fun same(a: String, b: String): Boolean = a.equals(b, ignoreCase = true)
fun contains(tags: Collection<String>, tag: String): Boolean = tags.any { same(it, tag) }
fun suggestions(known: Collection<String>, current: Collection<String>): Set<String> =
    known.filterNot { candidate -> contains(current, candidate) }.toSet()
```

The panel now uses `normalize` for typed input, `contains` for the duplicate guard and `suggestions`
for the section. The *stored spelling* is preserved — an imported `Work` still displays and saves as
`Work` — because identity and display are separate concerns; rewriting stored tags to lowercase would
silently rewrite a user's backup data on their behalf.

Moving the three comparisons into one object also makes them unit-testable, which is why this fix
ships with a real test rather than a drift test.

## Guard

`TagIdentityTest` covers:

- `normalize` on padded and mixed-case input, and on whitespace only;
- `same` / `contains` across case, with several elements and with an empty list;
- the reported bug directly: `known = {"Work","home","ideas"}`, `current = ["work"]` must not suggest
  `Work`, and must still suggest `home` and `ideas`;
- stored spellings coming back unchanged from `suggestions`;
- empty entry (everything suggested) and empty known set (nothing suggested);
- a tag on the entry that is not in the known set leaving the suggestions untouched.

`ClipboardTagPanelOffThreadTest` (from the same batch of work) was re-pointed at the new subtraction,
so the in-memory suggestion path stays pinned.
