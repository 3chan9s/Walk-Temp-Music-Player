package com.beatwalk.app.domain

import kotlin.math.abs

/**
 * キャリブレーション 1 回分の計測結果。仕様書 §4.3.2
 *
 * 歩幅（m）= 歩いた距離 ÷ 歩数（1 歩あたりの長さ）
 */
data class CalibrationRun(
    /** 歩いた距離（m）。GPS で測った道のり */
    val distanceM: Double,
    val stepCount: Int,
    /** 計測中の歩行テンポ（歩/分）。参考として表示・保存する */
    val cadence: Double,
) {
    val stride: Double get() = distanceM / stepCount

    companion object {
        /**
         * 歩のピーク時刻列から計測結果を作る。歩数が少なすぎる・距離が不正な場合は null。
         * テンポは「最初の歩〜最後の歩」の平均間隔から求める。
         */
        fun fromSteps(distanceM: Double, stepTimesMs: List<Long>): CalibrationRun? {
            if (stepTimesMs.size < StrideCalibration.MIN_STEPS || distanceM <= 0) return null
            val span = stepTimesMs.last() - stepTimesMs.first()
            if (span <= 0) return null
            val cadence = 60_000.0 * (stepTimesMs.size - 1) / span
            return CalibrationRun(distanceM, stepTimesMs.size, cadence)
        }
    }
}

object StrideCalibration {
    /** これより少ない歩数の計測は無効 */
    const val MIN_STEPS = 8
    /** 前回から歩幅がこの割合以上変わったら再計測をすすめる（仕様書 §4.3.3） */
    const val CHANGE_WARNING = 0.10
    /** 身長からの推定歩幅とこの割合以上違えば警告（仕様書 §4.3.3） */
    const val HEIGHT_WARNING = 0.30
    /** 未計測時・推定に使う係数: 歩幅 = 身長 × 0.45（仕様書 §4.2.2） */
    const val HEIGHT_FACTOR = 0.45
    /** 前回の計測からこの日数以上たっていたら再計測をすすめる（月 1 回の目安） */
    const val REMEASURE_DAYS = 30

    fun estimatedStrideFromHeight(heightCm: Int): Double = heightCm / 100.0 * HEIGHT_FACTOR

    /** 身長からの推定と ±30% 以上違うか */
    fun deviatesFromHeight(stride: Double, heightCm: Int): Boolean {
        val estimate = estimatedStrideFromHeight(heightCm)
        return abs(stride - estimate) / estimate >= HEIGHT_WARNING
    }

    /** 前回からの変化率（+0.12 = 12% 長くなった） */
    fun changeRate(previousStride: Double, newStride: Double): Double = (newStride - previousStride) / previousStride

    fun shouldRecommendRemeasure(previousStride: Double, newStride: Double): Boolean =
        abs(changeRate(previousStride, newStride)) >= CHANGE_WARNING

    /** ナビでの学習: これまでの歩幅を「この距離（m）を歩いて測った値」とみなして重みにする */
    const val NAV_PRIOR_WEIGHT_M = 1_000.0
    /** ナビでの学習: これまでの歩幅からこの割合を超えて違う結果は、測り方の問題とみなして使わない */
    const val NAV_MAX_CHANGE = 0.25

    /**
     * ナビで歩いて測った歩幅を、これまでの歩幅に少しずつ混ぜる（歩いた距離で重み付け）。
     * 例: これまで 65 cm、1 km 歩いて 70 cm → 67.5 cm。
     * これまでの値がなければ測った値をそのまま使う。外れ値なら null（更新しない）。
     */
    fun blendNavStride(previous: Double?, measured: Double, distanceM: Double): Double? {
        if (measured !in 0.3..1.2 || distanceM <= 0) return null
        if (previous == null) return measured
        if (abs(changeRate(previous, measured)) > NAV_MAX_CHANGE) return null
        return (previous * NAV_PRIOR_WEIGHT_M + measured * distanceM) / (NAV_PRIOR_WEIGHT_M + distanceM)
    }
}
