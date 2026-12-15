# iOS benchmark status

**Recommend Parakeet v3 for long recordings on the tested iPhone, with Whisper Small still selectable.** Parakeet completed the 60-minute synthetic bilingual meeting in 3:39, peaking at 600 MB with 0.30% WER. It also led on the 10-minute phone test. On the 16-second note, however, Parakeet omitted the English sentence on both the iPhone and Simulator; Whisper kept both languages. The app's current default is unchanged. Before changing the general default, validate on real speech and reproduce the short-note omission.

## Physical iPhone — measured results

A signed Release build installed and launched on an iPhone 17 Pro (iOS 27.2.1, build 24B156) after trusting the development profile. Both short-note transcripts and their matching benchmarks were exported from the phone and scored locally. The reports carry the same input SHA-256, which matches the generated note. Both 10-minute and both 60-minute phone runs match their respective generated WAVs by SHA-256. Parakeet's hour run was uninterrupted; Whisper's hour job completed across five attempts. The tester reported that the screen went off and they had to relaunch the app. This is consistent with the foreground-only implementation, which requests cancellation on backgrounding. A controlled offline force-quit/relaunch trial with before/after checkpoints is still pending. See [the collection instructions](README.md#collect-the-phone-benchmark).

| Input | Engine | Download / first load / warm load | Wall-time RTF | Peak memory | Thermal / battery | WER |
|---|---|---|---:|---:|---|---:|
| 16 s bilingual note (M4A) | Whisper Small | 10.57 s / 19.01 s / 0.59 s | 0.0395 (0.63 s wall) | 610 MB | Nominal; 50% → 50%, charging | 0/17 edits (0%) |
| 16 s bilingual note (M4A) | Parakeet v3 | 19.06 s / 14.05 s / 0.38 s | 0.0070 (0.11 s wall) | 578 MB | Nominal; 55% → 55%, unplugged | 8/17 edits (47.1%) |
| 10 min noisy conversation (WAV) | Whisper Small | Reused setup / 0.89 s warm load | 0.0975 (58.53 s wall) | 659 MB | Nominal; 55% → 55%, unplugged | 561/975 edits (57.5%) |
| 10 min noisy conversation (WAV) | Parakeet v3 | Reused setup / 0.36 s warm load | 0.0538 (32.26 s wall) | 613 MB | Nominal; 55% → 55%, unplugged | 2/975 edits (0.21%) |
| 60 min noisy meeting (WAV) | Whisper Small | Reused setup / 0.58–0.86 s warm loads | Not comparable; 4:54 active across 5 attempts | 691 MB | Nominal; 55% → 50%, unplugged | 3,362/5,945 edits (56.6%) |
| 60 min noisy meeting (WAV) | Parakeet v3 | Reused setup / 0.38 s warm load | 0.0607 (3:38.53 wall) | 600 MB | Fair throughout; 50% → 45%, unplugged | 18/5,945 edits (0.30%) |

Both short runs used internal word timings but did not export word timestamps. Whisper was charging and Parakeet was unplugged; neither changed the battery reading, and these are not comparable drain measurements. Their RTF and sampled memory are short-run data, not evidence that the one-hour targets are met.

Both 10-minute phone runs saved all 24 windows and were within the speed and memory targets for this input. The transcripts contained segment times but no exported word times. The segment-based cue check found **22/22** scripted boundary phrases exactly once for Parakeet and **8/22** for Whisper. That cue score includes recognition errors and is not evidence of lost checkpoints. The desktop pipelines, with different windowing and decode settings, scored 22.1% WER (Whisper) and 43.2% (Parakeet) on the same WAV.

Both hour runs saved all 139 windows. Parakeet rendered 137/138 scripted boundary phrases exactly once; Whisper rendered 61/138 exactly once. Whisper's **0.0798 checkpoint-processing RTF** excludes interruptions and any discarded work. The sum of its five transcription wall times excludes gaps and model reloads and cannot substitute for an uninterrupted RTF. The runs started at different battery levels and thermal states; both fell by five percentage points, which is not a controlled comparison of energy use.

**Promotion criteria:** Parakeet met the **0.25 sustained RTF** and **1.5 GB sampled peak footprint** targets on the synthetic hour, with lower WER than desktop Parakeet (43.2%) on the same input. Whisper met the memory limit but has no uninterrupted hour RTF here. Confirm checkpoint retention in a controlled offline interruption test; validate accuracy on real speech and short mixed-language notes before promoting a general default.

## What ran locally

| Check | Result |
|---|---|
| Release app, iOS arm64 | Built unsigned and signed with Xcode 27.3. Signed install and launch passed on iPhone 17 Pro. |
| Release app, iPhone 16 Pro Simulator / iOS 26.5 | Built, installed, and launched. |
| Native engine smoke test, same Simulator | Both pinned models downloaded and specialized. Both reloaded from disk after relaunch and completed the same 16 s M4A; the run controller produced benchmark and transcript JSON for each. WhisperKit also completed all 24 windows of the 10-minute WAV. The simulator used CPU, not the phone's Neural Engine. |
| Native relaunch trial, same Simulator | Force-quit the 10-minute Parakeet run after window 4. Relaunch restored all 15 saved segments; resume reached window 5 without changing any saved segment. Canceled the trial there; there is no full-run Parakeet WER for this file on Simulator. |
| Swift Testing (macOS arm64) | 3 passed: resample/silence checkpoint; cancellation + DB reopen + overlap/double-jitter seam; Swift JSON interchange. |
| Python unittest | 2 passed: actual desktop JSON/SRT export of shared fixture and WER normalization. |

Quality spot checks with the supplied synthetic generator, **not iPhone measurements**:

| Input | Simulator WhisperKit Small | Simulator FluidAudio v3 | Desktop faster-whisper Small | Desktop parakeet-mlx v3 |
|---|---:|---:|---:|---:|
| Bilingual note (17 reference words) | 0/17 edits (0%) | 8/17 (47.1%) | 8/17 (47.1%) | 8/17 (47.1%) |
| Noisy conversation (975 words) | 499/975 (51.2%) | Partial recovery trial only | 215/975 (22.1%) | 421/975 (43.2%) |
| Noisy meeting (5,945 words) | Pending | Pending | Pending | 2,568/5,945 (43.2%) |

Simulator settings were WhisperKit 1.1.1 multilingual `openai_whisper-small`, language detection per window, temperature 0 + default fallbacks, topK 5; FluidAudio 0.18.7 Parakeet TDT 0.6B v3 INT8 encoder with default TDT decoding and no language hint. Both used internal word timings. WhisperKit rendered 11 of the 22 scripted boundary cues exactly once on the 10-minute recording. The missing or imperfect cues also include speech-recognition errors; this is not a measurement of checkpoint loss. Desktop ran cached models on Apple Silicon (macOS 26.7.3), with faster-whisper/CTranslate2 CPU int8, beam 5, language auto, VAD off, word times on; or `backend/core/asr_parakeet.py` with local MLX v3, auto language, 120 s windows/15 s overlap and word times on. No desktop timing comparison is reported: the runs were not isolated from development workloads. Published Argmax and existing desktop benchmarks use other audio and settings.

## Beta 0.2 follow-up: real speech and short notes

The model variants and decode settings are unchanged. The phone timings above are from 0.1.0; the following is a quality check, not a 0.2 physical-device benchmark. For 0.2, a controlled process termination in Simulator at window 2 restored all six saved segments unchanged and completed all six windows after relaunch with FluidAudio's offline mode enabled. The signed 0.2.0 build was installed in place and launched on the iPhone 17 Pro. Physical-iPhone checks for screen-lock recording, idle-timer behavior, and offline recovery are still pending.

| 132-second VoxPopuli EN/IT sample (308 reference words) | Parakeet v3 | Whisper Small |
|---|---:|---:|
| iPhone 16 Pro Simulator, on-device adapters | 102/308 edits (33.1%) | 246/308 (79.9%) |
| Desktop, same audio, different pipelines and windowing | 249/308 (80.8%) | 183/308 (59.4%) |

The input is an alternation of ten excerpts from different speakers in [VoxPopuli](https://huggingface.co/datasets/facebook/voxpopuli), not a natural code-switched conversation. See [the fixture generator](Tools/benchmark_public_speech.py) for the pinned dataset revision and per-utterance provenance. The synthetic hour's 0.30% Parakeet WER did not carry over to this input. A naturally bilingual recording with a reference remains necessary.

The short omission is reproducible with the same Parakeet adapter and weights in Simulator: the original 16-second M4A and its identical-length PCM WAV both omitted the English sentence; an English-only excerpt retained it. Keeping both sentences but changing only trailing silence (12 s total or 28 s total) restored both sentences. This implicates duration-sensitive processing rather than the container format or an inability to hear English. The exact upstream cause is not established; no trimming, padding, or automatic engine switch has been added. [Regenerate the probes](Tools/benchmark_note_probes.py) for verification on the phone.

## Reading the exported JSON

- **`modelPreparation`** reports elapsed model download (Whisper includes the tokenizer) and first Core ML load/specialization. The downloaded artifacts are `.mlmodelc`; this time is initial device specialization/load, not raw `.mlpackage` conversion time. Whisper uses explicit prewarm; Parakeet's first local load includes deserialization and any lazy backend setup. Measured phases can depend on iOS cache state. If specialization is deferred until first prediction, that work counts toward transcription wall time.
- **`attempts[].warmLoadSeconds`** measures a fresh model instance loaded from disk for that attempt. Its platform record captures the hardware identifier, OS, simulator flag, app version and Low Power Mode at run start.
- **`sustainedRealTimeFactor`** = wall time from after warm load through the last checkpoint/UI update, divided by original audio duration. Present only for an uninterrupted completed attempt. **`checkpointProcessingRTF`** uses saved windows only (audio read, decode, and stitch; excludes DB/UI overhead and discarded interrupted work).
- **Memory** is app-process physical footprint from `TASK_VM_INFO`, sampled approximately every 250 ms during warm load and transcription, not a Core ML allocation breakdown. Take the higher of `warmLoadPeakFootprintBytes` and `health.peakFootprintBytes`. A brief spike between samples can be missed. **Thermal/battery** are start/peak/end thermal states and start/end battery percent plus power state during transcription; Simulator and some situations return no battery value. Subtract the starting percentage from the ending percentage for percentage-point change; short runs may not register a change.
- **Quality** is WER against the same reference using the local scoring tool. Report input SHA-256, WER, whether JSON contained word timings, and any omissions or duplicate phrases around boundaries. Diarization is not enabled. The generated inputs are controlled synthetic tests, not a benchmark of overlap between real human speakers.
