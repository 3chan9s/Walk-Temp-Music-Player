package com.beatwalk.app.data.nav.osm

import com.beatwalk.app.data.nav.AddressFormat
import com.beatwalk.app.data.nav.Place
import com.beatwalk.app.data.nav.PlaceQueryRelaxer
import com.beatwalk.app.data.nav.PlaceSearchRepository
import com.beatwalk.app.data.nav.PlaceSearchResult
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
        /** 1 なら店舗名（branch）などの追加情報も返す */
        @Query("extratags") extratags: Int = 1,
        /** 1 なら名前の言語別・番号（ref）も返す（駅の出入口番号に使う） */
        @Query("namedetails") namedetails: Int? = null,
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
    /** 種類（例: highway / bus_stop、amenity / university） */
    val category: String? = null,
    val type: String? = null,
    /** 追加情報。チェーン店の店舗名は "branch"（例: セブン-イレブンの「新宿駅靖国通り」） */
    val extratags: Map<String, String?>? = null,
    /** namedetails=1 のとき: name, name:ja, ref など */
    val namedetails: Map<String, String?>? = null,
)

class NominatimPlaceSearch @Inject constructor(
    private val api: NominatimApi,
    private val wikidata: WikidataPlaces,
) : PlaceSearchRepository {

    /**
     * 現在地が分かっていれば、現在地の周りを狭い範囲から順に広げて探し、近い順に並べる。
     *
     * Nominatim は範囲内の候補を近い順ではなく決まった件数だけ返すので、「コンビニ」のように
     * 候補が多い言葉を広い範囲で探すと、すぐ近くの店が件数からこぼれる。そこで約 400 m → 1.5 km → 5 km と
     * 範囲を広げ、十分な件数が集まったところで止める。どこにもなければ範囲を絞らずに探す。
     */
    override suspend fun search(query: String, near: GeoPoint?): PlaceSearchResult {
        val exact = searchExact(query, near)
        if (exact.isNotEmpty()) return PlaceSearchResult(exact)
        // 見つからなければ、言い換えた言葉で探す
        var fallback: PlaceSearchResult? = null
        var requests = 0
        for (candidate in PlaceQueryRelaxer.candidates(query)) {
            if (requests >= MAX_RELAXED_REQUESTS) break
            delay(NOMINATIM_INTERVAL_MS)
            requests++
            val found = LinkedHashMap<GeoPoint, Place>()
            api.search(candidate.query, limit = NEAR_LIMIT, viewbox = near?.let { viewbox(it, SEARCH_RINGS_DEG.last()) })
                .mapNotNull { it.toPlace() }.forEach { found.putIfAbsent(it.point, it) }
            if (candidate.rest.isEmpty()) {
                // すべての言葉で探せた: そのまま出す
                if (found.isNotEmpty()) return PlaceSearchResult(sortNear(found.values, near), relaxedQuery = candidate.query)
                continue
            }
            // 言葉を外して探したとき: 外した言葉が店舗名・住所に入っている場所が、探している場所。
            // 遠い場所は近くを優先した検索の件数からこぼれるので、範囲を決めずにも探す
            // （例:「スターバックス ロースタリー」→「スターバックス」で、店舗名「リザーブ ロースタリー」の店）
            if (found.isNotEmpty() && requests < MAX_RELAXED_REQUESTS) {
                delay(NOMINATIM_INTERVAL_MS)
                requests++
                api.search(candidate.query, limit = NEAR_LIMIT).mapNotNull { it.toPlace() }.forEach { found.putIfAbsent(it.point, it) }
            }
            val matches = found.values.filter { PlaceQueryRelaxer.containsAll("${it.name} ${it.address.orEmpty()}", candidate.rest) }
            if (matches.isNotEmpty()) return PlaceSearchResult(sortNear(matches, near))
            // 当てはまる場所がなければ、外した言葉の場所でも近いものを候補として取っておく
            if (fallback == null && found.isNotEmpty()) {
                fallback = PlaceSearchResult(sortNear(found.values, near), relaxedQuery = candidate.query)
            }
        }
        return fallback ?: PlaceSearchResult(emptyList())
    }

    private fun sortNear(places: Collection<Place>, near: GeoPoint?): List<Place> =
        near?.let { n -> places.sortedBy { it.point.distanceTo(n) } } ?: places.toList()

    private suspend fun searchExact(query: String, near: GeoPoint?): List<Place> {
        if (near == null) return api.search(query).mapNotNull { it.toPlace() }
        val found = LinkedHashMap<GeoPoint, Place>()
        for ((i, deg) in SEARCH_RINGS_DEG.withIndex()) {
            if (i > 0) delay(NOMINATIM_INTERVAL_MS) // Nominatim の利用規約: 1 秒に 1 回まで
            api.search(query, limit = NEAR_LIMIT, viewbox = viewbox(near, deg), bounded = 1)
                .mapNotNull { it.toPlace() }
                .forEach { found.putIfAbsent(it.point, it) }
            if (found.size >= ENOUGH_RESULTS) break
        }
        // 近くだけでなく、範囲を決めずにも探す（「法政大学」で近くのバス停だけでなく、遠くのキャンパスも出す）
        delay(NOMINATIM_INTERVAL_MS)
        api.search(query, limit = FAR_LIMIT).mapNotNull { it.toPlace() }
            .forEach { found.putIfAbsent(it.point, it) }
        // 名前の一部で探せる Wikidata で、大学・観光地などを補う（「法政大学」→「法政大学」本部の市ヶ谷）
        runCatching { wikidata.search(query) }
            .getOrElse { if (it is kotlinx.coroutines.CancellationException) throw it else emptyList() }
            .filter { w -> found.values.none { it.point.distanceTo(w.point) < SAME_PLACE_M } }
            .forEach { found.putIfAbsent(it.point, it) }
        // 近い順。ただしバス停は、同じ名前の施設を探しているときに邪魔になりやすいので後ろに回す
        return found.values.sortedWith(compareBy({ it.name.endsWith(BUS_STOP_SUFFIX) }, { it.point.distanceTo(near) }))
    }

    private fun viewbox(center: GeoPoint, deg: Double) = String.format(
        Locale.US, "%.4f,%.4f,%.4f,%.4f",
        center.longitude - deg, center.latitude + deg, center.longitude + deg, center.latitude - deg,
    )

    override suspend fun reverse(point: GeoPoint): Place? =
        runCatching { api.reverse(point.latitude, point.longitude).toPlace() }.getOrNull()

    private companion object {
        /** 周辺検索の範囲（緯度経度 ± この度数）。約 400 m → 1.5 km → 5 km と広げる */
        val SEARCH_RINGS_DEG = listOf(0.004, 0.015, 0.05)
        /** Nominatim が 1 回に返す最大件数 */
        const val NEAR_LIMIT = 40
        /** これだけ集まったら範囲を広げない */
        const val ENOUGH_RESULTS = 10
        const val NOMINATIM_INTERVAL_MS = 1_100L
        /** 範囲を決めずに探すときの件数 */
        const val FAR_LIMIT = 20
        /** これより近い候補は同じ場所とみなす（m） */
        const val SAME_PLACE_M = 300.0
        const val BUS_STOP_SUFFIX = "（バス停）"
        /** 言い換えの検索は合わせてこの回数まで（1 回の検索が長くなりすぎない・少量の利用） */
        const val MAX_RELAXED_REQUESTS = 5
    }

    private fun NominatimPlaceDto.toPlace(): Place? {
        val latitude = lat?.toDoubleOrNull() ?: return null
        val longitude = lon?.toDoubleOrNull() ?: return null
        val display = displayName.orEmpty()
        val baseName = name?.takeIf { it.isNotBlank() } ?: display.substringBefore(",").ifBlank { "地点" }
        // チェーン店は店舗名を付ける: 「セブン-イレブン 新宿駅靖国通り店」
        val branch = extratags?.get("branch")?.trim()?.takeIf { it.isNotEmpty() }
        val shop = if (branch == null) baseName else "$baseName ${if (branch.endsWith("店")) branch else branch + "店"}"
        // バス停は施設と同じ名前のことが多い（「法政大学」）ので、バス停と分かるようにする
        val busStop = (category == "highway" && type == "bus_stop") || (category == "amenity" && type == "bus_station")
        val title = if (busStop) shop + BUS_STOP_SUFFIX else shop
        // 住所は日本式の並び（〒・都道府県から）に直す
        return Place(title, AddressFormat.japanese(display, baseName), GeoPoint(latitude, longitude))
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
