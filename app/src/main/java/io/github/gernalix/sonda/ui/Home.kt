package io.github.gernalix.sonda.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.gernalix.sonda.Dashboard
import io.github.gernalix.sonda.Window
import io.github.gernalix.sonda.core.*

@Composable
fun Home(s: Dashboard) {
    val nav = actions
    val current = s.now
    BatteryHero(current)
    val d = s.discharge
    val active = s.data.active
    if (active != null) {
        Panel(background = c.tint, padding = 15, action = { nav.go(Page.LAB) }) {
            ActionLine(G.Lab, "Sessione ${active.variant} in corso",
                "Avviata alle ${time(active.start.time)} · Vai alle prove")
        }
    }
    when {
        !s.prefs.recording && active == null -> {
            Panel(gap = 12) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Badge(G.Trends)
                    Txt(if (s.data.sampleCount == 0L) "Scopri come si scarica" else "Monitoraggio in pausa",
                        18, FontWeight.Bold, tracking = -0.4)
                }
                Txt("Sonda registra una lettura ogni ${s.prefs.minutes} minuti circa. Lo storico resta sul telefono.",
                    15, color = c.muted)
                Primary(if (s.data.sampleCount == 0L) "Avvia monitoraggio" else "Riprendi monitoraggio", G.Play) {
                    nav.model.configure(s.prefs.copy(recording = true))
                }
                if (s.data.sampleCount == 0L) {
                    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                        LinkButton("Esplora con dati di esempio", { nav.preview(true) })
                    }
                }
            }
        }
        d.samples.size < 2 && s.window.fixed != null -> {
            Panel {
                ActionLine(G.Calendar, if (d.samples.isEmpty()) "Periodo senza letture" else "Una lettura nel periodo",
                    span(s.range), onClick = { nav.showAnalysis(1) })
                Primary("Torna alle ultime 24 ore", G.Clock, subtle = true) {
                    nav.model.select(Window())
                }
            }
        }
        d.samples.size < 2 -> {
            Panel {
                ActionLine(G.Clock, if (s.data.sampleCount == 1L) "Prima lettura registrata" else "In attesa di nuove letture",
                    "Il grafico si formerà con le prossime letture.")
                Line()
                PairLine("Ultimo campione", s.data.samples.lastOrNull()?.let { time(it.time, "d MMM · HH:mm:ss") } ?: "—")
                PairLine("Intervallo indicativo", "${if (active != null) 15 else s.prefs.minutes} min")
                Primary("Registra ora", G.Plus, subtle = true, onClick = nav.model::record)
            }
        }
    }
    if (d.samples.size >= 2) {
        Panel(gap = 9) {
            Subheading("Andamento", "Analizza") { nav.showAnalysis(1) }
            Txt(span(s.range), 13, color = c.muted)
            Timeline(d, s.range, expanded = false)
            Spacer(Modifier.height(2.dp))
            Line()
            Row(Modifier.fillMaxWidth().padding(top = 5.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Stat("Scarica media", fmt(d.mahPerHour, 1, " mAh/h"), Modifier.weight(1f))
                Stat("Calo orario", fmt(d.pointsPerHour, 1, "%/h"), Modifier.weight(1f))
                Stat("Deep sleep", percent(d.sleepPercent), Modifier.weight(1f))
            }
        }
    }
    val rank = s.bestRank ?: s.lastCycle
    val regression = rank?.rows?.filter { rank.changes[it.identity]?.unusual == true }
        ?.maxByOrNull { rank.changes.getValue(it.identity).difference }
    if (regression != null) {
        val delta = rank.changes.getValue(regression.identity)
        Panel(background = c.amber, action = { nav.detail(regression, rank) }) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                Glyph(G.Alert, 20, c.orange)
                Txt("Aumento da verificare", 15, FontWeight.Bold, c.orange, Modifier.weight(1f))
                Glyph(G.Arrow, 18, c.orange)
            }
            Txt("${s.label(regression)} · ${signed(delta.difference, 1, " mAh/h")}", 20, FontWeight.Bold)
            Txt("Ultimo intervallo rispetto alla mediana di ${delta.count} periodi simili. Tocca per vedere gli indizi.",
                14, color = c.muted)
        }
    } else if (s.anomaly?.unusual == true) {
        Note("Scarica superiore al solito", "${signed(s.anomaly.difference, 1, " mAh/h")} rispetto a ${s.anomaly.count} periodi comparabili. Verifica le attività concomitanti.", true)
    }
    if (rank != null && rank.rows.isNotEmpty()) {
        Panel(gap = 12) {
            Subheading("Consumi stimati", "Tutti") { nav.showAnalysis(0) }
            Txt(if (rank.cumulative) "Ultimo ciclo Android · ${duration(rank.duration)} a batteria"
                else "${rank.frames} intervalli · ${duration(rank.duration)} a batteria", 13, color = c.muted)
            rank.rows.take(3).forEachIndexed { index, user -> ConsumerRow(s, rank, user, index) }
        }
    } else {
        Panel(gap = 10) {
            ActionLine(G.Cpu, "Quali app consumano?", "Attiva la lettura per UID con Shizuku o importa un report ADB.",
                onClick = { nav.go(Page.SOURCES) })
        }
    }
    Panel {
        Subheading("Sul dispositivo")
        PairLine("Connessione", current.link.label())
        PairLine("Segnale mobile", current.cellSignal?.let { "$it/4" } ?: "—")
        PairLine("Schermo", if (current.screen) "Acceso" else "Spento")
        PairLine("Risparmio energetico", current.saver.yes())
        PairLine("Carica residua", fmt(current.chargeUah?.div(1000.0), 0, " mAh"))
        if (!s.demo && (d.samples.size >= 2 || s.window.fixed != null || (!s.prefs.recording && active == null)))
            Primary("Salva una lettura", G.Plus, subtle = true, onClick = nav.model::record)
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
        LinkButton("Come leggere i dati", { nav.go(Page.GUIDE) })
    }
}

@Composable
private fun BatteryHero(sample: Sample) {
    val light = Color(0xFFEEFFF7)
    BoxWithConstraints(Modifier.fillMaxWidth().clip(RoundedCornerShape(28.dp))
        .background(Brush.linearGradient(listOf(Color(0xFF0B3034), Color(0xFF134744))))
        .padding(horizontal = 21.dp, vertical = 21.dp)) {
        val small = maxWidth < 292.dp
        Column(verticalArrangement = Arrangement.spacedBy(15.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                        Box(Modifier.size(7.dp).background(mint, CircleShape))
                        Txt(sample.status(), 14, FontWeight.Medium, pale)
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Txt(sample.level?.toString() ?: "—", if (small) 55 else 66,
                            FontWeight.SemiBold, light, tracking = -2.5)
                        if (sample.level != null) {
                            Txt("%", if (small) 25 else 32, FontWeight.Medium, mint,
                                Modifier.padding(start = 4.dp, top = 17.dp), tracking = -1.0)
                        }
                    }
                    Txt("Ore ${time(sample.time, "HH:mm:ss")}", 12, color = pale)
                }
                ChargeRing(sample.level, if (small) 82 else 111)
            }
            HorizontalDivider(color = Color.White.copy(alpha = .16f))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                HeroStat(G.Pulse, "Corrente", fmt(sample.currentUa?.div(1000.0), 0, " mA"), Modifier.weight(1.05f), small)
                HeroStat(G.Zap, "Tensione", fmt(sample.voltageMv?.div(1000.0), 2, " V"), Modifier.weight(.96f), small)
                HeroStat(G.Temp, "Temp.", fmt(sample.tempDeciC?.div(10.0), 1, " °C"), Modifier.weight(.99f), small)
            }
        }
    }
}

@Composable
private fun HeroStat(glyph: G, name: String, value: String, modifier: Modifier, compact: Boolean) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
            if (!compact) Glyph(glyph, 15, mint)
            Txt(name, 12, FontWeight.Normal, pale)
        }
        Txt(value, if (compact) 14 else 16, FontWeight.SemiBold, Color.White, tracking = -0.2)
    }
}

@Composable
fun Stat(name: String, value: String, modifier: Modifier = Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Txt(name, 12, color = c.muted)
        Txt(value, 15, FontWeight.Bold, tracking = -0.25)
    }
}

@Composable
fun ConsumerRow(s: Dashboard, summary: Ranking, user: Consumer, index: Int) {
    val nav = actions
    val name = s.label(user)
    val peak = summary.rows.firstNotNullOfOrNull { it.mah } ?: 0.0
    val unusual = summary.changes[user.identity]?.unusual == true
    val color = if (unusual) c.orange else if (index % 2 == 0) c.brand else c.blue
    Row(Modifier.fillMaxWidth().heightIn(min = 60.dp).clip(RoundedCornerShape(10.dp))
        .clickable(role = Role.Button) { nav.detail(user, summary) }.padding(vertical = 5.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(39.dp).background(if (unusual) c.amber else if (index % 2 == 0) c.tint else c.ice,
            RoundedCornerShape(13.dp)), contentAlignment = Alignment.Center) {
            if (user.system || name.startsWith("UID ")) Glyph(G.Cpu, 20, color)
            else Txt(name.substringAfterLast('.').take(1).uppercase(), 18, FontWeight.Bold, color)
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Txt(name, 14, FontWeight.SemiBold, modifier = Modifier.weight(1f), lines = 1)
                if (unusual) Glyph(G.Alert, 15, c.orange, "Valore anomalo")
                Txt(fmt(user.mah, 1, " mAh"), 13, FontWeight.SemiBold)
            }
            if (peak > 0 && user.mah != null) Meter((user.mah ?: 0.0) / peak, color)
            else Txt("CPU ${duration(user.cpuMs)}", 12, color = c.muted)
        }
        Glyph(G.Arrow, 16, c.muted)
    }
}
