# Chi parla? · prototipo Android di identità locale

Prototipo nato sul ramo `seamoce/amico-voice-identity` (base `a4035af`), integrato nel codice della 19. **Non distribuire il prototipo.** La UI è attiva solo in debug con `-PvoiceIdentityPrototype=true`, nell’app `org.amicoscript.voiceidentity` (nessuna migrazione automatica). Un debug normale rimane `org.amicoscript.debug`; la release rimane `org.amicoscript`, senza la UI sperimentale. Non installare il prototipo su un telefono o su un emulatore con dati preesistenti. Non usare il Redmi o il pacchetto legacy `org.amicoscript.phase0`.

## Flusso

1. Installa il pack opzionale **Etichette delle voci** da **Modelli** dopo il primo avvio e separa le voci come di consueto. Il prototipo usa il riepilogo esistente: se la separazione rileva una sola voce e non apre «Chi parla?», non c’è un percorso di iscrizione dedicato. In **Chi parla?** ascolta il campione, assegna un nome personalizzato e scegli **Ricorda questa voce**. Si crea un profilo solo dopo la seconda azione esplicita, **Ho il consenso, ricorda**. Salva i nomi del transcript separatamente con il pulsante esistente. «Io» resta un’etichetta locale, non un nome di profilo.
2. In un’altra registrazione separata, su una voce senza nome, scegli **Cerca tra le voci ricordate**, poi **Ho il consenso, confronta**. Può non esserci alcun suggerimento. Se c’è, ascolta e accettalo nel riepilogo, poi conferma i nomi. Un suggerimento non scambia nomi tra voci e non tocca nomi già presenti; correzioni, fusioni e riassegnazioni manuali non addestrano il profilo.
3. **Impostazioni → Profili vocali · esperimento** permette di rinominare o dimenticare il profilo, anche senza il pack. Nessun nome già confermato cambia. Un profilo di una versione diversa è escluso dai confronti, ma resta gestibile.

Serve il consenso esplicito al riconoscimento di chi parla, distinto dal consenso alla registrazione. Il file privato sotto `noBackupFilesDir/voice-profiles-v1` contiene UUID, nome, versione del modello/adattatore e **un solo** vettore normalizzato (scrittura atomica). Non contiene ID della clip, audio, campioni, testo, punteggi o cronologia. Il giornale conserva soltanto le etichette già previste; nessun nuovo formato per la libreria o le esportazioni. Non aggiungere telemetria, dump o copie dei vettori; dimenticare elimina il profilo utilizzabile, non è una cancellazione forense.

## Estrazione e astensione

- È lo stesso `wespeaker_en_voxceleb_CAM++_LM.onnx` del pack, revisione `7829dca2f727a909e19d85983779c16db91a8f98`; verifica delle dimensioni/SHA-256 esistente, sherpa-onnx `2.0.4` C API. Nessun download o modello in più; l’header, la libreria e gli hash sono quelli già fissati in `models.json` e `Tools/bootstrap-native.sh`.
- Due o tre tratti **distinti** da 2–4 s, distanti almeno 750 ms. Si escludono voci fuse, sovrapposizioni note e ±150 ms ai confini; una presa lunga non sostituisce più tratti distinti. JNI fa seek sul PCM privato a 16 kHz, valida la lunghezza, legge blocchi di 20 ms, esclude silenzio/energia troppo bassa e clipping e usa uno stream sherpa per tratto. L’array nativo dei campioni è al massimo `64.000 × 4` byte; Kotlin riceve solo i piccoli embedding e non alloca l’audio intero. Inferenza one-shot CPU, due thread, serializzata con le operazioni di modello/audio. L’estrazione non riclusterizza. **Queste precauzioni non rilevano tutto il rumore né il parlato sovrapposto non visto dalla diarizzazione.**
- L’iscrizione conserva il centroide L2 di almeno due tratti validi. Il confronto richiede che centroide e ogni tratto indichino lo stesso miglior profilo compatibile, con coseno `≥ 0,70` e vantaggio `≥ 0,15` sul secondo, se presente. Con un solo profilo si applica solo la soglia assoluta, senza inventare un secondo candidato. Pareggi, vettori incompatibili o tratti insufficienti danno astensione. La soglia viene dal pilota sul Redmi riportato sotto: è sperimentale, **non** validata per il rilascio e distinta dalla soglia `0,9` del clustering.

## Ripetere solo su AVD nuovo e isolato

Usare JDK 17 (`/opt/homebrew/opt/openjdk@17`) e `ANDROID_HOME=/opt/homebrew/share/android-commandlinetools`. Tenere SDK/AVD aggiuntivi, copia di build, artefatti e risultati in `~/dev/agents/scratch/amico-play/speaker-identity/`. Preparare un **nuovo** AVD AOSP ARM64 Android 36 (senza account o Google Play), per esempio `amico-identity-isolated` sulla porta libera 5584. Dal checkout di build, con `AMICO_SCRATCH` impostato a quella directory:

```sh
cd mobile/android
./Tools/bootstrap-native.sh
./gradlew -PvoiceIdentityPrototype=true :app:assembleDebug :app:assembleDebugAndroidTest \
  :app:testDebugUnitTest :app:assembleRelease :app:lintRelease
```

Controllare `adb -s emulator-5584 emu avd name` prima di qualunque modifica. Installare **solo** `app-debug.apk` con ID verificato `org.amicoscript.voiceidentity` e il corrispondente `app-debug-androidTest.apk` nell’AVD selezionato. Disabilitare Wi-Fi e attivare la modalità aereo solo lì. Non usare `connectedDebugAndroidTest` se ci sono altri dispositivi collegati. Predisporre i **soli pesi pubblici** `model.onnx` e `wespeaker_en_voxceleb_CAM++_LM.onnx` sotto `files/identity-weights` del pacchetto sperimentale tramite `run-as`. Il test installa il pack dal filesystem passando dalle verifiche esistenti, senza una richiesta di rete dal guest.

```sh
D=emulator-5584
P=org.amicoscript.voiceidentity
I="$P.test/androidx.test.runner.AndroidJUnitRunner"
W="$AMICO_SCRATCH/weights"   # i due file del pack, dalle URL fissate in models.json
adb -s "$D" shell run-as "$P" mkdir -p files/identity-weights
for name in 'model.onnx' 'wespeaker_en_voxceleb_CAM++_LM.onnx'; do
  adb -s "$D" shell -T "run-as $P sh -c 'cat > files/identity-weights/$name'" <"$W/$name"
done
run() { adb -s "$D" shell am instrument -w -r "$@" "$I"; }
run -e class org.amicoscript.phase0.VoiceIdentityNativeTest -e identityNative true
run -e class org.amicoscript.phase0.VoiceIdentityBankTest -e identityBank synthetic
run -e class org.amicoscript.phase0.VoiceIdentityBankTest -e identityBank authorized
for stage in A B C; do
  adb -s "$D" shell am force-stop "$P"
  run -e class org.amicoscript.phase0.VoiceIdentityStoryTest -e identityStory "$stage" \
    -e identityStoryRun prova1    # cambiare chiave per una nuova esecuzione completa
done
run -e class org.amicoscript.phase0.VoiceIdentityUiTest -e identityUi true
run -e class 'org.amicoscript.phase0.SpeakerPipelineTest#correctionsAndReopenPreserveNamesAndManualAssignments'
```

- Il test nativo usa un PCM sparso sintetico di un’ora: tre letture lontane tra loro, una silenziosa e due valide, più una sovrapposizione nota esclusa. Misura tempo, RSS e heap Java con campionamento a 25 ms. Non è un test di diarizzazione sull’ora né una stima per il telefono. Verifica anche che il pack continui a eseguire il percorso precedente di diarizzazione.
- La storia con vettori fittizi controlla il journal e lo store in tre processi: A iscrive, B inverte l’ordine e incontra uno sconosciuto, conferma/corregge, rinomina e dimentica, C si astiene. Controlla l’incompatibilità e i nomi storici. Il test UI separato esercita consenso, conferma, rinomina e dimenticanza.
- Risultati locali sotto `~/dev/agents/scratch/amico-play/speaker-identity/`: `build-verified.log`, `native-final.log`, `bank-*.log`, `story-*.log`, `regression.log`, `ui.log`, `RESULTS.md`. Solo esiti e contatori; non estrarre dati dal guest per fare report.

## Banco e dati mancanti

Tre partizioni con registrazioni/sessioni disgiunte. Le voci note ricorrono su **riprese diverse**; gli sconosciuti di calibrazione e valutazione non si ripetono. Il banco sintetico genera forme d’onda non personali, comprese variazioni di risposta del microfono, rumore, tratti brevi e sovrapposizione. È solo uno smoke: **non** sceglie soglie e non misura accuratezza reale.

Per una futura prova autorizzata, in un’istanza locale dedicata, preparare una registrazione distinta per caso e verificare a mano il riferimento (voce, sessione, condizioni e sovrapposizione). Usare solo materiale con consenso esplicito al riconoscimento di **tutti** i parlanti, inclusi gli sconosciuti; niente riuso di raccolte generiche, conversazioni personali o upload. Il manifesto privato `noBackupFilesDir/authorized-identity-bank.json` punta ad audio già presente nell’app, senza duplicarlo: campo `purpose` uguale a `every-speaker-consented-to-local-identity-evaluation` e array `cases` con `clip`, `run`, `voice`, `session`, `speaker`, `microphone`, `split` (`Enroll`, `Calibrate`, `Evaluate`), `condition` (`Clean`, `Microphone`, `Noise`, `Short`, `Overlap`). Usare codici anonimi per sessione, persona e microfono; i soggetti di `Enroll` sono i noti. Almeno due iscritti e 20 noti + 20 sconosciuti in ciascuna partizione di prova, con tutte le condizioni. È un minimo per il banco, non una validazione statistica. Controllare anche manualmente che non ci siano ritagli o ricodifiche della stessa presa.

Nel banco autorizzato si prova una griglia di soglie/margini sulla calibrazione, scartando le policy con qualunque nome sbagliato o zero successi. Preferenza per meno mancate identificazioni e, a parità, soglia/margine più severi. Il test blocca poi la policy o si astiene sempre e misura la valutazione senza ritocchi. Le metriche hanno denominatori espliciti: nomi sbagliati/tutte le richieste, mancate identificazioni/note (includono nomi sbagliati e astensioni sulle note), astensioni/tutte, nomi accettati/sconosciute e prove con almeno due tratti validi/tutte; anche per condizione. Nessun punteggio individuale è stampato. Il banco non modifica le soglie dell’app.

**Il banco completo non è ancora stato eseguito.** Mancano dati rappresentativi, controllo della diarizzazione rumorosa, verifica dell’astensione in condizioni difficili, misure di prestazione su più dispositivi e revisione del trattamento biometrico prima di qualsiasi rilascio.

## Pilota Redmi 10 — registrazioni in sessioni distinte

Prova locale del motore v19 con consenso specifico, senza trascrizione. Su clip a voce singola, iscrizione da una sessione e confronto con estratti di un’altra. Due parlanti per calibrare, altri due per verificare la soglia già fissata. Ogni partizione ha quattro confronti con la voce nota e quattro verifiche come sconosciuta, ripetendo le stesse richieste dopo aver escluso il profilo corretto. Quattro richieste non equivalgono a quattro persone diverse. Il margine di 0,15 e l’accordo tra tutti gli estratti restano invariati; con un solo candidato non si applica il margine.

| Partizione | Soglia | Corretti sulle note | Nomi errati sulle note | Nomi suggeriti alle sconosciute |
| --- | ---: | ---: | ---: | ---: |
| Calibrazione | 0,80 | 0/4 | 0/4 | 0/4 |
| Calibrazione | 0,70 | 4/4 | 0/4 | 0/4 |
| Verifica | 0,80 | 0/4 | 0/4 | 0/4 |
| Verifica | 0,70 | 2/4 | 0/4 | 0/4 |

Nelle altre due richieste note della verifica con 0,70 il motore si è astenuto. Il banco pilota usa letture e non stima il tasso di errore in conversazioni reali. Su quattro WAV a due voci la separazione automatica ha rilevato una sola voce in un file. Nel complesso è stato possibile estrarre un solo profilo e un solo campione di verifica per i due parlanti del gruppo di verifica: **nessun confronto valido con il protocollo previsto**. Il prossimo controllo ripete i dialoghi indicando due persone, per distinguere i limiti della separazione da quelli del confronto.

**0,70 è la soglia della sola build sperimentale**, non una soglia validata per il rilascio. Il margine di 0,15 e l’accordo tra tutti gli estratti non cambiano. Voice Identity resta fuori dalla release. Audio e profili sono rimasti temporanei sul dispositivo; qui sono riportati solo contatori aggregati.
