package com.beatwalk.app.data.nav.google

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import com.beatwalk.app.data.nav.Place
import com.beatwalk.app.data.nav.PlaceSearchResult
import com.beatwalk.app.data.nav.Polyline
import com.beatwalk.app.data.nav.RouteNotFoundException
import com.beatwalk.app.data.nav.TransitItinerary
import com.beatwalk.app.data.nav.TransitLeg
import com.beatwalk.app.data.nav.TransitRideLeg
import com.beatwalk.app.data.nav.TransitStop
import com.beatwalk.app.data.nav.TransitWalkLeg
import com.beatwalk.app.data.nav.WalkingRoute
import com.beatwalk.app.domain.nav.GeoPoint
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable
import okhttp3.Interceptor
import retrofit2.HttpException
import retrofit2.http.Body
import retrofit2.http.Header
import retrofit2.http.POST
import java.security.MessageDigest
import java.time.Instant
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Google Maps Platform の API キー（使う人が自分で用意したもの）。端末の中だけに保存する。
 * 設定されていれば、場所の検索・徒歩ルート・電車ルートに Google を使う（失敗したら OpenStreetMap 系に戻る）。
 */
@Singleton
class GoogleMapsKeyStore @Inject constructor(@ApplicationContext context: Context) {
    private val prefs = context.getSharedPreferences("google_maps", Context.MODE_PRIVATE)
    private val _key = MutableStateFlow(prefs.getString(KEY, null)?.takeIf { it.isNotBlank() })
    val key: StateFlow<String?> = _key

    fun set(value: String?) {
        val v = value?.trim()?.takeIf { it.isNotEmpty() }
        prefs.edit().apply { if (v == null) remove(KEY) else putString(KEY, v) }.apply()
        _key.value = v
    }

    private companion object { const val KEY = "api_key" }
}

/**
 * キーを「Android アプリ」に制限している人のために、アプリのパッケージ名と署名の SHA-1 を付ける
 * （Google の API キー制限の仕組み）。
 */
class GoogleAndroidHeaders @Inject constructor(@ApplicationContext private val context: Context) : Interceptor {
    private val sha1: String? by lazy {
        runCatching {
            val pm = context.packageManager
            val sig = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                pm.getPackageInfo(context.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
                    .signingInfo?.apkContentsSigners?.firstOrNull()
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageInfo(context.packageName, PackageManager.GET_SIGNATURES).signatures?.firstOrNull()
            } ?: return@runCatching null
            MessageDigest.getInstance("SHA-1").digest(sig.toByteArray()).joinToString("") { "%02X".format(it) }
        }.getOrNull()
    }

    override fun intercept(chain: Interceptor.Chain): okhttp3.Response {
        val b = chain.request().newBuilder().header("X-Android-Package", context.packageName)
        sha1?.let { b.header("X-Android-Cert", it) }
        return chain.proceed(b.build())
    }
}

// ---------------- API ----------------

interface GooglePlacesApi {
    @POST("v1/places:searchText")
    suspend fun searchText(
        @Header("X-Goog-Api-Key") key: String,
        @Body body: PlacesTextSearchRequest,
        @Header("X-Goog-FieldMask") fields: String = "places.displayName,places.formattedAddress,places.shortFormattedAddress,places.location",
    ): PlacesTextSearchResponse
}

interface GoogleRoutesApi {
    @POST("directions/v2:computeRoutes")
    suspend fun computeRoutes(
        @Header("X-Goog-Api-Key") key: String,
        @Header("X-Goog-FieldMask") fields: String,
        @Body body: ComputeRoutesRequest,
    ): ComputeRoutesResponse
}

@Serializable data class GLatLng(val latitude: Double = 0.0, val longitude: Double = 0.0)
@Serializable data class GCircle(val center: GLatLng, val radius: Double)
@Serializable data class GLocationBias(val circle: GCircle)
@Serializable data class GText(val text: String = "")

@Serializable
data class PlacesTextSearchRequest(
    val textQuery: String,
    val languageCode: String = "ja",
    val regionCode: String = "JP",
    val locationBias: GLocationBias? = null,
    val maxResultCount: Int = 20,
)

@Serializable
data class GPlace(
    val displayName: GText? = null,
    val formattedAddress: String? = null,
    val shortFormattedAddress: String? = null,
    val location: GLatLng? = null,
)

@Serializable data class PlacesTextSearchResponse(val places: List<GPlace> = emptyList())

@Serializable data class GLocation(val latLng: GLatLng)
@Serializable data class GWaypoint(val location: GLocation)
@Serializable data class GTransitPreferences(val allowedTravelModes: List<String>)

@Serializable
data class ComputeRoutesRequest(
    val origin: GWaypoint,
    val destination: GWaypoint,
    val travelMode: String,
    val languageCode: String = "ja",
    val regionCode: String = "JP",
    val computeAlternativeRoutes: Boolean? = null,
    val departureTime: String? = null,
    val arrivalTime: String? = null,
    val transitPreferences: GTransitPreferences? = null,
)

@Serializable data class GPolyline(val encodedPolyline: String? = null)
@Serializable data class GLocationOut(val latLng: GLatLng? = null)

@Serializable
data class GStop(val name: String = "", val location: GLocationOut? = null)

@Serializable
data class GStopDetails(
    val arrivalStop: GStop? = null,
    val departureStop: GStop? = null,
    val arrivalTime: String? = null,
    val departureTime: String? = null,
)

@Serializable data class GAgency(val name: String? = null)
@Serializable data class GVehicle(val type: String? = null, val name: GText? = null)

@Serializable
data class GTransitLine(
    val name: String? = null,
    val nameShort: String? = null,
    /** 「#RRGGBB」 */
    val color: String? = null,
    val agencies: List<GAgency> = emptyList(),
    val vehicle: GVehicle? = null,
)

@Serializable
data class GTransitDetails(
    val stopDetails: GStopDetails? = null,
    val headsign: String? = null,
    val transitLine: GTransitLine? = null,
    /** 乗る駅を除き、降りる駅を含む駅の数 */
    val stopCount: Int? = null,
)

@Serializable
data class GStep(
    val travelMode: String? = null,
    val distanceMeters: Double? = null,
    /** 「123s」 */
    val staticDuration: String? = null,
    val polyline: GPolyline? = null,
    val startLocation: GLocationOut? = null,
    val endLocation: GLocationOut? = null,
    val transitDetails: GTransitDetails? = null,
)

@Serializable data class GLeg(val steps: List<GStep> = emptyList())

/** 金額（units は整数部の文字列、nanos は 10 億分の 1 単位） */
@Serializable data class GMoney(val currencyCode: String? = null, val units: String? = null, val nanos: Int? = null)
@Serializable data class GTravelAdvisory(val transitFare: GMoney? = null)

@Serializable
data class GRoute(
    val distanceMeters: Double? = null,
    val duration: String? = null,
    val polyline: GPolyline? = null,
    val legs: List<GLeg> = emptyList(),
    /** 電車ルートの運賃（ルート全体） */
    val travelAdvisory: GTravelAdvisory? = null,
)

@Serializable data class ComputeRoutesResponse(val routes: List<GRoute> = emptyList())

/** Google の API でキーが使えない（無効・API が有効になっていない・制限に合わない） */
class GoogleKeyException(message: String) : Exception(message)

/** HTTP のエラーを、キーの問題なら [GoogleKeyException] にする */
internal fun Throwable.asGoogleError(): Throwable =
    if (this is HttpException && code() in listOf(400, 401, 403)) {
        GoogleKeyException("Google Maps の API キーが使えませんでした（HTTP ${code()}）。キーと、Places API (New)・Routes API が有効になっているかを確認してください")
    } else this

// ---------------- 実装 ----------------

class GoogleMapsServices @Inject constructor(
    private val places: GooglePlacesApi,
    private val routes: GoogleRoutesApi,
) {
    suspend fun search(key: String, query: String, near: GeoPoint?): PlaceSearchResult {
        val body = PlacesTextSearchRequest(
            textQuery = query,
            locationBias = near?.let { GLocationBias(GCircle(GLatLng(it.latitude, it.longitude), SEARCH_BIAS_M)) },
        )
        val found = runCatching { places.searchText(key, body) }.getOrElse { throw it.asGoogleError() }.places.mapNotNull { p ->
            val loc = p.location ?: return@mapNotNull null
            Place(
                name = p.displayName?.text?.takeIf { it.isNotBlank() } ?: return@mapNotNull null,
                address = p.shortFormattedAddress ?: p.formattedAddress?.removePrefix("日本、"),
                point = GeoPoint(loc.latitude, loc.longitude),
            )
        }
        return PlaceSearchResult(if (near == null) found else found.sortedBy { it.point.distanceTo(near) })
    }

    suspend fun walkingRoute(key: String, from: GeoPoint, to: GeoPoint): WalkingRoute {
        val r = runCatching {
            routes.computeRoutes(
                key, "routes.distanceMeters,routes.duration,routes.polyline.encodedPolyline",
                ComputeRoutesRequest(waypoint(from), waypoint(to), travelMode = "WALK"),
            )
        }.getOrElse { throw it.asGoogleError() }.routes.firstOrNull() ?: throw RouteNotFoundException("徒歩ルートが見つかりませんでした")
        val points = r.polyline?.encodedPolyline?.let { Polyline.decode(it, 5) }.orEmpty()
        if (points.size < 2) throw RouteNotFoundException("ルートの形が取得できませんでした")
        return WalkingRoute(points, r.distanceMeters ?: 0.0, seconds(r.duration))
    }

    suspend fun transit(key: String, from: GeoPoint, to: GeoPoint, timeMs: Long, arriveBy: Boolean, withBus: Boolean): List<TransitItinerary> {
        val time = Instant.ofEpochMilli(timeMs).toString()
        val modes = if (withBus) listOf("TRAIN", "SUBWAY", "LIGHT_RAIL", "RAIL", "BUS") else listOf("TRAIN", "SUBWAY", "LIGHT_RAIL", "RAIL")
        val response = runCatching {
            routes.computeRoutes(
                key,
                "routes.legs.steps.travelMode,routes.legs.steps.distanceMeters,routes.legs.steps.staticDuration," +
                    "routes.legs.steps.polyline.encodedPolyline,routes.legs.steps.startLocation,routes.legs.steps.endLocation," +
                    "routes.legs.steps.transitDetails,routes.travelAdvisory.transitFare",
                ComputeRoutesRequest(
                    waypoint(from), waypoint(to), travelMode = "TRANSIT", computeAlternativeRoutes = true,
                    departureTime = if (arriveBy) null else time,
                    arrivalTime = if (arriveBy) time else null,
                    transitPreferences = GTransitPreferences(modes),
                ),
            )
        }.getOrElse { throw it.asGoogleError() }
        val list = response.routes.mapNotNull { toItinerary(it, from, to) }.sortedBy { it.endMs }
        if (list.isEmpty()) throw RouteNotFoundException("電車のルートが見つかりませんでした")
        return list
    }

    /** Google のルート（歩き・乗車の手順）を、アプリのルートの形に直す。歩きの時刻は前後の電車の時刻から決める */
    private fun toItinerary(route: GRoute, origin: GeoPoint, destination: GeoPoint): TransitItinerary? {
        val steps = route.legs.flatMap { it.steps }
        if (steps.none { it.transitDetails != null }) return null
        // 続けて歩く手順は 1 つにまとめる
        data class Walk(val points: MutableList<GeoPoint>, var distanceM: Double, var sec: Double)
        val parts = ArrayList<Any>()
        for (s in steps) {
            if (s.transitDetails == null) {
                val pts = s.polyline?.encodedPolyline?.let { Polyline.decode(it, 5) }.orEmpty()
                val last = parts.lastOrNull()
                if (last is Walk) {
                    last.points += pts; last.distanceM += s.distanceMeters ?: 0.0; last.sec += seconds(s.staticDuration)
                } else {
                    parts += Walk(pts.toMutableList(), s.distanceMeters ?: 0.0, seconds(s.staticDuration))
                }
            } else {
                parts += toRide(s) ?: return null
            }
        }
        val legs = ArrayList<TransitLeg>()
        for ((i, p) in parts.withIndex()) {
            if (p is TransitRideLeg) { legs += p; continue }
            val w = p as Walk
            val prev = parts.getOrNull(i - 1) as? TransitRideLeg
            val next = parts.getOrNull(i + 1) as? TransitRideLeg
            val durMs = (w.sec * 1000).toLong()
            val (start, end) = when {
                prev != null -> prev.endMs to prev.endMs + durMs
                next != null -> next.startMs - durMs to next.startMs
                else -> continue
            }
            val fromStop = prev?.to ?: TransitStop("現在地", origin)
            val toStop = next?.from ?: TransitStop("目的地", destination)
            val pts = w.points.ifEmpty { mutableListOf(fromStop.point, toStop.point) }.let { if (it.size < 2) listOf(fromStop.point, toStop.point) else it }
            legs += TransitWalkLeg(fromStop, toStop, start, end, pts, w.distanceM)
        }
        val fare = route.travelAdvisory?.transitFare
            ?.takeIf { it.currencyCode == null || it.currencyCode == "JPY" }
            ?.let { (it.units?.toLongOrNull() ?: 0L) + if ((it.nanos ?: 0) > 0) 1 else 0 }
            ?.takeIf { it > 0 }?.toInt()
        return TransitItinerary(legs.first().startMs, legs.last().endMs, legs, totalFareYen = fare)
    }

    private fun toRide(s: GStep): TransitRideLeg? {
        val t = s.transitDetails ?: return null
        val d = t.stopDetails ?: return null
        val start = d.departureTime?.let(::parseTime) ?: return null
        val end = d.arrivalTime?.let(::parseTime) ?: return null
        val a = stop(d.departureStop, s.startLocation) ?: return null
        val b = stop(d.arrivalStop, s.endLocation) ?: return null
        val line = t.transitLine
        val pts = s.polyline?.encodedPolyline?.let { Polyline.decode(it, 5) }.orEmpty().takeIf { it.size >= 2 } ?: listOf(a.point, b.point)
        return TransitRideLeg(
            from = a,
            to = b,
            startMs = start,
            endMs = end,
            points = pts,
            lineName = line?.name?.takeIf { it.isNotBlank() } ?: line?.nameShort?.takeIf { it.isNotBlank() } ?: "電車",
            headsign = t.headsign?.takeIf { it.isNotBlank() },
            color = line?.color?.removePrefix("#")?.takeIf { it.length == 6 }?.toIntOrNull(16),
            bus = line?.vehicle?.type == "BUS",
            agency = line?.agencies?.firstOrNull()?.name,
            stopCount = t.stopCount?.minus(1)?.coerceAtLeast(0),
        )
    }

    private fun stop(s: GStop?, fallback: GLocationOut?): TransitStop? {
        val ll = s?.location?.latLng ?: fallback?.latLng ?: return null
        return TransitStop(s?.name?.takeIf { it.isNotBlank() } ?: "駅", GeoPoint(ll.latitude, ll.longitude))
    }

    private fun waypoint(p: GeoPoint) = GWaypoint(GLocation(GLatLng(p.latitude, p.longitude)))
    private fun seconds(s: String?): Double = s?.removeSuffix("s")?.toDoubleOrNull() ?: 0.0
    private fun parseTime(s: String): Long? = runCatching { Instant.parse(s).toEpochMilli() }.getOrNull()

    private companion object {
        /** 検索で優先する範囲（現在地から m） */
        const val SEARCH_BIAS_M = 5_000.0
    }
}
