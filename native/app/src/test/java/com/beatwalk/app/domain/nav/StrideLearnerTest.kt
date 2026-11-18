package com.beatwalk.app.domain.nav

import com.beatwalk.app.domain.StrideCalibration
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class StrideLearnerTest {

    /**
     * 歩幅 [stride] m・テンポ 120 歩/分（0.5 秒に 1 歩）でまっすぐ [distanceM] 歩く。1 秒ごとに測位
     * @return 最後の時刻（ms）
     */
    private fun StrideLearner.walk(
        startMs: Long,
        startAlong: Double,
        distanceM: Double,
        stride: Double = 0.7,
        accuracy: Float = 5f,
    ): Long {
        val speed = stride * 2 // m/s
        val durationMs = (distanceM / speed * 1000).toLong()
        var t = startMs
        var nextStep = startMs + 500
        while (t < startMs + durationMs) {
            t += 1000
            while (nextStep <= t) {
                onStep(nextStep)
                nextStep += 500
            }
            onFix(t, startAlong + (t - startMs) / 1000.0 * speed, offRouteM = 3.0, accuracyM = accuracy, isGps = true)
        }
        return t
    }

    @Test
    fun learnsStrideFromAStraightWalk() {
        val learner = StrideLearner(referenceStride = null)
        learner.walk(0, 0.0, 500.0, stride = 0.7)
        val r = learner.result()!!
        assertEquals(0.7, r.stride, 0.01)
        assertEquals(120.0, r.cadence, 2.0)
    }

    @Test
    fun tooShortGivesNoResult() {
        val learner = StrideLearner(referenceStride = null)
        learner.walk(0, 0.0, 200.0)
        assertNull(learner.result())
    }

    @Test
    fun waitingAtASignalDoesNotChangeTheStride() {
        val learner = StrideLearner(referenceStride = 0.7)
        val t1 = learner.walk(0, 0.0, 200.0)
        // 60 秒の信号待ち: 歩数も進んだ距離も増えない
        val along = 200.0
        for (i in 1..60) learner.onFix(t1 + i * 1000L, along, 3.0, 5f, true)
        learner.walk(t1 + 60_000, along, 300.0)
        assertEquals(0.7, learner.result()!!.stride, 0.015)
    }

    @Test
    fun stepsWithoutProgressAreDiscarded() {
        val learner = StrideLearner(referenceStride = 0.7)
        val t1 = learner.walk(0, 0.0, 200.0)
        // 寄り道（歩いているのにルート上では進まない）: 区切りの歩幅が小さすぎて捨てられる
        var t = t1
        var along = 200.0
        repeat(120) {
            t += 1000
            learner.onStep(t - 500); learner.onStep(t)
            along += 0.3
            learner.onFix(t, along, 3.0, 5f, true)
        }
        learner.walk(t, along, 300.0)
        assertEquals(0.7, learner.result()!!.stride, 0.03)
    }

    @Test
    fun inaccurateFixesAreIgnored() {
        val learner = StrideLearner(referenceStride = null)
        learner.walk(0, 0.0, 500.0, accuracy = 30f)
        assertNull(learner.result())
    }

    @Test
    fun blendMovesGraduallyTowardsTheMeasuredStride() {
        // これまで 65 cm、1 km 歩いて 70 cm → 67.5 cm
        assertEquals(0.675, StrideCalibration.blendNavStride(0.65, 0.70, 1000.0)!!, 1e-9)
        // 未計測ならそのまま
        assertEquals(0.70, StrideCalibration.blendNavStride(null, 0.70, 500.0)!!, 1e-9)
        // 25% を超える変化は使わない
        assertNull(StrideCalibration.blendNavStride(0.65, 0.90, 1000.0))
    }
}
