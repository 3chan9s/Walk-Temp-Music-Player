package com.beatwalk.app.domain.nav

import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sqrt

/** ルート上のどこにいるか */
data class RouteProgress(
    /** スタートからルートに沿って進んだ距離（m） */
    val alongM: Double,
    /** ゴールまでルートに沿った残りの道のり（m） */
    val remainingM: Double,
    /** 進み具合（0.0〜1.0） */
    val fraction: Double,
    /** ルートからの横ずれ（m）。ルートを外れたかの判定に使う */
    val offRouteM: Double,
)

/**
 * 徒歩ルート（折れ線）上の現在位置を求める。仕様書 §4.2.4 の進捗バー・残り距離
 *
 * 現在地をルートの各区間に垂直に投影し、最も近い点を「ルート上の現在位置」とする。
 * 数十 m〜数 km の範囲なので、緯度経度は局所的な平面（正距円筒）として扱う。
 */
class RouteTracker(points: List<GeoPoint>) {
    private val points: List<GeoPoint> = points.also { require(it.size >= 2) { "ルートには 2 点以上が必要です" } }
    /** 各点までのスタートからの累積距離（m） */
    private val cumulative: DoubleArray = DoubleArray(points.size).also { acc ->
        for (i in 1 until points.size) acc[i] = acc[i - 1] + points[i - 1].distanceTo(points[i])
    }

    val totalM: Double get() = cumulative.last()

    /**
     * @param minAlongM 直前の進んだ距離。往復するルートで逆側の区間に飛ばないよう、
     *   これより大きく戻る区間は（ずっと近い場合を除き）選ばない
     */
    fun progress(position: GeoPoint, minAlongM: Double = 0.0): RouteProgress {
        var best: Candidate? = null
        var bestForward: Candidate? = null
        for (i in 0 until points.size - 1) {
            val c = project(position, i)
            if (best == null || c.distance < best.distance) best = c
            if (c.along >= minAlongM - BACKTRACK_TOLERANCE_M &&
                (bestForward == null || c.distance < bestForward.distance)
            ) bestForward = c
        }
        // 前方の候補が全体の最近点より極端に遠くなければ前方を優先する
        val chosen = if (bestForward != null && bestForward.distance <= best!!.distance + FORWARD_PREFERENCE_M) bestForward else best!!
        val along = chosen.along.coerceIn(0.0, totalM)
        return RouteProgress(
            alongM = along,
            remainingM = max(0.0, totalM - along),
            fraction = if (totalM > 0) along / totalM else 1.0,
            offRouteM = chosen.distance,
        )
    }

    private data class Candidate(val along: Double, val distance: Double)

    /** 区間 i（points[i]→points[i+1]）への投影 */
    private fun project(p: GeoPoint, i: Int): Candidate {
        val a = points[i]
        val b = points[i + 1]
        // a を原点とした局所平面（m）
        val metersPerDegLat = Math.toRadians(1.0) * GeoPoint.EARTH_RADIUS_M
        val metersPerDegLon = metersPerDegLat * cos(Math.toRadians(a.latitude))
        val bx = (b.longitude - a.longitude) * metersPerDegLon
        val by = (b.latitude - a.latitude) * metersPerDegLat
        val px = (p.longitude - a.longitude) * metersPerDegLon
        val py = (p.latitude - a.latitude) * metersPerDegLat
        val len2 = bx * bx + by * by
        val t = if (len2 <= 0) 0.0 else ((px * bx + py * by) / len2).coerceIn(0.0, 1.0)
        val dx = px - t * bx
        val dy = py - t * by
        val segLen = cumulative[i + 1] - cumulative[i]
        return Candidate(along = cumulative[i] + t * segLen, distance = sqrt(dx * dx + dy * dy))
    }

    private companion object {
        const val BACKTRACK_TOLERANCE_M = 30.0
        const val FORWARD_PREFERENCE_M = 25.0
    }
}
