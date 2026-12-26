package io.github.gernalix.sonda.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.IconButton
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.gernalix.sonda.core.*
import kotlin.math.*

private enum class Metric(val label: String, val unit: String, val digits: Int) {
    LEVEL("Livello", "%", 0), CURRENT("Corrente", " mA", 0), TEMP("Temperatura", " °C", 1),
    CHARGE("Carica", " mAh", 1), VOLTS("Tensione", " V", 2);

    fun read(s: Sample) = when (this) {
        LEVEL -> s.level?.toDouble()
        CURRENT -> s.currentUa?.div(1000.0)
        TEMP -> s.tempDeciC?.div(10.0)
        CHARGE -> s.chargeUah?.div(1000.0)
        VOLTS -> s.voltageMv?.div(1000.0)
    }
}

@Composable
fun ChargeRing(level: Int?, diameter: Int = 102) {
    Box(Modifier.size(diameter.dp), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val stroke = size.minDimension * .078f
            val radius = (size.minDimension - stroke) / 2
            val start = Offset(stroke / 2, stroke / 2)
            val bounds = Size(radius * 2, radius * 2)
            drawArc(Color(0xFF365B5B), 130f, 280f, false, start, bounds, style = Stroke(stroke, cap = StrokeCap.Round))
            val progress = (level ?: 0) / 100f
            if (progress > .001f) drawArc(
                mint, 130f, progress * 280f, false, start, bounds, style = Stroke(stroke, cap = StrokeCap.Round)
            )
            for (i in 0..24) {
                val angle = (130 + i * (280.0 / 24)) * PI / 180
                val unit = Offset(cos(angle).toFloat(), sin(angle).toFloat())
                drawLine(if (i / 24f <= progress) mint.copy(alpha = .8f) else pale.copy(alpha = .35f),
                    center + unit * (radius * .72f), center + unit * (radius * .81f), 1.1.dp.toPx(), StrokeCap.Round)
            }
        }
        Glyph(G.Zap, (diameter * .35).toInt(), mint, weight = 1.7f)
    }
}

@Composable
fun Timeline(
    series: Discharge, range: TimeRange, expanded: Boolean, initialMetric: Int = 0,
    activity: @Composable (Sample) -> Unit = {},
) {
    var metricIndex by rememberSaveable { mutableIntStateOf(initialMetric) }
    val metric = Metric.entries[metricIndex]
    if (expanded) Options(Metric.entries.map { it.label }, metricIndex) { metricIndex = it }
    val data = series.samples
    if (data.isEmpty()) {
        Txt("Nessuna lettura nell’intervallo. Seleziona un altro periodo o registra un campione.", 14, color = c.muted)
        return
    }
    var cursorState by rememberSaveable(data.first().time, data.last().time, data.size) {
        mutableIntStateOf(data.lastIndex)
    }
    val cursor = cursorState.coerceIn(data.indices)
    val selected = data[cursor]
    val values = remember(data, metric) { data.map { metric.read(it) } }
    val points = remember(values) { values.filterNotNull() }
    if (points.isEmpty()) {
        Txt("Nessun valore di ${metric.label.lowercase()} disponibile in questo periodo.", 14, color = c.muted)
        return
    }
    val minStep = when (metric) {
        Metric.LEVEL -> 10.0
        Metric.CURRENT -> 100.0
        Metric.TEMP -> 2.0
        Metric.CHARGE -> 100.0
        Metric.VOLTS -> .2
    }
    val lo = (points.min() / minStep).let { floor(it) * minStep }
    val hi = (points.max() / minStep).let { ceil(it) * minStep }
    val low = if (hi == lo && lo > 0) lo - minStep else lo
    val high = max(hi, low + minStep)
    val color = when (metric) {
        Metric.CURRENT, Metric.VOLTS -> c.blue
        Metric.TEMP -> c.orange
        else -> c.brand
    }
    val line = c.line
    val surface = c.surface
    val value = fmt(values[cursor], metric.digits, metric.unit)
    val label = time(selected.time, if (expanded) "d MMM · HH:mm:ss" else "HH:mm")
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        if (expanded) IconButton(onClick = { cursorState = cursor - 1 }, enabled = cursor > 0) {
            Glyph(G.Back, 18, if (cursor > 0) c.brand else c.line, "Lettura precedente")
        }
        Column(Modifier.weight(1f)) {
            Txt(value, if (expanded) 24 else 20, FontWeight.Bold, color, tracking = -0.5)
            if (expanded) Txt(label, 13, color = c.muted)
        }
        if (expanded) {
            Txt("${cursor + 1} / ${data.size}", 12, color = c.muted)
            IconButton(onClick = { cursorState = cursor + 1 }, enabled = cursor < data.lastIndex) {
                Glyph(G.Arrow, 18, if (cursor < data.lastIndex) c.brand else c.line, "Lettura successiva")
            }
        } else Txt(label, 14, color = c.muted)
    }
    val height = if (expanded) 168 else 112
    fun select(x: Float, width: Int) {
        if (width <= 0) return
        val timestamp = range.start + (range.length * (x / width).coerceIn(0f, 1f).toDouble()).roundToLong()
        val found = data.binarySearchBy(timestamp) { it.time }
        cursorState = if (found >= 0) found else {
            val next = (-found - 1).coerceIn(data.indices)
            val prev = (next - 1).coerceAtLeast(0)
            if (abs(data[prev].time - timestamp) < abs(data[next].time - timestamp)) prev else next
        }
    }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Canvas(Modifier.weight(1f).height(height.dp)
                .semantics { contentDescription = "${metric.label}, $label, $value. ${data.size} letture." }
                .pointerInput(data, range) { detectTapGestures { select(it.x, size.width) } }
                .pointerInput(data, range) {
                    detectHorizontalDragGestures(onDragStart = { select(it.x, size.width) }) { change, _ ->
                        select(change.position.x, size.width)
                    }
                }) {
                val inset = 7.dp.toPx()
                val h = size.height - 2 * inset
                val w = size.width
                val bottom = h + inset
                fun x(i: Int) = (w * ((data[i].time - range.start).toDouble() / max(1L, range.length))).toFloat().coerceIn(0f, w)
                fun y(n: Double) = (inset + h * ((high - n) / (high - low))).toFloat()
                for (i in 0..2) {
                    val yy = inset + h * i / 2
                    drawLine(line, Offset(0f, yy), Offset(w, yy), 1.dp.toPx(),
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(9f, 9f)))
                }
                var path = Path()
                var start = -1
                val fill = Brush.verticalGradient(listOf(color.copy(alpha = .20f), color.copy(alpha = .01f)))
                fun finish(end: Int) {
                    if (start < 0 || end < start) return
                    if (start == end) {
                        drawCircle(color, 2.5.dp.toPx(), Offset(x(end), y(values[end]!!)))
                    } else {
                        drawPath(path, color, style = Stroke(2.4.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
                        path.lineTo(x(end), bottom)
                        path.lineTo(x(start), bottom)
                        path.close()
                        drawPath(path, fill)
                    }
                    path = Path()
                    start = -1
                }
                for (i in data.indices) {
                    val n = values[i]
                    if (n == null || i > 0 && when (series.segments[i - 1].gap) {
                            Gap.LONG, Gap.REBOOT, Gap.CLOCK -> true
                            else -> false
                        }) {
                        finish(i - 1)
                    }
                    if (n == null) continue
                    if (start == -1) {
                        path.moveTo(x(i), y(n))
                        start = i
                    } else path.lineTo(x(i), y(n))
                }
                finish(data.lastIndex)
                val xx = x(cursor)
                drawLine(color.copy(alpha = .48f), Offset(xx, inset), Offset(xx, bottom), 1.dp.toPx())
                values[cursor]?.let {
                    val p = Offset(xx, y(it))
                    drawCircle(color.copy(alpha = .14f), 9.dp.toPx(), p)
                    drawCircle(surface, 6.dp.toPx(), p)
                    drawCircle(color, 4.dp.toPx(), p)
                }
            }
            Column(Modifier.height(height.dp), verticalArrangement = Arrangement.SpaceBetween,
                horizontalAlignment = Alignment.End) {
                listOf(high, (high + low) * .5, low).forEach {
                    Txt(fmt(it, if (metric == Metric.VOLTS) 1 else 0, if (metric == Metric.LEVEL) "%" else ""), 11, color = c.muted)
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(end = 33.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            val pattern = if (range.length > DAY) "d MMM" else "HH:mm"
            listOf(range.start, range.start + range.length / 2, range.end).forEach {
                Txt(time(it, pattern), 11, color = c.muted)
            }
        }
    }
    if (expanded) {
        Line()
        PairLine("Batteria", selected.status() + " · " + (selected.level?.let { "$it%" } ?: "—"))
        PairLine("Corrente · tensione", fmt(selected.currentUa?.div(1000.0), 0, " mA") +
            " · " + fmt(selected.voltageMv?.div(1000.0), 2, " V"))
        PairLine("Schermo", if (selected.screen) "Acceso" else "Spento")
        PairLine("Rete", selected.link.label())
        PairLine("Segnale mobile · Wi-Fi", "${selected.cellSignal?.let { "$it/4" } ?: "—"} · ${selected.wifiSignal?.let { "$it/4" } ?: "—"}")
        PairLine("Temperatura", fmt(selected.tempDeciC?.div(10.0), 1, " °C"))
        PairLine("Carica residua", fmt(selected.chargeUah?.div(1000.0), 1, " mAh"))
        PairLine("Luminosità impostata", selected.brightness?.let { "$it%" } ?: "—")
        PairLine("Posizione abilitata", selected.locationEnabled.yes())
        PairLine("Risparmio · Doze", "${selected.saver.yes()} · ${selected.idle.yes()}")
        PairLine("Contesto", when (selected.place) {
            Place.HOME -> "Casa"
            Place.AWAY -> "Fuori casa"
            Place.UNSET -> "Senza etichetta"
        } + if (selected.night) " · notte" else " · giorno")
        if (selected.os.isNotBlank()) PairLine("Android", selected.os)
        series.segments.getOrNull(cursor - 1)?.let { segment ->
            if (segment.sleepMs != null) PairLine("Deep sleep dal campione precedente", duration(segment.sleepMs))
        }
        activity(selected)
    }
}

@Composable
fun Meter(fraction: Double, color: Color = c.brand) {
    val progress = fraction.coerceIn(0.0, 1.0).toFloat()
    Box(Modifier.fillMaxWidth().height(6.dp).background(c.soft, CircleShape)
        .semantics { progressBarRangeInfo = ProgressBarRangeInfo(progress, 0f..1f) }) {
        Box(Modifier.fillMaxWidth(progress).fillMaxHeight().background(color, CircleShape))
    }
}
