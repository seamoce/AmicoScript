# AmicoScript for iOS: design handoff

**Chosen variant: A — Library.** The library, recording flow and typography stay A. Per the updated direction, reading and correction use B’s cobalt waveform header and stone text panel; export uses a bottom drawer, and shared action buttons use B’s capsule shape. The rest of B and C remain references.

| Variant | Opens on | Idea | Screens |
|---|---|---|---|
| [A. Library](variant-a.md) | List of recordings | Cards, search on top, folders and tags, Import and Record always at the bottom | [45](screens/a) |
| [B. Recorder](variant-b.md) | A large record button on a cobalt field | Sound lives on cobalt at the top, text on a stone sheet below | [38](screens/b) |
| [C. Document](variant-c.md) | The latest transcript | A reading page. Voice fills it line by line, and waveform lines become text | [38](screens/c) |

## Read in this order

1. [BEHAVIOR.md](BEHAVIOR.md): what every screen does, which code backs it, what is missing from the core.
2. [STYLE.md](STYLE.md): colour, type, spacing, components, accessibility.
3. The file for the chosen variant: structure, navigation and measurements.
4. [COPY.md](COPY.md): every string, in English and Italian.

For Android, read [ANDROID.md](ANDROID.md): what changes from iOS, its 12 screens, Material 3 style guide and what still needs checking.

Each screen is in `screens/<variant>/` twice: a 390 × 844 pt `.png` to look at, and an `.html` with the exact sizes, colours and spacing. Read the HTML when you need a number. It is a drawing, not code to port.

### Chi parla? boards

| Platform | Save | Reader | Review |
|---|---|---|---|
| iPhone · 390 × 844 | [PNG](screens/speakers/ios-save.png) · [HTML](screens/speakers/ios-save.html) | [PNG](screens/speakers/ios-reader.png) · [HTML](screens/speakers/ios-reader.html) | [PNG](screens/speakers/ios-review.png) · [HTML](screens/speakers/ios-review.html) |
| Android · 412 × 892 | [PNG](screens/speakers/android-save.png) · [HTML](screens/speakers/android-save.html) | [PNG](screens/speakers/android-reader.png) · [HTML](screens/speakers/android-reader.html) | [PNG](screens/speakers/android-review.png) · [HTML](screens/speakers/android-review.html) |

These six drawings use local Plex fonts and the common [board styles](screens/speakers/boards.css). They show speaker labels only, not consent controls, marks, projects or quotes.

### Segni e note, phase 1

Screenshots of the built apps, not drawings: the iPhone 16e simulator and an Android emulator, on a seeded recording. The design is option 1 of the bookmarks and notes mockups ("Lettore più semplice"). The view's name, "Segni e note", is not confirmed yet.

| Platform | Tutto | Summary open | Segni e note | Note | Dark | Large text |
|---|---|---|---|---|---|---|
| iPhone | [PNG](screens/segni/ios-tutto.png) | [PNG](screens/segni/ios-riassunto-aperto.png) | [PNG](screens/segni/ios-segni-e-note.png) | [PNG](screens/segni/ios-nota.png) | [Tutto](screens/segni/ios-tutto-scuro.png) · [Segni](screens/segni/ios-segni-e-note-scuro.png) | [Tutto](screens/segni/ios-tutto-testo-grande.png) · [Segni](screens/segni/ios-segni-e-note-testo-grande.png) |
| Android | [PNG](screens/segni/android-tutto.png) | [PNG](screens/segni/android-riassunto-aperto.png) | [PNG](screens/segni/android-segni-e-note.png) | [Actions](screens/segni/android-azioni.png) · [Note](screens/segni/android-nota.png) | [Tutto](screens/segni/android-tutto-scuro.png) · [Segni](screens/segni/android-segni-e-note-scuro.png) | [Tutto](screens/segni/android-tutto-testo-grande.png) · [Segni](screens/segni/android-segni-e-note-testo-grande.png) |

## When sources disagree

BEHAVIOR.md wins on what happens, COPY.md on words, STYLE.md on tokens and the HTML on measurements. Some variant A images still show controls the app cannot back; BEHAVIOR.md lists them under "Do not build from the images".

## Rules

- Native SwiftUI, iOS 18+, Swift 6, no new dependency. Keep `NavigationStack`, system sheets, swipe back, the share sheet and the keyboard. Do not draw a status bar, home indicator or keyboard.
- Recordings and transcripts stay on the device. No analytics, remote fonts or network calls beyond the existing explicit model download.
- Never show a control that does nothing, invented progress, or a random waveform standing in for real audio.
- Do not change the checkpoint, stitching or engine code to serve the UI. Keep benchmark export working: it moves to Settings > Diagnostics.
- Do not change the default engine. It is Whisper Small; [BENCHMARKS.md](../BENCHMARKS.md) says what must be validated first.
- `Design/` stays outside the app target. Copy into `App/` only `Theme.swift` and the fonts of the chosen variant.

## Build order

1. Theme, fonts and String Catalog.
2. Core additions marked "all", each with tests in `Core/Tests`.
3. Library or home, then reading with playback.
4. Transcribing, paused and no-speech states.
5. Recording, recovery and import.
6. First run, models, settings, diagnostics.
7. Search, correction, versions, export.
8. Variant extras, such as folders and tags in A.
9. Dark appearance, Dynamic Type, VoiceOver, iPad and landscape.

Keep the app launchable after each step. Replace `WorkbenchView` only once every function it offers is reachable in the new UI.

## Done means

- The two commands in [the iOS README](../README.md#build-and-run) pass: the Simulator build and `swift test`.
- Every screen in the chosen folder has been compared with a Simulator screenshot in light appearance, and the four `-scuro` screens in dark.
- Checked at the largest accessibility text size, with VoiceOver and with Reduce Motion.
- Microphone, screen lock and transcription speed are checked on a real iPhone. The Simulator is not evidence for these; say so if it was not done.

## Where this came from

Mockups: <https://claude.ai/artifact/4c722uovjgcMwchH4EvXke> (private to Simone). Variant A was copied from that canvas on 15 December 2026, including its later change to IBM Plex and the folder and tag screens. Six A screens exist only here: `04-ottimizza`, `09-recupera`, `13-rinomina`, `25-scarta`, `37-versioni`, `44-in-corso-scuro`. The B and C screens here are newer than the canvas: they were corrected to match the app.

The logo comes from `images/logo.svg` at the repository root, which is cobalt (`#2961C5`) too. On iOS it uses the `brand` cobalt: `#2961C5` in light, `#8DB0F2` in dark. The app icon drops the hexagon so the mark stays legible at small sizes; its vector sources are in [icon](icon), exported at 1024 px to `AppIcon.appiconset`.
