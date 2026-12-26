package io.github.gernalix.sonda.core

import org.junit.Assert.*
import org.junit.Test

class DischargeTest {
    private val range = TimeRange(EPOCH, EPOCH + 24 * HOUR)

    @Test fun respectsWindowAndUnits() {
        val d = discharge(listOf(sample(2), sample(), sample(1), sample(1)), TimeRange(EPOCH, EPOCH + HOUR))
        assertEquals(2, d.samples.size)
        assertEquals(HOUR, d.coveredMs)
        assertEquals(2.0, d.pointsPerHour!!, .0001)
        assertEquals(100.0, d.mahPerHour!!, .0001)
        assertEquals(83.3333, d.sleepPercent!!, .001)
    }

    @Test fun rejectsRebootClockAndCharging() {
        val a = sample()
        val b = sample(1)
        assertEquals(Gap.POWER, segment(a, b.copy(plugged = true)).gap)
        assertEquals(Gap.MISSING, segment(a, b.copy(plugged = null)).gap)
        assertEquals(Gap.RISE, segment(a, b.copy(chargeUah = 4_500_000)).gap)
        assertEquals(Gap.RISE, segment(a, b.copy(level = 99)).gap)
        assertEquals(Gap.REBOOT, segment(a, b.copy(boot = 2)).gap)
        assertEquals(Gap.REBOOT, segment(a, b.copy(elapsed = 0)).gap)
        assertEquals(Gap.CLOCK, segment(a, b.copy(time = a.time + 80_000)).gap)
        assertEquals(Gap.LONG, segment(a, sample(6)).gap)
    }

    @Test fun noChargeCounterDoesNotBecomeZero() {
        val d = discharge(listOf(sample().copy(chargeUah = null), sample(1)), range)
        assertNull(d.totalMah)
        assertNull(d.mahPerHour)
        assertEquals(2, d.totalPoints)
        assertNull(discharge(emptyList(), range).sleepPercent)
        assertNull(discharge(listOf(sample()), range).pointsPerHour)
    }

    @Test fun ratesUseOnlyTimeCoveredByThatSensor() {
        val d = discharge(listOf(sample(), sample(1), sample(2).copy(chargeUah = null), sample(3)), range)
        assertEquals(HOUR, d.chargeMs)
        assertEquals(3 * HOUR, d.levelMs)
        assertEquals(100.0, d.mahPerHour!!, .001)
    }

    @Test fun usesOnlyLikeForLikeHistoryAndMedian() {
        val all = (0L..6L).map { sample(it) } + sample(7).copy(chargeUah = 3_000_000)
        val change = batteryComparison(all, range)!!
        assertEquals(6, change.count)
        assertEquals(100.0, change.reference, .01)
        assertTrue(change.unusual)
        assertEquals(EPOCH + 6 * HOUR, change.since)
        assertNull(batteryComparison(all.take(5), range))
        assertNull(batteryComparison(all.mapIndexed { i, s -> if (i < 5) s.copy(link = Link.CELL) else s }, range))
        assertEquals(2.5, median(listOf(4.0, 1.0, 2.0, 3.0)), .0001)
    }

    @Test fun doesNotUseFutureData() {
        val all = (0L..7L).map { sample(it) }
        assertNull(batteryComparison(all, TimeRange(EPOCH, EPOCH + 3 * HOUR)))
    }

    @Test fun inconsistentFlatGaugeDoesNotReportZeroDrain() {
        val d = discharge(listOf(sample(), sample(1, 0), sample(2, 0)), range)
        assertNull(d.totalMah)
        assertNull(d.mahPerHour)
        assertEquals(2.0, d.pointsPerHour!!, .001)
    }

    @Test fun sustainedIncreaseHasAnObservedStartAndNeverUsesOlderThanThirtyDays() {
        val normal = (0L..8L).map { sample(it) }
        val high = normal + sample(9).copy(chargeUah = 2_900_000) + sample(10).copy(chargeUah = 2_600_000)
        val change = batteryComparison(high, range)!!
        assertEquals(EPOCH + 8 * HOUR, change.elevatedSince)
        assertEquals(2, change.elevatedIntervals)
        assertEquals(EPOCH + 10 * HOUR, change.intervalEnd)
        val at = 31 * 24L
        val later = listOf(sample(at, 1000), sample(at + 1, 1000))
        assertNull(batteryComparison(normal + later, TimeRange(EPOCH, EPOCH + 32 * DAY)))
    }
}
