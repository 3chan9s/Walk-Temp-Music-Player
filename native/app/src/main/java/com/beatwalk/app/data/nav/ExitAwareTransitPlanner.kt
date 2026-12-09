package com.beatwalk.app.data.nav

import com.beatwalk.app.domain.nav.GeoPoint
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.roundToLong

/**
 * 駅の出入口まで考えて電車ルートを探す。
 *
 * 乗換検索（Transitous）は時刻表データの駅の位置（1 点）まで歩くとして駅を選ぶので、
 * 近い出入口がある駅（深い地下鉄の駅など）が選ばれないことがある。そこで:
 * 1. ふつうに検索する
 * 2. 現在地のまわりの駅と出入口を調べ、出入口を通ると最初の案の駅より近い駅があれば、その駅からも検索する
 * 3. どの案も、出入口を通ったほうが近ければ駅までの徒歩を出入口経由に差し替える
 */
@Singleton
class ExitAwareTransitPlanner @Inject constructor(
    private val transit: TransitRouteRepository,
    private val exits: StationExitRepository,
    private val routes: RouteRepository,
) {
    private data class Surroundings(val at: GeoPoint, val atMs: Long, val access: List<StationAccess>)

    /** 同じ場所で何度も検索するとき、まわりの駅・出入口を調べ直さない */
    private var cached: Surroundings? = null

    suspend fun plan(from: GeoPoint, to: GeoPoint, timeMs: Long, arriveBy: Boolean, withBus: Boolean): List<TransitItinerary> = coroutineScope {
        val primary = runCatching { transit.plan(from, to, timeMs, arriveBy, withBus) }
            .getOrElse { if (it is RouteNotFoundException) emptyList() else throw it }
        val access = runCatching { surroundings(from) }.getOrElse { if (it is CancellationException) throw it else emptyList() }
        if (access.isEmpty()) return@coroutineScope primary.ifEmpty { throw RouteNotFoundException("電車のルートが見つかりませんでした") }
        val byStop = access.associateBy { it.station.stopId }

        // 最初の案より近い（出入口を通って）駅のうち、まだ案に出てこない駅から探す
        val bestWalk = primary.mapNotNull { it.walkBefore?.distanceM }.minOrNull() ?: Double.MAX_VALUE
        val usedStops = primary.mapNotNull { it.rides.firstOrNull()?.from?.stopId }.toSet()
        val extraStations = access
            .filter { it.station.stopId != null && it.station.stopId !in usedStops }
            .filter { it.estimateM < bestWalk - BETTER_BY_M && it.estimateM <= MAX_ACCESS_M }
            .take(MAX_EXTRA_STATIONS)

        // 駅ごとに、出入口までの実際の道のり（地図の道）を 1 回だけ調べる
        val walkCache = HashMap<String, Pair<List<GeoPoint>, Double>?>()
        suspend fun walkTo(a: StationAccess): Pair<List<GeoPoint>, Double>? = walkCache.getOrPut(a.station.stopId.orEmpty()) {
            val target = a.entrance?.point ?: a.station.point
            runCatching { routes.walkingRoute(from, target) }.getOrElse { if (it is CancellationException) throw it else null }
                ?.let { r ->
                    val inside = a.entrance?.point?.distanceTo(a.station.point) ?: 0.0
                    (r.points + a.station.point) to (r.distanceM + inside)
                }
        }

        val extras = extraStations.map { a ->
            async {
                runCatching {
                    val walkMs = (a.estimateM / StationAccessRanker.WALK_M_PER_MIN * 60_000).roundToLong()
                    val t = if (arriveBy) timeMs else timeMs + walkMs
                    transit.plan(a.station.point, to, t, arriveBy, withBus, fromStopId = a.station.stopId)
                }.getOrElse { if (it is CancellationException) throw it else emptyList() }
                    .take(EXTRA_PER_STATION)
            }
        }.awaitAll().flatten()

        // 駅に入る前の徒歩を、出入口を通る（近ければ）徒歩に差し替える
        val adjusted = (primary + extras).map { itin ->
            val first = itin.rides.firstOrNull() ?: return@map itin
            if (first.bus) return@map itin
            // まわりで調べた出入口が届かない遠めの駅は、その駅のまわりの出入口を調べる
            val known = byStop[first.from.stopId]
            val farStation = first.from.stopId != null && first.from.point.distanceTo(from) > NEAR_SEARCHED_M
            val a = if (known?.entrance == null && farStation &&
                (first.from.stopId in stationExits || stationExits.size < MAX_STATION_EXIT_LOOKUPS)
            ) {
                accessViaStationExits(from, first.from) ?: known
            } else known
            a ?: return@map itin
            val walkBefore = itin.walkBefore
            val currentMs = walkBefore?.let { it.endMs - it.startMs }
            val fromStation = walkBefore == null && itin in extras
            // 出入口を通るほうがはっきり早く着く、または駅から探した案（徒歩がまだない）
            val estimateMs = a.estimateM / StationAccessRanker.WALK_M_PER_MIN * 60_000
            if (!fromStation && (a.entrance == null || currentMs == null || estimateMs >= currentMs - BETTER_BY_MS)) return@map itin
            val (points, distanceM) = walkTo(a) ?: return@map itin
            val walkMs = (distanceM / StationAccessRanker.WALK_M_PER_MIN * 60_000).roundToLong()
            if (!fromStation && currentMs != null && walkMs >= currentMs) return@map itin
            val walk = TransitWalkLeg(
                from = TransitStop("現在地", from),
                to = first.from,
                startMs = first.startMs - walkMs,
                endMs = first.startMs,
                points = points,
                distanceM = distanceM,
                entrance = a.entrance?.label,
            )
            StationAccessRanker.withWalkBefore(itin, walk)
        }
            // 駅から探した案で、駅までの徒歩が付けられなかったものは出さない（歩く時間が分からない）
            .filter { it.walkBefore != null || it.rides.firstOrNull()?.from?.point?.distanceTo(from)?.let { d -> d < 100 } == true }

        // 同じ電車を乗り継ぐ案は、遅く歩き出せる（歩きが短い）ほうを残す
        val merged = adjusted.groupBy(StationAccessRanker::tripKey).values.map { same -> same.maxBy { it.startMs } }
        merged.ifEmpty { throw RouteNotFoundException("電車のルートが見つかりませんでした") }
    }

    /** 駅ごとの出入口（駅 ID → 出入口）。同じ駅を何度も調べない */
    private val stationExits = HashMap<String, List<StationExit>>()

    private suspend fun accessViaStationExits(from: GeoPoint, station: TransitStop): StationAccess? {
        val key = station.stopId ?: return null
        val found = stationExits[key] ?: runCatching {
            delay(NOMINATIM_INTERVAL_MS) // 出入口の検索（Nominatim）の利用規約: 1 秒に 1 回まで
            exits.exitsNear(station.point, subwayOnly = true)
        }.getOrElse { if (it is CancellationException) throw it else return null }.also { stationExits[key] = it }
        return StationAccessRanker.accessTo(from, listOf(station), found).single().takeIf { it.entrance != null }
    }

    private suspend fun surroundings(at: GeoPoint): List<StationAccess> {
        val now = System.currentTimeMillis()
        cached?.let { if (it.at.distanceTo(at) < CACHE_DISTANCE_M && now - it.atMs < CACHE_MS) return it.access }
        val stations = transit.stationsNear(at)
        if (stations.isEmpty()) return emptyList()
        val entrances = exits.exitsNear(at)
        val access = StationAccessRanker.accessTo(at, stations, entrances)
        cached = Surroundings(at, now, access)
        return access
    }

    private companion object {
        /** 最初の案の徒歩よりこれ以上近ければ、別の駅として探す・徒歩を差し替える（m） */
        const val BETTER_BY_M = 80.0
        /** これより遠い駅は探さない（m） */
        const val MAX_ACCESS_M = 2_000.0
        /** 追加で探す駅の数（乗換検索サービスへの問い合わせを増やしすぎない） */
        const val MAX_EXTRA_STATIONS = 3
        const val EXTRA_PER_STATION = 3
        /** 現在地のまわりの出入口を調べた範囲（だいたい） */
        const val NEAR_SEARCHED_M = 400.0
        const val NOMINATIM_INTERVAL_MS = 1_100L
        /** 出入口を調べ直す駅の数（検索が長くなりすぎない） */
        const val MAX_STATION_EXIT_LOOKUPS = 3
        /** 出入口を通ると、これ以上早く着くなら徒歩を差し替える */
        const val BETTER_BY_MS = 60_000.0
        const val CACHE_DISTANCE_M = 100.0
        const val CACHE_MS = 10 * 60_000L
    }
}
