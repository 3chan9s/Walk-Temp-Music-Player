package com.beatwalk.app.domain.nav

import kotlin.math.abs

/**
 * ナビで歩いた区間から歩幅を学習する（自動キャリブレーション）。
 *
 * 歩幅 = ルートに沿って進んだ距離 ÷ その間の歩数。
 * GPS の位置はルートに投影して「ルート上で進んだ距離」にするので、横方向の揺れは効かない。
 * 50 m ごとの区切り（チャンク）で確かめ、明らかにおかしい区間は捨てる:
 * - GPS の精度が悪い・ルートから離れている測位は区切りに使わない
 * - 区切り内の歩幅が 0.3〜1.2 m から外れる、または基準の歩幅から ±35% を超える
 *   （寄り道・その場での足踏み・画面オフで歩数を取りこぼした区間など）
 * - 区切りに 5 分以上かかった（長い寄り道）
 *
 * 続けて採用した区切りは端点を共有するので、GPS の誤差は合計の両端にしか効かない。
 * 合計 [MIN_TOTAL_M] 以上たまったら結果を返す。
 *
 * @param referenceStride これまでの歩幅（キャリブレーション済みのとき）。外れ値の判定に使う
 */
class StrideLearner(private val referenceStride: Double?) {

    data class Result(val distanceM: Double, val steps: Int, val durationMs: Long) {
        val stride: Double get() = distanceM / steps
        /** 採用した区間での歩行テンポ（歩/分） */
        val cadence: Double get() = if (durationMs > 0) steps * 60_000.0 / durationMs else 0.0
    }

    private data class Anchor(val timeMs: Long, val alongM: Double)

    /** 検出した歩の時刻（昇順） */
    private val stepTimes = ArrayList<Long>()
    private var anchor: Anchor? = null

    private var totalDistanceM = 0.0
    private var totalSteps = 0
    private var totalDurationMs = 0L

    @Synchronized
    fun onStep(timeMs: Long) {
        if (stepTimes.isEmpty() || timeMs >= stepTimes.last()) stepTimes += timeMs
    }

    /**
     * 測位ごとに呼ぶ。
     * @param timeMs 測位時刻（歩の時刻と同じ elapsedRealtime 基準）
     * @param alongM ルート上で進んだ距離
     * @param offRouteM ルートからの横ずれ
     * @param accuracyM 位置の精度（不明なら null）
     * @param isGps GPS による測位か（ネットワーク位置は使わない）
     */
    @Synchronized
    fun onFix(timeMs: Long, alongM: Double, offRouteM: Double, accuracyM: Float?, isGps: Boolean) {
        val good = isGps && accuracyM != null && accuracyM <= MAX_ACCURACY_M && offRouteM <= MAX_OFF_ROUTE_M
        if (!good) return
        val a = anchor
        if (a == null) {
            anchor = Anchor(timeMs, alongM)
            return
        }
        val dt = timeMs - a.timeMs
        val d = alongM - a.alongM
        if (dt > MAX_CHUNK_MS || d < -BACKTRACK_M) {
            // 長い寄り道・逆戻り: この区間は捨てて、ここから数え直す
            anchor = Anchor(timeMs, alongM)
            return
        }
        if (d < CHUNK_M) return
        val n = stepsBetween(a.timeMs, timeMs)
        val stride = if (n > 0) d / n else Double.NaN
        val plausible = n >= MIN_CHUNK_STEPS && stride in MIN_STRIDE_M..MAX_STRIDE_M &&
            (referenceStride == null || abs(stride - referenceStride) / referenceStride <= MAX_DEVIATION)
        if (plausible) {
            totalDistanceM += d
            totalSteps += n
            totalDurationMs += dt
        }
        anchor = Anchor(timeMs, alongM)
    }

    /** ルートを引き直した・GPS が途切れたなど、進んだ距離が続かないとき */
    @Synchronized
    fun breakSegment() {
        anchor = null
    }

    /** 採用した合計距離（m） */
    val learnedDistanceM: Double @Synchronized get() = totalDistanceM

    /** 十分な距離を歩いていれば結果、足りなければ null */
    @Synchronized
    fun result(): Result? =
        if (totalDistanceM >= MIN_TOTAL_M && totalSteps > 0) Result(totalDistanceM, totalSteps, totalDurationMs) else null

    /** (from, to] の歩数 */
    private fun stepsBetween(fromMs: Long, toMs: Long): Int = upperBound(toMs) - upperBound(fromMs)

    /** t 以下の要素の数 */
    private fun upperBound(t: Long): Int {
        var lo = 0
        var hi = stepTimes.size
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (stepTimes[mid] <= t) lo = mid + 1 else hi = mid
        }
        return lo
    }

    companion object {
        const val MAX_ACCURACY_M = 15f
        const val MAX_OFF_ROUTE_M = 20.0
        /** 区切りの長さ */
        const val CHUNK_M = 50.0
        const val MIN_CHUNK_STEPS = 20
        const val MAX_CHUNK_MS = 5 * 60_000L
        const val BACKTRACK_M = 15.0
        const val MIN_STRIDE_M = 0.3
        const val MAX_STRIDE_M = 1.2
        const val MAX_DEVIATION = 0.35
        /** これ以上歩いたら学習結果として使う */
        const val MIN_TOTAL_M = 300.0
    }
}
