# Style

The look is that of AmicoScript 2.0 on the desktop (`web/src/app.css`): pale stone ground, one cobalt accent, quiet surfaces. [Theme.swift](Theme.swift) holds these values ready to use, and type-checks against the iOS 18 SDK. The dark palette was designed for iOS; the desktop has none.

This page is for iOS. Android has its own tokens, type and measurements in [ANDROID.md](ANDROID.md#style-guide).

## Colour

| Token | Light | Dark | Use |
|---|---|---|---|
| `canvas` | `#F2F3EF` | `#12181A` | Screen ground in A, sheets in B |
| `paper` | `#FBFBF9` | `#12181A` | Every ground and sheet in C |
| `surface` | `#FFFFFF` | `#1C2427` | Cards, inputs, player in A |
| `surfaceAlt` | `#E9ECE6` | `#283134` | Search field, secondary button, progress track |
| `border` | `#D8DCD5` | `#354043` | 1 pt separators |
| `mark` | `#B4BCB4` | `#5A6769` | Grabber, toggle off, waveform not yet transcribed. Never text |
| `ink` | `#1C2629` | `#ECEEE9` | Text, and the dock in C |
| `inkMuted` | `#55625F` | `#A7B2AE` | Secondary text |
| `brand` | `#2961C5` | `#8DB0F2` | Accent text, icons, waveforms |
| `brandFill` | `#2961C5` | `#2961C5` | Fill under white text |
| `brandMuted` | `#E3EBF8` | `#1E2F4E` | Line being played, progress card, small buttons |
| `field` | `#2961C5` | `#12294F` | Full-bleed ground in B; audio header in the adopted reader and correction layouts |
| `onFieldMuted` | `#DBE6FA` | `#DBE6FA` | Secondary text on `field` |
| `good` | `#1F7A4E` | `#6CC596` | Model ready |
| `warning` | `#8A5A0E` | `#E3B566` | Paused, interrupted |
| `danger` | `#A8322A` | `#F2A198` | Recording, errors, delete |
| `onDanger` | `#FFFFFF` | `#1C2427` | On a `danger` fill |
| `highlight` | `#F6E3A6` | `#F6E3A6` | Search match, with text `#1C2629` |

Text pairs used in the mockups measure at least 4.5:1 in both appearances; the tightest is `onFieldMuted` on `field` at 4.6:1. Do not put `inkMuted`, `brand` or `danger` on `field`. Colour never carries meaning alone: pair it with words or an icon. One accent only: no teal, gradients, or shadows.

## Type

The fonts are in `fonts/`, each with its OFL licence. Copy the chosen folder to `App/Fonts`, licence files included, and list the font files under `UIAppFonts` in `AppInfo.plist`. The app target bundles `App/` automatically; check the path the files get inside the app before filling in `UIAppFonts`.

| Variant | Interface | Transcript | Times and measures |
|---|---|---|---|
| A | IBM Plex Sans | IBM Plex Sans | IBM Plex Mono |
| B | Atkinson Hyperlegible Next | Literata | Atkinson, `.monospacedDigit()` |
| C | Atkinson Hyperlegible Next, titles in Literata 500 | Literata | Atkinson, `.monospacedDigit()` |

The PostScript names in `Theme.swift` were read with Core Text on macOS. Confirm each with `UIFont(name:size:)` on iOS, because `Font.custom` silently falls back to the system font on a wrong name.

| Role | Size and weight | Scales with |
|---|---|---|
| Large title | 34 bold (C: 42 serif medium) | `.largeTitle` |
| Screen title in the bar | 17 bold (B: 24 bold; C: 34 serif medium, below the bar) | `.headline` / `.title` |
| Sheet title | 24 bold (C: serif medium) | `.title2` |
| State title | 28 bold (B: 30; C: 34 serif medium) | `.title` |
| Body, row label, button | 17, medium for row labels, bold for buttons | `.body` |
| Transcript | 18, line height 1.5 (C: 20, line height 1.58) | `.body` |
| Secondary | 14 to 15 | `.subheadline` |
| Recording timer | A 68, B 104; C has it in the 17 pt status line | fixed, `minimumScaleFactor(0.6)` |

Line height is a multiple of the font size. In SwiftUI, set `.lineSpacing` to the difference between the target and the font's own line height. Titles above 30 pt use slight negative tracking, about -0.02 em. Sentence case everywhere.

## Space and shape

- Base step 4 pt. Screen gutter 16 (sheets 20, reading page in C 24).
- Cards: radius 16, horizontal padding 16. In C there are no cards: rows sit between hairlines.
- Rows: at least 52 high. List rows with several lines have 13 vertical padding.
- Main buttons: at least 52 high, generally full width, capsule corners. Cards and fields retain their own radii.
- Touch targets: at least 44 × 44, even when the icon is 24.
- Sheets: radius 28 (C: 20), grabber 38 × 5. Prefer system detents; the drawn height is the content height.
- On iPad and in landscape, centre content at a maximum width of 680. Grounds and fields still reach the edges.

## Components

- **Icons:** SF Symbols, medium weight, 22 to 24 pt. The drawn icons show the meaning, not the exact shape. Suggested: `magnifyingglass`, `slider.horizontal.3`, `mic`, `square.and.arrow.down`, `square.and.arrow.up`, `ellipsis`, `pencil`, `arrow.clockwise`, `trash`, `folder`, `tag`, `checklist`, `lock`, `wifi.slash`.
- **Buttons:** one primary per screen (`brandFill`, white). Secondary is `surfaceAlt` with `ink`. Destructive is `danger` with `onDanger`, only inside a confirmation.
- **Disabled:** 45% opacity plus a sentence saying why, when the reason is not obvious.
- **Progress:** a 6 to 10 pt bar with the percentage in words beside it. Use a spinner only when there is no measurable progress.
- **Waveform:** rounded 3 pt bars (B recording: 7 pt) drawn from real peaks. Until peaks exist, draw every bar at 3 pt. Heard, recorded or transcribed is the strong colour; the rest is `mark`, or white at 35% on `field`.
- **Confirmations:** title as a question naming the object, one sentence on the consequence, destructive action, then the safe one.

## Motion

Use system transitions. Sheets and pushes are the system's. The line being played changes with a 0.2 s ease, and new transcript text fades in over 0.25 s. In B the sheet follows the finger between its two heights. With Reduce Motion, replace movement with a fade. Nothing loops except the spinner.

## Accessibility

- All text scales. At accessibility sizes, rows stack title above duration, and paired buttons stack vertically.
- Each icon button has a label from COPY.md. The playing line has the `.isSelected` trait. Waveforms are hidden from VoiceOver.
- A transcript line reads as text, with "Play from 0:34" as its action. Time is spoken as minutes and seconds.
- Announce once: recording started, paused and saved; transcription finished or interrupted. Do not announce each percentage.
- In dark appearance and with Increase Contrast, separators use `inkMuted` at 50%.
