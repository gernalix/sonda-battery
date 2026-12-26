# Acquisire dati sul telefono

Per la scarica complessiva basta Sonda. Per la classifica degli UID e le tracce puoi scegliere tra **Shizuku** e **ADB**. Usa una sola fonte per i due estremi di ciascuna misura.

## Con Shizuku

1. Installa [Shizuku](https://shizuku.rikka.app/) dalla distribuzione ufficiale. Sonda richiede la versione 12 o successiva.
2. Su Android 11 o successivo puoi avviarlo con il debug wireless. Segui [le istruzioni ufficiali](https://shizuku.rikka.app/guide/setup/) su una rete fidata. Dopo un riavvio del telefono può essere necessario avviare di nuovo Shizuku.
3. In **Sonda → Fonti → Statistiche per UID** tocca **Autorizza Shizuku**. L’autorizzazione è potente. Concedila solo a una copia di Sonda di cui ti fidi. Puoi revocarla da Shizuku.
4. Tocca **Acquisisci report** e apri **Analisi → Consumi → Ciclo Android**. Scollega il caricatore, usa il telefono o lascialo in standby per il periodo desiderato. Acquisisci un secondo report.
5. Seleziona un periodo che comprenda entrambi i report. In **Consumi → Intervallo** la classifica usa solo le differenze complete all’interno del periodo. Android può azzerare il ciclo dopo la ricarica. Se è cambiato, acquisisci un altro report nello stesso ciclo.

Con il monitoraggio attivo puoi abilitare **Report automatici**. Il tentativo avviene al massimo una volta ogni tre ore, su un’esecuzione di Android già programmata. La funzione viene sospesa durante le prove A/B. Una lettura fallita lascia disponibili le misure di base e viene segnalata nella pagina Fonti.

Per una traccia seleziona **Fonti → Tracce Perfetto → Avvia con Shizuku**, quindi riproduci l’attività che vuoi esaminare. Puoi passare a un’altra app. Sonda richiede dieci secondi di registrazione e analizza la traccia in memoria. Aspetta il completamento prima di chiudere Sonda.

## Con ADB

Sul computer servono i [Platform Tools di Android](https://developer.android.com/tools/releases/platform-tools) e, per lo script facoltativo, Python 3.8 o successivo. Lo script usa solo la libreria standard. Collega il telefono con debug USB o wireless e conferma l’autorizzazione sul dispositivo.

Dalla cartella del repository esegui uno dei due comandi di acquisizione.

```sh
adb devices
python3 tools/sonda_adb.py report
python3 tools/sonda_adb.py traccia
```

Se sono collegati più dispositivi, aggiungi `-s SERIALE` allo script. Ogni esecuzione crea un file con un nome distinto in Download sul telefono selezionato. Il comando `report` inserisce l’epoch del telefono prima dei contatori testuali. Il comando `traccia` usa la [configurazione di dieci secondi](../tools/sonda.pbtxt).

- Per un report scegli **Fonti → Importa report ADB** e seleziona il file `.txt`.
- Per una traccia scegli **Fonti → Tracce Perfetto → Importa traccia Perfetto** e seleziona il file `.pftrace`.
- Dopo l’importazione elimina i file di origine che non vuoi conservare. Possono contenere informazioni più dettagliate di quelle registrate da Sonda, comprese attività di altre app. Disattiva il debug se non serve più.

### Comandi manuali

Esempio per Bash con un solo telefono connesso. Usa una cartella privata vuota e un nome nuovo a ogni acquisizione.

```sh
umask 077
adb exec-out 'echo "# sonda_epoch_ms=$(date +%s%3N)"; dumpsys -t 25 batterystats -c --charged' > sonda-prima.txt
adb push sonda-prima.txt /sdcard/Download/sonda-prima.txt
adb shell -T 'perfetto --txt -c - -o -' < tools/sonda.pbtxt > sonda-prova.pftrace
adb push sonda-prova.pftrace /sdcard/Download/sonda-prova.pftrace
```

Il formato testuale riconosciuto è il check-in versione 9 con statistiche del ciclo corrente, sezione `l`. Si accettano anche file prodotti da `adb exec-out dumpsys batterystats -c --charged` senza intestazione. Sonda ricostruisce l’orario dai contatori in quel caso. L’ora di importazione sarebbe fuorviante per un report vecchio.

Un report deve contenere un solo ciclo, con riga `bt` valida e almeno un UID riconoscibile. Il parser limita la lettura a 24 Mi caratteri e scarta le stringhe della cronologia, i nomi dei job e le etichette dei wakelock. Per Perfetto servono pacchetti binari non compressi entro 32 MiB e intervalli CPU o energetici leggibili. Le frequenze e i contatori hardware dipendono dal sistema e dal dispositivo.

Usa i file del medesimo telefono e profilo. L’app non registra identificatori hardware per riconoscere file di dispositivi diversi. Nessun comando di Sonda azzera le statistiche Android o modifica altre applicazioni.
