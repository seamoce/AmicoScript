Rules for UI work on the Android app. Sources are in `app/src/main/java/org/amicoscript/phase0/`; file names below are relative to it. For structure and measurements, read [ANDROID.md](../ios/Design/ANDROID.md). This file wins where they differ.

## Before code

- Design a visual change in the Subframe project "AmicoScript Android" as before and after pages. Write code only after Simone approves them.
- Design for phone portrait first, then phone landscape (`phoneLandscape()` in `ScreenMotion.kt`), tablet last.

## Look

- Colours and type are settled: do not propose a new palette or font. Everything is in `NotebookTheme.kt`.
- Take colours from `MaterialTheme.colorScheme` (`notebookLight`, `notebookDark`), or from `ReadingPalette` on the reader and other blue screens. No new `Color(0x…)` outside `NotebookTheme.kt`.
- Take text styles from `MaterialTheme.typography` (`notebookType`, IBM Plex Sans). Use `plexMono` for times and durations.
- Filled buttons use `cobaltButton()`: `cobalt` with white text in both themes. `recordingRed` is for recording and destructive actions.
- Corners come from the Material scale in `NotebookTheme.kt`: `chipShape` (8 dp), `rowShape` (12 dp), `cardShape` (16 dp), `dialogShape` and `sheetShape` (28 dp), or `CircleShape` for fully round. Floating buttons are round.
- Buttons are 48 dp high. The one main action across a screen or sheet uses `mainButton()`: 56 dp, and 48 dp in phone landscape.
- Progress bars are `NotebookProgress`, and `TranscriptionProgress` for a transcription in the library and the queue (`NotebookQueue.kt`): a small wave only while it works, flat when it stops, pauses or animations are off. Show a percentage only when it was measured. Settings-style lists use `SettingsGroup` and `SettingsRule` (`NotebookSettings.kt`).
- Icons are Material Symbols Rounded, weight 400: outlined, and filled only for what is on and for the player. They come from `Glyph`, drawn with `NotebookIcon` or `NotebookIconButton`. An icon inside another button gets `Modifier.iconTouch` (`IconMotion.kt`).
- The wave is made of fluid vertical bars, never a ribbon. Reuse `RecordingWave`, `RecordedWave`, `PlaybackWave` or `ListeningWave` (`NotebookWave.kt`).

## Menus and presses

- The ⋮ menus of the library and the reader use `NotebookGroupedMenu` (`NotebookMenus.kt`): at most three groups, an icon for every entry, and `error` only for deleting. Do not repeat there what a tab already opens.
- Build the other menus with `NotebookMenu` and `NotebookMenuItem`, never `DropdownMenu` directly. Entries are normal-weight `bodyMedium`. Bold is for titles and buttons; `bold = true` only marks the current choice in a list of values, such as playback speed.
- Clip every press effect to the element's shape: `clip(shape)` comes before `clickable`, `selectable`, `toggleable` or `combinedClickable`. A row that fills a clipped card needs no clip of its own.

## Notices and motion

- Send notices through `app.notices` (`PhaseApp.kt`). The only `SnackbarHost` is in `MainActivity.kt`; do not add another.
- A notice floats above the content. It never moves the content or covers a control.
- Nothing jumps. Entering a mode, such as selection in the library, must not shift text or change row heights.
- State changes fade in about 200 ms.
- Donation links, what's-new and update notices are discreet, appear once and never block the user. Donations unlock nothing.

## Guide

- Every user-visible change gets an entry in `Tip` (`UsageTips.kt`), with the version in `release`. The guide, what's new and the tips all read it from there: never write the same text twice.
- Only Listen, Swipe, Full, Minutes, Pinch and Select have examples. Each example plays by itself on real controls with invented data; all other entries are text only.
- When a change makes an entry wrong, update its text and any example in the same commit.
- A tip that shows by itself goes in `libraryTip` or `readerTips`. `firstTranscriptTips` is the short tour of the first transcript: keep it to three.
- Never rename a `Tip`: its name is saved on the phone.
- Only the buttons of `Spotlight`, Back, or the lit gesture itself put the light out. A touch in the dark does nothing.

## Models

- Every model download shows the wave scene of the introduction (`Onboarding` in `NotebookOnboarding.kt`), not a plain progress bar.
- A flow never closes by itself on success. It ends with a clear final state and a button.
- Every model says what it is good at, its limit and how long it takes, in plain words. Transcription models keep this text in `ModelGuide.kt`.
- Back every claim with [BENCHMARKS.md](BENCHMARKS.md). If something was not measured, do not claim it.

## Strings

- Add every string to `app/src/main/res/values/` and `app/src/main/res/values-it/`, in the file with the same name (`notebook.xml`, `product.xml`, `reader.xml` and so on). Do not hard-code user-visible text in Kotlin.
- Follow the copy rules in the [root AGENTS.md](../../AGENTS.md).

## Accessibility

- Touch targets are at least 48 dp. `NotebookIconButton` already is.
- Every icon button has a label. Give titles `heading()` and custom controls a `Role`.
- Check the largest text size: use `heightIn(min = …)` instead of a fixed height around text.
- With animations turned off in Android, nothing moves. Check `motionOff()` (`NotebookWave.kt`) before running a loop or a timed sequence.
- Check light and dark.

## Test

Run from `mobile/android`; setup is in [README.md](README.md):

```sh
./gradlew :app:testDebugUnitTest :app:lintRelease
```

`:app:connectedDebugAndroidTest` needs a phone or emulator: run it only when the task allows it.
