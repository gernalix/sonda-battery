package io.github.gernalix.sonda.data

import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import io.github.gernalix.sonda.Dashboard
import io.github.gernalix.sonda.core.Comparison
import io.github.gernalix.sonda.core.Estimate
import java.io.File
import java.io.OutputStream

/**
 * Build a new, standalone database in app-private storage. Never copy a live SQLite file
 * (which may have outstanding WAL pages or deleted content) to a document provider.
 * The repository serializes this operation with all collectors and manual changes.
 */
internal object SQLiteExport {
    private val tables = listOf("samples", "snapshots", "uid_stats", "uid_packages", "uid_processes",
        "traces", "trace_threads", "trace_rails", "studies", "runs")

    fun write(context: Context, archive: Archive, report: Dashboard, destination: () -> OutputStream) {
        val file = File.createTempFile("sonda-export-", ".sqlite", context.cacheDir)
        try {
            SQLiteDatabase.openOrCreateDatabase(file, null).use { target ->
                target.disableWriteAheadLogging()
                target.setForeignKeyConstraintsEnabled(true)
                target.rawQuery("PRAGMA journal_mode=DELETE", null).use {
                    check(it.moveToFirst() && it.getString(0).equals("delete", ignoreCase = true))
                }
                target.beginTransaction()
                try {
                    target.schema(context, "archive.sql")
                    target.schema(context, "report.sql")
                    target.version = SCHEMA_VERSION
                    for (table in tables) copy(archive.readableDatabase, target, table)
                    target.results(report)
                    target.setTransactionSuccessful()
                } finally {
                    target.endTransaction()
                }
                target.rawQuery("PRAGMA foreign_key_check", null).use { check(!it.moveToFirst()) }
                target.rawQuery("PRAGMA quick_check", null).use {
                    check(it.moveToFirst() && it.getString(0) == "ok") { "Controllo del database non riuscito." }
                }
            }
            // Only open the chosen document after a complete database passed the checks.
            file.inputStream().use { input ->
                destination().buffered().use { out -> check(input.copyTo(out) == file.length()) }
            }
        } finally {
            SQLiteDatabase.deleteDatabase(file)
        }
    }

    private fun copy(source: SQLiteDatabase, target: SQLiteDatabase, table: String) {
        source.rawQuery("SELECT * FROM $table", null).use { rows ->
            val count = rows.columnCount
            val params = List(count) { "?" }.joinToString(",")
            target.compileStatement("INSERT INTO $table VALUES ($params)").use { insert ->
                while (rows.moveToNext()) {
                    for (i in 0 until count) {
                        when (rows.getType(i)) {
                            Cursor.FIELD_TYPE_NULL -> insert.bindNull(i + 1)
                            Cursor.FIELD_TYPE_INTEGER -> insert.bindLong(i + 1, rows.getLong(i))
                            Cursor.FIELD_TYPE_FLOAT -> insert.bindDouble(i + 1, rows.getDouble(i))
                            Cursor.FIELD_TYPE_STRING -> insert.bindString(i + 1, rows.getString(i))
                            else -> error("Tipo di colonna inatteso.")
                        }
                    }
                    insert.execute()
                }
            }
        }
    }

    private fun SQLiteDatabase.results(s: Dashboard) {
        val p = s.prefs
        row("export_info", s.now.time, SCHEMA_VERSION, s.demo, s.range.start, s.range.end,
            p.recording, p.minutes, p.place.name, p.uidEnabled, s.permission, s.data.limitedHistory)
        val d = s.discharge
        row("selected_discharge", d.coveredMs, d.chargeMs, d.levelMs, d.excluded, d.sleepMs,
            d.totalMah, d.totalPoints, d.mahPerHour, d.pointsPerHour)
        for (f in s.foreground) row("selected_app_usage", f.packageName, s.labels[f.packageName], f.activeMs)
        fun compare(origin: String?, uid: Int?, c: Comparison) {
            row("selected_comparisons", origin, uid, c.kind.name, c.since, c.intervalEnd,
                c.elevatedSince, c.elevatedIntervals, c.observed, c.reference,
                c.mad, c.count, c.unusual, c.matchedContext, c.before, c.after)
        }
        s.anomaly?.let { compare(null, null, it) }
        for (ranking in s.rankings.values + s.cycles.values) {
            val range = ranking.range ?: continue
            val source = ranking.origin?.name ?: continue
            for ((index, u) in ranking.rows.withIndex()) {
                row("selected_uid", source, ranking.cumulative, index + 1, range.start, range.end,
                    ranking.duration, u.uid, s.label(u), u.mah, ranking.estimatedMs[u.identity], u.cpuMs,
                    u.awakeMs, u.alarms, u.jobs, u.jobMs, u.mobileBytes, u.wifiBytes, u.gpsMs,
                    u.bluetoothMs, u.foregroundMs)
                ranking.changes[u.identity]?.let { compare(source, u.uid, it) }
            }
        }
        for ((key, study) in s.studies) {
            for (r in study.results) {
                row("run_results", r.run.start.time, r.duration.takeIf { r.run.end != null }, r.screenFraction,
                    r.mahPerHour, r.pointsPerHour, r.exclusion?.name, r.pair)
            }
            fun estimate(unit: String, e: Estimate?) {
                if (e != null) row("ab_estimates", key, unit, e.n, e.saving, e.lower, e.upper)
            }
            estimate("mAh/h", study.energy)
            estimate("points/h", study.level)
        }
    }
}
