# Android Phase 0 · measurement log

**Decision: do not advance to the offline beta yet.** No physical Android phone or consented, naturally bilingual reference meeting was available locally. There is no mid-range or flagship recommendation. Parakeet was fastest and retained both sentences in the short note, but omitted all English utterances on a public speech sample, missed seam speech, and reached 1.57 GB RSS in the emulator hour. Whisper is not a proven fallback: each variant lost one original language in the mixed note. Reproduce these quality failures on a phone before tuning; do not select an engine from iPhone results.

These are Phase 0 baseline measurements. [The app development handoff](HANDOFF.md) tracks later UI/storage changes separately; it is not a new inference benchmark.

## Android emulator — release smoke and sustained run

ARM64 Android 16 AOSP (`emu64a`, 4 cores, 6 GiB guest RAM, 4 KB pages), Apple Silicon Mac, airplane mode on and Wi‑Fi off. Models installed from the system picker, including a real native load and probe for each. These are **single runs**, not phone performance estimates. 1 Hz sampled process `VmRSS` includes resident native pages and counts shared resident pages in full; it is not PSS or iOS footprint. Wall time starts when Android handles the user-started service and includes model load, but excludes pack installation and audio import. Separate fields record import, prepare/probe, load, time to first commit/text and per-window processing. `1 GB = 10^9 bytes`. Android returned thermal status 0 and virtual battery 100%→100% (plugged) on the hour; they do not establish thermal or battery behavior on phones.

| Input / engine | Wall / RTF | Peak RSS | WER | Observed accuracy |
|---|---:|---:|---:|---|
| Mixed M4A, Parakeet v3 INT8 | 2.094 s / 0.129 | 1.143 GB | 0/17 = **0%** | Both sentences in the original languages. |
| Same M4A, Whisper Base Q5_1 | 2.909 s / 0.180 | 0.456 GB | 8/17 = **47.1%** | English sentence completely absent. |
| Same M4A, Whisper Small Q5_1 | 9.688 s / 0.598 | 0.692 GB | 9/17 = **52.9%** | English retained. Italian sentence rendered as “I left a message for tomorrow’s meeting.” despite `translate=false`. |
| Noisy synthetic 10 min, Parakeet v3 INT8 | 26.051 s / 0.0434 | **1.579 GB** | 204/975 = **20.9%** | 16/22 exact seam cues once, 6 not exact, 0 exact duplicates. |
| Noisy synthetic hour, Parakeet v3 INT8 | 179.574 s / 0.0499 | **1.567 GB** | 1288/5945 = **21.7%** | 139/139 committed with screen asleep. 107/138 exact seam cues once, 31 not exact, 0 exact duplicates. |
| Public voices, Parakeet v3 INT8 | 5.837 s / 0.0442 | **1.579 GB** | 184/308 = **59.7%** | All five English utterance slots empty. One Italian slot empty. |
| Same public voices, Whisper Base Q5_1 | 17.866 s / 0.135 | 0.509 GB | 223/308 = **72.4%** | One empty Italian slot and extensive word errors. |
| Same public voices, Whisper Small Q5_1 | 69.427 s / 0.526 | 0.744 GB | 269/308 = **87.3%** | One empty Italian slot and extensive word errors. |

The generator targets a 16 s mixed note; the AAC container/decoded cache is 16.192 s (used for RTF). Load / first text on the hour: 2.050 / 3.699 s. Example missed phrases near hour boundaries: at 78 s and 130 s the transcript retained “beside the window before the meeting ends” but omitted “Please remember the blue notebook”; at 208 s “Ricordate il quaderno verde” was absent before the Italian continuation. The scorer flagged zero adjacent repeated-word candidates on that input; that is not proof of no duplication. Inspect actual audio around seams and count bona fide repetitions separately. The iPhone runner uses a different Parakeet adapter and its measured accuracy did not carry over. Diagnose whether the decoder loses leading/trailing phrases or emits timing that places them outside ownership before changing seam rules. Speaker attribution, language-routing heuristics and summarization were not evaluated.

The [132.0187 s VoxPopuli sample](../ios/Tools/benchmark_public_speech.py) alternates different public speakers, not natural code-switching. SHA-256 `c34f277ca6f56531100ff0eab1a4595f87bd16a6efcb63c4027e529a7ce6ac27`. Approximate utterance-binned EN/IT WER: Parakeet **100%/32.8%**, Base **126.4%/69.9%**, Small **85.6%/96.7%** (WER can exceed 100% due to insertions; the timed bins and whole-clip alignment differ). No adjacent-word seam candidates were flagged in these public runs. Whisper 10-minute and hour runs remain unmeasured; the long Parakeet results are not a three-model sustained comparison.

Inputs are the existing [iOS generator/probes](../ios/README.md#accuracy-follow-up-real-voices-and-the-short-note-omission), not regenerated between engines. SHA-256: `note.m4a` `18d998c553ef25da2f5aa19265ea4bd8706f047a94c52ec5cdd07923e45dcfcd`; `conversation-10m.wav` `d53b5e542228ca9059b12e46609b419fad8de64f9d2894c980007746bbb1481f`; `meeting-60m.wav` `ffaca7dc1056d625e1ab7ef1b7cdf68aa4c2648f44feb380fbce4943bc9da48c`. Start with [models.json](app/src/main/assets/models.json) for exact repo revisions, byte lengths, hashes and settings. [bootstrap-native.sh](Tools/bootstrap-native.sh) pins the sherpa AAR and whisper.cpp source archive. All three are four-thread CPU baselines, no GPU, no model prompt continuity, no duration routing. Parakeet uses the released ONNX Runtime from the AAR and native TDT timings; Whisper uses multilingual weights, auto language **per window**, greedy, no temperature fallback, experimental token times with genuine segment fallback. Untested settings are not substitutes for these results.

## Emulator reliability checks (separate from timing)

- **Saved audio under screen lock:** `dataSync` FGS active, emulator entered `Asleep`; hour continued offline through all 139 windows. No partial wake lock. Actual Doze/OEM behavior on an unplugged phone is untested.
- **Pause and process death:** on the 10 min Parakeet clip, paused from the notification at window 19 (08:14). Force-stopped while paused, reopened and resumed at 19. Executed Task Manager-equivalent `cmd activity stop-app` during processing; no process remained. Reopened at window 22 (09:32), exported the partial and resumed. Final checked by the scorer: resume from 22, identical committed prefix, all 24 windows in order, and **identical timed segments to the uninterrupted baseline**. The killed attempt has no fabricated end telemetry.
- **Notification denial and quota:** with `POST_NOTIFICATIONS` revoked, started visibly; Home paused at 02:10 and removed the FGS. On the final APK, set the emulator `data_sync_fgs_timeout_duration` to 8000 ms, started Whisper Base on the hour and sent it to background. Android timed it out; the FGS stopped and the report retained three windows (01:18). Restored the setting, resumed, then tested the in-app Pause action without losing the saved cursor.
- **Screen-off capture:** separate `microphone` FGS and `RECORD_AUDIO` AppOps running while asleep. Notification Pause released the mic. Timer stayed at 00:30 while paused; `stop-app` and relaunch did not reopen the mic. Explicit Resume and notification Stop and save produced a 00:38 private file and released the mic. This proves the emulator capture path, not acoustic quality under a real lock, call or headset change.
- **Ogg/Opus share:** shared a synthetic Opus note from Android Files, renamed the external source away, force-stopped, reopened offline and transcribed the private copy. Actual WhatsApp/Telegram sharing remains a phone check. Tapping the 00:07 line on the original M4A advanced the Media3 player to that position and played. Instrumentation tested compressed tone timing across the seam for Ogg, M4A and MP3.
- **Silence:** final release completed a 54-second digital-zero WAV in three window commits with no text.
- **Checks:** release assembly, release lint (0 errors; advisory warnings), four JVM tests, four Android instrumentation tests and two shared iOS Python scorer tests passed. APK ZIP 16 KB alignment and ARM64 ELF `PT_LOAD` alignment checked; only a 4 KB emulator was run. No `INTERNET` permission in the delivered manifest. Not tested on hardware: secure keyguard, timeout/Doze behavior, device transfer, route/call interruption, actual battery drain, 16 KB runtime and OEM background policies.

The local handoff under `~/dev/agents/amicoscript-android/phase0/` includes the APK, checksum, release/test logs and emulator JSON/score outputs. It includes no private recordings or private reference text.

## Speaker diarization spike (emulator plus the same library on a Mac)

**Recommendation: ship sherpa-onnx `OfflineSpeakerDiarization` with pyannote segmentation 3.0 and WeSpeaker CAM++ (LM) as an optional 35.3 MB download. Ask "How many people?" in the "Chi parla?" sheet.** With the count given, it found both speakers on every public two-speaker input and labeled 91.9–100% of transcript sentences correctly. Without a count, use a clustering threshold of 0.9, not sherpa's default 0.5. At 0.5, `crixb` came out as 10 speakers and `ppgjx` as 14. No physical Android phone was attached. Timings come from the emulator below. Accuracy comes from the emulator and from the same sherpa-onnx 2.0.4 native library on the Mac host, which gave identical scores where both were run.

**Models**, from pinned Hugging Face revisions, with SHA-256:

| Role | File | Revision | Bytes | SHA-256 | Licence |
|---|---|---|---:|---|---|
| Segmentation | [`model.onnx`](https://huggingface.co/csukuangfj/sherpa-onnx-pyannote-segmentation-3-0/blob/9403a6902bb58e3d5ae8c7e77c3422de279db2e0/model.onnx) (pyannote/segmentation-3.0) | `9403a690` | 5,992,913 | `220ad67ca923bef2fa91f2390c786097bf305bceb5e261d4af67b38e938e1079` | MIT |
| Embedding (recommended) | [`wespeaker_en_voxceleb_CAM++_LM.onnx`](https://huggingface.co/csukuangfj/speaker-embedding-models/blob/7829dca2f727a909e19d85983779c16db91a8f98/wespeaker_en_voxceleb_CAM++_LM.onnx) | `7829dca2` | 29,281,678 | `0be5daa2973ccf935ff75016ac908e78a2b8bba6b0d92a4d51474a6f4e767704` | Apache-2.0 ([WeSpeaker card](https://huggingface.co/Wespeaker/wespeaker-voxceleb-campplus-LM)); trained on VoxCeleb |
| Embedding (tested) | `wespeaker_en_voxceleb_resnet34_LM.onnx` | `7829dca2` | 26,530,589 | `ce2c5db3fb2c438f1d58de35577c951bc27ea0d41ef74968de4a480a1a59e39b` | CC-BY-4.0 |
| Embedding (tested) | `3dspeaker_speech_campplus_sv_zh_en_16k-common_advanced.onnx` | `7829dca2` | 28,281,165 | `53cab20ba8f2eb2f6e2d89ecc18e88ef3222169b61b4419cbc13666744a4574b` | Apache-2.0 |

The int8 segmentation model (1,540,506 bytes, `d582f4b4c6b48205de7e0643c57df0df5615a3c176189be3fc461e9d18827b5d`) scored the same as fp32 on the 10-minute input (DER 7.1% vs 8.6%). It was timed only while the CPU was shared, so it needs a clean timing before it replaces fp32.

**Harness.** [`SpeakerDiarizationSpikeTest`](app/src/androidTest/java/org/amicoscript/phase0/SpeakerDiarizationSpikeTest.kt) is an instrumentation test, not app code. It reads a 16 kHz mono WAV and optional `NAME.transcript.json` from the debug app's private `files/diarization`. It runs the diarizer, then gives each transcript segment the speaker with the most overlap in time, using the same rule as iOS. It writes `NAME.TAG.diarization.json` with load and diarize time, peak `VmRSS` and Java heap sampled every 100 ms, turns and labeled segments. A unit test covers the assignment rule. Scoring uses the shared [iOS scripts](../ios/Tools/DiarizationSpike/scripts).

```sh
adb push model.onnx wespeaker_en_voxceleb_CAM++_LM.onnx a.wav a.transcript.json /data/local/tmp/
adb shell run-as org.amicoscript.debug sh -c "'mkdir -p files/diarization && cp /data/local/tmp/*.onnx /data/local/tmp/a.* files/diarization/'"
adb shell am instrument -w -e class org.amicoscript.phase0.SpeakerDiarizationSpikeTest#diarizeRequestedFiles \
  -e diarizationInputs a.wav -e diarizationSegmentation model.onnx -e diarizationEmbedding wespeaker_en_voxceleb_CAM++_LM.onnx \
  -e diarizationClusters 2 org.amicoscript.debug.test/androidx.test.runner.AndroidJUnitRunner
adb shell run-as org.amicoscript.debug cat files/diarization/a.wespeaker_en_voxceleb_CAM++_LM-k2.diarization.json
```

Inputs, references and transcript segments are the same as the [iOS spike](../ios/BENCHMARKS.md#speaker-diarization-spike-mac-only-not-yet-on-the-iphone): VoxConverse dev, with the 10 min, looped 60 min and phone-band versions of `evtyi`.

**Emulator timing.** New AVD `amico-diarization`: ARM64 Android 16 AOSP, 4 vCPUs, 6 GiB, Apple M4 host. The `amico-dev` emulator was left alone. Debug APK, 4 ONNX Runtime CPU threads. Single runs with the host otherwise idle. RSS counts shared pages in full and is not PSS.

| Input | Embedding / clustering | Speakers | DER | DER, 0.25 s collar | Segments right | Diarize wall | RTF | Peak RSS |
|---|---|---:|---:|---:|---:|---:|---:|---:|
| evtyi 10 min | CAM++ LM, 2 speakers | 2/2 | 8.6% | 1.3% | 100% (35) | 52.2 s | 0.087 | 530 MB |
| evtyi 60 min (looped) | CAM++ LM, 2 speakers | 2/2 | 8.9% | 1.4% | 100% (207) | 340.6 s | 0.095 | **1,193 MB** (Java heap 241 MB) |
| evtyi 10 min | ResNet34 LM, threshold 0.5 | 2/2 | 8.6% | 1.3% | 100% (35) | 99.6 s | 0.166 | 501 MB |

The hour does **not** fit the app's normal heap. sherpa's Kotlin `process(FloatArray)` needs the whole recording as one Java array: 230 MB for an hour. The first attempt failed with `OutOfMemoryError` at the 192 MiB heap growth limit. The hour above ran with a local, uncommitted `app/src/debug/AndroidManifest.xml` that set `android:largeHeap="true"`. Before shipping, either use `largeHeap` or pass audio to the C API without a Java copy (sherpa's JNI could read samples from a file or direct buffer). Even then the hour peaked near 1.2 GB RSS on the emulator. Recordings up to about 30–40 minutes fit the default heap.

**Accuracy (sherpa-onnx 2.0.4, same native library on the Mac host)**, with fp32 segmentation:

| Input | ResNet34, 0.5 (default) | ResNet34, 0.8 | CAM++ LM, 0.9 | CAM++ LM, 2 speakers | Segments right, CAM++ 2 speakers |
|---|---|---|---|---|---:|
| crixb (11% overlap) | 10/2, 41.1% | 3/2, 9.0% | 2/2, 7.4% | 2/2, 7.4% | 96.0% (75) |
| ntchr | 5/2, 4.8% | 2/2, 1.2% | 2/2, 1.2% | 2/2, 1.2% | 98.6% (69) |
| ppgjx | 14/2, 51.0% | 5/2, 45.0% | 3/2, 9.6% | 2/2, 7.9% | 91.9% (124) |
| hycgx | 3/2, 5.3% | 2/2, 3.1% | 2/2, 3.3% | 2/2, 3.3% | 94.9% (99) |
| nxgad (20% overlap) | 4/2, 9.9% | 2/2, 5.6% | 2/2, 5.6% | 2/2, 5.6% | 96.7% (30) |
| evtyi 10 min | 2/2, 8.6% | 2/2, 8.6% | 2/2, 8.6% | 2/2, 8.6% | 100% (35) |
| evtyi 10 min, phone band | 4/2, 40.9% | 2/2, 8.1% | 2/2, 8.1% | 2/2, 8.1% | 100% (34) |
| bspxd (3 speakers) | 9/3, 26.2% | 3/3, 6.0% | 3/3, 5.8% | — | — |
| rcxzg (4) | 9/4, 22.2% | 4/4, 11.2% | 3/4, 23.8% | — | — |
| dbugl (8) | 19/8, 16.2% | 9/8, 4.0% | 8/8, 4.2% | — | — |
| vmaiq (17) | 32/17, 22.4% (emulator) | — | 10/17, 11.8% | — | — |

Cells show speakers found/reference and DER (no collar, overlap scored). The emulator gave the same numbers wherever both ran: ResNet34 at 0.5 on all ten clips, and CAM++ with 2 speakers on the 10-minute input. The 3D-Speaker CAM++ zh/en model was 2/2 with 2 speakers but worse on `ppgjx` (50.9%). ResNet34 with 2 speakers also failed `ppgjx` (43.1%), so CAM++ LM is the only embedding tested that handled it.

**Limits.**
- **Overlapping speech:** pyannote 3.0 gives one speaker per frame, so crosstalk is mostly missed speech. Label whole sentences.
- **More than 4 speakers:** counts drift (`rcxzg` 3/4, `vmaiq` 10/17 at threshold 0.9). Offer up to 4 names and allow merging and splitting.
- **Phone-call audio:** band-limited speech worked here with CAM++ (8.1% DER, every sentence right). Real codecs and line noise are untested.
- **Speed and memory:** about 5.7 minutes for an hour on the emulator. Run it as a foreground-service job after transcription, not live. The Java array and 1.2 GB RSS are the main risks on 4–6 GB phones.
- **Italian:** no Italian two-person interview was supplied, so no Italian check was done.

**Still to measure on a phone:** wall time, RSS/PSS, heap, thermal and battery for 10 and 60 minutes on a mid-range and a flagship phone.

## Speaker labels app validation

This rerun uses the production PCM import, Parakeet INT8 transcription, speaker-count hint (2), and the post-transcription foreground-service path. It installed the exact pinned speaker files from a local fixture source through the production size, SHA-256, native probe and receipt checks. The measured run was offline on the ARM64 Android 16 AVD (four vCPUs, 6 GiB) on an M4 shared with other builds and Simulator work.

| VoxConverse input | Voices | DER | DER (0.25 s collar) | App segments correct | Speaker pass wall | Peak RSS | Peak live Java heap / limit |
|---|---:|---:|---:|---:|---:|---:|---:|
| `evtyi` looped (3,600 s) | 2/2 | 8.9% | 1.4% | 100% (823) | 767.9 s | 1,258 MB | 16.4 MB / 192 MiB |
| `nxgad` (20% overlap, 170 s) | 2/2 | 5.5% | 2.7% | 98.2% (57) | 12.0 s | 486 MB | 8.3 MB / 192 MiB |
| `crixb` (11% overlap, 300 s) | 2/2 | 7.2% | 1.7% | 96.1% (103) | 28.7 s | 519 MB | 16.9 MB / 192 MiB |

The full hour service job took 911.7 s, including ASR. The shorter runs were separate warm-pack trials. The emulator UI was also exercised for the recording save chips, sample playback, custom naming, merge, confirm and single-line reassignment. Separately, the app removed the speaker pack and downloaded it again over its pinned HTTPS path, then reported it ready after the local probe. Speaker-pass time is from the service's separation status to completion, including load, PCM conversion, inference and journal commit. RSS and live Java heap were sampled every 100 ms from the same app process and include the UI and residual ASR allocations; MB are decimal. The speaker pass was not a clean speed A/B against the spike. The hour is still memory-intensive in native code but needs no `largeHeap`: JNI reads bounded blocks of the existing PCM cache into a native Float mapping and passes it straight to the sherpa C API. There is no hour-sized managed allocation or JNI array copy. This does not certify performance on a mid-range phone or prove hour-long accuracy on a novel recording: the input loops two voices.

To repeat, use the separate `org.amicoscript.debug` package on an ARM64 emulator. Place a spike WAV and the flat pinned speaker and ASR files (named as in `models.json`) in `files/speaker-validation` via `run-as`. Run:

```sh
adb shell am instrument -w \
  -e class 'org.amicoscript.phase0.SpeakerPipelineTest#publicVoxConverseThroughService' \
  -e speakerPipelineInput evtyi-60min.wav \
  org.amicoscript.debug.test/androidx.test.runner.AndroidJUnitRunner
```

Pull `files/speaker-validation/evtyi-60min.app.diarization.json` with `run-as` and use the spike scorer with the matching RTTM. Only use public or consented fixtures; the report contains the actual transcript text and stays local unless explicitly copied. Next: physical mid-range and flagship memory (including peak PSS), thermal, screen-off/cancel behavior, and a consented Italian interview.

## Physical-phone collection (required before any model choice)

1. Use the same signed **release** APK on a recent 6–8 GB mid-ranger and a recent flagship, ideally different chipsets/OEMs (also try a 4 GB older phone later). Note model/SoC/RAM, Android/security patch, battery profile, ambient conditions, build SHA and page size (`adb shell getconf PAGE_SIZE`). Follow the [README](README.md) to prepare all three packs. Record pack preparation failures and storage needed. USB adds power; disconnect it for timing and battery trials. Disable Wi‑Fi as well as enabling airplane mode, force-stop once, then reopen. Do not attach Studio or leave another benchmark running.
2. Generate/copy the inputs once from the repository root, not separately per tier. Keep the actual [16 s note](../ios/BENCHMARKS.md#beta-02-follow-up-real-speech-and-short-notes), noisy 10 min, noisy synthetic hour and a consented, naturally bilingual reference meeting. Public alternating voices help but are not a substitute for natural switches in a single speaker. Also collect English-only, Italian-only, all-silence and the note tail variants. Preserve audio hashes and the exact, human-checked reference including repetitions. For per-language scoring add a local JSON object `{"sha256":"…","utterances":[{"language":"en","start":0.5,"end":6.8,"text":"…"}]}`; use original times and split by spoken language. Do not upload the private audio or reference.

   ```sh
   INPUTS="$HOME/dev/agents/scratch/amico-android/phone-inputs"
   python3 mobile/ios/Tools/benchmark_audio.py "$INPUTS"  # requires installed Samantha and Alice voices
   python3 mobile/ios/Tools/benchmark_note_probes.py "$INPUTS/note.m4a" "${INPUTS}-note-probes"
   uv run --no-project --with pyarrow python mobile/ios/Tools/benchmark_public_speech.py "${INPUTS}-public"
   shasum -a 256 "$INPUTS"/*.m4a "$INPUTS"/*.wav
   adb push "$INPUTS"/*.m4a "$INPUTS"/*.wav /sdcard/Download/AmicoPhase0/
   ```

3. Use **Transcribe**/**Transcribe again** to run each candidate against those exact copies. Keep uninterrupted release runs separate from background stress/recovery. Run at least two unplugged hour trials per candidate/device; alternate engine order, cool to nominal between runs, and record screen state and whether OS throttling, load errors or kills occurred. Compare both idle-screen and screen-off trials; never mix battery-saver, charging and unplugged runs. Sampled limits on the mid-tier: ≤900 s wall for the hour (RTF ≤0.25), ≤1.5 GB peak RSS, no crash/OS kill, reasonable thermal and battery behavior. Repeat using a real bilingual long recording before claiming useful quality, and compare to your local desktop baseline with the same references. A short note or synthetic WER alone does not pass.
4. After each run, open **More → Transcription details → Export measurements**. Use **Metrics only** for performance and, for local scoring, **Include text** to a local folder (e.g. `Internal storage/Download/AmicoPhase0`). Pull only deliberately chosen files, after the timing trial. Do not publish private transcript text, “heard” excerpts or references without consent. Score the noisy/synthetic media with the exact generated manifest. For public/consented audio use `--utterances`; its time-binned per-language numbers are approximate where only segment timing exists and must be checked by ear. Review missing sentences, negations, figures, names and seam duplicates with a bilingual listener; record timestamped failure counts and whether playback drifted at early/late lines.

   ```sh
   python3 mobile/android/Tools/score-run.py "$INPUTS/meeting-60m.wav" \
     "$INPUTS/meeting-60m.txt" /path/to/phone-export-with-text.json --manifest "$INPUTS/manifest.json"
   # For iOS/desktop interchange or an independent check:
   python3 mobile/ios/Tools/score_transcript.py "$INPUTS/meeting-60m.txt" \
     /path/to/phone-export-with-text.json --manifest "$INPUTS/manifest.json"
   ```

5. In **separate trials** with a clean baseline for the same clip/model: let several windows commit, then Pause inside the app; repeat with the notification action while locked. Relaunch offline and Resume. Repeat with `adb shell cmd activity stop-app org.amicoscript` (`org.amicoscript.phase0` for legacy APKs through `0.8-dev`), explicit force-stop and a reboot (never expect automatic work restart). Export partial **after** the stop and before Resume, then export final. `score-run.py --before-resume PARTIAL --baseline COMPLETE_BASELINE …` checks byte-for-byte committed segment data and that the next attempt starts at the saved cursor. Also verify the actual timestamp can play after the original provider’s grant/source is gone.
6. Deny `POST_NOTIFICATIONS` or disable the transcription channel, start visibly, then Home/lock. Verify no progress beyond its last authorized commit, a clear paused state and successful manual resume. With notifications allowed, check **Pause** and screen-off progress unplugged, after switching apps and under the OEM’s default power restrictions. On API 35+ test timeout on a dedicated test device: `adb shell device_config put activity_manager data_sync_fgs_timeout_duration 15000`; start a long job, send it to background, verify FGS stopped and saved cursor, then `adb shell device_config delete activity_manager data_sync_fgs_timeout_duration`. Android version/OEM may require a longer quota override or compat flag; record exactly what actually happened. If continuous execution is unreliable, ship foreground-only with saved resume, not a background guarantee.
7. Separately record speech with the screen locked; Pause from the service notification, verify mic privacy indicator off and no time growth while paused; reopen, Resume, Stop and save. Listen across the join and confirm pause duration excluded. Repeat with an incoming call/input silencing, unplugging a headset, permission revoked, `stop-app`, and low storage. No automatic mic reacquisition after interruption. Share an actual WhatsApp/Telegram Opus message, remove source access after import, then cold-start offline and transcribe/play it. Check 16 KB device/emulator, logs, network permissions and device-transfer exclusions on the actual release.

**Return per device:** release APK SHA, device/OS/SoC/RAM and trial notes, all metrics-only exports (including failures/interrupted runs), the non-sensitive input hash list, local WER/cue and manually adjudicated phrase/repetition totals, and an interruption matrix with before/after cursors, timing and outcome. Keep private audio/text on the phone or the user’s offline scoring computer. Send synthetic text exports only if needed to reproduce a fault. Select the smallest candidate that passes accuracy, retention and sustained gates on each supported tier; if none does, revise or narrow support before beta.

**Cost flags:** the 672 MB Parakeet pack plus cached audio needs real storage and sustained-RSS validation; the PoC’s private PCM cache is ~115 MB extra per hour. Native artifact alignment is not 16 KB runtime certification. ASR via `dataSync` must be justified separately from microphone capture before Play submission. A model-distribution UI, in-app deletion, accessibility/localization, signed update behavior, and real-device QA are beta work. Nothing here validates optional summaries or their RAM/thermal budget.
