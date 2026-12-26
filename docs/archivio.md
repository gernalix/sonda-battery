# Usare lo storico SQLite

Apri **Fonti → Archivio locale → Esporta tutto in SQLite**. Scegli una cartella privata, per esempio una cartella locale in Documenti. Viene prodotto un solo file `sonda-<epoch_ms>.sqlite`, utilizzabile con SQLite, DB Browser for SQLite, Datasette o Python. Non occorrono file di log aggiuntivi.

L’esportazione legge tutte le tabelle dello storico, anche se hai scelto le ultime tre ore in Analisi. Le tabelle con prefisso `selected_` aggiungono il riepilogo del periodo indicato in `export_info`. Le prove sono indipendenti da quel periodo. I tempi delle app in primo piano sono interrogati su richiesta per la finestra scelta, nei limiti dello storico disponibile ad Android. Gli eventi di utilizzo grezzi, i file ADB di origine e i pacchetti Perfetto non vengono archiviati.

Durante la preparazione Sonda congela le modifiche, copia i record in un database privato temporaneo e controlla integrità e chiavi esterne. Scrive il documento solo dopo il completamento dei controlli. La copia è **in chiaro** e contiene dati potenzialmente sensibili. Tieni spazio libero sufficiente per la copia temporanea e la destinazione. L’esportazione serve all’analisi esterna. L’app non ha una funzione di ripristino da un database esportato.

## Intervalli molto lunghi

Per limitare la memoria usata dal telefono, l’analisi parte dai dati più recenti della finestra, includendo i 30 giorni precedenti per i confronti. Carica fino a 10.000 letture e 512 report. Smette di aggiungere report dopo aver raggiunto 100.000 righe UID o 160.000 righe di processi. Se supera questi limiti, mostra un avviso e imposta `export_info.analysis_limited` a 1. Scegli un intervallo più breve per esaminare le date precedenti.

La schermata delle tracce privilegia la finestra scelta. Carica fino a 50 catture e si ferma dopo aver raggiunto 40.000 righe di thread. Le tabelle dello storico esportato conservano tutte le righe salvate, anche quelle escluse dalla visualizzazione.

## Convenzioni

- Tutti gli istanti assoluti hanno colonne `INTEGER` che terminano in `epoch_ms`, millisecondi Unix dal 1º gennaio 1970 UTC. Una data visualizzata sul telefono usa il fuso locale. Non occorre digitare alcun valore epoch.
- `elapsed_realtime_ms` e `uptime_ms` sono durate monotone dal riavvio. I tempi CPU nella traccia sono durate in nanosecondi. I suffissi indicano sempre l’unità.
- `NULL` indica una misura o una stima non disponibile. I booleani utilizzano 0 e 1. I campi a valori enumerati, come `origin`, sono testo.
- La versione dello schema è in `PRAGMA user_version`. `export_info.simulated` vale 0 per un archivio esportato dal telefono e 1 nel database dimostrativo.
- [Schema delle misure](../app/src/main/assets/archive.sql) e [schema dei risultati](../app/src/main/assets/report.sql) contengono le definizioni SQL effettive.

## Tabelle e viste

| Oggetto | Unità di osservazione e chiavi |
| --- | --- |
| `samples` | Una lettura per `epoch_ms`. Batteria, orologi, riavvio, schermo, rete, segnale, luminosità, risparmio, Doze, contesto e sistema |
| `snapshots` | Un report per `(epoch_ms, origin)`. Inizio del ciclo, durate, capacità, sistema, contesto e provenienza dell’ora |
| `uid_stats` | Contatori cumulativi Android per `(epoch_ms, origin, uid)`, compresi mAh stimati, CPU, allarmi, rete e sensori |
| `uid_packages`, `uid_processes` | Pacchetti e processi separati per UID e report. Il tempo CPU per processo è in ms |
| `uid_history_named` | Vista con una riga per UID e report, anche in presenza di più pacchetti |
| `discharge_intervals` | Vista tra letture consecutive su tutto lo storico. Calo di carica, calo in punti e sospensione, con motivo di esclusione se il tratto è inutilizzabile |
| `uid_intervals` | Vista delle differenze per UID tra report consecutivi della stessa fonte e dello stesso ciclo, con lo stesso insieme di pacchetti |
| `uid_process_intervals` | Vista dei tempi CPU positivi per processo negli intervalli validi per UID. Il nome deve comparire a entrambi gli estremi |
| `traces` | Una cattura. `epoch_ms` è l’ora di acquisizione o di lettura del file. I due campi `capture_*_epoch_ms` riguardano il periodo osservato, se ricostruibile |
| `trace_threads`, `trace_rails` | Riepilogo dei thread e contatori hardware per `trace_epoch_ms`. `energy_uws` è in microjoule |
| `process_cpu` | Vista del tempo CPU per processo dai thread con PID noto |
| `studies`, `runs` | Protocollo A/B e sessioni. Inizio e fine rimandano alle letture in `samples`. La fine è nulla durante la prova |
| `run_results`, `ab_estimates` | Durata, eventuale motivo di esclusione, coppia e valori per sessione. Stime per prova e unità, con limiti al 95% quando calcolabili |
| `export_info` | Istante di esportazione, finestra, impostazioni di raccolta, presenza del permesso d’uso e limiti di visualizzazione |
| `selected_discharge` | Tempo valido, copertura dei sensori, scarica e sospensione nella finestra |
| `selected_uid` | Classifiche separate per fonte. `cumulative=0` identifica le differenze nella finestra, `cumulative=1` il totale del ciclo Android |
| `selected_comparisons` | Mediana, MAD, numerosità, ultimo intervallo e primo aumento osservato nella serie. `uid IS NULL` identifica l’intero dispositivo |
| `selected_app_usage` | Tempo in primo piano per pacchetto nella finestra, se autorizzato |

Per i report, `clock_source='DEVICE'` indica l’orologio del telefono letto durante la raccolta. `CYCLE` indica una ricostruzione da `cycle_start_epoch_ms + elapsed_ms`, che può risentire di precedenti correzioni dell’ora.

Evita di sommare le righe cumulative di `uid_stats` nel tempo o dopo una join diretta con `uid_packages`. Useresti più volte lo stesso consumo. Per la classifica scelta sul telefono usa `selected_uid`. Per un periodo diverso usa `uid_intervals`.

Le viste con suffisso `_intervals` calcolano i risultati al momento della query senza duplicare lo storico. In `discharge_intervals` i tratti con `exclusion` valorizzata hanno misure nulle. In `uid_intervals` l’intero intervallo manca quando i report sono incompatibili. Un singolo contatore assente o diminuito produce invece `NULL` nella sola colonna interessata. Una versione non disponibile o cambiata tra un report e il successivo resta sconosciuta.

## Esempi

Su un computer con SQLite puoi aprire il database e lanciare anche [le query pronte](../tools/analisi.sql).

```sh
sqlite3 -readonly sonda.sqlite < tools/analisi.sql
```

Per visualizzare i campioni senza perdere i millisecondi, effettua la conversione direttamente nella query.

```sql
SELECT epoch_ms,
       strftime('%Y-%m-%d %H:%M:%f', epoch_ms / 1000.0, 'unixepoch') AS utc,
       level_pct, charge_uah / 1000.0 AS mah,
       current_ua / 1000.0 AS ma, temperature_deci_c / 10.0 AS celsius
FROM samples
ORDER BY epoch_ms DESC
LIMIT 20;
```

Per calcolare il consumo orario attribuito alle app usa la copertura effettiva di ciascuna stima.

```sql
SELECT origin, uid, label, estimated_mah,
       3600000.0 * estimated_mah / NULLIF(estimated_coverage_ms, 0) AS mah_h
FROM selected_uid
WHERE cumulative = 0 AND estimated_mah IS NOT NULL
ORDER BY origin, rank;
```

Per vedere come cambia la stima di un’app nel tempo, questa query usa l’UID delle Note nel database di esempio. Puoi sostituirlo con quello che ti interessa.

```sql
SELECT start_epoch_ms, end_epoch_ms, origin, uid, packages, version_code,
       estimated_mah, cpu_ms, partial_wakelock_ms,
       3600000.0 * estimated_mah / battery_ms AS mah_h
FROM uid_intervals
WHERE uid = 10102 AND battery_ms >= 60000
ORDER BY start_epoch_ms, origin;
```

Per leggere l’archivio da Python in sola lettura bastano i moduli standard.

```python
import sqlite3
from pathlib import Path

uri = Path("sonda.sqlite").resolve().as_uri() + "?mode=ro"
with sqlite3.connect(uri, uri=True) as db:
    for row in db.execute("SELECT title, unit, pairs, mean_a_minus_b, ci95_low, ci95_high "
                          "FROM ab_estimates JOIN studies ON study_created_epoch_ms = created_epoch_ms"):
        print(row)
```
