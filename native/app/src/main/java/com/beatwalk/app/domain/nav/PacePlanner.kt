package com.beatwalk.app.domain.nav

import com.beatwalk.app.domain.CadenceEstimator

/** 必要テンポの判定結果。仕様書 §4.2.3 */
enum class PaceAdvice {
    /** 60 BPM〜その人の早歩きのテンポの範囲で間に合う */
    OK,
    /** 必要 BPM が 60 未満: 「早く到着します」と通知し、60 BPM で再生 */
    EARLY,
    /** 必要 BPM がその人の早歩きのテンポ（最大 160）超: 「徒歩での到着は困難です」と警告 */
    TOO_FAST,
    /** 到着希望時刻を過ぎている */
    OVERDUE,
}

data class PacePlan(
    /** 必要速度（m/分） */
    val requiredSpeedMpm: Double,
    /** 必要 BPM（計算値。範囲外もそのまま） */
    val requiredBpm: Double,
    /** 選曲に使う BPM（60〜160 に収めた値） */
    val playbackBpm: Double,
    val advice: PaceAdvice,
)

/** ペースゲージの色（必要ペースに対する今のペース） */
enum class PaceLevel { GOOD, SLIGHTLY_SLOW, SLOW }

/**
 * ナビゲーションの必要ペース計算。仕様書 §4.2.2
 *
 * 必要速度 V（m/分）= 残りの道のり D ÷ 残り時間 T
 * 必要 BPM = V ÷ 歩幅（1 歩の長さ）
 *
 * 仕様書の式は「× 2（両足）」を含むが、BeatWalk の歩幅は「距離 ÷ 歩数」で測った 1 歩の長さなので、
 * 割った時点で 1 分あたりの歩数になる。× 2 すると 2 倍になってしまうため掛けない。
 */
object PacePlanner {
    /** 未計測・身長未入力のときの仮の歩幅（m） */
    const val DEFAULT_STRIDE_M = 0.65
    /** 身長から歩幅を推定する係数（仕様書 §4.2.2） */
    const val HEIGHT_FACTOR = 0.45
    /** 今のペースが必要ペースのこの割合以上なら緑 */
    const val GOOD_RATIO = 1.0
    /** この割合以上なら黄、未満なら赤（ペース不足） */
    const val SLIGHTLY_SLOW_RATIO = 0.9

    /** 歩幅の決め方: キャリブレーションの値 → 身長 × 0.45 → 0.65 m */
    fun resolveStride(calibratedStrideM: Double?, heightCm: Int?): Double = when {
        calibratedStrideM != null && calibratedStrideM > 0 -> calibratedStrideM
        heightCm != null && heightCm > 0 -> heightCm / 100.0 * HEIGHT_FACTOR
        else -> DEFAULT_STRIDE_M
    }

    /** @param maxBpm これを超えると TOO_FAST（その人の早歩きのテンポ） */
    fun plan(remainingM: Double, remainingSec: Double, strideM: Double, maxBpm: Double = CadenceEstimator.MAX_BPM.toDouble()): PacePlan {
        if (remainingSec <= 0) {
            return PacePlan(Double.POSITIVE_INFINITY, Double.POSITIVE_INFINITY, CadenceEstimator.MAX_BPM.toDouble(), PaceAdvice.OVERDUE)
        }
        val speed = remainingM / (remainingSec / 60.0)
        val bpm = speed / strideM
        val advice = when {
            bpm < CadenceEstimator.MIN_BPM -> PaceAdvice.EARLY
            bpm > maxBpm -> PaceAdvice.TOO_FAST
            else -> PaceAdvice.OK
        }
        return PacePlan(speed, bpm, CadenceEstimator.clampToRange(bpm), advice)
    }

    /** 今の速度（m/分）で歩き続けた場合の残り時間（秒）。止まっているときは null */
    fun etaSeconds(remainingM: Double, currentSpeedMpm: Double?): Double? {
        if (currentSpeedMpm == null || currentSpeedMpm < MIN_MOVING_SPEED_MPM) return null
        return remainingM / currentSpeedMpm * 60.0
    }

    fun paceLevel(currentSpeedMpm: Double, requiredSpeedMpm: Double): PaceLevel {
        if (requiredSpeedMpm <= 0) return PaceLevel.GOOD
        val ratio = currentSpeedMpm / requiredSpeedMpm
        return when {
            ratio >= GOOD_RATIO -> PaceLevel.GOOD
            ratio >= SLIGHTLY_SLOW_RATIO -> PaceLevel.SLIGHTLY_SLOW
            else -> PaceLevel.SLOW
        }
    }

    /** これより遅いと「止まっている」とみなす（m/分）。0.5 m/s */
    private const val MIN_MOVING_SPEED_MPM = 30.0
}

/**
 * ペース不足の警告を出すタイミングを決める。仕様書 §4.2.3（バイブレーション 200ms × 2 回＋警告バナー）
 * 一瞬の遅れ（信号待ちの直後など）で鳴らないよう、一定時間続いたときだけ警告し、その後しばらくは鳴らさない。
 */
class PaceShortageDetector(
    private val sustainMs: Long = 30_000,
    private val cooldownMs: Long = 60_000,
) {
    private var slowSince: Long? = null
    private var lastAlertAt: Long = Long.MIN_VALUE / 2

    /** @return 今、警告すべきなら true */
    fun update(nowMs: Long, level: PaceLevel): Boolean {
        if (level != PaceLevel.SLOW) {
            slowSince = null
            return false
        }
        val since = slowSince ?: nowMs.also { slowSince = it }
        if (nowMs - since >= sustainMs && nowMs - lastAlertAt >= cooldownMs) {
            lastAlertAt = nowMs
            return true
        }
        return false
    }
}

/**
 * ルートから外れたかを判定する。横ずれが [thresholdM] を超えた状態が [sustainMs] 続いたら true。
 * GPS の揺れで一瞬外れただけでは引き直さない。
 */
class OffRouteDetector(
    private val thresholdM: Double = 50.0,
    private val sustainMs: Long = 15_000,
) {
    private var offSince: Long? = null

    fun update(nowMs: Long, offRouteM: Double): Boolean {
        if (offRouteM <= thresholdM) {
            offSince = null
            return false
        }
        val since = offSince ?: nowMs.also { offSince = it }
        return nowMs - since >= sustainMs
    }

    fun reset() {
        offSince = null
    }
}
