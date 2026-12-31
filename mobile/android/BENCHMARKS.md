# Android · benchmark ASR

**v18: confronto parziale, nessun motore raccomandato.** Il [protocollo telefoni](#physical-phone-collection-required-before-any-model-choice) separa il banco desktop e le fixture congelate dalle misure Android. Non usare emulatore, desktop o un clip di 32 s per scegliere un default. La scelta resta esplicita.

## Whisper Base: scelta del kernel e misure locali

Per una nuova trascrizione con Base Q5_1, l’app prova `armv8-a+dotprod` solo se il kernel Android espone `HWCAP_ASIMDDP`. Il generico `armv8-a` resta disponibile anche se la libreria ottimizzata non si carica. Whisper Small, pesi, lingue e finestre non cambiano. Le riprese mantengono il kernel già usato; un tentativo salvato prima di questa modifica resta sul generico.

Per confrontare i nuovi export, leggere `attempts[].whisperBackend` e `attempts[].whisperThreads`. Il `modelPin` è invariato perché identifica anche i pesi già installati. Il campo del backend registra la scelta effettiva, compreso il ripiego. Le misure restano locali e non vengono inviate automaticamente.

Il breve confronto sul Redmi 10 che ha motivato il cambio usava il banco isolato 0.25: sul [dialogo YouTube](https://www.youtube.com/watch?v=D_LYDTFt8wQ&t=355s) da 134,61 s, 73,97 → 66,43 s, primo testo 17,22 → 15,40 s, 114 → 115 errori su 376 parole dei sottotitoli. Una sola coppia, USB e schermo acceso. Sui 10 min sintetici il guadagno osservato è stato del 4,7% in una sola coppia.

La release 0.26 installata via USB sullo stesso Redmi ha scelto `dotprod` da sola, con 6 thread, e completato tutte le 6 finestre del dialogo: 72,06 s (RTF 0,535), primo testo a 15,30 s, 424 MB di RSS, 115/376 errori, termica massima 0. Una prova con schermo acceso e alimentazione USB, non appaiata al banco 0.25. Verifica funzionale, non misura del guadagno nella 0.26. Restano da verificare la tenuta a batteria, l’ora, lo schermo bloccato e il ripiego su un telefono senza `dotprod`.

## TinyASR — motore opzionale, non raccomandato

- **Runtime:** [tinyasr](https://github.com/dkaraush/tinyasr/tree/c2e03f26442ab2e4b9e14c3919a85eede2f86d84) (Rust, API C, Apache-2.0), compilato da `Tools/bootstrap-native.sh`; [pesi `en-es-it-pt` INT4](https://huggingface.co/TelegramMessenger/TinyASR/tree/0b8ad96c026b90e3d47e20fa2b3d7b0c87a68239), 38.016.698 byte con Silero VAD e tinylid. `libamico_tiny.so` pesa 1,17 MB.
- **Una lingua per volta:** con la lingua sbagliata il modello spesso non scrive nulla, senza errori. `tinyasr_window.h` divide la finestra alle pause e sceglie la lingua di ogni frase. Se la scelta è incerta e la lingua è nuova per la finestra, legge la frase in entrambe e tiene il testo più lungo. Dove il VAD sente voce e non c’è testo, rilegge in un’altra lingua. Nessuna memoria tra finestre, quindi la ripresa dà lo stesso testo.
- **Perché non basta preferire la lingua già sentita:** la prima versione lo faceva sotto 0,60 di probabilità. Sull’ora sintetica IT/EN dava 326 errori su 5.945 e 17 frasi vuote su 415; ora 83 errori e nessuna frase vuota (Mac, giunzioni semplificate).
- **Errori sul Mac, prima → ora:** VoxPopuli EN/IT 82 → 76 su 308, con rumore a 20 dB 100 → 69 e a 10 dB 164 → 67; conversazione da 10 minuti 44 → 15 su 975; le stesse frasi con 80 ms di pausa 32 → 16, e con rumore a 15 dB 127 → 16; dialogo YouTube 68 → 66 su 376. VoxPopuli italiano peggiora da 50 a 52 su 183. La regola è stata scelta su questi stessi file: serve una verifica su audio nuovo.
- **App, un telefono:** Redmi 10 (Android 13), in carica, ID temporaneo `org.amicoscript.tinyprova`, corse singole nel servizio reale. Memoria: picco `VmRSS`.

| Audio | Tempo | Primo testo | Memoria | Errori |
|---|---:|---:|---:|---:|
| Alternanza sintetica, 78 s | 8,2 s | 3,6 s | 441 MB | 5/79 |
| Dialogo YouTube, 135 s | 27,0 s | 6,0 s | 460 MB | 68/376 |
| VoxPopuli EN/IT, 132 s | 26,7 s | 5,3 s | 446 MB | 75/308 |
| Conversazione sintetica, 10 min, schermo spento | 81,1 s | 3,9 s | 415 MB | 15/975 |

- **Verificato:** pausa e ripresa identiche alla corsa intera sui primi tre file (Redmi; il file da 78 s anche su emulatore), testo identico al Mac su tre finestre, annullamento, lingua scelta a mano, download dall’app (emulatore).
- **Non provati o non risolti:** conversazione bilingue vera, uso a batteria e consumo, un’ora nell’app, un secondo telefono, CPU senza `dotprod`, spagnolo e portoghese. Una lingua fuori dalle quattro viene trascritta male senza avviso. Un errore interno della libreria (`panic=abort`) chiude l’app. Con voci molto basse perde quasi tutto (VoLIP: 563 errori su 613; Base 594).

- **Avviso per le lingue sconosciute:** tinylid nomina la lingua dei tratti con almeno 3 s di voce. L’avviso richiede 8 s nella stessa lingua con probabilità ≥0,9 e meno di 0,03 alle quattro conosciute. La prima regola (≥0,5 e <0,1) prendeva per tedesco o finlandese l’inglese con accento: 121 s in 7.851 s di voce da riunioni private in inglese. Con la regola attuale 0 s, e ancora 0 su altri 65 minuti non usati per sceglierla. Sui file FLEURS restano sopra la soglia francese, tedesco, catalano, rumeno, russo e cinese, anche con due sole frasi di francese, tedesco o catalano in un audio italiano. Il catalano è il più vicino al limite (9,5 s). Ogni secondo si conta una volta sola: la voce nei 2 s letti in comune da due finestre va solo a quella che la possiede. Ascolto umano di 16 tratti sospettati tedeschi dalla prima regola: 15 inglesi, uno misto. Redmi 10, prima regola, servizio reale: 135 s di audio in 31,0 s (27,0 prima dell’avviso, una prova ciascuno), 78 s in 8,4 s (8,2), testo identico.
- **Riunioni vere in inglese (private, solo sul Mac):** sei estratti da 5 minuti, 4.517 parole. Il riferimento è Whisper large-v3-turbo, non un testo corretto a mano, quindi i numeri sono differenze e non errori certi. TinyASR 26,5%, Whisper Base 30,7%, Parakeet v3 (MLX, non l’INT8 dell’app) 22,3%. Parole mancanti in tratti di almeno 5: TinyASR 451 in 33 tratti, Base 78 in 9, Parakeet 76 in 5. Fissare l’inglese non aiuta TinyASR (28,8%, 637 parole). Ascolto umano, senza i nomi dei modelli, di 12 tratti dove TinyASR perde testo: 4 con parlato chiaro, 3 con voci sovrapposte, 5 poco chiari; su 10 giudicati il testo migliore è di Parakeet in 6, di Base in 1, del riferimento in 1, di nessuno in 2, mai di TinyASR. TinyASR resta quindi opzionale.
- **Rilettura con una sola ipotesi:** dove il VAD sente voce ma non c’è testo, `rescue` ora decodifica con beam 1 invece del 4 predefinito, che spesso finisce senza testo. La prima lettura non cambia. Sugli stessi sei estratti: differenze da 26,5% a 22,6%, parole mancanti da 451 in 33 tratti a 117 in 13; con Parakeet come riferimento da 579 in 41 a 198 in 23. Una verifica indipendente su quattro altre riunioni dà 225 → 57 parole mancanti. Quindici registrazioni di controllo sul Mac: nessuna peggiora di più di un errore, ora sintetica identica (83/5.945), nessuna parola sul rumore. Dove l’audio è confuso può scrivere parole sbagliate al posto di un vuoto. Redmi 10, servizio reale, una prova ciascuno: VoLIP 369 s da 201,5 a 172,1 s di elaborazione (errori 542 → 526 su 613, 482 MB), YouTube 135 s da 35,6 a 32,3 s (68 → 66 su 376, 461 MB); pausa e ripresa danno lo stesso testo.

Strumenti e audio in `~/dev/agents/scratch/amicoscript-tinyasr/`. Il test ripetibile è `TinyPipelineTest`, con `-e tinyInput <cartella>`.

## Cohere Transcribe 2 Nano — motore opzionale, non raccomandato

- **Runtime:** [Nano 450M](https://huggingface.co/CohereLabs/cohere-transcribe-2.0-nano/tree/d99838e261282b5198596c33d7a106ca66230ff0), [export ONNX Q4](https://huggingface.co/onnx-community/cohere-transcribe-2.0-nano-ONNX/tree/772ddbc4c50b683b944afd58dc48e1bbc9040797), Apache-2.0, pacchetto da 547.265.390 byte. `cohere_jni.cpp` usa con `dlopen` lo stesso ONNX Runtime 1.28.2 già incluso in sherpa 2.0.4: nessuna seconda libreria e nessuna dipendenza cambiata. Su 7 finestre, token e tensori di allineamento sono identici byte per byte a quelli di ORT Android 1.32.0.
- **Tempi reali:** mel, tokenizer, allineamento CTC (80 ms) e testa dei confini (10 ms) sono in Kotlin. Rispetto a Transformers 5.27.1, su 6 finestre: testo identico e scarto 0 ms sulle 118 parole. Non sono riferimenti annotati a mano. Se il testo non è allineabile, la riga conserva l’estensione della finestra, senza tempi di parola inventati. Le righe si interrompono alle pause di almeno 1 s.
- **Limite principale, lingue alternate:** su VoxPopuli EN/IT pubblico (132 s, voci reali) l’app perde 155 parole su 308 (WER 55,8%): inglese 116/125 errori, italiano 59/183. Parakeet sullo stesso file: 169 cancellazioni, WER 59,7%, inglese 125/125. Con due lingue nella stessa finestra il modello ne sceglie una; la pipeline Python di riferimento omette le stesse frasi, e forzare `en` o `it` non risolve in modo affidabile. Le singole frasi isolate vengono invece trascritte quasi per intero.
- **Divisione alle pause, scartata:** sul Mac riduce il WER del file alternato da 50,0% a circa 22%, ma solo con pause digitalmente pulite. Con rumore a 20 dB SNR non trova pause e non cambia nulla; sul solo inglese peggiora da 4,8% a 10,4%. Servirebbe un vero rilevatore di voce.
- **Audio sintetico:** conversazione IT/EN di 10 minuti, 2 errori su 975 parole e nessuno nelle frasi vicine alle giunzioni; alternanza di 78 s, 8 su 79. Questi file non prevedono il comportamento con voci reali.
- **App, emulatore:** Android 16 ARM64, 4 core, 4 GiB, modalità aereo, su Mac M4. Installazione verificata, pausa e ripresa dal servizio con righe identiche alla corsa intera (78 s, 132 s e 10 min), annullamento della chiamata nativa, SRT ed etichette voce. I 10 minuti richiedono 94 s, picco `VmRSS` 1,31 GB. Se il decoder non termina entro 512 token la trascrizione si ferma con errore, invece di salvare una ripetizione; il caso non si è presentato in queste prove.

- **App, un telefono:** Redmi 10 (21061119DG, Android 13, 3,8 GB di RAM), in carica, ID temporaneo `org.amicoscript.cohere`. Sulle 6 finestre di riferimento testo identico e scarto 0 ms; 12–14 s per finestra da 28–30 s. VoxPopuli EN/IT da 132 s: 98 s totali, primo testo a 18 s, caricamento 5,8 s, picco `VmRSS` 1,22 GB, 22 righe identiche all’emulatore (quindi con le stesse omissioni). Pausa, chiusura forzata e ripresa sul file da 78 s: identiche all’emulatore. Batteria da 30,4 a 34,0 °C durante queste prove, nessuna limitazione termica. Non provati: registrazioni lunghe, uso a batteria, schermo spento, download dall’app. Il test del servizio non parte su MIUI, che blocca l’apertura dell’app in background: questo passaggio è stato fatto dall’interfaccia.

Prova isolata iniziale e strumenti in `~/dev/agents/scratch/amico-android/cohere2/` (`README.md`, `reproduce.sh`; confronti dell’app in `integration/`). Il test ripetibile è `CoherePipelineTest`, con `-e cohereInput <cartella>`.

## Storico Phase 0 (non v18)

Parakeet era il più veloce sull’emulatore e conservava entrambe le frasi della nota, ma ometteva tutte le frasi inglesi dell’alternanza pubblica, perdeva parlato alle giunzioni e toccava 1,57 GB RSS sull’ora. Ciascun Whisper perdeva una delle due lingue originali della nota. Questi sono controlli storici da riprodurre, non una classifica. [HANDOFF.md](HANDOFF.md) traccia separatamente gli sviluppi dell’app.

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

### Redmi 10: separation time on real speech (2026-12-30)

Debug build of 0.29 with the speaker pass in its own process, USB phone `000fc6cf0505` (4 GB), screen on, charging, one run each. The time is the life of the `:voices` process in the system log. Speaker accuracy was not scored.

| Input | Audio | Speaker pass wall | Wall / audio |
|---|---:|---:|---:|
| Italian dialogue, 2 voices hinted | 368.6 s | 233 s | 0.63 |
| Italian dialogue, no hint | 134.6 s | 127 s | 0.94 |

Synthetic tones with silence (728 s) took about 230 s, so they are not a guide for real speech. This is why the app says the separation can take almost as long as the audio.

## Physical-phone collection (required before any model choice)

### Matrice v18 — stato della raccolta

| Fascia / telefono | Whisper Base Q5_1 | Whisper Small Q5_1 | Parakeet v3 INT8 |
|---|---|---|---|
| Redmi 10, 4 GB (`000fc6cf0505`) | Completo USB, clip 78 s; nessuna prova lunga | Completo USB, clip 78 s; nessuna prova lunga | Completo USB, clip 78 s; stress su 10 min avviato, esito non verificato |
| Medio gamma, 6–8 GB | Non eseguito: device non disponibile | Non eseguito: device non disponibile | Non eseguito: device non disponibile |
| Flagship | Non eseguito nella v18 | Non eseguito nella v18 | Non eseguito nella v18; [una prova separata su Galaxy S22+](#galaxy-s22--parakeet-a-schermo-bloccato-fuori-matrice-v18) |

«Non eseguito» non equivale a zero o a un fallimento: distinguere `manca`, `installazione/caricamento fallito`, `pausa`, `kill`, `crash`, `completo USB` e `completo unplugged`. Conservare anche i tentativi falliti e la loro fase (pack/import/load/inferenza/export). Il 42→22 s sul Redmi nel messaggio di `a4035af` è un microcontrollo storico, non una misura v18 comparabile.

**Redmi: verifica APK, staging e installazione.** Candidata `AmicoScript-0.18-beta-sideload.apk`, build `1a1a84caed99e6e4463d4eb21c71b87c0f6248f8`, SHA-256 `07239ab181c00f04de52c6d543fd601ee815fc6081bd9ef0d278193eb43a5fa8`. Verificati ID `org.amicoscript`, `0.18-beta`/18 non-debuggable, ARM64, firma v2 di sideload con certificato SHA-256 `32b78d17cabf62da71fc5f98a4516bb548a9835f9cc3216140913f157bd748f3`, allineamento ZIP 16 KiB, catalogo modelli identico alla base. Device `21061119DG`, `mt6768`, Android 13 patch 2023-12-01, pagine 4096 B, MemTotal 3.797.996 kB, aereo on/Wi‑Fi off. Porta dati collegata e batteria `AC powered: true` (il campo `USB powered: false` **non** significa scollegato). Quattro audio di banco e tre ZIP copiati in `Download/AmicoBench-v18`, SHA verificati sul Redmi (`redmi/staging.log`). Installato con `adb -s 000fc6cf0505 install -r` **solo dopo lo sblocco fisico**. Prima non risultava installato `org.amicoscript`: installazione nuova, non prova di migrazione o conservazione dati di una release precedente. Nessuna disinstallazione, nessun accesso ad altre librerie/pacchetti né modifica della sicurezza. SHA dell’APK installato identico a quello della candidata; gli export confermano `0.18-beta`, `debuggable=false`, `emulator=false`.

### Redmi v18 — tre run USB sullo stesso switch da 78 s

Input congelato `control/switch-en-it-en.wav` (`1009004322f43a8d9cb30ac8d6c2f364ed4f1767271e7ad152b4be9623ddf58a`). Stessa registrazione importata, tre versioni, ordine Base → Small → Parakeet, una prova ciascuno, in primo piano e schermo acceso, modalità aereo/Wi‑Fi off. Cavo collegato, alimentazione `AC`; non sono prove a batteria. Tutti i pack da ZIP hanno superato la prova locale. Nessuna pausa/kill/crash, 3/3 finestre per run, timing parola abilitato e controlli notifica non operativi (`notificationControlsAtStart=false`). La carica restava 100% e `plugged=1`; stato termico iniziale/max/finale 0 per tutti. Le differenze del contatore di carica sotto alimentazione non misurano il consumo. RSS è VmRSS campionato a 1 Hz, GB decimali.

| Modello | Primo testo / wall / RTF | RSS (GB) | WER totale | WER EN / IT per slot | Lingua per finestra |
|---|---:|---:|---:|---:|---|
| Whisper Base Q5_1 | 10,69 s / 36,31 s / 0,466 | 0,363 | 39/79 = 49,4% | 48/50 (96%) / 13/29 (44,8%) | IT → IT → EN |
| Whisper Small Q5_1 | 59,42 s / 147,52 s / 1,891 | 0,578 | 29/79 = 36,7% | 40/50 (80%) / 8/29 (27,6%) | IT → IT → EN |
| Parakeet v3 INT8 | 16,29 s / 32,95 s / 0,422 | 1,586 | 11/79 = 13,9% | 12/50 (24%) / 12/29 (41,4%) | non esposta |

**Verifica manuale degli output**, sul riferimento esatto dello switch (Base/Small/Parakeet): 0/0/0 frasi interamente omesse su 10, ma non significa che le proposizioni siano corrette; 3/3/0 frasi EN rese almeno in parte in IT, tutte prima della prima giunzione. Su 6 negazioni esplicite, 0/0/1 perse o invertite (si conta il marcatore, non la fedeltà della frase); su 5 riferimenti numerici, 1/0/0 errati contando valori equivalenti a cifre; su 5 occorrenze di nome, 1/1/1 alterate o assenti (`Luccia`, `Lucía`, `Lucia` omessa). Una duplicazione spuria per Base, nessuna per Small/Parakeet. Nell’unico cue a 26 s nessuna ripresa testuale esatta: Base ripete «Non chiamate» e restituisce «9 eventi»; Small conserva la negazione prima della giunzione e rende l’ora in cifre, anche se il bin del cue manca la prima parte; Parakeet perde «Non chiamate Lucia» e riprende dalla coda. La perdita del cue è osservata, la causa nell’adapter non è diagnosticata. Il WER non equipara cifre e parole; non confondere uno slot vuoto col contenuto omesso.

**Seek UI:** una riga sulla giunzione per versione, partendo dal player a `0:00`: tocco riga `0:25`/`0:24`/`0:26`, prima lettura del player in riproduzione `0:26`/`0:25`/`0:27` rispettivamente. Nessun errore. Riscontro UI 3/3, con ritardo di acquisizione; non è verifica acustica dello scarto. Nell’export Base due segmenti alla giunzione hanno start `25,0 → 24,0 s`; il seek provato riguarda la riga a 25 s, non esclude un problema di ordine.

**Stress Parakeet sul WAV da 10 min, USB:** avviato separatamente, UI osservata a `0:52 di 10:00` (8%) e poi con testo parziale. Nessun export del tentativo; a telefono nuovamente sotto keyguard non è stato verificato l’esito (né completamento, né pausa, né kill/crash). Nessun dato verificabile di wall, RSS, WER o stato termico del run. Le prove USB di questa sessione sono chiuse, senza ulteriori operazioni sul telefono. Non eseguiti i run lunghi comparabili, le ripetizioni unplugged, il confronto schermo acceso/spento né le interruzioni su questa release.

Intermedi locali `redmi/*-switch-text.json` (export **Includi testo**, con metriche), `*-switch-score.json`, `*-switch-seek*.txt`, `manual-review-switch.tsv`, ricevute `redmi/{build-sha.txt,apk.sha256,installed.apk.sha256,install.log,staging.log,conditions.txt}`. Rigenerati i tre score dagli export con esito identico; passati cinque test dei tool Android e due condivisi iOS. Nessun export fuori da Android/macchina locale. Parakeet supera 1,5 GB RSS già su questo breve clip; Base/Small traducono o corrompono l’EN. Nessuno di questi run parziali rispetto al protocollo dimostra un motore adatto al medio gamma. Senza misure su medio gamma/flagship e un riferimento naturalmente misto autorizzato, mantenere la scelta esplicita.

### Galaxy S22+ · Parakeet a schermo bloccato (fuori matrice v18)

**Flagship**, SM-S906B, Android 16, app `0.21-beta` non debuggabile, a batteria (50% → 47%, risparmio energetico disattivato), notifiche attive. Una prova su 30 min di audio sintetico EN/IT, schermo bloccato dopo circa un minuto. Nessun confronto Base/Small sullo stesso telefono; la riga del medio gamma 6–8 GB resta aperta.

| Modello | Primo testo / wall / RTF | Finestre | Picco RSS | WER totale | Errori EN / IT |
|---|---|---|---|---|---|
| Parakeet v3 INT8 | 4,65 s / 1087,25 s / 0,604 | 70/70 | 1,554 GB | 654/3010 = 21,7% (651 parole mancanti) | 647/1562 / 7/1448 |

Stato termico iniziale/max/finale 0. Le finestre sommano 443,91 s di tempo sveglio (`System.nanoTime()`, non tempo CPU); il wall usa `elapsedRealtime()` e conta anche la sospensione. Nel campionamento a 1 Hz ci sono 38 intervalli sopra i 2 s, 676,94 s in totale, circa 639 s oltre la cadenza attesa. Lo scarto wall/finestre indica che il telefono è rimasto sospeso per gran parte della prova: il servizio non teneva sveglia la CPU. A schermo bloccato alcune finestre sono salite da circa 2 a circa 18 s **anche a telefono sveglio**. Frequenza dei core e tempi di attesa dello scheduler non sono stati misurati.

La correzione con risveglio parziale durante la trascrizione non è ancora misurata su un telefono. Può ridurre la sospensione, non promette di recuperare il tempo perso a CPU sveglia. Questa prova supera i limiti di wall e RSS qui sotto e non dimostra che Parakeet conservi entrambe le lingue su parlato misto naturale.

### Corpus congelato e preparazione host

Base di lavoro: `origin/main` a `a4035afa8c7e01ec3ae35ad72ce6d3cf5239e11a`, include `ba31ecee5f8fc38de0cc5a469b74e319fc9bb662`. Il primo cambia il riconoscimento lingua di Whisper (prova la lingua della finestra precedente, la controlla con un passo del decoder e ridà la finestra ad `auto` se necessario), attiva flash attention e aggiorna le impostazioni del pack; il secondo introduce il flusso notifiche per la registrazione a schermo bloccato e porta la base a `0.17-beta`. Non confondere quella base con la build candidata v18.

| Input congelato | Scopo e limite |
|---|---|
| `public/voxpopuli-it.wav`, `voxpopuli-en.wav` | Parlato reale del Parlamento europeo, cinque voci per lingua, riferimento `raw_text` attribuito per utterance; estratti identici a quelli dell’alternanza. Verifica umana del riferimento prima di una decisione. |
| `public/voxpopuli-en-it.wav` | Stesse dieci voci alternate, 132,0187 s. Diagnostico di cambio lingua; **non** è un dialogo naturalmente misto. |
| Riunione naturalmente mista IT/EN | **Manca**: serve audio d’uso autorizzato, idealmente ~60 min, con parlanti che cambiano lingua spontaneamente anche dentro un turno e intorno a una giunzione, riferimento verbatim ascoltato, intervalli per lingua, attribuzione/consenso. Neppure l’alternanza pubblica la sostituisce. |
| `synthetic/note.m4a`, `note/*.wav` | Nota breve EN→IT; stesso PCM, solo EN, coda troncata e coda estesa per isolare il caso di omissione. Non sono parlato naturale. |
| `control/switch-en-it-en.wav` | Controllo sintetico di 78 s: prima finestra prevalentemente EN, frase IT da 25 s a cavallo dei 26 s, centro IT, poi EN da 53 s nella terza finestra. Negazioni, nomi, numeri. Verificare su v18 entrambe le transizioni, le parole nella zona sovrapposta e le lingue per finestra; nessuna asserzione sull’identificatore lingua di Parakeet se assente. |
| `synthetic/conversation-10m.wav`, `meeting-60m.wav` | Rumore deterministico e 22/138 cue su giunzioni; stress e controllo ripetibile, non simulazione di una riunione naturale. Il per-lingua usa slot approssimati del generatore. |
| `control/silence-54s.wav` | Zero PCM: 3 commit, nessuna parola attesa; WER non definito, contare le inserzioni. |

Percorso locale: `~/dev/agents/scratch/amico-play/benchmark-v18/`. `corpus/SHA256SUMS` congela audio, testi, sidecar e cue; SHA-256 del manifest `6de51dc466311be7245fb8e68fadfc5bf33a040760dfb94b7fcd26032b724f27`. L’alternanza pubblica e i due WAV rumorosi corrispondono agli hash storici; **la nota M4A no** (nuovo hash `bbf9786b04fc44cea57590e2022c4e8c738caf032d73b75946b35a52d12f435e`). Non assumere identità del contenitore o confrontabilità col run storico. Verificare il manifest prima di riusare i byte; una rigenerazione con voci/macOS/codec differenti è un nuovo corpus.

```sh
B="$HOME/dev/agents/scratch/amico-play/benchmark-v18"
(cd "$B/corpus" && shasum -c SHA256SUMS)
(cd "$B/downloads/packs" && shasum -c SHA256SUMS)
# Per rigenerare in una nuova directory, scaricare soltanto i due shard pubblici alla revisione fissata:
mkdir -p "$B/downloads"
for lang in en it; do
  curl -fL --retry 2 -o "$B/downloads/$lang.parquet" \
    "https://huggingface.co/datasets/facebook/voxpopuli/resolve/42f01879c780b4a2e90ec0b4f616c2ece526e4f1/$lang/test-00000-of-00001.parquet?download=true"
done
UV_CACHE_DIR="$B/cache/uv" PYTHONDONTWRITEBYTECODE=1 \
  uv run --no-project --python 3.11 --with pyarrow==19.0.1 python \
  mobile/android/Tools/prepare-benchmark-v18.py "$B/corpus-new" --public-shards "$B/downloads"
```

Il tool riusa [sintetico](../ios/Tools/benchmark_audio.py), [varianti nota](../ios/Tools/benchmark_note_probes.py) e [VoxPopuli](../ios/Tools/benchmark_public_speech.py); per i due shard, ~1,8 GB, controlla SHA-256 prima di leggere. Il downloader iOS a range non ha completato nella finestra di 180 s; il generatore con shard locali è riuscito. Il synth usa Samantha e Alice (velocità 165), `say`/`afconvert` macOS e FFmpeg; questa generazione: macOS 26.7.3 (25G342), FFmpeg 9.0.2. [Fonte e licenza VoxPopuli](https://huggingface.co/datasets/facebook/voxpopuli); ID, speaker e tempi nei sidecar, `public/*.json`. Aggiungere eventuale riunione autorizzata in una release locale del corpus separata, non modificare l’originale. Sidecar: `{"sha256":"…","utterances":[{"language":"en","start":0.5,"end":6.8,"text":"…"}]}`; tempi originali, ordine non sovrapposto, split nei cambi di lingua, overlap reale annotato a parte, senza appiattire parole o ripetizioni.

Pack locali verificati con `python3.11 mobile/android/Tools/make-model-packs.py "$B/downloads/packs" whisper-base-q5_1 whisper-small-q5_1 parakeet-v3-int8`. I tre ZIP di circa 60/190/672 MB non includono registrazioni. Serve spazio per ZIP + installato + ~115 MB extra di PCM per ora (oltre all’originale). Conservare la versione di [models.json](app/src/main/assets/models.json) dalla build candidata: revisioni dei pesi `5359861c739e955e79d9a303bcbc70fb988958b1` (entrambi Whisper), `47ae16ffe8296c615b38407145d645adf5f9e8c0` (Parakeet), byte e SHA-256 per file. [bootstrap-native.sh](Tools/bootstrap-native.sh) fissa whisper.cpp 1.9.6 `96ec4d9823e9d0211944172da35f9f29134af990` e sherpa-onnx 2.0.4. Settings letti a `a4035af` (verificare quelli della candidata e dell’export): 26 s posseduti con fino a 2 s di contesto per lato, zero digitale saltato; Whisper CPU, `availableProcessors−2` limitato a 4–6 thread, flash attention, greedy `best_of=1`, temperatura zero senza fallback, trascrizione non traduzione, nessuna storia testuale, tempi token sperimentali con fallback al segmento; Parakeet CPU 4 thread, `nemo_transducer`, `greedy_search`, 16 kHz/80 mel e tempi TDT. Salvare `model`, `attempts[].modelPin`, `runRevision`, `checkpointVersion`, word timings e build SHA; non combinare run se differiscono le impostazioni.

### Baseline locale Mac (non v18, non emulatore)

Decodifica vera sugli stessi input congelati, Apple M4 / 24 GB, CPU a 4 thread, pesi identici verificati. [desktop-benchmark-v18.py](Tools/desktop-benchmark-v18.py) usa finestre disgiunte di 26 s su PCM da FFmpeg, senza stitching Android, senza la scorciatoia v18 della lingua precedente, senza salto dei blocchi zero. Whisper CLI pin-nato usa auto per finestra, greedy, contesto testuale zero, flash attention, segmenti senza tempi parola; Parakeet Python sherpa-onnx 2.0.4 usa i tempi di token TDT quando riconciliabili. L’audio è decodificato prima del timer; i tempi includono load, sono di run singoli su un Mac condiviso e non usano il timer/RSS di Android. Il binning per lingua desktop è esplorativo (soprattutto sui segmenti Whisper); le righe EN/IT monolingui sotto riportano WER integrale, non una media di bin.

| Input | Base Q5_1 | Small Q5_1 | Parakeet v3 INT8 |
|---|---:|---:|---:|
| Nota M4A | 8/17 (47,1%) | 8/17 (47,1%) | 0/17 |
| Switch EN→IT→EN | 11/79 (13,9%) | 11/79 (13,9%) | 11/79 (13,9%) |
| VoxPopuli EN monolingue | 14/125 (11,2%) | 63/125 (50,4%) | 6/125 (4,8%) |
| VoxPopuli IT monolingue | 83/183 (45,4%) | 99/183 (54,1%) | 78/183 (42,6%) |
| VoxPopuli alternato | 235/308 (76,3%) | 246/308 (79,9%) | 176/308 (57,1%) |
| Rumore 10 min | 1344/975 (137,8%) | 663/975 (68,0%) | 293/975 (30,1%) |
| Rumore 60 min | 5061/5945 (85,1%) · 263,4 s / 0,073 RTF, 0/138 cue esatti | 4190/5945 (70,5%) · 261,3 s / 0,073 RTF, 0/138 cue esatti; **degradato** | 1710/5945 (28,8%) · 95,1 s / 0,026 RTF, 49/138 cue esatti |
| Silenzio | 6 token di marker `[BLANK_AUDIO]` | 6 token di marker `[BLANK_AUDIO]` | nessun testo |

Entrambi i Whisper hanno omesso la frase EN nella nota mista, ma l’hanno trascritta nella variante solo EN. Nel controllo di switch i Whisper riportano `en,it,en`, ma tutti e tre i motori perdono l’inizio della frase IT a 25 s («Non chiamate Lucia»): etichetta corretta ≠ frase conservata. Nell’alternanza pubblica, WER approssimato per slot EN/IT: Base 143/125 e 147/183, Small 106/125 e 152/183, Parakeet 115/125 e 62/183 (riesecuzione con tempi parola TDT; quattro slot EN vuoti). Il testo vicino a uno switch può finire nel bin sbagliato: non leggere questi numeri come classificazione linguistica. I marker del silenzio sono output testuale specifico di questo CLI, non un caso di allucinazione già dimostrato nell’app. Le misure rumorose sono particolarmente sensibili alla differenza di contesto nelle giunzioni; non usare differenze fra queste righe e Phase 0 come regressioni o miglioramenti Android. Nessuna revisione manuale completa (o prova seek) del Mac.

Ripetizione del banco su un input (per Whisper, prima compilare `whisper-cli` Release dallo stesso sorgente di `bootstrap-native.sh`, `GGML_METAL=OFF`, `GGML_ACCELERATE=OFF`, `WHISPER_COREML=OFF`; per Parakeet usare l’ambiente locale con `sherpa-onnx==2.0.4`):

```sh
python3.11 mobile/android/Tools/desktop-benchmark-v18.py \
  "$B/corpus" "$B/downloads/packs/weights" "$B/repeat-base" public/voxpopuli-en-it.wav \
  --engine whisper-base-q5_1 --whisper-cli "$B/cache/whisper/bin/whisper-cli"
PYTHONDONTWRITEBYTECODE=1 python3.11 -m unittest discover -s mobile/android/Tools -v
PYTHONDONTWRITEBYTECODE=1 python3.11 -m unittest discover -s mobile/ios/Tools -v
```

Controlli osservati: cinque test tool Android e due condivisi iOS passati; hash del corpus e dei tre ZIP verificati. Il primo run Small da un’ora ha prodotto JSON non UTF-8. Il retry ha sostituito un byte nella finestra 36 (indice da zero), dichiarato in `invalid_utf8_windows`; il WER così ottenuto è diagnostico, non un confronto pulito. Risultati/log e score solo locali: `desktop-results.tsv`, `desktop/`, `desktop-hour/`, `desktop-parakeet-word-timings/` (timing TDT ricalcolato per nota, switch e alternanza), `logs/`. Il test di schema usa una fixture, non è un risultato ASR.

### Esecuzione su telefono (solo dopo via libera)

1. Accettare **esattamente un APK sideload release firmato v18** con ricevuta del produttore che associ commit della build pulita, SHA-256 dell’APK e firma. Verificare `git merge-base --is-ancestor a4035af "$BUILD_SHA"`, `shasum -a 256 "$APK"`, `apksigner verify --verbose --print-certs "$APK"`, `aapt dump badging "$APK"` (versionCode 18, `org.amicoscript`, non debuggable; verificare firma di sideload/compatibilità prima di aggiornare). Con hash/firma/versione incoerenti, stop senza disinstallare né provare una build debug. Solo dopo liberatoria esplicita per quel device: `adb -s "$SERIAL" install -r "$APK"`. Vietati clear/uninstall, `org.amicoscript.phase0`, lettura di librerie personali, modifica della sicurezza, esposizione credenziali, provider cloud, emulatori esistenti. Non registrare o inviare messaggi. Se necessario fermare solo il proprio package release noto `org.amicoscript`, verificando che non abbia una sessione personale in corso. Non usare un device diverso senza assegnazione.
2. Annotare modello/SoC/RAM, Android, patch, ABI/page size (`adb -s "$SERIAL" shell getconf PAGE_SIZE`), spazio libero, notifiche ASR operative, profilo energetico, ambiente/temperatura e carica a riposo. Staging su `Internal storage/Download/AmicoBench-v18` con `adb -s "$SERIAL"` e **solo** file audio e ZIP indicati dal manifest, non sidecar/testi; verificare ogni `audioSha256` dall’export. Installare i pack da Files e lasciare finire le probe. Evitare passaggi speaker/summary, altri carichi o aggiornamenti; se un optional è già installato e parte automaticamente, misurare e annotare ASR separatamente, attendere fine e raffreddamento prima della prova successiva. Niente rimozione di asset personali.
3. Per ogni motore eseguire **Transcribe**/**Transcribe again** (nuova versione, non Resume) sugli stessi input. Per l’ora, almeno due trial ininterrotti per motore/device: aereo con Wi‑Fi off, cavo fisicamente scollegato e nessuna ricarica wireless, carica iniziale comparabile, termica nominale stabilizzata (annotare valore/tempo a riposo), power saver fisso e schermo on vs off in serie distinte. Ordine `B→S→P` / `P→S→B` su Redmi; `S→P→B` / `B→P→S` sul medio; `P→B→S` / `S→B→P` sul flagship; controbilanciare se si replica per isolare l’effetto schermo (una prova per stato non lo isola). Usare cronometro/testimonianza locale; ricollegare **dopo** fine o dopo un guasto annotato. `dumpsys battery unplug` non stacca la fonte di corrente e non è ammesso. Se USB è necessario, `completo USB` non passa il cancello unplugged.
4. Esportare da **Transcription details → Export measurements**: Metrics only sempre; Include text solo nel folder locale per gli input di banco. Non usare Share, copia negli appunti, cartelle sincronizzate né report di sessione. Pull puntuale, dopo il trial, es. `adb -s "$SERIAL" pull /sdcard/Download/AmicoBench-v18/base-on-with-text.json "$B/runs/…/"`. Record per trial: ID, input SHA, build APK SHA/commit, model ID/runRevision, schermo/luminosità/lock, carica e alimentazione verificate, temp./ambiente, ora/ordine, errori/arresti, numero finestre, first commit e `firstTextSeconds` (dal servizio al primo testo **committato**), wall/RTF su durata decodificata (include load, non import/pack), picco 1 Hz VmRSS in byte (non PSS), stato termico iniziale/max/finale, carica `%` e µAh iniziali/finali e power saver. `plugged=0` agli estremi è un riscontro, non sostituisce la verifica fisica. Riportare Δ%/ΔµAh per ora **di audio** e per ora **di elaborazione**, più un controllo idle con stesso schermo se possibile. Valori mancanti restano null; un kill potrebbe non produrre telemetria di fine.

```sh
A="$B/corpus/synthetic/meeting-60m.wav"
PYTHONDONTWRITEBYTECODE=1 python3.11 mobile/android/Tools/score-run.py "$A" "${A%.wav}.txt" "$EXPORT" \
  --manifest "$B/corpus/synthetic/manifest.json" --utterances "${A%.wav}.utterances.json" --require-uninterrupted
# Switch: passare control/switch-en-it-en.cues.json come --manifest; pubblico: usare i sidecar
# .utterances.json (IT/EN) o voxpopuli-en-it.json (alternanza) senza --manifest.
```

5. Valutazione manuale (bilingue, sul file locale): etichettare prima i passaggi nel riferimento, poi confrontare a modello oscurato quando possibile. Per lingua riportare WER `edit/parole`, slot vuoti, e conteggi `errori/opportunità` con categorie separate: omissione di frase, traduzione (parafrasi nell’altra lingua), negazione persa/invertita, cifra alterata, nome alterato e duplicazione spuria. Trascrivere esattamente ripetizioni vere e non penalizzarle come duplicati. Segnare anche inserzioni nel silenzio. Righe suggerite: `trial,input_sha,start,end,lingua,categoria,esito,note_locali`, compresi gli `ok`; giudizi anche per gli slot mis-assegnati dal midpoint. Per seek, toccare una riga iniziale, una per lato della giunzione dei 26 s (e una tardiva nell’ora), annotare `timestamp_riga,inizio_udito,scarto,esito`, verificare che parta sull’originale e riportare `falliti/provati`. `timed_utterance_wer_by_language` usa midpoint parola o segmento, non un classificatore lingua: penalità di binnings, formati di numeri e segmenti attraverso uno switch vanno rivisti a orecchio. Controllare i cue e `window_languages` in sequenza sullo switch: un cambio dell’etichetta non prova che il testo conservi la lingua; un’etichetta mancante non prova un’omissione.
6. In prove **separate**: pausa manuale, pausa dalla notifica a schermo bloccato e ritorno offline/Resume. Se autorizzato, stop del proprio package di test/release noto durante una prova, poi aprire senza riavvio automatico; esportare il parziale prima del Resume e il finale. Confrontare `--before-resume PARTIAL --baseline COMPLETE` (stesso audio/build/modello/revisione), verificare cursore, prefisso identico, continuità del seek. Home/lock senza notifiche solo quando consentito, ripristinando la preferenza di partenza; niente override sicurezza/power, forzatura quota, reboot o chiamate nel banco v18. Non mescolare risultati di recupero con quelli ininterrotti.

Schema locale di raccolta: `trials.tsv` e `manual-review.tsv` nella directory del benchmark; un record per tentativo, inclusi i fallimenti, nessuna riga di risultato senza evidenza. Allegare SHA del manifest, ricevuta della build, export e score corrispondenti; non passare riferimenti/trascrizioni a servizi esterni.

**Cancello per fascia supportata:** sul 6–8 GB servono ≤900 s wall/ora (RTF ≤0,25), ≤1,5 GB RSS decimali, nessun kill/crash, consumo compatibile con l’uso (concordare limiti prima di giudicare; percentuali arrotondate da sole non bastano), termica sostenibile ripetuta e conservazione di **entrambe** le lingue su parlato misto naturale con verifica manuale. Applicare gli stessi controlli su flagship e Redmi; il Redmi non è un sostituto del medio. Solo con evidenza comparabile scegliere il più leggero che passa (pesi, RSS e consumo documentati); se manca un dato necessario, mantenere il picker esplicito. Non validati da questo banco: riassunti, diarizzazione, adozione Play, runtime con pagine 16 KB.
