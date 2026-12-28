# AmicoScript Android · development build

An ARM64 app for recording, reading and comparing offline transcripts. It follows the [Android design handoff](../ios/Design/ANDROID.md) and uses the iPhone app’s look on Material 3 navigation. See [HANDOFF.md](HANDOFF.md) for what still gates beta. There is no account, analytics or app backend. AmicoScript connects directly only when you choose to download public model weights. If you installed AmicoScript from Google Play, the Google Play app checks for newer versions and downloads one if you choose to update. Recordings, inference and transcripts stay on the phone unless you export them. Private audio and checkpoints are excluded from backup and transfer. External links open in another app when tapped. Files opened from or exported to third-party providers follow that provider’s rules; use internal storage for an offline test.

## Build and install

Requires JDK 17, Android SDK 36, Build Tools 36.0.0, NDK 28.2.13676358, SDK CMake 3.22.1 and ADB. SDK 36 is the Phase 0 build/target; minimum is Android 10 (API 29), ARM64 only.

```sh
export JAVA_HOME=/opt/homebrew/opt/openjdk@17 # or your JDK 17
export ANDROID_HOME="$HOME/Library/Android/sdk" # or your installed SDK path
sdkmanager --sdk_root="$ANDROID_HOME" 'platforms;android-36' 'build-tools;36.0.0' \
  'ndk;28.2.13676358' 'cmake;3.22.1' 'platform-tools'
cd mobile/android
./Tools/bootstrap-native.sh
./gradlew :app:assembleRelease
adb install -r app/build/outputs/apk/release/app-release.apk
```

`release` is non-debuggable and uses the local development key **only for sideloading**. The app is named **AmicoScript** and contains no model weights. Since `0.9-dev` the application ID is `org.amicoscript`. Android installs it alongside the older `org.amicoscript.phase0` app, with its own empty library, models and preferences. Nothing is migrated automatically. Keep the older install to access its private recordings, drafts and transcripts. To use audio you already have in Files with the new app, import it there. The Play listing uses the same application ID. `Tools/create-upload-key.sh` creates the upload key once and `Tools/build-play-bundle.sh` builds the signed bundle; Play builds and sideloaded builds have different signatures and cannot update each other. Future updates to the same ID require the original signing key; use `adb install -r` and do not clear storage.

## Try it

On first launch, a short introduction shows how to record, transcribe and listen again, then offers to download Whisper Base or, on phones with at least 8 GB of RAM and enough space, Parakeet. **See the other models** or **Compare models** opens Models and **Later** goes to the library; afterwards, use **More options → Models** or **Settings → Models**. You only need one transcription model. For each model, the screen says what it works best with, where it struggles and how long one minute of audio takes: Whisper Base (smallest download; short, clean recordings in English; many errors in Italian and with noise), Whisper Small (short audio to check again; the slowest, and not always better than Base), Parakeet (long or noisy recordings; about 1.6 GB of memory, and it can skip sentences when languages alternate) and Cohere Transcribe 2 Nano (experimental; recordings in one language, since it can skip sentences when languages alternate). The times come from single runs on a Redmi 10 (see [BENCHMARKS.md](BENCHMARKS.md)); if this phone has already completed a transcription with a model, its own pace replaces that figure. These are starting points, not an accuracy ranking. No model is downloaded until you ask for it. Optional speaker labels and summaries are available when you reopen **Models**. You can see its size, bytes downloaded and local setup; cancel anytime, or retry after a connection problem. Downloads use the pinned Hugging Face model revisions and their HTTPS delivery endpoints. The app checks every file’s size and SHA-256, then runs a local decode test before publishing the pack. Downloads wait for a connection without a data limit unless you choose **Use mobile data**. The download can continue while you record, leave the app or lock the phone. The model waits for recording or transcription to finish before its local test. An interrupted attempt keeps the files it can reuse; Cancel removes the partial download. If Android’s Task Manager stops the app, open Models and retry. A recording saved while the first transcription model is downloading is queued for that model. If the app is in the background when the model is ready, transcription waits until you open it. Once a model is ready, it can transcribe in airplane mode.

**Offline setup alternative:** from `mobile/android/`, use Python 3.11+ to create one or more verified packs on the Mac (downloads only public model weights):

```sh
PACKS="$HOME/dev/agents/scratch/amico-android/packs"
python3 Tools/make-model-packs.py "$PACKS" parakeet-v3-int8 whisper-base-q5_1 whisper-small-q5_1 cohere-transcribe-2-nano-q4
adb shell mkdir -p /sdcard/Download/AmicoPhase0
adb push "$PACKS"/*.zip /sdcard/Download/AmicoPhase0/
```

1. To use one of those ZIPs, open **⋮** next to that model and choose **Install from ZIP**. For files copied with ADB, use **Internal storage → Download → AmicoPhase0** in Files, not the filtered Downloads shortcut. Keep free space for both the ZIP and its installed copy. Download and ZIP setup publish the same pack revision, so either can restore the model needed for an unfinished transcription. Removing a model does not remove recordings or transcripts.
2. Open **More options → Notification controls** before testing screen-off work. **Import audio** in the search bar uses the system picker. Alternatively share one Ogg/Opus message from Files or a messenger. The review sheet appears only after a private copy and its seekable inference audio are published. Edit the **Title** there, or keep the date. **Not now** closes the sheet and keeps the recording in the library.
3. Choose or install a model once, then tap **Transcribe** for new recordings. To change it from a saved transcription, open **More → Transcribe again**. The bottom drawer lets you select another model or prepare it first; confirming **Transcribe** remembers that choice and creates a separate version. **Versions** switches between saved transcriptions. Tap **Pause** in the app or notification; reopen the recording and choose **Resume from …** to continue with the original model and saved progress. Tap a saved line to play the original audio. Without notification controls, leaving the app pauses processing. A service killed by Android never restarts itself.
4. **Record** is separate from ASR. Grant the microphone, lock the screen, then use **Pause** or **Stop and save** from the active recording notification. Pause releases the mic. Open the paused recorder to **Resume** or **Stop and save** without opening the mic. A killed recorder keeps finalized PCM parts (about one second each) but can lose the current part or hardware buffer. It never resumes automatically.
5. The library groups dated clips by Today, Yesterday and month; clips from older APKs stay under Undated. Search finds titles and saved text in each recording’s latest version. Opening a text match seeks to the matched line without starting playback. In the reader, **More** has **Find in text** and **Correct the current line**; long press any line to correct it. **Export transcript** shares the selected version as TXT, Markdown or SRT, saves it in Files or copies the text, with your corrections. TXT and Markdown can omit timestamps; SRT always includes them. Incomplete transcripts are labeled partial.
6. Long press a recording to select it, then move, tag or delete one or more, or rename one. The two small icons above the list switch between one list and folders; the app remembers the choice. Inside a folder, search, the tag filter and unfinished recordings cover only that folder, and **Record** saves the new recording there; you can still change the folder in the review sheet. The filter button shows recordings that have all the tags you choose. Add or remove tags in the review sheet or above the transcript. **More options → Manage folders and tags** creates folders and deletes either, keeping the recordings. The reader’s **More** menu also has **Rename**. **More → Delete recording** removes the private audio, all of its transcripts and benchmark history. It does not affect Files exports. Clear app storage or uninstall to remove all private recordings, models and drafts. Do not select a cloud location for private exports.
7. **More options → Settings** has System, Light and Dark appearance, Welcome (the introduction again, without the download), About with offline licences, and Diagnostics for the latest transcription. For a particular version, use **More → Transcription details**. **Export measurements → Metrics only** saves JSON without audio or text. **Include text** adds the model’s original `segments` for local scoring, not corrections. The word-timing setting changes new transcriptions’ measurement exports only; native stitching and resume are unchanged. **Share session report** works even without a transcription and includes only versions and up to 128 fixed app and playback events, without names, text or raw errors. App screens and foreground-service strings are available in English and Italian.

**Swipe shortcuts:** In the Library, swipe a recording right to reveal **Rename**, or left for **Move** and **Delete**. In **Bookmarks and notes**, swipe right to rename a bookmark or edit a note, or left to remove a bookmark without deleting its note. Swiping only reveals buttons; deleting a recording still requires confirmation. Long-press controls remain available.

## Who’s speaking?

In **Models**, download the optional **Speaker labels** pack (35.3 MB), or install a verified ZIP created with `Tools/make-model-packs.py … speaker-labels`. The pack does not change your chosen transcription model. Set **People present** in the recording or import review sheet. On completed transcription the same foreground service separates the voices locally; no download is automatic. A finished transcript without labels can offer setup or an explicit **Separate voices** action.

Tap **Review** to hear a sample, name or merge voices, then **Use these names**. Press and hold a line to choose another voice or correct its text. TXT, Markdown and SRT include the names shown in the chosen version. Removing the pack does not remove existing labels. Overlapping speech and larger groups can be misidentified. See [emulator results and hardware follow-up](BENCHMARKS.md#speaker-labels-app-validation).

The [local voice-identity prototype](VOICE_IDENTITY.md) is only available in a separately installed, explicitly enabled debug build. It is not part of the release.

## Experimental summaries and titles

On an eligible phone, open **Models → Summaries and titles · Experimental** and tap **Download** (2,481,831,936 bytes, plus about 790 MB of prepared weights in the app’s cache). You can leave the app: the download waits for Wi-Fi unless you choose **Use mobile data**, and resumes where it stopped. To use a copy you already have, get the raw [`gemma-4-E2B-it.litertlm`](https://huggingface.co/litert-community/gemma-4-E2B-it-litert-lm/resolve/ee5aff3ceb300961612fa38b314dd4ff8dfabea0/gemma-4-E2B-it.litertlm) file and choose **Install from Files**. Both verify the pinned SHA-256 and run a local response test before installing. When installing from Files, allow room for the original file and the private copy. This trial requires compatible ARM64 CPU features and 5 GiB of RAM reported by Android. It checks available memory again at generation time. Gemma 4 E2B is not bundled, downloaded without asking, or a transcription-model choice.

- Open a completed transcript with speech. **Transcript** opens first, alongside **Bookmarks and notes** and **Summary**. The player and waveform are shared across the tabs. **More → Read summary** also opens a saved summary.
- In **Summary**, use **Download** or **Install from Files** to set up Gemma on supported devices. The tab shows the download size and required free space. The download opens in Models; Back returns to the same transcript, which also shows how far it is. Once the model is ready, tap **Generate summary**. Opening the tab alone does not download the model or start generation.
- The model writes notes in the transcript’s language and processes long recordings in sections. Tap a summary point to reveal its line in **Transcript** and play from the source timestamp. If a number cannot be grounded, the app may show an original excerpt. Partial summaries are marked, and **Report this summary** opens an email draft.
- Summaries belong to a transcript version and edit revision. Correcting or restoring text clears the affected summary. Canceling a regeneration preserves the previous result. Saved summaries remain readable offline and after model removal. Transcript export does not include them.
- If you haven’t set a title, use **More → Suggest a title**. **Use this title** saves it and **Change** opens the normal title editor with the suggestion filled in.
- Gemma runs locally on the CPU through LiteRT-LM while the app is in the foreground. Listen to the cited audio when a detail matters. See the [Gemini Nano decision](FEASIBILITY.md#gemini-nano-for-transcript-summaries--2026-12-27).

## Test

```sh
./gradlew :app:testDebugUnitTest :app:lintRelease
./gradlew :app:connectedDebugAndroidTest  # attached ARM64 device/emulator, installs the debug build
"$ANDROID_HOME/build-tools/36.0.0/zipalign" -c -P 16 4 app/build/outputs/apk/release/app-release.apk
```

Connected tests use the separate `org.amicoscript.debug` package, so their install and cleanup do not touch either release app’s audio. Tests use synthetic signals and the iOS desktop JSON fixture. See [BENCHMARKS.md](BENCHMARKS.md) for what was verified and the physical-phone test matrix.

### Implementation boundaries

MediaExtractor/MediaCodec stream-decode to an on-disk mono 16 kHz PCM cache during import, keeping the original for Media3 playback. This trades disk and one-time import time (~115 MB of extra PCM per hour) for exact, bounded seeks on resume; no hour-sized arrays or repeated compressed seeks. Speaker separation reads that same PCM cache into one native Float mapping and passes it directly to the pinned sherpa C API, without a whole-file Java array or `largeHeap`. Global clustering still requires native working memory. Sample-count ownership, seam candidates and ordinals are SQLite checkpoints. The runner ports the iOS 26 s + 2 s context contract with no model history across windows. Whisper’s token timings are experimental; untimed word sequences use actual segment times, not fabricated alignment. Only digital-zero PCM bypasses inference. SDK 37 migration, a shipping-model decision and Play distribution are not part of this development build.
EOF
