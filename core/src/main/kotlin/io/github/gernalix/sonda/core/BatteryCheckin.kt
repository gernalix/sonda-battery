package io.github.gernalix.sonda.core

import java.io.Reader

/**
 * Reads the current Android check-in format printed by "dumpsys batterystats -c --charged".
 * Intentionally ignores history strings, accounts, job names, wakelock tags and alarm labels.
 * Processes are evidence of CPU activity. Energy belongs to a UID only.
 */
object BatteryCheckin {
    private const val MAX_CHARS = 24 * 1024 * 1024
    private const val MAX_LINE = 64 * 1024
    private const val MAX_COUNTER = 1_000_000_000_000_000L
    private val packagePattern = Regex("[A-Za-z0-9_][A-Za-z0-9_.]{0,199}")
    private val recordKinds = setOf("pwi", "cpu", "awl", "wua", "jb", "nt", "sr", "blem", "fg", "pr")

    private class Row(val uid: Int) {
        var mah: Double? = null
        var cpu: Long? = null
        var awake: Long? = null
        var alarms: Long? = null
        var jobs: Long? = null
        var jobMs: Long? = null
        var mobile: Long? = null
        var wifi: Long? = null
        var gps: Long? = null
        var ble: Long? = null
        var foreground: Long? = null
        var system = uid % 100000 < 10000
        val processes = mutableMapOf<String, Long>()
        fun consumer(packages: List<String>) = Consumer(
            uid, packages, null, mah, cpu, awake, alarms, jobs, jobMs,
            mobile, wifi, gps, ble, foreground,
            processes.entries.sortedByDescending { it.value }.take(40).map { ProcessCpu(it.key, it.value) },
            system,
        )
    }

    private fun List<String>.counter(i: Int) =
        getOrNull(i)?.toLongOrNull()?.takeIf { it in 0..MAX_COUNTER }
    private fun List<String>.sumCounters(i: Int) =
        counter(i)?.let { a -> counter(i + 1)?.let { b -> a + b } }

    fun read(reader: Reader, origin: Origin = Origin.ADB): Snapshot {
        val packages = mutableMapOf<Int, MutableSet<String>>()
        val rows = mutableMapOf<Int, Row>()
        var start = 0L
        var observed: Long? = null
        var elapsed = -1L
        var onBattery = -1L
        var off: Long? = null
        var capacity: Int? = null
        var ignored = 0
        var os = ""
        var processCount = 0
        var packageCount = 0

        lines(reader) { line ->
            if (line.startsWith("# sonda_epoch_ms=")) {
                require(observed == null && elapsed < 0L) { "Ora di acquisizione duplicata o fuori posizione." }
                observed = line.substringAfter('=').toLongOrNull()?.takeIf { it in 946684800000L..4102444800000L }
                    ?: throw IllegalArgumentException("Ora di acquisizione non valida nel report.")
                return@lines
            }
            // History can be several MB. Do not retain, parse or log it.
            if (!line.startsWith("9,")) return@lines
            val header = line.split(',', limit = 5)
            if (header.size < 5) return@lines
            val uid = header[1].toIntOrNull()?.takeIf { it >= 0 } ?: return@lines
            val kind = header[3]
            val body = header[4]
            if (header[2] == "i" && kind == "uid") {
                val id = body.substringBefore(',').toIntOrNull() ?: return@lines
                val name = body.substringAfter(',', "")
                if (packagePattern.matches(name)) {
                    require(++packageCount <= 10_000) { "Troppi pacchetti nel file." }
                    packages.getOrPut(id) { sortedSetOf() }.add(name)
                }
                return@lines
            }
            if (header[2] == "i" && kind == "vers") {
                os = cleanLabel(body.split(',', limit = 5).getOrNull(3).orEmpty(), 64)
                return@lines
            }
            if (header[2] != "l") return@lines
            if (kind == "bt" && uid == 0) {
                val fields = body.split(',', limit = 15)
                require(elapsed == -1L) { "Importa un solo report alla volta." }
                start = fields.counter(5) ?: 0L
                elapsed = fields.counter(3) ?: -1L
                onBattery = fields.counter(1) ?: -1L
                off = fields.counter(6)?.takeIf { it <= onBattery }
                capacity = fields.getOrNull(8)?.toIntOrNull()?.takeIf { it in 100..100_000 }
                return@lines
            }
            if (kind !in recordKinds || (kind == "pwi" && !body.startsWith("uid,"))) return@lines
            val row = rows.getOrPut(uid) {
                require(rows.size < 4096) { "Troppi UID nel file." }
                Row(uid)
            }
            // Only the first field of a process or job can be quoted and contain commas.
            val fields = if ((kind == "jb" || kind == "pr") && body.startsWith('"')) {
                val split = body.lastIndexOf("\",")
                if (split <= 0) {
                    ignored++
                    return@lines
                }
                listOf(body.substring(1, split)) + body.substring(split + 2).split(',', limit = 12)
            } else body.split(',', limit = 12)
            when (kind) {
                "pwi" -> {
                    row.mah = fields.getOrNull(1)?.toDoubleOrNull()?.takeIf { it.isFinite() && it in 0.0..1e7 }
                    row.system = row.system || fields.getOrNull(2) == "1"
                    if (row.mah == null) ignored++
                }
                "cpu" -> row.cpu = fields.sumCounters(0) ?: run { ignored++; null }
                "awl" -> row.awake = fields.counter(0)
                "wua" -> fields.last().toLongOrNull()?.takeIf { it in 0..1_000_000_000 }?.let {
                    row.alarms = (row.alarms ?: 0) + it
                }
                "jb" -> {
                    val ms = fields.counter(1)?.takeIf { it < 1_000_000_000_000L }
                    val n = fields.counter(2)?.takeIf { it < 1_000_000_000L }
                    if (ms != null && n != null) {
                        row.jobs = (row.jobs ?: 0) + n
                        row.jobMs = (row.jobMs ?: 0) + ms
                    } else ignored++
                }
                "nt" -> {
                    row.mobile = fields.sumCounters(0)
                    row.wifi = fields.sumCounters(2)
                }
                "sr" -> if (fields[0] == "-10000") row.gps = fields.counter(1)
                "blem" -> row.ble = fields.counter(0)
                "fg" -> row.foreground = fields.counter(0)
                "pr" -> {
                    val name = cleanLabel(fields[0], 128)
                    val ms = fields.sumCounters(1)
                    if (ms != null && ms > 0 && name.isNotEmpty()) {
                        require(++processCount <= 20_000) { "Troppi processi nel file." }
                        row.processes[name] = ms
                    }
                }
            }
        }
        require(start in 946684800000L..4102444800000L && elapsed in 0..(2 * 366 * DAY) &&
            onBattery in 0..(elapsed + 1000)) {
            "Manca un ciclo valido. Usa il report testuale di batterystats con -c --charged."
        }
        val users = rows.values.map {
            it.consumer(packages[it.uid % 100000]?.toList().orEmpty())
        }.filter { it.mah != null || it.cpuMs != null || it.awakeMs != null || it.gpsMs != null ||
            it.jobs != null || it.alarms != null || it.processes.isNotEmpty() || it.foregroundMs != null ||
            it.bluetoothMs != null || it.mobileBytes != null || it.wifiBytes != null }
        require(users.isNotEmpty()) { "Il report non contiene statistiche per UID riconoscibili." }
        require(observed == null || observed!! >= start) { "L’acquisizione precede l’inizio del ciclo Android." }
        return Snapshot(start, elapsed, onBattery, off, users, origin, os, capacityMah = capacity,
            ignoredLines = ignored, observedEpochMs = observed)
    }

    private inline fun lines(reader: Reader, consume: (String) -> Unit) {
        val buffer = CharArray(8192)
        val current = StringBuilder()
        var size = 0
        while (true) {
            val n = reader.read(buffer)
            if (n < 0) break
            size += n
            require(size <= MAX_CHARS) { "Report troppo grande. Il limite è 24 MiB." }
            for (i in 0 until n) {
                when (val c = buffer[i]) {
                    '\n' -> {
                        consume(current.toString())
                        current.setLength(0)
                    }
                    '\r', '\uFEFF' -> Unit
                    else -> {
                        require(current.length < MAX_LINE) { "Riga troppo lunga nel report." }
                        current.append(c)
                    }
                }
            }
        }
        if (current.isNotEmpty()) consume(current.toString())
    }
}

internal fun cleanLabel(s: String, limit: Int = 100): String =
    s.take(limit).filterNot { it.isISOControl() || it in '\u202A'..'\u202E' || it in '\u2066'..'\u2069' }.trim()
