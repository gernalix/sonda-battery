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

    @Test fun observedIncreaseStopsAtPreviousNormalOrVersionBoundary() {
        val baseline = (0..6).map { stats(it, it * 5.0) }
        val newer = listOf(stats(7, 37.0, "2"), stats(8, 58.0, "2"), stats(9, 80.0, "2"))
        val change = regressions(intervals(baseline + newer), EPOCH).values.single()
        assertEquals(ChangeKind.APP_UPDATE, change.kind)
        assertEquals(2, change.elevatedIntervals)
        assertEquals(EPOCH + 7 * HOUR, change.elevatedSince)
        val returned = regressions(intervals(baseline + newer + stats(10, 85.0, "2")), EPOCH).values.single()
        assertFalse(returned.unusual)
        assertNull(returned.elevatedSince)
    }

    @Test fun chartOnlyLinksReadingsToCompleteIntervalsInsideWindow() {
        val start = EPOCH + HOUR
        val all = TimeRange(start, start + 2 * HOUR)
        val reports = listOf(stats(2, 15.0), stats(3, 25.0), stats(1, 10.0))
        val hit = atReading(reports, all, start + HOUR / 2)
        assertEquals(5.0, hit.single().consumers.single().mah!!, .001)
        assertEquals(hit, atReading(reports, all, start))
        assertEquals(hit, atReading(reports, all, start + HOUR))
        assertTrue(atReading(reports, all.copy(start = start + 1), start + HOUR / 2).isEmpty())
        assertTrue(atReading(reports, all, start + 3 * HOUR).isEmpty())
        assertTrue(atReading(reports.mapIndexed { i, s -> if (i == 0) s.copy(origin = Origin.ADB) else s },
            all.copy(end = start + HOUR), start + HOUR / 2).isEmpty())
    }

    @Test fun deviceTimestampTakesPrecedenceOverReconstructedClockAndDetectsClockJumps() {
        val now = EPOCH + 4_123_456
        val p = BatteryCheckin.read("# sonda_epoch_ms=$now\n$report".reader())
        assertEquals(now, p.time)
        assertEquals(now, p.observedEpochMs)
        assertEquals(3700000L, p.elapsedMs)
        val later = p.copy(observedEpochMs = now + HOUR, elapsedMs = p.elapsedMs + HOUR,
            batteryMs = p.batteryMs + HOUR)
        assertEquals(HOUR, between(p, later)!!.range.length)
        assertNull(between(p.copy(observedEpochMs = null), later))
        assertNull(between(p, later.copy(observedEpochMs = now + HOUR + 2 * MINUTE)))
        for (invalid in listOf("0", (now / 1000).toString(), "not-a-number", (EPOCH - 1).toString())) {
            assertThrows(IllegalArgumentException::class.java) {
                BatteryCheckin.read("# sonda_epoch_ms=$invalid\n$report".reader())
            }
        }
    }

    @Test fun keepsEveryProcessInTheReportForSqlite() {
        val extras = (1..80).joinToString("\n") { "9,10101,l,pr,worker$it,100,200,0,1" }
        val snapshot = BatteryCheckin.read("$report\n$extras".reader())
        assertEquals(81, snapshot.consumers.single().processes.size)
    }
}
