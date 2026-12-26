package io.github.gernalix.sonda.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import io.github.gernalix.sonda.core.*
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.ByteArrayOutputStream
import java.io.Writer
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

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
) {
    val active get() = runs.firstOrNull { it.end == null }
}

/** App-private SQLite. Raw shell output and trace packets never reach the database. */
class Archive(context: Context, name: String? = "sonda.db") : SQLiteOpenHelper(context, name, null, 1) {
    private val format = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val tables = listOf("samples", "snapshots", "traces", "studies", "runs")

    override fun onConfigure(db: SQLiteDatabase) {
        db.rawQuery("PRAGMA secure_delete=ON", null).use { it.moveToFirst() }
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE samples (epoch_ms INTEGER PRIMARY KEY, payload TEXT NOT NULL)")
        db.execSQL("CREATE TABLE snapshots (epoch_ms INTEGER NOT NULL, origin TEXT NOT NULL, cycle_start_epoch_ms INTEGER NOT NULL, payload BLOB NOT NULL, PRIMARY KEY(epoch_ms,origin))")
        db.execSQL("CREATE TABLE traces (epoch_ms INTEGER PRIMARY KEY, payload TEXT NOT NULL)")
        db.execSQL("CREATE TABLE studies (epoch_ms INTEGER PRIMARY KEY, payload TEXT NOT NULL)")
        db.execSQL("CREATE TABLE runs (epoch_ms INTEGER PRIMARY KEY, study INTEGER NOT NULL, end_epoch_ms INTEGER, active INTEGER NOT NULL, payload TEXT NOT NULL)")
        db.execSQL("CREATE UNIQUE INDEX one_active ON runs(active) WHERE active=1")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        error("Migrazione dello storico non disponibile.")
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

    private inline fun <reified T> insert(table: String, time: Long, item: T, replace: Boolean = false) {
        val values = ContentValues().apply {
            put("epoch_ms", time)
            put("payload", format.encodeToString(item))
        }
        if (replace) writableDatabase.replaceOrThrow(table, null, values)
        else writableDatabase.insertOrThrow(table, null, values)
    }

    fun save(sample: Sample) = insert("samples", sample.time, sample, true)
    fun save(trace: TraceSummary) = insert("traces", trace.time, trace)
    fun save(study: Study) = insert("studies", study.id, study)
    fun save(snapshot: Snapshot): Boolean {
        val packed = ByteArrayOutputStream()
        GZIPOutputStream(packed).bufferedWriter().use { it.write(format.encodeToString(snapshot)) }
        require(packed.size() < 1_000_000) { "Report troppo ampio per una lettura singola." }
        val values = ContentValues().apply {
            put("epoch_ms", snapshot.time)
            put("origin", snapshot.origin.name)
            put("cycle_start_epoch_ms", snapshot.cycleStart)
            put("payload", packed.toByteArray())
        }
        return writableDatabase.insertWithOnConflict("snapshots", null, values, SQLiteDatabase.CONFLICT_IGNORE) != -1L
    }

    fun save(run: Run) {
        val values = ContentValues().apply {
            put("epoch_ms", run.start.time)
            put("study", run.studyId)
            put("end_epoch_ms", run.end?.time)
            put("active", if (run.end == null) 1 else 0)
            put("payload", format.encodeToString(run))
        }
        if (run.end == null) writableDatabase.insertOrThrow("runs", null, values)
        else check(writableDatabase.update("runs", values, "epoch_ms=? AND active=1", arrayOf(run.start.time.toString())) == 1)
    }

    fun active(): Run? = read<Run>("runs", "active=1").firstOrNull()
    fun study(id: Long): Study? = read<Study>("studies", "epoch_ms=$id").firstOrNull()
    fun cancelActive() { writableDatabase.delete("runs", "active=1", null) }
    fun deleteStudy(id: Long) = atomic {
        val key = arrayOf(id.toString())
        writableDatabase.delete("runs", "study=?", key)
        writableDatabase.delete("studies", "epoch_ms=?", key)
    }

    fun clear() {
        atomic { tables.forEach { writableDatabase.delete(it, null, null) } }
        writableDatabase.execSQL("VACUUM")
    }

    private fun scalar(sql: String) = readableDatabase.rawQuery(sql, null).use {
        if (it.moveToFirst() && !it.isNull(0)) it.getLong(0) else null
    }

    fun lastLocalSnapshot() = scalar("SELECT MAX(epoch_ms) FROM snapshots WHERE origin='SHIZUKU'")
    fun lastSample() = scalar("SELECT MAX(epoch_ms) FROM samples")

    private inline fun <reified T> read(table: String, condition: String, max: Int = 10000): List<T> {
        val out = ArrayList<T>()
        readableDatabase.rawQuery("SELECT payload FROM $table WHERE $condition ORDER BY epoch_ms DESC LIMIT $max", null).use {
            while (it.moveToNext()) {
                val raw = if (table == "snapshots") unpack(it.getBlob(0)) else it.getString(0)
                out.add(format.decodeFromString<T>(raw))
            }
        }
        out.reverse()
        return out
    }

    private fun unpack(bytes: ByteArray) = GZIPInputStream(bytes.inputStream()).bufferedReader().use { it.readText() }

    fun load(range: TimeRange): ArchiveData {
        val from = range.start - 30 * DAY
        val history = "epoch_ms BETWEEN $from AND ${range.end}"
        return ArchiveData(
            samples = read("samples", history),
            snapshots = read("snapshots", history, 360),
            traces = read<TraceSummary>("traces", "1", 50).reversed(),
            studies = read<Study>("studies", "1").reversed(),
            runs = read("runs", "1"),
            sampleCount = scalar("SELECT COUNT(*) FROM samples") ?: 0,
            firstTime = scalar("SELECT MIN(epoch_ms) FROM (SELECT MIN(epoch_ms) AS epoch_ms FROM samples UNION ALL SELECT MIN(epoch_ms) FROM snapshots)"),
            snapshotCount = scalar("SELECT COUNT(*) FROM snapshots") ?: 0,
            traceCount = scalar("SELECT COUNT(*) FROM traces") ?: 0,
        )
    }

    /** Export is opt-in. JSON contains package names and experiment labels, CSV contains only readings. */
    fun export(out: Writer, csv: Boolean) {
        if (csv) {
            out.write("epoch_ms,level_pct,charge_uAh,current_uA,voltage_mV,temp_deci_C,plugged,screen,network,cell_0_4,wifi_0_4,brightness_pct,saver,idle,elapsed_ms,uptime_ms,boot\n")
            readableDatabase.rawQuery("SELECT payload FROM samples ORDER BY epoch_ms", null).use { rows ->
                while (rows.moveToNext()) {
                    val p = format.decodeFromString<Sample>(rows.getString(0))
                    out.write(listOf(p.time, p.level, p.chargeUah, p.currentUa, p.voltageMv, p.tempDeciC, p.plugged,
                        p.screen, p.link, p.cellSignal, p.wifiSignal, p.brightness, p.saver, p.idle, p.elapsed,
                        p.uptime, p.boot).joinToString(",") { it?.toString().orEmpty() })
                    out.write("\n")
                }
            }
            return
        }
        out.write("{\"format\":\"sonda-1\"")
        for (table in tables) {
            out.write(",\"$table\":[")
            readableDatabase.rawQuery("SELECT payload, epoch_ms FROM $table ORDER BY epoch_ms", null).use { rows ->
                while (rows.moveToNext()) {
                    if (!rows.isFirst) out.write(",")
                    if (table == "snapshots") {
                        out.write("{\"epochMs\":${rows.getLong(1)},")
                        out.write(unpack(rows.getBlob(0)).removePrefix("{"))
                    } else out.write(rows.getString(0))
                }
            }
            out.write("]")
        }
        out.write("}\n")
    }
}
