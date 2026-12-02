package com.beatwalk.app.data.nav.osm

import com.beatwalk.app.data.nav.Place
import com.beatwalk.app.data.nav.PlaceSearchRepository
import com.beatwalk.app.data.nav.RouteNotFoundException
import com.beatwalk.app.data.nav.RouteRepository
import com.beatwalk.app.data.nav.WalkingRoute
import com.beatwalk.app.domain.nav.GeoPoint
import kotlinx.coroutines.delay
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import retrofit2.http.GET
import retrofit2.http.Path
import retrofit2.http.Query
import java.util.Locale
import javax.inject.Inject

// ---------------- Nominatim（場所の検索） ----------------

/**
 * OpenStreetMap Nominatim。利用規約により、アプリを識別できる User-Agent を付け、
 * 1 秒に 1 回を超えて呼ばない（検索ボタン押下時のみ呼ぶ）。
 * https://operations.osmfoundation.org/policies/nominatim/
 */
interface NominatimApi {
    @GET("search")
    suspend fun search(
        @Query("q") query: String,
        @Query("format") format: String = "jsonv2",
        @Query("limit") limit: Int = 10,
        @Query("accept-language") language: String = "ja",
        /** 「左,上,右,下」。現在地の近くを優先する */
        @Query("viewbox") viewbox: String? = null,
        /** 1 なら viewbox の範囲内だけを返す */
        @Query("bounded") bounded: Int? = null,
    ): List<NominatimPlaceDto>

    @GET("reverse")
    suspend fun reverse(
        @Query("lat") lat: Double,
        @Query("lon") lon: Double,
        @Query("format") format: String = "jsonv2",
        @Query("accept-language") language: String = "ja",
        @Query("zoom") zoom: Int = 18,
    ): NominatimPlaceDto
}

@Serializable
data class NominatimPlaceDto(
    val lat: String? = null,
    val lon: String? = null,
    val name: String? = null,
    @SerialName("display_name") val displayName: String? = null,
)

class NominatimPlaceSearch @Inject constructor(
    private val api: NominatimApi,
) : PlaceSearchRepository {

    /**
     * 現在地が分かっていれば、まず周辺（約 10 km 四方）に絞って探し、近い順に並べる。
     * 周辺に見つからなければ範囲を絞らずに探す（このときも近い順）。
     */
    override suspend fun search(query: String, near: GeoPoint?): List<Place> {
        if (near == null) return api.search(query).mapNotNull { it.toPlace() }
        val viewbox = String.format(
            Locale.US, "%.4f,%.4f,%.4f,%.4f",
            near.longitude - NEAR_DEG, near.latitude + NEAR_DEG, near.longitude + NEAR_DEG, near.latitude - NEAR_DEG,
        )
        var found = api.search(query, limit = NEAR_LIMIT, viewbox = viewbox, bounded = 1).mapNotNull { it.toPlace() }
        if (found.isEmpty()) {
            delay(NOMINATIM_INTERVAL_MS) // Nominatim の利用規約: 1 秒に 1 回まで
            found = api.search(query, viewbox = viewbox).mapNotNull { it.toPlace() }
        }
        return found.sortedBy { it.point.distanceTo(near) }
    }

    override suspend fun reverse(point: GeoPoint): Place? =
        runCatching { api.reverse(point.latitude, point.longitude).toPlace() }.getOrNull()

    private companion object {
        /** 周辺検索の範囲（緯度経度 ± この度数。約 5 km） */
        const val NEAR_DEG = 0.05
        const val NEAR_LIMIT = 20
        const val NOMINATIM_INTERVAL_MS = 1_100L
    }

    private fun NominatimPlaceDto.toPlace(): Place? {
        val latitude = lat?.toDoubleOrNull() ?: return null
        val longitude = lon?.toDoubleOrNull() ?: return null
        val display = displayName.orEmpty()
        val title = name?.takeIf { it.isNotBlank() } ?: display.substringBefore(",").ifBlank { "地点" }
        return Place(title, display.takeIf { it.isNotBlank() && it != title }, GeoPoint(latitude, longitude))
    }
}

// ---------------- OSRM（徒歩ルート） ----------------

/**
 * OSRM の徒歩ルート。FOSSGIS が運営する公開サーバー（routing.openstreetmap.de）の foot プロファイルを使う。
 * 公開サーバーは少量の利用を前提としている。
 */
interface OsrmApi {
    /** @param coordinates 「経度,緯度;経度,緯度」 */
    @GET("routed-foot/route/v1/foot/{coordinates}")
    suspend fun route(
        @Path("coordinates", encoded = true) coordinates: String,
        @Query("overview") overview: String = "full",
        @Query("geometries") geometries: String = "geojson",
    ): OsrmResponseDto
}

@Serializable
data class OsrmResponseDto(
    val code: String = "",
    val message: String? = null,
    val routes: List<OsrmRouteDto> = emptyList(),
)

@Serializable
data class OsrmRouteDto(
    val distance: Double = 0.0,
    val duration: Double = 0.0,
    val geometry: OsrmGeometryDto? = null,
)

/** GeoJSON の LineString（座標は [経度, 緯度]） */
@Serializable
data class OsrmGeometryDto(val coordinates: List<List<Double>> = emptyList())

class OsrmRouteRepository @Inject constructor(
    private val api: OsrmApi,
) : RouteRepository {

    override suspend fun walkingRoute(from: GeoPoint, to: GeoPoint): WalkingRoute {
        val coords = String.format(Locale.US, "%.6f,%.6f;%.6f,%.6f", from.longitude, from.latitude, to.longitude, to.latitude)
        val response = api.route(coords)
        val route = response.routes.firstOrNull()
        if (response.code != "Ok" || route == null) {
            throw RouteNotFoundException("徒歩ルートが見つかりませんでした（${response.message ?: response.code}）")
        }
        val points = route.geometry?.coordinates.orEmpty()
            .filter { it.size >= 2 }
            .map { GeoPoint(latitude = it[1], longitude = it[0]) }
        if (points.size < 2) throw RouteNotFoundException("ルートの形が取得できませんでした")
        return WalkingRoute(points, route.distance, route.duration)
    }
}
