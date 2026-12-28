# A GIF pack could install with most of its GIFs unrenderable (2026-12-17)

Scope: GIF pack import. Follows #174 (`GIF-VACUUM-ON-REMOVE`).

## The defect

The importer already had two defences against a pack whose GIFs cannot be drawn:

- **ARC-038 / #149** rejects a pack that declares GIFs but ships **no** thumbnails —
  `hasImportableThumbnails(thumbsDir)`.
- **Audit E-11** rolls the import back when thumbnail or full-animation *copies fail* —
  `GifPackImportRollback.reasonFor(...)`.

Both are checks on a pack that is broken in one particular way, and the arithmetic one was missing.
`hasImportableThumbnails` asks "does this directory hold **at least one** `.webp` with a numeric id",
and `reasonFor` only ever saw `thumbnailsImported == 0` or `thumbnailsFailed > 0`. So:

> A pack declaring **100** GIFs and shipping **3** thumbnails passed every gate: 100 rows written to
> the database, three files copied with **no failures**, `reasonFor` returned null, the import
> returned `Success` — and the grid showed **97 blank tiles**, with nothing telling the user the pack
> was the problem.

That is exactly the symptom ARC-038 and E-11 exist to prevent, reached by *absence* rather than by a
failed copy. A truncated archive usually fails extraction outright, but a hand-built or rebuilt pack
(or one whose media members were dropped by a packaging bug) does not have to — and the import's own
comments already contemplate hand-built manifests.

## Fix

- New pure `GifPackCompleteness.missingThumbnails(declaredGifs, importableThumbnails)` — how many of
  the pack's declared GIFs would have no thumbnail behind them (0 when it declares nothing, so an
  absent optional `gif_count` still defers to the post-import rollback).
- `GifPackManager.countImportableThumbnails(dir, limit)` counts what the importer would actually
  copy (numeric-id `.webp`, flat or partitioned) and **stops at `limit`** — the gate's only question
  is coverage, and answering it must not walk a 130k-file directory. `hasImportableThumbnails` is now
  `countImportableThumbnails(dir, limit = 1) > 0`, so the zero-check and the count cannot disagree.
- Step 3b counts instead of testing "any": zero thumbnails keeps the ARC-038 refusal
  (`GifNoThumbnails`), and a shortfall refuses with the new
  `PackImportFailure.GifIncompletePack(missingGifs, declaredGifs)`, whose localized text
  (`gif_pack_error_incomplete_pack`) names both numbers: "This pack is incomplete: %1$d of its %2$d
  GIFs have no thumbnail…".
- The gate stays **pre-flight**: it runs before the duplicate check and before Step 5's
  replace-removal, so a refused pack never writes a row and never destroys an installed pack.

## Guard

- `GifPackCompletenessTest` (pure): coverage arithmetic — exact coverage, extra thumbnails, 3-of-100
  → 97, one short → refused, nothing shipped, nothing declared; plus drift that the gate uses the
  count and the policy, sits before `calculateExtractedSize`/the replace-removal, that the counter
  early-exits and that `hasImportableThumbnails` is expressed through it; and that the refusal
  renders the new string with both placeholders.
- `GifPackThumbnailValidationTest` (real directories): the count matches what the importer copies
  (numeric-id `.webp` only, both layouts), the count stops at the limit, and a short pack is refused
  while a complete one is not.
