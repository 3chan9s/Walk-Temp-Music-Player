package com.beatwalk.app.domain

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class BriskTempoLearnerTest {
    private fun feed(learner: BriskTempoLearner, bpms: List<Double?>, startMs: Long = 0): Double? {
        var last: Double? = null
        bpms.forEachIndexed { i, b -> last = learner.onSample(startMs + i * 2_000L, b) }
        return last
    }

    @Test fun steadyMinuteGivesAverage() {
        val result = feed(BriskTempoLearner(), List(31) { if (it % 2 == 0) 128.0 else 132.0 })
        assertEquals(130.0, result!!, 0.5)
    }

    @Test fun shortWalkGivesNothing() {
        assertNull(feed(BriskTempoLearner(), List(20) { 130.0 }))
    }

    @Test fun stopResetsWindow() {
        val l = BriskTempoLearner()
        assertNull(feed(l, List(20) { 130.0 } + listOf(null) + List(15) { 130.0 }))
    }

    @Test fun runningIsIgnored() {
        assertNull(feed(BriskTempoLearner(), List(31) { 172.0 }))
    }

    @Test fun unsteadyIsIgnored() {
        assertNull(feed(BriskTempoLearner(), List(31) { if (it % 2 == 0) 100.0 else 135.0 }))
    }
}
