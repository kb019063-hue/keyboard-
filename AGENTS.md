# AGENTS.md

Conventions for anyone — human or AI — changing this repository. Read this first; each item
below is here because it already cost someone a day.

## Before you touch CI

**Read [`docs/CI-STORAGE.md`](docs/CI-STORAGE.md).** The short version:

- **Actions artifacts and release assets are different stores.** The APK the owner installs is a
  *release asset* on the `dev-builds` tag. Artifacts are temporary per-run files. Deleting
  artifacts cannot break the app, and a full artifact quota cannot stop the release — but a
  failed upload step *scheduled before* the release step will, and did.
- **ABI splits triple every per-build byte.** Three APKs at ~31 MB are ~94 MB per build, and a
  private repo gets **500 MB** of artifact storage in total. A glob of
  `build/outputs/apk/debug/*.apk` uploads all three as one artifact. Always run the arithmetic in
  that doc before adding an upload.
- **Never upload per-push APK artifacts.** They duplicate the release.
- **Every `upload-artifact` is `continue-on-error: true`**, retention ≤ 7 days.
- **Report a test's verdict as an annotation before uploading evidence**, so a storage failure
  cannot change the verdict. Run logs are unreadable from the dev sandbox
  (`results-receiver.actions.githubusercontent.com` is unreachable); `api.github.com` annotations
  are the only channel that works.
- Deleting artifacts needs `actions: write`, which the Arena integration token lacks (403). Do not
  promise the owner that you have cleared it.

## Build and test

- **The dev sandbox cannot build.** No Android SDK, no Gradle distribution, no Maven Central.
  GitHub Actions is the compiler: push and read the run. Never claim a Kotlin change is correct
  because it "looks right"; say it is unverified until a green build says otherwise.
- **Nothing is done until the run is green, and you must say which run.** On 2026-11-11 a change
  that did not compile (unresolved names in three files) was merged to `main` 28 seconds after it
  was pushed and five seconds after its pull request was opened; its own build failed a minute
  later, and `main` stayed unbuildable until the merge was reverted
  ([`docs/BUG-HUNT-2026-11-11.md`](docs/BUG-HUNT-2026-11-11.md)). So: push, wait for **Build
  APK**, **Emulator smoke** and (on a pull request) **Full unit-test suite** on your head commit,
  and put their run ids and conclusions in your report. **Never merge a pull request whose checks
  have not finished.** If you cannot wait, say the change is UNVERIFIED and that it must not be
  merged yet. A changelog is not evidence either: that one listed two changes its diff did not
  contain.
- **Before pushing Kotlin, run `scripts/ci/offline/typecheck.sh`.** It runs the Kotlin
  compiler's front end over the base commit and over your tree and lists the errors only yours
  has — two minutes, no Gradle, everything it needs comes from PyPI and GitHub. It reproduces
  that day's breakage exactly, and it caught a redeclaration in the fix itself that a
  single-file check had passed. It cannot see AndroidX, Compose, Gson, `R` or `BuildConfig`, so
  a clean result is a reason to push, never a substitute for the run. Its README section says
  how to read the output.
- **Device tests run after the emulator smoke.** `scripts/ci/instrumented.sh` runs
  `LiveKeyboardInstrumentedTest` and ten older `src/androidTest` classes; any of them fails the
  job. Read the "Device tests" annotations. The other device test classes have never been run here.
- **CI runs the tests too.** `build-apk.yml` runs a ~65-class / ~770-test subset on every push;
  `.github/workflows/full-test-suite.yml` runs **all 413 classes / 4,650 tests** nightly, on
  demand, on every push to `main` and on every pull request that targets `main`. Both were green
  as of run 41374157846 (`4,650 run, 0 failed, 204 skipped`), so **a red run now means a real
  problem in this repository** — do not explain one away as "upstream drift". The 204 skips are
  22 classes that assert on artefacts this fork does not vendor; they report SKIPPED through
  `UpstreamArtefacts`, not failed and not passed.
- **Quote the notice, not the tick.** Until 2026-11-12 the full-suite check stayed green while
  tests failed: the step meant to fail the job could not
  ([`docs/TEST-PITFALLS.md`](docs/TEST-PITFALLS.md), CI trap 8). It is gated now
  (`scripts/ci/full-suite-verdict.sh`), and the habit stands: report
  `unit tests: N run, 0 failed` with the run id. When a run stalls or crawls instead of failing
  (it has happened twice), read its **`Test JVM`** notice (how much of the run the garbage
  collector took and how full the heap was) and its **`Long test run`** annotations (a thread
  dump of the test JVM taken while it was stuck) before guessing: CI trap 9. The first such
  notice found the suite at the edge of Gradle's default 512 MB, and at 1 GB it still reached
  82% at its fullest, which is why the whole-suite step passes `-PtestMaxHeap=2g`; when the
  notice comes back as a warning that says `NEARLY OUT OF ROOM`, deal with it then (CI trap
  5), not after the next run that does not finish.
- **When a test is red, read [`docs/TEST-PITFALLS.md`](docs/TEST-PITFALLS.md) before "fixing" it.**
  That file is the catalogue of the twelve ways tests in this repo have lied — entire classes
  passing with the feature switched off, assertions on a device path a stub cannot produce, source
  scans that cannot see a wrapped call. Most reds here have been the test, not the app; a few were
  the app, and telling them apart is the whole job.
- Python 3 is required at build time (`build.gradle` execs six stdlib-only generators). No pip.

## The installed build is the DEBUG variant

`build.gradle` gives debug `applicationIdSuffix ".debug"`, `minifyEnabled false`, and a stable
committed keystore so builds install as upgrades. That is the APK the owner actually uses, so
**debug-only costs are user-visible costs** — verbose logging used to be forced on here and made
typing feel slow. Keep `ENABLE_VERBOSE_LOGGING` opt-in (`LOCAL_BUILD=true`), and gate anything
per-frame or per-touch behind it.

Since 2026-11-12 that APK is **not debuggable** when CI builds it (`debuggable
debugBuildDebuggable`). ART runs a debuggable app without its optimised code, and the owner had
been typing on exactly that. Measured on the CI emulator, same commit, one sample each (run
43142217574): `onCreate` 271 ms against 742 ms, first picture 382 ms against 585 ms. What follows
from it:

- `adb shell run-as` does not reach the app's files, a debugger cannot attach, and
  `BuildConfig.DEBUG` is false in the installed app. Do not hang behaviour on `BuildConfig.DEBUG`.
- `LOCAL_BUILD=true` or `-PckDebuggable=true` builds the debuggable variant again. A commit whose
  message contains `[ab-debuggable]` makes the emulator smoke test build both and time both.
- applicationId, keystore and versionCode did not change: it installs over the old app and keeps
  its data.

The same goes for what a log line says. `R.bool.debug_logs` (the dump of each focused field's
`EditorInfo`) follows the same switch, and an ungated line must not carry what the user typed or
which app and field they are in ([`docs/BUG-HUNT-2026-11-11-PART-2.md`](docs/BUG-HUNT-2026-11-11-PART-2.md),
F2 and F8). `VerboseLogRatchetTest` holds the number of ungated lines; lower its ceiling when you
gate one.

A minified release APK is faster but has a different `applicationId`, so it cannot install over
the debug app — it arrives as a fresh app and loses settings, learned words and clipboard history
unless they are migrated through backup/restore.

## Measuring speed

"It feels slow" is answered with a number or not at all
([`docs/KEYBOARD-LATENCY-2026-11-12.md`](docs/KEYBOARD-LATENCY-2026-11-12.md)).

- `LatencyMeter` times the keyboard from inside: one `CKLatency` log line per process start and
  one per showing. Durations and counts only. Never put text, a word or an app's name in it.
- The emulator smoke test (section 6c) types a fixed sentence and ships those lines as `Latency`
  notices on the check run. **Compare counts between runs** (`sync=`, `strip=`, `resize=`,
  `install=`, `attach=`), **not durations**: one runner was three times slower than the next, and
  the emulator draws in software and keeps its test field in the keyboard's own process.
- The owner reads the same numbers on the phone: Settings, Information & Actions, "Keyboard
  speed" (tap refreshes, long-press copies). Its second line comes from `ProcessStartLog` and says
  how often the keyboard was set up from nothing and how often that followed a kill. Ask for that
  text before theorising about the phone.
- The phone is a Huawei with a 1080x2280 screen; its Android version is not recorded. Do not
  assume that anything needing Android 12 or later (window blur, for one) runs there, and do not
  assume the emulator's API 34 behaviour either.
- While a word is being typed, the app's text is not re-read after each letter
  (`TypedLetterEcho`, `CursorSyncPace`). Anything new that writes to the editor from
  `SuggestionHandler` must say so first (`noteNotATypedLetter()`), or a letter's caret report
  could be mistaken for it; `TypedLetterEchoTest` pins the existing ones.

## Layout files

- `loc <key>` in a layout is a **placement marker, not a printed label** ("Symbols prefixed with
  'loc ' are not visible on the keyboard"). `KeyboardData` records it as `Key.F_LOC`; the renderer
  must not draw it. Do not add `loc` corners expecting them to appear.
- Every shipped layout is validated by `tools/check_layout.py` during `preBuild` (so
  `assembleDebug` sees it). Duplicate key values are a hard build failure because
  `KeyboardData.getKeys()` keeps only one position per value; the checker's other findings
  stay advisory. Run it on a layout you edit.
- A `SystemLayout` preference entry resolves to the current subtype's `default_layout` in
  `res/xml/method.xml`. English subtypes, including `en-GB` and `en-GH`, name
  `latn_qwerty_us_gboard_style`. When no subtype resolves, `KeyboardComponentGraph` falls back
  to that same layout — not the dense `latn_qwerty_us`. `tools/check_layout.py` fails the build
  if that chain drifts. Changing the default means changing `method.xml` and that fallback
  together, not `LayoutsPreference.DEFAULT`.

## What the owner has already decided

Read [`docs/OWNER-DECISIONS.md`](docs/OWNER-DECISIONS.md) before "improving" the look. Short
version, do not revert:

- The target layout is the Gboard screenshot, not the dense October 23 CleverKeys photo.
  English defaults and the no-subtype fallback are `latn_qwerty_us_gboard_style`.
- The suggestion row keeps its full height ALWAYS (2026-11-13), so the keyboard's height never
  changes while typing; the row fills itself with the word being typed (dimmed) or `Swipe to type`.
  Do not reintroduce size-follows-occupancy. Strip: three suggestions. While suggestions show, the
  toolbar keeps its first and last buttons only (tools left, microphone right) — the owner asked for
  that by name, having rejected it on 2026-11-04 for a reason that no longer applies.
- The clipboard pane takes the keyboard's whole height and hides the keys, with a back arrow first
  in its header; a tap pastes and closes it, a hold opens the row's actions, a sideways swipe
  deletes. See `docs/KEYBOARD-UI-2026-11-13.md`.
- The owner rejected the purple default. `Defaults.THEME` is `gboard` — the Gboard-glass
  light/dark pair, since 2026-10-30; it replaced `harbor`, which stays the fallback id when a
  custom theme is deleted. The Harbor wardrobe (Harbor, Daybreak, Signal, Ember, Kiln) and purple
  remain selectable; none of them is the default.
- The toolbar is seven buttons, mic last. Icon buttons are dead if the inner `ImageView` is
  clickable.
- The installable app is the debug APK on the rolling `dev-builds` release:
  `keyboard-arm64-v8a.apk` for a phone.

## Working from an agent sandbox

These bit a series of audits in this repository; each cost a round. They are about the tooling around
the code, not the code — read them before your first push.

**Git**

- The checkout is **shallow**, and `origin/main` advances under you. `git merge origin/main` can then
  fail with *"refusing to merge unrelated histories"* — that is two disjoint shallow roots, not
  unrelated code. Fix it by deepening, and never by rewriting anything:
  `git fetch --deepen=300 origin main`, re-check `git merge-base HEAD origin/main`, then merge. Round
  75 hit exactly this after #190 landed mid-round.
- Merge `origin/main` **before** you push, and again **after** your pull request merges (other
  sessions push to `main` constantly), then re-run the typecheck on the merged tree. A green pull
  request that landed on a moved `main` is not the tree CI builds next.
- Only ever work on the branch the session names. If its status is `pr_merged`, no work is possible
  on it: say so.

**Pull requests**

- `gh pr create --body "…"` puts the body through the shell. Backticks in Markdown become command
  substitution (`EmojiGridView.onItemClick: command not found`) and the body is silently mangled from
  that point on. Write the body to a file from a quoted heredoc (`<<'PY'`), and patch it with
  `gh api -X PATCH repos/<owner>/<repo>/pulls/<n> -f body="$(cat file)"`. `gh pr edit --body-file`
  currently fails on this repository (GraphQL Projects deprecation).
- A merge or close is its own final command with an explicit number: `gh pr merge <n> --squash`
  (never `--auto`), with nothing piped or chained after it.
- A single `sleep` longer than ~900 s hits the tool timeout; `sleep 865 && gh pr checks <n>` is the
  pattern. Build ≈ 4 min, unit ≈ 6–10 min, smoke ≈ 12–14 min.
- Run logs are unreachable here (`gh run view --log-failed` and the artifact endpoints fail). Read
  failures from `gh api repos/<owner>/<repo>/check-runs/<job-id>/annotations`, and report a test's
  verdict as an annotation before uploading evidence.

**The offline typecheck**

- `scripts/ci/offline/typecheck.sh --tests` is the only compiler available locally; it diffs
  diagnostics against `origin/main`. `unresolved reference 'junit' / 'google' / 'Test' /
  'assertThat'` in a test file is expected — there is no test classpath. Anything else is real.
- Its `android-34.jar` stub is narrower than the platform: `android.graphics.TextPaint` does not
  exist, so annotate paints as `Paint`, and check that a class is in the stub before using it.
- JVM tests cannot run here: no `JAVA_HOME`, no Gradle, no Maven Central. CI is the test runner.
  Never call a test green because it reads correctly — say UNVERIFIED until a run says otherwise.

**Writing a guard test**

- Every `*Test` class must be registered or it never runs: `pureTestClasses` (subject imports no
  `android.*`) or `mockTestClasses`. Recount after adding one: declared must equal registered, with
  no dangling entries.
- A source-scan test reads sources through
  `File("src/main/kotlin/tribixbite/cleverkeys", "<pkg>/<File>.kt")` and assumes the **project root**
  is the CWD. Do not build paths out of `"../X.kt"` or `"./../X.kt"` — both resolve wrong, pass
  locally and fail in CI. That cost two rounds (#171, #178).
- Strip comment-only lines before asserting on code, or a KDoc sentence satisfies the assertion.
  `assertThat(string).contains(variable)` is ambiguous (CharSequence vs Char): pass a literal or a
  `substring`.
- A live view, `GridView`, `PopupWindow` or SQLite cannot be driven from a JVM test. Pin the wiring
  with a source scan and put the decision in a pure policy with its own test — that is why
  `GifVacuumPolicy`, `GifPackCompleteness`, `GifPackAnimationClaims`, `EmojiRecentsPolicy` and
  `GifPagingState` exist. Replaying the same assertions in Python against the real file catches most
  of what CI would.

**Repository traps**

- Resources live in `res/` at the repository root, not `src/main/res`. A new user-visible sentence
  needs **all 21** `res/values-*/strings.xml` translations with identical placeholders
  (`IoFailureLocalizationTest` enforces it).
- Package names do not follow directories uniformly. Every file under `emoji/` declares
  `package tribixbite.cleverkeys` (so its tests belong to `tribixbite.cleverkeys`), while `gif/`
  declares `package tribixbite.cleverkeys.gif`. Check the first line of a file before writing an
  import or registering its test — a new file in `gif/` placed in the parent package fails as
  `unresolved reference` at every use site, not at its own declaration.
- `build.gradle` is parsed and generated by hand-rolled Python: `]` inside an array body breaks the
  parser. Test-list entries are fully-qualified quoted names, and the list is grouped by comment, not
  sorted — add your line next to the group it belongs to. Python 3 is required at build time.

## Documentation

Design decisions live in `docs/`, numbered by phase (`PHASE2-*`, `PHASE3-*`, `PHASE4-*`). When
you ship something a doc describes, update the doc in the same commit; when you discover a
behaviour that a doc or code comment states wrongly, fix the statement rather than leaving a
comment that lies about what the code does.
