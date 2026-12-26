package io.github.gernalix.sonda

import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.gernalix.sonda.core.*
import io.github.gernalix.sonda.data.Archive
import io.github.gernalix.sonda.data.Example
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.StringWriter
import java.util.TimeZone

@RunWith(AndroidJUnit4::class)
class ArchiveTest {
    private val context: Context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val epoch = 1_798_123_456_789L

    @Test fun epochMillisecondsRoundTripSqliteJsonAndCsv() {
        val data = Example.create(epoch)
        val p = data.samples.last()
        val snapshot = data.snapshots.last()
        val trace = data.traces.single()
        val study = data.studies.single()
        val run = data.runs.first()
        Archive(context, null).use { store ->
            store.atomic {
                save(p)
                assertTrue(save(snapshot))
                assertFalse(save(snapshot))
                save(trace)
                save(study)
                save(run.copy(end = null))
                save(run)
            }
            store.readableDatabase.rawQuery("SELECT epoch_ms, typeof(epoch_ms) FROM samples", null).use {
                assertTrue(it.moveToFirst())
                assertEquals(epoch, it.getLong(0))
                assertEquals("integer", it.getString(1))
            }
            val original = TimeZone.getDefault()
            try {
                TimeZone.setDefault(TimeZone.getTimeZone("Pacific/Auckland"))
                val loaded = store.load(TimeRange(epoch - DAY, epoch))
                assertEquals(p, loaded.samples.single())
                assertEquals(snapshot, loaded.snapshots.single())
                assertEquals(run, loaded.runs.single())
                assertEquals(trace, loaded.traces.single())
                assertEquals(study, loaded.studies.single())
                val out = StringWriter()
                store.export(out, csv = false)
                val root = JSONObject(out.toString())
                val reading = root.getJSONArray("samples").getJSONObject(0)
                assertTrue(reading.get("epochMs") is Long)
                assertEquals(epoch, reading.getLong("epochMs"))
                assertEquals(snapshot.cycleStart, root.getJSONArray("snapshots").getJSONObject(0).getLong("cycleStartEpochMs"))
                assertEquals(epoch, root.getJSONArray("snapshots").getJSONObject(0).getLong("epochMs"))
                assertEquals(trace.time, root.getJSONArray("traces").getJSONObject(0).getLong("epochMs"))
                assertEquals(study.id, root.getJSONArray("studies").getJSONObject(0).getLong("createdEpochMs"))
                val result = root.getJSONArray("runs").getJSONObject(0)
                assertEquals(run.start.time, result.getJSONObject("start").getLong("epochMs"))
                assertEquals(run.end!!.time, result.getJSONObject("end").getLong("epochMs"))
                val csv = StringWriter()
                store.export(csv, csv = true)
                assertTrue(csv.toString().startsWith("epoch_ms,"))
                assertEquals(epoch.toString(), csv.toString().lines()[1].substringBefore(','))
                assertFalse(csv.toString().contains("org.example."))
            } finally {
                TimeZone.setDefault(original)
            }
            store.clear()
            val cleared = store.load(TimeRange(epoch - DAY, epoch))
            assertEquals(0, cleared.sampleCount)
            assertEquals(0, cleared.traceCount)
            assertTrue(cleared.studies.isEmpty() && cleared.runs.isEmpty() && cleared.snapshots.isEmpty())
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
            assertEquals(null, store.lastSample())
            store.cancelActive()
            assertNull(store.active())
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
