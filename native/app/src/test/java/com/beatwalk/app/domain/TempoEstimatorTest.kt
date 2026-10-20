package com.beatwalk.app.domain

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin
import kotlin.random.Random

class TempoEstimatorTest {
    private val sampleRate = 44_100
    private val estimator = TempoEstimator()

    /** キック（低音の減衰サイン）+ 裏拍のハイハット（ノイズ）+ 持続音のパッドで 30 秒の楽曲風信号を作る */
    private fun synthTrack(bpm: Double, seconds: Int = 30, offbeatHats: Boolean = true): FloatArray {
        val n = sampleRate * seconds
        val out = FloatArray(n)
        val beat = 60.0 / bpm
        val random = Random(7)
        for (i in 0 until n) {
            val t = i.toDouble() / sampleRate
            val sinceBeat = t % beat
            var v = 0.8 * exp(-sinceBeat * 30) * sin(2 * PI * 60 * sinceBeat)
            if (offbeatHats) {
                val sinceOff = (t + beat / 2) % beat
                v += 0.15 * exp(-sinceOff * 80) * (random.nextDouble() * 2 - 1)
            }
            v += 0.1 * sin(2 * PI * 220 * t) // 拍と無関係な持続音
            out[i] = v.toFloat()
        }
        return out
    }

    @Test
    fun `detects typical walking tempos`() {
        for (bpm in listOf(96.0, 110.0, 124.0, 138.0)) {
            val est = estimator.estimate(synthTrack(bpm), sampleRate)
            assertNotNull(est, "bpm=$bpm")
            assertEquals(bpm, est!!.bpm.toDouble(), 2.0, "bpm=$bpm")
        }
    }

    @Test
    fun `slow tempo is not reported at half speed`() {
        val est = estimator.estimate(synthTrack(80.0), sampleRate)!!
        assertEquals(80.0, est.bpm.toDouble(), 2.0)
    }

    @Test
    fun `fast tempo is not halved`() {
        val est = estimator.estimate(synthTrack(170.0), sampleRate)!!
        assertEquals(170.0, est.bpm.toDouble(), 3.0)
    }

    @Test
    fun `silence or steady tone returns null`() {
        assertNull(estimator.estimate(FloatArray(sampleRate * 10), sampleRate))
        val tone = FloatArray(sampleRate * 10) { sin(2 * PI * 440 * it / sampleRate).toFloat() }
        assertNull(estimator.estimate(tone, sampleRate))
    }
}
