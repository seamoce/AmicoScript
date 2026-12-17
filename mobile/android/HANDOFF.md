# AmicoScript Android handoff

**Status:** Phase 0 workbench is runnable. Product work has started on the same native app. The offline beta is **not** approved: no mid-range or flagship phone measurements and no consented, naturally bilingual reference meeting have been collected. No shipping model is selected.

## Pick up here

| Item | Location |
|---|---|
| Build, install, model setup, tests | [README.md](README.md) |
| Baseline measurements, failure examples, device protocol and return files | [BENCHMARKS.md](BENCHMARKS.md) |
| Original decision and scope | [FEASIBILITY.md](FEASIBILITY.md) |
| Android design and shared transcript behavior | [Android handoff](../ios/Design/ANDROID.md) · [Behavior](../ios/Design/BEHAVIOR.md) |
| Baseline APK and emulator evidence (this Mac) | `~/dev/agents/amicoscript-android/phase0/` |
| Previous app development APK and checksum (this Mac) | `~/dev/agents/amicoscript-android/app-dev/` |
| Material 3 UI development APK and checksum (this Mac) | `~/dev/agents/amicoscript-android/ui-dev/` |
| Previous `0.4-dev` APK and checksum, iPhone look (this Mac) | `~/dev/agents/amicoscript-android/iphone-style/` |
| Previous `0.5-dev` APK and checksum, titles and selection (this Mac) | `~/dev/agents/amicoscript-android/titles/` |
| Previous `0.6-dev` APK and checksum, folders, tags and filter (this Mac) | `~/dev/agents/amicoscript-android/folders/` |
| Latest `0.7-dev` APK and checksum, find, corrections and sharing (this Mac) | `~/dev/agents/amicoscript-android/reader/` |

The release APKs have the same sideload ID (`org.amicoscript.phase0`) and use this Mac’s local development key. Upgrade with `adb install -r`; do not clear data. Use the same signed APK for all timed comparisons on the two physical tiers. [Pinned model pack definitions](app/src/main/assets/models.json) are unchanged.

## What is built

- **Phase 0:** system picker and Opus share import with a private copy, separate mic and saved-file services, local model preparation, original-time playback, and atomic 26-second checkpoints. Tested release on ARM64 Android 16 emulator in airplane mode, including notification denial, quota timeout, screen-off job and `stop-app` recovery. On the noisy 10-minute Parakeet run, the resumed transcript was identical to the uninterrupted one.
- **App increment `0.2-dev`:** export the selected trial’s transcript as TXT, Markdown or SRT through Files. TXT/Markdown can omit times; SRT always includes them. Clearly label incomplete exports. Keep benchmarks separate. Delete a recording with confirmation, cascading to all of its trials and benchmarks. A durable removal receipt lets launch finish deletion after process death without resurrecting a saved recording from its draft. Unrelated recordings and user-exported copies are untouched.
- **Verified for this increment:** release build and lint, seven JVM tests and five emulator instrumentation tests. Installed over the Phase 0 release without clearing data; the old transcript and model remained available offline. Saved a timestamped SRT and a TXT without timestamps through Files. Confirmed deletion survived restart and left the already-exported SRT intact. Connected tests now use `.debug` and do not install over the sideload app.

- **UI increment `0.3-dev`:** cobalt Welcome with explicit model setup, grouped recording library with local title and latest-trial text search, live and paused recorder, separate import/share/save review sheets, committed transcription progress, and a fixed cobalt player above the Literata transcript. Search opens the matched saved trial and positions playback without starting it. Selection, acceptance of imports, deletion and exports still use the existing private storage. Pre-existing receipts stay readable and are not assigned invented dates. The new screen labels have English and Italian resources; older model, diagnostic and service copy is not fully localized.
- **UI verification:** Android 16 ARM64 emulator: recorded, paused, resumed and saved a draft; installed a local model pack and transcribed a synthetic Opus file; opened a search hit at 0:27 without playing; skipped back 15 seconds and wrote an SRT through Files. Inspected light and dark reader layouts. This was a UI smoke test, not a model comparison or a physical-device check.
- **Recovery and model storage, `0.4-dev`:** unfinished recordings appear as cards in the library with Resume, Save and Discard. Models shows free space and pack sizes, and removes a pack without touching recordings or checkpoints; an unfinished trial then asks for its original pack.
- **iPhone look, `0.4-dev`:** the iPhone palette, IBM Plex, white cards, yellow search matches, red recording state and Welcome layout replace the first Material palette, Roboto and Literata. Material navigation is unchanged. Save and export sheets open fully, and Record is now labelled for TalkBack.
- **`0.4-dev` verification:** release build and lint, seven JVM and ten emulator instrumentation tests. On the Android 16 emulator: upgraded in place with data kept; killed the app with a paused draft, resumed and saved it; interrupted a pack install and reinstalled; started and paused a Whisper Base trial; checked library and reader in light and dark. Emulator microphone input was silent, so the moving waveform was not seen. Italian, large text and TalkBack were not checked.
- **Titles and selection, `0.5-dev`:** the save sheet has a Title field; the reader menu and library can rename. Long press selects recordings, with Select all, Delete and, for one, Rename. A title is stored as `title` in the clip’s `receipt.json`; `name` stays the original file name. An untouched title is not written, so it stays the date in the phone’s language. Swiping the save sheet away keeps a typed title. Markdown exports now use the displayed title as heading. The new text is in English and Italian.
- **`0.5-dev` verification:** release build and lint, seven JVM and twelve emulator instrumentation tests. In `.debug` on the Android 16 emulator: titles on import and after recording, blank title refused, rename from library and reader, title search, restart, deleting two of four recordings, a titled Whisper Base run, Markdown export. Checked the library and delete dialog in Italian and dark. Large text and TalkBack were not checked, and the release APK was built but not installed.
- **Folders, tags and filter, `0.6-dev`:** one folder or none and any number of tags per recording, with the iPhone’s naming rules. `Organization.kt` adds `folders`, `clip_folder` and `clip_tag` to `jobs.sqlite`; deleting a recording drops its links in the same transaction. The selection bar has Move and Tags, with Rename and Select all under More. The library’s More menu has Manage folders and tags. The filter sheet applies one folder or tag at a time, search stays inside it, and adding a recording clears it. Unfinished recordings stay visible under any filter. The save sheet offers a folder once one exists.
- **`0.6-dev` verification:** release build and lint, seven JVM and thirteen emulator instrumentation tests, including a journal from before these tables. In `.debug` on the Android 16 emulator: created, duplicated and deleted folders, moved and tagged one or several recordings, filtered and searched by folder, deleted the active filter’s folder, set a folder from the save sheet. Checked Italian, dark and 1.5× text together. Deleting a tag from Manage, more than eight tags and TalkBack were not tried by hand. The release APK was built but not installed.
- **Reading tools, `0.7-dev`:** Find in text ignores case and accents and counts every match. Long press a line, or use More, to correct it while hearing only that line; Restore original undoes it. Corrections live in an `edits` table in `jobs.sqlite` and reach reading, library search and exports. Checkpoints and benchmark exports keep the original words. The transcript handle shrinks the player by tap or drag. Export offers Share, Save to Files and Copy text, and names the file after the title. Share goes through a non-exported `FileProvider`; its temporary copy in `cache/shared` is cleared at the next share, launch or recording deletion. Copied text is marked sensitive to hide Android’s preview, but Android has no local-only clipboard flag.
- **`0.7-dev` verification:** release build and lint, eleven JVM and fourteen emulator instrumentation tests. In `.debug` on the Android 16 emulator, with a Whisper Base transcript: find and step through matches, correct, search the corrected word, restore, expand and collapse, copy, and open the share sheet with the corrected TXT. Checked the reader, find, editor and export in Italian, dark and 1.5× text together. No file was sent to a receiving app; long transcripts, landscape and TalkBack were not tried.
- **Still to align:** suggested titles from an on-device model and notification-action polish. There are no fake controls for these features. Physical phone validation and model selection remain separate.

## Start here next session

Branch `feature/android-app`. Read this file, then [ANDROID.md](../ios/Design/ANDROID.md) and [BEHAVIOR.md](../ios/Design/BEHAVIOR.md). Look and controls are settled: the iPhone’s colours, type and cards on Material navigation. Steps 1 to 3 are done; next up is step 4 below.

### Missing compared with the iPhone app

From reading both codebases on 17 December 2026.

| Step | Work | Today on Android |
|---|---|---|
| 4 | **Settings**: appearance, Welcome, About, licences, diagnostics. Full Italian | No Settings screen. Text hardcoded in `MainActivity.kt`, services and `PhaseApp.kt` is English only |
| 4 | **Product wording and identity** | “New trial”, “Saved trials” and “Export benchmark” in the UI; placeholder `ic_wave` icon; `org.amicoscript.phase0` ID. A new ID cannot read this app’s private data, so decide it before real users |
| 5 | **In-app model download** | ZIP through Files; the manifest removes the network permission. Needs the default model decision |
| 6 | **Summaries and suggested titles** | No on-device model chosen. Show no placeholder controls |

Android’s design also continues transcription outside the app, which the iPhone does not.

### Practical notes

- Emulator: AVD `amico-phase0`. SDK, AVD files and logs are in `~/dev/agents/scratch/amico-android/`; set `ANDROID_HOME` to its `sdk` folder and `JAVA_HOME` to JDK 17.
- `ui/emulator-ui.py` in that folder taps by visible text or label, such as `"More options" wait:1 Models list`. It needs `adb` on `PATH`.
- The release app holds Simone’s own recordings: only upgrade it with `adb install -r`. Try destructive flows in `.debug`; connected tests wipe that package.
- `ModalBottomSheet` can keep an old `onDismissRequest`. Read state inside the callback; a value computed during composition can be stale.
- If `.debug` reopens on an old file picker, start it with `am start --activity-clear-task`.
- Importing the same file twice opens the existing recording. This is intended.
- Whisper is very slow in the debug build. Use release for timings.

## Product work vs. promotion

1. **Hardware and audio owner:** run the protocol in [BENCHMARKS.md](BENCHMARKS.md#physical-phone-collection-required-before-any-model-choice). Use identical inputs on both tiers and score consented speech locally. Parakeet’s emulator hour was fast but exceeded the provisional 1.5 GB RSS threshold and missed seam speech; on the public-voice sample it omitted all five English utterances. Neither Whisper variant kept both original languages of the mixed note. Reproduce the omissions before tuning; do not silently route by clip length or reuse the iPhone ranking.
2. **App work can continue without a default:** follow the steps above, except 5. Keep saved data and exports compatible.
3. **Promotion gate:** pick a default only after a physical model passes accuracy, retention and sustained wall/RSS/thermal/battery checks on the supported tier. If background execution isn’t reliable, ship foreground-only with saved resume rather than promising continuous processing.

Recordings, inference, and transcripts remain on-device unless the user chooses an export destination. App deletion does not remove Files exports, and is not a forensic wipe. No changes were made to the iPhone app.
