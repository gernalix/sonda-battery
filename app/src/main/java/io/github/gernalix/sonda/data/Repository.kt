package io.github.gernalix.sonda.data

import android.content.Context
import android.net.Uri
import io.github.gernalix.sonda.core.*
import io.github.gernalix.sonda.Dashboard
import io.github.gernalix.sonda.Window
import io.github.gernalix.sonda.analyze
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.IOException

data class Preferences(
    val recording: Boolean = false,
    val minutes: Int = 30,
    val place: Place = Place.UNSET,
    val uidEnabled: Boolean = false,
    val uidFailed: Boolean = false,
)

class Repository(private val context: Context) {
    private val reader = AndroidReader(context)
    val diagnostics = Diagnostics(context)
    private val archive = Archive(context)
    private val mutex = Mutex()
    private val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
    val backgroundChange = MutableStateFlow(0L)

    fun preferences() = Preferences(
        prefs.getBoolean("monitor", false),
        prefs.getInt("minutes", 30),
        Place.entries.firstOrNull { it.name == prefs.getString("place", null) } ?: Place.UNSET,
        prefs.getBoolean("uid", false),
        prefs.getBoolean("uidError", false),
    )

    fun instant() = reader.read(preferences().place)

    suspend fun dashboard(window: Window) = mutex.withLock { calculate(window) }

    suspend fun configure(value: Preferences) = mutex.withLock {
        val active = archive.active() != null
        SamplingJob.schedule(context, if (active) 15 else value.minutes.takeIf { value.recording })
        val wasOn = preferences().recording
        prefs.edit().putBoolean("monitor", value.recording).putInt("minutes", value.minutes)
            .putString("place", value.place.name).putBoolean("uid", value.uidEnabled && value.recording)
            .putBoolean("uidError", value.uidFailed && value.uidEnabled && value.recording).apply()
        if (!wasOn && value.recording) archive.save(reader.read(value.place))
    }

    suspend fun record() = mutex.withLock { archive.save(instant()) }

    suspend fun capture() = mutex.withLock {
        val counters = diagnostics.battery()
        val sample = instant()
        check(sample.time >= counters.cycleStart) { "Verifica l’ora del dispositivo prima di acquisire." }
        val snapshot = reader.enrich(counters, sample)
        archive.atomic { save(sample); save(snapshot) }
        prefs.edit().putBoolean("uidError", false).apply()
        snapshot
    }

    suspend fun trace() = mutex.withLock {
        val trace = diagnostics.trace()
        archive.save(trace)
        trace
    }

    /** The system picker grants temporary read permission only to the selected document. */
    suspend fun importReport(uri: Uri, trace: Boolean): Long = mutex.withLock {
        val stream = context.contentResolver.openInputStream(uri) ?: throw IOException()
        stream.use {
            if (trace) {
                val summary = Perfetto.read(it, System.currentTimeMillis())
                archive.save(summary)
                summary.time
            } else {
                val snapshot = BatteryCheckin.read(it.reader())
                check(archive.save(snapshot)) { "Questo report è già presente nello storico." }
                snapshot.time
            }
        }
    }

    private fun calculate(window: Window): Dashboard {
        val now = instant()
        val range = window.range(now.time)
        val data = archive.load(range)
        val access = reader.usageAllowed()
        val foreground = if (access) reader.foreground(range) else emptyList()
        val names = data.snapshots.takeLast(4).flatMap { item -> item.consumers.flatMap { it.packages } }
        val labels = reader.labels((names + foreground.map { it.packageName }).toSet())
        return analyze(now, window, range, preferences(), data, foreground, labels, access, diagnostics.status(), false)
    }

    suspend fun export(uri: Uri, window: Window) = mutex.withLock {
        SQLiteExport.write(context, archive, calculate(window)) {
            context.contentResolver.openOutputStream(uri, "wt") ?: throw IOException()
        }
    }

    suspend fun newStudy(title: String, a: String, b: String, minutes: Int): Long = mutex.withLock {
        require(title.isNotBlank() && a.isNotBlank() && b.isNotBlank() && !a.trim().equals(b.trim(), true))
        require(minutes in listOf(15, 30, 60, 120, 480))
        val study = Study(System.currentTimeMillis(), title.trim().take(80), a.trim().take(60), b.trim().take(60), minutes)
        archive.save(study)
        study.id
    }

    suspend fun start(studyId: Long, arm: Variant) = mutex.withLock {
        val study = checkNotNull(archive.study(studyId))
        check(archive.active() == null) { "È già in corso una prova." }
        val point = instant()
        check(point.plugged == false) { "Scollega il caricatore prima di iniziare." }
        try {
            SamplingJob.schedule(context, 15)
            SamplingJob.finishAfter(context, study.minutes * MINUTE)
            archive.atomic {
                save(point)
                save(Run(studyId, arm, point))
            }
        } catch (e: Exception) {
            restoreSchedule()
            throw e
        }
    }

    suspend fun end(cancel: Boolean = false) = mutex.withLock {
        val run = archive.active() ?: return@withLock
        if (cancel) archive.cancelActive() else {
            val point = instant()
            archive.atomic { save(point); save(run.copy(end = point)) }
        }
        restoreSchedule()
    }

    private fun restoreSchedule(finishJob: Boolean = false) {
        if (!finishJob) SamplingJob.finishAfter(context, null)
        val prefs = preferences()
        SamplingJob.schedule(context, prefs.minutes.takeIf { prefs.recording })
    }

    suspend fun deleteStudy(studyId: Long) = mutex.withLock {
        check(archive.active()?.studyId != studyId) { "Termina prima la prova in corso." }
        archive.deleteStudy(studyId)
    }

    suspend fun clear() = mutex.withLock {
        stopScheduling()
        archive.clear()
        prefs.edit().clear().apply()
    }

    private fun stopScheduling() {
        SamplingJob.schedule(context, null)
        SamplingJob.finishAfter(context, null)
    }

    /** Recover a deadline missed while the device was switched off or the app was force-stopped. */
    suspend fun resume() = mutex.withLock {
        val active = archive.active()
        val settings = preferences()
        if (active != null) {
            val point = instant()
            val target = (archive.study(active.studyId)?.minutes ?: 0) * MINUTE
            val remaining = target - (point.elapsed - active.start.elapsed)
            if (remaining <= 0 || point.boot != active.start.boot || point.elapsed < active.start.elapsed) {
                archive.atomic { save(point); save(active.copy(end = point, automatic = true)) }
                restoreSchedule()
            } else {
                SamplingJob.schedule(context, 15)
                SamplingJob.finishAfter(context, remaining)
            }
        } else if (settings.recording) {
            SamplingJob.schedule(context, settings.minutes)
            if (System.currentTimeMillis() - (archive.lastSample() ?: 0L) >= settings.minutes * MINUTE) {
                archive.save(instant())
            }
        }
    }

    suspend fun background(finishJob: Boolean) = mutex.withLock {
        val settings = preferences()
        val run = archive.active()
        if (run == null && (finishJob || !settings.recording)) return@withLock
        val point = reader.read(settings.place)
        val target = run?.let { (archive.study(it.studyId)?.minutes ?: 0) * MINUTE }
        val finished = run != null && target != null &&
            (run.start.boot != point.boot || point.elapsed - run.start.elapsed >= target)
        archive.atomic {
            save(point)
            if (finished) save(run.copy(end = point, automatic = true))
        }
        if (finished) restoreSchedule(finishJob)
        if (!finishJob && settings.recording && settings.uidEnabled && run == null &&
            point.time - maxOf(prefs.getLong("uidAttemptEpochMs", 0L), archive.lastLocalSnapshot() ?: 0L) >= 3 * HOUR) {
            prefs.edit().putLong("uidAttemptEpochMs", point.time).apply()
            val failed = try {
                val counters = diagnostics.battery()
                val sample = instant()
                check(sample.time >= counters.cycleStart)
                archive.atomic {
                    save(sample)
                    save(reader.enrich(counters, sample))
                }
                false
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                true
            }
            prefs.edit().putBoolean("uidError", failed).apply()
        }
        backgroundChange.value++
    }
}
