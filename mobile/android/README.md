# AmicoScript Android · development build

An ARM64 sideload app for recording, reading and comparing offline transcripts. The UI has the iPhone app’s look on Material 3 navigation and follows the [Android design handoff](../ios/Design/ANDROID.md); the library is not feature-complete. See [HANDOFF.md](HANDOFF.md) for what’s built and what still gates beta. It has no account, analytics, backend or network permission. Audio and checkpoints are stored privately and excluded from backup/transfer. The app does not fetch models itself. Files opened from or exported to third-party providers follow that provider’s rules; use internal storage for an offline test.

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

`release` is non-debuggable and uses the local debug key **only for Phase 0 sideloading**. There are no weights in the APK. The application ID is `org.amicoscript.phase0`, not a reserved Play ID. An APK signed on a different Mac cannot update this install without the original key.

## Try it

From `mobile/android/`, use Python 3.11+ to create one or more verified packs on the Mac (downloads only public model weights):

```sh
PACKS="$HOME/dev/agents/scratch/amico-android/packs"
python3 Tools/make-model-packs.py "$PACKS" parakeet-v3-int8 whisper-base-q5_1 whisper-small-q5_1
adb shell mkdir -p /sdcard/Download/AmicoPhase0
adb push "$PACKS"/*.zip /sdcard/Download/AmicoPhase0/
```

1. On first launch, **Start** opens Models; later, use **More options → Models** from the library. Choose **Install model pack** for a candidate and select its ZIP. For ADB-pushed files use **Internal storage → Download → AmicoPhase0** in Files, not the filtered Downloads shortcut. Allow room for the ZIP and its private copy. A verified native load and one-second decode must succeed before the pack is ready. Select any installed model; no model is selected by default.
2. Open **More options → Notification controls** before testing screen-off work. **Import audio** in the search bar uses the system picker. Alternatively share one Ogg/Opus message from Files or a messenger. The review sheet appears only after a private copy and its seekable inference audio are published. Edit the **Title** there, or keep the date. **Not now** closes the sheet and keeps the recording in the library.
3. **Transcribe** runs against the saved file. Only committed progress/text appears. Tap **Pause** in the app or notification; Whisper requests native abort, while sherpa may finish its current call and discard that window. Reopen the recording and **Resume from …**. Tap any committed line to play the original audio, or pick another model and run a separate trial. No notification controls → processing pauses when leaving the app. A service killed by Android never restarts itself.
4. **Record** is separate from ASR. Grant the microphone, lock the screen, then use **Pause** or **Stop and save** from the active recording notification. Pause releases the mic. Open the paused recorder to **Resume** or **Stop and save** without opening the mic. A killed recorder keeps finalized PCM parts (about one second each) but can lose the current part or hardware buffer. It never resumes automatically.
5. The library groups dated clips by Today, Yesterday and month; clips from the older APKs stay under Undated. Search finds titles and committed text in each recording's latest trial. Opening a text match seeks to the matched line without starting playback. In the reader, **More** has **Find in text** and **Correct the current line**; long press any line to correct it. **Export transcript** shares the selected trial as TXT, Markdown or SRT, saves it in Files or copies the text, with your corrections. TXT and Markdown can omit timestamps; SRT always includes them. Incomplete transcripts are labeled partial. **Export benchmark** is separate and keeps the model’s original words: **Metrics only** excludes transcript text and audio; **Include text** adds desktop-compatible `segments` for local scoring.
6. Long press a recording to select it, then move, tag or delete one or more, or rename one. The filter button at the left of the search bar shows one folder or tag. **More options → Manage folders and tags** creates folders and deletes either, keeping the recordings. The reader’s **More** menu also has **Rename**. **More → Delete recording** removes the private audio, all of its transcripts and benchmark history. It does not affect Files exports. Clear app storage or uninstall to remove all private recordings, models and drafts. Do not select a cloud location for private exports.

## Test

```sh
./gradlew :app:testDebugUnitTest :app:lintRelease
./gradlew :app:connectedDebugAndroidTest  # attached ARM64 device/emulator, installs the debug build
"$ANDROID_HOME/build-tools/36.0.0/zipalign" -c -P 16 4 app/build/outputs/apk/release/app-release.apk
```

Connected tests use the separate `org.amicoscript.phase0.debug` package, so their install and cleanup do not touch the release app’s audio. Tests use synthetic signals and the iOS desktop JSON fixture. See [BENCHMARKS.md](BENCHMARKS.md) for what was verified and the physical-phone test matrix.

### Implementation boundaries

MediaExtractor/MediaCodec stream-decode to an on-disk mono 16 kHz PCM cache during import, keeping the original for Media3 playback. This trades disk and one-time import time (~115 MB of extra PCM per hour) for exact, bounded seeks on resume; no hour-sized arrays or repeated compressed seeks. Sample-count ownership, seam candidates and ordinals are SQLite checkpoints. The runner ports the iOS 26 s + 2 s context contract with no model history across windows. Whisper’s token timings are experimental; untimed word sequences use actual segment times, not fabricated alignment. Only digital-zero PCM bypasses inference. SDK 37 migration, full library and localization, automated downloads/removal, optional summaries and Play distribution are outside Phase 0.
EOF
