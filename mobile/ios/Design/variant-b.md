# Variant B: Recorder

Opens ready to record. Best for quick notes and interviews, weaker when most audio is imported. Fonts: Atkinson Hyperlegible Next, Literata for transcripts. Images: [screens/b](screens/b).

The rule behind every screen: **sound is on cobalt, text is on stone.** Top areas use `field` with white; content rises over them as a `canvas` sheet with 28 pt top corners.

## Navigation

```
Recorder
 ├ record button → recording → saved → transcribing
 ├ sheet, low: last two recordings and Import
 ├ sheet, high: all recordings → search, transcript
 └ settings → models, diagnostics
```

The home and `08-libreria` are one screen with the sheet at two heights. Dragging it, "See all" and "Back to the recorder" move between them. Build it inside the view rather than as a system `.sheet`, so that pushing a transcript and presenting real sheets still work. With VoiceOver, the two buttons are enough.

## Home: `07-home`

- Wordmark 20 bold on the left, Settings on the right, both white.
- Record button: a 180 pt white circle with a 76 pt cobalt microphone, inside rings of 236 and 290 (white at 14% and 9%). The whole 290 circle is tappable. On short screens and in landscape, shrink the rings first and never go below 120 pt.
- "Tap to record", 22 bold, below it.
- Sheet: two recent rows and Import. During a run it shows the running recording first and the button is dimmed with the reason in place of the label (`09-attiva`).
- Rows are separate `surface` cards, radius 16, 8 apart, with a 44 pt play circle in `brandMuted`. The circle and the row both open the transcript; the circle also starts playback.

## Reading: `25-leggi`

- On cobalt: title and position, a 64 pt waveform of the whole file that can be dragged to seek, then speed, −15, a 64 pt white play button, +15 and Export.
- On the sheet: time (14) in a 44 pt column and text (18 Literata) beside it. The active row has a `brandMuted` ground, radius 14. The time column must widen past one hour and with larger text.
- The cobalt area stays fixed while the text scrolls. In landscape, place it on the left.

## Recording: `16-registra`, `17-pausa`

Full cobalt. Status in the bar, timer 104 bold, waveform 250 high with 7 pt bars, then Discard, a 124 pt white pause button and Done. Paused: the waveform drops to white at 45%, and the word "Paused" replaces "Recording".

## Transcribing: `22-in-corso`, `23-interrotta`

The percentage at 88 bold on cobalt, over a waveform that fills with white as windows are saved. Text arrives on the sheet. When paused, the stopping point replaces the percentage, and Resume is a white button on cobalt.

## Other screens

First run, missing permission, failed download and no speech are full cobalt with the message at the vertical centre. Settings, models, diagnostics and new transcription have a short cobalt header, 24 bold title, and content on the sheet. Main buttons are capsules: white on cobalt, cobalt on stone.
