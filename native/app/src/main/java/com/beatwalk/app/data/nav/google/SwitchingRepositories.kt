package com.beatwalk.app.data.nav.google

import com.beatwalk.app.data.nav.CurrentTrip
import com.beatwalk.app.data.nav.Place
import com.beatwalk.app.data.nav.PlaceSearchRepository
import com.beatwalk.app.data.nav.PlaceSearchResult
import com.beatwalk.app.data.nav.RouteNotFoundException
import com.beatwalk.app.data.nav.RouteRepository
import com.beatwalk.app.data.nav.TransitItinerary
import com.beatwalk.app.data.nav.TransitRouteRepository
import com.beatwalk.app.data.nav.TransitStop
import com.beatwalk.app.data.nav.WalkingRoute
import com.beatwalk.app.data.nav.osm.NominatimPlaceSearch
import com.beatwalk.app.data.nav.osm.OsrmRouteRepository
import com.beatwalk.app.data.nav.osm.TransitousRouteRepository
import com.beatwalk.app.domain.nav.GeoPoint
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import javax.inject.Inject
import javax.inject.Singleton

/** Google を使ったときに起きた問題（キーが使えないなど）。設定画面に出す */
@Singleton
class GoogleMapsStatus @Inject constructor() {
    private val _lastError = MutableStateFlow<String?>(null)
    val lastError: StateFlow<String?> = _lastError
    fun ok() { _lastError.value = null }
    fun failed(message: String) { _lastError.value = message }
}

/**
 * Google のキーがあれば Google、なければ（または Google で失敗したら）OpenStreetMap 系を使う。
 * 「見つからない」は Google の答えとしてそのまま返し、通信・キーの失敗のときだけ OpenStreetMap 系に戻る。
 */
private suspend fun <T> withGoogle(
    keys: GoogleMapsKeyStore,
    status: GoogleMapsStatus,
    google: suspend (String) -> T,
    fallback: suspend () -> T,
): T {
    val key = keys.key.value ?: return fallback()
    return try {
        google(key).also { status.ok() }
    } catch (e: CancellationException) {
        throw e
    } catch (e: RouteNotFoundException) {
        status.ok()
        throw e
    } catch (e: Exception) {
        status.failed(e.message ?: "Google Maps に接続できませんでした")
        fallback()
    }
}

class SwitchingPlaceSearch @Inject constructor(
    private val keys: GoogleMapsKeyStore,
    private val status: GoogleMapsStatus,
    private val google: GoogleMapsServices,
    private val osm: NominatimPlaceSearch,
) : PlaceSearchRepository {
    override suspend fun search(query: String, near: GeoPoint?): PlaceSearchResult =
        withGoogle(keys, status, { k ->
            // Google で 0 件なら、言い換えなどができる OpenStreetMap 側でも探す
            google.search(k, query, near).takeIf { it.places.isNotEmpty() } ?: osm.search(query, near)
        }, { osm.search(query, near) })

    /** 地図のタップ地点の名前は OpenStreetMap のまま（Google の逆ジオコーディングは別の API が要る） */
    override suspend fun reverse(point: GeoPoint): Place? = osm.reverse(point)
}

class SwitchingRouteRepository @Inject constructor(
    private val keys: GoogleMapsKeyStore,
    private val status: GoogleMapsStatus,
    private val google: GoogleMapsServices,
    private val osm: OsrmRouteRepository,
) : RouteRepository {
    override suspend fun walkingRoute(from: GeoPoint, to: GeoPoint): WalkingRoute =
        withGoogle(keys, status, { k -> google.walkingRoute(k, from, to) }, { osm.walkingRoute(from, to) })
}

/**
 * 電車ルート。Google のキーがあれば Google のルート検索を使う。
 * まわりの駅・今乗っている電車・駅から探す（駅 ID が要る）ときは Transitous のまま。
 */
class SwitchingTransitRepository @Inject constructor(
    private val keys: GoogleMapsKeyStore,
    private val status: GoogleMapsStatus,
    private val google: GoogleMapsServices,
    private val transitous: TransitousRouteRepository,
) : TransitRouteRepository {
    override suspend fun plan(
        from: GeoPoint,
        to: GeoPoint,
        timeMs: Long,
        arriveBy: Boolean,
        withBus: Boolean,
        fromStopId: String?,
    ): List<TransitItinerary> {
        if (fromStopId != null) return transitous.plan(from, to, timeMs, arriveBy, withBus, fromStopId)
        return try {
            withGoogle(
                keys, status,
                { k -> google.transit(k, from, to, timeMs, arriveBy, withBus) },
                { transitous.plan(from, to, timeMs, arriveBy, withBus, null) },
            )
        } catch (e: RouteNotFoundException) {
            // Google Maps Platform は日本の電車ルートを返さない（空の答えになる）ので、Transitous で探す
            transitous.plan(from, to, timeMs, arriveBy, withBus, null)
        }
    }

    override suspend fun stationsNear(at: GeoPoint): List<TransitStop> = transitous.stationsNear(at)

    override suspend fun currentTrip(at: GeoPoint, bearingDeg: Float?, nowMs: Long): CurrentTrip? =
        transitous.currentTrip(at, bearingDeg, nowMs)
}
