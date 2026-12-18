# Private clips: the backup promise, and the sticky rule behind it (2026-12-17)

The claim: **a private clip's text only ever leaves the device in an encrypted file** (and never on
the OS clipboard except through the confirmation dialog audited in
[`PRIVATE-CLIPBOARD-EXPOSURE-AUDIT-2026-12-17.md`](PRIVATE-CLIPBOARD-EXPOSURE-AUDIT-2026-12-17.md)).

## The backup gate holds

| Path | Gate |
|---|---|
| `exportClipboardHistory` (text-only JSON) | `exportToJSON(textOnly = true, includePrivate = enc.willEncrypt)` |
| `exportClipboardHistoryZip` (ZIP + media) | `includePrivate = enc.willEncrypt`, and media collected with `getReferencedMediaPaths(includePrivate = enc.willEncrypt)` |
| Full backup (settings + clipboard + media) | same two calls |

- `willEncrypt` is **strictly stronger** than `shouldEncrypt`: `UI_DEFAULT` with no passphrase
  "wants" encryption yet writes plaintext, so it is correctly treated as plaintext for this purpose.
- The fail-closed invariant is enforced up front: `HEADLESS_MANDATORY` reaching
  `resolveExportEncryption` without a stored passphrase throws rather than writing a
  private-dropping plaintext file.
- Excluded rows are **reported**, not silently missing: `private_skipped` is set on all three
  results and surfaced by the clipboard and backup handlers ("N private excluded").
- Restore keeps the marker: `importHistoryEntries`, `importPinnedEntries` and `importTodoEntries`
  each write `is_private` (absent → non-private, per pre-v5 backups) and `source_package`.

No reachable defect — recorded here so the next audit does not have to redo it, and pinned by
`ClipboardPrivacyInvariantTest` so it cannot quietly regress.

## Defect found next to it: the sticky-private lookup could be shadowed (fixed)

`PrivateClipMergeRule` documents the rule — *"once a row has been marked private by any copy, it
stays private"* — and the dedup path applies it (`mergeIsPrivate(existing, incoming)` by OR). The
**lookup** that carries the marker onto pin / add-to-todos copies did not:

```sql
-- before: first row for the text, whatever its privacy; skipped if it was not private
SELECT is_private, source_package FROM <table> WHERE content_hash = ? AND content = ? LIMIT 1
```

With two rows holding the same text in one table — one private, one public — the query could return
the public one and then move on to the next table, so `pinEntry`/`addTodoEntry` stored the copy as
**non-private**. The copy then showed in the pinned/todo tab as an ordinary clip, its Copy skipped the
exposure dialog, and a plaintext backup would include it.

How that state arises: dedup only merges *unexpired* rows, so a private row that expired before the
same text was copied normally sits beside a fresh public row. The mitigating fact, stated plainly:
in that scenario the user has already copied that text publicly, so the content is in history as a
public row regardless — the defect is that privacy then depended on row order. The fix makes the
rule exact:

```sql
SELECT is_private, source_package FROM <table>
 WHERE content_hash = ? AND content = ? AND is_private = 1 LIMIT 1
```

Table precedence (history → pinned → todo) is unchanged, and both writers still sticky-merge the
lookup result with any explicitly passed flag.

## Defect found next to that: one history insert had no marker (fixed)

The legacy `export_version < 3` import writes a COPY of each pinned/todo row into history. That
insert carried content, timestamps, expiry and hash — but not `is_private`/`source_package`, unlike
every other history insert. Unreachable from a real backup (the `is_private` field postdates the v3
format), so this is consistency rather than a leak — but an invariant with one exception is one that
rots, and the flag was already parsed two lines above.

## Tests

`clipboard/ClipboardPrivacyInvariantTest` (registered in `pureTestClasses`) — the database needs
Android's SQLite, so the rules are pinned where they are written:

1. `getPrivateMarker` filters `is_private = 1` and keeps history → pinned → todo precedence;
2. `addClipboardEntry`, `pinEntry` and `addTodoEntry` apply `PrivateClipMergeRule.mergeIsPrivate`;
3. all three clipboard exports and both media collections pass `includePrivate = enc.willEncrypt`,
   and `resolveExportEncryption` still returns the plaintext branch for "wants encryption, no
   passphrase";
4. `exportToJSON`'s permissive `includePrivate = true` default has no caller that omits the flag;
5. every importer writes the marker, and both legacy history copies write it exactly once more.
