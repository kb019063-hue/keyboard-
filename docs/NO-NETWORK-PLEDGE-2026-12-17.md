# "Complete privacy (no network access)" — audit, 2026-12-17

**Claim audited:** the release headline *"Complete privacy (no network access)"* (v1.0.0 notes) and
the manifest's own 2026-11-04 rationale for the one network permission the app does declare.

**Verdict: the pledge holds; the guard for it did not run.** One test gap fixed, one stale
allowlist corrected. No production behaviour changed.

## What the artifact actually claims and does

| Claim | Evidence in the shipped tree |
| --- | --- |
| No network client in the app's code | 0 references to any of `java.net.URL`, `java.net.Socket`, `java.net.HttpURLConnection`, `openConnection(`, `okhttp3`, `retrofit2`, `java.net.DatagramSocket`, `javax.net.ssl`, `java.net.InetAddress` in `src/main/kotlin` (comments stripped before matching) |
| No network library on the classpath | no `com.squareup.okhttp3` / `com.squareup.retrofit2` / `com.android.volley` / `io.ktor` in `build.gradle`; the dependency list is AndroidX, Compose, `com.google.re2j`, Kotlin stdlib and coroutines |
| No permission that observes the network | no `ACCESS_NETWORK_STATE`, `ACCESS_WIFI_STATE`, `CHANGE_NETWORK_STATE`, `CHANGE_WIFI_STATE` |
| Five permissions, each justified in place | `VIBRATE` (haptics), `INTERNET` (recogniser, see below), `RECORD_AUDIO` (dictation capture), `READ_USER_DICTIONARY` (system personal dictionary), `SET_DEBUG_MODE` (self-defined signature permission, I-8) |
| The debug overlay grants nothing | `src/debug/AndroidManifest.xml` declares no `<uses-permission>` |

The one honest caveat, and it is written where a reader will find it: dictation audio leaves the
device only if the user's chosen speech recogniser is a cloud one. That is what `INTERNET` is for —
the recogniser service answers under the calling UID — not for a request this app makes.

## Finding 1 — the guard for the most user-visible claim never ran here

`ReleasePackagingDriftTest` is the only place that checked this pledge
(`manifestRequestsNoNetworkPermission`, `productionSourcesCallNoNetworkApi`). Its `@Before` calls
`UpstreamArtefacts.require(FASTLANE, FDROID_RECIPE)`, and this fork vendors neither `fastlane/` nor
`metadata/fdroid/tribixbite.cleverkeys.yml` — by design, as `UpstreamArtefacts` documents. So the
whole class is **skipped**, and with it the pledge.

The consequence is not cosmetic. `ConfigDefaultsTest`, `AutocorrectDefaultsDriftTest` and the other
always-on guards are why a behaviour change gets caught; a source-scan that never executes catches
nothing. Adding `import java.net.Socket` and a client to `src/main/kotlin`, or `ACCESS_NETWORK_STATE`
to the manifest, would have kept CI fully green.

## Finding 2 — the skipped check had also gone stale

Its allowlist still expected **three** permissions (`VIBRATE`, `READ_USER_DICTIONARY`,
`SET_DEBUG_MODE`). The manifest declares **five**: `INTERNET` and `RECORD_AUDIO` were added on
2026-11-04 with their rationale written into `AndroidManifest.xml`. The `FORBIDDEN_PERMISSIONS`
comment was updated that day to explain why `INTERNET` left that list, but the `containsExactly`
list was not. Had the upstream artefacts ever come back, the check would have failed on the owner's
own documented decision — the worst kind of red: one that invites deleting the check.

## Finding 3 — the settings UI denied a permission the app asks for

`multilang_packs_desc`, shown in the multi-language section, ended with *(no internet permission
needed)* — in the default strings and in **all 21 locale files**. True when it was written (the
manifest declared no `INTERNET`), false from 2026-11-04, and permanently in front of any user who
opens that screen. This is the kind of mismatch the audit exists to catch: not a code defect, but a
visible claim contradicted by the app's own manifest — and one that would be read as a broken
promise the moment anyone checked the permission list on the store page.

The claim is now what actually holds: packs are downloaded elsewhere, and *the keyboard never fetches
them itself*. All 22 files (`values/` plus 21 locales, including `zh-rCN`, which was missed by the
first sweep because it uses full-width parentheses) were corrected.

## Fix

- **`NetworkPledge`** (test source set) — the pledge as data: `ALLOWED_PERMISSIONS` with each reason
  recorded, `FORBIDDEN_PERMISSIONS` (connectivity-*observing*, still forbidden after `INTERNET` was
  allowed), `NETWORK_APIS`/`NETWORK_API_PATTERNS` (word-boundary-anchored so `java.net.URL` cannot
  match `java.net.URLDecoder`), `declaredPermissions(xml)` and `networkApiOffenders()`.
- **`NetworkPledgeTest`** — seven tests that run in this checkout, with no upstream artefacts required:
  the permission set is *exactly* the recorded one; nothing observes connectivity; the debug overlay
  adds none; production code calls no network API; no network client library is on the compile
  classpath; the recogniser rationale is still present where the manifest declares `INTERNET`
  (so someone cannot keep the permission and quietly delete the reason for it); and the
  language-pack row in every locale still describes the ZIP import path — the fact Finding 3 was
  about — without vetoing the word "Internet" itself.
- **`ReleasePackagingDriftTest`** now reads the shared data instead of private copies, so the
  skipped and the running check cannot disagree again. Three duplicated constants and two duplicated
  bodies removed.

## How the guard was verified

- Every assertion string was confirmed against the real files before the test was written: the
  permission set parses to exactly the five recorded names, the debug overlay parses to empty, the
  API scan finds zero hits in `src/main/kotlin`, `build.gradle` contains none of the four library
  coordinates, and `"speech recogniser"` occurs before the `INTERNET` declaration.
- Mutation check over a copy of the tree: a file containing `import java.net.Socket` plus
  `Socket("example.com", 80)` is reported (`src/…:1: java\.net\.Socket\b`), while a file using
  `URLDecoder.decode` — a pure string transform — is not. The guard fails closed on a real client and
  does not cry wolf on a false positive.

## Residual, stated plainly

A test can pin what the source *says*; it cannot prove the APK opens no socket at runtime. What it
can do — and now does, in every CI run rather than never — is make the pledge break loudly at the
one place a person would break it: adding a permission, adding a client library, or writing a
network call into `src/main/kotlin`, or writing "no internet permission needed" into copy while
the permission is declared.

## Owner clarification, same day

`INTERNET` is wanted and stays — it is there for the mic, and nothing in this audit asked for its
removal. The first version of the string guard was stricter than the decision: it failed on *any*
mention of the Internet in any string, which would also fail the honest sentence a future writer
might add ("internet access is used only for dictation"). It was relaxed the same day to pin the
user-visible fact instead of a word: the language-pack row describes the ZIP import path, and copy
is free to explain the permission.
