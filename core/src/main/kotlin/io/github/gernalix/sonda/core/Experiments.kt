package io.github.gernalix.sonda.core

import kotlin.math.abs

enum class Exclusion { ACTIVE, SHORT, POWER, GAP, CONDITIONS, NO_PAIR }

data class Result(
    val run: Run,
    val duration: Long,
    val mahPerHour: Double?,
    val pointsPerHour: Double?,
    val exclusion: Exclusion?,
    val pair: Int? = null,
    val screenFraction: Double? = null,
)

data class StudyReport(
    val results: List<Result>,
    val energy: Estimate?,
    val level: Estimate?,
    val pairs: Int,
)

private fun measure(run: Run, samples: List<Sample>, target: Long): Result {
    val end = run.end ?: return Result(run, 0, null, null, Exclusion.ACTIVE)
    val start = run.start
    val dt = end.elapsed - start.elapsed
    val index = samples.binarySearchBy(start.time) { it.time }
    val first = if (index >= 0) index + 1 else -index - 1
    val inside = samples.subList(first, samples.size).takeWhile { it.time < end.time }
    val points = listOf(start) + inside + end
    val data = discharge(points, run.range!!)
    val energy = data.mahPerHour.takeIf { data.chargeMs == dt }
    val level = data.pointsPerHour.takeIf { data.levelMs == dt }
    val exclusion = when {
        end.time <= start.time || start.boot != end.boot || dt <= 0 -> Exclusion.GAP
        points.any { it.plugged == true } -> Exclusion.POWER
        data.excluded > 0 || data.coveredMs < dt - 1000L -> Exclusion.GAP
        dt < target -> Exclusion.SHORT
        points.any { it.os != start.os || it.link != start.link || it.saver != start.saver ||
            it.place != start.place || it.night != start.night } -> Exclusion.CONDITIONS
        energy == null && level == null -> Exclusion.GAP
        else -> null
    }
    val screen = if (inside.isEmpty()) null else inside.count { it.screen }.toDouble() / inside.size
    return Result(run, dt, energy, level, exclusion, screenFraction = screen)
}

private fun Result.matches(other: Result): Boolean {
    val a = run.start
    val b = other.run.start
    if (a.os != b.os || a.context != b.context || run.end?.context != other.run.end?.context) return false
    if (abs(duration - other.duration) > minOf(duration, other.duration) * 0.2) return false
    if (a.tempDeciC != null && b.tempDeciC != null && abs(a.tempDeciC - b.tempDeciC) > 50) return false
    if (a.level != null && b.level != null && abs(a.level - b.level) > 25) return false
    if (abs(a.time - b.time) > 7 * DAY) return false
    val x = screenFraction
    val y = other.screenFraction
    if (x != null && y != null && abs(x - y) > .25) return false
    return (mahPerHour != null && other.mahPerHour != null) ||
        (pointsPerHour != null && other.pointsPerHour != null)
}

/** Pair each session at most once, in chronological order, with the closest compatible opposite arm. */
fun studyReport(study: Study, runs: List<Run>, samples: List<Sample>): StudyReport {
    val ordered = samples.sortedBy { it.time }
    val measured = runs.filter { it.studyId == study.id }.sortedBy { it.start.time }
        .map { measure(it, ordered, study.minutes * MINUTE) }.toMutableList()
    val waiting = mutableListOf<Int>()
    val energy = mutableListOf<Double>()
    val level = mutableListOf<Double>()
    var pairs = 0
    for (i in measured.indices) {
        val here = measured[i]
        if (here.exclusion != null) continue
        val j = waiting.lastOrNull {
            measured[it].run.variant != here.run.variant && measured[it].matches(here)
        }
        if (j == null) {
            waiting.add(i)
            continue
        }
        waiting.remove(j)
        pairs++
        val a = if (here.run.variant == Variant.A) here else measured[j]
        val b = if (here.run.variant == Variant.B) here else measured[j]
        if (a.mahPerHour != null && b.mahPerHour != null) energy.add(a.mahPerHour - b.mahPerHour)
        if (a.pointsPerHour != null && b.pointsPerHour != null) level.add(a.pointsPerHour - b.pointsPerHour)
        measured[i] = here.copy(pair = pairs)
        measured[j] = measured[j].copy(pair = pairs)
    }
    for (i in waiting) measured[i] = measured[i].copy(exclusion = Exclusion.NO_PAIR)
    return StudyReport(measured.reversed(), pairedEstimate(energy), pairedEstimate(level), pairs)
}
