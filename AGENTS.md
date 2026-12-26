# Sonda

- Preferire GitHub Actions sui soli repository pubblici autorizzati. Verificare la visibilità via API prima di usare Actions. Mantenere le Actions disattivate sui privati.
- Usare runner standard gratuiti ospitati da GitHub, azioni fissate al commit, permessi minimi e dati sintetici. Nessun segreto, dump personale, tracciato reale, firma di produzione o caricamento di artefatti nella CI pubblica.
- Salvare le misure sul dispositivo. Rispettare i dati mancanti e separare misure, stime per UID e ipotesi statistiche.
- Per le modifiche a parser e statistiche aggiungere casi sintetici in `core/src/test`. Non salvare i propri report Android in Git.
