package com.beatwalk.app.domain

/**
 * 歩行ピーク時刻列から歩行テンポ（歩/分 = BPM）を推定する。仕様書 §4.1.1
 *
 * - 直近 8 歩（8 インターバル）の平均間隔から瞬時 BPM を算出
 * - スムージング係数 α = 0.3 の EWMA で平滑化
 * - 2 秒間ピーク未検出で静止と判定
 */
class CadenceEstimator(
    private val windowSteps: Int = 8,
    private val alpha: Double = 0.3,
    private val stillTimeoutMs: Long = 2_000,
    /** 推定を開始するのに必要な最小インターバル数 */
    private val minIntervals: Int = 3,
) {
    private val stepTimes = ArrayDeque<Long>()
    private var smoothed: Double? = null

    var totalSteps: Int = 0
        private set

    @Synchronized
    fun reset() {
        stepTimes.clear()
        smoothed = null
        totalSteps = 0
    }

    /** 1歩を記録し、更新後の平滑化 BPM を返す（データ不足なら null） */
    @Synchronized
    fun onStep(timeMs: Long): Double? {
        val last = stepTimes.lastOrNull()
        // 長い停止の後は前回の歩行リズムを引きずらない
        if (last != null && timeMs - last > stillTimeoutMs) {
            stepTimes.clear()
            smoothed = null
        }
        totalSteps++
        stepTimes.addLast(timeMs)
        while (stepTimes.size > windowSteps + 1) stepTimes.removeFirst()

        val intervals = stepTimes.size - 1
        if (intervals < minIntervals) return smoothed
        val meanInterval = (stepTimes.last() - stepTimes.first()).toDouble() / intervals
        if (meanInterval <= 0) return smoothed
        val instant = 60_000.0 / meanInterval
        smoothed = smoothed?.let { alpha * instant + (1 - alpha) * it } ?: instant
        return smoothed
    }

    /** 現在の平滑化 BPM。静止中（[stillTimeoutMs] 以上ピークなし）は null */
    @Synchronized
    fun current(nowMs: Long): Double? {
        val last = stepTimes.lastOrNull() ?: return null
        if (nowMs - last > stillTimeoutMs) return null
        return smoothed
    }

    @Synchronized
    fun isStill(nowMs: Long): Boolean {
        val last = stepTimes.lastOrNull() ?: return true
        return nowMs - last > stillTimeoutMs
    }

    companion object {
        const val MIN_BPM = 60
        const val MAX_BPM = 160

        /** 検出範囲外の BPM は最近傍の境界値に丸める（仕様書 §9 BPM範囲外） */
        fun clampToRange(bpm: Double): Double = bpm.coerceIn(MIN_BPM.toDouble(), MAX_BPM.toDouble())
    }
}
