package io.github.gernalix.sonda.core

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sqrt

enum class Gap { POWER, REBOOT, CLOCK, MISSING, LONG, RISE }

data class Segment(
    val first: Sample,
    val last: Sample,
    val gap: Gap?,
    val mah: Double?,
    val points: Int?,
    val sleepMs: Long?,
) {
    val duration = last.elapsed - first.elapsed
    val steady get() = first.context == last.context && first.os == last.os
    val rate get() = if (duration >= MINUTE) mah?.times(HOUR)?.div(duration) else null
}

/** Do not interpolate across charging, clock jumps, long holes or a change of boot. */
fun segment(a: Sample, b: Sample): Segment {
    val dt = b.elapsed - a.elapsed
    val up = b.uptime - a.uptime
    val delta = a.chargeUah?.let { start -> b.chargeUah?.let { (start - it) / 1000.0 } }
    val points = a.level?.let { start -> b.level?.let { start - it } }
    val gap = when {
        a.boot != b.boot || dt <= 0 || up < 0 || up > dt + 100 -> Gap.REBOOT
        b.time <= a.time || abs((b.time - a.time) - dt) > MINUTE -> Gap.CLOCK
        dt > 3 * HOUR -> Gap.LONG
        a.plugged == true || b.plugged == true -> Gap.POWER
        a.plugged == null || b.plugged == null || (delta == null && points == null) -> Gap.MISSING
        (delta != null && delta < 0) || (points != null && points < 0) -> Gap.RISE
        else -> null
    }
    return Segment(
        a, b, gap, delta.takeIf { gap == null }, points.takeIf { gap == null },
        (dt - up).coerceIn(0L, max(dt, 0L)).takeIf { gap == null },
    )
}

data class Discharge(
    val samples: List<Sample>,
    val segments: List<Segment>,
) {
    val valid = segments.filter { it.gap == null }
    val coveredMs = valid.sumOf { it.duration }
    val sleepMs = valid.sumOf { it.sleepMs ?: 0L }
    val sleepPercent = if (coveredMs > 0) sleepMs * 100.0 / coveredMs else null
    val chargeMs = valid.filter { it.mah != null }.sumOf { it.duration }
    val levelMs = valid.filter { it.points != null }.sumOf { it.duration }
    val totalPoints = valid.mapNotNull { it.points }.takeIf { it.isNotEmpty() }?.sum()
    // A flat charge counter while the level actually falls is not evidence of zero drain.
    val totalMah = valid.mapNotNull { it.mah }.takeIf { it.isNotEmpty() }?.sum()
        ?.takeUnless { it == 0.0 && valid.any { s -> s.mah != null && (s.points ?: 0) > 0 } }
    val mahPerHour = if (chargeMs >= 5 * MINUTE) totalMah?.times(HOUR)?.div(chargeMs) else null
    val pointsPerHour = if (levelMs >= 5 * MINUTE) totalPoints?.times(HOUR.toDouble())?.div(levelMs) else null
    val unpluggedIntervals get() = valid.size
    val excluded get() = segments.size - valid.size
}

fun discharge(samples: List<Sample>, range: TimeRange): Discharge {
    val sorted = samples.filter { it.time in range }.sortedBy { it.time }.distinctBy { it.time }
    return Discharge(sorted, sorted.zipWithNext(::segment))
}

fun median(values: List<Double>): Double {
    require(values.isNotEmpty())
    val v = values.sorted()
    return (v[(v.size - 1) / 2] + v[v.size / 2]) / 2
}

enum class ChangeKind { ROUTINE, APP_UPDATE, OS_UPDATE }

data class Comparison(
    val observed: Double,
    val reference: Double,
    val count: Int,
    val mad: Double,
    val since: Long,
    val kind: ChangeKind,
    val before: String? = null,
    val after: String? = null,
    val matchedContext: Boolean = false,
    val intervalEnd: Long? = null,
    val elevatedSince: Long? = null,
    val elevatedIntervals: Int = 0,
) {
    val difference get() = observed - reference
    val percent get() = if (reference > 0.01) 100 * difference / reference else null

    // A conservative floor avoids flagging a dramatic percentage on near-zero data.
    private fun high(rate: Double) = count >= 5 &&
        rate - reference > maxOf(1.0, reference * 0.35, 3 * 1.4826 * mad)
    val unusual get() = high(observed)

    /** Walk backwards over comparable observations, never inferring what happened in gaps. */
    internal fun withHistory(end: Long, prior: Sequence<Pair<Long, Double>>): Comparison {
        if (!unusual) return copy(intervalEnd = end)
        var first = since
        var n = 1
        for ((start, rate) in prior) {
            if (!high(rate)) break
            first = start
            n++
        }
        return copy(intervalEnd = end, elevatedSince = first, elevatedIntervals = n)
    }
}

internal fun compare(
    observed: Double, history: List<Double>, since: Long,
    kind: ChangeKind = ChangeKind.ROUTINE, before: String? = null, after: String? = null,
    matched: Boolean = true,
): Comparison? {
    if (history.size < 5) return null
    val typical = median(history)
    return Comparison(
        observed, typical, history.size, median(history.map { abs(it - typical) }),
        since, kind, before, after, matched,
    )
}

fun batteryComparison(samples: List<Sample>, range: TimeRange): Comparison? {
    val recent = samples.filter { it.time in (range.start - 30 * DAY)..range.end }
        .sortedBy { it.time }.zipWithNext(::segment)
        .filter { it.steady && it.duration >= 15 * MINUTE && it.rate != null }
    val current = recent.lastOrNull { it.first.time >= range.start } ?: return null
    val earlier = recent.filter {
        it.last.time <= current.first.time && it.first.time >= current.first.time - 30 * DAY &&
            it.last.context == current.last.context &&
            it.duration in (current.duration / 2)..(current.duration * 2)
    }
    val sameOs = earlier.filter { it.last.os == current.last.os }
    val routine = compare(current.rate!!, sameOs.mapNotNull { it.rate }, current.first.time)
    val old = earlier.lastOrNull { it.last.os.isNotBlank() && it.last.os != current.last.os }
    val updated = if (old == null || current.last.os.isBlank()) null else compare(
        current.rate!!, earlier.filter { it.last.os == old.last.os }.mapNotNull { it.rate },
        current.first.time, ChangeKind.OS_UPDATE, old.last.os, current.last.os,
    )
    val best = updated?.takeIf { it.unusual } ?: routine ?: updated ?: return null
    return best.withHistory(current.last.time, sameOs.asReversed().asSequence()
        .takeWhile { updated !== best || it.first.time >= old!!.last.time }
        .map { it.first.time to it.rate!! })
}

/** Paired differences in mAh per hour or percentage points per hour. Positive means B saves energy. */
data class Estimate(val n: Int, val saving: Double, val halfWidth: Double?) {
    val lower get() = halfWidth?.let { saving - it }
    val upper get() = halfWidth?.let { saving + it }
}

internal fun pairedEstimate(differences: List<Double>): Estimate? {
    val n = differences.size
    if (n == 0) return null
    val average = differences.average()
    if (n < 3) return Estimate(n, average, null)
    val squared = differences.sumOf { (it - average) * (it - average) }
    val standardError = sqrt(squared / (n - 1) / n)
    // Two-sided 95% Student critical values. Bound tails conservatively above df=30.
    val critical = doubleArrayOf(
        0.0, 12.707, 4.303, 3.183, 2.777, 2.571, 2.447, 2.365, 2.307, 2.263,
        2.229, 2.201, 2.179, 2.161, 2.145, 2.132, 2.120, 2.110, 2.101, 2.094,
        2.087, 2.080, 2.074, 2.069, 2.064, 2.060, 2.056, 2.052, 2.049, 2.046, 2.043,
    )[(n - 1).coerceAtMost(30)]
    return Estimate(n, average, critical * standardError)
}
