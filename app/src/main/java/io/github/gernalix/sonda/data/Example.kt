package io.github.gernalix.sonda.data

import io.github.gernalix.sonda.core.*
import kotlin.math.roundToInt
import kotlin.math.sin

/** Deterministic, in-memory examples. Never written to the user's database or an export. */
object Example {
    val labels = mapOf(
        "org.example.maps" to "Mappe",
        "org.example.notes" to "Note",
        "org.example.audio" to "Musica",
        "org.example.camera" to "Fotocamera",
        "org.example.mail" to "Posta",
        "org.example.reader" to "Lettore",
    )
    val foreground = labels.keys.mapIndexed { i, name -> Foreground(name, (67 - 11 * i) * MINUTE) }

    fun create(now: Long): ArchiveData {
        val samples = (0..96).map { i ->
            val t = i / 4.0
            val level = (if (t <= 4) 50 - 2 * t else if (t <= 7) 42 + (t - 4) * 18
                else 96 - (t - 7) * 1.15 - (t - 12).coerceIn(0.0, 3.0) * 2.0 -
                    (t - 19).coerceIn(0.0, 1.5) * 2.0)
            val powered = i in 17..27
            val screen = i in 48..60 || i in 76..82 || i == 96
            Sample(
                now - (96 - i) * 15 * MINUTE, (200 + i) * 15 * MINUTE,
                HOUR + i * 4 * MINUTE + i.coerceAtMost(60) * MINUTE, 6, level.roundToInt(),
                (level * 44_800).toLong(), when {
                    powered -> 880_000
                    i == 96 -> -286_000
                    else -> ((if (screen) -320_000 else -95_000) + sin(i * 2.1) * 24_000).toInt()
                },
                (3650 + level * 6.8).toInt(), 278 + (sin(i * .21) * 18).toInt() + if (screen) 19 else 0,
                powered, screen, if (i in 47..71) Link.CELL else Link.WIFI,
                if (i in 47..55) 1 else 3, if (i in 47..71) null else 4,
                52, true, place = if (i in 47..71) Place.AWAY else Place.HOME, night = i in 8..35,
                os = "16",
            )
        }
        val snapshots = (0..12).map { i ->
            val items = labels.keys.mapIndexed { index, pkg ->
                val factor = listOf(14.4, 8.6, 6.7, 4.0, 3.7, 1.8)[index]
                val load = factor * i + if (i == 12 && index == 1) 23.8 else 0.0
                val cpu = (load * 1880).toLong()
                Consumer(10101 + index, listOf(pkg), if (index == 1 && i >= 10) "42" else "41",
                    load, cpu, (load * if (index == 1) 9500 else 2300).toLong(),
                    i * (if (index == 1) 13L else 2L), i * (if (index == 1) 21L else 1L), i * 1400L,
                    (load * 30210).toLong(), (load * 283010).toLong(), if (index == 0) i * 475000L else 0,
                    if (index == 2) i * 12000L else null, i * (if (index == 0) 360000L else 60000L),
                    listOf(ProcessCpu(pkg, (cpu * .61).toLong()), ProcessCpu("$pkg:worker", (cpu * .39).toLong())))
            }
            Snapshot(now - 12 * HOUR, i * HOUR, i * HOUR, i * 42 * MINUTE,
                items, Origin.DEMO, "16", samples[88].context, 4480)
        }
        val trace = TraceSummary(
            now - 12 * MINUTE, Origin.DEMO, 10_000_000_000L,
            listOf(
                ThreadCpu(3022, 3020, "org.example.maps", "RenderThread", 3_120_000_000L, 10101),
                ThreadCpu(4311, 4300, "org.example.notes", "sync-worker", 1_894_000_000L, 10102),
                ThreadCpu(4300, 4300, "org.example.notes", "main", 650_000_000L, 10102),
                ThreadCpu(810, 810, "system_server", "system_server", 432_000_000L, 1000),
            ), 574000, 2850000, listOf(Rail("CPU", 4580000), Rail("DISPLAY", 1780000),
                Rail("WIFI", 980000)), false, 6_096_000_000L, 5883, 8,
            now - 12 * MINUTE, now - 12 * MINUTE + 10000,
        )
        val study = Study(now - 7 * DAY, "Sincronizzazione note", "Ogni 5 minuti", "Solo manuale", 60)
        val runs = (0..7).map { i ->
            val arm = if (i % 4 in listOf(0, 3)) Variant.A else Variant.B
            val delta = listOf(96, 63, 67, 94, 103, 65, 69, 98)[i]
            val start = samples[90].copy(time = now - (16 - i) * 4 * HOUR, elapsed = (10 + i * 4) * HOUR,
                uptime = (2 + i) * HOUR, chargeUah = 3800000, level = 85)
            Run(study.id, arm, start, start.copy(time = start.time + HOUR, elapsed = start.elapsed + HOUR,
                uptime = start.uptime + 10 * MINUTE, level = 85 - if (arm == Variant.A) 2 else 1,
                chargeUah = 3800000L - delta * 1000), true)
        }
        return ArchiveData(samples, snapshots, listOf(trace), listOf(study), runs,
            samples.size.toLong(), samples.first().time, snapshots.size.toLong(), 1)
    }
}
