package io.github.gernalix.sonda.core

import org.junit.Assert.*
import org.junit.Test

class PerfettoTest {
    private fun varint(number: Long): ByteArray {
        var n = number
        val bytes = ArrayList<Byte>()
        do {
            val low = n and 127
            n = n ushr 7
            bytes.add((low + if (n != 0L) 128L else 0L).toByte())
        } while (n > 0)
        return bytes.toByteArray()
    }
    private fun num(key: Int, n: Long) = varint(key * 8L) + varint(n)
    private fun field(key: Int, content: ByteArray) = varint(key * 8L + 2) + varint(content.size.toLong()) + content
    private fun text(key: Int, value: String) = field(key, value.toByteArray())
    private fun packet(key: Int, content: ByteArray) = field(1, field(key, content))
    private fun event(t: Long, prev: Long, next: Long) =
        field(2, num(1, t) + field(4, num(2, prev) + num(6, next) + text(5, "worker")))
    private fun parse(bytes: ByteArray) = Perfetto.read(bytes.inputStream(), EPOCH)

    @Test fun resolvesPidTidRailAndExcludesIdle() {
        val proc = packet(2, field(1, num(1, 21) + num(5, 10101) + text(3, "org.example")) +
            field(2, num(1, 34) + num(3, 21) + text(2, "worker")))
        val events = packet(1, num(1, 0) + event(100L, 0, 34) + event(1100L, 34, 0) +
            event(5100L, 0, 34) + field(2, num(1, 1000) + field(11, num(1, 1820000))))
        val rails = packet(40, field(1, num(1, 2) + text(2, "CPU")) +
            field(2, num(1, 2) + num(2, 1) + num(3, 100)) + field(2, num(1, 2) + num(2, 2) + num(3, 850)))
        val summary = parse(events + proc + rails)
        assertEquals(5000, summary.durationNs)
        assertEquals(1000L, summary.cpuNs)
        assertEquals(1820000, summary.maxKhz)
        assertEquals(21, summary.threads.single().pid)
        assertEquals("org.example", summary.threads.single().process)
        assertEquals(10101, summary.threads.single().uid)
        assertEquals(Rail("CPU", 750), summary.rails.single())
        assertFalse(summary.incomplete)
    }

    @Test fun readsDeltaEncodedCompactSched() {
        val compact = field(1, varint(1000) + varint(700) + varint(300)) +
            field(3, varint(123) + varint(456) + varint(0)) + text(5, "render") +
            text(5, "io") + field(6, varint(0) + varint(1) + varint(1))
        val s = parse(packet(1, field(4, compact) + num(1, 4)))
        assertEquals(1000L, s.cpuNs)
        assertEquals(700L, s.threads.first().cpuNs)
        assertEquals("render", s.threads.first().thread)
        assertEquals(3L, s.switches)
        assertNull(s.capturedRange)
    }

    @Test fun alignsKernelNanosecondsToEpochMillisecondsWithoutGuessingOnClockChanges() {
        fun clock(epoch: Long) = packet(6,
            field(1, num(1, 1) + num(2, epoch * 1_000_000L)) +
                field(1, num(1, 6) + num(2, 1_000_000_000L)))
        val events = packet(1, event(1_123_456_789L, 0, 34) + event(1_238_123_000L, 34, 0))
        val trace = parse(events + clock(EPOCH))
        assertEquals(EPOCH + 123, trace.captureStartEpochMs)
        assertEquals(EPOCH + 238, trace.captureEndEpochMs)
        assertEquals(114_666_211L, trace.durationNs)
        assertNull(parse(clock(EPOCH) + events + clock(EPOCH + MINUTE)).capturedRange)
        assertNull(parse(clock(EPOCH) + events + packet(1, num(5, 2))).capturedRange)
    }

    @Test fun marksLossAndNeverBridgesMissingSwitches() {
        val capture = packet(1, event(1, 0, 34) + event(30, 34, 45)) +
            packet(1, event(2000, 45, 80) + num(3, 1))
        val s = parse(capture)
        assertTrue(s.incomplete)
        assertEquals(29L, s.cpuNs)
    }

    @Test fun rejectsCorruptAndUnrelatedFiles() {
        listOf(byteArrayOf(10, 4, 1), byteArrayOf(4, 4), byteArrayOf(), "not a trace".toByteArray())
            .forEach { input -> assertThrows(IllegalArgumentException::class.java) { parse(input) } }
    }

    @Test fun keepsAllMeasuredThreadsBeyondTheFirstPage() {
        val events = (1L..126L).fold(ByteArray(0)) { fields, i -> fields + event(i * 500, i - 1, i) }
        val summary = parse(packet(1, events))
        assertEquals(125, summary.threads.size)
        assertEquals(summary.cpuNs, summary.threads.sumOf { it.cpuNs })
    }
}
