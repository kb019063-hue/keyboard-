# Gboard's "paste only part of it" — clipboard sections (2026-12-17)

The difference this closes is behavioural, not cosmetic, and it is the one item in
[`GBOARD-REFERENCE-2026-12-13.md`](GBOARD-REFERENCE-2026-12-13.md) §5.2's source ledger that the
pane did not have: Gboard's clipboard help ("Copy and paste sections of text") documents that a
copied item can be pasted **in parts** — the email address, the phone number, the number, the
address, the date and the time inside it each go into the field on their own. This repository
pasted whole clips only. A copied signature, delivery note or mail header therefore ended with the
user retyping the one value they wanted, or editing the clip first and losing the original.

Everything else in that document's behaviour map is either already shared (glide typing, gesture
cursor/deletion, double-space period, pin/tap-to-paste, one-handed/split/floating, themes) or a
deliberate divergence that must not be "fixed": unlimited clipboard retention, the manual
incognito switch, and the absent cloud AI/translation/handwriting surfaces. See §5 and §7 there.

## Shape

- `ClipboardSections` (pure Kotlin, no Android types) scans a clip and returns at most
  `MAX_SECTIONS = 4` fragments of six kinds — `EMAIL`, `ADDRESS`, `DATE`, `TIME`, `PHONE`,
  `NUMBER` — in document order. Declaration order is also overlap priority: an ISO date is a date
  and not also a phone number, and a phone number inside an address belongs to the address. A
  losing candidate is dropped whole, never split, so every offer is a substring the user can find
  in the clip.
- `ClipboardHistoryView.showEntryActions` — the sheet a long-press opens — inserts one entry per
  fragment directly after **Paste**, labelled with the fragment itself
  (`clipboard_action_paste_part`, "Paste only “…”"), and pastes only that fragment through the
  same `ClipboardHistoryService.paste` path a tap uses, closing the pane behind it. Media clips
  offer nothing extra; they have no text sections.

The label carries the fragment rather than a kind name ("Paste email address") because the
fragment is the only preview of what will land in the field, and one string covers all six kinds
in 21 locales instead of six.

## The heuristics, and why they lean conservative

An offer that pastes the wrong text is worse than no offer: the sheet is the only place the user
sees what is about to be inserted. So the detector prefers misses over false positives, and the
false positives are pinned in `ClipboardSectionsTest` beside the true positives:

| Kind | Accepted | Refused on purpose |
|---|---|---|
| Email | `kofi.mensah+work@example.co.uk` | a token without a dot-separated letters-only TLD |
| Phone | `+233 55 123 4567`, `(555) 010-9999`, `024 123 4567` | a bare digit run; 6 or fewer / 16 or more digits; `1990-2000` (a year range) |
| Date | `2026-12-17`, `17/12/2026`, `17 December 2026`, `Dec 17, 2026` | a bare year |
| Time | `14:30`, `9 am`, `7 p.m.` | "I am" (the hour must be a digit) |
| Address | `12 Independence Avenue, Accra` — from the house number to the first "on/at/by/…", with at least one capital letter | a sentence that merely contains "road"; a house number without a street word; more than 12 words |
| Number | `483920` (an OTP), `1,234.56` (an amount) | `2` in "2 apples"; `2026` alone |

Two more rules keep the sheet honest:

1. **A fragment equal to the whole clip is not offered.** "Paste" already does that, and two
   entries with the same effect read as a bug. A clip that *is* an email address therefore offers
   no partial entry.
2. **A clip longer than `MAX_SCAN_CHARS = 20_000` is not scanned at all.** The scan runs when the
   sheet opens, on the UI thread; past a document's length this has stopped being "a section of a
   clip". The full clip is still one tap away, so the guard costs nothing.

A fragment is offered once even when it repeats, and the sheet takes the first `MAX_SECTIONS` by
position — a long clip gets a short list, not a wall of near-duplicates.

## Verification

- `ClipboardSectionsTest` (pure JVM): every kind, the refusals above, overlap (date ≠ phone),
  whole-clip suppression, the four-section cap, repeat suppression, the document guard, and label
  truncation.
- `ClipboardPartialPasteWiringTest` (pure JVM, source + XML scan): the sheet asks the detector
  about text clips only, an offer pastes `section.text` and closes the pane, the label is
  `clipboard_action_paste_part` with the shortened fragment, and that string exists with its
  `%1$s` placeholder in the base resources **and in all 21 shipped locales**.
- Both classes are registered in `pureTestClasses` in `build.gradle`;
  `TestRunnerListDriftTest` fails if a new `*Test` is not.

What no test here can do is watch the sheet on a phone. The cheapest device check: copy a
signature, long-press it in the pane, and confirm each "Paste only …" entry inserts exactly the
fragment it names — and that a paragraph containing "road" or a lone year offers nothing.

## Not done, deliberately

- **Retention.** Gboard's unpinned items age out in about an hour (a 24-hour beta). This fork keeps
  everything until the user deletes it; that is an owner decision (`CLIPBOARD_HISTORY_LIMIT = 0`,
  `CLIPBOARD_HISTORY_DURATION = -1`), not a gap.
- **Screenshot capture into the tray, custom photo backgrounds and emoji size.** Gboard-only
  customisation surfaces, still recorded as gaps in
  [`HELIBOARD-GAP-ANALYSIS.md`](HELIBOARD-GAP-ANALYSIS.md); each needs its own settings surface and
  a device check, so none belongs in a clipboard behaviour change.
- **A kind label per section.** Six strings × 21 locales to say what the fragment already shows.
