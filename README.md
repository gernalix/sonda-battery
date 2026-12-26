# Sonda

[![Verifica Sonda](https://github.com/gernalix/sonda-battery/actions/workflows/verify.yml/badge.svg?branch=main)](https://github.com/gernalix/sonda-battery/actions/workflows/verify.yml)

Sonda è un’app Android in italiano per capire come si scarica il telefono, quali attività coincidono con un aumento dei consumi e quanto cambia la scarica dopo una modifica. Funziona sul dispositivo, senza account, connessione a Internet, root o dipendenze da altre app per le misure di base. È progettata per i Pixel e richiede Android 9 o successivo.

## Prima prova

1. Apri **Stato → Avvia monitoraggio**. La prima lettura viene salvata subito. Android decide quando eseguire le successive, ogni 30 minuti circa per impostazione iniziale. Puoi scegliere 15, 30 o 60 minuti in **Fonti**.
2. In **Analisi → Cronologia** scegli il periodo e trascina il dito sul grafico. Passando dal livello alla corrente o alla temperatura, il cursore resta sullo stesso campione. Il calendario permette di esplorare anche date passate.
3. Per la classifica delle app, segui [la guida a Shizuku e ADB](docs/acquisizione.md). Con un report puoi vedere il ciclo di Android. Con due report della stessa fonte e dello stesso ciclo puoi studiare la differenza tra i due momenti.
4. Tocca una voce di **Analisi → Consumi** per controllare i tempi CPU, i risvegli e le altre attività disponibili. In **Prove A/B** puoi misurare l’effetto di una modifica. Leggi [il metodo e i limiti](docs/metodo.md) prima di interpretare i risultati.
5. In **Fonti → Archivio locale → Esporta tutto in SQLite** scegli dove salvare il file. Lo [schema e gli esempi SQL](docs/archivio.md) spiegano come analizzare i dati anche da computer.

Per vedere l’interfaccia senza raccogliere dati, usa **Esplora con dati di esempio** al primo avvio, oppure **Fonti → Esplora la demo**. La demo usa dati inventati in memoria e non li inserisce nell’archivio.

## Cosa si può misurare

| Domanda | Dati e fonte | Limite principale |
| --- | --- | --- |
| Quanto si è scaricato il telefono? | Livello, contatore di carica, corrente, tensione, temperatura e tempo di sospensione stimato | La disponibilità e la risoluzione dei sensori dipendono dal dispositivo |
| Quali app hanno consumato energia? | Stime Android per UID da `batterystats` tramite Shizuku o ADB | Un UID può riunire più pacchetti. La stima resta unica |
| Cosa stava accadendo? | CPU, wakelock parziali, job, allarmi, rete, GPS e scansioni BLE quando Android li espone | Attività simultanee possono sovrapporsi |
| Quali processi e thread erano in esecuzione? | Perfetto su richiesta, frequenze CPU ed eventuali contatori hardware | Il tempo CPU non indica i mAh precisi di un thread |
| Da quando il consumo è aumentato? | Confronti con condizioni simili nei 30 giorni precedenti, anche tra versioni dell’app o del sistema | Il risultato dipende dalla copertura e dai metadati disponibili |
| Quanto potrei risparmiare? | Sessioni A/B abbinate, differenza media e intervallo di confidenza al 95% da tre coppie | Le impostazioni vanno cambiate a mano e i risultati richiedono condizioni confrontabili |

## Dati e autorizzazioni

La raccolta periodica è disattivata all’installazione. L’app non richiede Internet, posizione, accesso completo all’elenco delle app, permessi di archiviazione generali o un wake lock. Casa e fuori casa sono etichette scelte a mano. Il permesso facoltativo di accesso ai dati di utilizzo consente di ricostruire il tempo in primo piano.

Le misure sono in **SQLite** nello spazio privato dell’app. I timestamp assoluti sono **interi Unix epoch in millisecondi**. Il fuso orario viene applicato per la visualizzazione. La raccolta automatica di report per UID richiede un consenso separato. Perfetto parte solo su richiesta.

Il file esportato è un database SQLite autonomo in chiaro e può contenere nomi di app, processi e orari di utilizzo. Scegli una destinazione privata. La cancellazione da **Fonti** ferma il monitoraggio ed elimina l’archivio locale e le preferenze. Conserva separatamente eventuali esportazioni che vuoi tenere. La disinstallazione elimina lo storico interno.

## Compilazione

Servono JDK 17 e Android SDK con `platforms;android-36` e `build-tools;35.0.0`. Imposta `ANDROID_HOME` o usa il percorso dell’SDK in Android Studio. Il wrapper incluso scarica Gradle 8.13 con controllo della somma SHA-256.

```sh
./gradlew :app:assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

Per una copia ottimizzata esegui `./gradlew :app:assembleRelease`. Il risultato in `app/build/outputs/apk/release/` richiede una firma. Android accetta un aggiornamento sopra un’installazione esistente solo con un certificato compatibile. Conserva la chiave privata fuori dal repository.

Il modulo Kotlin [core](core/src/main/kotlin/io/github/gernalix/sonda/core) contiene parser, controlli delle misure e statistiche. [app](app/src/main) contiene l’interfaccia Compose, la pianificazione delle letture, il servizio Shizuku in sola lettura e l’archivio. I comandi ADB sono facoltativi.

## Verifiche

La [pipeline GitHub Actions](.github/workflows/verify.yml) è riservata al repository pubblico autorizzato e ai runner standard gratuiti. Verifica il wrapper, esegue i test sintetici, compila i pacchetti debug e release, esegue lint e avvia i test strumentali su Android 15. Non pubblica APK, file di dati o tracce.

Per riprodurre le verifiche di sviluppo con un emulatore di prova vuoto sono disponibili questi comandi.

```sh
./gradlew :core:test
./gradlew :app:assembleDebug :app:assembleRelease :app:assembleDebugAndroidTest :app:lintDebug
./gradlew :app:connectedDebugAndroidTest
```

Il consumo aggiuntivo sotto lo 0,5% al giorno è un obiettivo sperimentale. Richiede una [misura sul telefono fisico](docs/metodo.md#quanto-consuma-sonda).
