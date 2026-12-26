package io.github.gernalix.sonda.core

import org.junit.Assert.*
import org.junit.Test

class AttributionTest {
    @Test fun readsAndroidWithoutDoubleCountingSharedUidsOrOverlappingWakeLocks() {
        val parsed = BatteryCheckin.read(report.reader())
        assertEquals(4500, parsed.capacityMah)
        assertEquals("16", parsed.os)
        assertEquals(EPOCH + 3700000, parsed.time)
        val row = parsed.consumers.single()
        assertEquals(2, row.packages.size)
        assertEquals(12.34, row.mah!!, 0.0001)
        assertEquals(4500L, row.cpuMs)
        assertEquals(12000L, row.awakeMs)
        assertEquals(11L, row.alarms)
        assertEquals(8L, row.jobs)
        assertEquals(1000L, row.jobMs)
        assertEquals(300L, row.mobileBytes)
        assertEquals(700L, row.wifiBytes)
        assertEquals(27000L, row.gpsMs)
        assertEquals(7000L, row.bluetoothMs)
        assertEquals(7900L, row.foregroundMs)
        assertEquals(ProcessCpu("org.example.notes:sync", 1700), row.processes.single())
    }

    @Test fun handlesMissingEnergyAndRejectsInconsistentReports() {
        val parsed = BatteryCheckin.read(report.replace("12.34", "NaN").reader())
        assertNull(parsed.consumers.single().mah)
        assertTrue(parsed.ignoredLines > 0)
        for (invalid in listOf("Permission denied", "9,8,l,bt,x", "$report\n$report", "x".repeat(70000))) {
            assertThrows(IllegalArgumentException::class.java) { BatteryCheckin.read(invalid.reader()) }
        }
    }

    @Test fun sameCycleOnlyAndCounterResetsStayUnknown() {
        val a = stats()
        val b = stats(2, 27.0)
        val row = between(a, b)!!.consumers.single()
        assertEquals(17.0, row.mah!!, .01)
        assertEquals(4600L, row.processes.single().cpuMs)
        assertEquals(10_000L, row.cpuMs)
        assertNull(between(a, b.copy(cycleStart = EPOCH + 100)))
        assertNull(between(a, b.copy(origin = Origin.ADB)))
        assertNull(between(b, a))
        assertNull(between(a, stats(2, 4.0))!!.consumers.single().mah)
        assertNull(between(a, b.copy(consumers = listOf(Consumer(10101, listOf("org.other"))))))
    }

    @Test fun refusesToApportionACycleIntoArbitraryWindow() {
        val f = intervals(listOf(stats(1), stats(2, 15.0), stats(3, 25.0)))
        val r = TimeRange(EPOCH + HOUR + 1, EPOCH + 3 * HOUR)
        assertEquals(10.0, rank(f, r).rows.single().mah!!, .01)
        assertTrue(rank(f, TimeRange(EPOCH, EPOCH + HOUR)).rows.isEmpty())
        val cycle = rank(f, r, stats(3, 25.0))
        assertTrue(cycle.cumulative)
        assertEquals(25.0, cycle.rows.single().mah!!, .01)
    }

    @Test fun detectsVersionRegressionOnlyWhenContextIsStable() {
        val series = (0..6).map { stats(it, it * 5.0) } + stats(7, 37.0, "2.0") + stats(8, 58.0, "2.0")
        val changes = regressions(intervals(series), EPOCH)
        val c = changes.getValue(Identity(10101, listOf("org.example.app")))
        assertEquals(ChangeKind.APP_UPDATE, c.kind)
        assertTrue(c.unusual)
        assertEquals("1.0", c.before)
        assertEquals("2.0", c.after)
        assertEquals(5.0, c.reference, .01)
        assertTrue(regressions(intervals(series.mapIndexed { i, s ->
            if (i > 6) s.copy(context = sample().copy(place = Place.HOME).context) else s
        }), EPOCH).isEmpty())
    }

    @Test fun distinguishesOsUpdateAndDoesNotCompareAcrossTwoUpdates() {
        val earlier = (0..6).map { stats(it, it * 5.0) }
        val newer = listOf(stats(7, 37.0), stats(8, 58.0)).map { it.copy(os = "17") }
        val changes = regressions(intervals(earlier + newer), EPOCH)
        assertEquals(ChangeKind.OS_UPDATE, changes.getValue(Identity(10101, listOf("org.example.app"))).kind)
        val two = newer.map { s -> s.copy(consumers = s.consumers.map { it.copy(version = "3.0") }) }
        assertTrue(regressions(intervals(earlier + two), EPOCH).isEmpty())
    }

    @Test fun reusingUidDoesNotTransferHistoryOrTimeCoverage() {
        val first = between(stats(0, 0.0), stats(1, 3.0))!!
        val other = first.consumers.single().copy(packages = listOf("org.example.new"), mah = 12.0)
        val next = first.copy(range = TimeRange(EPOCH + HOUR, EPOCH + 2 * HOUR), consumers = listOf(other))
        val result = rank(listOf(first, next), TimeRange(EPOCH, EPOCH + 2 * HOUR))
        assertEquals(2, result.rows.size)
        assertEquals(HOUR, result.estimatedMs[other.identity])
        assertEquals(HOUR, result.estimatedMs[first.consumers.first().identity])
        assertEquals(12.0, result.rows.first().mah!!, .001)
    }
}
