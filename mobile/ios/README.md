# AmicoScript for iOS — local beta

Native SwiftUI app for iOS 18+. Version 0.4 opens in the [Option A library](Design/variant-a.md), with English and Italian text, IBM Plex, and matching light and dark palettes. Share or import audio, or record from the microphone, transcribe locally, organize recordings with one optional folder and multiple tags, find a result by title or transcript words, and tap a timestamp to listen. Transcript exports are TXT, Markdown and SRT by default; diagnostics can still export benchmark JSON. Choose **On My iPhone** in Files to keep exports local. There is no account, desktop dependency, or server. Audio, the SQLite library, and models stay in the app container and are excluded from device backups. Only explicit model preparation downloads anything; inference is always local.

Transcription keeps the display awake only while the app is active and a run is loading or decoding. If you lock the phone or leave the app, the job pauses and retains completed windows. Microphone capture is separate: after you explicitly start recording, iOS can keep capturing under screen lock. If Live Activities are allowed, the Lock Screen and Dynamic Island show capture status and elapsed time. The waveform shows recent microphone levels at the cadence iOS allows, not a continuously animated meter. On the Lock Screen, **Pause** freezes capture without opening the app. **Resume** reopens the recorder and restarts the mic only after unlocking. **Done** opens AmicoScript and saves the draft to the local library. The card uses the app’s light or dark palette, last read while the app was open.

**Pause** freezes the timer and closes the current audio part without saving the draft to the library. An incoming call that interrupts the microphone does the same. Tap the microphone to resume explicitly after the call or **Done** to save all playable parts as one recording. Paused time is excluded. After relaunch, a recoverable draft appears at the top of the library: **Resume** adds audio to its saved parts, and **Save** keeps them without reopening the microphone. Force-quitting can leave the part still being recorded unreadable; use **Done** to stop normally.

Tap the **Recordings** title to filter by folder or tag. Use **… → Manage folders and tags** to create a folder or delete a folder or tag. Deleting a folder puts its recordings under **No folder**; deleting a tag removes it from all recordings. Neither action deletes audio or transcripts.

Open **Settings** to choose **System**, **Light**, or **Dark** appearance. **Welcome** reopens the introduction without changing setup. **About** shows the installed version, the maintainer’s GitHub profile, project links, model sources, and open-source credits.

## Who’s speaking?

In **Settings → Models**, download the optional **Speaker labels** pack (21.8 MB). Set **People present** in the recording’s save sheet or when preparing imported audio. AmicoScript uses that count to separate voices locally after transcription. No download is automatic; an existing transcript without labels can offer setup and an explicit **Separate voices** action. On iOS the pass is cancellable and stops when the app is backgrounded; the completed transcript is kept.

Tap **Review** above the transcript to hear samples, swap names, enter a different name or merge two voices. **Use these names** saves your choices. Long-press a line to change its voice without changing the words. TXT, Markdown and SRT include the labels; removing the model preserves them. Overlapping speech and larger groups can be misidentified. See [measurements and hardware follow-up](BENCHMARKS.md#speaker-labels-app-validation).

On an in-place upgrade of an older library, AmicoScript takes a verified SQLite snapshot before adding the speaker tables. `Jobs-before-speakers.sqlite` stays in the app’s private, backup-excluded storage alongside the live database; it is not exported or uploaded. The first deletion of a saved recording retires the migration copy without affecting other recordings in the live library. On opening a library updated by a previous build, the app also retires a copy that still contains an already-deleted recording.

## Shared audio, suggested titles and summaries

- In WhatsApp, Telegram, Files, or another app that shares the actual audio, choose **Share → AmicoScript**. If it is not shown, check **More** in the system share sheet. Tap **Done** and open AmicoScript; the new audio comes into the local library without saving to Files first. The **Import** icon in the library still imports from Files. An unreadable shared copy stays visible for removal instead of appearing as an empty recording. For Ogg/Opus files, the first play prepares a temporary, local PCM copy for accurate seeking. Closing the reader releases the copy; the original is unchanged. Ogg Opus resume and timestamp playback are verified with synthetic audio on Simulator iOS 26.5; iOS 18 playback and the exact WhatsApp/Telegram sharing screens still need a device check.
- When a transcript is complete, the reader can suggest a title using Apple’s on-device model on iOS 26+ with Apple Intelligence available. **Use title** applies it; dismiss the suggestion to keep the current title. Separately, **Generate summary** sits above the first line of every finished transcript, and in **More actions**. Summarization starts only when tapped. The full AI-generated summary then replaces that row at the top of the text and scrolls away with it; **More actions → Read summary** returns to it. It stays on this iPhone with that transcript version. Correcting a line clears the old summary so it can be generated again. If the model is unavailable (including on iOS 18), no new title or summary is generated. The app does not send any transcript text.

### Reporting a playback or summary problem

After it happens, **before quitting AmicoScript**, open **Settings → Diagnostics → Share session report**. This is separate from **Export measurements** and works without a benchmark. Save `amicoscript-session.json` locally to inspect it, or choose where to share it. Nothing is sent automatically.

The app keeps the last 128 events in memory. The report includes app/build and OS versions, elapsed times, app state changes, playback format and positions, and summary counts, failure categories and numeric error codes. It excludes audio, filenames, transcript and summary text, identifiers and raw errors. For playback, mention the timestamp you tapped and whether the clock also went back to zero. If the app quits, reproduce the issue again before exporting.

## Build and run

1. Open `mobile/ios/AmicoScript.xcodeproj` in Xcode 26 or newer. The first build resolves the pinned Swift packages (including FluidAudio's upstream binary artifact).
2. Select the **AmicoScript** scheme. For a physical iPhone, use the same signing team for **AmicoScript**, **RecordingWidget**, and **AudioShare**. If Xcode says the bundle ID is taken, set a unique `AMICOSCRIPT_BUNDLE_ID` in `Build.xcconfig`; extension IDs and the local App Group use it as their prefix. Enable that App Group for the app and AudioShare in the signing team. Enable **Developer Mode** on the phone if prompted.
3. Choose the iPhone as the run destination and run the scheme. On first install, if the phone reports an untrusted developer, open **Settings → General → VPN & Device Management** and trust the development profile under **Developer App**. The scheme launches a **Release** build without a debugger for benchmarking. You can also build/run in Simulator to verify the app; do not use simulator timings to decide which engine ships.

From the repository root, no signing required:

```sh
SCRATCH="$HOME/dev/agents/scratch/amicoscript-mobile"
xcodebuild -project mobile/ios/AmicoScript.xcodeproj -scheme AmicoScript \
  -configuration Release -destination 'generic/platform=iOS Simulator' \
  -derivedDataPath "$SCRATCH/DerivedData" \
  -clonedSourcePackagesDirPath "$SCRATCH/Packages" \
  -packageCachePath "$SCRATCH/package-cache" CODE_SIGNING_ALLOWED=NO build
swift test --package-path mobile/ios/Core --scratch-path "$SCRATCH/core-build"
PYTHONDONTWRITEBYTECODE=1 python3 -m unittest discover -s mobile/ios/Tools -v
```

Transcript JSON is off by default. To enable it in an internal build, set the app target’s `AMICOSCRIPT_TRANSCRIPT_EXPORT_FLAGS` build setting to `AMICOSCRIPT_JSON_TRANSCRIPT_EXPORT` (or pass `AMICOSCRIPT_TRANSCRIPT_EXPORT_FLAGS=AMICOSCRIPT_JSON_TRANSCRIPT_EXPORT` to `xcodebuild`). This does not affect diagnostics JSON.

## Verify the beta on a physical iPhone

1. **Display and resume.** With normal Auto-Lock enabled, start a long run with the app in front and confirm the screen stays on. Lock the phone deliberately after two saved windows, then unlock and check the saved position. Resume; separately force-quit mid-window and relaunch. Verify that only the unfinished window can be redone, then check that Auto-Lock works normally again when the run finishes or pauses. Keep networking off after model preparation for the recovery check.
2. **Library and playback.** Search for a word that appears in the transcript but not the title. Open the match, confirm it opens the correct run even if a newer run exists, and play from the suggested timestamp. Correct a line and check search and export, then restore it. Export the same run in Markdown and SRT. Find benchmark export and word-timing settings under **Settings → Diagnostics**.
3. **Capture under lock.** Start recording and say a phrase. Lock the screen, say a second phrase, then wake the display without unlocking. With Live Activities enabled, check the status, advancing timer and recent waveform, then unlock and tap **Done**. Verify that one recording contains both phrases and the activity disappears. Repeat with Live Activities disabled to verify that capture does not depend on the indicator. Use your own voice or consented speech. If capture never starts, note the exact error or whether it stays on **Preparing microphone**.
4. **Incoming call.** Say a phrase, lock the phone and have someone call it. If the call takes the microphone, AmicoScript should switch to **Paused**, keep the pre-call audio and not resume by itself. After hanging up, unlock, resume by tapping the microphone, say a different phrase, then tap **Done**. Verify both phrases in order in one clip, no call/paused time in the timer or audio, and no second library entry. Repeat with a manually paused recording, and separately try **Done** after the call without resuming. Simulator and host tests do not verify real phone calls or capture under hardware screen lock.
5. **Lock Screen controls.** Start another recording, lock the iPhone, wake the screen, and tap **Pause** in the Live Activity. Verify the timer freezes and the app stays closed. Tap **Resume**, unlock if prompted and confirm the recorder resumes the same draft. Lock again, tap **Done**, and verify the saved screen opens and there is one playable clip. On a separate trial, pause and force-quit, relaunch, then resume the recovered draft from the library.

6. **Summary.** On an Apple Intelligence-capable iPhone running iOS 26+ with the model ready, turn off networking. Open a finished English or Italian transcript. Confirm that **Generate summary** is above the first line and only starts after a tap. Read the summary in the same place, relaunch to check it persists, then correct a line and verify that **Generate summary** is back. Repeat with a longer transcript and try cancelling mid-generation.

## Collect the phone benchmark

1. Generate the same short note, 10-minute conversation, and 60-minute meeting on your Mac (Python 3.11+, macOS `say`/`afconvert`). The long files alternate two English/Italian voices, add seeded noise, and speak known phrases across 26-second checkpoint boundaries. These are synthetic inputs, not evidence about the accuracy of real meetings. For a stronger accuracy check, add a consented or public meeting with a known reference.

   ```sh
   INPUTS="$HOME/dev/agents/amicoscript-mobile/benchmark-inputs"
   python3 mobile/ios/Tools/benchmark_audio.py "$INPUTS"
   ```

   If a voice isn't installed, select an English and an Italian voice from `say -v '?'` and pass `--english` and `--italian`. The generator expects a new output directory. Transfer the three audio files to the iPhone before going offline; keep the references and manifest on the Mac. Allow several GB of free phone storage for the two model caches, temporary downloads, and imported files.

2. In the app, select **Whisper Small**, then **Download and prepare model**, and repeat for **Parakeet v3**. First setup records download plus first Core ML load/specialization separately. A retried or cached download isn't a clean download measurement. For a clean setup, remove that engine's local model, download again, and note that iOS may still reuse its own specialization cache.
3. Unplug the phone, cool it back to nominal, and disable Low Power Mode. Turn on Airplane Mode **and check that Wi‑Fi is off**. Keep the app in the foreground; beta 0.2 keeps the display awake during a run. For 0.1 only, temporarily set **Settings → Display & Brightness → Auto-Lock → Never** if needed. Do not time a run under the debugger or while charging. Import one copy of each recording. For each clip and each engine, turn on **Settings → Diagnostics → Word timings**, select **Transcribe** or **Transcribe again**, and let it finish without interruptions. Alternate engine order across repeats and cool the phone between long runs.
4. After each run, save **Settings → Diagnostics → Export measurements** and **Export → JSON** (with the internal build flag above enabled) to **On My iPhone**. The report identifies the exact input by SHA-256, records the model revision and decoding settings, and separates warm model load, saved-window processing time, and sustained transcription wall time/memory/thermal/battery. It includes no filename, audio, or transcript text. Move the JSON files to the Mac when you choose. To score, use the same reference for each engine and for a local desktop run of the same original file:

   ```sh
   python3 mobile/ios/Tools/score_transcript.py \
     "$INPUTS/conversation-10m.txt" /path/to/whisper-transcript.json \
     --manifest "$INPUTS/manifest.json"
   ```

   In the desktop app, keep remote processing off. Export desktop JSON for Whisper Small (auto language, CPU int8, beam 5, VAD off, word times on) and Parakeet TDT 0.6B v3 (auto language and word times on). Record any differences in settings. The scorer reports WER and, with the manifest, nearby text for synthetic boundary cues; review omitted or repeated cue words as well as overall WER.
5. **Run a separate recovery trial on both engines.** Start another 60-minute run offline. After at least two saved windows, tap **Pause**; wait for it to stop and check the saved position. Resume, then force-quit the app from the app switcher after another checkpoint. Relaunch offline, check the saved position and transcript are still present, and use **Resume from …**. Only the unfinished window may be redone. Compare the resumed transcript to the uninterrupted one around the interruption points; do not use the resumed run for the sustained RTF target. Restore Auto-Lock when finished.

See [BENCHMARKS.md](BENCHMARKS.md) for what has actually been measured and how to interpret the exported metrics.

## Accuracy follow-up: real voices and the short-note omission

The optional tools below run on your Mac. They download only public benchmark audio; no private audio needs to leave the device.

```sh
SCRATCH="$HOME/dev/agents/scratch/amicoscript-mobile"
# uv, Python 3.11+, and ffmpeg; these commands need new output directories.
uv run --no-project --with pyarrow python mobile/ios/Tools/benchmark_public_speech.py "$SCRATCH/public-speech"
python3 mobile/ios/Tools/benchmark_note_probes.py "$SCRATCH/generated/note.m4a" "$SCRATCH/note-probes"
```

The first command alternates ten attributed English and Italian VoxPopuli speakers. These are excerpts of real public speech, **not** a recording of one natural bilingual conversation. Compare both engines on the generated WAV and `.txt` reference, then repeat with a consented, naturally bilingual recording before generalizing the result. The second command leaves the spoken samples unchanged while shortening or padding the silence, and includes an English-only control. Import each variation, select Parakeet, and check if it retains the English sentence.

## Implementation notes

- `App/` contains the SwiftUI workbench, local engine adapters and the benchmark instrumentation. `Core/` contains the Swift package for bounded AVFoundation reads, cancellation/checkpointing, GRDB storage, and the desktop-compatible transcript schema. `Fixtures/desktop-transcript.json` is checked by Swift and the actual desktop export formatter; no desktop DB tables are shared.
- Both engines receive up to 30 seconds of mono PCM at a time: a 26-second owned window and up to 2 seconds of context on each side. FluidAudio also uses its native sliding windows inside that input. The stitcher uses word midpoints in original-recording time, arbitrates timestamp jitter where the two decodes overlap, and saves unresolved right-context words in the same transaction as the transcript and resume cursor. It falls back to midpoint ownership for a Whisper segment without word timings. Boundary WER still needs listening and review, especially for code-switching and noisy speech.
- Whisper word alignment and Parakeet token timing are on for stitching **even when word timestamps are omitted from the export**. Parakeet does not provide a language label with these settings; Whisper's aggregate `language` is blank if it reports several languages. Speaker labels live separately from checkpoints and text corrections in the local journal, and are included in the exported schema.
- Background audio is declared for user-initiated microphone capture, not inference. On backgrounding, transcription requests cancellation; a native call may finish before cancellation takes effect. The app does not rely on a background task to save work already committed. The library indexes checkpoint text locally with SQLite FTS5, including runs imported into the schema from the PoC.
