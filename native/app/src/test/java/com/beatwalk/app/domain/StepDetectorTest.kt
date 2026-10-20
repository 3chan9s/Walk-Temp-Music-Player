package com.beatwalk.app.domain

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.random.Random

class StepDetectorTest {

    /** 歩行を模した加速度（重力 + 歩行周波数の振動 + ノイズ）を 50 Hz で生成して検出させる */
    private fun simulate(stepsPerMinute: Double, seconds: Int, amplitude: Double = 2.5, noise: Double = 0.3): List<Long> {
        val detector = StepDetector()
        val random = Random(42)
        val stepHz = stepsPerMinute / 60.0
        val steps = mutableListOf<Long>()
        val samples = seconds * 50
        for (i in 0 until samples) {
            val t = i / 50.0
            val vertical = 9.81 + amplitude * sin(2 * PI * stepHz * t) + random.nextDouble(-noise, noise)
            val lateral = 0.5 * sin(PI * stepHz * t) + random.nextDouble(-noise, noise)
            detector.onSample((t * 1e9).toLong(), lateral.toFloat(), 0.2f, vertical.toFloat())?.let { steps += it }
        }
        return steps
    }

    @Test
    fun `120 steps per minute walk is detected with correct count`() {
        val steps = simulate(120.0, seconds = 30)
        // ウォームアップ（ベースライン収束）を考慮して ±3 歩
        assertTrue(abs(steps.size - 60) <= 3, "detected ${steps.size} steps")
    }

    @Test
    fun `cadence estimated from detected steps matches walking tempo`() {
        for (spm in listOf(70.0, 100.0, 130.0, 155.0)) {
            val estimator = CadenceEstimator()
            var bpm: Double? = null
            simulate(spm, seconds = 30).forEach { bpm = estimator.onStep(it) }
            assertEquals(spm, bpm!!, 3.0, "spm=$spm")
        }
    }

    @Test
    fun `stationary noise does not produce steps`() {
        val steps = simulate(120.0, seconds = 20, amplitude = 0.0, noise = 0.2)
        assertEquals(0, steps.size)
    }
}
