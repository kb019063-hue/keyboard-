# The README's checkable claims — audit, 2026-12-17

**Scope:** the claims in `README.md` that a repository can verify about itself. Not the roadmap, not
APK size, not anything about upstream.

**Verdict: one wrong path, everything else held, and none of it was pinned by a test.**

## The defect

The build-time generator list mixed a `scripts/` prefix into the first entry and dropped it from the
rest, so the last entry named a file that is not where the README said:

> `build.gradle` shells out to `scripts/generate_binary_dict.py`, `generate_binary_contractions.py`,
> `generate_settings_search_index.py`, `generate_compose_bin.py`, `tools/check_layout.py` and
> **`normalize_apk.py`**

`normalize_apk.py` lives at `scripts/normalize_apk.py`, and `build.gradle` references it as
`file("${projectDir}/scripts/normalize_apk.py")`. A reader running `python3 normalize_apk.py` gets
"No such file". Every path is now spelled out in full.

## What held

| Claim | Checked against |
| --- | --- |
| Gradle 8.10.2 · AGP 8.8.2 · Kotlin 2.0.0 · compileSdk 34 · minSdk 24 · Java 11 target | `gradle-wrapper.properties`, the plugin block and the DSL lines in `build.gradle` |
| Six stdlib-only Python generators | all five other paths exist and are executed by `build.gradle` |
| Clipboard defaults table (`0`, `-1`, `512`, `count`, `5 MB`, pinned/todo `true`) | `Config.Defaults` |
| "no source file opens a socket" | zero matches for `Socket`/`DatagramSocket`/`ServerSocket`/`HttpURLConnection`/`okhttp`/`openConnection`/`InetAddress`/`WebSocket` under `src/main` |
| "Debug builds are signed with the committed `debug.keystore`" | the file is committed |
| `build-apk.yml` runs on every push; `full-test-suite.yml` is nightly, on `main` pushes and on PRs | the workflows' `on:` blocks |
| `copyScriptLatencyPacks` stages six `langpack-*.zip` from `scripts/dictionaries` | the Gradle task |
| ClearKeys-era resource names unchanged (`CleverKeysIMETheme`) | `res/values/styles.xml` |

Left deliberately unverified: "a ~65-class subset" and "those 22 classes report SKIPPED" — both are
approximations whose exact value depends on how Gradle expands the filters, and a test that hard-codes
them would create work without protecting anything a reader relies on. The README keeps the
approximation and the doc says so.

## Tests — `ReadmeClaimTest`

Six tests, each reading the source of truth and requiring the README to match it, so drift fails in
**both** directions:

- the toolchain line must state the versions the build files actually use (parsing `compileSdk`
  /`minSdk` from the DSL lines only — `build.gradle` also discusses `minSdk 21` in an ARC-113
  comment, which is exactly the kind of text a naive regex would believe);
- every generator must exist at the path the README gives it, and the bare `normalize_apk.py` must
  not come back;
- the clipboard table must match `Config.Defaults`, including the size limit that is named inside
  the limit-type row rather than getting its own;
- `src/main` must contain no socket or HTTP client, *and* the README must still make that promise;
- the committed `debug.keystore` must exist and stay mentioned;
- the two workflows must exist and keep the triggers the README describes.

Verified before writing: every regex against the real files, the exact README wrapping of the
no-socket sentence, and that `Config` really holds each tabled default.
