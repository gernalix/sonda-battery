package io.github.gernalix.sonda.core

/** Merge visible activities per package without retaining raw foreground events. */
class ForegroundClock(private val range: TimeRange) {
    private class Visible(val since: Long, val activities: MutableSet<String>)
    private val open = mutableMapOf<String, Visible>()
    private val totals = mutableMapOf<String, Long>()

    fun resume(at: Long, name: String, activity: String?) {
        if (at >= range.end) return
        val visible = open.getOrPut(name) { Visible(maxOf(at, range.start), mutableSetOf()) }
        visible.activities.add(activity.orEmpty())
    }

    fun pause(at: Long, name: String, activity: String?) {
        val visible = open[name] ?: return
        if (activity != null) {
            visible.activities.remove(activity)
            if (visible.activities.isNotEmpty()) return
        }
        close(at, name)
    }

    private fun close(at: Long, name: String) {
        val visible = open.remove(name) ?: return
        val duration = minOf(at, range.end) - visible.since
        if (duration > 0) totals[name] = (totals[name] ?: 0L) + duration
    }

    fun stopAll(at: Long) {
        for (name in open.keys.toList()) close(at, name)
    }

    fun finish(): List<Foreground> {
        stopAll(range.end)
        return totals.map { Foreground(it.key, it.value) }.sortedByDescending { it.activeMs }
    }
}
