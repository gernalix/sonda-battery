# Interpretare le misure

## Scarica del dispositivo

Il contatore di carica esprime la carica residua in µAh. Per ogni coppia valida di letture Sonda divide il calo del contatore per 1.000 e ottiene mAh. La media oraria è la somma dei cali divisa per le ore effettivamente coperte dal sensore. Il calo del livello in punti percentuali all’ora usa una copertura distinta. Servono almeno cinque minuti di dati validi per una media.

Sonda esclude i tratti con alimentazione esterna osservata, carica crescente, contatori incoerenti, riavvio, salti dell’orologio oltre un minuto o pause oltre tre ore. Un livello in calo con un contatore costantemente fermo non è considerato prova di consumo nullo. La corrente è una lettura istantanea con il segno riportato dal dispositivo. Durante la scarica Android normalmente indica un valore negativo.

La stima del deep sleep usa la differenza tra `elapsedRealtime`, che include la sospensione, e `uptimeMillis`, che la esclude. Si riferisce al tempo coperto. Android può differire un job durante Doze. Gli stati dello schermo, della rete, del segnale e del risparmio energetico descrivono gli istanti campionati. Una breve ricarica o un cambio di rete tra due letture possono sfuggire.

## Consumi per UID e tracce

Il ciclo riporta i contatori cumulativi Android dall’ultimo azzeramento. Per misurare un intervallo Sonda sottrae report consecutivi della stessa fonte e dello stesso ciclo solo quando entrambi sono compresi nella finestra. Controlla coerenza degli orologi, tempo a batteria, UID e pacchetti. Se un contatore manca o arretra, la relativa differenza resta sconosciuta. Non viene attribuita all’intervallo una frazione arbitraria del totale giornaliero.

La classifica ordina i mAh stimati, poi i tempi CPU disponibili. La barra è relativa al valore più alto. Un UID condiviso ha una stima unica. Il dettaglio mostra indizi come wakelock, scansioni BLE, allarmi, job e traffico. I nomi delle applicazioni e i codici di versione dipendono dalla visibilità concessa da Android. Il riconoscimento del singolo processo non assegna al processo una quota precisa di energia.

Perfetto fornisce cambi di thread per core. Sonda somma le durate tra cambi consecutivi ed esclude il thread inattivo, i tratti aperti e gli attraversamenti di perdite segnalate. La somma può superare la durata della traccia perché più core lavorano insieme. Le frequenze osservate sono estremi, non una media ponderata. Le variazioni dei contatori di alimentazione sono in joule e possono riferirsi a componenti sovrapposti. La traccia stessa può alterare i consumi.

Per collegare una traccia al tempo civile occorrono letture accoppiate e coerenti degli orologi realtime e boottime di Perfetto. Se mancano, l’istante di importazione rimane distinto dall’intervallo di cattura. L’app evita di collocare la traccia sulla cronologia in base alla sola ora di importazione.

## Aumenti e cambi di versione

Il riferimento è la mediana di almeno cinque intervalli comparabili nei 30 giorni precedenti l’ultima osservazione valida. I periodi devono durare almeno 15 minuti e avere durate entro un fattore due. Per gli UID si richiede che almeno il 90% dell’intervallo sia trascorso a batteria.

Il confronto considera le condizioni disponibili agli estremi, tra cui schermo, tipo di rete, segnale debole o normale, fascia di luminosità, risparmio, giorno o notte e l’etichetta manuale del luogo. Per un UID sono rilevanti anche le quote di tempo a schermo spento e in primo piano. Un contesto parziale comporta maggiore incertezza.

L’aumento rispetto alla mediana deve superare il maggiore tra 1 mAh/h, il 35% della mediana e `3 × 1,4826 × MAD`. MAD è la mediana degli scarti assoluti dalla mediana. La soglia limita le segnalazioni instabili su consumi minimi. È un criterio esplorativo e non un test di significatività corretto per il numero di app.

Per una variazione dopo un aggiornamento dell’app si cerca un riferimento con uguale versione del sistema. Per un aggiornamento Android si cerca invece una versione dell’app invariata, quando disponibile. Le date mostrate riguardano osservazioni sopra soglia. Il primo intervallo elevato della serie non coincide necessariamente con il momento in cui è iniziato il problema. Un aggiornamento contemporaneo a un aumento è un’ipotesi da verificare.

## Prove A/B

1. Crea una prova e scegli una sola modifica. Per esempio, confronta sincronizzazione ogni cinque minuti in A e manuale in B.
2. Scegli la durata. Sono disponibili 15, 30, 60, 120 e 480 minuti. Per piccole differenze convengono sessioni lunghe e ripetute compatibilmente con la qualità dei campioni.
3. Imposta manualmente la variante, scollega il cavo e avvia la sessione. Android pianifica le letture ogni 15 minuti circa e la chiusura alla prima occasione utile. La durata effettiva può superare quella richiesta.
4. Ripeti in condizioni simili. Alterna l’ordine, ad esempio A, B, B, A, e lascia stabilizzare il dispositivo tra le prove. Evita catture Perfetto durante una misura.
5. Esamina le esclusioni e il numero di coppie. Una sessione può restare in attesa di una controparte adatta. Le letture di una prova cancellata rimangono nelle misure generali.

Sonda esclude le sessioni brevi e quelle con ricariche osservate, lacune o cambi di rete, fascia giorno/notte, sistema, luogo o risparmio. Ogni sessione è abbinata una sola volta alla più vicina tra quelle precedenti compatibili della variante opposta, entro sette giorni. Si richiedono condizioni simili agli estremi e una differenza di durata entro il 20%. Se disponibili, contano anche temperatura iniziale entro 5 °C, carica iniziale entro 25 punti e frazione dei campioni intermedi con schermo acceso entro 25 punti.

Si confrontano le sole metriche con copertura completa per entrambi i membri. La media di A meno B stima il risparmio orario con B. Un valore negativo indica una maggiore scarica in B. Con almeno tre coppie, Sonda usa un intervallo bilaterale al 95% basato sulla t di Student delle differenze abbinate. Se include zero, i dati sono compatibili anche con nessuna differenza. L’intervallo presuppone coppie indipendenti e non corregge per effetti di ordine, confondenti non misurati o quantizzazione dei sensori.

## Quanto consuma Sonda

L’obiettivo di meno di 0,5 punti di batteria al giorno va misurato sul dispositivo fisico. Un emulatore non consente di verificarlo. La normale prova A/B interna esegue sempre il proprio campionamento, quindi per questo confronto serve una lettura esterna uguale in entrambe le condizioni.

- Scegli giornate comparabili e alterna il monitoraggio disattivato e attivato. Tieni Sonda chiusa dopo aver configurato la prova. Mantieni stabili luminosità, rete, uso, temperatura e livello iniziale. Evita aggiornamenti e ricariche durante il confronto.
- Registra il contatore di carica ai due estremi con la stessa procedura indipendente, ad esempio `adb shell dumpsys battery` via ADB wireless già attivo. Controlla che il contatore cambi davvero. Evita il collegamento USB durante la misura perché può ricaricare il telefono.
- Ripeti più coppie. Calcola la differenza di mAh/h fra monitor attivo e inattivo, moltiplica per 24 e dividi per la capacità effettiva in mAh. Moltiplica per 100 per stimare i punti al giorno. Misura separatamente il contributo dei report automatici.
- Se l’incertezza supera la soglia, considera il risultato inconcludente. Il solo valore percentuale arrotondato di Android ha risoluzione insufficiente per valutare mezzo punto in un giorno.
