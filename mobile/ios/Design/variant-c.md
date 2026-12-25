# Variant C: Document

Opens on the latest transcript, like a reading app. The most distinctive for reading, and the least direct with many files. Fonts: Literata for titles and transcripts, Atkinson Hyperlegible Next for controls. Images: [screens/c](screens/c).

The rule behind every screen: **voice is written on the page.** There are no cards, only paper, hairlines and lines of either waveform or text.

## Navigation

```
Latest document
 ├ index → all recordings → search, settings
 │        └ Import | Record
 ├ play → reading with playback
 ├ export, more → find, edit, versions, rename, delete
 └ record → recording → saved → transcribing
```

`07-home` and `25-leggi` are one screen, at rest and while playing. The index is a full-screen cover that closes onto the document last open. At launch show the last opened recording (`lastClip`); if it has no transcript, show its title, the length and Transcribe.

## Document: `07-home`, `25-leggi`

- Bar: index on the left; Export and More on the right.
- Title 42 Literata medium, then date and length. While playing, the title shrinks to 17 and the time of the active line appears on the right in `brand`.
- Text: 20 Literata, line height 1.58, gutter 24, 16 between paragraphs. No times in the text.
- **Paragraphs** join consecutive segments. Start a new one after a silence of 1.5 s or more, or at the first sentence end beyond 280 characters. They are only a display grouping: segment ids and times stay untouched.
- **Active line:** its words have a `brandMuted` ground, without padding or shadow, which would cover the descenders of the line above.
- **Tapping a line:** build each paragraph as one `AttributedString`, with a private link such as `amico-segment:12` on every segment, handled by `OpenURLAction`. Set the link colour to `ink`, with no underline. Give VoiceOver one element per segment through `accessibilityChildren`.
- Use a `LazyVStack` of paragraphs. One hour is well over a thousand segments.

## Dock

A floating `ink` bar, 64 high, radius 20, 16 from the sides. On a document: play, position bar with times, and Record. In the index: Import and Record. It inverts in dark appearance. Add bottom padding so that the last line can scroll clear of it. It has no speed or skip controls.

## Recording: `16-registra`, `17-pausa`

Serif title, status with the timer in `danger` or `warning`, then lines of waveform, 26 high and 15 apart, filling left to right like writing. Each bar is 0.25 s and each full line about 14 s. Show the latest nine lines and scroll older ones up. Discard, an `ink` pause button with its label, and Done at the bottom.

## Transcribing: `22-in-corso`, `23-interrotta`

The signature of this variant: **the text written so far, followed by the waveform of what is still to come.** When a window is saved, its text appears and the waveform gets shorter.

- Take the lines from the real peaks after `completedSeconds`, in `mark`. Show at most five to eight lines; the status line has the exact position.
- Follow the boundary between text and waveform unless the user scrolls.
- When paused, a `warning` rule with "Stopped at 32:04" sits on that boundary, and Resume is at the bottom.
- With Reduce Motion the change is a fade.

## Other screens

Titles are 34 serif below the bar. Rows sit between hairlines with no horizontal padding. The rename field is 22 serif with a 2 pt `brand` underline; search is the same at 28. Keep their labels for VoiceOver, since none is drawn.
