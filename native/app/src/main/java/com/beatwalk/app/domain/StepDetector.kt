package com.beatwalk.app.domain

import kotlin.math.PI
import kotlin.math.max
import kotlin.math.sqrt

/**
 * 加速度センサーの生データから歩行インパクト（1歩）を検出する。仕様書 §4.1.1
 *
 * 1. 合成加速度ベクトル |a| = sqrt(x² + y² + z²)
 * 2. ローパスフィルター（カットオフ 5 Hz）でノイズ除去
 * 3. 低速ベースライン（≒重力成分）を差し引いた動的成分でピーク検出
 *
 * Android 依存を持たない純粋なクラスなので JVM ユニットテストで検証できる。
 */
class StepDetector(
    private val cutoffHz: Double = 5.0,
    private val baselineCutoffHz: Double = 0.5,
    /** 歩行とみなす最小ピーク高さ（m/s²） */
    private val minPeakHeight: Double = 0.6,
    /** 直近ピーク高さに対する閾値比。歩き方の強弱に追従させる */
    private val adaptiveRatio: Double = 0.45,
    /** 二重検出を防ぐ最小ステップ間隔（ms）。200 歩/分相当 */
    private val minStepIntervalMs: Long = 300,
) {
    private var lastTimestampNs = -1L
    private var lowPassed = Double.NaN
    private var baseline = Double.NaN
    private var prev1 = 0.0
    private var prev2 = 0.0
    private var prevTimeMs = 0L
    private var lastStepMs = Long.MIN_VALUE / 2
    private var peakAverage = 0.0

    fun reset() {
        lastTimestampNs = -1L
        lowPassed = Double.NaN
        baseline = Double.NaN
        prev1 = 0.0
        prev2 = 0.0
        prevTimeMs = 0L
        lastStepMs = Long.MIN_VALUE / 2
        peakAverage = 0.0
    }

    /**
     * センサーサンプルを1件投入する。
     * @return 1歩を検出した場合、そのピーク時刻（ms）。検出なしは null。
     */
    fun onSample(timestampNs: Long, x: Float, y: Float, z: Float): Long? {
        val magnitude = sqrt((x * x + y * y + z * z).toDouble())
        val timeMs = timestampNs / 1_000_000

        if (lastTimestampNs < 0) {
            lastTimestampNs = timestampNs
            lowPassed = magnitude
            baseline = magnitude
            prevTimeMs = timeMs
            return null
        }
        val dt = ((timestampNs - lastTimestampNs) / 1e9).coerceIn(1e-4, 0.2)
        lastTimestampNs = timestampNs

        lowPassed += lowPassAlpha(cutoffHz, dt) * (magnitude - lowPassed)
        baseline += lowPassAlpha(baselineCutoffHz, dt) * (lowPassed - baseline)
        val dynamic = lowPassed - baseline

        // prev1 が局所最大かを判定（prev2 < prev1 >= dynamic）
        var step: Long? = null
        val threshold = max(minPeakHeight, peakAverage * adaptiveRatio)
        if (prev1 > prev2 && prev1 >= dynamic && prev1 > threshold &&
            prevTimeMs - lastStepMs >= minStepIntervalMs
        ) {
            lastStepMs = prevTimeMs
            peakAverage = if (peakAverage == 0.0) prev1 else peakAverage * 0.8 + prev1 * 0.2
            step = prevTimeMs
        }
        prev2 = prev1
        prev1 = dynamic
        prevTimeMs = timeMs
        return step
    }

    private fun lowPassAlpha(cutoff: Double, dt: Double): Double {
        val rc = 1.0 / (2 * PI * cutoff)
        return dt / (rc + dt)
    }
}
