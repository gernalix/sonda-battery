# Sonda

Diagnostica energetica per Android, in italiano. Progettata per rispondere a quattro domande sul telefono: chi consuma, quali attività coincidono con il consumo, quando è cambiato e quanto si potrebbe risparmiare in una prova controllata.

## Motore di analisi

Il modulo Kotlin `core` interpreta le misure di batteria, le statistiche cumulative di Android e gli eventi di pianificazione di Perfetto. Confronta periodi omogenei e analizza sessioni A/B abbinate. Un UID condiviso ha una sola stima di energia. Per i thread viene mostrato il tempo CPU osservato.

I test sono riproducibili con JDK 17 e `./gradlew :core:test`. Tutti gli esempi di prova sono sintetici.
