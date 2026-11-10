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
        val r = CalibrationRun.fromSteps(Pace.NORMAL, 110, 20.0, steps(110.0, 30))
        assertNotNull(r)
        assertEquals(20.0 / 30, r!!.stride, 1e-9)
        assertEquals(110.0, r.cadence, 0.5)
        assertFalse(r.shouldRetry)
    }

    @Test
    fun `too few steps is invalid`() {
        assertNull(CalibrationRun.fromSteps(Pace.NORMAL, 110, 20.0, steps(110.0, 5)))
        assertNull(CalibrationRun.fromSteps(Pace.NORMAL, 110, 0.0, steps(110.0, 30)))
    }

    @Test
    fun `walking far off the target tempo suggests a retry`() {
        val r = CalibrationRun.fromSteps(Pace.FAST, 125, 20.0, steps(110.0, 30))!!
        assertTrue(r.shouldRetry)
    }

    @Test
    fun `linear model fits stride growing with cadence`() {
        // 歩幅 = 0.1 + 0.005 × テンポ（歩数 1 にして距離 = 歩幅で表す）
        val exact = listOf(
            CalibrationRun(Pace.SLOW, 95, 0.575, 1, 95.0),
            CalibrationRun(Pace.NORMAL, 110, 0.65, 1, 110.0),
            CalibrationRun(Pace.FAST, 125, 0.725, 1, 125.0),
        )
        val result = StrideCalibration.analyze(exact)
        assertTrue(result.modelIsNatural)
        assertEquals(0.005, result.model.slope, 1e-9)
        assertEquals(0.1, result.model.intercept, 1e-9)
        assertEquals(0.70, result.model.strideAt(120.0), 1e-9)
        assertEquals(Pace.NORMAL, result.representativeRun.pace)
        assertEquals(0.65, result.representativeStride, 1e-9)
        assertTrue(result.hasTempoRelation)
    }

    @Test
    fun `a single run gives a constant stride without tempo relation`() {
        val result = StrideCalibration.analyze(listOf(CalibrationRun(Pace.FAST, 125, 0.72, 1, 124.0)))
        assertFalse(result.hasTempoRelation)
        assertEquals(0.72, result.representativeStride, 1e-9)
        assertEquals(0.72, result.model.strideAt(100.0), 1e-9)
        assertEquals(Pace.FAST, result.representativeRun.pace)
    }

    @Test
    fun `without the normal run the representative stride is interpolated at the normal tempo`() {
        // ゆっくり 95 BPM: 0.575 m、速め 125 BPM: 0.725 m → 110 BPM なら 0.65 m
        val result = StrideCalibration.analyze(
            listOf(
                CalibrationRun(Pace.SLOW, 95, 0.575, 1, 95.0),
                CalibrationRun(Pace.FAST, 125, 0.725, 1, 125.0),
            ),
            normalTargetBpm = 110,
        )
        assertTrue(result.hasTempoRelation)
        assertNull(result.normalRun)
        assertEquals(0.65, result.representativeStride, 1e-9)
    }

    @Test
    fun `stride shrinking with faster tempo falls back to the average stride`() {
        val runs = listOf(
            CalibrationRun(Pace.SLOW, 95, 0.70, 1, 95.0),
            CalibrationRun(Pace.NORMAL, 110, 0.65, 1, 110.0),
            CalibrationRun(Pace.FAST, 125, 0.60, 1, 125.0),
        )
        val result = StrideCalibration.analyze(runs)
        assertFalse(result.modelIsNatural)
        assertEquals(0.0, result.model.slope)
        assertEquals(0.65, result.model.strideAt(140.0), 1e-9)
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
