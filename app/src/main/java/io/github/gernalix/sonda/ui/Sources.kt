package io.github.gernalix.sonda.ui

import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.gernalix.sonda.BuildConfig
import io.github.gernalix.sonda.Dashboard
import io.github.gernalix.sonda.core.*
import io.github.gernalix.sonda.data.BridgeState

@Composable
fun Sources(s: Dashboard) {
    val nav = actions
    val p = s.prefs
    val vm = nav.model
    val context = LocalContext.current
    var dialog by rememberSaveable { mutableStateOf("") }
    var commands by rememberSaveable { mutableStateOf(false) }
    if (s.demo) {
        Note("Anteprima isolata", "Questi dati sono inventati. Esci dalla demo per cambiare le fonti o esportare lo storico del telefono.", icon = G.Shield)
        Primary("Torna al telefono", G.Back) { nav.preview(false) }
        Panel {
            PairLine("Letture simulate", s.data.sampleCount.toString())
            PairLine("Report simulati", s.data.snapshotCount.toString())
            ActionLine(G.Cpu, "Esplora la traccia CPU", onClick = { nav.go(Page.TRACES) })
            ActionLine(G.Info, "Come leggere i dati", onClick = { nav.go(Page.GUIDE) })
        }
        return
    }
    when (dialog) {
        "clear" -> Confirm("Eliminare i dati locali?",
            "Sonda fermerà il monitoraggio e cancellerà letture, report, tracce, prove e impostazioni. I file già esportati restano nelle destinazioni scelte. Questa azione è definitiva.",
            "Elimina tutto", { dialog = "" }) { vm.clear() }
        "sqlite" -> Confirm("Esportare lo storico completo?",
            "Il database SQLite contiene tutte le letture, le prove e i report. Include anche l’analisi del periodo scelto e, se autorizzati, i tempi di utilizzo. Il file è in chiaro e può contenere nomi di app e processi. Scegli una destinazione privata.",
            "Scegli destinazione", { dialog = "" }, false, nav.export)
        "uid" -> Confirm("Raccolta periodica per UID",
            "Sonda userà Shizuku al massimo una volta ogni tre ore mentre il monitor è attivo. I report contengono nomi di app e processi. Le sessioni A/B sospendono questa raccolta.",
            "Attiva", { dialog = "" }, false) { vm.configure(p.copy(uidEnabled = true, uidFailed = false)) }
    }
    Panel {
        ActionLine(G.Pulse, "Monitoraggio", "Letture periodiche della batteria", trailing = {
            Switch(p.recording, { vm.configure(p.copy(recording = it, uidEnabled = p.uidEnabled && it)) },
                Modifier.semantics { contentDescription = "Monitoraggio periodico" })
        })
        Line()
        Txt("Intervallo indicativo", 14, FontWeight.SemiBold)
        val frequencies = listOf(15, 30, 60)
        Choose(listOf("15 min", "30 min", "1 ora"), frequencies.indexOf(p.minutes)) {
            vm.configure(p.copy(minutes = frequencies[it]))
        }
        Txt("Android raggruppa le letture per risparmiare energia. In sospensione le pause possono essere più lunghe.", 13, color = c.muted)
        if (s.data.active != null) Txt("Prova attiva · letture ogni 15 minuti fino al termine.", 13, color = c.brand)
        Line()
        Txt("Etichetta delle prossime letture", 14, FontWeight.SemiBold)
        Choose(listOf("Nessuna", "Casa", "Fuori casa"), p.place.ordinal) {
            vm.configure(p.copy(place = Place.entries[it]))
        }
        Txt("L’etichetta è manuale. Sonda non legge la tua posizione.", 13, color = c.muted)
    }
    Panel {
        Subheading("Uso delle app")
        ActionLine(G.Phone, if (s.permission) "Accesso consentito" else "Accesso facoltativo",
            "Per il tempo in primo piano nel periodo selezionato.", onClick = nav.usageSettings)
        Primary(if (s.permission) "Gestisci accesso" else "Consenti accesso all’utilizzo",
            G.Settings, subtle = true, onClick = nav.usageSettings)
    }
    Panel {
        Subheading("Statistiche per UID")
        ActionLine(G.Cpu, "Shizuku", when (s.bridge) {
            BridgeState.AVAILABLE -> "Connesso e autorizzato"
            BridgeState.NEEDS_PERMISSION -> "In attesa di autorizzazione"
            BridgeState.OLD -> "Aggiorna Shizuku alla versione 12 o successiva."
            BridgeState.OFFLINE -> "Non connesso. Se è installato, avvialo tramite debug wireless e torna qui."
            BridgeState.DENIED -> "Accesso negato. Autorizza Sonda nelle impostazioni di Shizuku."
        })
        Txt("Legge le stime di Android, i tempi CPU e i contatori disponibili. Non richiede root. Non modifica le altre app.", 14, color = c.muted)
        when (s.bridge) {
            BridgeState.AVAILABLE -> {
                Primary("Acquisisci report", G.Import, onClick = vm::capture)
                if (p.recording) ActionLine(G.Clock, "Report automatici", "Ogni 3 ore circa", trailing = {
                    Switch(p.uidEnabled, {
                        if (it) dialog = "uid" else vm.configure(p.copy(uidEnabled = false))
                    }, Modifier.semantics { contentDescription = "Report automatici UID" })
                }) else Txt("Attiva il monitoraggio per programmare i report.", 13, color = c.muted)
            }
            BridgeState.NEEDS_PERMISSION -> Primary("Autorizza Shizuku", G.Shield, onClick = nav.requestBridge)
            else -> {
                if (p.uidEnabled) Primary("Disattiva report automatici", subtle = true) { vm.configure(p.copy(uidEnabled = false)) }
                LinkButton("Verifica connessione", vm::reload)
            }
        }
        if (p.uidFailed) Txt("L’ultima acquisizione automatica non è riuscita. Controlla Shizuku.", 13, color = c.orange)
        Line()
        ActionLine(G.Import, "Importazione ADB", "Report testuale generato sullo stesso telefono.",
            onClick = { commands = !commands }, trailing = { Glyph(G.Down, 19, c.muted) })
        if (commands) {
            Txt("Collega il telefono a un computer autorizzato con ADB. Esegui i due comandi, poi importa il file da Download.", 14, color = c.muted)
            val command = "adb exec-out 'echo \"# sonda_epoch_ms=$(date +%s%3N)\"; dumpsys -t 25 batterystats -c --charged' > sonda.txt\n" +
                "adb push sonda.txt /sdcard/Download/sonda.txt"
            SelectionContainer {
                Text(command, color = c.ink, fontFamily = FontFamily.Monospace, fontSize = 13.sp, lineHeight = 19.sp)
            }
            LinkButton("Copia comandi", {
                context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("ADB", command))
                vm.message("Comandi copiati.")
            })
            Txt("Per misurare una differenza importa due report di momenti diversi dello stesso ciclo. Il file originale può contenere dati personali.", 13, color = c.muted)
        } else LinkButton("Come creare il report", { commands = true })
        Primary("Importa report ADB", G.Import, subtle = true) { nav.pick(false) }
    }
    Panel {
        ActionLine(G.Cpu, "Tracce Perfetto", "CPU per thread, frequenze e componenti hardware.",
            onClick = { nav.go(Page.TRACES) })
    }
    Panel {
        Subheading("Archivio locale")
        PairLine("Letture", s.data.sampleCount.toString())
        PairLine("Report Android", s.data.snapshotCount.toString())
        PairLine("Tracce riassunte", s.data.traceCount.toString())
        PairLine("Prove A/B", s.data.studies.size.toString())
        s.data.firstTime?.let { PairLine("Primo dato", time(it, "d MMM yyyy · HH:mm")) }
        Line()
        Txt("Il file SQLite contiene tutto lo storico, anche fuori dal periodo selezionato. Gli orari sono salvati come Unix epoch in millisecondi.", 14, color = c.muted)
        Primary("Esporta tutto in SQLite", G.Export, enabled = s.data.hasData || s.foreground.isNotEmpty(),
            subtle = true) { dialog = "sqlite" }
        LinkButton("Elimina tutti i dati locali", { dialog = "clear" }, c.error)
    }
    Panel {
        ActionLine(G.Lab, "Esplora la demo", "Dati simulati separati dal tuo archivio.", onClick = { nav.preview(true) })
        Line()
        ActionLine(G.Shield, "Privacy e metodo", "Sonda ${BuildConfig.VERSION_NAME} · Nessun accesso a Internet", onClick = { nav.go(Page.GUIDE) })
    }
}

@Composable
fun Guide() {
    val nav = actions
    Note("Le informazioni restano sul telefono", "Sonda funziona senza account, server o rete. La raccolta periodica parte solo quando la attivi. Puoi esportare o eliminare lo storico da Fonti.", icon = G.Shield)
    Panel {
        Subheading("Come iniziare")
        Txt("1. Avvia il monitoraggio e lascia il telefono scollegato durante l’uso normale.")
        Txt("2. Per la classifica acquisisci due report Shizuku o ADB nello stesso ciclo, prima e dopo l’attività da studiare.")
        Txt("3. In Analisi scegli il periodo e apri un UID. Controlla gli indizi e verifica l’ipotesi con una prova A/B.")
    }
    Panel {
        Subheading("Misure del telefono")
        Txt("Corrente, tensione, temperatura e carica residua sono letture istantanee. Su Android la corrente è normalmente negativa in scarica. Alcuni sensori non sono disponibili o usano convenzioni diverse.")
        Txt("La scarica media usa le differenze del contatore di carica. Il calo percentuale dipende dal livello arrotondato. Il deep sleep è stimato dalla differenza fra tempo trascorso e tempo di attività.")
        Txt("Le letture agli estremi non rilevano ogni evento intermedio. I periodi con alimentazione esterna osservata, carica crescente, discontinuità o lacune oltre tre ore sono esclusi.")
    }
    Panel {
        Subheading("Stime e indizi")
        Txt("Android stima l’energia per UID. Un UID può riunire più pacchetti. Le barre confrontano i mAh con il primo in classifica. Il trattino indica un dato assente.")
        Txt("La cronologia mostra lo stato del dispositivo nei singoli istanti. I report aggregano CPU, wakelock, job, allarmi, rete e sensori. Le tracce Perfetto osservano intervalli brevi e possono influire sul consumo.")
        Txt("Il tempo in primo piano, il tempo CPU e l’energia dei componenti non permettono di assegnare mAh esatti a un processo.")
    }
    Panel {
        Subheading("Confronti nel tempo")
        Txt("Sonda cerca almeno cinque intervalli simili nei 30 giorni precedenti, considerando i dati disponibili su durata, schermo, rete, segnale, luminosità, contesto e versioni.")
        Txt("Segnala un aumento se supera insieme 1 mAh/h, il 35% della mediana e tre deviazioni robuste. Un cambio di versione è un indizio da verificare.")
        Txt("Le prove accoppiano sessioni A e B entro sette giorni con durate e condizioni simili. L’intervallo al 95% usa la t di Student sulle differenze fra coppie e presuppone osservazioni indipendenti. Ripeti i test alternando l’ordine.")
    }
    Primary("Apri fonti e dati", G.Layers) { nav.go(Page.SOURCES) }
}
