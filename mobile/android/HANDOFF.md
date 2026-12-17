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

The release APKs have the same sideload ID (`org.amicoscript.phase0`) and use this Mac’s local development key. Upgrade with `adb install -r`; do not clear data. Use the same signed APK for all timed comparisons on the two physical tiers. [Pinned model pack definitions](app/src/main/assets/models.json) are unchanged.

## What is built

- **Phase 0:** system picker and Opus share import with a private copy, separate mic and saved-file services, local model preparation, original-time playback, and atomic 26-second checkpoints. Tested release on ARM64 Android 16 emulator in airplane mode, including notification denial, quota timeout, screen-off job and `stop-app` recovery. On the noisy 10-minute Parakeet run, the resumed transcript was identical to the uninterrupted one.
- **App increment `0.2-dev`:** export the selected trial’s transcript as TXT, Markdown or SRT through Files. TXT/Markdown can omit times; SRT always includes them. Clearly label incomplete exports. Keep benchmarks separate. Delete a recording with confirmation, cascading to all of its trials and benchmarks. A durable removal receipt lets launch finish deletion after process death without resurrecting a saved recording from its draft. Unrelated recordings and user-exported copies are untouched.
- **Verified for this increment:** release build and lint, seven JVM tests and five emulator instrumentation tests. Installed over the Phase 0 release without clearing data; the old transcript and model remained available offline. Saved a timestamped SRT and a TXT without timestamps through Files. Confirmed deletion survived restart and left the already-exported SRT intact. Connected tests now use `.debug` and do not install over the sideload app.

- **UI increment `0.3-dev`:** cobalt Welcome with explicit model setup, grouped recording library with local title and latest-trial text search, live and paused recorder, separate import/share/save review sheets, committed transcription progress, and a fixed cobalt player above the Literata transcript. Search opens the matched saved trial and positions playback without starting it. Selection, acceptance of imports, deletion and exports still use the existing private storage. Pre-existing receipts stay readable and are not assigned invented dates. The new screen labels have English and Italian resources; older model, diagnostic and service copy is not fully localized.
- **UI verification:** Android 16 ARM64 emulator: recorded, paused, resumed and saved a draft; installed a local model pack and transcribed a synthetic Opus file; opened a search hit at 0:27 without playing; skipped back 15 seconds and wrote an SRT through Files. Inspected light and dark reader layouts. This was a UI smoke test, not a model comparison or a physical-device check.
- **Still to align:** the folder/tag filter and organization, editing titles in the save sheet, suggested titles from an on-device model, model removal and notification-action polish. There are no fake controls for these features. Physical phone validation and model selection remain separate.

## Product work vs. promotion

1. **Hardware and audio owner:** run the protocol in [BENCHMARKS.md](BENCHMARKS.md#physical-phone-collection-required-before-any-model-choice). Use identical inputs on both tiers and score consented speech locally. Parakeet’s emulator hour was fast but exceeded the provisional 1.5 GB RSS threshold and missed seam speech; on the public-voice sample it omitted all five English utterances. Neither Whisper variant kept both original languages of the mixed note. Reproduce the omissions before tuning; do not silently route by clip length or reuse the iPhone ranking.
2. **App work can continue without a default:** finish recovery, model storage controls and localization, and refine the recorder, library and reader on real devices. Keep saved data and exports compatible. Full library organization, edits, optional summaries and Play distribution are not part of this increment.
3. **Promotion gate:** pick a default only after a physical model passes accuracy, retention and sustained wall/RSS/thermal/battery checks on the supported tier. If background execution isn’t reliable, ship foreground-only with saved resume rather than promising continuous processing.

Recordings, inference, and transcripts remain on-device unless the user chooses an export destination. App deletion does not remove Files exports, and is not a forensic wipe. No changes were made to the iPhone app.
