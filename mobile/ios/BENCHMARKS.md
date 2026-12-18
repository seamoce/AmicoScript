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

## Speaker diarization spike (Mac only, not yet on the iPhone)

**Recommendation: ship FluidAudio's offline diarizer as an optional 21.8 MB download, run once after transcription, and ask "How many people?" in the "Chi parla?" sheet.** On every public two-speaker clip it found both speakers and labeled 90–100% of transcript sentences correctly. The 60-minute input took 10.6 s. Nothing here ran on an iPhone. The iPhone 17 Pro runs AmicoScript build 9 from uncommitted work, and this build is 8. Installing it would downgrade that app, so the side-by-side build below waits for the owner's go-ahead. The Mac numbers show the models work and are fast. They do not predict iPhone speed or memory.

**Models.** FluidAudio 0.18.7 `OfflineDiarizerManager`: pyannote Community-1 segmentation, WeSpeaker ResNet34 embeddings, PLDA and VBx clustering, from [`FluidInference/speaker-diarization-coreml@df2625ac`](https://huggingface.co/FluidInference/speaker-diarization-coreml/tree/df2625ac79a7ac6b65ad868fee6d80f320da4232). FluidAudio pins this revision itself (`Repo.diarizer.revision`). The download is `Segmentation`, `FBank`, `Embedding`, `PldaRho` `.mlmodelc` plus the PLDA JSON: 21,787,007 bytes. The repo's `provenance.json` lists SHA-256 for each file. Licence: CC-BY-4.0 ([NOTICE](https://huggingface.co/FluidInference/speaker-diarization-coreml/blob/df2625ac79a7ac6b65ad868fee6d80f320da4232/NOTICE.md)), which requires attribution in About. Upstream is [`pyannote/speaker-diarization-community-1`](https://huggingface.co/pyannote/speaker-diarization-community-1), CC-BY-4.0. Default config; Core ML `.all`.

**Harness.** [`App/DiarizationSpike.swift`](App/DiarizationSpike.swift) is compiled only in Debug or with `AMICOSCRIPT_TRANSCRIPT_EXPORT_FLAGS=DIARIZATION_SPIKE`. It runs the diarizer on a 16 kHz mono WAV. Each transcript segment gets the speaker with the most overlap in time (ties go to the speaker heard first). It writes `NAME.diarization.json` with timings, peak `phys_footprint` sampled every 100 ms, turns and labeled segments. The Mac runner [`Tools/DiarizationSpike`](Tools/DiarizationSpike) compiles the same file through a symlink. Its `scripts/` hold the input builder, the VoxConverse extractor, the transcription step and the scorer.

```sh
cd mobile/ios/Tools/DiarizationSpike && swift build -c release
.build/release/DiarizationSpike --models ~/dev/agents/scratch/amico-diarization/models/fluid [--speakers 2] [--cpu] a.wav b.wav
```

On a phone, copy `a.wav` (and optionally `a.transcript.json`) to the app's `Documents/DiarizationSpike/`. Then launch with `AMICO_DIARIZATION_SPIKE=a.wav` (optional `AMICO_DIARIZATION_SPEAKERS=2`, `AMICO_DIARIZATION_CPU=1`) and pull `a.diarization.json`. A side-by-side build compiles unsigned with `AMICOSCRIPT_BUNDLE_ID=com.amicoscript.mobile.diarization INFOPLIST_KEY_CFBundleDisplayName="Amico Diarization"`, so it would not touch the installed app's data. Signing it registers new App IDs and an App Group on the team.

**Inputs.** Two-speaker clips with reference RTTMs from [VoxConverse](https://github.com/joonson/voxconverse) dev, read from [`diarizers-community/voxconverse`](https://huggingface.co/datasets/diarizers-community/voxconverse) shard `dev-00000`. The 10-minute input is the first 600 s of `evtyi` (SHA-256 `81d48d79b072735a38ba1514e5a321cc976a111cf24e6151e9251742255f0955`). The 60-minute input is `evtyi` (866.6 s) looped to 3,600 s (`b299c6d1f8200738fc47a5d45c8837fece28075899910e1cf060965e1aecf430`). It shows time and memory at one hour but repeats the same two voices, so it is not an independent hour of accuracy data. The phone-band variant is the 10-minute input at 8 kHz, 300–3400 Hz, μ-law, back to 16 kHz (`615a0f2891551fc9b027f966f9a053433ee8355743e5be2333e078bc4bc69d6a`). Transcript segments are the sentences from local parakeet-mlx v3 on the Mac, the same model as the app's Parakeet engine.

**Mac Apple M4, macOS 26.7.3, release build.** First load in a new models folder: 10.7 s (download plus Core ML compile). Warm load: 0.06–0.11 s. Peak footprint is the whole process, including about 650 MB that is already there on a 3-minute file. iOS limits and ANE behavior differ.

| Input | Length | Speakers found/ref | DER | DER, 0.25 s collar | Miss / FA / confusion | Segments right | Wall | RTF | Peak |
|---|---:|---:|---:|---:|---|---:|---:|---:|---:|
| evtyi 10 min | 600 s | 2/2 | 9.6% | 2.4% | 3.8% / 5.8% / 0.0% | 100% (35) | 3.1 s | 0.0052 | 768 MB |
| evtyi 60 min (looped) | 3600 s | 2/2 | 9.8% | 2.5% | 4.1% / 5.7% / 0.0% | 97.6% (207) | 10.6 s | 0.0029 | 857 MB |
| evtyi 10 min, CPU only | 600 s | 2/2 | 9.6% | 2.4% | same | 100% (35) | 8.1 s | 0.0134 | 526 MB |
| evtyi 60 min, CPU only | 3600 s | 2/2 | 9.8% | 2.5% | same | 97.6% (207) | 51.0 s | 0.0142 | 659 MB |
| crixb (11% overlap) | 300 s | 2/2 | 9.5% | 3.2% | 5.5% / 2.3% / 1.8% | 92.0% (75) | 1.3 s | 0.0044 | 713 MB |
| ntchr | 406 s | 2/2 | 1.8% | 0.5% | 0.1% / 1.0% / 0.7% | 95.7% (69) | 1.5 s | 0.0037 | 706 MB |
| ppgjx | 523 s | 2/2 | 9.6% | 5.9% | 5.2% / 2.0% / 2.5% | 90.3% (124) | 2.0 s | 0.0038 | 719 MB |
| hycgx | 250 s | 2/2 | 2.7% | 0.3% | 1.2% / 1.0% / 0.4% | 99.0% (99) | 1.0 s | 0.0040 | 718 MB |
| nxgad (20% overlap) | 170 s | 2/2 | 7.1% | 3.7% | 4.9% / 0.4% / 1.8% | 80.0% (30) | 0.7 s | 0.0044 | 693 MB |
| evtyi 10 min, phone band | 600 s | **1/2** | 22.6% | 16.5% | 16.0% / 1.8% / 4.7% | 91.2% (34) | 1.9 s | 0.0032 | 734 MB |
| same, `numSpeakers = 2` | 600 s | 2/2 | 17.9% | 11.8% | 16.0% / 1.8% / 0.0% | 100% (34) | 2.1 s | 0.0035 | 743 MB |
| bspxd | 336 s | 2/3 | 11.4% | 6.6% | 5.3% / 1.5% / 4.6% | — | 1.2 s | 0.0037 | 707 MB |
| rcxzg | 179 s | 3/4 | 15.5% | 10.2% | 1.9% / 3.2% / 10.4% | — | 0.8 s | 0.0047 | 687 MB |
| dbugl | 797 s | 4/8 | 11.5% | 9.1% | 2.8% / 0.7% / 8.0% | — | 2.8 s | 0.0035 | 709 MB |
| dbugl, `numSpeakers = 8` | 797 s | 8/8 | 17.3% | 15.5% | 3.1% / 0.6% / 13.7% | — | 2.8 s | 0.0035 | 714 MB |
| vmaiq | 740 s | 5/17 | 19.1% | 15.0% | 4.0% / 2.5% / 12.6% | — | 2.9 s | 0.0039 | 711 MB |

DER is frame-based (10 ms) with overlap scored and an optimal one-to-one speaker mapping. "Segments right" counts transcript sentences whose assigned speaker maps to the reference speaker with the most time in that sentence. Sentences with no reference speech are skipped. MB = 10^6 bytes. Single runs. Run order matters: the first row includes one-time compile memory.

**Limits.**
- **Overlapping speech** gets one speaker per moment. Crosstalk is mostly counted as missed speech. Short backchannels inside the other person's sentence are where segment labels go wrong (nxgad: 80% by count, 95% by time). Label whole sentences; don't try to split crosstalk in the UI.
- **More than about 4 speakers** is undercounted: 2/3, 3/4, 4/8, 5/17. Forcing the true count did not help (dbugl got worse). Offer up to 4 names, and expect merges to need fixing with "these are two people" or manual reassignment.
- **Phone-call audio:** band-limited speech merged into one voice. Giving `numSpeakers = 2` fixed every sentence label. The 16% missed speech came from segmentation and did not change. Test real call recordings before promising this.
- **Italian:** no Italian two-person interview was supplied, so no Italian check was done. The models are language-independent, but validate on one consented interview before release.

**Still to measure on the iPhone 17 Pro:** wall time, footprint against the jetsam limit, and thermal state for 10 and 60 minutes, `.all` vs `.cpuOnly`, after the owner approves the side-by-side install.

## Speaker labels app validation

This rerun uses the app’s actual import, Parakeet transcription, save-people count (2), post-transcription FluidAudio pass, and persisted line assignments. The side-by-side **Amico Diarization** Simulator build downloaded the pinned Core ML pack, checked size/SHA-256 and ran the local probe. The installed files total 21,786,966 bytes; the spike’s 21,787,007 included FluidAudio’s 41-byte local revision stamp. No recordings or transcripts were sent anywhere.

| VoxConverse input · iPhone 16 Simulator, iOS 26.5 on M4 | Voices | DER | DER (0.25 s collar) | App segments correct | Speaker pass wall | Peak footprint |
|---|---:|---:|---:|---:|---:|---:|
| `nxgad` (20% overlap, 170 s) | 2/2 | 7.1% | 3.7% | 94.3% (35) | 14.1 s | 610 MB |
| `crixb` (11% overlap, 300 s) | 2/2 | 9.5% | 3.2% | 92.0% (88) | 29.5 s | 623 MB |
| `evtyi` phone band (600 s) | 2/2 | 17.9% | 11.8% | 97.2% (107) | 51.7 s | 644 MB |

Wall time includes loading the local speaker models and committing labels; it excludes ASR and initial download. These are single Simulator runs on a shared host, not comparisons with the spike’s Mac runner or measurements of iPhone jetsam/thermal behavior. App ASR segments are not the same units as the spike’s precomputed transcripts. Italian review and line-action UI were exercised on Simulator; its microphone could not start in this session. A physical install was not performed. Before release, measure 10 and 60 minutes on a real iPhone (also check an older supported phone), inspect the jetsam headroom, and try a consented Italian interview. Always use `AMICOSCRIPT_BUNDLE_ID=com.amicoscript.mobile.diarization INFOPLIST_KEY_CFBundleDisplayName="Amico Diarization"` and ask the device owner before installing.

To repeat the app-side score, build with `AMICOSCRIPT_TRANSCRIPT_EXPORT_FLAGS=DIARIZATION_VALIDATION`, prepare ASR and Speaker labels, and copy the public WAVs into `Documents/SpeakerValidation` of the side-by-side app. Launch with `AMICO_SPEAKER_VALIDATION_INPUTS=nxgad.wav,crixb.wav` (use the `SIMCTL_CHILD_` prefix with `simctl launch`). This runs the regular app pipeline and writes local `NAME.app.diarization.json`; pass each JSON and matching RTTM to the spike scorer. `AMICO_SPEAKER_VALIDATION_DOWNLOAD=1` explicitly requests the normal verified speaker-model download if needed. No validation entry point is in the normal Release build.

## Reading the exported JSON

- **`modelPreparation`** reports elapsed model download (Whisper includes the tokenizer) and first Core ML load/specialization. The downloaded artifacts are `.mlmodelc`; this time is initial device specialization/load, not raw `.mlpackage` conversion time. Whisper uses explicit prewarm; Parakeet's first local load includes deserialization and any lazy backend setup. Measured phases can depend on iOS cache state. If specialization is deferred until first prediction, that work counts toward transcription wall time.
- **`attempts[].warmLoadSeconds`** measures a fresh model instance loaded from disk for that attempt. Its platform record captures the hardware identifier, OS, simulator flag, app version and Low Power Mode at run start.
- **`sustainedRealTimeFactor`** = wall time from after warm load through the last checkpoint/UI update, divided by original audio duration. Present only for an uninterrupted completed attempt. **`checkpointProcessingRTF`** uses saved windows only (audio read, decode, and stitch; excludes DB/UI overhead and discarded interrupted work).
- **Memory** is app-process physical footprint from `TASK_VM_INFO`, sampled approximately every 250 ms during warm load and transcription, not a Core ML allocation breakdown. Take the higher of `warmLoadPeakFootprintBytes` and `health.peakFootprintBytes`. A brief spike between samples can be missed. **Thermal/battery** are start/peak/end thermal states and start/end battery percent plus power state during transcription; Simulator and some situations return no battery value. Subtract the starting percentage from the ending percentage for percentage-point change; short runs may not register a change.
- **Quality** is WER against the same reference using the local scoring tool. Report input SHA-256, WER, whether JSON contained word timings, and any omissions or duplicate phrases around boundaries. Diarization is not part of transcription (see the diarization spike above). The generated inputs are controlled synthetic tests, not a benchmark of overlap between real human speakers.
