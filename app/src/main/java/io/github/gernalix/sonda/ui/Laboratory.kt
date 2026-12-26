package io.github.gernalix.sonda.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.gernalix.sonda.Dashboard
import io.github.gernalix.sonda.core.*

@Composable
fun Laboratory(s: Dashboard) {
    val nav = actions
    var adding by rememberSaveable { mutableStateOf(false) }
    var selected by rememberSaveable { mutableStateOf<Long?>(null) }
    val active = s.data.active
    val studies = s.data.studies
    val study = studies.firstOrNull { it.id == (active?.studyId ?: selected) } ?: studies.firstOrNull()
    if (adding) NewStudyDialog({ adding = false }) { title, a, b, mins ->
        selected = null
        adding = false
        nav.model.addStudy(title, a, b, mins)
    }
    if (study == null) {
        Panel(gap = 16) {
            Badge(G.Lab, size = 54)
            Txt("Quanto puoi risparmiare?", 21, FontWeight.Bold, tracking = -0.5)
            Txt("Confronta due configurazioni cambiando una sola cosa, ad esempio la frequenza della sincronizzazione.", color = c.muted)
            Line()
            Step("A", "Usa la configurazione abituale.")
            Step("B", "Cambia una funzione e ripeti la prova nelle stesse condizioni.")
            Primary("Crea una prova", G.Plus) { adding = true }
        }
        Note("Confronti attendibili", "Alterna A e B, lascia il telefono scollegato e mantieni simili rete, schermo e temperatura. Dalla terza coppia vedrai anche l’intervallo di confidenza.", icon = G.Trends)
        if (!s.demo) Primary("Esplora una prova di esempio", G.Lab, subtle = true) { nav.preview(true) }
        return
    }
    if (studies.size > 1 && active == null) {
        Options(studies.map { it.title }, studies.indexOf(study)) { selected = studies[it].id }
    }
    val report = s.studies.getValue(study.id)
    var confirm by rememberSaveable(study.id) { mutableStateOf<String?>(null) }
    when (confirm) {
        "A", "B" -> {
            val variant = Variant.valueOf(confirm!!)
            val mode = if (variant == Variant.A) study.a else study.b
            Confirm("Avvia sessione $variant", "Imposta «$mode» manualmente. Sonda misurerà la scarica per almeno ${study.minutes} minuti. Android può posticipare la lettura finale.",
                "Avvia", { confirm = null }, false) { nav.model.start(study.id, variant) }
        }
        "delete" -> Confirm("Eliminare la prova?", "Verranno rimosse tutte le sue sessioni. Le letture della batteria resteranno nello storico.",
            "Elimina", { confirm = null }) { selected = null; nav.model.deleteStudy(study.id) }
        "cancel" -> Confirm("Annullare la sessione?", "La sessione attiva verrà scartata. Le letture già salvate resteranno disponibili.",
            "Scarta", { confirm = null }) { nav.model.end(true) }
        "end" -> Confirm("Terminare ora?", "Le sessioni più brevi della durata prevista saranno escluse dal calcolo.",
            "Termina", { confirm = null }, false) { nav.model.end(false) }
    }
    Panel {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Badge(G.Lab)
            Column(Modifier.weight(1f)) {
                Txt(study.title, 19, FontWeight.Bold)
                Txt("${study.minutes} min per sessione", 13, color = c.muted)
            }
        }
        Line()
        Step("A", study.a)
        Step("B", study.b)
        if (active == null && !s.demo) {
            val unplugged = s.now.plugged == false
            if (!unplugged) Txt("Scollega il caricatore per avviare una sessione.", 14, color = c.orange)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Primary("Avvia A", G.Play, Modifier.weight(1f), enabled = unplugged) { confirm = "A" }
                Primary("Avvia B", G.Play, Modifier.weight(1f), enabled = unplugged, subtle = true) { confirm = "B" }
            }
        }
    }
    if (active != null) {
        val elapsed = (s.now.elapsed - active.start.elapsed).coerceAtLeast(0)
        val target = study.minutes * MINUTE
        Panel(background = c.tint) {
            Txt("Sessione ${active.variant} in corso", 18, FontWeight.Bold, c.brand)
            Meter(elapsed.toDouble() / target)
            Txt("${duration(elapsed)} · fine prevista dalle ${time(active.start.time + target)}", 14)
            Txt("Sonda registra ogni 15 minuti circa e chiude la sessione alla prima lettura utile. Puoi spegnere lo schermo.",
                14, color = c.muted)
            Primary("Termina adesso", G.Stop) { confirm = "end" }
            LinkButton("Scarta sessione", { confirm = "cancel" }, c.error)
        }
    }
    val energy = report.energy
    val level = report.level
    if (energy != null || level != null) {
        Panel {
            Subheading("Risparmio con B")
            if (energy != null) EstimateView(energy, " mAh/h")
            if (level != null) {
                if (energy != null) Line()
                EstimateView(level, " punti %/h")
            }
            Txt("Media delle differenze A − B. Un valore positivo favorisce B. Verifica le altre condizioni prima di attribuire il risultato alla modifica.", 13, color = c.muted)
        }
    } else {
        Note("In attesa di una coppia", "Una sessione A e una B confrontabili formano la prima coppia. Le prove sono abbinate automaticamente senza riutilizzare i risultati.")
    }
    if (report.results.isNotEmpty()) Panel {
        Subheading("Sessioni · ${report.results.size}")
        report.results.forEachIndexed { index, result ->
            if (index > 0) Line()
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Tag(result.run.variant.name)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Txt(time(result.run.start.time, "d MMM · HH:mm"), 14, FontWeight.SemiBold)
                    Txt(when (result.exclusion) {
                        Exclusion.ACTIVE -> "In corso"
                        Exclusion.POWER -> "Esclusa · in carica"
                        Exclusion.GAP -> "Esclusa · dati discontinui"
                        Exclusion.SHORT -> "Esclusa · troppo breve"
                        Exclusion.CONDITIONS -> "Esclusa · contesto cambiato"
                        Exclusion.NO_PAIR -> "In attesa di una sessione simile"
                        null -> "Coppia ${result.pair} · ${duration(result.duration)}"
                    }, 12, color = c.muted)
                }
                if (result.exclusion == null || result.exclusion == Exclusion.NO_PAIR)
                    Txt(if (result.mahPerHour != null) fmt(result.mahPerHour, 1, " mAh/h")
                        else fmt(result.pointsPerHour, 1, "%/h"), 13, FontWeight.Bold)
            }
        }
    }
    if (!s.demo && active == null) {
        Primary("Nuova prova", G.Plus, subtle = true) { adding = true }
        LinkButton("Elimina questa prova", { confirm = "delete" }, c.error)
    }
}

@Composable
private fun Step(arm: String, text: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(13.dp), verticalAlignment = Alignment.CenterVertically) {
        if (arm == "A") Tag(arm) else Tag(arm, c.ice, c.blue)
        Txt(text, 15, FontWeight.Medium)
    }
}

@Composable
private fun EstimateView(e: Estimate, unit: String) {
    val n = e.n
    val color = when {
        (e.lower ?: 0.0) > 0 -> c.brand
        (e.upper ?: 0.0) < 0 -> c.orange
        else -> c.ink
    }
    Txt(signed(e.saving, 2, unit), 23, FontWeight.Bold, color)
    if (e.halfWidth != null) {
        Txt("$n coppie · IC 95% da ${signed(e.lower, 2)} a ${signed(e.upper, 2, unit)}", 14, color = c.muted)
        if ((e.lower ?: 0.0) <= 0 && (e.upper ?: 0.0) >= 0)
            Txt("Il risultato è compatibile anche con nessuna differenza.", 14, color = c.orange)
    } else Txt("Stima preliminare su $n ${if (n == 1) "coppia" else "coppie"}. Per l’intervallo di confidenza ne servono tre.", 14, color = c.muted)
}

@Composable
private fun NewStudyDialog(dismiss: () -> Unit, create: (String, String, String, Int) -> Unit) {
    var name by rememberSaveable { mutableStateOf("") }
    var a by rememberSaveable { mutableStateOf("") }
    var b by rememberSaveable { mutableStateOf("") }
    var duration by rememberSaveable { mutableIntStateOf(2) }
    val valid = name.isNotBlank() && a.isNotBlank() && b.isNotBlank() && !a.trim().equals(b.trim(), true)
    AlertDialog(
        onDismissRequest = dismiss, title = { Txt("Nuova prova A/B", 21, FontWeight.Bold) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Txt("Scegli una funzione da modificare manualmente fra le due sessioni.", 14, color = c.muted)
                OutlinedTextField(name, { name = it.take(80) }, label = { Text("Nome della prova") },
                    placeholder = { Text("Sincronizzazione note") }, singleLine = true)
                OutlinedTextField(a, { a = it.take(60) }, label = { Text("A · abituale") },
                    placeholder = { Text("Ogni 5 minuti") }, singleLine = true)
                OutlinedTextField(b, { b = it.take(60) }, label = { Text("B · alternativa") },
                    placeholder = { Text("Manuale") }, singleLine = true)
                Txt("Durata minima per sessione", 14, FontWeight.SemiBold)
                Options(listOf("15 min", "30 min", "1 h", "2 h", "8 h"), duration) { duration = it }
                Txt("Durante la prova sono previste letture ogni 15 minuti, anche se il monitoraggio è in pausa.", 13, color = c.muted)
            }
        },
        confirmButton = {
            TextButton(onClick = { create(name, a, b, listOf(15, 30, 60, 120, 480)[duration]) }, enabled = valid) { Text("Crea prova") }
        },
        dismissButton = { LinkButton("Annulla", dismiss) },
    )
}

@Composable
fun Confirm(title: String, text: String, yes: String, dismiss: () -> Unit, danger: Boolean = true, action: () -> Unit) {
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Txt(title, 21, FontWeight.Bold) },
        text = { Txt(text, color = c.muted) },
        confirmButton = { LinkButton(yes, { dismiss(); action() }, if (danger) c.error else c.brand) },
        dismissButton = { LinkButton("Indietro", dismiss) },
    )
}
