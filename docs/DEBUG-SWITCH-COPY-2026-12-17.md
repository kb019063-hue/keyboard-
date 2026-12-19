# "Debug Information" promised performance metrics; it writes two log lines

Audit item 27 · 2026-12-17 · branch `arena/1085ebda-keyboard`

## What the user was told

Settings → Advanced, a switch titled **Debug Information**, described — in all 22 locales — as

| locale | description |
| --- | --- |
| en | Show detailed logging and **performance metrics** |
| de | Detaillierte Protokollierung und **Leistungsmetriken** anzeigen |
| fr | Afficher la journalisation détaillée et les **métriques de performance** |
| ru | Показывать подробное журналирование и **метрики производительности** |
| ja | 詳細なログと**パフォーマンス指標**を表示します |
| … | (same claim, 22 files) |

Directly below it sits a second switch, **Swipe Debug Log** — "Real-time pipeline analysis for
swipe gestures (requires logcat)" — and, when that is on, a third, **Detailed Logging** — "Include
verbose trace information". So "detailed logging" already had its own, more specific switch, and the
Debug Information switch was advertising a second capability: metrics.

## What the switch actually does

`saveSetting("debug_enabled", …)` → `SettingsPersistence` → `Logs.setDebugEnabled`, which installs a
`LogPrinter(Log.DEBUG, "tribixbite.cleverkeys")`. The whole production surface behind that flag is
two call sites:

| call site | what is printed |
| --- | --- |
| `CleverKeysService.kt:963` → `Logs.debug_startup_input_view` | the `EditorInfo` dump, its extras, `swapEnterActionKey`, `actionLabel` |
| `Config.kt:2367` → `Logs.debug_config_migration` | `Migrating config version from N to M` |

`Logs.debug(String)` and `Logs.trace()` have **no** production callers. Nothing measures, aggregates,
averages or displays anything: the app's only performance machinery is

* `PerformanceProfiler`, gated on `BuildConfig.DEBUG` — a build-type constant this pref cannot
  influence, and compiled out of release builds, and
* the user-facing **Performance Metrics** feature, which is its own opt-in
  (`privacy_collect_performance`, Settings → Privacy) with its own screen
  (`privacy_performance_metrics_title`, `settings_perf_stats_title`, `SwipePerformanceStats`).

A user who wanted performance figures therefore flipped a switch that produces nothing they can see,
in any language, while the feature they were looking for sat under a different heading with a
different consent model. "Detailed logging" was also over-claimed: there is no detail level here —
that lives behind the swipe-debug switch's own **Detailed Logging** toggle.

## What changed

`settings_debug_desc`, rewritten in **all 22 locales** (the claim was localized everywhere, so the
correction had to be too). English:

> Write extra diagnostic details (startup editor state, config migration) to the system log for bug reports

The sentence now names the log, the two things that land in it, and the reason (bug reports). It
says nothing about metrics, detail levels or anything the switch does not do. The title ("Debug
Information") and the neighbouring Swipe Debug Log / Detailed Logging switches are unchanged — those
describe their own behaviour accurately.

## Guard

`src/test/kotlin/tribixbite/cleverkeys/DebugSwitchCopyTest.kt` (registered in `build.gradle`)

* English sentence names the system log and the bug-report purpose, and contains no
  `performance`/`metric`;
* **no** locale still contains that locale's old metrics claim (per-locale table, e.g.
  `Leistungsmetriken`, `métriques de performance`, `パフォーマンス指標`, `性能指标`), and no locale
  is left as the English sentence;
* every locale names a system log in its own language (per-locale table), and the set of pinned
  locales equals the set of `res/values*` directories that ship — a new locale fails here until its
  sentence is added;
* the wiring the sentence rests on: `"debug_enabled"` still reaches `Logs.setDebugEnabled`, and the
  **entire** production set of `Logs.debug*` call sites is exactly the two listed above — add or
  remove one and the description has to be reworded with it;
* `PerformanceProfiler.kt`, `SwipePerformanceStats.kt` and `PrivacyManager.kt` must not read
  `debug_enabled`/`debugEnabled`;
* the profiler stays a `BuildConfig.DEBUG` gate, and the real metrics stay behind
  `privacy_collect_performance` with their own title and stats screen.

## Dev note

A "debug" switch is where copy rots fastest, because nobody can see what it did. If the description
enumerates behaviour ("startup editor state, config migration"), pin those exact call sites in a test
— otherwise the sentence outlives the code silently, in 22 languages at once.

## Verification

`scripts/ci/offline/typecheck.sh setup && --tests`: only the expected unresolved
`Test`/`assert*`/`junit` noise for the new file. All 22 `strings.xml` files still parse
(`xml.etree`), with the French and Italian apostrophes escaped (`\'`) as the resource compiler
requires. CI (Build APK, Emulator smoke, full unit-test suite) is the compile proof.
