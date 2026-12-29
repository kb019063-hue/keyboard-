# Dictionary rebuild check, and the eval docs the code cites (R45, 2026-12-22)

R44 said the shipped dictionary could not be regenerated, and that no tool in the repo writes its
format. Both claims were wrong. This round re-checked them and records what was found. Nothing in
the repo's data or code changed; the check wrote only to `/tmp`.

## 1. The shipped dictionary's build path

- `src/main/assets/dictionaries/en_enhanced.bin` is **CKDT v2**.
- It is produced by `scripts/build_wordlist.py`. That script writes `en_enhanced.json`, then runs
  `scripts/build_dictionary.py` with `--use-wordfreq`, then verifies the CKDT magic, version and
  word set against the source list.
- The R44 check used the wrong script, `scripts/generate_binary_dict.py`. It writes the legacy
  `DICT` v1 format, which is not what ships.

## 2. Rebuild check (in `/tmp`)

`build_dictionary.py --lang en` on the shipped `en_enhanced.json` (98,181 entries):

| check | result |
|---|---|
| file size | 2,491,110 bytes, same as shipped |
| word set | identical: 98,181 words, same order, none added or missing |
| bytes | differ in the per-word trailing byte (98,180 of 98,181), which is the frequency rank |

The check fed the JSON's scaled values (128–255) as frequencies. The production build uses
wordfreq, so this check does not reproduce the production ranks. The byte difference therefore shows
that the ranks depend on the frequency source. It does not show that the pipeline is wrong.

**Consequence.** A rebuild keeps the words and changes every word's rank, which moves ranking across
the whole dictionary. The 13 misspellings and 4 joined forms in the tables are handled before the
dictionary is consulted (R39), so rebuilding is not needed to fix them.

**Decision needed:** whether to rebuild from wordfreq (and which version), and whether those 17
forms belong in the word list at all.

## 3. Found while checking: 53 cited docs are not in this checkout

The source and scripts cite 71 distinct `docs/*.md` paths. **53 of them do not exist in this
checkout.** That includes all of `docs/eval/` (17 paths) and `docs/audit/`, `docs/plans/`,
`docs/specs/architectural-decisions.md`, `docs/ARCHITECTURE_MASTER.md`, `docs/RELEASE_RECORD.md` and
`docs/TABLE_OF_CONTENTS.md`.

What this touches:

- The tuning rationale in `src/main/kotlin/.../autocorrect/AutocorrectTuning.kt` and
  `ChannelRanking.kt` (the short-word deletion scope, the edit weights, the Hebrew-only gate, rounds
  2–5) is cited to `docs/eval/2026-10-18-channel-autocorrect-ranking.md`. That file is missing.
- `ChannelRankingEval.kt` (the eval test) and `AutocorrectTuningSliders.kt` cite the same file.
- The Arabic TODO in `ChannelRanking.kt` is gated on that same missing evaluation (R44).

`.gitignore` does not exclude these paths. This is a shallow clone (`git rev-parse
--is-shallow-repository` returns `true`), so history cannot show whether they were ever committed or
were removed. **Not established:** whether the files exist elsewhere, or were never written.

**Decision needed:** where the eval and audit docs live, or whether the citations should be
corrected to point at what exists. Without them, the reasoning behind the shipped tuning cannot be
checked from this repo.
