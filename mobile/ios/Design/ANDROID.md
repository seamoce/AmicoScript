# AmicoScript for Android: decisions and style guide

The same product as the iPhone app, translated into Material 3. This records page **D. Android (Material 3)** of the [design canvas](https://claude.ai/artifact/4c722uovjgcMwchH4EvXke) (private to Simone), as of 17 December 2026, and the choices made in its comments. The app is in [`mobile/android`](../../android).

> **Updated later on 17 December 2026:** Simone asked for the same look as the iPhone app. Colour, type, cards, the recorder and Welcome now follow [STYLE.md](STYLE.md) and the shipped iOS app; navigation and controls stay Material 3. The drawings in `screens/android` still show the earlier lavender, Roboto and Literata look: use them for structure only.

[BEHAVIOR.md](BEHAVIOR.md) still defines what the product does, except where this file differs. [STYLE.md](STYLE.md) is the source for colour and type on both platforms.

## Platform

From the original mobile handoff, not the canvas: Kotlin and Jetpack Compose, with native audio and inference. Share transcript formats, fixtures and the benchmark method with iOS, not UI code. Choose the engine from measurements on Android devices. Recordings and transcripts stay on the phone.

## What changes from iOS

| | iPhone | Android |
|---|---|---|
| Search | Pull down to reveal | Always visible as a pill bar at the top; tapping it opens full-screen search |
| Filter | Tap the title, then a drawer | Button below the search bar (beside it in phone landscape), then a modal bottom sheet |
| Active filter | The title changes, with a chip below | Chip with × inside the search bar |
| Record | Large button, centred at the bottom | Extended floating action button, bottom right |
| Import | Icon at the top | Button below the search bar (beside it in phone landscape) |
| Day groups | Today, Yesterday, then months | Same, each group in a rounded container |
| Recording with the screen locked | Live Activity | Foreground service notification |
| Transcription outside the app | Stops and can resume | Continues, with a notification |
| Interface type | IBM Plex Sans and Mono | Same, bundled |

## Screens

Copied from the canvas to [screens/android](screens/android): an `.html` with exact values and a `.png` at twice the 412 × 892 dp size. They show what was drawn; where [Deduced from the notes](#deduced-from-the-notes) differs, follow that section.

- **[`01-benvenuto`](screens/android/01-benvenuto.png)**: superseded by the iPhone layout.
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

### Who’s speaking?

The [speaker boards](README.md#chi-parla-boards) use this same palette and Plex typography. Save/review uses a Material 3 modal bottom sheet: keep the existing folder field if available, then offer people chips before the save actions. The reader keeps its cobalt header and shows the review card on the stone panel above the transcript. The speaker sheet scrolls its cards independently of the confirmation button; press and hold a line to choose a voice or to correct the text. Setup and recording audio are separate: only the optional pinned model pack uses the network, and only on request.

## Rules carried over

- Recording starts at once. Vibrate when the microphone is really active. In the first 5 seconds, Discard needs no confirmation.
- Most recordings start inside AmicoScript, so Record is the main action. WhatsApp and other messaging apps arrive through Share; Import is for saved files.
- Filter by one folder or one tag at a time. Search stays inside the active filter. Adding a recording clears it.
- The title is the date until transcription ends. Then a suggested title may appear: "Use this title" accepts it, "Change" edits it, and ignoring it keeps the date.

## Style guide

### Colour

Cobalt stays the only accent and colours never follow the wallpaper. Use the light and dark tokens of [STYLE.md](STYLE.md) on every screen. `NotebookTheme.kt` maps them to Material roles:

| Material role | iPhone token | Use |
|---|---|---|
| `surface` / `onSurface` / `onSurfaceVariant` | `canvas` / `ink` / `inkMuted` | Screen and sheet ground, text, secondary text |
| `surfaceContainerLow` to `High` | `surface` | Cards, menus, dialogs, file card |
| `secondaryContainer`, `surfaceContainerHighest` | `surfaceAlt` | Search bar, secondary buttons, tracks |
| `primary` | `brand` | Accent text, icons, waveform |
| Fixed cobalt with white text | `brandFill` | Filled buttons and Record, in both appearances |
| `primaryContainer` | `brandMuted` | Line being played |
| `outline` / `outlineVariant` | `mark` / `border` | Non-text marks / dividers |
| `tertiary` | `warning` | Paused and unfinished |
| `error` | `danger` | Recording, errors, delete |

Search matches use `highlight`. The player uses `field` and `onFieldMuted`.

### Type

IBM Plex Sans for the interface and transcripts, IBM Plex Mono for times, durations and the timer, at the iPhone sizes in sp. The files are the ones in `ios/App/Fonts`; never fetch fonts at run time. Row and bar titles are 17 bold, transcript lines 18/27, the recording timer 68 medium, Welcome 40 bold.

### Space and shape

| Element | Measurements, in dp |
|---|---|
| Screen gutter | 16; sheets 24; transcription 24; Welcome 28 |
| Search bar | 56 high, radius 28; icon buttons 48 |
| Day group | White card, radius 16; heading inset 28; rows padded 13 × 16; divider inset 16 |
| Folder chip in a row | 24 high, radius 8 |
| Filter chip | 32 high, radius 8 |
| Record button | 56 high, fully rounded, 16 from the right and 24 from the bottom |
| Recording controls | Stop 88 circle on `danger`; Discard and Pause 56 circles |
| Recording waveform | 45 slots, 3 wide bars, up to 170 high; above the timer |
| Bottom sheet | Top radius 28; grabber 32 × 4 |
| Filter row | 48 high, radius 12 |
| Sheet buttons | 52 high, full width, stacked, fully rounded |
| Text field | Outlined, 56 high, radius 4 |
| Player | Play/Pause 64 circle; waveform 64 high, 3 wide bars every 6 |
| Transcript sheet / line | Top radius 28 / radius 12 |
| Suggested title card | Radius 16; buttons 44 high |
| Main button | 52 high, fully rounded |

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
| What is on Welcome? | The iPhone layout: cobalt logo on stone, bold title, three facts, Start | Simone asked for the iPhone look on 17 December 2026 |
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
| Dark theme | The dark column of [STYLE.md](STYLE.md), mapped as above |
| Tablet and landscape | Content at most 680 wide, as on iOS |

## To check on a real phone

- A long transcription finishes in the background within Android’s foreground service limits. If the system stops it, offer Resume from the last saved point.
- WhatsApp lists AmicoScript as a share target, and its Opus voice messages import.
- Recording continues with the screen locked, and Pause and Resume work from the notification. Also check what happens when notifications are denied.
- The start vibration is felt and does not spoil the recording.
