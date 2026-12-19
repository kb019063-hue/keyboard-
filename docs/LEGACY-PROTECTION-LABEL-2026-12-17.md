# The backup password's "legacy" label named an Android release the app cannot run on

Audit item 28 · 2026-12-17 · branch `arena/396a3343-keyboard`

## What the user was told

Settings → Backup & Restore → **Backup Password** shows a protection state, and so does the result
message after an export (`backup_protection_status` → "Password protection: %1$s"). One of the three
labels read, in all 22 locales:

| locale | label |
| --- | --- |
| en | Set — legacy app-private protection **(Android 5)**; exports are encrypted |
| de | Gesetzt — veralteter app-privater Schutz **(Android 5)**; Exporte sind verschlüsselt |
| fa | تنظیم‌شده — محافظت قدیمی در حافظهٔ خصوصی برنامه **(اندروید ۵)**؛ … |
| ja | 設定済み。旧方式のアプリ専用領域で保護され**（Android 5）**、… |
| … | (same parenthetical, 22 files) |

A parenthetical next to the word "protection", on a label about *this* device, reads as a statement
about the device: "your protection is Android 5 level".

## Why that cannot be true

`BackupPassphraseStore.setPassphrase` takes the legacy branch only when
`sdkInt < Build.VERSION_CODES.M` (API 23):

```kotlin
if (sdkInt >= Build.VERSION_CODES.M) { … wrapWithKeystore(…) … }   // fails closed on error
else { /* API 21/22 could not create the required Keystore AES-GCM key. Unreachable
          since minSdk 24 (ARC-113); retained as the explicit legacy state … */ }
```

* `build.gradle` declares **`minSdk 24`** (Android 7.0), so `sdkInt >= 23` on every device that can
  install the app — the branch is dead code for new writes, as its own comment says
  ("Unreachable since minSdk 24").
* The state is therefore only ever *read back*: a prefs file that already holds
  `backup_passphrase_ciphertext` without `backup_passphrase_wrapped="true"`, i.e. one written by a
  build old enough to have run below API 23.
* No settings import can manufacture it either — `backup_passphrase_ciphertext` and
  `backup_passphrase_iv` are in `SettingsValidation.INTERNAL_KEYS` ("NEVER exported: exporting the
  wrapped passphrase inside the settings backup it protects would be circular").

So the label was telling users on Android 10/12/14/15 which Android release *their protection level
was named after*, when the actual fact is about provenance: the stored secret predates the Keystore
wrapping, i.e. it came from an older version of the app.

## What changed

`backup_protection_state_legacy`, rewritten in **all 22 locales** (the parenthetical was translated
everywhere, so the correction had to be too). English:

> Set — legacy app-private protection from an older version; exports are encrypted

No version number, no platform name; the "exports are encrypted" half — which is true in both states
— is kept verbatim. The other two labels ("… protected by Android Keystore …", "Not set") are
unchanged and still describe themselves accurately.

## Guard

`src/test/kotlin/tribixbite/cleverkeys/LegacyProtectionCopyTest.kt` (registered in `build.gradle`)

* no locale's label names an Android release (`android\s*[0-9]`), and **no** locale's label contains
  a digit in any digit set (`0-9`, Persian `۰-۹`, Arabic-Indic `٠-٩`) — a version number cannot come
  back by translation;
* every locale states the provenance ("older version" in its own words, pinned per locale) and keeps
  the "exports are encrypted" promise (per-locale wording table, so a stale translation fails too);
* the pinned locale set must equal the shipped `res/values*` set;
* the reason the old claim was impossible is pinned at its source: `minSdk` parsed from
  `build.gradle` must be **≥ 23**, `BackupPassphraseStore` must still gate the Keystore path on
  `Build.VERSION_CODES.M` and keep the "since minSdk 24 (ARC-113)" note (matched with whitespace
  flattened — the comment is wrapped, so the phrase spans a `//`);
* `backup_passphrase_ciphertext` / `_iv` must stay in `INTERNAL_KEYS`, so a settings restore cannot
  produce an unwrapped passphrase on a modern device;
* the three states still read differently, and both "Set" labels keep promising encrypted exports.

## Dev note

A copy string that explains an internal mechanism ("Android 5 could not do X") ages into a lie the
moment `minSdk` moves. Describe what the *user's data* is — "from an older version" — not the
platform fact that produced it, and pin `minSdk` in a test next to the sentence.

## Verification

`scripts/ci/offline/typecheck.sh setup && --tests`: only the expected unresolved
`Test`/`assert*`/`junit` noise for the new file. All 22 `strings.xml` still parse; the French and
Italian apostrophes stay escaped (`\'`). CI (Build APK, Emulator smoke, full unit-test suite) is the
compile proof.
