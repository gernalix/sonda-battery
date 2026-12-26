package io.github.gernalix.sonda.core

import org.junit.Assert.*
import org.junit.Test

class ExperimentsTest {
    private val study = Study(10, "Servizio", "Attivo", "Sospeso", 60)
    private fun run(n: Long, arm: Variant, rate: Long) =
        Run(study.id, arm, sample(n, rate), sample(n + 1, rate))

    @Test fun pairedSavingAndStudentInterval() {
        val runs = (0L..2L).flatMap {
            listOf(run(it * 2, Variant.A, 110_000 + it * 10_000), run(it * 2 + 1, Variant.B, 80_000))
        }
        val report = studyReport(study, runs, emptyList())
        assertEquals(3, report.pairs)
        val result = report.energy!!
        assertEquals(40.0, result.saving, 0.01)
        assertEquals(24.844, result.halfWidth!!, .01)
        assertEquals(3, report.results.mapNotNull { it.pair }.distinct().size)
        assertEquals(0.0, report.level!!.saving, .01)
    }

    @Test fun noPrecisionFromOnePair() {
        val pair = listOf(run(0, Variant.A, 100000), run(1, Variant.B, 80000))
        val r = studyReport(study, pair, emptyList())
        assertNull(r.energy!!.halfWidth)
        assertNull(r.level!!.lower)
        assertNull(studyReport(study, pair.take(1), emptyList()).energy)
    }

    @Test fun rejectsChargeAndUnmatchedSessions() {
        val a = run(0, Variant.A, 120000)
        val b = run(2, Variant.B, 90000)
        val mid = sample().copy(time = EPOCH + 5 * MINUTE, plugged = true)
        val result = studyReport(study, listOf(a, b), listOf(mid))
        assertEquals(0, result.pairs)
        assertEquals(Exclusion.POWER, result.results.last().exclusion)
        assertEquals(Exclusion.NO_PAIR, result.results.first().exclusion)
        val different = b.copy(start = b.start.copy(link = Link.CELL))
        assertEquals(Exclusion.CONDITIONS, studyReport(study, listOf(different), emptyList()).results.single().exclusion)
        val ongoing = a.copy(end = null)
        assertEquals(Exclusion.ACTIVE, studyReport(study, listOf(ongoing), emptyList()).results.single().exclusion)
    }

    @Test fun incompleteChargeCoverageDoesNotBiasTheComparison() {
        val longer = study.copy(minutes = 180)
        val a = Run(study.id, Variant.A, sample(), sample(3))
        val b = Run(study.id, Variant.B, sample(4), sample(7))
        val points = listOf(sample(5), sample(1), sample(2).copy(chargeUah = null), sample(6))
        val report = studyReport(longer, listOf(a, b), points)
        assertEquals(1, report.pairs)
        assertNull(report.energy)
        assertEquals(1, report.level!!.n)
    }
}
