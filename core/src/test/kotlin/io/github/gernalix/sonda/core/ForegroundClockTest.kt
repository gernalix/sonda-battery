package io.github.gernalix.sonda.core

import org.junit.Assert.*
import org.junit.Test

class ForegroundClockTest {
    private val range = TimeRange(EPOCH, EPOCH + HOUR)

    @Test fun delayedStopOfFirstActivityDoesNotHideItsSuccessor() {
        val clock = ForegroundClock(range)
        clock.resume(EPOCH - MINUTE, "app", "first")
        clock.resume(EPOCH + MINUTE, "app", "next")
        clock.pause(EPOCH + 2 * MINUTE, "app", "first")
        clock.pause(EPOCH + 3 * MINUTE, "app", "first")
        clock.pause(EPOCH + 4 * MINUTE, "app", "next")
        assertEquals(listOf(Foreground("app", 4 * MINUTE)), clock.finish())
    }

    @Test fun screenOffAndWindowBoundariesClipConcurrentApps() {
        val clock = ForegroundClock(range)
        clock.resume(EPOCH - MINUTE, "old", null)
        clock.stopAll(EPOCH - 1)
        clock.resume(EPOCH + 1, "a", null)
        clock.resume(EPOCH + 20, "b", "second")
        clock.stopAll(EPOCH + 100)
        clock.resume(range.end - 50, "a", "new")
        assertEquals(listOf(Foreground("a", 149), Foreground("b", 80)), clock.finish())
    }
}
