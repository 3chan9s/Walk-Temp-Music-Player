package com.beatwalk.app.domain

import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt

/** GPS の 1 回分の測位（Android の Location に依存しない形） */
data class GpsSample(
    /** 測位時刻（ms, SystemClock.elapsedRealtime 基準） */
    val timeMs: Long,
    val latitude: Double,
    val longitude: Double,
    /** ドップラー効果による速度（m/s）。取得できない場合は null */
    val speedMps: Float?,
    /** 位置の精度（m） */
    val accuracyM: Float?,
)

/**
 * GPS から歩いた「道のり」を求める（曲がった道でも測れる）。
 *
 * 位置の差を足し合わせると、立っているだけで数 m 揺れる GPS の誤差が道のりに上乗せされて長く出る。
 * そこで、位置より揺れの小さい GPS の速度（ドップラー）を使い「速度 × 時間」を積み上げる（台形積分）。
 * 速度が取れない測位や、測位が途切れた区間だけは、位置の差で補う
 * （ただし精度以上動いたときだけ足し、揺れによる水増しを防ぐ）。
 */
class PathAccumulator(start: GpsSample) {
    private var previous = start
    /** 位置の差で補うときの基準点 */
    private var anchor = start

    /** スタートからの道のり（m） */
    var distanceM: Double = 0.0
        private set

    fun add(sample: GpsSample): Double {
        val dt = (sample.timeMs - previous.timeMs) / 1000.0
        if (dt <= 0) return distanceM
        val prevSpeed = previous.speedMps
        val speed = sample.speedMps
        if (speed != null && dt <= MAX_GAP_S) {
            val v = if (prevSpeed != null) (prevSpeed + speed) / 2.0 else speed.toDouble()
            distanceM += v * dt
            anchor = sample
        } else {
            val moved = distanceBetween(anchor, sample)
            val gate = max(MIN_GATE_M, (sample.accuracyM ?: MIN_GATE_M.toFloat()).toDouble())
            if (moved >= gate) {
                distanceM += moved
                anchor = sample
            }
        }
        previous = sample
        return distanceM
    }

    companion object {
        /** これより長く測位が途切れたら、速度ではなく位置の差で補う */
        const val MAX_GAP_S = 3.0
        /** 位置の差で補うときの最小移動量（m） */
        const val MIN_GATE_M = 5.0
        private const val EARTH_RADIUS_M = 6_371_000.0

        /** 2 点間の距離（m, ハーサイン公式） */
        fun distanceBetween(a: GpsSample, b: GpsSample): Double {
            val lat1 = Math.toRadians(a.latitude)
            val lat2 = Math.toRadians(b.latitude)
            val dLat = lat2 - lat1
            val dLon = Math.toRadians(b.longitude - a.longitude)
            val h = sin(dLat / 2) * sin(dLat / 2) + cos(lat1) * cos(lat2) * sin(dLon / 2) * sin(dLon / 2)
            return 2 * EARTH_RADIUS_M * asin(sqrt(h))
        }
    }
}
