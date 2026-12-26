package io.github.gernalix.sonda.core

import kotlinx.serialization.Serializable
import kotlinx.serialization.SerialName

const val MINUTE = 60_000L
const val HOUR = 60 * MINUTE
const val DAY = 24 * HOUR

enum class Link { WIFI, CELL, ETHERNET, VPN, OFFLINE, OTHER, UNKNOWN }
enum class Place { UNSET, HOME, AWAY }
enum class Origin { SHIZUKU, ADB, DEMO }

/** Instantaneous, local readings. Null means "not provided", including OEM sentinel values. */
@Serializable
data class Sample(
    @SerialName("epochMs") val time: Long,
    @SerialName("elapsedRealtimeMs") val elapsed: Long,
    @SerialName("uptimeMs") val uptime: Long,
    val boot: Int?,
    val level: Int?,
    val chargeUah: Long?,
    val currentUa: Int?,
    val voltageMv: Int?,
    val tempDeciC: Int?,
    val plugged: Boolean?,
    val screen: Boolean,
    val link: Link,
    val cellSignal: Int? = null,
    val wifiSignal: Int? = null,
    val brightness: Int? = null,
    val locationEnabled: Boolean? = null,
    val saver: Boolean = false,
    val idle: Boolean = false,
    val place: Place = Place.UNSET,
    val night: Boolean = false,
    val os: String = "",
) {
    val context: ContextKey get() = ContextKey(
        screen, link, night, place, saver,
        if (screen) brightness?.div(34) else null,
        (when (link) {
            Link.WIFI -> wifiSignal
            Link.CELL -> cellSignal
            else -> null
        })?.let { it <= 1 }
    )
}

@Serializable
data class ContextKey(
    val screen: Boolean,
    val link: Link,
    val night: Boolean,
    val place: Place,
    val saver: Boolean,
    val brightnessBand: Int?,
    val weakSignal: Boolean?,
)

@Serializable
data class TimeRange(@SerialName("startEpochMs") val start: Long, @SerialName("endEpochMs") val end: Long) {
    init { require(end >= start) }
    val length get() = end - start
    operator fun contains(time: Long) = time in start..end
    operator fun contains(range: TimeRange) = range.start >= start && range.end <= end
}

@Serializable
data class ProcessCpu(val name: String, val cpuMs: Long)

/** A single Android UID. A shared UID is never multiplied by its number of packages. */
@Serializable
data class Consumer(
    val uid: Int,
    val packages: List<String> = emptyList(),
    val version: String? = null,
    val mah: Double? = null,
    val cpuMs: Long? = null,
    val awakeMs: Long? = null,
    val alarms: Long? = null,
    val jobs: Long? = null,
    val jobMs: Long? = null,
    val mobileBytes: Long? = null,
    val wifiBytes: Long? = null,
    val gpsMs: Long? = null,
    val bluetoothMs: Long? = null,
    val foregroundMs: Long? = null,
    val processes: List<ProcessCpu> = emptyList(),
    val system: Boolean = false,
) {
    val title get() = when {
        packages.isEmpty() -> "UID $uid"
        packages.size == 1 -> packages.first()
        else -> "UID $uid · ${packages.size} app"
    }
}

@Serializable
data class Snapshot(
    @SerialName("cycleStartEpochMs") val cycleStart: Long,
    val elapsedMs: Long,
    val batteryMs: Long,
    val screenOffMs: Long?,
    val consumers: List<Consumer>,
    val origin: Origin,
    val os: String = "",
    val context: ContextKey? = null,
    val capacityMah: Int? = null,
    val ignoredLines: Int = 0,
) {
    val time get() = cycleStart + elapsedMs
}

@Serializable
data class Frame(
    val range: TimeRange,
    val batteryMs: Long,
    val screenOffMs: Long?,
    val consumers: List<Consumer>,
    val origin: Origin,
    val os: String,
    val context: ContextKey?,
    val cumulative: Boolean = false,
) {
    fun rate(item: Consumer): Double? = if (batteryMs >= MINUTE) item.mah?.times(HOUR)?.div(batteryMs) else null
}

@Serializable
data class Foreground(val packageName: String, val activeMs: Long)

@Serializable
data class ThreadCpu(
    val tid: Int,
    val pid: Int?,
    val process: String?,
    val thread: String,
    val cpuNs: Long,
    val uid: Int? = null,
)
@Serializable
data class Rail(val name: String, val energyUws: Long)
@Serializable
data class TraceSummary(
    @SerialName("epochMs") val time: Long,
    val origin: Origin,
    val durationNs: Long,
    val threads: List<ThreadCpu>,
    val minKhz: Int?,
    val maxKhz: Int?,
    val rails: List<Rail>,
    val incomplete: Boolean,
    val cpuNs: Long,
    val switches: Long,
    val cpuCount: Int,
)

enum class Variant { A, B }

@Serializable
data class Study(
    @SerialName("createdEpochMs") val id: Long,
    val title: String,
    val a: String,
    val b: String,
    val minutes: Int,
)

@Serializable
data class Run(
    val studyId: Long,
    val variant: Variant,
    val start: Sample,
    val end: Sample? = null,
    val automatic: Boolean = false,
) {
    val range get() = end?.let { TimeRange(start.time, it.time.coerceAtLeast(start.time)) }
}
