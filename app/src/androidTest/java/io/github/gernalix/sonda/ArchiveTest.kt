package io.github.gernalix.sonda

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.gernalix.sonda.core.*
import io.github.gernalix.sonda.data.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.util.TimeZone

@RunWith(AndroidJUnit4::class)
class ArchiveTest {
    private val context: Context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val epoch = 1_798_123_456_789L

    private fun Archive.populate(data: ArchiveData) = atomic {
        data.samples.forEach { save(it) }
        data.snapshots.forEach { assertTrue(save(it)) }
        data.traces.forEach { save(it) }
        data.studies.forEach { save(it) }
        data.runs.forEach { save(it.copy(end = null)); save(it) }
    }

    private fun SQLiteDatabase.scalar(sql: String): String = rawQuery(sql, null).use {
        assertTrue(it.moveToFirst())
        it.getString(0)
    }

    @Test fun epochMillisecondsSurviveTimeZoneChangeAndPortableSqliteExport() {
        val data = Example.create(epoch)
        val example = demoDashboard(epoch)
        val original = TimeZone.getDefault()
        val file = File.createTempFile("test-history-", ".sqlite", context.cacheDir)
        try {
            Archive(context, null).use { store ->
                store.populate(data)
                val old = epoch - 180 * DAY
                store.save(data.samples.first().copy(time = old, currentUa = null))
                store.save(data.snapshots.first().copy(cycleStart = old, context = null, origin = Origin.ADB))
                assertFalse(store.save(data.snapshots.last()))
                TimeZone.setDefault(TimeZone.getTimeZone("Pacific/Auckland"))
                val loaded = store.load(TimeRange(epoch - DAY, epoch))
                assertEquals(data.samples, loaded.samples.takeLast(data.samples.size))
                assertEquals(data.snapshots, loaded.snapshots)
                assertEquals(data.runs, loaded.runs)
                assertEquals(data.traces, loaded.traces)
                assertEquals(data.studies, loaded.studies)
                assertEquals(old, loaded.firstTime)
                SQLiteExport.write(context, store, example) { file.outputStream() }
                store.clear()
                val cleared = store.load(TimeRange(old, epoch))
                assertFalse(cleared.hasData)
                assertTrue(cleared.runs.isEmpty())
            }
            // Only one file is available here. The original source has been emptied and closed.
            assertEquals("SQLite format 3", file.inputStream().use { String(it.readNBytesCompat(15)) })
            SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READONLY).use { db ->
                assertEquals("ok", db.scalar("PRAGMA integrity_check"))
                assertEquals("0", db.scalar("SELECT count(*) FROM pragma_foreign_key_check"))
                assertEquals("0", db.scalar("SELECT count(*) FROM sqlite_master WHERE lower(sql) LIKE '%blob%'"))
                assertEquals("integer", db.scalar("SELECT typeof(epoch_ms) FROM samples LIMIT 1"))
                assertEquals(epoch.toString(), db.scalar("SELECT max(epoch_ms) FROM samples"))
                assertEquals((epoch - 180 * DAY).toString(), db.scalar("SELECT min(epoch_ms) FROM samples"))
                assertEquals("null", db.scalar("SELECT typeof(current_ua) FROM samples ORDER BY epoch_ms LIMIT 1"))
                assertEquals("14", db.scalar("SELECT count(*) FROM snapshots"))
                assertEquals("84", db.scalar("SELECT count(*) FROM uid_stats"))
                assertEquals("84", db.scalar("SELECT count(*) FROM uid_packages"))
                assertEquals("168", db.scalar("SELECT count(*) FROM uid_processes"))
                assertEquals("72", db.scalar("SELECT count(*) FROM uid_intervals"))
                assertEquals("144", db.scalar("SELECT count(*) FROM uid_process_intervals"))
                assertEquals("113", db.scalar("SELECT count(*) FROM discharge_intervals"))
                db.rawQuery("SELECT sum(estimated_mah) FROM uid_intervals WHERE uid=10102", null).use {
                    assertTrue(it.moveToFirst())
                    assertEquals(127.0, it.getDouble(0), 0.000001)
                }
                assertEquals("0", db.scalar(
                    "SELECT count(*) FROM uid_intervals WHERE origin='ADB'"))
                assertEquals("org.example.notes", db.scalar("SELECT packages FROM uid_history_named WHERE uid=10102 LIMIT 1"))
                assertEquals("4", db.scalar("SELECT count(*) FROM trace_threads"))
                assertEquals("3", db.scalar("SELECT count(*) FROM trace_rails"))
                assertEquals("2544000000", db.scalar("SELECT cpu_ns FROM process_cpu WHERE uid=10102"))
                assertEquals(data.traces.single().captureStartEpochMs.toString(),
                    db.scalar("SELECT capture_start_epoch_ms FROM traces"))
                assertEquals(data.runs.first().end!!.time.toString(), db.scalar("SELECT min(end_epoch_ms) FROM runs"))
                assertEquals("8", db.scalar("SELECT count(*) FROM run_results"))
                assertEquals("4", db.scalar("SELECT pairs FROM ab_estimates WHERE unit='mAh/h'"))
                assertEquals("6", db.scalar("SELECT count(*) FROM selected_app_usage"))
                assertEquals("12", db.scalar("SELECT count(*) FROM selected_uid"))
                assertEquals("1", db.scalar("SELECT unusual FROM selected_comparisons WHERE uid=10102"))
                assertEquals(epoch.toString(), db.scalar("SELECT exported_epoch_ms FROM export_info"))
            }
        } finally {
            TimeZone.setDefault(original)
            SQLiteDatabase.deleteDatabase(file)
        }
    }

    private fun java.io.InputStream.readNBytesCompat(size: Int) = ByteArray(size).also {
        java.io.DataInputStream(this).readFully(it)
    }

    @Test fun partialExportFailureLeavesPrivateHistoryUntouched() {
        Archive(context, null).use { store ->
            val data = Example.create(epoch)
            store.populate(data)
            val error = runCatching {
                SQLiteExport.write(context, store, demoDashboard(epoch)) {
                    object : OutputStream() {
                        override fun write(b: Int) { throw IOException("Storage unavailable") }
                    }
                }
            }.exceptionOrNull()
            assertTrue(error is IOException)
            assertEquals(epoch, store.lastSample())
            assertEquals(data.snapshots, store.load(TimeRange(epoch - DAY, epoch)).snapshots)
        }
    }

    @Test fun experimentChecksAllIntermediateReadingsIndependentlyOfChartDates() {
        val example = Example.create(epoch)
        val session = example.runs.first()
        Archive(context, null).use { store ->
            store.save(example.studies.first())
            store.save(session.copy(end = null))
            store.save(session.start.copy(time = session.start.time + 30 * MINUTE, plugged = true))
            store.save(session)
            for (end in listOf(epoch, epoch - 160 * DAY, epoch + 160 * DAY)) {
                val data = store.load(TimeRange(end - HOUR, end))
                val report = studyReport(data.studies.first(), data.runs, data.studySamples)
                assertEquals(Exclusion.POWER, report.results.single().exclusion)
            }
        }
    }

    @Test fun sourceClockAndNullMeasurementsArePreservedWithoutOpaquePayloads() {
        val seed = Example.create(epoch).snapshots.last()
        val measured = seed.copy(origin = Origin.SHIZUKU, observedEpochMs = epoch + 487_321,
            consumers = listOf(Consumer(10101, listOf("org.example.one", "org.example.two"), cpuMs = 1200)))
        val imported = measured.copy(origin = Origin.ADB, context = null, observedEpochMs = null)
        Archive(context, null).use { store ->
            assertTrue(store.save(measured))
            assertTrue(store.save(imported))
            val data = store.load(TimeRange(epoch - DAY, epoch + HOUR))
            assertEquals(listOf(imported, measured), data.snapshots)
            val db = store.readableDatabase
            assertEquals("DEVICE", db.scalar("SELECT clock_source FROM snapshots WHERE origin='SHIZUKU'"))
            assertEquals("CYCLE", db.scalar("SELECT clock_source FROM snapshots WHERE origin='ADB'"))
            assertEquals("null", db.scalar("SELECT typeof(estimated_mah) FROM uid_stats LIMIT 1"))
            assertEquals("2", db.scalar("SELECT count(*) FROM uid_history_named"))
            assertEquals("4", db.scalar("SELECT count(*) FROM uid_packages"))
        }
    }

    @Test fun noPartialWritesAndUniqueActiveSession() {
        val example = Example.create(epoch)
        Archive(context, null).use { store ->
            store.save(example.studies.first())
            val a = example.runs.first().copy(end = null)
            val b = example.runs[1].copy(end = null)
            store.save(a)
            val failure = runCatching {
                store.atomic {
                    save(example.samples.first())
                    save(b)
                }
            }
            assertTrue(failure.isFailure)
            assertEquals(a, store.active())
            assertEquals(a.start.time, store.lastSample())
            store.cancelActive()
            assertNull(store.active())
        }
    }

    @Test fun sqlIntervalsFollowTheSameExclusionsAndDifferencesAsTheEngine() {
        val data = Example.create(epoch)
        Archive(context, null).use { store ->
            val db = store.writableDatabase
            db.schema(context, "report.sql")
            fun reader(n: Int) = data.samples.first().copy(
                time = epoch + n * HOUR, elapsed = n * HOUR, uptime = n * HOUR / 2,
                boot = 1, level = 90 - n, chargeUah = 3_900_000L - n * 100_000L, plugged = false)
            val samples = listOf(reader(0), reader(1), reader(2).copy(plugged = true),
                reader(3), reader(4).copy(plugged = null), reader(5),
                reader(6).copy(level = 95), reader(7).copy(boot = 2),
                reader(8).copy(boot = 2, time = epoch + 8 * HOUR + 2 * MINUTE),
                reader(9).copy(boot = 2), reader(13).copy(boot = 2, chargeUah = null),
                reader(14).copy(boot = 2))
            samples.forEach { store.save(it) }
            val segments = samples.zipWithNext(::segment)
            db.rawQuery("SELECT * FROM discharge_intervals ORDER BY start_epoch_ms", null).use { rows ->
                assertEquals(segments.size, rows.count)
                for (s in segments) {
                    assertTrue(rows.moveToNext())
                    assertEquals(s.first.time, rows.getLong(0))
                    assertEquals(s.last.time, rows.getLong(1))
                    assertEquals(s.duration, rows.getLong(2))
                    assertEquals(s.gap?.name, if (rows.isNull(3)) null else rows.getString(3))
                    assertEquals(s.mah, if (rows.isNull(4)) null else rows.getDouble(4))
                    assertEquals(s.points, if (rows.isNull(5)) null else rows.getInt(5))
                    assertEquals(s.sleepMs, if (rows.isNull(6)) null else rows.getLong(6))
                }
            }

            val originals = data.snapshots.take(8)
            // A missing UID must break a sequence. Also exercise UID reuse, a reset and clock drift.
            val history = originals.mapIndexed { i, item ->
                val old = item.consumers.first()
                val row = when (i) {
                    2 -> old.copy(mah = 0.1)
                    3 -> old.copy(uid = 10999)
                    5 -> old.copy(packages = listOf("org.example.replaced"))
                    else -> old
                }
                item.copy(consumers = listOf(row),
                    observedEpochMs = item.time + if (i == 7) 2 * MINUTE else 0L)
            } + originals.take(3).mapIndexed { i, item ->
                item.copy(origin = Origin.ADB, cycleStart = item.cycleStart + if (i == 2) 1L else 0L)
            }
            history.forEach { assertTrue(store.save(it)) }
            val frames = intervals(history)
            assertEquals(frames.sumOf { it.consumers.size }.toString(), db.scalar("SELECT count(*) FROM uid_intervals"))
            for (frame in frames) for (user in frame.consumers) {
                val where = "WHERE origin=? AND uid=? AND start_epoch_ms=? AND end_epoch_ms=?"
                val args = arrayOf(frame.origin.name, user.uid.toString(), frame.range.start.toString(), frame.range.end.toString())
                db.rawQuery("SELECT estimated_mah, cpu_ms, battery_ms FROM uid_intervals $where", args).use { rows ->
                    assertEquals(1, rows.count)
                    assertTrue(rows.moveToFirst())
                    assertEquals(user.mah, if (rows.isNull(0)) null else rows.getDouble(0))
                    assertEquals(user.cpuMs, if (rows.isNull(1)) null else rows.getLong(1))
                    assertEquals(frame.batteryMs, rows.getLong(2))
                }
                db.rawQuery("SELECT process_name, cpu_ms FROM uid_process_intervals $where", args).use { rows ->
                    val actual = mutableListOf<ProcessCpu>()
                    while (rows.moveToNext()) actual.add(ProcessCpu(rows.getString(0), rows.getLong(1)))
                    assertEquals(user.processes.sortedBy { it.name }, actual.sortedBy { it.name })
                }
            }
        }
    }

    @Test fun noInternetOrLocationPermission() {
        @Suppress("DEPRECATION")
        val manifest = context.packageManager.getPackageInfo(context.packageName,
            android.content.pm.PackageManager.GET_PERMISSIONS)
        val permissions = manifest.requestedPermissions.orEmpty().toSet()
        assertFalse("android.permission.INTERNET" in permissions)
        assertFalse("android.permission.ACCESS_FINE_LOCATION" in permissions)
        assertFalse("android.permission.ACCESS_COARSE_LOCATION" in permissions)
        assertFalse("android.permission.QUERY_ALL_PACKAGES" in permissions)
        assertFalse("android.permission.WAKE_LOCK" in permissions)
    }
}
