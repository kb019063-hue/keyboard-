# Gboard reference and difference map

**Public research as of 13 December 2026 (gap audit expanded 25 December 2026; updated 27 December 2026 with a practical usefulness ranking), compared with this repository's keyboard.**

> **Scope.** This document maps Gboard's current consumer-facing behaviour and contrasts it with
> **Mr. Brown's Keyboard** — the Android IME in this repository. It is a research reference, not a
> parity specification, a roadmap, or a verdict that one keyboard is better. Gboard changes
> frequently; version-specific statements are dated, and beta features are labelled as such.
>
> The 25 December 2026 update expands the inventory of features Gboard offers that this fork does
> not (editing tools, autofill panel, OCR, stylus/Morse/physical-keyboard modes, emoji/media
> features, and newer 2025–2026 toggles), and corrects a few repository-side details verified
> directly against `src/main/`.
>
> The 27 December 2026 update adds late-2026 Gboard findings (emoji fast-access row, emoji-size
> `+` half-steps & live preview, clipboard strip dismiss `×` button & formatted-vs-plain paste
> chips in beta teardowns, Rambler's beta voice-correction list, and slide-and-release layer keys),
> refreshes fork status through commit `fdd7a33` (PR #114–#147), and adds **§5.11**, which ranks
> *only* the Gboard differences that are genuinely useful and fit an offline-first keyboard.
>
> The comparison baseline is this repository, not the Gboard installation on the owner's phone.
> The owner's Gboard screenshots are useful visual references (see [`docs/OWNER-DECISIONS.md`](OWNER-DECISIONS.md)),
> but they are a snapshot of one version, not a specification of every Gboard build.

---

## 0. Executive summary

1. **The biggest difference is architectural, not cosmetic.** Gboard is a proprietary,
   cloud-connected Google product that spans Android, Android TV, Wear OS and (frozen) iOS. This
   fork is an offline-first, GPL-3.0 Android keyboard. Most of Gboard's distinctive features —
   search, translation, generative writing tools, sign-to-text — depend on Google services or on
   device-specific AI hardware. They are not simply "features the fork has not ported yet."

2. **Clipboard retention is the sharpest product difference.** Gboard keeps unpinned clipboard
   items for roughly one hour; pinned items persist indefinitely. This fork keeps clipboard history
   unlimited and non-expiring by default, with tags, to-dos, regex search, inline editing, media
   capture and export/import. Unlimited retention is a core product requirement here, documented
   as an owner decision rather than an oversight.

3. **Gboard's AI is not one thing.** Writing tools, Rambler voice cleanup and sign-to-text use
   different models and different execution paths. Some are on-device; some use Google's cloud or a
   secure cloud enclave; some are gated to particular phones. The accurate statement is
   "feature-specific and device-specific," not "all on-device" or "all cloud."

4. **Gboard's privacy posture is similarly mixed.** Google says ordinary typed content other than
   searches is not sent; searches, voice input and usage telemetry are. Federated learning is on by
   default; audio donations are optional; incognito mode is primarily context-triggered rather than
   a universal manual switch. This fork's typing path is local, its clipboard is local, and its
   incognito is an explicit user toggle — but its microphone still hands audio to whatever speech
   recogniser the device provides, which may itself be a cloud service.

5. **Gboard's clipboard is a short-term tray, not an archive.** It is organised around Recent and
   Pinned, with tap-to-paste, long-press actions, image clips and an optional screenshot toggle.
   It is not a searchable, taggable, exportable knowledge base. The fork's regex search, tags,
   to-dos and export/import are therefore genuine differentiators, not cosmetic extras.

6. **Gboard's visual system is broad but curated.** It offers preset colour/gradient/landscape
   themes, custom photo backgrounds, key-border toggles, adjustable height and emoji size. The
   fork has 43 predefined themes plus a DIY theme creator and a Gboard-glass default, but no
   background-image support — a known gap in [`docs/HELIBOARD-GAP-ANALYSIS.md`](HELIBOARD-GAP-ANALYSIS.md).
   The fork's Gboard-glass theme is an original interpretation of geometry and colour, not a copy
   of Gboard assets.

7. **Form factors overlap, but availability differs.** Both keyboards offer one-handed, split and
   floating modes. Gboard's split and floating modes are tied to device class and Android window
   behaviour; the fork exposes them as explicit user toggles. That makes the fork more consistent
   across devices, but it does not make the implementations equivalent.

8. **Gboard's genuine strengths are real.** Glide typing, predictive correction, multilingual
   typing, voice input, emoji/GIF search, translation, accessibility features and a fast release
   cadence are all substantial. The fork's niche is control: retention, local storage, manual
   privacy switches and open-source auditability. A fair comparison has to name both.

9. **Not every difference is a gap.** Gboard's bounded clipboard window, its cloud AI and its
   automatic incognito are Gboard's own product choices; the fork's unlimited retention, offline
   architecture and manual switches are equally deliberate. The useful question is not "which
   feature list is longer?" but "which user workflow does each keyboard optimise for?"

10. **Gboard's version history matters for comparison.** The repository's visual references are
    pinned to Gboard screenshots taken on 5 November 2026; the current Android build is in the
    18.8.x line (18.8.3 on 8 December 2026), and Gboard's interface has been moving toward
    Material 3 Expressive (Settings in 16.5, shortcuts page in 17.7, and 3D emoji on select
    Android 17 devices in December 2026). Pixel-level differences against an old screenshot are
    not necessarily regressions in either product.

11. **Beyond headline AI, Gboard's practical lead is in small everyday typing helpers.**
    The 25–27 December 2026 audits closed several high-profile gaps here — the Text Editing D-pad
    pane (PR #119), Shift-tap case cycling (PR #126), the 5–9/row emoji-size slider (PR #137),
    punctuation-triggered autocorrect (PR #142), and space-dropped word splitting (PR #147). What
    remains genuinely *useful* in daily typing (without abandoning offline privacy) is a shorter,
    actionable list: personal-dictionary text-expansion shortcuts (`SHORTCUT`), clipboard
    quick-paste chips in the suggestion strip (with dismiss `×` and formatted-vs-plain paste in
    Gboard 18.0/18.8 betas), auto-space after punctuation, an emoji fast-access row, curated inline
    emoji suggestions, auto-switch to letters after apostrophes, hide comma/period toggles,
    keyboard-managed Undo/Redo, sentence-level tap-to-undo autocorrect, and a system
    `SpellCheckerService`. See **§5.10** for the full map and **§5.11** for the practical priority
    ranking.

---

## 1. How this document was researched

This is a desk-research document. It draws on Google's own Gboard help pages, the Google Play
listing, Google product blogs, and independent reporting from Android-focused outlets. It does not
reverse-engineer the Gboard APK, inspect private Google services, or test the owner's account or
device. Where a behaviour is documented rather than observed, the text says so; beta builds and
device-gated features are labelled as such at the point where they appear.

A caveat applies to everything: **Gboard is a moving target.** Version numbers, settings names and
even the presence of a feature can change between releases. The document records the state observed
on 13 December 2026; it should not be read as a permanent contract.

The repository baseline is equally specific. The fork is at version `2.0.0` with a `-dev.<sha>`
suffix on CI builds (`build.gradle`); it is a GPL-3.0 derivative of CleverKeys with HeliBoard ports.
Its README describes the keyboard as offline: no source file opens a socket, and the only declared
network permission is `INTERNET`, used solely so the microphone key can hand audio to the device's
speech recogniser. That recogniser may be a cloud service; the README says so explicitly. This
matters for every privacy comparison below: "offline keyboard" does not mean "no network ever,"
and "Gboard" does not mean "everything is uploaded."

---

## 2. Gboard at a glance

### 2.1 What it is

Gboard is Google's virtual keyboard for Android and iOS. It first shipped on iOS in May 2016 and
on Android in December 2016, replacing the older Google Keyboard app on Android. It is proprietary
software, not open source, and is distributed through Google Play (and preinstalled on many
Android devices). Google Play currently reports more than 10 billion installs and a 4.5-star rating
from roughly 19 million reviews.

Gboard's historical reputation rests on glide typing, contextual prediction, Google integration
and a broad language footprint. Its current product surface is much wider: voice dictation,
handwriting, emoji and GIF search, translation, a clipboard, theme customisation, accessibility
features and, since 2025, Gemini-powered writing and voice features.

### 2.2 Platform versions

| Platform | Version observed | Date | Notes |
|---|---|---|---|
| Android phone/tablet | 18.8.3 (stable; 18.8.2 beta) | 8 Dec 2026 (beta 3 Dec 2026) | Version numbering moves quickly; Wikipedia's infobox still listed 18.6.7 on 19 Nov 2026 when this research began. |
| iOS / iPadOS | 2.3.19 | 2 May 2022 | Effectively frozen. Wikipedia labels the iOS version discontinued; the App Store listing remains and the app still installs, but it has not received Android's newer features. |

Separate builds also exist for Android TV and Wear OS. Their version numbers were not independently
verified for this snapshot; the platform claims in this document concern the phone/tablet build
unless stated otherwise.

The iOS situation is worth stating precisely because it is easy to misread. Gboard is not
"removed" from iOS; it is **not being maintained**. The last release was in May 2022, and the
feature set has remained largely unchanged since then. The Android app, by contrast, ships
regular stable updates and runs a public beta channel. A comparison of "Gboard on Android" and
"Gboard on iOS" is therefore a comparison of two products at different points in their lifecycles.

### 2.3 Licensing and distribution

Gboard is free, ad-free and proprietary. There is no premium tier and no source release. Its
behaviour can change without public notice, and its internals cannot be audited independently.
That is not a criticism by itself — most commercial keyboards are closed — but it is a structural
difference from a GPL-3.0 fork whose source, tests and decision records are inspectable.

Google Play's data-safety declaration for Gboard states that the app does not share data with
third parties, may collect audio, app activity and two other categories, encrypts data in transit,
and states that some data cannot be deleted. That declaration sits alongside Gboard's help pages,
which describe more granular controls. Both are relevant; neither reduces to a simple "private" or
"not private" label.

---

## 3. Feature map

### 3.1 Typing, prediction and correction

Gboard supports tap typing, glide typing (sliding a finger across letters), autocorrection,
next-word suggestions and multilingual typing. Users can enable several languages at once; Gboard
corrects and suggests across the enabled set rather than forcing a manual layout switch for every
sentence. A personal dictionary lets users add words and phrases; learned words can be deleted.

The keyboard also offers a number of layout conveniences: a persistent number row, long-press
symbol hints, gesture cursor control by sliding along the space bar, gesture deletion by sliding
left from the backspace key, and double-tap-on-space for a period. These are documented in the Play
listing and Gboard help, and they are the kinds of details that shape daily feel more than the
headline feature list.

Glide typing is not universal across languages; Gboard's help explicitly notes that not all
languages work with it. Handwriting is likewise language-dependent. Gboard's prediction engine is
proprietary; the fork's gesture recognition uses an open ONNX engine, which is a different
engineering lineage even if the user-facing gesture feels similar.

### 3.2 Voice input and handwriting

Voice typing is a first-class Gboard mode: tap the microphone, speak, and the transcript appears
in the field. Gboard supports punctuation commands and, on newer Pixel devices, an "advanced voice
typing" mode with richer commands and automatic punctuation. The privacy boundary here matters:
Google's documentation distinguishes ordinary on-device transcription from correction and editing
flows that are processed server-side. Those are separate paths, not one blanket claim, and the
distinction is worth preserving in any comparison with the fork's microphone hand-off.

That distinction is also where the fork can meet Gboard. Since 2026-12-17 this keyboard ships an
opt-in subset of the punctuation commands — "period", "comma", "question mark", "new line" and
their siblings become characters while dictating
([`DICTATION-SPOKEN-PUNCTUATION-2026-12-17.md`](DICTATION-SPOKEN-PUNCTUATION-2026-12-17.md)). It is
a fixed word list and a local string transform, off by default because "a period of rest" is a
sentence. The correction and rich-formatting commands stay out: those are the server-side paths
described above, not something a word list can reproduce.

Handwriting lets users write printed or cursive characters directly on the keyboard area; Gboard
predicts spaces and can accept a stylus or finger. It is not available in every language, and the
iOS build does not offer it. Handwriting is a useful accessibility and input-method feature, but it
is not the same as gesture typing: one is recognition of drawn characters, the other is path-based
word recognition.

### 3.3 AI and Gemini features

Gboard's AI surface has three distinct layers, and conflating them leads to bad comparisons.

**Writing tools.** Google's help lists seven transformations: Proofread, Rephrase, Professional,
Friendly, Emojify, Elaborate and Shorten. They are invoked from the keyboard toolbar or the overflow
menu, operate on the text already in the field, and can be undone. The official supported-device
list begins at Pixel 9 and Pixel 10 series and includes selected flagship models from Honor,
Motorola, OnePlus, OPPO, POCO, realme, vivo and Xiaomi. The supported-language set is narrower than
the device list and includes several English variants plus major European and East Asian languages;
it should not be read as "every language Gboard supports." The first load can take hours and requires
a stable connection. Google describes the processing as a
secure, isolated environment "on your device or in the cloud"; the page also says the input text is
not shared with Google or any app. That wording is deliberately careful: it is not a universal
on-device guarantee.

**Personalised suggestions.** A separate help page describes a Gemini Intelligence variant on
Pixel 11 devices. It adds a "Suggested" tab, smart replies and custom prompts, and can use the
current screen context and the user's typing history in supported messaging apps. That variant is
explicitly cloud-connected: Google describes processing through Private AI Compute, with screen
context taken at the time of use. This is a materially different data flow from the base writing
tools, and it is device-gated to Pixel 11.

**Rambler.** Rambler is a Gemini-powered voice-input mode that turns natural, messy speech into
clean, structured text: it removes filler words, repetitions and false starts, adds punctuation,
and supports spoken edits. Google's help lists Pixel 11 and Pixel 10 series (except Pixel 10a) as
supported. Full features need an internet connection; offline use retains basic cleanup and
punctuation but not the advanced rewriting. Google says the audio and text are temporarily processed
and not saved or stored. Rambler is best understood as a capture-then-clean-up workflow rather than a
streaming transcript: the user speaks a passage, then reviews and edits the cleaned result.

**Sign-to-text.** This is the newest and most accessibility-specific feature. Gboard can use the
front camera to translate American Sign Language into English text in real time, supporting
one-handed signing, two-handed signing and fingerspelling. It launched with the Pixel 11 series in
August 2026 and expanded in December 2026 to select Motorola, Samsung and Pixel phones running
Android 17 with Gemini Intelligence. The official Pixel help describes the camera flow, the
on-screen landmarks and the requirement to set the keyboard language to English (US) or English
(Canada); a 23 December 2026 check of Google's setup guide noted it names Pixel 11 and Pixel 10
series (explicitly excluding Pixel 10a) without yet listing specific Samsung or Motorola models.
Google says only 2D pose keypoints — not raw video — are sent to its servers for
translation; the video is not saved, and the pose data is not retained or used to train models.
The feature is explicitly not for emergencies or high-stakes medical/legal contexts, and Google
acknowledges accuracy limitations with rare signs and fast fingerspelling.

Two caveats follow. First, **availability is not universal**: the writing-tools list is finite,
and many mid-range or older phones will not see these features at all. Second, **the privacy story
is not binary**: sign-to-text sends pose coordinates to servers; Rambler temporarily processes
audio/text; personalised suggestions use cloud context. A claim that "Gboard's AI is on-device" is
too broad, and a claim that "Gboard's AI is all cloud" is also too broad.

### 3.4 Clipboard

Gboard's clipboard is a keyboard-embedded tray, not a system-wide clipboard manager. It is off by
default in many builds and must be enabled from the clipboard icon; once enabled, it collects text
and images copied while Gboard is the active keyboard. The panel is organised around a recent list and a pinned
section. Tapping an item pastes it; long-pressing exposes actions such as pin, delete and edit;
an edit icon allows bulk selection and deletion; swiping an item sideways deletes it. Images are
supported, and Gboard can optionally save recent screenshots into the clipboard.

The retention rule is the important part. Google's help says the clipboard clears its history
"shortly after" last use and that pinned text is exempt; independent testing and the November 2026
beta reporting put the default unpinned lifetime at about one hour. Pinned items remain until the
user removes them. In a beta build, Google added a "Keep clipboard history for" control with
seven choices — one, two, three, six, twelve, eighteen and twenty-four hours — plus a "Use
default" reset. A separate beta change adds a plain-text paste shortcut alongside the existing
formatted paste shortcut. Neither beta change should be read as a stable, universal feature yet.

The clipboard is local to the keyboard. There is no documented cross-device clipboard sync, no
export/import path, and no documented full-text search across the panel. Gboard's panel is a
short-term paste tray; the fork's is an archive with search, tags and portability. That difference
in purpose, not an omission, is why the fork's features are categorically different rather than
incremental polish.

### 3.5 Search, translation and media

Gboard's Android "Search" button no longer returns general web results. Web search inside the
keyboard was removed around 2020; the current button is an in-keyboard utility launcher for emoji,
stickers, GIFs and related media. This is a common source of stale comparisons: older articles and
even some current help pages still describe a Google Search button, but the current Android
behaviour is not a web search engine.

Translation is a separate feature. Gboard's Translate panel lets the user choose a source and
target language, type into a small panel, see a live preview with alternative phrasings, and then
insert the translation into the surrounding app. It translates what the user writes, not incoming
messages; reading the other side's message still requires a separate translation tool. The feature
is built on Google Translate's language coverage, not on a local dictionary.

Media and expression features include emoji search, GIF search, stickers and Emoji Kitchen
combinations. Gboard has also added custom stickers generated through Pixel Studio on Pixel 9 and
newer devices in selected languages and countries. These are content-surface features rather than
input-engine features; they depend on Google's media services and moderation pipeline.

### 3.6 Customisation

Gboard's visual customisation is broad but curated. Users can choose from preset colour schemes,
gradients and landscape images, or create a theme from their own photo. Key-border visibility is a
separate toggle; the keyboard height can be adjusted; emoji size can be changed; key sounds and
haptics are configurable. The theme gallery is a product surface in its own right, with downloadable
packs and a "My themes" area for user-created backgrounds.

The toolbar is also configurable. Gboard's overflow menu (the four-square icon) exposes additional
actions, and users can drag icons directly into the toolbar (up to five visible icons in current
builds). In Gboard 16.5 (Feb 2026) and 17.7 (Jul 2026), Google rolled out Material 3 Expressive
redesigns of Settings and the shortcuts page, replacing the vertical shortcut grid with
horizontally paging two-column rounded pills. The exact set varies by version and locale, but the
principle is consistent: the keyboard's chrome is meant to be rearranged directly on the keyboard.
The fork has a different model — seven toolbar commands by default, configurable up to 12 in
Settings (`ToolbarConfig.MAX_TOOLBAR_KEYS`) — without Gboard's in-keyboard drag-and-drop reorder
page.

### 3.7 Form factors

Gboard adapts to device class in several ways. One-handed mode shifts the keyboard to the left or
right on large phones. Split keyboards are aimed at foldables and tablets; Gboard can duplicate
some keys across the split, and the layout can be toggled from the toolbar. Floating keyboards are
aimed at large screens and landscape use; the keyboard can be dragged, resized and docked by
dragging it to the bottom edge. These modes are not guaranteed on every device; their availability
depends on screen size, Android version and the OEM's window-management behaviour.

Gboard also runs on Android TV and Wear OS, with separate builds and compact layouts. The TV build
supports input types suited to search fields, passwords and numbers; the Wear OS build offers a
watch-sized keyboard with glide typing, voice input and emoji. These are genuine platform
extensions, not just scaled versions of the phone UI.

### 3.8 Privacy, security and data flows

Gboard's privacy documentation is more granular than a single toggle. Google's help says:

- Searches are sent to Google to produce results.
- Usage statistics are sent to help Google understand feature usage.
- Voice input is sent to Google for transcription.
- Text typed outside searches — passwords, messages, ordinary fields — is not sent merely because
  Gboard is in use.
- Saved words are stored on the device and can be deleted; they are not sent.

On top of that, Gboard uses federated learning to improve typing and voice models. Google says
federated learning does not send the text itself; it sends learned updates, aggregated with updates
from other users, and the learning runs while the phone is charging, on Wi-Fi and not in use. The
feature is on by default and can be turned off. Separately, users may opt in to "audio donations":
short speech snippets are sent to Google to improve speech recognition, may be retained for a
limited period, and may be reviewed by human annotators. That donation is voluntary and separate
from ordinary dictation.

The Play data-safety declaration adds a coarser statement: audio, app activity and two other
categories may be collected; data is encrypted in transit; no third-party sharing is declared; and
some data cannot be deleted. Independent reporting has examined Gboard's telemetry and found that
metadata such as device information and usage patterns can be transmitted even when raw keystrokes
are not. The most accurate summary is not "Gboard records everything" and not "Gboard is private";
it is a set of documented, feature-specific data flows that the user can partially control.

**Incognito mode** is the feature most often misunderstood. Gboard's incognito behaviour is
primarily context-triggered: it activates in Chrome's incognito tabs and in text fields that an app
marks as private, suppresses learning and limits suggestions, and may disable voice typing in those
fields. Detailed guides describe it as automatic rather than as a single global switch in the
keyboard's settings; some third-party summaries simplify that into a toggle. It is not a data-erasure
tool: it prevents new learning in that context, but it does not wipe words already learned or encrypt
the user's traffic. The fork's incognito implementation is discussed in §5.4.

### 3.9 Editing, productivity, input modes and accessibility (added 25 December 2026)

Several of Gboard's most practically useful features sit outside its headline AI and clipboard
lists and were under-covered in the 13 December snapshot:

- **Dedicated Text Editing pane.** A toolbar/overflow button swaps the keyboard into a D-pad with
  character arrows, a central **Select** toggle, **Home/End** (start/end of text), **Cut, Copy,
  Paste**, and Backspace.
- **Keyboard-managed Undo and Redo (Gboard 15.0, March 2025).** Standalone toolbar shortcuts that
  maintain a temporary editing-session history across typing and deletions inside the active field
  (even surviving keyboard hide/show in the same field), independent of whether the host app
  implements `Ctrl+Z` / `Ctrl+Y`.
- **Tap-to-undo auto-corrections (October 2025).** After a sentence is typed, Gboard highlights
  words it auto-corrected; tapping a highlighted word later surfaces the original string for
  one-tap reversion — distinct from the immediate backspace-to-undo toggle.
- **Shift-key case cycling.** Selecting text and tapping Shift repeatedly cycles through
  lowercase, Title Case and UPPERCASE (reported to require Glide typing enabled).
- **Personal dictionary text-expansion shortcuts.** Adding a phrase paired with a short trigger
  (e.g. `@@` → email address, `brb` → `Be right back!`) expands it from the suggestion strip.
  Android's `UserDictionary.Words.SHORTCUT` column underpins this.
- **Smart Compose & Smart Reply.** Whole-phrase/sentence inline grey completions in supported
  messaging apps (Messages, WhatsApp, Telegram, Slack, etc.), plus context-based quick replies.
- **Grammar check & system spell checker.** A dedicated grammar-check toggle in *Corrections &
  suggestions*, plus an Android `SpellCheckerService` that underlines misspelled words inside
  other apps.
- **Suggest Contacts & offensive-word filter.** Optional contact-name suggestions drawn from
  Google Contacts, and a *Don't suggest offensive words* toggle (plus a separate *Block offensive
  words* switch for voice typing).
- **Smart Edit voice commands (Pixel 10+, 2025).** Spoken editing inside voice typing such as
  *"Change dog to cat"*, *"Make it shorter"*, or *"Rephrase this"*.
- **Voice Toolbar (March 2025).** A minimise button shrinks the entire keyboard into a movable
  pill-shaped bar during dictation so more of the app stays visible, with mic, backspace,
  expand-keyboard and command suggestions.
- **Autofill with Google browser (August 2025, Play services 25.30+).** Beyond Android's passive
  inline autofill chips, a toolbar shortcut opens a dedicated in-keyboard panel to browse saved
  **Passwords** and **Payment methods** even when an app's form fails to trigger autofill.
- **Proactive Assistance (August 2026, Pixel 11).** The renamed successor to Magic Cue surfaces
  contextual chips in the suggestion strip (flight status, Maps listings, Calendar availability,
  and copy-free address suggestions from recently viewed Maps listings).
- **Scan Text — OCR (February 2024).** Opens a camera viewfinder occupying the lower half of the
  screen, highlights detected text, and lets the user tap/select snippets straight into any field.
- **Stylus handwriting — "Write in text fields" (Android 14+, December 2023).** Lets stylus users
  (Pixel Tablet, Galaxy Tab/Fold/Ultra S Pen, etc.) write directly onto any text box rather than
  only inside the keyboard area, with editing gestures: scratch out to delete, circle to select,
  caret to insert, vertical line to join/split, and down-left to add a new line, plus a movable
  floating mini-toolbar.
- **Morse Code input (since 2018).** Built for switch-access typing (in collaboration with Tania
  Finlayson), offering large dot/dash areas and configurable character/word timeouts and key
  repeat.
- **Physical keyboard toolbar.** When a hardware/Bluetooth keyboard is attached, Gboard collapses
  to a compact strip with text/emoji suggestions (`Alt+1/2/3` to accept), voice input and an
  overflow menu; on tablets it can dock horizontally or vertically along screen edges.
- **Interactive Resize & thumb-reach reposition.** A toolbar *Resize* frame lets users drag the top
  edge to adjust height or drag the move handle upward to lift the whole keyboard above the bottom
  edge, with a one-tap reset.
- **2025–2026 appearance & shortcut controls.**
  - **Keyboard Font size (Gboard 16.0, October 2025):** independent scale from 85% to 200% (Match
    System default), also scaling toolbar icons.
  - **Hide comma and period keys (Gboard 16.0+, October 2025):** separate toggles for a cleaner
    bottom row and wider spacebar.
  - **Flick keys to enter symbols (Gboard 16.2, October 2025):** optional flick-down on top-row
    letters (`Q`–`P`) for `1`–`0` with configurable sensitivity (off by default).
  - **Auto-switch after apostrophes (Gboard 16.7, February 2026):** returns from `?123` to letters
    automatically after typing an apostrophe (on by default).
  - **Emoji size / row density (beta 18.0.3, August 2026):** slider controlling 5 to 9 emoji per row
    (with half-step `+` sizes) and a live preview.
  - **Inline emoji suggestions & emoji stickers:** emoji chips appear directly in the suggestion
    strip while typing words (e.g. *coffee* → ☕), alongside Emoji Kitchen mashups and redesigned
    **3D emoji** on select Android 17 phones (December 2026 Android Drop).
  - **Clipboard quick-paste chips:** recently copied text, images and screenshots appear directly
    as pill-shaped chips in the suggestion bar for one-tap pasting without opening the clipboard
    panel.
  - **Auto-space after punctuation:** option in *Shortcuts* to insert a trailing space after
    sentence/clause punctuation automatically.
  - **More Settings polish:** M3 Expressive reorganisation of *Preferences* and *Corrections &
    suggestions* (August 2025) and *Settings* (16.5, February 2026), and pill-shaped suggestion
    containers (15.8.4, August 2025).

---

## 4. A short timeline

| Period | Development | Why it matters |
|---|---|---|
| 2016 | Gboard launches on iOS (May) and Android (December), replacing Google Keyboard on Android. | Establishes the cross-platform product identity. |
| 2017 | Glide typing, hand-drawn emoji recognition and next-phrase prediction arrive on Android. | The core "type faster" promise becomes Gboard's signature. |
| 2019 | Offline voice recognition is added. | Voice input begins to separate from always-on connectivity, though many flows still use Google's cloud. |
| 2020 | Emoji Kitchen launches. | Gboard becomes not only an input method but a content-creation surface. |
| 2021 | Grammar correction arrives, initially on Pixel 6 devices. | Correction moves from simple autocorrect toward context-aware rewriting. |
| 2023 | Gemini Nano powers on-device smart replies in selected messaging contexts. | The first widely discussed on-device generative feature; availability is device-gated. |
| 2025 | Gboard writing tools (Proofread, Rephrase, tone and length transformations) ship broadly on supported devices. | Rewriting becomes a first-class keyboard action rather than a separate app. |
| 2026 | Rambler voice cleanup, sign-to-text, a 24-hour clipboard beta, emoji-size controls and Material 3 Expressive interface updates appear. | Gboard's current identity is a multimodal, AI-assisted, accessibility-oriented keyboard — not just a swipe-typing utility. |

The timeline also explains why comparisons go stale. A 2021 article about Gboard's "no clipboard
search" or "no AI" may be accurate for its moment and wrong today. The repository's own visual
references are dated 5 November 2026, while the current build is in the 18.8.x line; a screenshot
comparison is a snapshot, not a live parity test.

---

## 5. Where Gboard and this fork diverge

The sections below focus on the differences that affect product decisions; behaviours the two
keyboards share — glide typing, gesture cursor and gesture deletion, key feedback, one-handed mode
— are not repeated here. This is not a prioritised backlog. Several of the gaps are deliberate
consequences of the fork's offline, local-first design; closing them would require changing the
product's promises, not just porting code.

### 5.1 Architecture and trust boundary

**Gboard** is a cloud-connected Google service with a local input-method shell. Basic typing,
glide recognition and many predictions can run locally, but search, translation, voice
transcription, AI rewriting, sign-to-text and several media features depend on Google's servers or
on Google-provided models. The app is proprietary, so it cannot be audited; its privacy behaviour
is whatever Google documents and ships.

**This fork** is designed around local typing and local storage. Its README states that no source
file opens a socket and that the only declared network permission is `INTERNET`, used by the mic
key to hand audio to the device's speech recogniser. The recogniser may be cloud-based; the fork
does not control that choice. Otherwise, the keyboard's prediction, clipboard, themes and settings
are local. The fork is GPL-3.0, so the code is inspectable and the tests and decision records are
part of the repository.

The consequence is not "Gboard is invasive, the fork is pure." It is that the two products have
different centres of gravity. Gboard can offer services that a strictly offline keyboard cannot
without adding network code and a new privacy review. The fork can offer a stronger local-only
guarantee for typing, but it cannot match Gboard's cloud translation or generative features out of
the box.

### 5.2 Clipboard: retention, organisation and portability

This is the difference the repository's README leads with, and it is worth spelling out precisely.

| Dimension | Gboard | This fork |
|---|---|---|
| Default retention | About one hour for unpinned items; pinned items indefinitely | Unlimited count; never expires (`CLIPBOARD_HISTORY_LIMIT = 0`, `CLIPBOARD_HISTORY_DURATION = -1`) |
| Capacity | A recent list plus pinned items; no user-configurable unlimited mode | Unlimited by default, with a per-item size cap (512 KB by default) and optional count/size limits |
| Organisation | Recent and Pinned; long-press actions; bulk edit/delete | Pinned tab, to-do tab, tags, regex search, inline editing, multi-select bulk actions (add to Pinned/Todos, merge, clean, delete) |
| Paste only part of an item | Long-press offers the email address, phone number, number, address, date and time found in a clip | The same six kinds, offered in the held clip's sheet, detected locally (2026-12-17; [`CLIPBOARD-PARTIAL-PASTE-2026-12-17.md`](CLIPBOARD-PARTIAL-PASTE-2026-12-17.md)) |
| Media | Text and images; optional screenshot capture | Text and media capture; local storage |
| Export / portability | No documented export/import; local to the keyboard | Export/import supported |
| Sensitive data | Local storage; pinned items persist | Password-manager entries excluded by default; Android 13+ `IS_SENSITIVE` flag respected by default; both configurable |
| Cross-device | No documented clipboard sync | Local; no cloud sync |

Gboard's help documents the retention window but not its rationale; the practical effect is a
bounded tray whose contents age out on a timer. The fork's unlimited retention is stated in the
README as a deliberate response to the loss of older snippets, and it is the product's core
requirement: history should survive a busy day, a reboot or a long session rather than expire on
Gboard's schedule. The fork also lets users opt into count or size limits if they want a bound,
which makes the unlimited default a choice rather than a limitation.

The organisational difference is just as important. Gboard's panel is a short-term recent-items
tray with a pinned section. The fork's panel is a searchable, taggable workspace with to-dos and
inline editing. A regex search is not "more clipboard"; it is a different category of tool. Gboard's
documented model does not offer that layer, and the fork's export/import makes the history portable
in a way Gboard's does not.

One nuance: Gboard's November 2026 beta adds configurable retention up to 24 hours. That narrows the
gap in duration, but it does not change the shape of the product: 24 hours is still a bounded tray,
not an unlimited archive, and pinned items remain the only indefinite option.

### 5.3 AI: capability versus processing location

Gboard's AI features are genuinely capable, but they are not a single product promise. Writing
tools offer seven transformations; Rambler cleans up spoken language; sign-to-text converts ASL to
English; personalised suggestions use screen context and typing history. Some of this runs locally,
some in Google's cloud, and some in a secure cloud enclave. The official pages use different
language for each feature, and that variation is informative rather than accidental.

This fork has no comparable generative-AI layer. Its prediction and gesture engines are local; its
clipboard and settings are local; its architecture does not include a cloud model client. Adding a
Gboard-style writing panel would mean choosing an on-device model, a cloud provider, or both, and
then making a new privacy promise about text leaving the device. That is a product decision, not a
port. The fork's absence of these features is therefore not evidence that it is "behind" on the
same roadmap; it is evidence that it chose a different roadmap.

The comparison also cuts the other way. Gboard's AI is device-gated: the official writing-tools
list starts at Pixel 9 and includes selected flagship models, and personalised suggestions are
Pixel 11-only. A user on a mid-range phone may see none of it. The fork's core features are
available on any supported Android device (subject to OS version), which is a form of consistency
Gboard does not offer.

### 5.4 Privacy and incognito

Gboard's privacy controls are extensive but distributed: usage statistics, personalisation,
federated learning, audio donations, learned-word deletion and per-feature network behaviour. The
user can reduce data collection, but the defaults are not "off." Federated learning is on by
default; audio donations are opt-in; search and voice are inherently network features.

The fork's privacy story is simpler and more absolute for typing: no socket in the keyboard code,
local clipboard, local settings, no cloud model client. Its incognito mode is a manual toggle that
suspends learning, autocorrect, auto-capitalisation and clipboard history without rewriting the
underlying preferences. That is a different shape from Gboard's context-triggered incognito.

Gboard's incognito is not a lesser feature; it is optimised for a different moment. Activating
Chrome's private tab or a password field is a signal that the user wants no learning in that field,
and Gboard can respond automatically. The fork responds per field too, since 2026-08-06 and by
2026-12-17 for both signals: a field that sets `IME_FLAG_NO_PERSONALIZED_LEARNING` and a field whose
input type is a password or PIN (all four standard variations) both close the learning funnel —
`LearningGate.fieldAllowsPersonalizedLearning` folds them, and `SuggestionBar.isPasswordField`
delegates to the same type test, so the suggestion switch and the learning switch cannot disagree.
On top of that the manual switch suspends learning for a whole session, so a user who wants a
guarantee does not have to rely on the host app marking the field correctly. The manual switch is
easier to understand and audit; the automatic mode is harder to forget. Neither is a complete privacy boundary:
Gboard's mode does not erase existing data, and the fork's mode does not make the microphone offline if
the system recogniser is cloud-based.

The honest comparison is therefore not "Gboard collects, fork does not." It is: Gboard documents a
larger set of optional data flows and defaults some of them on; the fork removes the cloud model
client and makes the remaining local behaviour explicit. A user who needs the strongest local
guarantee will prefer the fork; a user who values Gboard's features and understands its controls may
find Gboard's posture acceptable.

### 5.5 Search and translation

Gboard's Android Search button is now an in-keyboard utility launcher, not a web search box. The
old "search Google from the keyboard" behaviour was removed around 2020; current coverage that
describes a G icon opening web results is describing the pre-removal product or a different
platform. This is a useful reminder that Gboard's feature set is not a stable historical baseline.

Translate is a separate, cloud-backed panel. It is genuinely useful for multilingual messaging,
but it translates outgoing text, not incoming messages, and it depends on Google Translate's
language coverage. It is not a local dictionary and not a substitute for a full translation app.
The fork has no equivalent; its offline architecture makes a cloud translation panel a deliberate
addition rather than a default. A local translation feature would need an on-device model and a
different privacy/performance trade-off.

### 5.6 Visual customisation and themes

Gboard's theme system is one of its most visible differentiators: a large gallery of presets,
custom photo backgrounds, key-border toggles, brightness adjustment and emoji-size controls. The
fork has 43 predefined themes plus a DIY theme creator, and its default is the owner-approved
"Gboard glass" pair — a custom interpretation of translucent tiles, gaps and colour, not a copy of
Google's assets. The fork also has dynamic colour and day/night support; the known visual gap is
background images, which the HeliBoard gap analysis lists as a missing capability.

The comparison is not simply "Gboard has more themes." Gboard's gallery is curated and
service-backed; the fork's themes are code-defined and owner-curated. Gboard's custom photo
background is a consumer feature; the fork's DIY theme creator is a power-user feature. The fork's
Gboard-glass default was chosen because the owner wanted the Gboard look, not because Gboard's
theme system is being cloned. That distinction matters for licensing and for the fork's identity.

Gboard's interface is also changing underneath the comparison. The 2026 Material 3 Expressive
updates to shortcuts and settings, and the newer suggestion treatments, are not necessarily
reflected in the owner's 5 November 2026 screenshots. A pixel-diff against an old screenshot is a
snapshot comparison, not a live parity test.

### 5.7 Form factors and input modes

Both keyboards offer one-handed, split and floating modes, but the implementation and availability
models differ. Gboard's split keyboard is associated with foldables and tablets; its floating
keyboard with large screens and landscape; its one-handed mode with large phones. The features are
integrated with Android's window management and may be hidden or unavailable on devices that do not
meet the size/orientation conditions.

The fork ships all three as explicit toggles, implemented in its own view hierarchy and window
handling. The split keyboard is part of its layout engine; the floating keyboard uses an IME window
with its own grip and resize behaviour. That gives the fork a more predictable user experience across
device classes, but it also means the fork has to own the edge cases (insets, rotation, multi-window)
rather than delegating them to the platform. Gboard's approach is arguably more deeply integrated with
Android; the fork's is arguably more consistent for users who want the same controls everywhere.

### 5.8 Platforms, languages and distribution

Gboard's platform breadth is real: Android phones and tablets, Android TV, Wear OS and a frozen iOS
app. Its language claim — 916 language varieties on Android — is also broad, though it is a count of
language varieties, not of UI localisations or of languages that receive every feature. Handwriting,
emoji search and GIF search are unavailable on Android Go devices; handwriting is not universal across
languages; AI features are limited to a subset of languages and devices.

The fork is Android-only. Its UI is localised in roughly two dozen locales (the HeliBoard gap
analysis cites 23), and it ships 89 XML keyboard layouts. Those numbers measure different things
from Gboard's 916 language varieties; a raw comparison would be misleading. The fork's layout set
is broad for a personal project, but it is not a claim of parity with Gboard's language matrix.
Distribution is also different: Gboard is on Google Play and preinstalled on many devices; the fork
is distributed as a rolling debug APK through GitHub releases, built by CI. The fork's version string
(`2.0.0-dev.<sha>`) is designed for traceability, not for store discovery.

### 5.9 Licensing, update cadence and accountability

Gboard is proprietary. Its updates arrive through Google Play, with a stable channel and a public
beta; the release cadence is fast and product-driven. Users cannot inspect the source, and changes
can land without a public changelog beyond store notes. That is the trade-off for a polished,
integrated product with a small download footprint.

The fork is GPL-3.0. Its source, tests, design notes and owner decisions are in the repository;
CI builds debug APKs for multiple ABIs; the release page is a rolling `dev-builds` tag. The update
cadence is tied to the project's CI and review process rather than a consumer store. The fork's
traceability is a feature for maintainability and licensing compliance, but it is not the same as
Gboard's release engineering. A user who wants a store-installed, continuously updated keyboard will
experience the fork as a development build; a developer who wants to audit or modify the keyboard
will find the fork's model more useful.

### 5.10 Complete gap summary: what Gboard has that this fork does not (added 25 December 2026)

Every item below was checked against this repository (`AndroidManifest.xml`, `Config.kt`,
`ToolbarConfig.kt`, `CommandRegistry.kt`, `UserDictionaryObserver.kt`, `InlineAutofillUtils.kt`,
`EmojiGridView.kt`, `GifPackManager.kt`, `KeyboardHeightPrefs.kt`, `SmartAutoSpace.kt`,
`CaseCycle.kt`, `MoreToolsPanel.kt`, `res/layout/` and `src/main/layouts/`). Grouping them by
*reason* separates deliberate offline/privacy boundaries from pure feature gaps:

**A. Cloud, Google-service or AI-gated features**
- Generative **Writing tools** (Proofread, Rephrase, Professional, Friendly, Emojify, Elaborate, Shorten)
- **Personalized suggestions** / screen-context drafting & custom edit prompts (Pixel 11, Private AI Compute)
- **Proactive Assistance** (formerly Magic Cue: flight/Maps/Calendar chips & copy-free address suggestions, Pixel 11)
- **Rambler** (prompt-based Gemini voice cleanup, filler removal & spoken revisions, Pixel 10/11 excl. 10a)
- **Smart Edit** voice commands (e.g. *"Change dog to cat"*, Pixel 10+)
- **Sign-to-text** (ASL + fingerspelling camera translation, Android 17 + Gemini Intelligence)
- **Cloud Translate** panel (live outgoing translation)
- **Cloud GIF search** (live searchable service; the fork uses offline imported ZIP packs)
- **Emoji Kitchen** mashups & **Pixel Studio** generated stickers
- **Autofill with Google browser** (in-keyboard panel to browse saved passwords & payment methods on demand; note passive Android 11+ inline chips *do* exist here)
- **3D Emoji** (system/OS-coupled visual style on select Android 17 devices)

**B. Extra permissions or system-service integrations**
- **Scan Text (OCR)** camera viewfinder (needs `CAMERA`; this manifest does not declare it)
- **Suggest Contacts** from Google/Android Contacts (needs `READ_CONTACTS`; not declared)
- **Save recent screenshots** into clipboard history (needs media/storage read access; intentionally not requested)
- **System `SpellCheckerService`** so other apps get red-underline spell checking (not registered in `AndroidManifest.xml`; also called out in [`HELIBOARD-GAP-ANALYSIS.md`](HELIBOARD-GAP-ANALYSIS.md))

**C. Input modes, form factors and platforms**
- **Handwriting** (draw characters on the keyboard area) and **stylus "Write in text fields"** (Android 14+ direct text-box ink with scratch-out/circle/caret/join/newline gestures)
- **Morse Code** input language (switch-access dot/dash keyboard with timeouts)
- **Voice Toolbar** (minimise the whole keyboard into a movable dictation pill while speaking)
- **Physical keyboard floating/vertical toolbar** (auto-collapse to suggestion pill with `Alt+1/2/3` shortcuts)
- **Android TV**, **Wear OS**, and (frozen) **iOS** builds

**D. Typing, editing and suggestion conveniences**
- **Keyboard-managed Undo / Redo history** (Gboard 15.0+; the fork's `undo`/`redo` commands emit `Ctrl+Z`/`Ctrl+Y` and therefore depend on the host app implementing undo)
- **Sentence-level tap-to-undo auto-corrections** (Gboard Oct 2025 highlights every autocorrected word for later reversion; the fork supports immediate backspace-to-undo and reverting the *most recent* autocorrection only)
- **Dedicated Text Editing D-pad pane** — *implemented 2026-12-25* (PR #119): opened from the Tools panel (`TextEditPanel.kt` / `TextEditPanelView.kt`); 3×3 directional pad (`Undo` / `▲` / `Select All`, `◄` / `Select` toggle / `►`, `Home` / `▼` / `End`) plus a bottom `Cut` / `Copy` / `Paste` / `Backspace` strip with hold-to-repeat on arrows and backspace.
- **Personal dictionary text-expansion shortcuts** — *implemented 2026-12-27*: reads Android's `UserDictionary.Words.SHORTCUT` column (`UserDictionaryWords.kt` / `UserDictionaryShortcuts.kt`), offering exact-match expansions (including alphabetic triggers like `omw` and symbol triggers like `@@` or `;sig`) at the front of the suggestion strip with cursor-verified replacement on tap; skipped in password and terminal/blind fields.
- **Smart Compose** (whole-phrase/sentence grey inline completion) & **Grammar check**
- **Don't suggest offensive words** / voice **Block offensive words** toggles
- **Inline emoji suggestions while typing** (e.g. typing *coffee* suggests ☕ in the strip; requires a curated/filtered keyword table rather than raw `emoji_keywords.tsv`, whose first entries for common words include noisy/emoticon matches)
- **Emoji fast-access row** (optional compact strip above the top keys showing popular and recently used emoji without opening the full emoji pane)
- **Auto-space after punctuation** (the fork has `SmartAutoSpace` around *suggestions* and *closing punctuation*, not general auto-space after typing `.` or `,`)
- **Auto-switch back to letters after apostrophe** (Gboard 16.7 stable, Feb 2026; default-on toggle under *Settings → Preferences → Shortcuts* so contractions like `don't` resume letters right after `'`)
- **Clipboard quick-paste chips directly in the suggestion strip** (recently copied text, images and screenshots; the fork opens its full-height clipboard pane instead). Two late-2026 Gboard beta additions spotted in APK teardowns: a **dismiss `×` button** on clipboard/undo/redo strip chips (`18.0.3` beta, Aug 2026) and **dual paste chips** for the latest clip — preserving formatting vs plain-text `T/` (`18.8.0.10` beta, Nov 2026).
- **Flick-down on top row for numbers + sensitivity slider** (Gboard 16.2, Oct 2025: 5-step sensitivity from Low to High; the fork uses 8-way short swipes with min/max distance sliders and hold-to-select popovers instead)
- **Slide-and-release from `?123` / `Shift`** (press and hold the layer key, slide onto one symbol or capital, and release to insert and snap straight back to letters)

**E. Visual and layout customisation**
- **Theme background / custom photo images** (also recorded in [`HELIBOARD-GAP-ANALYSIS.md`](HELIBOARD-GAP-ANALYSIS.md))
- **Emoji size / row-density slider** — *implemented 2026-12-27* (PR #137): Appearance → **Emoji Grid Size** slider (5–9 per row, default 8) backed by `EmojiGridDensity.kt`, scaling glyph size, cell height, padding, and kaomoji size to the grid width. *Remaining Gboard polish:* `18.0.3` beta also offers intermediate `"+"` steps (`8+`, `7+` — larger glyph at the same column count) and a live preview above the slider.
- **Hide comma / hide period** bottom-row toggles (Gboard 16.0+)
- **Interactive drag-to-resize & reposition handle** (lift keyboard above the bottom edge for thumb reach; the fork configures height via Settings sliders, and only has a width-resize corner knob in floating mode)
- **In-keyboard drag-and-drop toolbar customiser** (the fork lets you configure up to 12 buttons in Settings instead of dragging on the keyboard)
- **Shift-tap case cycling** on selected text — *implemented 2026-12-26* (PR #126): tapping Shift standalone with cased text selected cycles lower → Title → UPPER → lower via `CaseCycle` and `KeyEventHandler.cycleCase()`, keeping the text selected for repeated taps; chords (Shift + letter/arrow, including rollover chords where Shift lifts first), password fields, selections over 65,536 chars, digits/punctuation selections, unreadable editors, inline fields, and terminal editors keep normal Shift behaviour.

**Not actually gaps — already present in this fork (verified in source)**
Because Gboard feature lists frequently assume third-party forks lack these, it is worth stating explicitly that this repository *already* ships:
- **Persistent number row** — **ON by default** here (`Defaults.NUMBER_ROW = "no_symbols"`), whereas Gboard hides it by default
- **Inline Autofill suggestions (API 30+)** (`CleverKeysService.onCreateInlineSuggestionsRequest` / `onInlineSuggestionsResponse` + `autofill/InlineAutofillUtils.kt`)
- **Double-space to period** (`Defaults.DOUBLE_SPACE_TO_PERIOD = true`, 500 ms threshold)
- **Backspace undo autocorrect** (`Defaults.BACKSPACE_UNDO_AUTOCORRECT = true`) & **swipe-delete undo**
- **Autocorrect on punctuation & space-dropped word splitting** (PR #142 round 27 & PR #147 round 29, 2026-12-27)
- **Case cycling** (`CaseCycle.kt`, `case_cycle` command & standalone Shift-tap on selection, PR #126)
- **Independent key label / font scaling** (`character_size` 0.5–2.0× and `secondary_label_size_scale`)
- **Emoji Grid Size slider (5–9 per row)** (`EmojiGridDensity.kt`, PR #137, 2026-12-27)
- **Key border toggle** (`border_config`)
- **Per-orientation & foldable height preferences** (`KeyboardHeightPrefs`: portrait, landscape, unfolded portrait, unfolded landscape)
- **Emoji search, recents, skin tones & kaomoji/ASCII emoticons** (`emoji_pane.xml`, `EmojiGridView.kt`)
- **Offline GIF picker** (search & categories over user-imported local ZIP packs via `GifPackManager`)
- **Smart auto-space around suggestions & closing punctuation** (`SmartAutoSpace.kt`)
- **Continuous voice dictation with generous silence hints** (PR #120, 2026-12-26)
- **Customisable toolbar** (default 7 commands, configurable up to **12** in Settings via `ToolbarConfig`, not capped at 7) + **Tools & Mic visible on empty suggestion strip** (PR #116)
- **Tools UI Style Designer** (5 presets, active colors, surface/shape/density controls & live preview via `MoreToolsPanelStyle.kt` / `ToolsStyleDialog.kt`, PR #132)
- **Unicode Fonts tool** (30 offline Unicode styles, PR #114 + PR #138)
- **Individual editing/navigation commands** (`undo`, `redo`, `cursor_*`, `word_left`/`word_right`, `select_word`, `select_line`, `copy`, `cut`, `paste`, `pasteAsPlainText`, `home`, `end`, `case_cycle` — 247 commands in `CommandRegistry`)

### 5.11 What Gboard does differently that is actually useful here (ranked, added 27 December 2026)

Filtering out Pixel-exclusive AI, cloud services, and deliberate design divergences (like 1-hour
clipboard expiry or Gboard's hidden-by-default number row) leaves the **practical, offline-friendly**
Gboard differences that genuinely speed up everyday typing. Grouped by real-world payoff:

**Tier 1 — High daily payoff, clean offline fit**

| Gboard feature | Why it actually helps | Effort / risk in this fork |
|---|---|---|
| **Personal dictionary text-expansion shortcuts (`SHORTCUT`)** | *Implemented 2026-12-27* (`UserDictionaryWords.kt` / `UserDictionaryShortcuts.kt`) — `@@` → email, `omw` → *"On my way"* surfaced in the strip from Android's `UserDictionary.Words.SHORTCUT` | Done |
| **Clipboard quick-paste chip in suggestion strip (+ `×` dismiss)** | Paste a 2FA code, link, or copied address in **1 tap** without opening the full clipboard pane; Gboard's `18.0.3` beta `×` dismiss button solves the #1 annoyance (stale chips blocking suggestions) | **Medium.** Needs careful privacy gating (respect `IS_SENSITIVE`, password fields, incognito) and strip layout handling |
| **Auto-switch back to letters after apostrophe** *(Gboard 16.7)* | Typing `don't`, `I'm`, `it's` from `?123` stops needing a manual tap back to letters — small friction hit dozens of times a day | **Low.** Tiny opt-out toggle in the layer-switch handler; minimal risk |
| **Auto-space after punctuation** | Eliminates manual space taps after `,`, `.`, `!`, `?`, `:`, `;` while typing fast | **Low–medium.** Must skip decimals (`3.14`), URLs (`example.com`), ellipses (`...`), and emails |
| **Hide comma / hide period toggles** *(Gboard 16.0+)* | Widens the spacebar and removes the classic accidental-period-instead-of-space typo (`hello.world`) | **Low.** Layout bottom-row flag + Settings switches |

**Tier 2 — Very useful, slightly bigger lift**

| Gboard feature | Why it actually helps | Effort / risk in this fork |
|---|---|---|
| **Emoji fast-access row** | One-tap access to recent/favourite emoji right above the letters — beats opening the emoji pane for single-emoji replies | **Medium.** Optional collapsible strip row; must respect height/incognito prefs |
| **Curated inline emoji suggestions** | Typing `coffee` or `thanks` offers ☕ / 🙏 inline in the strip | **Medium.** Needs a clean curated keyword map (raw `emoji_keywords.tsv` has noisy/emoticon first hits for common words) |
| **Keyboard-managed Undo / Redo history** *(Gboard 15.0+)* | Works reliably even in apps/WebViews where `Ctrl+Z` / `Ctrl+Y` is a silent no-op | **Medium–high.** Local edit stack synced carefully with `InputConnection` mutations and password/incognito guards |
| **Sentence-level tap-to-undo autocorrect** *(Gboard Oct 2025)* | Catch a wrong autocorrect two words back and revert it in one tap instead of backspacing the whole clause | **Medium–high.** Needs tracking replaced spans and clearing on cursor jumps / app switches |
| **Dual formatted / plain-text paste chips** *(Gboard `18.8.0.10` beta teardown)* | Choose keeping bold/italics vs stripping formatting (`T/`) directly in the strip for the newest clip | **Low** *once* quick-paste chips exist (the fork already has deterministic plain-text paste) |
| **Slide-and-release from `?123` / `Shift`** | Hold `?123`, drag to one symbol, release → types it and returns to letters immediately | **Medium.** Touch-pointer state change in `Pointers.kt`; verify no conflicts with rollover chords and short swipes |

**Tier 3 — Nice-to-have polish or narrow audience**

| Gboard feature | Why it helps | Why it ranks lower |
|---|---|---|
| **Emoji size `"+"` half-steps & live preview** *(Gboard `18.0.3` beta)* | Fine-tunes glyph scale (`8+`, `7+`) without changing columns, plus instant visual feedback in Settings | Incremental polish on top of PR #137 (`5–9` columns) |
| **Interactive drag-to-resize & vertical lift handle** | Quick on-keyboard height/lift tweaking for thumb reach without opening Settings | 4 foldable-aware height sliders + floating width knob already cover most cases |
| **System `SpellCheckerService`** | Red underlines inside other apps with zero cloud access | Useful, though broader OS-integration surface and maintenance |
| **Offline dictation correction list** *(inspired by Rambler `18.6.3.10` beta)* | Remember manual fixes to names/jargon after dictating (no contacts permission needed) | Only helps voice users; depends on post-dictation replacement flow |
| **Flick-down sensitivity slider** | Tune how aggressively downward drags trigger top-row numbers | Fork already offers 8-way short swipes + min/max distance sliders + hold popovers |

**Deliberately NOT worth chasing (either worse UX or violates offline/privacy goals)**
- **1-hour (or 24-hour beta) clipboard auto-expiry** — the fork's unlimited archive with tags, to-dos, regex search, and export/import is strictly stronger for users who keep snippets.
- **Hidden-by-default number row** — this fork's default-on number row is already faster for mixed alphanumeric typing.
- **Cloud/AI-gated features** (Writing tools, Personalized suggestions, Proactive Assistance, Rambler cloud cleanup, Sign-to-text, cloud Translate, cloud GIF search, Emoji Kitchen, Pixel Studio) — require network access, Google services, or flagship-only hardware.
- **Extra invasive permissions** (OCR `CAMERA`, `READ_CONTACTS` for contact names/voice, media read for auto-saving screenshots) — conflict with the fork's minimal-permission posture.

---

## 6. Side-by-side matrix

| Dimension | Gboard (13 Dec 2026) | This fork | Read-across |
|---|---|---|---|
| **Licence** | Proprietary, closed source | GPL-3.0, open source | The fork can be audited and modified; Gboard cannot. |
| **Platforms** | Android, Android TV, Wear OS, iOS (frozen since 2022) | Android phones/tablets only | Gboard has broader device reach; its iOS app is not actively developed. |
| **Distribution** | Google Play; preinstalled on many devices | GitHub rolling debug APK; CI builds | Different audiences and support models; not directly comparable. |
| **Typing engine** | Proprietary prediction and glide recognition | Local prediction; open ONNX gesture engine | Both support glide typing; the implementation and tuning differ. |
| **Voice input** | Google speech recognition; advanced modes on Pixel; some flows send audio to Google | Mic key delegates to the device speech recogniser; may be cloud. Opt-in spoken punctuation is local (2026-12-17) | The fork does not own the recogniser; "offline" depends on the device. Punctuation commands are the one advanced-mode behaviour reproduced locally. |
| **Handwriting** | Yes, language-dependent; not on iOS | Not a headline feature in this repository | Gboard's handwriting is a distinct input mode; the fork's scope is tap/glide/voice. |
| **AI writing tools** | Proofread, Rephrase, tone, Emojify, Elaborate, Shorten; device-gated | None | The largest capability gap; adding it would require a model and a privacy decision. |
| **Voice cleanup** | Rambler on Pixel 11/10 series (except 10a); internet for full features | None | A niche but visible example of Gboard's Gemini integration. |
| **Sign-to-text** | ASL→English via camera; Pixel 11 launch, December 2026 expansion; Android 17 + Gemini Intelligence | None | A major accessibility feature with no offline analogue in the fork. |
| **Clipboard retention** | ~1 hour unpinned; pinned indefinitely; 24-hour beta option | Unlimited and non-expiring by default | Different retention models: Gboard's bounded tray versus the fork's unbounded archive. |
| **Clipboard organisation** | Recent/Pinned; long-press actions; bulk edit | Tags, to-dos, regex search, inline editing, multi-select bulk actions, export/import | The fork is a workspace; Gboard is a short-term tray. |
| **Clipboard media** | Text and images; optional screenshots | Text and media capture | Both handle more than a text-only clipboard. |
| **Sensitive data** | Local storage; Android sensitive-content protections; pinned items persist | Password-manager exclusions and `IS_SENSITIVE` support by default; configurable | Both can hold secrets; the fork exposes more explicit guardrails, not immunity. |
| **Incognito** | Context-triggered (Chrome/private fields); learning suppressed; no universal manual switch documented | Manual toggle, persisted until toggled off; learning, autocorrect, swipe-final autocorrect, auto-capitalisation and clipboard-history capture suspended | Different UX for the same goal; the fork's switch is explicit, Gboard's is automatic. |
| **Search** | In-keyboard emoji/GIF/sticker utilities; web results removed from Android | No web search or translation panel | Gboard is a gateway to Google services; the fork is a text-entry tool. |
| **Translation** | Google Translate panel; cloud-backed; outgoing text only | None | Adding it would change the fork's offline/privacy posture. |
| **Themes** | Large preset gallery; custom photo backgrounds; key borders; emoji size | 43 predefined themes + DIY; Gboard-glass default; no background images | Gboard wins on breadth; the fork wins on owner-curated coherence and asset independence. |
| **Form factors** | One-handed, split (device-dependent), floating (device-dependent) | One-handed, split, floating as explicit toggles | Different availability models; both cover the core ergonomic cases. |
| **Editing & Undo** | Dedicated Text Editing D-pad pane; keyboard-managed Undo/Redo (15.0+); tap-to-undo autocorrect (Oct 2025); Shift-tap case cycle | Text Editing D-pad pane (since 2026-12-25) & individual editing commands in `CommandRegistry`; `Ctrl+Z`/`Ctrl+Y` undo/redo; immediate backspace-to-undo autocorrect; Shift-tap & `case_cycle` command | Gboard adds app-independent undo history & sentence-level tap-to-undo; core editing and case cycling are now shared. |
| **Dictionary & predictions** | Text-expansion shortcuts (`SHORTCUT`), Smart Compose, Grammar check, Suggest Contacts, offensive-word filter, system `SpellCheckerService` | Local lexicon, bigrams, `UserDictionary` words/frequencies only (no `SHORTCUT`), no contacts/grammar/spell-checker service | Gboard integrates deeper with OS services and phrase-level rewriting. |
| **Autofill** | Inline chips + dedicated *Autofill with Google* browser panel (passwords & cards) | Inline chips only (API 30+ `InlineAutofillUtils`) | Fork lacks an on-demand credential/card browser panel. |
| **OCR & extra input** | Scan Text (camera OCR), stylus "Write in text fields", Morse Code, physical-keyboard toolbar, minimisable Voice Toolbar | None (no `CAMERA` permission; no stylus ink, Morse, or voice/hardware mini-toolbars) | Major accessibility and hardware-input gaps outside tap/glide/voice. |
| **Emoji & GIFs** | Emoji search, emoji fast-access row, inline emoji suggestions, Emoji Kitchen, stickers/Pixel Studio, 3D emoji (Android 17), cloud GIF search, emoji-size slider (5–9 + `+` steps, live preview) | Emoji search, recents, skin tones, kaomoji group; local offline GIF ZIP packs; configurable emoji grid density (5–9/row); no fast-access row or inline emoji suggestions | Gboard is a cloud media ecosystem + faster inline emoji; fork is fully local. |
| **Appearance & chrome** | Font size (85–200%), emoji size (5–9/row), drag-to-resize & reposition, hide comma/period, drag-and-drop toolbar (up to 5 visible), M3 Expressive pills | `character_size` (0.5–2.0×), emoji grid density (5–9/row), 4 height sliders (foldable-aware), key borders, Settings-configured toolbar (7 default, up to 12) | Both scale text, emoji density & height; Gboard adds in-keyboard resizing & row-key toggles. |
| **Language coverage** | 916 Android language varieties; feature support varies | ~23 UI locales; 89 XML layouts | Counts measure different things; do not compare directly. |
| **Update cadence** | Frequent stable releases; public beta | CI builds on push; rolling debug release | Gboard's cadence is consumer-grade; the fork's is development-grade. |

---

## 7. What the fork deliberately does differently

A difference map is only useful if it distinguishes "missing" from "chosen." Several of the gaps
above are intentional consequences of the repository's design principles.

**Unlimited clipboard retention is a product requirement, not an accident.** The README states
it directly: Gboard's tray ages entries out, and this keyboard keeps them indefinitely. The
framing is about the everyday experience of losing a snippet, not a published Gboard item count —
Google's help documents the retention window, not a maximum list length. The fork's default is
deliberately unbounded; optional count and size limits exist for users who want a bound, and the
password-manager exclusion and `IS_SENSITIVE` handling are guardrails around sensitive sources
rather than reasons to shorten retention.

**Offline typing is the product's centre of gravity.** The README's "no socket" claim is a design
constraint, not an implementation detail. Features that require Google's cloud — generative
rewriting, cloud translation, sign-to-text — are not merely unported; they conflict with the
promise the fork makes. A future on-device model could change that, but it would be a new product
decision with its own memory, latency and privacy implications.

**Spoken punctuation is reproduced locally, and only that part.** Gboard's advanced voice typing is
a bundle: punctuation commands, correction commands and formatting. The fork implements the first,
because it is a fixed word list ([`DICTATION-SPOKEN-PUNCTUATION-2026-12-17.md`](DICTATION-SPOKEN-PUNCTUATION-2026-12-17.md)),
and declines the rest, because correction and formatting are language-model behaviour served from
Google's cloud. Shipping the local slice keeps the comparison honest: the gap narrows where a word
list is enough, and stays where it is not. It is also off by default — "a period of rest" is an
ordinary sentence — so the switch names the trade it makes.

**The manual incognito toggle is a deliberate control.** Gboard's context-triggered incognito is
well suited to Chrome private tabs and password fields; the fork adds an explicit session-level
switch for users who want a guarantee that does not depend on the host app's privacy marking. The
difference is the explicitness of the control, not a capability Gboard lacks.

The toggle **persists until it is toggled off** (it is a saved preference, not a per-session one),
and its only indicator is the suggestion-strip message shown at the moment of switching
(maintainer decision, 2026-11-11: a keyboard cannot show a Toast on Android 13+ and there is no
geometry change to notice, unlike one-handed mode). The four suspensions it promises, and where each
is enforced, are audited in [`INCOGNITO-SUSPENSION-AUDIT-2026-12-17.md`](INCOGNITO-SUSPENSION-AUDIT-2026-12-17.md).

**The visual reference is a snapshot, not a moving target.** The owner's Gboard screenshots drove
the layout and the Gboard-glass theme. That was a deliberate aesthetic choice, not an attempt to
track every Google redesign. Gboard's Material 3 Expressive changes and newer suggestion treatments
do not automatically become acceptance criteria for this repository.

**Gboard assets are not copied.** The repository's icon-sourcing notes are explicit: Gboard's
toolbar icons are Material Symbols, but the fork draws its own glyphs; no Google asset, typeface or
artwork is copied. The Gboard-glass theme uses geometry and colour, not Google's bitmaps. This keeps
the fork's licensing position clean and its visual identity distinct.

**The fork is not trying to be a Gboard clone.** It borrows interaction patterns where they solve a
real problem — the clipboard pane's back button, tap-to-paste, the suggestion row's compactness — but
it keeps its own storage model, toolbar model and privacy model. The comparison is most useful when
it illuminates those choices, not when it produces a feature-count scoreboard.

### Where Gboard is genuinely stronger

A fair map has to name the other side. Gboard's glide typing and prediction quality are mature and
broadly praised; its multilingual handling is deep; its voice input and handwriting are polished;
its emoji/GIF/sticker surface is far larger than most third-party keyboards; its translation panel
is convenient; its accessibility work — especially sign-to-text — is substantial; and its release
cadence is consumer-grade. The fork's offline/local-first design buys control and privacy, but it
does not buy parity in those areas. A user who needs any of them may be better served by Gboard or
by a hybrid workflow.

### Where the fork is stronger

The fork's clipboard is a genuine archive: unlimited by default, searchable with regex, taggable,
to-do-aware, editable inline, exportable, and configurable for sensitive sources. Its typing path
does not depend on a cloud model client; its settings and clipboard are local; its incognito is an
explicit switch; and its source can be inspected and modified. Those are real advantages for users
whose threat model includes "I do not want my keyboard's state in someone else's cloud," and for
users who need clipboard history that survives a busy day.

---

## 8. What would change this document

The following observations would materially alter the comparison. They are listed as research
frontiers, not as commitments.

- **A stable Gboard clipboard-retention rollout beyond 24 hours.** The November 2026 beta is a
  step toward configurable retention, but it remains a bounded tray. A stable "keep until deleted"
  option would narrow the fork's most visible clipboard advantage.
- **A native Gboard clipboard search/archive layer.** Gboard's documented panel is Recent/Pinned;
  a full-text search or tag system would change the comparison from "tray versus workspace" to
  "two workspaces." Third-party guides currently describe the panel as a short list, and the fork's
  regex search remains the deeper tool.
- **A change in Gboard's iOS cadence.** The iOS app has been frozen since May 2022. A resumed release
  schedule would change Gboard's platform story, though it would not affect Android behaviour.
- **A shift in on-device AI economics.** If small, high-quality rewriting models become routine on
  mid-range Android devices, the fork's offline constraint would no longer preclude a writing-tools
  feature. The privacy question would remain, but the technical gap would narrow.
- **A change in the owner's retention or privacy requirements.** The fork's unlimited clipboard and
  manual incognito are decisions, not constants. A future owner could set a different retention
  default or a different privacy model; the comparison would then need to be rewritten from the
  defaults up.

---

## Appendix A. Source ledger

The numbered entries below are the sources consulted for this snapshot; they are not inline
citation markers, and prose in the body does not attach a number to every sentence. Google
documentation is treated as authoritative for documented behaviour. Independent reporting is used
where Google does not document a behaviour, where a claim needs corroboration, or where the
behaviour is a beta or device-gated change. Where sources conflict, the conflict is noted in the
text rather than averaged away. All URLs were accessed on 13 December 2026.

1. **Gboard — Wikipedia.** History, platform versions, language counts, licensing, privacy summary
   and criticism. <https://en.wikipedia.org/wiki/Gboard>
2. **Gboard — Google Play listing.** Install and rating figures, feature summary, data-safety
   declaration. <https://play.google.com/store/apps/details?id=com.google.android.inputmethod.latin&hl=en_US>
3. **Gboard 18.8.3 — APKMirror.** Stable and beta build numbers, release dates, platform variants.
   <https://www.apkmirror.com/apk/google-inc/gboard/gboard-the-google-keyboard-18-8-3-1022711984-release/>
4. **Gboard Help — Use writing tools.** Seven transformations, supported devices and languages,
   first-load behaviour, on-device-or-cloud wording.
   <https://support.google.com/gboard/answer/16515540>
5. **Gboard Help — Copy and paste sections of text.** Clipboard clears shortly after last use;
   pinned text exempt; partial paste of email, phone, number, address, date and time.
   <https://support.google.com/gboard/answer/10742542>
6. **Gboard Help — Change theme, sound or vibration.** Theme and photo backgrounds, key-tap sound,
   vibration, emoji-size controls.
   <https://support.google.com/gboard/answer/6102154>
7. **Gboard Help — Translate as you type.** Source and target selection, live preview, insertion.
   <https://support.google.com/gboard/answer/7421372>
8. **Pixel Phone Help — Sign-to-text.** Requirements, camera flow, pose-keypoint privacy,
   limitations.
   <https://support.google.com/pixelphone/answer/17468449>
9. **Google Blog — Pixel 11 sign-to-text announcement.** ASL-to-text launch, one- and two-handed
   signing, model and privacy framing.
   <https://blog.google/products-and-platforms/devices/pixel/american-sign-language-sign-to-text-pixel-11/>
10. **Android Authority — 24-hour clipboard beta.** Retention slider with seven options; pinned
    items unaffected.
    <https://www.androidauthority.com/gboard-beta-clipboard-history-24-hours-3737622/>
11. **PhoneArena — plain-text paste and retention beta.** Second clipboard shortcut; beta status.
    <https://www.phonearena.com/news/gboard-for-android-to-receive-two-massive-upgrades_id185009>
12. **Android Police — clipboard review.** Clipboard enabled on demand; roughly one-hour default;
    pinning; images; screenshot toggle.
    <https://www.androidpolice.com/gboards-clipboard-does-what-i-paid-for-canceled-my-subscription/>
13. **TheTechBasket — clipboard history on Android.** Clipboard off by default; one-hour expiry;
    pin and delete mechanics.
    <https://www.thetechbasket.com/how-to-enable-clipboard-history-on-android/>
14. **9to5Google — Gboard guides and changelog.** Rolling list of Gboard changes, including Rambler,
    sign-to-text and the Material 3 Expressive interface work.
    <https://9to5google.com/guides/gboard/>
15. **Android Police — Gemini Nano features.** On-device AICore execution and device gating for
    Proofread-style rewriting.
    <https://www.androidpolice.com/google-ai-i-use-daily/>
16. **ITechGuides — Rambler and writing tools.** Announcement timing, rollout shape and the
    on-device-or-cloud distinction.
    <https://www.itechguides.com/gboard-to-get-big-ai-injection-with-new-features-rambler-writing-tools-supported-phones-and-privacy/>
17. **Wisevoter — sign-to-text expansion.** December 2026 rollout beyond Pixel 11; Android 17 and
    Gemini Intelligence requirements.
    <https://wisevoter.com/world/2026/12/02/google-gboard-sign-to-text-expands-phones>
18. **The Verge and Yahoo Tech — December 2026 Android Drop.** Same-day coverage of the sign-to-text
    broadening; The Verge adds the Android 17 timing.
    <https://www.theverge.com/tech/1048174/google-android-17-december-update-drop-sign-to-text-asl>
    <https://tech.yahoo.com/phones/articles/androids-december-brings-big-upgrades-190015361.html>
19. **SooperArticles — December 2026 requirements table.** Device and OS gating for sign-to-text.
    <https://sooperarticles.com/androids-december-update-adds-sign-to-text-and-wider-tap-to-share-1953068>
20. **Engadget — Gboard productivity overview.** Clipboard toolbar, keyboard resize, themes,
    one-handed mode, physical-keyboard mode.
    <https://www.engadget.com/2305040/how-to-use-gboard-boost-productivity-android-phone/>
21. **How-To Geek — clipboard workflow.** Clipboard history, pin, delete and edit; expiry framing.
    <https://www.howtogeek.com/overlooked-gboard-feature-makes-copy-pasting-so-much-easier-on-android/>
22. **DevX — clearing the Android clipboard.** Clipboard-read notifications and auto-clearing
    behaviour on Android 13+.
    <https://www.devx.com/how-tos/how-to-clear-clipboard-on-android/>
23. **SwiftTranslate — Translate walkthrough.** Step-by-step flow and the outgoing-text limitation.
    <https://www.swifttranslate.app/blog/how-to-use-google-translate-keyboard>
24. **PixelBoard issue #21.** Maintainer confirmation that the legacy in-keyboard Google Search
    button was removed and cannot be restored.
    <https://github.com/Akshayykadam/PixelBoard/issues/21>
25. **Gizmodo — download page.** Free, ad-free, no premium tier; Android Go feature exclusions.
    <https://gizmodo.com/download/gboard>
26. **AndroidAPKs — 18.8.3 release notes.** Corroborates the current build number and the
    Pixel Studio sticker wording.
    <https://www.androidapks.com/gboard/com-google-android-inputmethod-latin/>
27. **AndroidGuides — incognito mode.** Context-triggered activation in private fields; voice
    typing may be unavailable there.
    <https://en.androidguias.com/How-to-activate-and-use-incognito-mode-in-Gboard/>
28. **Computerworld — Gboard adjustments.** Height, floating, one-handed and split modes in
    practice.
    <https://www.computerworld.com/article/1611264/gboard-android-adjustments.html>

#### Additional sources consulted for the 25 December 2026 gap expansion

29. **9to5Google — Gboard Undo and Redo shortcuts (19 Mar 2025).** Standalone toolbar buttons,
    editing-session history in Gboard 15.0+, and voice typing toolbar mention.
    <https://9to5google.com/2025/03/19/gboard-undo-redo-android/>
30. **Android Authority — tap-to-undo auto-corrections (7 Oct 2025).** Highlighted autocorrected
    words allowing later one-tap reversion to the original text.
    <https://www.androidauthority.com/gboard-tap-to-undo-auto-corrections-3604970/>
31. **9to5Google — Gboard Font size setting (15 Oct 2025).** Independent 85%–200% keyboard label
    and toolbar scaling in Gboard 16.0.
    <https://9to5google.com/2025/10/15/gboard-font-size-setting/>
32. **9to5Google — hide the period and comma keys (21 Oct 2025).** Separate bottom-row toggles in
    Gboard 16.0+.
    <https://9to5google.com/2025/10/21/gboard-period-comma-keys/>
33. **9to5Google — Flick keys to enter symbols (28 Oct 2025).** Optional swipe-down on top-row
    letters for `1`–`0` in Gboard 16.2.
    <https://9to5google.com/2025/10/28/gboard-flick-keys/>
34. **Android Authority — Flick keys sensitivity (29 Oct 2025).** Delay/sensitivity slider and
    interaction with hold-for-symbols.
    <https://www.androidauthority.com/gboard-flick-for-symbols-typing-gesture-3611242/>
35. **9to5Google — auto-switch after apostrophes & M3 Expressive Settings (14 Feb 2026).**
    Gboard 16.7 default-on shortcut and 16.5 Settings redesign.
    <https://9to5google.com/2026/02/14/gboard-apostrophes/>
36. **9to5Google — M3 Expressive shortcuts redesign (21 Jul 2026).** Two-column horizontally
    paging pill layout in Gboard 17.7.
    <https://9to5google.com/2026/07/21/gboard-shortcuts-m3-expressive-redesign/>
37. **9to5Google — Emoji size setting (19 Aug 2026).** 5-to-9 emoji per row slider with live
    preview in Gboard beta 18.0.3.
    <https://9to5google.com/2026/08/19/gboard-emoji-size-setting/>
38. **9to5Google — Autofill with Google panel (12 Aug 2025).** Dedicated in-keyboard browser for
    saved passwords and payment methods (Play services 25.30+).
    <https://9to5google.com/2025/08/12/gboard-autofill-with-google/>
39. **Android Authority — Assistant Voice Typing toolbar (10 Feb 2025).** Minimisable voice
    typing bar with command suggestions.
    <https://www.androidauthority.com/gboard-assistant-voice-typing-new-layout-3524588/>
40. **Droid Life — Voice Toolbar wide rollout (6 Mar 2025).** Movable docking and March 2025
    Pixel Feature Drop notes.
    <https://www.droid-life.com/2025/03/06/look-at-gboards-super-cool-new-voice-toolbar/>
41. **PhoneArena — Font size & Smart Edit (2 Sep 2025).** Voice-driven Smart Edit commands
    (*"Change dog to cat"*).
    <https://www.phonearena.com/news/gboard-for-android-gets-new-features_id173712>
42. **9to5Google — Pixel 11 Gemini Intelligence & Rambler (12–13 Aug 2026).** Prompt-based Rambler
    workflow and Proactive Assistance (renamed from Magic Cue).
    <https://9to5google.com/2026/08/12/pixel-11-gemini-intelligence/>
    <https://9to5google.com/2026/08/13/gboard-rambler-prompt/>
43. **9to5Google — Pixel 11 Personalized suggestions (20 Aug 2026).** Screen-context drafting,
    *Describe your edit* prompt, and Private AI Compute framing.
    <https://9to5google.com/2026/08/20/pixel-11-personalized-suggestions/>
44. **9to5Google — Gboard settings reorg & pill suggestions (28 Aug 2025).** 15.8.4/15.8.5
    *Preferences* and *Corrections & suggestions* restructuring.
    <https://9to5google.com/2025/08/28/gboard-settings-reorg/>
45. **How-To Geek — Scan Text OCR (22 Feb 2024).** Camera viewfinder OCR shortcut for inserting
    scanned text directly into fields.
    <https://www.howtogeek.com/gboard-ocr-text-scanning/>
46. **9to5Google — stylus handwriting rollout (17 Dec 2023).** "Write in text fields" gestures
    and floating toolbar on Android 14+ tablets.
    <https://9to5google.com/2023/12/17/gboard-stylus-handwriting/>
47. **QuickMorse — Morse Code in Gboard (22 Sep 2026).** Switch-access dot/dash keyboard with
    character/word timeouts and key repeat (since 2018).
    <https://quickmorse.com/how-to-type-morse-code-on-a-keyboard/>
48. **Android Authority — Gboard productivity features (12 Mar 2025).** Five-icon toolbar limit,
    Text Editing D-pad, Shift case cycling, and personal-dictionary text-expansion shortcuts.
    <https://www.androidauthority.com/gboard-features-3533885/>
49. **OpenActi — Resize and reposition Gboard (19 Nov 2026).** Interactive drag-to-resize and
    vertical move handle.
    <https://openacti.com/blog/how-to-make-keyboard-bigger/>
50. **Google Blog — December 2026 Android Drop (Dec 2026).** 3D emoji and Gboard sign-to-text
    expansion on Android 17.
    <https://blog.google/products-and-platforms/platforms/android/android-drop-december-2026/?pubDate=20261202>
51. **TechIdea — December Android Drop device check (23 Dec 2026).** Notes Google's setup guide
    lists Pixel 11 and Pixel 10 series (excluding Pixel 10a) for Sign-to-Text without yet naming
    specific Samsung/Motorola models.
    <https://www.techidea.net/december-android-drop-features-explained/>

#### Additional sources consulted for the 27 December 2026 practical research update

52. **MakeUseOf — Gboard settings Google leaves off (13 Nov 2026).** Number row, emoji fast-access
    row, clipboard auto-delete/screenshots, Autofill, and personal-dictionary shortcuts.
    <https://www.makeuseof.com/change-these-gboard-settings-android/>
53. **MakeUseOf — Samsung Keyboard vs Gboard (14 Nov 2026).** Emoji fast-access row, flick-key
    sensitivity scale (Low to High), Shift-tap case cycling, and gesture delete in practice.
    <https://www.makeuseof.com/samsung-keyboard-vs-gboard/>
54. **Android Authority — Gboard settings & replaced apps (25 Sep / 23 Oct 2026).** Number row,
    touch-and-hold symbols, personal-dictionary text-expansion shortcuts, and 5-icon toolbar edit.
    <https://www.androidauthority.com/gboard-settings-i-always-change-3723138/>
    <https://www.androidauthority.com/replaced-popular-android-apps-with-gboard-features-3713524/>
55. **PhoneArena & NewsBytes — Auto-switch after apostrophes (Jan–Feb 2026).** Testing in Gboard
    16.6 beta and default-on stable rollout in 16.7 under *Preferences → Shortcuts*.
    <https://www.phonearena.com/news/typing-on-android-is-about-to-get-faster-with-this-gboard-update_id177627>
    <https://www.newsbytesapp.com/news/science/gboard-s-latest-update-introduces-auto-switch-after-apostrophes/story>
56. **Android Authority — Dismiss button for clipboard suggestions (18 Aug 2026, APK teardown).**
    Cross icon spotted in Gboard `18.0.3` beta to dismiss clipboard/undo/redo strip chips.
    <https://www.androidauthority.com/gboard-clipboard-suggestions-dismiss-button-apk-teardown-3699618/>
57. **PhoneArena — Dual formatted / plain-text paste chips & 24h clipboard (21 Nov 2026, beta).**
    Gboard `18.8.0.10` beta formatted paste vs plain-text `T/` chip for the newest clipboard item.
    <https://www.phonearena.com/news/gboard-for-android-to-receive-two-massive-upgrades_id185009>
58. **Android Authority — Rambler voice correction list & contacts (5 Nov 2026, APK teardown).**
    Unreleased Gboard `18.6.3.10` beta controls for learning voice corrections and import/export.
    <https://www.androidauthority.com/gboard-rambler-corrected-words-contacts-apk-teardown-3732028/>
59. **TheLeaker — Gboard speed tricks (9 Aug 2026).** Slide-and-release from `?123`/`Shift`,
    spacebar cursor, gesture delete, and personal-dictionary shortcuts.
    <https://theleaker.com/gboard-tricks-type-faster/>

### Repository sources used for comparison

- [`README.md`](../README.md) — product positioning, offline claim, clipboard defaults, roadmap, licence.
- [`docs/OWNER-DECISIONS.md`](OWNER-DECISIONS.md) — layout/theme reference, toolbar and clipboard behaviour decisions.
- [`docs/KEYBOARD-UI-2026-11-13.md`](KEYBOARD-UI-2026-11-13.md) — suggestion row, toolbar compaction, clipboard pane contract.
- [`docs/HELIBOARD-GAP-ANALYSIS.md`](HELIBOARD-GAP-ANALYSIS.md) — theme count, layout count, gap table, shipped phase table.
- [`docs/THEME-GBOARD-DARK-2026-11-28.md`](THEME-GBOARD-DARK-2026-11-28.md) — Gboard-glass theme implementation and limitations.
- [`docs/ICON-SOURCING.md`](ICON-SOURCING.md) — no Google assets; original glyphs.
- [`src/main/kotlin/tribixbite/cleverkeys/Config.kt`](../src/main/kotlin/tribixbite/cleverkeys/Config.kt) — clipboard defaults, incognito switch, toolbar and form-factor configuration, `character_size`, `border_config`, `double_space_to_period`, `backspace_undo_autocorrect`.
- [`src/main/kotlin/tribixbite/cleverkeys/ToolbarConfig.kt`](../src/main/kotlin/tribixbite/cleverkeys/ToolbarConfig.kt) — 7 default buttons, `MAX_TOOLBAR_KEYS = 12`.
- [`src/main/kotlin/tribixbite/cleverkeys/customization/CommandRegistry.kt`](../src/main/kotlin/tribixbite/cleverkeys/customization/CommandRegistry.kt) — 247 commands incl. `undo`, `redo`, `case_cycle`, cursor/selection/editing commands.
- [`src/main/kotlin/tribixbite/cleverkeys/autofill/InlineAutofillUtils.kt`](../src/main/kotlin/tribixbite/cleverkeys/autofill/InlineAutofillUtils.kt) — API 30+ inline autofill chip support.
- [`src/main/kotlin/tribixbite/cleverkeys/UserDictionaryObserver.kt`](../src/main/kotlin/tribixbite/cleverkeys/UserDictionaryObserver.kt) & [`UserDictionaryWords.kt`](../src/main/kotlin/tribixbite/cleverkeys/UserDictionaryWords.kt) — query `WORD` and `FREQUENCY` only (no `SHORTCUT`).
- [`src/main/kotlin/tribixbite/cleverkeys/CaseCycle.kt`](../src/main/kotlin/tribixbite/cleverkeys/CaseCycle.kt) — lower → Title → UPPER command & Shift-tap selection logic (PR #126).
- [`src/main/kotlin/tribixbite/cleverkeys/TextEditPanel.kt`](../src/main/kotlin/tribixbite/cleverkeys/TextEditPanel.kt) — dedicated Text Editing D-pad pane (PR #119).
- [`src/main/kotlin/tribixbite/cleverkeys/MoreToolsPanelStyle.kt`](../src/main/kotlin/tribixbite/cleverkeys/MoreToolsPanelStyle.kt) — Tools UI Style Designer model & presets (PR #132).
- [`src/main/kotlin/tribixbite/cleverkeys/TextFontStyle.kt`](../src/main/kotlin/tribixbite/cleverkeys/TextFontStyle.kt) — 30 offline Unicode font styles (PR #114, PR #138).
- [`src/main/kotlin/tribixbite/cleverkeys/SmartAutoSpace.kt`](../src/main/kotlin/tribixbite/cleverkeys/SmartAutoSpace.kt) — leading-space suppression after openers & trailing-space swallowing before closers.
- [`src/main/kotlin/tribixbite/cleverkeys/KeyboardHeightPrefs.kt`](../src/main/kotlin/tribixbite/cleverkeys/KeyboardHeightPrefs.kt) — 4 per-orientation/foldable height sliders.
- [`src/main/kotlin/tribixbite/cleverkeys/emoji/EmojiGridView.kt`](../src/main/kotlin/tribixbite/cleverkeys/emoji/EmojiGridView.kt), [`EmojiGridDensity.kt`](../src/main/kotlin/tribixbite/cleverkeys/emoji/EmojiGridDensity.kt) & [`res/layout/emoji_pane.xml`](../res/layout/emoji_pane.xml) — search, skin tones, recents, kaomoji group, and configurable 5–9/row grid density (PR #137; XML keeps `columnWidth="45sp"` as fallback).
- [`src/main/kotlin/tribixbite/cleverkeys/gif/GifPackManager.kt`](../src/main/kotlin/tribixbite/cleverkeys/gif/GifPackManager.kt) — offline local ZIP GIF packs.
- [`AndroidManifest.xml`](../AndroidManifest.xml) — `INTERNET` permission and microphone handoff; confirms no `CAMERA`, `READ_CONTACTS`, or `SpellCheckerService`.
- [`build.gradle`](../build.gradle) — versioning (`2.0.0`, `-dev.<sha>`) and build model.

## Appendix B. Glossary

- **Gboard** — Google's proprietary virtual keyboard for Android and iOS.
- **Glide typing** — path-based typing where the user slides a finger across letters instead of tapping each key.
- **Clipboard tray** — a short-lived list of recently copied items; distinct from a persistent clipboard manager.
- **Pinned item** — a clipboard entry that survives the normal retention window until explicitly removed.
- **Incognito / private mode** — a keyboard state that suppresses learning and, depending on the implementation, limits suggestions or voice input.
- **Federated learning** — a training method in which model updates are computed locally and aggregated centrally; raw data is not necessarily uploaded.
- **Private AI Compute** — Google's description of isolated cloud processing for sensitive AI features; it is a privacy architecture, not a synonym for on-device processing.
- **Gemini Nano** — Google's family of small on-device models; availability is device-dependent.
- **Sign-to-text** — camera-based translation of sign language into text; Gboard's current implementation is ASL-to-English.
- **Material 3 Expressive** — Google's 2025–2026 design language for Android surfaces; Gboard's settings and shortcuts have been updated toward it.

---

*This document is a research snapshot, not a specification. Gboard's product behaviour can change
without notice; the repository's behaviour can change with its own release cycle. When the two
disagree with a live build, the live build wins — and the next revision of this document should say
so.*

---

## Appendix C. Behavioural inventory

This appendix is a completeness aid, not a scoreboard. It lists the behaviours examined while writing
the comparison and marks the relationship between the two keyboards. "Shared" means both implement
the behaviour, not that the implementations are equivalent; tuning, engine and reliability can still
differ materially. "Gboard-only" and "fork-only" mean the other keyboard has no equivalent feature,
not that the feature is necessarily better or worse.

| Area | Behaviour | Gboard | This fork | Relationship |
|---|---|---|---|---|
| Typing | Tap typing, autocorrect, next-word suggestions | Yes | Yes | Shared; different prediction engines |
| Typing | Glide typing | Yes, not for every language | Yes | Shared; fork uses an open ONNX gesture model |
| Typing | Gesture cursor (slide along the space bar) | Yes | Yes | Shared |
| Typing | Gesture deletion (slide left from backspace) | Yes | Yes | Shared; fork also adds swipe-delete undo |
| Typing | Personal dictionary / learned words | Yes, deletable | Yes, with import/export | Shared |
| Typing | Multilingual typing across enabled languages | Yes | Yes | Shared; correction depth differs |
| Typing | Handwriting recognition & stylus "Write in text fields" | Yes (language-dependent; stylus ink Android 14+) | No | Gboard-only |
| Typing | Morse Code input language | Yes (switch-access, since 2018) | No | Gboard-only |
| Typing | Screen-context personalisation / Proactive Assistance | Pixel 11 variant | No | Gboard-only |
| Typing | Double-space to period | Yes | Yes (`DOUBLE_SPACE_TO_PERIOD = true`) | Shared |
| Typing | Backspace to undo autocorrect | Yes | Yes (`BACKSPACE_UNDO_AUTOCORRECT = true`) | Shared |
| Typing | Sentence-level tap-to-undo autocorrect | Yes (Oct 2025, highlights changed words) | No (only reverts most recent autocorrect) | Gboard-only |
| Typing | Smart Compose (whole-phrase completion) | Yes, supported messaging apps | No | Gboard-only |
| Typing | Grammar check & system `SpellCheckerService` | Yes | No | Gboard-only |
| Typing | Personal dictionary text-expansion shortcuts (`SHORTCUT`) | Yes (e.g. `@@` → email) | Yes, since 2026-12-27 (`UserDictionaryWords.kt`, `UserDictionaryShortcuts.kt`) | Shared |
| Typing | Suggest Contacts | Optional (`READ_CONTACTS`) | No (permission not declared) | Gboard-only |
| Typing | Block / don't suggest offensive words toggle | Yes (separate typing & voice toggles) | No | Gboard-only |
| Typing | Auto-space after punctuation | Yes | Partial (`SmartAutoSpace` handles suggestions & closers only) | Divergent |
| Typing | Auto-switch to letters after apostrophe | Yes (16.7, Feb 2026) | No | Gboard-only |
| Typing | Flick down on top row for numbers | Optional (16.2, Oct 2025; 5-step sensitivity) | No (uses 8-way short swipes & hold popovers) | Divergent |
| Typing | Slide-and-release from `?123` / `Shift` | Yes | No | Gboard-only |
| Typing | Autocorrect on punctuation & space-dropped splits | Yes | Yes, since 2026-12-27 (PR #142, PR #147) | Shared |
| Editing | Dedicated Text Editing D-pad pane | Yes | Yes, since 2026-12-25 (`TextEditPanelView`, opened from Tools) | Shared |
| Editing | Keyboard-managed Undo / Redo history | Yes (15.0+, Mar 2025) | No (`undo`/`redo` emit host-app `Ctrl+Z`/`Ctrl+Y`) | Divergent mechanism |
| Editing | Case cycling (lower → Title → UPPER) | Tap Shift on selected text | Tap Shift on selected text (since 2026-12-26) & `case_cycle` command (`CaseCycle.kt`) | Shared |
| Autofill | Inline autofill chips (API 30+) | Yes | Yes (`InlineAutofillUtils`) | Shared |
| Autofill | Dedicated password & card browser panel | Yes (*Autofill with Google*, Aug 2025) | No | Gboard-only |
| OCR | Scan Text (camera viewfinder OCR) | Yes (Feb 2024) | No (`CAMERA` permission not declared) | Gboard-only |
| Voice | Voice typing | Yes | Yes | Shared mechanism; the fork delegates to the system recogniser |
| Voice | Minimisable Voice Toolbar (floating pill) | Yes (Mar 2025) | No | Gboard-only |
| Voice | Smart Edit voice commands (*"Change dog to cat"*) | Yes (Pixel 10+, 2025) | No | Gboard-only |
| Voice | Advanced punctuation and correction commands | Yes, device-dependent | Punctuation commands opt-in since 2026-12-17; correction commands not implemented | Shared subset; correction and formatting remain Gboard-only |
| Voice | Gemini-powered cleanup of dictated speech (Rambler) | Yes, Pixel-first | No | Gboard-only |
| Emoji / Media | Emoji search, recents, skin tones & kaomoji | Yes (kaomoji via Japanese/expression panel) | Yes (`emoji_pane.xml`, `EmojiGridView`) | Shared |
| Emoji / Media | Emoji fast-access row (strip above keys) | Optional toggle | No | Gboard-only |
| Emoji / Media | Inline emoji suggestions while typing | Yes | No | Gboard-only |
| Emoji / Media | Emoji Kitchen, Pixel Studio stickers & 3D emoji | Yes (Android 17 for 3D emoji) | No | Gboard-only |
| Emoji / Media | GIF search & picker | Cloud GIF search | Offline local ZIP packs (`GifPackManager`) | Deliberate architectural divergence |
| Clipboard | Quick-paste chips in suggestion strip | Yes (text, images, screenshots); `×` dismiss & dual formatted/`T/` paste in beta teardowns | No (opens full-height clipboard pane) | Divergent UX |
| Clipboard | Pinning entries | Yes | Yes | Shared |
| Clipboard | Tap to paste | Yes | Yes | Shared |
| Clipboard | Long-press item actions | Yes | Yes; labelled in all 21 locales and limited to the current tab's actions since 2026-12-17 | Shared |
| Clipboard | Multi-select bulk actions (add to Pinned/Todos, merge, clean, delete) | Bulk edit/delete | Yes | Shared |
| Clipboard | Swipe a row sideways to delete | Yes | Yes | Shared; fork offers a short undo window |
| Clipboard | Retention window | ~1 hour unpinned; pinned indefinitely | Unlimited, never expires | Deliberate divergence |
| Clipboard | Configurable retention | Beta only (1–24 hours) | Optional count/size limits | Divergent; Gboard's control is bounded |
| Clipboard | Paste only part of a clip (email, phone, number, address, date, time) | Yes, documented in its help | Yes, since 2026-12-17 | Shared; the fork detects the sections locally |
| Clipboard | Tags, to-dos, regex search, inline editing | No documented equivalent | Yes | Fork-only |
| Clipboard | Export / import of history | No documented path | Yes | Fork-only |
| Clipboard | Save recent screenshots into the tray | Optional setting | No | Gboard-only; reading recent screenshots needs media access, which this app never requests |
| Clipboard | Paste as plain text | Long-press option; beta shortcut | Command available; commits the clip's text directly since 2026-12-17 | Shared; different entry point |
| Clipboard | Full-text search across entries | Not documented | Yes | Fork-only |
| Search | In-keyboard web search | Removed around 2020 | Never present | Neither; not a current difference |
| Translation | In-keyboard translation panel | Yes, cloud-backed | No | Gboard-only |
| Customisation | Preset themes | Large curated gallery | 43 predefined themes | Shared category; breadth differs |
| Customisation | Custom photo background | Yes | No | Gboard-only; recorded gap |
| Customisation | Key borders & label/font size scaling | Yes (font size 85–200% in 16.0+) | Yes (`border_config`, `character_size` 0.5–2.0×) | Shared |
| Customisation | Emoji size / row-density slider | Yes (beta 18.0.3: 5–9 + `+` steps, live preview) | Yes, since 2026-12-27 (5–9 per row, `EmojiGridDensity.kt`; no `+` steps/preview) | Shared (minor polish gap) |
| Customisation | Hide comma / period bottom-row toggles | Yes (16.0+, Oct 2025) | No | Gboard-only |
| Customisation | Adjustable keyboard height | Yes (Settings + interactive Resize/reposition handle) | Yes (4 foldable-aware sliders; floating width knob only) | Shared; Gboard adds drag/lift handle |
| Customisation | Toolbar customisation | Drag-and-drop in overflow sheet (up to 5 visible) | Settings list (7 default, up to 12 in `ToolbarConfig`) | Different UX and slot cap |
| Form factors | One-handed mode | Yes | Yes | Shared |
| Form factors | Split keyboard | Device-dependent | Explicit toggle | Shared category; availability model differs |
| Form factors | Floating keyboard | Device-dependent | Explicit toggle | Shared category; availability model differs |
| Form factors | Physical keyboard floating/vertical toolbar | Yes (`Alt+1/2/3` shortcuts) | No | Gboard-only |
| Privacy | Incognito / private typing | Context-triggered; no general manual switch documented | Manual toggle, persisted until toggled off; per-field suppression for the incognito flag and for password/PIN fields | Deliberate divergence; the fork covers both signals |
| Privacy | Keyboard-side data collection | Documented, feature-specific flows | Local; microphone delegates to the system recogniser | Architectural divergence |
| Platform | Android TV and Wear OS builds | Yes | No | Platform scope |
| Platform | iOS build | Frozen since May 2022 | Not applicable | Platform scope |

Two entries deserve a caveat. "In-keyboard web search" is listed as absent from both because Gboard
removed it; it is a historical difference, not a current one. "Paste as plain text" looks like a
shared behaviour but is not identical: Gboard exposes it as a clipboard shortcut (and in beta a
dedicated plain-text paste button), while the fork exposes it as a command, so the interaction
differs even though the capability overlaps. The fork's command no longer trusts
`android.R.id.pasteAsPlainText`: that id is optional (Blink and Compose do not implement it) and
`performContextMenuAction` returns void, so the old route was a silent no-op in Chrome, WebView and
Compose fields. It reads the clip's coerced text and commits it, which is what "plain" means and
works in every editor ([`PASTE-PLAIN-DETERMINISTIC-2026-12-17.md`](PASTE-PLAIN-DETERMINISTIC-2026-12-17.md)).
