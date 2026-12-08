package com.beatwalk.app.data.nav

import com.beatwalk.app.domain.nav.GeoPoint

/** 検索結果・目的地 */
data class Place(
    val name: String,
    /** 住所など補足（なければ null） */
    val address: String?,
    val point: GeoPoint,
)

/**
 * 場所の検索結果。
 * @param relaxedQuery 入力した言葉では見つからず、言い換えた言葉（[PlaceQueryRelaxer]）で見つけたときのその言葉
 */
data class PlaceSearchResult(val places: List<Place>, val relaxedQuery: String? = null)

/** 徒歩ルート */
data class WalkingRoute(
    /** ルートの折れ線（出発地 → 目的地） */
    val points: List<GeoPoint>,
    /** ルートの道のり（m） */
    val distanceM: Double,
    /** 経路検索サービスが見積もった所要時間（秒）。参考表示用 */
    val durationSec: Double,
)

/**
 * 場所の検索。仕様書 §4.2.1（住所・施設名検索）
 *
 * 地図・検索・経路は提供元を差し替えられるよう、ナビの画面や計算はこのインターフェースだけを使う。
 * 現在は OpenStreetMap（Nominatim）。Google Places に替える場合は実装を追加し、NavModule で切り替える。
 */
interface PlaceSearchRepository {
    /** @param near 近い順に優先したい地点（現在地）。なければ null */
    suspend fun search(query: String, near: GeoPoint?): PlaceSearchResult

    /** 地図をタップした地点の名前・住所（取得できなければ null） */
    suspend fun reverse(point: GeoPoint): Place?
}

/**
 * 徒歩ルートの検索。仕様書 §4.2.2（ルート距離 D の取得）
 * 現在は OSRM（OpenStreetMap）。Google Directions に替える場合は実装を追加し、NavModule で切り替える。
 */
interface RouteRepository {
    suspend fun walkingRoute(from: GeoPoint, to: GeoPoint): WalkingRoute
}

class RouteNotFoundException(message: String) : Exception(message)
