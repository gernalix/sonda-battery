package io.github.gernalix.sonda.data

import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import io.github.gernalix.sonda.core.*

data class ArchiveData(
    val samples: List<Sample> = emptyList(),
    val snapshots: List<Snapshot> = emptyList(),
    val traces: List<TraceSummary> = emptyList(),
    val studies: List<Study> = emptyList(),
    val runs: List<Run> = emptyList(),
    val sampleCount: Long = 0,
    val firstTime: Long? = null,
    val snapshotCount: Long = 0,
    val traceCount: Long = 0,
    val studySamples: List<Sample> = emptyList(),
    val limitedHistory: Boolean = false,
) {
    val active get() = runs.firstOrNull { it.end == null }
    val hasData get() = sampleCount > 0 || snapshotCount > 0 || traceCount > 0 || studies.isNotEmpty()
}

internal const val SCHEMA_VERSION = 2

internal fun SQLiteDatabase.schema(context: Context, asset: String) {
    // Our schema files contain only single statements, without triggers or string delimiters.
    context.assets.open(asset).bufferedReader().use { file ->
        file.readLines().filterNot { it.trimStart().startsWith("--") }.joinToString("\n")
            .split(';').map { it.trim() }.filter { it.isNotEmpty() }.forEach { execSQL(it) }
    }
}

internal fun SQLiteDatabase.row(table: String, vararg fields: Any?, ignore: Boolean = false) {
    val verb = if (ignore) "INSERT OR IGNORE" else "INSERT"
    val params = List(fields.size) { "?" }.joinToString(",")
    execSQL("$verb INTO $table VALUES ($params)", fields)
}

private inline fun <T> SQLiteDatabase.list(sql: String, vararg args: String, read: Cursor.() -> T): List<T> =
    rawQuery(sql, args).use { rows -> buildList { while (rows.moveToNext()) add(rows.read()) } }

private fun Cursor.intOrNull(i: Int) = if (isNull(i)) null else getInt(i)
private fun Cursor.longOrNull(i: Int) = if (isNull(i)) null else getLong(i)
private fun Cursor.bool(i: Int) = getInt(i) != 0
private fun Cursor.optionalBool(i: Int) = if (isNull(i)) null else bool(i)

/** The same ordinary SQLite tables back the private history and the portable export. */
class Archive(private val context: Context, name: String? = "sonda.sqlite") :
    SQLiteOpenHelper(context, name, null, SCHEMA_VERSION) {

    override fun onConfigure(db: SQLiteDatabase) {
        db.setForeignKeyConstraintsEnabled(true)
        db.rawQuery("PRAGMA secure_delete=ON", null).use { it.moveToFirst() }
    }

    override fun onCreate(db: SQLiteDatabase) = db.schema(context, "archive.sql")

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        check(oldVersion == 1 && newVersion == 2) { "Versione dello storico non riconosciuta." }
        // SQLiteOpenHelper wraps the migration in one transaction. Preserve the earlier clock
        // as a reconstructed value, without pretending to know the device acquisition time.
        val tables = listOf("snapshots", "uid_stats", "uid_packages", "uid_processes")
        db.execSQL("DROP VIEW uid_history_named")
        db.execSQL("DROP INDEX uid_history")
        for (table in tables.asReversed()) db.execSQL("ALTER TABLE $table RENAME TO ${table}_v1")
        db.schema(context, "archive.sql")
        db.execSQL("INSERT INTO snapshots SELECT *, 'CYCLE' FROM snapshots_v1")
        for (table in tables.drop(1)) db.execSQL("INSERT INTO $table SELECT * FROM ${table}_v1")
        for (table in tables.asReversed()) db.execSQL("DROP TABLE ${table}_v1")
    }

    fun <T> atomic(block: Archive.() -> T): T {
        val db = writableDatabase
        db.beginTransaction()
        try {
            val result = block()
            db.setTransactionSuccessful()
            return result
        } finally {
            db.endTransaction()
        }
    }

    fun save(sample: Sample) = with(sample) {
        writableDatabase.row("samples", time, elapsed, uptime, boot, level, chargeUah, currentUa, voltageMv,
            tempDeciC, plugged, screen, link.name, cellSignal, wifiSignal, brightness, locationEnabled, saver,
            idle, place.name, night, os, ignore = true)
    }

    fun save(snapshot: Snapshot): Boolean = atomic {
        val db = writableDatabase
        val time = snapshot.time
        val source = snapshot.origin.name
        if (db.rawQuery("SELECT 1 FROM snapshots WHERE epoch_ms=? AND origin=?",
                arrayOf(time.toString(), source)).use { it.moveToFirst() }) return@atomic false
        val key = snapshot.context
        db.row("snapshots", time, source, snapshot.cycleStart, snapshot.elapsedMs, snapshot.batteryMs,
            snapshot.screenOffMs, snapshot.os, snapshot.capacityMah, snapshot.ignoredLines, key?.screen,
            key?.link?.name, key?.night, key?.place?.name, key?.saver, key?.brightnessBand, key?.weakSignal,
            if (snapshot.observedEpochMs != null) "DEVICE" else "CYCLE")
        snapshot.consumers.forEachIndexed { index, row ->
            db.row("uid_stats", time, source, row.uid, index, row.version, row.mah, row.cpuMs, row.awakeMs,
                row.alarms, row.jobs, row.jobMs, row.mobileBytes, row.wifiBytes, row.gpsMs, row.bluetoothMs,
                row.foregroundMs, row.system)
            row.packages.forEachIndexed { ordinal, name ->
                db.row("uid_packages", time, source, row.uid, ordinal, name)
            }
            row.processes.forEachIndexed { ordinal, process ->
                db.row("uid_processes", time, source, row.uid, ordinal, process.name, process.cpuMs)
            }
        }
        true
    }

    fun save(trace: TraceSummary) = atomic {
        val db = writableDatabase
        db.row("traces", trace.time, trace.origin.name, trace.captureStartEpochMs, trace.captureEndEpochMs,
            trace.durationNs, trace.minKhz, trace.maxKhz, trace.incomplete, trace.cpuNs, trace.switches, trace.cpuCount)
        trace.threads.forEachIndexed { i, t ->
            db.row("trace_threads", trace.time, i, t.tid, t.pid, t.uid, t.process, t.thread, t.cpuNs)
        }
        trace.rails.forEachIndexed { i, rail ->
            db.row("trace_rails", trace.time, i, rail.name, rail.energyUws)
        }
    }

    fun save(study: Study) = writableDatabase.row("studies",
        study.id, study.title, study.a, study.b, study.minutes)

    fun save(run: Run) = atomic {
        val end = run.end
        if (end == null) {
            save(run.start)
            writableDatabase.row("runs", run.start.time, run.studyId, run.variant.name, null, run.automatic)
        } else {
            save(end)
            writableDatabase.compileStatement(
                "UPDATE runs SET end_epoch_ms=?, automatic=? WHERE start_epoch_ms=? " +
                    "AND study_created_epoch_ms=? AND variant=? AND end_epoch_ms IS NULL"
            ).use { statement ->
                statement.bindLong(1, end.time)
                statement.bindLong(2, if (run.automatic) 1 else 0)
                statement.bindLong(3, run.start.time)
                statement.bindLong(4, run.studyId)
                statement.bindString(5, run.variant.name)
                check(statement.executeUpdateDelete() == 1) { "La sessione non è più attiva." }
            }
        }
    }

    private fun Cursor.studyRow() = Study(getLong(0), getString(1), getString(2), getString(3), getInt(4))

    private fun Cursor.sampleRow() = Sample(
        getLong(0), getLong(1), getLong(2), intOrNull(3), intOrNull(4), longOrNull(5), intOrNull(6),
        intOrNull(7), intOrNull(8), optionalBool(9), bool(10), Link.valueOf(getString(11)),
        intOrNull(12), intOrNull(13), intOrNull(14), optionalBool(15), bool(16), bool(17),
        Place.valueOf(getString(18)), bool(19), getString(20),
    )

    private fun runRows(activeOnly: Boolean = false): List<Run> {
        val where = if (activeOnly) "WHERE end_epoch_ms IS NULL" else ""
        val db = readableDatabase
        val endpoints = db.list("SELECT * FROM samples WHERE epoch_ms IN (" +
            "SELECT start_epoch_ms FROM runs $where UNION SELECT end_epoch_ms FROM runs $where)") {
            sampleRow()
        }.associateBy { it.time }
        return db.list("SELECT * FROM runs $where ORDER BY start_epoch_ms") {
            Run(getLong(1), Variant.valueOf(getString(2)), endpoints.getValue(getLong(0)),
                longOrNull(3)?.let { endpoints.getValue(it) }, bool(4))
        }
    }

    fun active(): Run? = runRows(true).singleOrNull()
    fun study(id: Long) = readableDatabase.list("SELECT * FROM studies WHERE created_epoch_ms=?",
        id.toString()) { studyRow() }.singleOrNull()

    fun cancelActive() { writableDatabase.delete("runs", "end_epoch_ms IS NULL", null) }
    fun deleteStudy(id: Long) {
        writableDatabase.delete("studies", "created_epoch_ms=?", arrayOf(id.toString()))
    }

    fun clear() {
        atomic {
            listOf("studies", "traces", "snapshots", "samples").forEach {
                writableDatabase.delete(it, null, null)
            }
        }
        writableDatabase.execSQL("VACUUM")
    }

    private fun scalar(sql: String) = readableDatabase.rawQuery(sql, null).use {
        if (it.moveToFirst()) it.longOrNull(0) else null
    }

    fun lastLocalSnapshot() = scalar("SELECT MAX(epoch_ms) FROM snapshots WHERE origin='SHIZUKU'")
    fun lastSample() = scalar("SELECT MAX(epoch_ms) FROM samples")

    private fun Cursor.snapshotRow(pool: MutableMap<String, String>): Snapshot {
        val db = readableDatabase
        val key = arrayOf(getString(0), getString(1))
        val where = "WHERE epoch_ms=? AND origin=?"
        fun String.pooled() = pool.getOrPut(this) { this }
        val packages = db.list("SELECT uid, package_name FROM uid_packages $where ORDER BY uid, ordinal", *key) {
            getInt(0) to getString(1).pooled()
        }.groupBy({ it.first }, { it.second })
        val processes = db.list("SELECT uid, process_name, cpu_ms FROM uid_processes $where ORDER BY uid, ordinal", *key) {
            getInt(0) to ProcessCpu(getString(1).pooled(), getLong(2))
        }.groupBy({ it.first }, { it.second })
        val consumers = db.list("SELECT * FROM uid_stats $where ORDER BY ordinal", *key) {
            val uid = getInt(2)
            Consumer(uid, packages[uid].orEmpty(), getString(4), if (isNull(5)) null else getDouble(5),
                longOrNull(6), longOrNull(7), longOrNull(8), longOrNull(9), longOrNull(10), longOrNull(11),
                longOrNull(12), longOrNull(13), longOrNull(14), longOrNull(15), processes[uid].orEmpty(), bool(16))
        }
        val contextKey = if (isNull(9)) null else ContextKey(
            bool(9), Link.valueOf(getString(10)), bool(11), Place.valueOf(getString(12)), bool(13),
            intOrNull(14), optionalBool(15),
        )
        return Snapshot(getLong(2), getLong(3), getLong(4), longOrNull(5), consumers,
            Origin.valueOf(getString(1)), getString(6), contextKey, intOrNull(7), getInt(8),
            getLong(0).takeIf { getString(16) == "DEVICE" })
    }

    private fun Cursor.traceRow(): TraceSummary {
        val key = getString(0)
        val threads = readableDatabase.list(
            "SELECT * FROM trace_threads WHERE trace_epoch_ms=? ORDER BY ordinal", key
        ) { ThreadCpu(getInt(2), intOrNull(3), getString(5), getString(6), getLong(7), intOrNull(4)) }
        val rails = readableDatabase.list(
            "SELECT * FROM trace_rails WHERE trace_epoch_ms=? ORDER BY ordinal", key
        ) { Rail(getString(2), getLong(3)) }
        return TraceSummary(getLong(0), Origin.valueOf(getString(1)), getLong(4), threads, intOrNull(5),
            intOrNull(6), rails, bool(7), getLong(8), getLong(9), getInt(10), longOrNull(2), longOrNull(3))
    }

    fun load(range: TimeRange): ArchiveData {
        val db = readableDatabase
        val from = range.start - 30 * DAY
        val history = "epoch_ms BETWEEN $from AND ${range.end}"
        val pool = mutableMapOf<String, String>()
        val runs = runRows()
        // The dashboard has a bounded working set. Portable exports always copy every record.
        val reports = mutableListOf<Snapshot>()
        var limited = false
        var uidCount = 0
        var processCount = 0
        db.rawQuery("SELECT * FROM snapshots WHERE $history ORDER BY epoch_ms DESC, origin", null).use { rows ->
            while (rows.moveToNext()) {
                if (reports.size >= 512 || uidCount >= 100_000 || processCount >= 160_000) {
                    limited = true
                    break
                }
                val report = rows.snapshotRow(pool)
                uidCount += report.consumers.size
                processCount += report.consumers.sumOf { it.processes.size }
                reports.add(report)
            }
        }
        val samples = db.list("SELECT * FROM samples WHERE $history ORDER BY epoch_ms DESC LIMIT 10001") { sampleRow() }
        val traces = mutableListOf<TraceSummary>()
        var threadCount = 0
        db.rawQuery("SELECT * FROM traces ORDER BY CASE WHEN capture_start_epoch_ms BETWEEN " +
            "${range.start} AND ${range.end} THEN 0 ELSE 1 END, epoch_ms DESC LIMIT 51", null).use { rows ->
            while (rows.moveToNext()) {
                if (traces.size >= 50 || threadCount >= 40_000) break
                val trace = rows.traceRow()
                threadCount += trace.threads.size
                traces.add(trace)
            }
        }
        return ArchiveData(
            samples = samples.take(10000).asReversed(),
            snapshots = reports.asReversed(),
            traces = traces.sortedByDescending { it.time },
            studies = db.list("SELECT * FROM studies ORDER BY created_epoch_ms DESC") { studyRow() },
            runs = runs,
            sampleCount = scalar("SELECT COUNT(*) FROM samples") ?: 0,
            firstTime = scalar("SELECT MIN(epoch_ms) FROM (SELECT MIN(epoch_ms) AS epoch_ms FROM samples " +
                "UNION ALL SELECT MIN(epoch_ms) FROM snapshots UNION ALL SELECT MIN(epoch_ms) FROM traces " +
                "UNION ALL SELECT MIN(created_epoch_ms) FROM studies)"),
            snapshotCount = scalar("SELECT COUNT(*) FROM snapshots") ?: 0,
            traceCount = scalar("SELECT COUNT(*) FROM traces") ?: 0,
            studySamples = if (runs.isEmpty()) emptyList() else db.list(
                "SELECT s.* FROM runs r JOIN samples s ON s.epoch_ms > r.start_epoch_ms " +
                    "AND s.epoch_ms < r.end_epoch_ms ORDER BY s.epoch_ms"
            ) { sampleRow() },
            limitedHistory = limited || samples.size > 10000,
        )
    }
}
