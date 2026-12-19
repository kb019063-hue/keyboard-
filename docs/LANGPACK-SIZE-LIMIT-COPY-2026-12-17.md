# Language-pack size refusals: the budget said KiB, the user read 65536

Audit item 26 · 2026-12-17 · branch `arena/7f0e8a1a-keyboard`

## What the user was told

Importing a language pack goes through the ZIP extractor in
`langpack/LanguagePackManager.kt`. Three different limits can refuse a pack, and each
one is shown to the user as a sentence that *names a unit*:

| arm | sentence (English) | unit |
| --- | --- | --- |
| model over its cap | `%1$s is larger than the %2$d MiB limit.` (`pack_error_model_too_large`) | MiB |
| any other member over its cap | `%1$s is larger than the %2$d KiB limit.` (`pack_error_member_too_large`) | KiB |
| **everything the pack unpacks to over the total budget** | same KiB sentence, subject `"ZIP"`, number `64 * 1024` | KiB ← mismatch |

So a pack whose *extracted* contents crossed the 64 MiB budget produced

> ZIP is larger than the 65536 KiB limit.

## What actually happened

The extractor bounds each member at `min(its own cap, what is left of the budget)`:

```kotlin
val remaining = 64L * 1024 * 1024 - extractedBytes   // the zip-bomb budget, an inline literal
val cap = minOf(memberCap, remaining)
...
cap < memberCap -> PackImportFailure.MemberTooLarge("ZIP", 64 * 1024)
```

Three things were wrong on that last line:

1. **Enforced value ≠ reported value.** The number `64 * 1024` is the *byte* count of the 64 KiB
   manifest/NOTICE cap two lines above (`MANIFEST_FILE, NOTICE_FILE -> 64L * 1024`), pushed into a
   parameter that renders as **KiB**. It is not read from the 64 MiB budget it claims to report, so
   it cannot follow it: change the budget and the sentence keeps printing `65536`.
2. **It was only accidentally right.** 64 MiB *is* 65536 KiB, so `65536 KiB` happens to equal the
   real budget — a coincidence of 64 × 1024 and 64 × 1024 × 1024. Two unrelated conversions
   cancelling is not a unit, it is a trap.
3. **Wrong thing blamed.** The refusal fires when the *extracted* total reaches the budget — a
   highly compressible pack well under 64 MiB can trip it, and no single member is necessarily over
   any limit. Telling the user "ZIP is larger than the … limit" points at the archive's own size,
   which is not the quantity enforced.

Numbers the user can check were therefore off by 1024× in the string's stated unit and attributed
to the wrong subject, in an error dialog they have no way to see past.

## What changed

`langpack/LanguagePackManager.kt`

* `MAX_TOTAL_EXTRACT_BYTES = 64L * 1024 * 1024` — the budget now has exactly one definition, and the
  per-member `remaining` allowance is computed from it instead of from an inline literal.
* `MAX_TOTAL_EXTRACT_MIB` — the same budget in the unit the sentence prints.
* The budget arm reports `PackImportFailure.ExtractedTooLarge(MAX_TOTAL_EXTRACT_MIB)`.

`PackImportFailure.kt`

* New `ExtractedTooLarge(limitMiB)`; it renders the generic, already-translated MiB sentence
  (`pack_error_model_too_large`) with the pack as subject, so the user now reads

  > ZIP is larger than the 64 MiB limit.

  and the number is derived from the budget being enforced. Reusing that sentence deliberately
  avoids a new `pack_error_*` key: `IoFailureLocalizationTest` requires every such key to exist in
  all 22 locales, and inventing one would either need 22 hand-written translations or push English
  text into locales that are fully translated today. The sentence is generic (`"%1$s is larger than
  the %2$d MiB limit."`), so only its subject changes.
* The two per-member arms are untouched — they already divide by 1024 (member caps are KiB) and by
  1 MiB (the model cap), and `dictionary.bin` still renders `16384 KiB`.

## Guard

`src/test/kotlin/tribixbite/cleverkeys/LanguagePackBudgetCopyTest.kt` (registered in `build.gradle`)

* the budget refusal renders exactly `ZIP is larger than the 64 MiB limit.`;
* `MAX_TOTAL_EXTRACT_BYTES == 64 MiB` and `MAX_TOTAL_EXTRACT_MIB == 64`, and the budget in KiB is
  pinned at 65536 — the number the old copy printed, kept as documentation of the coincidence;
* the budget is no longer reported through `MemberTooLarge("ZIP", …)`, and the extractor names
  `ExtractedTooLarge(MAX_TOTAL_EXTRACT_MIB)`;
* **every** `MemberTooLarge(...)` call site in the extractor must pass a converted limit
  (`/ 1024`) and may not pass a byte literal (`*`) — this is the arm that regresses silently,
  because a plausible-looking `64 * 1024` compiles;
* the 64 MiB literal appears exactly once (its declaration) and `remaining` is derived from the
  constant;
* the member and model sentences still render KiB and MiB respectively.

The existing end-to-end row
`langpack/LanguagePackImportTest.aggregateArchiveCapRejectsIndividuallyAllowedMembers` (five 16 MiB
members, each under its own cap, 80 MiB unpacked) pinned the old
`MemberTooLarge("ZIP", 64 * 1024)` value and was updated to expect
`ExtractedTooLarge(LanguagePackManager.MAX_TOTAL_EXTRACT_MIB)`; its scenario — individually
allowed members rejected by the aggregate budget — is unchanged.

## Dev note

When a limit is both enforced and quoted, quote it through one constant in the unit the string
names. A `Long` byte budget does not become KiB by being small enough, and a literal that happens to
equal another unit's value will pass review forever.

## Verification

Offline typecheck (`scripts/ci/offline/typecheck.sh setup && --tests`) reports only the expected
"unresolved reference 'Test' / 'junit'" noise for the new file and no diagnostics in
`LanguagePackManager.kt` or `PackImportFailure.kt`; CI (Build APK, Emulator smoke, full unit-test
suite) is the compile proof.
