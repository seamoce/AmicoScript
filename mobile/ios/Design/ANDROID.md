# AmicoScript for Android: decisions and style guide

The same product as the iPhone app, translated into Material 3. This records page **D. Android (Material 3)** of the [design canvas](https://claude.ai/artifact/4c722uovjgcMwchH4EvXke) (private to Simone), as of 17 December 2026, and the choices made in its comments. There is no Android code yet. iOS comes first.

[BEHAVIOR.md](BEHAVIOR.md) still defines what the product does, except where this file differs. [STYLE.md](STYLE.md) covers iOS only; use the tokens below for Android.

## Platform

From the original mobile handoff, not the canvas: Kotlin and Jetpack Compose, with native audio and inference. Share transcript formats, fixtures and the benchmark method with iOS, not UI code. Choose the engine from measurements on Android devices. Recordings and transcripts stay on the phone.

## What changes from iOS

| | iPhone | Android |
|---|---|---|
| Search | Pull down to reveal | Always visible as a pill bar at the top; tapping it opens full-screen search |
| Filter | Tap the title, then a drawer | Button at the left of the search bar, then a modal bottom sheet |
| Active filter | The title changes, with a chip below | Chip with × inside the search bar |
| Record | Large button, centred at the bottom | Extended floating action button, bottom right |
| Import | Icon at the top | Icon in the search bar, beside "…" |
| Day groups | Today, Yesterday, then months | Same, each group in a rounded container |
| Recording with the screen locked | Live Activity | Foreground service notification |
| Transcription outside the app | Stops and can resume | Continues, with a notification |
| Interface type | IBM Plex Sans and Mono | Roboto and Roboto Mono, with Literata for reading |

## Screens

Copied from the canvas to [screens/android](screens/android): an `.html` with exact values and a `.png` at twice the 412 × 892 dp size. They show what was drawn; where [Deduced from the notes](#deduced-from-the-notes) differs, follow that section.

- **[`01-benvenuto`](screens/android/01-benvenuto.png)**: full cobalt ground, white logo, large serif title on the left, sans subtitle, white Start button at the bottom.
- **[`02-libreria`](screens/android/02-libreria.png)**: search bar with filter, Import and "…". Recordings are grouped by day. Each row has a tonal icon, title, duration, first words, time or date, folder chip and tags in cobalt. Record floats above the list.
- **[`03-filtro`](screens/android/03-filtro.png)**: the Filter sheet. Folders show their counts, including All recordings and No folder. Tags are outlined chips with counts. Actions are Clear and "Show 24 recordings".
- **[`04-filtrata`](screens/android/04-filtrata.png)**: the filter button gains a tonal ground and the folder or tag becomes a chip in the bar; its × removes it. Day groups stay.
- **[`05-cerca`](screens/android/05-cerca.png)**: full-screen search with Back and Clear, a result count, and the matched word highlighted in each excerpt.
- **[`06-registra`](screens/android/06-registra.png)**: status chip, large timer, waveform. Discard on the left, Stop and save in the centre, Pause on the right.
- **[`07-ricevuto`](screens/android/07-ricevuto.png)**: audio shared from another app opens a bottom sheet with the file name, source, duration, title and folder. The audio is saved as soon as the sheet opens.
- **[`08-in-corso`](screens/android/08-in-corso.png)**: large title, progress in cobalt, text written so far, placeholder lines for the rest, Pause at the bottom.
- **[`09-titolo`](screens/android/09-titolo.png)**: the reader. Title, waveform, 1×, −15, Play/Pause, +15 and Export stay fixed on cobalt. The transcript scrolls below on a light sheet, with the line being played highlighted. The suggested title sits above the text.
- **[`10-blocco`](screens/android/10-blocco.png), [`11-blocco-pausa`](screens/android/11-blocco-pausa.png)**: recording notification with elapsed time. Pause or Resume, plus Stop and save. Tapping it returns to the app. When paused, the microphone is off.
- **[`12-blocco-trascrizione`](screens/android/12-blocco-trascrizione.png)**: transcription notification with percentage, progress bar and Cancel.

## Rules carried over

- Recording starts at once. Vibrate when the microphone is really active. In the first 5 seconds, Discard needs no confirmation.
- Most recordings start inside AmicoScript, so Record is the main action. WhatsApp and other messaging apps arrive through Share; Import is for saved files.
- Filter by one folder or one tag at a time. Search stays inside the active filter. Adding a recording clears it.
- The title is the date until transcription ends. Then a suggested title may appear: "Use this title" accepts it, "Change" edits it, and ignoring it keeps the date.

## Style guide

### Colour

Cobalt stays the only accent. Two palettes are in use. **Material** covers the library, search, sheets, recording and notifications. **Reading** covers the reader and transcription, and keeps the stone tokens of [STYLE.md](STYLE.md).

The canvas gives the values; the Material role names are our mapping.

| Material role | Light | Use |
|---|---|---|
| `primary` / `onPrimary` | `#2961C5` / `#FFFFFF` | Record, Stop, filled buttons, tags, waveform |
| `primaryContainer` / `onPrimaryContainer` | `#D9E2FF` / `#001945` | Row icon, active filter button, search match |
| `secondaryContainer` / `onSecondaryContainer` | `#DCE2F9` / `#151B2C` | Folder chip, selected row, Pause |
| `surface` / `onSurface` | `#FAF8FF` / `#1A1B20` | Screen ground and text |
| `onSurfaceVariant` | `#44474F` | Secondary text and icons |
| `surfaceContainerLow` | `#F1F0F7` | Day group |
| `surfaceContainer` | `#EEEDF4` | Bottom sheet, notification |
| `surfaceContainerHigh` | `#E8E7EF` | Search bar, Discard, file card |
| `surfaceContainerHighest` | `#E2E2E9` | Secondary button in a notification |
| `outline` / `outlineVariant` | `#757780` / `#C5C6D0` | Fields, tag chips and grabber / dividers, progress track |
| `error` | `#BA1A1A` | Recording dot |
| `errorContainer` / `onErrorContainer` | `#FFDAD6` / `#410002` | Recording chip |
| `scrim` | `#1A1B20` at 32% | Behind sheets |

| Reading token | Light | Use |
|---|---|---|
| `field` / `onFieldMuted` | `#2961C5` / `#DBE6FA` | Player and Welcome ground / player time |
| `canvas` | `#F2F3EF` | Transcript sheet |
| `paper` | `#FBFBF9` | Transcription in progress |
| `surface` / `border` | `#FFFFFF` / `#D8DCD5` | Suggested title card |
| `surfaceAlt` | `#E9ECE6` | Secondary button, placeholder lines |
| `ink` / `inkMuted` | `#1C2629` / `#55625F` | Text / line times |
| `brandMuted` | `#E3EBF8` | Line being played |

Text on the Welcome button is `#1D4A9A`. The text pairs checked measure at least 4.6:1; the tightest is `onFieldMuted` on `field`.

### Type

Roboto for the interface, Roboto Mono for durations, counts and timers, Literata for transcripts and reading titles. Bundle Literata, and Roboto Mono if it is used; never fetch fonts at run time. Sizes are in sp, as size/line height.

| Role | Style |
|---|---|
| Welcome title / subtitle | Literata 500, 50/54, −1 tracking / Roboto 21/30 |
| Recording timer | Roboto Mono 57/64 |
| Transcription title / text | Literata 500, 34/41 / Literata 20/31 |
| Transcript line | Literata 18/27 |
| Suggested title | Literata 500, 20/26 |
| Reader bar title | Literata 500, 17/24 |
| Sheet title | Roboto 22/28 for Filter, 24/32 for shared audio |
| Notification time | Roboto Mono 22/28 |
| Row title / body | Roboto 500 / 400, 16/24 |
| Excerpt, group heading, button, chip | Roboto 14/20; 500 except the excerpt |
| Duration and counts | Roboto Mono 14/20 |
| Time, folder, tag, field label | Roboto 12/16 |

### Space and shape

| Element | Measurements, in dp |
|---|---|
| Screen gutter | 16; sheets 24; transcription 24; Welcome 28 |
| Search bar | 56 high, radius 28; icon buttons 48 |
| Day group | Radius 24; heading inset 28; rows padded 12 × 16; divider inset 72 |
| Row icon | 40 circle, 22 glyph |
| Folder chip in a row | 24 high, radius 8 |
| Filter chip | 32 high, radius 8 |
| Record button | 56 high, radius 16, 16 from the right and 24 from the bottom |
| Recording controls | Stop 96, radius 28; Discard and Pause 56 circles |
| Recording waveform | 4 wide bars, 4 apart, up to 80 high |
| Bottom sheet | Top radius 28; grabber 32 × 4 |
| Filter row | 48 high, radius 12 |
| Sheet and notification buttons | 40 high, radius 20 |
| Text field | Outlined, 56 high, radius 4 |
| Player | Play/Pause 64 circle; waveform 64 high, 3 wide bars every 6 |
| Transcript sheet / line | Top radius 28 / radius 14 |
| Suggested title card | Radius 16; buttons 44 high |
| Main button | Transcription 52 high; Welcome 56; both fully rounded |

Touch targets are at least 48 × 48 dp. The 44 dp player and suggested-title buttons need a larger hit area.

### Components and accessibility

- Prefer Material 3 components: search bar, modal bottom sheet, extended FAB, chips, outlined text field. Use Material Symbols, usually at 24 dp.
- Only Record, Stop, sheets and notifications have a shadow. Day groups rely on tone.
- The system draws the notification and lock screen. The mockup shows content and actions, not a custom layout.
- Draw waveforms from real audio and show only real progress.
- Colour never carries meaning alone. Label every icon button for TalkBack and let all text scale.

## Copy

Strings as drawn, in Italian, before the corrections in [Deduced from the notes](#deduced-from-the-notes). Add English when they move to [COPY.md](COPY.md).

| Where | Text |
|---|---|
| Search bar | Cerca nelle registrazioni |
| Filter sheet | Filtra · Cartelle · Tutte le registrazioni · Senza cartella · Tag · Azzera · Mostra 24 registrazioni |
| Search results | 3 registrazioni nel testo |
| Recording | Registrazione · Scarta · Ferma e salva · Pausa |
| Shared audio | Audio da un’altra app · Da WhatsApp · Titolo · Cartella · Dopo la trascrizione ti proponiamo un titolo dal testo. · Annulla · Salva e trascrivi |
| Transcription | Scrivo: 62%, 14:54 di 24:03 · Metti in pausa |
| Suggested title | Titolo suggerito · Usa questo titolo · Cambia |
| Notification, recording | Registrazione in corso · Il microfono è attivo. Tocca per tornare all’app. · Pausa · Ferma e salva |
| Notification, paused | Registrazione in pausa · Il microfono è spento finché non riprendi. · Riprendi · Ferma e salva |
| Notification, transcription | Trascrivo l’audio · Tutto avviene su questo telefono. · Annulla |

## Deduced from the notes

The drawings and notes disagree in places, and some screens are missing. These are our conclusions. Simone has confirmed only Pause so far.

| Question | Conclusion | Evidence |
|---|---|---|
| Does transcription continue outside the app? | Yes, with a notification. Replace "Tieni l’app aperta" with "Puoi uscire dall’app. Ogni riga scritta è già salvata." | The notes for `08` and `12` both say so. The drawn sentence matches the iOS copy |
| Pause or Cancel? | Pause in the app and in the notification. Saved text stays and can be resumed | `08` has "Metti in pausa" and says every line is saved. Confirmed by Simone on 17 December 2026, replacing the Cancel drawn in `12` |
| How does the shared audio sheet close? | "Non ora" and "Trascrivi" | Its note says the audio is saved when the sheet opens. [COPY.md](COPY.md) uses these words for saved audio |
| When is a filter applied? | Choosing a folder or tag updates the count on "Mostra"; that button applies it. Clear returns to all recordings | The note for `03` names both buttons. One choice at a time comes from [variant A](variant-a.md) |
| What does Import open? | The system file picker, then New transcription | The comments keep Import for saved files; shared audio has its own route |
| What follows Start? | Model choice, download and setup, then the library | The `01` note says "here" Start opens the library, which we read as a prototype shortcut. Transcription needs a model |
| What is on Welcome? | The white logo instead of the arrow, with all text in the phone’s language | The `01` note asks for a white logo |
| Where do suggested titles come from? | An on-device model when available. Otherwise keep the date and show no card | The comments recommend this for iOS and reject using the first sentence. No Android model is chosen |
| Do colours follow the wallpaper? | No, cobalt is fixed | Every screen uses the brand cobalt |

### Screens not drawn

Take behaviour from [BEHAVIOR.md](BEHAVIOR.md) and translate the control:

| Screen | Android form |
|---|---|
| Recording paused | `06` with a "In pausa" chip, still waveform, and Resume in place of Pause |
| Save after recording | The `07` sheet without the file card, titled "Registrazione salvata" |
| Empty library, no results, no speech | Message and one action in the centre; the search bar stays in the library |
| Row actions | Long press selects; a contextual top bar offers Move, Tag, Delete and, for one item, Rename |
| Move, tags, export, versions | Modal bottom sheet like `03` |
| Delete and discard | Material alert dialog; the safe action is always present |
| Find and correct | Built on the `09` reader, keeping the cobalt player |
| Settings, models, diagnostics | Full screens with a top app bar and grouped rows in `surfaceContainerLow` |
| Stopped transcription | `08` with the reason and "Riprendi da 32:04" |
| Summary | Above the transcript, below any suggested title |
| Dark theme | Reading tokens from the dark column of [STYLE.md](STYLE.md). Generate the Material roles from `#2961C5`, then check contrast |
| Tablet and landscape | Content at most 680 wide, as on iOS |

## To check on a real phone

- A long transcription finishes in the background within Android’s foreground service limits. If the system stops it, offer Resume from the last saved point.
- WhatsApp lists AmicoScript as a share target, and its Opus voice messages import.
- Recording continues with the screen locked, and Pause and Resume work from the notification. Also check what happens when notifications are denied.
- The start vibration is felt and does not spoil the recording.
