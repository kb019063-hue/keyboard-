# Two open items, and why neither ships as code yet (R44, 2026-12-22)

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

## 2. `scripts/generate_binary_dict.py` for the 13 misspellings and 4 joined forms

The item was to run the generator so the shipped dictionary carries the table entries. Running it
on `src/main/assets/dictionaries/en_enhanced.json` and comparing with the shipped binary shows the
generator **cannot produce the shipped file's format**:

| file | magic | loader that reads it |
|---|---|---|
| `src/main/assets/dictionaries/en_enhanced.bin` (shipped, in Git) | `CKDT` (v2, carries language `en`) | `swipe/geometric/CkdtDictionaryReader.kt` |
| output of `generate_binary_dict.py` | `DICT` (v1, no language) | `BinaryDictionaryLoader.kt` (`MAGIC_V1`) |

The generator's output is 2,567,557 bytes against the shipped 2,491,110, and the bytes differ.
Replacing the shipped asset with the generator's output would therefore change the file's format
and the loader that reads it. This round did not parse the CKDT body, so the word-level difference
is not measured here. **Blocked on a decision about which format and tool build the shipped
dictionary.**

Do not run the generator into `src/main/assets/dictionaries/` as a fix for the table entries. The
tables (`KnownMisspellings`, `SplitCorrections`) already route those words without the dictionary,
which is why the item was never urgent.

## Decision needed

1. Who owns the CKDT build for `en_enhanced.bin`, and is there a tool in the repo that writes it?
2. Is an Arabic evaluation wanted before the prefix change, and if so, who writes it?
