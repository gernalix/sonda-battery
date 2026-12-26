package io.github.gernalix.sonda.core

private fun Long?.since(old: Long?) =
    if (this != null && old != null && this >= old) this - old else null

private fun Consumer.delta(old: Consumer): Consumer {
    val prior = old.processes.associateBy { it.name }
    return copy(
        version = version.takeIf { it == old.version },
        mah = if (mah != null && old.mah != null && mah >= old.mah) mah - old.mah else null,
        cpuMs = cpuMs.since(old.cpuMs),
        awakeMs = awakeMs.since(old.awakeMs),
        alarms = alarms.since(old.alarms),
        jobs = jobs.since(old.jobs),
        jobMs = jobMs.since(old.jobMs),
        mobileBytes = mobileBytes.since(old.mobileBytes),
        wifiBytes = wifiBytes.since(old.wifiBytes),
        gpsMs = gpsMs.since(old.gpsMs),
        bluetoothMs = bluetoothMs.since(old.bluetoothMs),
        foregroundMs = foregroundMs.since(old.foregroundMs),
        processes = processes.mapNotNull { p ->
            p.cpuMs.since(prior[p.name]?.cpuMs)?.takeIf { it > 0 }?.let { p.copy(cpuMs = it) }
        }.sortedByDescending { it.cpuMs }
    )
}

fun Snapshot.cycle() = Frame(
    TimeRange(cycleStart, time), batteryMs, screenOffMs, consumers, origin, os, null, cumulative = true
)

/** Never subtract a reset or mix an imported report with a local capture. */
fun between(a: Snapshot, b: Snapshot): Frame? {
    if (a.cycleStart != b.cycleStart || a.origin != b.origin || b.time <= a.time) return null
    val elapsed = b.elapsedMs - a.elapsedMs
    if (elapsed <= 0 || kotlin.math.abs((b.time - a.time) - elapsed) > MINUTE) return null
    val dt = b.batteryMs - a.batteryMs
    if (dt !in 1..(elapsed + 1000)) return null
    val previous = a.consumers.associateBy { it.uid }
    val users = b.consumers.mapNotNull { current ->
        val old = previous[current.uid] ?: return@mapNotNull null
        if (old.packages != current.packages) return@mapNotNull null
        current.delta(old)
    }
    if (users.isEmpty()) return null
    return Frame(
        TimeRange(a.time, b.time), dt, b.screenOffMs.since(a.screenOffMs)?.takeIf { it <= dt },
        users, b.origin, b.os.takeIf { it == a.os }.orEmpty(), b.context.takeIf { it == a.context },
    )
}

fun intervals(snapshots: List<Snapshot>): List<Frame> =
    snapshots.groupBy { it.origin }.values.flatMap { source ->
        source.sortedBy { it.time }.zipWithNext(::between).filterNotNull()
    }.sortedBy { it.range.end }

/** Match a selected reading to an actual pair of complete reports per source. */
fun atReading(snapshots: List<Snapshot>, range: TimeRange, time: Long): List<Frame> {
    if (time !in range) return emptyList()
    return snapshots.filter { it.time in range }.groupBy { it.origin }.values.mapNotNull { source ->
        val ordered = source.sortedBy { it.time }
        val index = ordered.binarySearchBy(time) { it.time }
        val right = if (index >= 0) index else -index - 1
        fun adjacent(i: Int) = if (i in 1 until ordered.size) between(ordered[i - 1], ordered[i]) else null
        adjacent(right) ?: if (index >= 0) adjacent(right + 1) else null
    }.sortedBy { it.range.length }
}

private fun List<Consumer>.combine(): Consumer {
    fun sum(f: (Consumer) -> Long?) = mapNotNull(f).takeIf { it.isNotEmpty() }?.sum()
    return last().copy(
        version = last().version.takeIf { version -> all { it.version == version } },
        mah = mapNotNull { it.mah }.takeIf { it.isNotEmpty() }?.sum(),
        cpuMs = sum { it.cpuMs },
        awakeMs = sum { it.awakeMs },
        alarms = sum { it.alarms },
        jobs = sum { it.jobs },
        jobMs = sum { it.jobMs },
        mobileBytes = sum { it.mobileBytes },
        wifiBytes = sum { it.wifiBytes },
        gpsMs = sum { it.gpsMs },
        bluetoothMs = sum { it.bluetoothMs },
        foregroundMs = sum { it.foregroundMs },
        processes = flatMap { it.processes }.groupBy { it.name }
            .map { (name, parts) -> ProcessCpu(name, parts.sumOf { it.cpuMs }) }
            .sortedByDescending { it.cpuMs }.take(40)
    )
}

data class Ranking(
    val rows: List<Consumer>,
    val duration: Long,
    val frames: Int,
    val range: TimeRange?,
    val origin: Origin?,
    val cumulative: Boolean,
    val changes: Map<Identity, Comparison>,
    val estimatedMs: Map<Identity, Long>,
)

/**
 * The caller chooses either a whole Android cycle or only complete differences in the window.
 * Never prorate a daily estimate to an arbitrary selection.
 */
fun rank(history: List<Frame>, range: TimeRange, cycle: Snapshot? = null, origin: Origin? = null): Ranking {
    val source = cycle?.origin ?: origin ?: history.lastOrNull { it.range in range }?.origin
    val eligible = history.filter { it.origin == source && it.range.end <= range.end }
    val frames = if (cycle != null) listOf(cycle.cycle()) else eligible.filter { it.range in range }
    val times = mutableMapOf<Identity, Long>()
    val groups = mutableMapOf<Identity, MutableList<Consumer>>()
    for (frame in frames) {
        for (row in frame.consumers) {
            val id = row.identity
            groups.getOrPut(id) { mutableListOf() }.add(row)
            if (row.mah != null) times[id] = (times[id] ?: 0L) + frame.batteryMs
        }
    }
    val rows = groups.values.map { if (it.size == 1) it.single() else it.combine() }
        .filter { (it.mah ?: 0.0) > 0 || (it.cpuMs ?: 0) > 0 || (it.awakeMs ?: 0) > 0 ||
            (it.jobs ?: 0) > 0 || (it.alarms ?: 0) > 0 || (it.foregroundMs ?: 0) > 0 ||
            (it.gpsMs ?: 0) > 0 || (it.bluetoothMs ?: 0) > 0 ||
            (it.wifiBytes ?: 0) > 0 || (it.mobileBytes ?: 0) > 0 || it.processes.isNotEmpty() }
        .sortedWith(compareByDescending<Consumer> { it.mah }.thenByDescending { it.cpuMs })
    val coverage = if (frames.isEmpty()) null else TimeRange(frames.first().range.start, frames.last().range.end)
    val comparisons = if (cycle == null && coverage != null) regressions(eligible, coverage.start) else emptyMap()
    return Ranking(rows, frames.sumOf { it.batteryMs }, frames.size, coverage, source, cycle != null, comparisons, times)
}

private data class Observation(val frame: Frame, val row: Consumer, val rate: Double) {
    val foregroundBand get() = row.foregroundMs?.let { band(it, frame.batteryMs) }
    val screenBand get() = frame.screenOffMs?.let { band(it, frame.batteryMs) }
    private fun band(ms: Long, total: Long) = when {
        ms < total * 0.1 -> 0
        ms > total * 0.9 -> 2
        else -> 1
    }
    fun similar(other: Observation) =
        row.packages == other.row.packages && screenBand == other.screenBand &&
            foregroundBand == other.foregroundBand && frame.context == other.frame.context &&
            other.frame.batteryMs in (frame.batteryMs / 2)..(frame.batteryMs * 2)
}

/** Robust baseline against the preceding 30 days, stratified by observed usage and environment. */
fun regressions(history: List<Frame>, after: Long): Map<Identity, Comparison> {
    val tracks = mutableMapOf<Identity, MutableList<Observation>>()
    for (frame in history.sortedBy { it.range.end }) {
        if (frame.cumulative || frame.batteryMs < 15 * MINUTE || frame.batteryMs < frame.range.length * .9) continue
        for (row in frame.consumers) {
            val rate = frame.rate(row) ?: continue
            tracks.getOrPut(row.identity) { mutableListOf() }.add(Observation(frame, row, rate))
        }
    }
    val result = mutableMapOf<Identity, Comparison>()
    for ((uid, data) in tracks) {
        val current = data.lastOrNull { it.frame.range.start >= after } ?: continue
        val older = data.filter {
            it.frame.range.end <= current.frame.range.start &&
                it.frame.range.start >= current.frame.range.start - 30 * DAY && current.similar(it)
        }
        val previousVersion = older.lastOrNull {
            it.row.version != null && it.row.version != current.row.version && it.frame.os == current.frame.os
        }?.row?.version
        val previousOs = older.lastOrNull {
            it.frame.os.isNotBlank() && it.frame.os != current.frame.os && it.row.version == current.row.version
        }?.frame?.os
        val same = older.filter { it.frame.os == current.frame.os && it.row.version == current.row.version }
        val app = if (previousVersion != null && current.row.version != null) older.filter {
            it.row.version == previousVersion && it.frame.os == current.frame.os
        } else emptyList()
        val os = if (previousOs != null && current.frame.os.isNotBlank()) older.filter {
            it.frame.os == previousOs && it.row.version == current.row.version
        } else emptyList()
        val matched = current.frame.context != null && current.screenBand != null && current.foregroundBand != null
        val start = current.frame.range.start
        val changedApp = compare(current.rate, app.map { it.rate }, start, ChangeKind.APP_UPDATE,
            previousVersion, current.row.version, matched)
        val changedOs = compare(current.rate, os.map { it.rate }, start, ChangeKind.OS_UPDATE,
            previousOs, current.frame.os, matched)
        val routine = compare(current.rate, same.map { it.rate }, start, matched = matched)
        val findings = listOfNotNull(changedApp, changedOs, routine)
        val best = findings.firstOrNull { it.unusual } ?: findings.firstOrNull() ?: continue
        val floor = when (best.kind) {
            ChangeKind.APP_UPDATE -> app.last().frame.range.end
            ChangeKind.OS_UPDATE -> os.last().frame.range.end
            ChangeKind.ROUTINE -> Long.MIN_VALUE
        }
        result[uid] = best.withHistory(current.frame.range.end, same.asReversed().asSequence()
            .takeWhile { it.frame.range.start >= floor }
            .map { it.frame.range.start to it.rate })
    }
    return result
}
