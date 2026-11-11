package com.beatwalk.app.domain

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class StrideCalibrationTest {

    /** [bpm] のテンポで [steps] 歩ぶんのピーク時刻 */
    private fun steps(bpm: Double, steps: Int): List<Long> {
        val interval = 60_000.0 / bpm
        return (0 until steps).map { (1_000 + it * interval).toLong() }
    }

    @Test
    fun `stride is distance divided by steps and cadence comes from step intervals`() {
        val r = CalibrationRun.fromSteps(50.0, steps(110.0, 76))
        assertNotNull(r)
        assertEquals(50.0 / 76, r!!.stride, 1e-9)
        assertEquals(76, r.stepCount)
        assertEquals(110.0, r.cadence, 0.5)
    }

    @Test
    fun `too few steps or no distance is invalid`() {
        assertNull(CalibrationRun.fromSteps(50.0, steps(110.0, 5)))
        assertNull(CalibrationRun.fromSteps(0.0, steps(110.0, 30)))
    }

    @Test
    fun `height based estimate and 30 percent warning`() {
        assertEquals(0.72, StrideCalibration.estimatedStrideFromHeight(160), 1e-9)
        assertFalse(StrideCalibration.deviatesFromHeight(0.65, 160))
        assertTrue(StrideCalibration.deviatesFromHeight(0.45, 160))
        assertTrue(StrideCalibration.deviatesFromHeight(1.0, 160))
    }

    @Test
    fun `change of 10 percent or more recommends remeasuring`() {
        assertEquals(0.1, StrideCalibration.changeRate(0.60, 0.66), 1e-9)
        assertTrue(StrideCalibration.shouldRecommendRemeasure(0.60, 0.67))
        assertFalse(StrideCalibration.shouldRecommendRemeasure(0.60, 0.64))
        assertTrue(StrideCalibration.shouldRecommendRemeasure(0.60, 0.53))
    }
}
