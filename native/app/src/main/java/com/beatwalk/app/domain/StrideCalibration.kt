package com.beatwalk.app.domain

import kotlin.math.abs

/** キャリブレーションで歩く 3 つのペース。テンポは画面で変更できる */
enum class Pace(val label: String, val defaultBpm: Int) {
    SLOW("ゆっくり", 95),
    NORMAL("普通", 110),
    FAST("速め", 125),
}

/**
 * 1 回分の計測結果。仕様書 §4.3.2
 *
 * @param stepTimesMs 検出した各歩のピーク時刻（実際のテンポの算出に使う）
 */
data class CalibrationRun(
    val pace: Pace,
    val targetBpm: Int,
    val distanceM: Double,
    val stepCount: Int,
    /** 実際に歩いたテンポ（歩/分）。歩の間隔から求める */
    val cadence: Double,
) {
    /** 歩幅（m）= 距離 ÷ 歩数（1 歩あたりの長さ） */
    val stride: Double get() = distanceM / stepCount

    /** 指定テンポからのずれ（割合） */
    val tempoDeviation: Double get() = abs(cadence - targetBpm) / targetBpm

    /** 指定テンポから大きくずれていて、やり直しをすすめるか */
    val shouldRetry: Boolean get() = tempoDeviation >= StrideCalibration.RETRY_DEVIATION

    companion object {
        /**
         * 歩のピーク時刻列から計測結果を作る。歩数が少なすぎる場合は null。
         * テンポは「最初の歩〜最後の歩」の平均間隔から求める（スタート/ストップを押すタイミングの影響を受けない）。
         */
        fun fromSteps(pace: Pace, targetBpm: Int, distanceM: Double, stepTimesMs: List<Long>): CalibrationRun? {
            if (stepTimesMs.size < StrideCalibration.MIN_STEPS || distanceM <= 0) return null
            val span = stepTimesMs.last() - stepTimesMs.first()
            if (span <= 0) return null
            val cadence = 60_000.0 * (stepTimesMs.size - 1) / span
            return CalibrationRun(pace, targetBpm, distanceM, stepTimesMs.size, cadence)
        }
    }
}

/**
 * テンポと歩幅の関係: 歩幅 = [intercept] + [slope] × テンポ（最小二乗法の直線）
 *
 * 速く歩くと歩幅も伸びるため、ナビゲーション（Phase 4）では固定の歩幅ではなく
 * このモデルで「必要な速さ → 必要なテンポ」を求める。
 */
data class StrideModel(val intercept: Double, val slope: Double) {
    fun strideAt(cadence: Double): Double = intercept + slope * cadence
}

data class CalibrationResult(
    val runs: List<CalibrationRun>,
    val model: StrideModel,
    /** テンポが上がるほど歩幅が伸びる自然な関係になったか。false なら 3 回の平均歩幅（傾き 0）で代用 */
    val modelIsNatural: Boolean,
) {
    /** 代表の歩幅（「普通」の回）。仕様書 §4.3.4 の strideLength */
    val normalRun: CalibrationRun get() = runs.first { it.pace == Pace.NORMAL }
}

object StrideCalibration {
    /** これより少ない歩数の計測は無効（距離 10 m でも通常 13 歩以上になる） */
    const val MIN_STEPS = 8
    /** 指定テンポからこの割合以上ずれたらやり直しをすすめる */
    const val RETRY_DEVIATION = 0.08
    /** 前回から歩幅がこの割合以上変わったら再計測をすすめる（仕様書 §4.3.3） */
    const val CHANGE_WARNING = 0.10
    /** 身長からの推定歩幅とこの割合以上違えば警告（仕様書 §4.3.3） */
    const val HEIGHT_WARNING = 0.30
    /** 未計測時・推定に使う係数: 歩幅 = 身長 × 0.45（仕様書 §4.2.2） */
    const val HEIGHT_FACTOR = 0.45
    /** 前回の計測からこの日数以上たっていたら再計測をすすめる（月 1 回の目安） */
    const val REMEASURE_DAYS = 30

    /** 3 回の計測から「テンポ → 歩幅」の関係を求める */
    fun analyze(runs: List<CalibrationRun>): CalibrationResult {
        require(runs.isNotEmpty())
        val n = runs.size
        val meanX = runs.sumOf { it.cadence } / n
        val meanY = runs.sumOf { it.stride } / n
        val sxx = runs.sumOf { (it.cadence - meanX) * (it.cadence - meanX) }
        val sxy = runs.sumOf { (it.cadence - meanX) * (it.stride - meanY) }
        // テンポがほぼ同じ（傾きが求まらない）か、速いほど歩幅が縮む不自然な結果なら平均歩幅で代用
        if (n < 2 || sxx < 1e-6 || sxy < 0) {
            return CalibrationResult(runs, StrideModel(meanY, 0.0), modelIsNatural = false)
        }
        val slope = sxy / sxx
        return CalibrationResult(runs, StrideModel(meanY - slope * meanX, slope), modelIsNatural = true)
    }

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
}
