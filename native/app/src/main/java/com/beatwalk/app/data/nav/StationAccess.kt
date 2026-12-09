package com.beatwalk.app.data.nav

import com.beatwalk.app.domain.nav.GeoPoint

/**
 * 駅に入るまでの見積もり。時刻表データの駅の位置は 1 点（ホームの中心あたり）だけなので、
 * 深い地下鉄の駅などは「駅の位置は遠いが、すぐ近くに出入口がある」ことがある。出入口を通った道のりで比べ直す。
 *
 * @param entrance 通る出入口（出入口を通らずに駅の位置へ直接向かうほうが近ければ null）
 * @param estimateM 道のりの見積もり（m）。道路は直線より遠回りになるので直線距離 × [DETOUR] で見積もる
 */
data class StationAccess(val station: TransitStop, val entrance: StationExit?, val estimateM: Double)

/** ルートの候補の並べ方と、出入口を使った駅までの見積もり */
object StationAccessRanker {
    /** 道の遠回りの分（直線距離に掛ける） */
    const val DETOUR = 1.3
    /** 出入口から駅（ホーム）までがこれより遠ければ、その駅の出入口とはみなさない（m） */
    const val ENTRANCE_TO_STATION_M = 400.0
    /** 乗換 1 回を、着く時刻が何分遅いのと同じに数えるか */
    const val TRANSFER_PENALTY_MS = 5 * 60_000L
    /** 歩く 1 分を、着く時刻が何分遅いのと同じに数えるか（0.5 分） */
    const val WALK_PENALTY_MS_PER_MIN = 30_000L
    /** 歩く速さ（m/分）。時刻表の乗換検索と同じくらい */
    const val WALK_M_PER_MIN = 72.0

    /** 各駅について、出入口を通るか直接向かうかの近いほうで、駅までの見積もりを出す（近い順） */
    fun accessTo(from: GeoPoint, stations: List<TransitStop>, entrances: List<StationExit>): List<StationAccess> =
        stations.map { s ->
            val direct = from.distanceTo(s.point) * DETOUR
            val via = entrances
                .filter { !it.estimated && it.point.distanceTo(s.point) <= ENTRANCE_TO_STATION_M }
                .map { e -> e to from.distanceTo(e.point) * DETOUR + e.point.distanceTo(s.point) }
                .minByOrNull { it.second }
            if (via != null && via.second < direct) StationAccess(s, via.first, via.second) else StationAccess(s, null, direct)
        }.sortedBy { it.estimateM }

    /**
     * 比べるための点数（小さいほど良い）: 着く時刻に、乗換と歩く時間の手間を足したもの。
     * 着く時刻が数分しか違わなければ、乗換が少ない・歩きが短い案が上になる。
     */
    fun departScore(it: TransitItinerary): Long = it.endMs + penalty(it)

    /** 到着時刻を決めたとき（大きいほど良い）: 遅く出られるほど良く、乗換・歩きの手間を引く */
    fun arriveScore(it: TransitItinerary): Long = it.startMs - penalty(it)

    private fun penalty(it: TransitItinerary): Long =
        it.transfers * TRANSFER_PENALTY_MS + (it.totalWalkM / WALK_M_PER_MIN * WALK_PENALTY_MS_PER_MIN).toLong()

    /** 同じ電車を乗り継ぐ案（同じ列車の組み合わせ）は 1 つにまとめるための鍵 */
    fun tripKey(it: TransitItinerary): String = it.rides.joinToString("|") { r -> r.tripId ?: "${r.lineName}@${r.startMs}" }

    /**
     * 駅に入る前の徒歩を、出入口を通る徒歩に差し替える。
     * @param walk 現在地から出入口（または駅）までの徒歩。終わりの時刻は最初の電車の発車時刻
     */
    fun withWalkBefore(itinerary: TransitItinerary, walk: TransitWalkLeg): TransitItinerary {
        val firstRide = itinerary.legs.indexOfFirst { it is TransitRideLeg }
        if (firstRide < 0) return itinerary
        val legs = listOf(walk) + itinerary.legs.drop(firstRide)
        return itinerary.copy(startMs = walk.startMs, legs = legs)
    }
}
