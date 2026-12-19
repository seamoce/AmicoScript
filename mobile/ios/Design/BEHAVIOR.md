# Behaviour and code mapping

Applies to all three variants. Screen names are the file names in `screens/<variant>/` without the number. Checked against `mobile/ios` on 15 December 2026 at 17:45, while another agent was editing it: re-read the code before relying on a detail.

## What exists today

`Workstation` (`App/Workstation.swift`) is the single `@MainActor @Observable` model and runs **one operation at a time**. `RecordingPlayback` and `MicrophoneCapture` are in `App/AudioControls.swift`. Storage, search and export are in `Core/Sources/AmicoCore`.

| `Workstation.Phase` | Screen |
|---|---|
| `.idle` | Whatever the user opened |
| `.importing`, `.savingRecording` | Small progress in place; controls disabled |
| `.requestingMicrophone`, `.recording` | `registra` |
| `.downloading(value)` | `download`, with the real value |
| `.firstLoad` | `ottimizza`: no percentage, because none is available |
| `.warmLoad` | `in-corso` with "Preparing the model" and a spinner |
| `.transcribing` | `in-corso`; progress is `job.completedSeconds / clip.duration` |
| `.pausing` | `in-corso` with the button disabled and "Pausing" |

While `busy`, `selectClip`, `selectEngine`, recording, importing and playback are unavailable. This is why `attiva` dims other rows and Record. Opening another transcript during a run needs viewing separated from running; that is a later improvement, not part of this work.

## Screens

### First run
- `benvenuto`: shown automatically once for an empty library with no pending captures and no prepared model. Start opens `modello`. Settings → Welcome revisits the introduction without restarting model setup.
- `modello`: preselects `model.engine`. The main button names the selected engine and calls `selectEngine` then `prepare()`.
- `download`, `ottimizza`: the full-screen Preparation flow shows real download progress, then a spinner during local setup. Cancel calls `stop()`. Completed partial downloads are reused, so do not promise a restart from zero. On success return to Models or New transcription, or to the library from first run.
- `offline`: show the connection-specific message when the download fails offline. For another preparation failure, show a general title and the error detail. Retry stays in Preparation; Later goes to the library from first run, otherwise back to the screen that opened Preparation.

### Finding recordings
- `vuota`: no clips and no pending recordings.
- `home` / `libreria`: newest first; in A, grouped under Today, Yesterday and then by month, with the year when it is not the current one. Recordings without a date come last. Title, duration, date and, in A, the first words of the preferred run. With no transcript, show "Not transcribed". With an unfinished run, show "Saved up to 32:04".
- `attiva`: the running recording first, with progress. Tapping it opens `in-corso`.
- `recupera`: one card per `pendingRecordings` entry. Resume is offered when finalized parts can be appended to, Save keeps the playable audio, and Delete asks first. If `duration` is nil the file cannot be read: offer only Delete and say it is incomplete. Recovery is visible even with a folder or tag filter selected.
- `cerca`: `searchLibrary`, with the existing 150 ms delay and cancellation. It returns **one result per recording**. Opening it goes through `openLibraryHit`, then scrolls to the segment and seeks without starting playback. Keep this exact-run behaviour.
- `niente`: no results.
- `azioni`: long press for every action; swipe left for Delete and Move, right for Rename. No swipes while selecting or during a run. Tap always opens the recording.
- `rinomina`: trims spaces; an empty title disables Save.
- `elimina`: removes the audio and every version. Not available for the recording in use.

### Recording and importing
- `registra`: starts at once, after the system permission prompt. A short vibration confirms that the microphone is on; iOS mutes haptics while recording, so they are allowed only for that moment. The waveform shows recent microphone peaks. Under screen lock, a Live Activity shows status, elapsed time and occasional snapshots of those peaks when iOS allows it. Pause leaves the app closed. Resume requires authentication and opens the recorder; Done opens the save screen. The card follows the recorder screen: `canvas` ground, Plex Mono timer, `brand` waveform. The app sends its appearance with each update, because the Lock Screen always reports dark. A stale card has no controls.
- `pausa`: the timer stops, the current audio part is closed, and paused time is excluded. Resume starts a new part. Done saves the playable parts as one clip.
- `scarta`: in the first 5 recorded seconds, Discard and the close button act at once when capturing, to undo a mistaken tap. When paused or after 5 seconds both ask first. "Keep recording" returns to the state the user was in.
- `salva`: slides up over the stopped recorder after Done. The file is **already saved** at this point. The drawer sets a title and people and offers Save and transcribe or Save only; closing or swiping it down returns to the library without starting a transcription.
- If an audio session interruption arrives while capturing, pause the draft and explain how to resume. Never reopen the microphone automatically after the call. A call while already paused leaves the current draft unchanged.
- `microfono`: permission denied. Open Settings uses `UIApplication.openSettingsURLString`.
- `prepara`: after an import, and for Transcribe again. Import opens the system file picker first (`.wav`, `.mpeg4Audio`). Choosing an engine that is not set up changes the button to "Download <engine>".

### Transcribing
- `in-corso`: segments appear as each 26 s window is saved. Follow the new text unless the user has scrolled up. Keep the display awake, as now. Pause calls `stop()`.
- `interrotta`: `job` not complete. Explain by `stopReason`: `.background`, `.user`, `.failed` (strings in COPY.md). Saved text can be read and played. Resume calls `start(resume: true)`.
- Leaving the app stops the run through `stop(reason: .background)`. Never promise background transcription.
- A `JobError.checkpointVersion` cannot resume: offer Transcribe again.
- `silenzio`: run complete with no segments.

### Speaker labels

- People belong to a recording. The save sheet lists Me and any names added. The chip count is sent to clustering when set; old recordings and imports without added people use automatic counts.
- The optional model is a separate explicit download. A complete transcript remains usable even if speaker separation is canceled or fails. One detected voice never triggers a review. For a version with no result, the reader offers setup or an explicit local pass.
- The reader shows the best guess until Review confirms it; unnamed voices are numbered by first appearance. Me is muted and other labels are cobalt. Long press retains correction and adds voice reassignment. Review can be reopened from More after confirmation.
- Review plays a bounded sample without other detected voices. Selecting a taken name swaps assignments; merge keeps the destination name when it has one. Only Use these names saves the sheet’s draft. Edits are saved per version and carried to a new multi-voice result using overlapping turns and original line times rather than arbitrary cluster IDs. All text exports include the names displayed in that version.

### Reading
- `leggi`: a fixed cobalt player shows a seekable waveform derived from the local file. Tapping a line plays from its start. The transcript drawer highlights the last segment whose start is not after the playhead. Follow it until the user scrolls, then show a "Back to the current line" button. The drawer can expand without hiding the waveform. The on-device summary appears above the transcript. A note’s timestamp plays its source; figures are shown as transcript excerpts rather than rewritten. Show when the model omitted passages. If it declined a pass and no usable notes remain, explain that Apple Intelligence declined instead of offering a retry. Regenerating keeps the previous summary until replacement succeeds.
- `trova`: searches the open run, ignoring case and accents. Arrows wrap around. "1 of 2" counts matches, not lines.
- `modifica`: edits the active line; with none active, use the first line. Preview and seek inside that line’s audio without leaving the editor. Restore original appears only on an edited line. An empty text disables Save.
- `esporta`: a bottom drawer chooses TXT, Markdown or SRT before opening the system share sheet. Transcript JSON is available only in an internal build with the export flag. "Include times" affects TXT and Markdown only. Copy places plain text on a pasteboard marked `.localOnly`. Delete temporary export files afterwards.
- `altro`: Versions appears only when there is more than one run.
- `versioni`: every run of the recording across both engines, newest first: engine, then "Complete" or "Stopped at 12:08". Choosing one calls `selectEngine` and `selectRun`.

### Settings
- Appearance offers System (default), Light, and Dark. The choice is saved on the device and applies throughout the app.
- Welcome reopens the introduction. About shows the version and build, project and support links, model sources, and open-source acknowledgments. Bundled license texts are readable offline; external references open only when tapped.
- `modelli`: status of both engines. Remove applies to the engine in use and is confirmed in `rimuovi`.
- `diagnostica`: everything the current workbench measures: download, first load, warm load, processing time, real-time factor, wall time, peak memory, thermal state and battery. "Unavailable" when nil. Includes the word-timings toggle and benchmark export. A separate Share session report action opens the system share sheet for recent playback, app state and summary events. It works without a benchmark, keeps only 128 events in memory and never includes audio, text, file names or raw errors.
- Show `model.error` as a dismissible message on the screen where the action happened, never only in Settings.

## Missing from the core

| # | For | Work |
|---|---|---|
| 1 | all | **Dates.** `Clip` has none. Add `createdAt: Date?` to the payload, set on import and from `draft.createdAt`. Old clips decode as nil: show no date, do not invent one. |
| 2 | all | **Titles.** Add `title: String?`; display it, or `name` without its extension. `renameClip` updates the payload and the clip's row in `library_fts` in one transaction. Keep `name` as the original file name. |
| 3 | all | **Delete a recording.** In one transaction remove its index rows, checkpoints, jobs and clip, then the audio file. If the file removal fails, retry at launch. That clean-up must skip assembled or legacy audio with a marker in `PendingCaptures`. Unassembled parts live beside their marker in `PendingCaptures`. |
| 4 | all | **Corrections.** New table `segment_edit(jobID, segmentID, text)`. Never rewrite checkpoints. Apply edits in `segments(jobID:)`, export and search. Export an edited segment with empty `words`, because its timings no longer match. |
| 5 | all | **Recording controls.** Discard, pause, resume and live level metering are implemented. Elapsed time comes from the recorder, so pauses are not counted. |
| 6 | all | **Library summary.** One query returning, per clip, the preferred run's first words, completion and stop reason. Do not load every transcript to draw the list. |
| 7 | all | **All runs of a clip.** `jobs(clipID:engine:)` filters by engine; add a version without it. |
| 8 | all | **TXT without times.** `TranscriptFormat.txt` always writes them. Keep that as an option. |
| 9 | all | **Waveform peaks.** Reading and correction compute saved-audio peaks off the main actor, using bounded chunks and an in-memory cache. Live recording levels are not cached. |
| 10 | A, B | **Player.** Skip 15 s back and forward, and speed 1×, 1.25×, 1.5×, 2× through `AVAudioPlayer.enableRate`. C has play, pause and the position bar only. |
| 11 | A | **Folders and tags.** See [variant-a.md](variant-a.md#folders-and-tags). |

Add tables with new GRDB migrations; never edit the two that exist. Test each one against a database created by the previous version.

## Do not build from the images

These appear in some variant A images, copied from an earlier drawing, and have no function behind them:

- `impostazioni`: Language, Screen on and Transcribe immediately are not settings. The display already stays awake by itself. Version is shown on About.
- `prepara`: the Language row. Both engines detect the language.
- `modello`: Parakeet preselected. Use the current engine.
- `cerca`: two results from the same recording. There is one per recording.
- `attiva`: other rows and buttons look enabled. Dim them as in B and C.
- `altro`: "Transcribe with another model" is "Transcribe again", and Versions is missing.
- `in-corso`, `interrotta`: saved positions are multiples of 26 s, such as 14:44 and 32:04, until the end.

All names, texts, dates and counts in the images are invented samples.
