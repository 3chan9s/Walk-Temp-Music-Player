package com.beatwalk.app.data.nav

import com.beatwalk.app.domain.nav.GeoPoint
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sqrt

/** 走っている電車の、駅と駅のあいだ 1 区間（時刻表から） */
data class TripSegment(
    val tripId: String,
    /** 列車名など（例: やまびこ50号、JY） */
    val name: String,
    val color: Int?,
    val from: TransitStop,
    val to: TransitStop,
    val departureMs: Long,
    val arrivalMs: Long,
    val points: List<GeoPoint>,
)

/** 今乗っている電車（と、次に止まる駅） */
data class CurrentTrip(
    val tripId: String,
    val name: String,
    val color: Int?,
    val nextStop: TransitStop,
    val nextArrivalMs: Long,
)

/**
 * 今の位置・進む向き・時刻から、乗っている電車を時刻表の中から探す。
 *
 * 線路の上（[MAX_OFF_TRACK_M] 以内）にいて、進む向きが合い、時刻表どおりならその電車がいるはずの位置に
 * いちばん近い電車を選ぶ。同じ線路を走る前後の電車は数分（数 km）離れているので、時刻で見分けられる。
 */
object TrainMatcher {
    const val MAX_OFF_TRACK_M = 150.0
    /** 時刻表の位置からこれ以上離れていれば別の電車（遅れ・GPS の誤差を見込む） */
    const val MAX_SCHEDULE_GAP_M = 2_000.0
    /** 発車前・到着後もこの時間は区間の候補にする（遅れ） */
    const val TIME_SLACK_MS = 3 * 60_000L

    fun match(segments: List<TripSegment>, at: GeoPoint, bearingDeg: Float?, nowMs: Long): CurrentTrip? {
        var best: Pair<TripSegment, Double>? = null
        for (s in segments) {
            if (s.points.size < 2 || s.arrivalMs <= s.departureMs) continue
            if (nowMs < s.departureMs - TIME_SLACK_MS || nowMs > s.arrivalMs + TIME_SLACK_MS) continue
            val (offTrack, along, heading) = nearestOnLine(s.points, at)
            if (offTrack > MAX_OFF_TRACK_M) continue
            if (bearingDeg != null && angleDiff(bearingDeg.toDouble(), heading) > 70) continue
            val total = length(s.points)
            val frac = ((nowMs - s.departureMs).toDouble() / (s.arrivalMs - s.departureMs)).coerceIn(0.0, 1.0)
            val gap = abs(along - frac * total)
            if (gap > MAX_SCHEDULE_GAP_M) continue
            if (best == null || gap < best.second) best = s to gap
        }
        val s = best?.first ?: return null
        return CurrentTrip(s.tripId, s.name, s.color, s.to, s.arrivalMs)
    }

    /** 折れ線上でいちばん近い点までの距離・始点からの道のり・そこでの進む向き（度） */
    private fun nearestOnLine(points: List<GeoPoint>, p: GeoPoint): Triple<Double, Double, Double> {
        var bestD = Double.MAX_VALUE
        var bestAlong = 0.0
        var bestHeading = 0.0
        var walked = 0.0
        for (i in 0 until points.size - 1) {
            val a = points[i]
            val b = points[i + 1]
            // 局所的な平面（m）に直して、線分への最短距離を求める
            val kx = 111_320.0 * cos(Math.toRadians(a.latitude))
            val ky = 110_540.0
            val bx = (b.longitude - a.longitude) * kx
            val by = (b.latitude - a.latitude) * ky
            val px = (p.longitude - a.longitude) * kx
            val py = (p.latitude - a.latitude) * ky
            val len2 = bx * bx + by * by
            val t = if (len2 == 0.0) 0.0 else ((px * bx + py * by) / len2).coerceIn(0.0, 1.0)
            val dx = px - t * bx
            val dy = py - t * by
            val d = sqrt(dx * dx + dy * dy)
            val segLen = sqrt(len2)
            if (d < bestD) {
                bestD = d
                bestAlong = walked + t * segLen
                bestHeading = (Math.toDegrees(atan2(bx, by)) + 360) % 360
            }
            walked += segLen
        }
        return Triple(bestD, bestAlong, bestHeading)
    }

    private fun length(points: List<GeoPoint>): Double = points.zipWithNext { a, b -> a.distanceTo(b) }.sum()

    private fun angleDiff(a: Double, b: Double): Double {
        val d = abs(a - b) % 360
        return if (d > 180) 360 - d else d
    }
}
