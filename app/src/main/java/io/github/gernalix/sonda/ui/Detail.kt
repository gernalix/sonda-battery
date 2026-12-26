package io.github.gernalix.sonda.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.gernalix.sonda.Dashboard
import io.github.gernalix.sonda.core.*
import io.github.gernalix.sonda.data.BridgeState

@Composable
fun UserDetail(s: Dashboard, ranking: Ranking, user: Consumer) {
    val nav = actions
    val change = ranking.changes[user.identity]
    val covered = ranking.estimatedMs[user.identity] ?: 0L
    val rate = if (covered >= MINUTE) user.mah?.times(HOUR)?.div(covered) else null
    Heading(s.label(user), "UID ${user.uid}" + if (user.system) " · sistema" else "")
    if (user.packages.size > 1) Note("UID condiviso",
        "Android riunisce ${user.packages.size} pacchetti. Non è possibile dividerne il consumo con questi dati.",
        warning = true)
    Panel(background = forest) {
        Txt("Energia stimata da Android", 14, FontWeight.Medium, pale)
        Txt(fmt(user.mah, if ((user.mah ?: 0.0) < .1) 3 else 1, " mAh"), 32, FontWeight.Bold, mint)
        if (rate != null) Txt("${fmt(rate, 2, " mAh/h")} · ${duration(covered)} a batteria", 15, FontWeight.Medium, pale)
        ranking.range?.let { Txt(span(it), 13, color = pale) }
        Txt("${ranking.origin?.label().orEmpty()} · " + if (ranking.cumulative) "Ciclo Android" else "Differenze tra report", 13, color = pale)
    }
    if (change != null) ComparisonCard(change)
    if (!ranking.cumulative && change == null) {
        Note("Riferimento in costruzione", "Servono cinque intervalli simili prima di valutare anomalie o cambi di versione.")
    }
    val periods = remember(s.data.snapshots, s.range, user.uid, user.packages, ranking.origin) {
        intervals(s.data.snapshots.filter { it.origin == ranking.origin && it.time in s.range }
            .map { snapshot ->
                snapshot.copy(consumers = snapshot.consumers.filter {
                    it.uid == user.uid && it.packages == user.packages
                })
            })
    }
    if (!ranking.cumulative && periods.size >= 2) UserPeriods(periods)
    val hints = buildList {
        val duration = ranking.duration.coerceAtLeast(1)
        if ((user.awakeMs ?: 0) > duration / 10) add("Wakelock per oltre il 10% del tempo a batteria. Verifica le attività che tengono sveglia la CPU.")
        if ((user.gpsMs ?: 0) > 30_000) add("Uso del GPS registrato. Confronta sessioni con e senza la funzione che richiede la posizione.")
        if ((user.jobs ?: 0) > 8 * duration.toDouble() / HOUR && (user.jobs ?: 0) >= 5)
            add("Molti job eseguiti. Controlla frequenza di sincronizzazione e lavoro pianificato.")
        if ((user.alarms ?: 0) > 5 * duration.toDouble() / HOUR && (user.alarms ?: 0) >= 5)
            add("Allarmi di risveglio frequenti. Più allarmi possono coincidere con lo stesso risveglio.")
        if ((user.bluetoothMs ?: 0) > MINUTE) add("Scansioni Bluetooth prolungate. Prova a sospendere la ricerca di dispositivi.")
        if ((user.mobileBytes ?: 0) > 10_000_000L) add("Traffico mobile sopra 10 MB. Confronta intervalli con segnale e utilizzo simili.")
        if ((user.cpuMs ?: 0) > duration / 8) add("Tempo CPU elevato. Acquisisci una traccia per identificare i thread attivi.")
    }
    Panel {
        Subheading("Indizi da verificare")
        if (hints.isEmpty()) Txt("Nessuna attività spicca tra i contatori disponibili. Un dato assente non esclude un problema.", 14, color = c.muted)
        hints.forEach { text ->
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Glyph(G.Search, 18, c.brand)
                Txt(text, 14)
            }
        }
        if (hints.isNotEmpty()) Txt("Sono ipotesi basate sui contatori. Una prova A/B aiuta a stimare l’effetto.", 13, color = c.muted)
        Primary("Apri prove A/B", G.Lab, subtle = true) { nav.go(Page.LAB) }
    }
    Panel {
        Subheading("Attività registrate")
        PairLine("Tempo CPU", duration(user.cpuMs))
        PairLine("Primo piano", duration(user.foregroundMs))
        PairLine("Wakelock parziali", duration(user.awakeMs))
        PairLine("Allarmi di risveglio", user.alarms?.toString() ?: "—")
        PairLine("Job eseguiti", user.jobs?.toString() ?: "—")
        PairLine("Tempo nei job", duration(user.jobMs))
        PairLine("GPS", duration(user.gpsMs))
        PairLine("Scansioni Bluetooth", duration(user.bluetoothMs))
        PairLine("Traffico Wi-Fi", bytes(user.wifiBytes))
        PairLine("Traffico mobile", bytes(user.mobileBytes))
        Txt("I contatori possono sovrapporsi o coprire solo parte del periodo. Il trattino indica un dato assente.", 13, color = c.muted)
    }
    Panel {
        Subheading("CPU per processo")
        if (user.processes.isEmpty()) Txt("Il sistema non ha fornito tempi CPU separati in questa lettura.", 14, color = c.muted)
        var limit by rememberSaveable { mutableIntStateOf(8) }
        user.processes.take(limit).forEach { p -> PairLine(p.name, duration(p.cpuMs)) }
        if (limit < user.processes.size) LinkButton("Mostra altri processi", { limit += 15 })
        Primary("Apri tracce CPU", G.Cpu, subtle = true) { nav.go(Page.TRACES) }
    }
    val selectedRange = ranking.range
    val linked = s.data.traces.mapNotNull { trace ->
        val whenCaptured = trace.capturedRange ?: return@mapNotNull null
        if (selectedRange == null || whenCaptured !in selectedRange || trace.origin != ranking.origin)
            return@mapNotNull null
        if (!ranking.cumulative && periods.none { whenCaptured in it.range }) return@mapNotNull null
        val threads = trace.threads.filter { it.uid == user.uid }
        if (threads.isEmpty()) return@mapNotNull null
        trace to threads
    }
    if (linked.isNotEmpty()) Panel {
        Subheading("Thread nelle tracce")
        Txt("Solo tracce della stessa fonte comprese nel periodo. La CPU osservata è un indizio, non una quota dei mAh.", 13, color = c.muted)
        var limit by rememberSaveable { mutableIntStateOf(4) }
        linked.take(limit).forEach { (trace, threads) ->
            ActionLine(G.Cpu, time(trace.captureStartEpochMs!!, "d MMM · HH:mm:ss"),
                "CPU ${fmt(threads.sumOf { it.cpuNs } / 1e6, 1, " ms")} · ${threads.first().thread}",
                onClick = { nav.inspectTrace(trace.time) })
        }
        if (limit < linked.size) LinkButton("Mostra altre tracce", { limit += 5 })
    }
    if (user.packages.isNotEmpty()) Panel {
        Subheading("Pacchetti")
        user.packages.forEach { Txt(it, 14, color = c.muted) }
        if (user.version != null) PairLine("Codice versione", user.version.orEmpty())
    }
}

@Composable
private fun UserPeriods(periods: List<Frame>) {
    val rates = remember(periods) { periods.asReversed().mapNotNull { frame ->
        frame.rate(frame.consumers.single())?.let { frame to it }
    } }
    if (rates.size < 2) return
    val peak = rates.maxOf { it.second }
    var limit by rememberSaveable { mutableIntStateOf(5) }
    Panel {
        Subheading("Andamento della stima")
        Txt("mAh per ora a batteria negli intervalli completi, dal più recente. Le condizioni possono variare.", 13, color = c.muted)
        rates.take(limit).forEach { (frame, rate) ->
            Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                PairLine(time(frame.range.start, "d MMM · HH:mm"), fmt(rate, 2, " mAh/h"))
                if (peak > 0) Meter(rate / peak, c.blue)
                val version = frame.consumers.single().version?.let { " · versione $it" }.orEmpty()
                Txt("${duration(frame.batteryMs)} a batteria$version", 12, color = c.muted)
            }
        }
        if (limit < rates.size) LinkButton("Mostra altri intervalli", { limit += 8 })
    }
}

@Composable
fun Traces(s: Dashboard, initial: Long?) {
    val nav = actions
    var selected by rememberSaveable(initial) { mutableStateOf(initial) }
    val active = s.data.traces.firstOrNull { it.time == selected } ?: s.data.traces.firstOrNull()
    if (!s.demo) Panel {
        ActionLine(G.Cpu, "Cattura di 10 secondi", "Registra scheduling, frequenze e contatori hardware disponibili. Usa Perfetto solo quando serve.")
        if (s.bridge == BridgeState.AVAILABLE) {
            Primary("Avvia con Shizuku", G.Play) {
                selected = null
                nav.model.trace()
            }
        } else Primary("Configura Shizuku", G.Settings, subtle = true) { nav.go(Page.SOURCES) }
        Primary("Importa traccia Perfetto", G.Import, subtle = true) {
            selected = null
            nav.pick(true)
        }
    }
    if (active == null) {
        Note("Nessuna traccia", "Importa un file Perfetto binario non compresso fino a 32 MiB con eventi sched_switch. Sonda conserva solo il riepilogo.")
        return
    }
    if (s.data.traceCount > s.data.traces.size) {
        Txt("Qui trovi ${s.data.traces.size} tracce su ${s.data.traceCount}. Il periodo scelto in Analisi ha la precedenza. SQLite contiene tutte le tracce salvate.", 13, color = c.muted)
    }
    if (s.data.traces.size > 1) {
        Options(s.data.traces.map { time(it.captureStartEpochMs ?: it.time, "d MMM · HH:mm:ss") }, s.data.traces.indexOf(active)) {
            selected = s.data.traces[it].time
        }
    }
    Panel {
        Subheading(active.origin.label())
        val coverage = active.capturedRange
        if (coverage != null) {
            PairLine("Inizio", time(coverage.start, "d MMM · HH:mm:ss.SSS"))
            PairLine("Fine", time(coverage.end, "d MMM · HH:mm:ss.SSS"))
        } else {
            PairLine(if (active.origin == Origin.ADB) "Importazione" else "Richiesta", time(active.time, "d MMM · HH:mm:ss"))
            Txt("Orario esatto della traccia non ricostruibile.", 13, color = c.muted)
        }
        PairLine("Durata osservata", if (active.durationNs > 0) fmt(active.durationNs / 1e9, 2, " s") else "—")
        PairLine("Tempo CPU totale", fmt(active.cpuNs / 1e9, 2, " s"))
        PairLine("Core osservati", active.cpuCount.toString())
        if (!active.incomplete && active.cpuCount > 0 && active.durationNs > 0) {
            val load = 100.0 * active.cpuNs / active.durationNs / active.cpuCount
            if (load in 0.0..100.0) PairLine("Utilizzo medio osservato", fmt(load, 1, "%"))
        }
        PairLine("Cambi di thread", active.switches.toString())
        if (active.minKhz != null) PairLine("Frequenze osservate",
            fmt(active.minKhz?.div(1000.0), 0) + " – " + fmt(active.maxKhz?.div(1000.0), 0, " MHz"))
        Txt("Il tempo CPU somma i core attivi e può superare la durata della traccia. Gli intervalli aperti e i periodi inattivi sono esclusi.", 13, color = c.muted)
    }
    if (active.incomplete) Note("Traccia parziale", "Perfetto segnala eventi persi o discontinuità. I tempi osservati possono essere sottostimati.", true)
    if (active.threads.isNotEmpty()) ThreadList(active)
    Panel {
        Subheading("Energia dei componenti")
        if (active.rails.isEmpty()) Txt("Nessun contatore hardware utilizzabile in questa traccia. Dipende dal dispositivo e dalla configurazione.", 14, color = c.muted)
        active.rails.forEach { PairLine(it.name, fmt(it.energyUws / 1e6, 3, " J")) }
        if (active.rails.isNotEmpty()) Txt("Variazioni dei contatori hardware in joule. I componenti possono sovrapporsi e non sono attribuibili a un singolo thread.", 13, color = c.muted)
    }
}

@Composable
private fun ThreadList(trace: TraceSummary) {
    var mode by rememberSaveable { mutableIntStateOf(0) }
    var limit by rememberSaveable(trace.time, mode) { mutableIntStateOf(8) }
    var query by rememberSaveable(trace.time) { mutableStateOf("") }
    val all = remember(trace, mode) {
        if (mode == 0) trace.threads.groupBy { it.pid ?: -it.tid }.values.map { group ->
            val row = group.first()
            val id = row.pid?.let { "PID $it" } ?: "TID ${row.tid} · PID sconosciuto"
            Triple(row.process ?: row.thread, id + row.uid?.let { " · UID $it" }.orEmpty(), group.sumOf { it.cpuNs })
        }.sortedByDescending { it.third } else trace.threads.map {
            val id = "TID ${it.tid}" + it.pid?.let { pid -> " · PID $pid" }.orEmpty() +
                it.uid?.let { uid -> " · UID $uid" }.orEmpty()
            Triple(it.thread, "$id · ${it.process ?: "Processo ignoto"}", it.cpuNs)
        }
    }
    val parts = remember(all, query) {
        val term = query.trim()
        if (term.isEmpty()) all else all.filter { it.first.contains(term, true) || it.second.contains(term, true) }
    }
    Panel {
        Choose(listOf("Processi", "Thread"), mode) { mode = it }
        Txt("Quota del tempo CPU osservato · ${trace.threads.size} thread", 13, color = c.muted)
        if (all.size > 6 || query.isNotEmpty()) OutlinedTextField(
            query, { query = it.take(100); limit = 8 }, Modifier.fillMaxWidth(),
            placeholder = { Text("Cerca nome, UID, PID o TID") }, singleLine = true,
            leadingIcon = { Glyph(G.Search, 19, c.muted) },
            trailingIcon = if (query.isBlank()) null else {
                { IconButton(onClick = { query = "" }) { Glyph(G.Close, 18, c.muted, "Svuota ricerca") } }
            },
        )
        if (parts.isEmpty()) Txt("Nessuna corrispondenza.", 14, color = c.muted)
        parts.take(limit).forEach { (name, id, ns) ->
            Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                    Txt(name, 14, FontWeight.Bold, modifier = Modifier.weight(1f), lines = 2)
                    Txt(fmt(ns / 1e6, 1, " ms"), 13, FontWeight.Medium)
                }
                Txt(id, 12, color = c.muted)
                Meter(ns.toDouble() / trace.cpuNs.coerceAtLeast(1))
            }
        }
        val unassigned = trace.cpuNs - all.sumOf { it.third }
        if (unassigned > 0) PairLine("Altri thread", fmt(unassigned / 1e6, 1, " ms"))
        if (limit < parts.size) LinkButton("Mostra altri", { limit += 15 })
    }
}
