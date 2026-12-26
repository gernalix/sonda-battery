package io.github.gernalix.sonda.ui

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.gernalix.sonda.Dashboard
import io.github.gernalix.sonda.Window
import io.github.gernalix.sonda.core.*
import java.util.Calendar

@Composable
fun Analysis(s: Dashboard, section: Int, selectSection: (Int) -> Unit) {
    val nav = actions
    val view = if (section >= 0) section else if (s.rankings.isEmpty()) 1 else 0
    var calendar by rememberSaveable { mutableStateOf(false) }
    val durations = listOf(3, 12, 24, 168, 720)
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f)) {
            Options(listOf("3 h", "12 h", "24 h", "7 g", "30 g"),
                if (s.window.fixed == null) durations.indexOf(s.window.hours) else -1) {
                nav.model.select(Window(durations[it]))
            }
        }
        IconButton(onClick = { calendar = true }) {
            Glyph(G.Calendar, 22, c.brand, "Intervallo personalizzato")
        }
    }
    if (calendar) DateRangeDialog(s.range, s.now.time, { calendar = false }) {
        calendar = false
        nav.model.select(Window(fixed = it))
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Txt(span(s.range), 14, FontWeight.Medium, c.muted, Modifier.weight(1f))
        if (s.window.fixed != null) LinkButton("Cambia", { calendar = true })
    }
    Choose(listOf("Consumi", "Cronologia", "Uso app"), view, selectSection)
    if (s.data.limitedHistory) Note("Analisi parziale",
        "Questa vista usa le letture più recenti. Riduci il periodo o esporta tutto in SQLite per consultare lo storico completo.", true)
    when (view) {
        0 -> UidList(s)
        1 -> History(s) {
            nav.model.select(Window(fixed = it))
            selectSection(0)
        }
        2 -> ForegroundList(s)
    }
    Panel(padding = 16) {
        ActionLine(G.Cpu, "Processi e thread", if (s.data.traces.isEmpty()) "Apri o acquisisci una traccia Perfetto"
            else "Tracce CPU salvate · ${s.data.traceCount}", onClick = { nav.go(Page.TRACES) })
    }
}

@Composable
private fun DateRangeDialog(range: TimeRange, now: Long, dismiss: () -> Unit, apply: (TimeRange) -> Unit) {
    val context = LocalContext.current
    var start by rememberSaveable { mutableLongStateOf(range.start) }
    var end by rememberSaveable { mutableLongStateOf(range.end) }
    fun pick(initial: Long, set: (Long) -> Unit) {
        val date = Calendar.getInstance().apply { timeInMillis = initial }
        DatePickerDialog(context, { _, year, month, day ->
            TimePickerDialog(context, { _, hour, minute ->
                date.set(year, month, day, hour, minute, 0)
                date.set(Calendar.MILLISECOND, 0)
                set(date.timeInMillis)
            }, date[Calendar.HOUR_OF_DAY], date[Calendar.MINUTE], true).show()
        }, date[Calendar.YEAR], date[Calendar.MONTH], date[Calendar.DAY_OF_MONTH]).apply {
            datePicker.maxDate = maxOf(now, range.end)
        }.show()
    }
    val invalid = when {
        start >= end -> "La fine deve seguire l’inizio."
        end > maxOf(now, range.end) -> "La fine è nel futuro."
        else -> null
    }
    AlertDialog(
        onDismissRequest = dismiss, title = { Txt("Scegli il periodo", 21, FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                ActionLine(G.Calendar, "Inizio", time(start, "d MMM yyyy · HH:mm"), onClick = { pick(start) { start = it } })
                ActionLine(G.Calendar, "Fine", time(end, "d MMM yyyy · HH:mm"), onClick = {
                    pick(end) { minute ->
                        val latest = maxOf(now, range.end)
                        end = if (minute <= latest) minOf(latest, minute + MINUTE - 1) else minute
                    }
                })
                if (invalid != null) Txt(invalid, 14, color = c.error)
            }
        },
        confirmButton = { TextButton({ apply(TimeRange(start, end)) }, enabled = invalid == null) { Text("Applica") } },
        dismissButton = { LinkButton("Annulla", dismiss) },
    )
}

@Composable
private fun History(s: Dashboard, inspect: (TimeRange) -> Unit) {
    val nav = actions
    val d = s.discharge
    Panel {
        Subheading("Cronologia")
        if (d.samples.size > 1) Timeline(d, s.range, expanded = true) { point ->
            val frames = remember(s.data.snapshots, s.range, point.time) {
                atReading(s.data.snapshots, s.range, point.time)
            }
            frames.forEach { frame ->
                ReportAtReading(s, frame, inspect)
            }
        }
        else {
            Txt(if (d.samples.isEmpty()) "Nessun campione nel periodo." else "È presente una sola lettura. Il grafico richiede almeno due campioni.", color = c.muted)
            if (!s.demo) Primary("Registra ora", G.Plus, subtle = true, onClick = nav.model::record)
        }
    }
    if (d.samples.size > 1) {
        Panel {
            Subheading("Tempo in scarica")
            PairLine("Copertura valida", duration(d.coveredMs))
            PairLine("Calo complessivo", d.totalPoints?.let { "$it punti" } ?: "—")
            PairLine("Calo medio", fmt(d.pointsPerHour, 2, "%/h"))
            PairLine("Carica consumata", fmt(d.totalMah, 1, " mAh"))
            PairLine("Media dal contatore", fmt(d.mahPerHour, 1, " mAh/h"))
            PairLine("Deep sleep", if (d.coveredMs > 0) "${duration(d.sleepMs)} · ${percent(d.sleepPercent)}" else "—")
            if (d.chargeMs != d.levelMs) PairLine("Copertura contatore", duration(d.chargeMs))
            Txt("${d.samples.size} letture · ${d.excluded} intervalli esclusi. Le medie richiedono almeno 5 minuti validi.", 13, color = c.muted)
            if (d.excluded > 0) {
                val reasons = d.segments.mapNotNull { it.gap }.groupingBy { it }.eachCount()
                reasons.forEach { (gap, n) ->
                    PairLine(when (gap) {
                        Gap.POWER -> "Alimentazione esterna"
                        Gap.REBOOT -> "Riavvio o contatori azzerati"
                        Gap.CLOCK -> "Cambio dell’ora"
                        Gap.MISSING -> "Dati incompleti"
                        Gap.LONG -> "Lacuna oltre 3 ore"
                        Gap.RISE -> "Carica aumentata"
                    }, n.toString())
                }
            }
        }
        if (s.anomaly != null) ComparisonCard(s.anomaly)
        else Note("Confronto con lo storico", "Per stimare il consumo abituale servono almeno cinque intervalli precedenti di 15 minuti o più in condizioni simili.", icon = G.Trends)
    }
    val traces = s.data.traces.filter { trace -> trace.capturedRange?.let { it in s.range } == true }
    if (traces.isNotEmpty()) Panel {
        Subheading("Tracce nel periodo")
        traces.forEach { trace ->
            ActionLine(G.Cpu, time(trace.captureStartEpochMs!!, "d MMM · HH:mm:ss"),
                "${trace.origin.label()} · ${fmt(trace.durationNs / 1e9, 1, " s")} · ${trace.switches} cambi di thread",
                onClick = { nav.inspectTrace(trace.time) })
        }
    }
}

@Composable
private fun ReportAtReading(s: Dashboard, frame: Frame, inspect: (TimeRange) -> Unit) {
    val top = remember(frame) {
        frame.consumers.filter { (it.mah ?: 0.0) > 0.0 || (it.cpuMs ?: 0L) > 0L }
            .sortedWith(compareByDescending<Consumer> { it.mah }.thenByDescending { it.cpuMs }).take(3)
    }
    if (top.isEmpty()) return
    Line()
    Subheading("Attività nel periodo")
    Txt("${frame.origin.label()} · ${span(frame.range)}", 13, FontWeight.Medium, c.brand)
    Txt("Totali fra i due report che comprendono questa lettura. I valori non sono istantanei.",
        13, color = c.muted)
    top.forEach { app ->
        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
            PairLine(s.label(app), fmt(app.mah, 2, " mAh"))
            val detail = buildList {
                app.cpuMs?.let { add("CPU ${duration(it)}") }
                app.awakeMs?.let { add("Wakelock ${duration(it)}") }
                app.gpsMs?.takeIf { it > 0 }?.let { add("GPS ${duration(it)}") }
                app.bluetoothMs?.takeIf { it > 0 }?.let { add("Bluetooth ${duration(it)}") }
                app.jobs?.takeIf { it > 0 }?.let { add("$it job") }
                app.alarms?.takeIf { it > 0 }?.let { add("$it allarmi") }
            }
            if (detail.isNotEmpty()) Txt(detail.joinToString(" · "), 12, color = c.muted)
        }
    }
    Primary("Analizza questo intervallo", G.Bars, subtle = true) { inspect(frame.range) }
}

@Composable
private fun UidList(s: Dashboard) {
    val nav = actions
    val sources = s.cycles.keys.toList()
    if (sources.isEmpty()) {
        Panel {
            Badge(G.Battery, size = 48)
            Txt("Consumi per app e UID", 20, FontWeight.Bold)
            Txt("Android riserva le stime in mAh alle statistiche di sistema. Acquisisci un report con Shizuku o importalo da ADB.", color = c.muted)
            Primary("Configura una fonte", G.Layers) { nav.go(Page.SOURCES) }
        }
        if (!s.demo) Primary("Vedi una classifica di esempio", G.Bars, subtle = true) { nav.preview(true) }
        return
    }
    var source by rememberSaveable(sources.joinToString()) { mutableStateOf(s.bestRank?.origin ?: s.lastCycle?.origin ?: sources.first()) }
    var whole by rememberSaveable(source, s.window) { mutableStateOf(s.rankings[source]?.rows?.isEmpty() != false) }
    var limit by rememberSaveable(source, whole) { mutableIntStateOf(12) }
    var query by rememberSaveable { mutableStateOf("") }
    if (sources.size > 1) Options(sources.map { it.label() }, sources.indexOf(source)) { source = sources[it] }
    val summary = (if (whole) s.cycles else s.rankings)[source] ?: return
    val counts = summary.rows
    val latest = s.data.snapshots.lastOrNull { it.origin == source }
    Panel {
        Subheading("Stime Android")
        Choose(listOf("Intervallo", "Ciclo Android"), if (whole) 1 else 0) { whole = it == 1 }
        val spanRange = summary.range
        if (spanRange != null) {
            Txt(span(spanRange), 14, FontWeight.Medium)
            Txt("${source.label()} · ${duration(summary.duration)} a batteria" +
                when {
                    whole -> " · dal reset delle statistiche"
                    summary.frames == 1 -> " · 1 intervallo completo"
                    else -> " · ${summary.frames} intervalli completi"
                }, 13, color = c.muted)
            if (whole) Txt("Il ciclo usa i totali dell’ultimo report disponibile. Può iniziare prima del periodo selezionato.", 13, color = c.muted)
            if (!s.demo && latest != null && latest.observedEpochMs == null)
                Txt("Ora del report ricostruita dall’inizio del ciclo Android. Un cambio dell’orologio può spostarla.", 13, color = c.orange)
            if (latest != null && latest.ignoredLines > 0) Txt("Report parziale · ${latest.ignoredLines} righe ignorate.", 13, color = c.orange)
        } else {
            Txt("Servono almeno due report dello stesso ciclo dentro questo intervallo. Puoi consultare l’intero ciclo con un solo report.", 14, color = c.muted)
            Primary("Vedi il ciclo Android", G.Battery, subtle = true) { whole = true }
        }
    }
    if (!whole && summary.changes.values.any { it.unusual }) {
        val flagged = counts.filter { summary.changes[it.identity]?.unusual == true }
            .sortedByDescending { summary.changes[it.identity]?.difference }
        if (flagged.isNotEmpty()) Panel(background = c.amber) {
            Txt("Aumenti da verificare", 17, FontWeight.Bold, c.orange)
            flagged.take(5).forEach { user ->
                val delta = summary.changes.getValue(user.identity)
                ActionLine(G.Trends, s.label(user), "${signed(delta.difference, 1, " mAh/h")} · ${delta.count} confronti",
                    onClick = { nav.detail(user, summary) })
            }
        }
    }
    if (counts.isNotEmpty()) {
        val filtered = counts.filter {
            query.isBlank() || s.label(it).contains(query.trim(), true) || it.uid.toString().contains(query.trim()) ||
                it.packages.any { p -> p.contains(query.trim(), true) }
        }
        Panel {
            Subheading("Classifica · ${counts.size} UID")
            Txt("Barre relative al primo UID. Il trattino indica un dato assente.", 13, color = c.muted)
            if (counts.size > 5 || query.isNotEmpty()) OutlinedTextField(
                query, { query = it.take(100); limit = 12 }, Modifier.fillMaxWidth(),
                placeholder = { Text("Cerca app, pacchetto o UID") }, singleLine = true,
                leadingIcon = { Glyph(G.Search, 19, c.muted) },
                trailingIcon = if (query.isBlank()) null else {
                    { IconButton(onClick = { query = "" }) { Glyph(G.Close, 18, c.muted, "Svuota ricerca") } }
                },
            )
            if (filtered.isEmpty()) Txt("Nessuna corrispondenza.", color = c.muted)
            filtered.take(limit).forEachIndexed { index, user -> ConsumerRow(s, summary, user, index) }
            if (filtered.size > limit) Primary("Mostra altri risultati", G.Down, subtle = true) { limit += 20 }
        }
    } else if (summary.frames > 0) Note("Nessun consumo leggibile", "I contatori sono fermi o non confrontabili. Riprova dopo un periodo a batteria.")
    if (!s.demo) Primary("Acquisisci o importa un report", G.Import, subtle = true) { nav.go(Page.SOURCES) }
}

@Composable
private fun ForegroundList(s: Dashboard) {
    val nav = actions
    var limit by rememberSaveable { mutableIntStateOf(10) }
    Panel {
        Subheading("Tempo in primo piano")
        Txt("Intervalli ricostruiti dagli eventi di utilizzo di Android. Il tempo visibile non misura il consumo energetico.", 14, color = c.muted)
        when {
            !s.permission -> Primary("Consenti accesso all’utilizzo", G.Phone, onClick = nav.usageSettings)
            s.foreground.isEmpty() -> Txt("Nessun evento disponibile. Android conserva una cronologia limitata.", color = c.muted)
            else -> {
                if (s.demo) Txt("Durate dimostrative.", 13, color = c.muted)
                s.foreground.take(limit).forEach { row ->
                    Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                        PairLine(s.labels[row.packageName] ?: row.packageName, duration(row.activeMs))
                        Meter(row.activeMs.toDouble() / s.foreground.first().activeMs.coerceAtLeast(1L), c.blue)
                    }
                }
                if (s.foreground.size > limit) LinkButton("Mostra altri", { limit += 15 })
            }
        }
    }
}

@Composable
fun ComparisonCard(change: Comparison) {
    Panel {
        Subheading(when (change.kind) {
            ChangeKind.ROUTINE -> "Confronto con lo storico"
            ChangeKind.APP_UPDATE -> "Cambio di versione dell’app"
            ChangeKind.OS_UPDATE -> "Cambio di versione Android"
        })
        if (change.kind != ChangeKind.ROUTINE) Txt("${change.before} → ${change.after}", 14, FontWeight.SemiBold)
        Tag(if (change.unusual) "Aumento insolito" else "Nessun aumento insolito",
            if (change.unusual) c.amber else c.tint, if (change.unusual) c.orange else c.brand)
        PairLine("Ultimo intervallo", fmt(change.observed, 1, " mAh/h"))
        PairLine("Mediana abituale", fmt(change.reference, 1, " mAh/h"))
        PairLine("Differenza", signed(change.difference, 1, " mAh/h"))
        if (change.percent != null) PairLine("Scostamento", signed(change.percent, 0, "%"))
        PairLine("Inizio intervallo", time(change.since, "d MMM · HH:mm"))
        change.intervalEnd?.let { PairLine("Fine intervallo", time(it, "d MMM · HH:mm")) }
        change.elevatedSince?.let { first ->
            if (change.elevatedIntervals > 1)
                Txt("Aumento osservato in ${change.elevatedIntervals} intervalli simili dal ${time(first, "d MMM · HH:mm")}. Gli intervalli non osservati restano incerti.",
                    14, FontWeight.Medium, c.orange)
            else Txt("Un solo intervallo sopra la soglia. Ripeti la misura prima di trarre conclusioni.",
                14, FontWeight.Medium, c.orange)
        }
        Txt("${change.count} intervalli precedenti confrontabili in 30 giorni. Deviazione mediana assoluta ${fmt(change.mad, 1)} mAh/h. " +
            if (!change.matchedContext) "Contesto parziale, confidenza bassa." else "Contesto simile agli estremi. La coincidenza non prova la causa.", 13, color = c.muted)
    }
}
