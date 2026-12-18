# "Pastes from the panel are always sanitized" — audit, 2026-12-17

**Claim audited:** the URL-handling note in clipboard settings (`clipboard_url_handling_note`):

> Note: cleaning runs when Mr. Brown's Keyboard saves a clip to its history, so pastes from
> Mr. Brown's Keyboard panel are always sanitized. […]

**Verdict: false for one save path — Merge. Fixed.** Captures were sanitized; merged clippings
were not. This is the first defect of the claim-audit series that a user could have hit by using a
normal, documented feature (select several clips → Merge).

## The two paths that save text

| Path | What it did |
| --- | --- |
| Capture (`addClip` → `storeClip`, also `addPrivateClip`) | `_sanitizationConfig.sanitizer().process(clip)` before the insert — the note was written about this path and it does exactly what it says |
| **Merge** (`addMergedClip`) | joined the selected rows' text with `ClipboardBulkPlans.planMerge` and passed `plan.text` **straight to `_database.addClipboardEntry`** |

`planMerge` is a pure planner and correctly does not sanitize — it decides order, media skipping and
the size limit. The cleaning belonged to the service, and the merge branch simply never had it. So:

- capture a link with `utm_source`/`fbclid` → the history row is the cleaned URL;
- select two clips, **Merge** → the new row holds whatever the sources held, tracking parameters
  included;
- paste from the panel → the tracker the setting promised to strip goes into the page.

The panel was therefore "usually sanitized", not "always sanitized".

## Fix

- One helper, `sanitizedForStorage(text)`, next to `storeClip`, documented as *store hygiene*: every
  text that becomes a history row goes through the active ruleset. `storeClip` uses it (unchanged
  behaviour) and `addMergedClip` now stores `sanitizedForStorage(plan.text)` instead of
  `plan.text`.
- The system-clipboard rewrite stays exactly where it was: the merge path is still structurally
  incapable of touching the OS clipboard (the `#156` invariant — `systemClipboardRewrite` is only
  reachable from `storeClip` with `rewriteOsClipboard = true`).

## Tests

`ClipboardMergeSanitizationTest` (pure — the sanitizer engine and the merge planner are both JVM
code):

- **the leak, reproduced**: `planMerge` over two rows holding `utm_source`/`fbclid` yields text that
  still contains them, and the ruleset strips them to `https://example.com/a\nhttps://example.com/b?keep=1`
  — i.e. the joined shape survives, only the trackers go;
- **no over-reach**: a merge of plain text comes back byte-identical, newlines included;
- **the wiring**: exactly one `sanitizedForStorage` definition, exactly two
  `addClipboardEntry` inserts, and each stores a sanitized value (`processed`, `merged`) — with a
  negative assertion that `addClipboardEntry(plan.text` can never come back.

Every assertion string was checked against the real service source before the test was written.

## Deliberate boundary

An **inline edit** (`editEntryContent`) writes the user's own typed text and is *not* sanitized.
That is a different act from saving a copied clip: the user is looking at the characters they are
storing, and the bulk **Clean** action exists for text-level tidying. The claim covers clips the
app saves on the user's behalf — captures and merges — and both now do.

## Worth knowing (unchanged)

The note's second sentence is honoured literally: with "Also clean system clipboard" on, the OS
clipboard is overwritten with the cleaned URL, but only while the keyboard holds clipboard access.
Pastes in other apps are sanitized *best-effort*, which the copy says.
