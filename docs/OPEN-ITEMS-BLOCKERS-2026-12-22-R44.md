# Two open items, and why neither ships as code yet (R44, 2026-12-22)

> **Correction (R45, 2026-12-22).** Section 2 below was wrong. It said no tool in the repo writes
> the shipped CKDT format, and it used the wrong script. The production pipeline is
> `scripts/build_wordlist.py`, which calls `scripts/build_dictionary.py` and writes CKDT v2 with its
> own verification. The legacy `scripts/generate_binary_dict.py` writes the `DICT` format, which is
> not what ships. The corrected findings are in section 2 and in
> [`DICTIONARY-REBUILD-CHECK-2026-12-22-R45.md`](DICTIONARY-REBUILD-CHECK-2026-12-22-R45.md).


Both items were the remaining candidates after R43. Checking them found a blocker for each, so
this round records the findings rather than changing code.

## 1. Arabic one-letter attached prefixes (`autocorrect/ChannelRanking.kt`, `shortDeletion`)

The TODO says Arabic has the same attached one-letter prefixes as Hebrew (و ب ل ف) and that the
short-word deletion scope may be extended **"only after an Arabic evaluation exists (eval doc §11)"**.

Checked:
- The eval doc the TODO points to, `docs/eval/2026-10-18-channel-autocorrect-ranking.md`, is **not
  in the repository** (there is no `docs/eval/` directory).
- No document in `docs/` records an Arabic evaluation.

So the condition the TODO sets for the change does not hold. Extending the scope now would ship the
behaviour the code itself says must wait for evidence. **Blocked on an Arabic evaluation.**

## 2. Dictionary regeneration (corrected in R45)

The shipped `src/main/assets/dictionaries/en_enhanced.bin` is CKDT v2. It is produced by
`scripts/build_wordlist.py` (which writes `en_enhanced.json` and then calls
`scripts/build_dictionary.py`, with `--use-wordfreq`), and that script verifies the word set against
the source list. The legacy `scripts/generate_binary_dict.py` writes `DICT` v1 and is not the
shipped path.

Checked in R45 (in `/tmp`, nothing in the repo changed):

| check | result |
|---|---|
| word set, rebuilt from `en_enhanced.json` by `build_dictionary.py` vs shipped | identical: 98,181 words, same order, none added or missing |
| bytes | differ: one trailing byte per word (98,180 of 98,181), which is the frequency rank |
| cause of the byte difference | not established. This check fed the JSON's scaled values (128–255) as frequencies, while the production build uses wordfreq. So this shows the rank bytes depend on the frequency source, not that the pipeline is wrong |

Consequence: a rebuild reproduces the words but **changes every word's rank**, which moves ranking
across the whole dictionary. That is a behaviour change to the shipped language data, not a targeted
addition of the 13 misspellings and 4 joined forms. Those words are already handled by the tables
(`KnownMisspellings`, `SplitCorrections`) before the dictionary is consulted (R39). Whether they
should also be in the dictionary is a product question, not a build step.

**Blocked on an owner decision:** whether to rebuild the shipped dictionary from wordfreq (and which
wordfreq version), and whether the 13 + 4 forms belong in the word list at all.

Do not run `build_wordlist.py` as a fix for the table entries: it overwrites the shipped
`en_enhanced.json` and `en_enhanced.bin`.

## Decision needed

1. Who owns the CKDT build for `en_enhanced.bin`, and is there a tool in the repo that writes it?
2. Is an Arabic evaluation wanted before the prefix change, and if so, who writes it?
