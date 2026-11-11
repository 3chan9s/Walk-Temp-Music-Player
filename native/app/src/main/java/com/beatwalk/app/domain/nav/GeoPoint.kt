package com.beatwalk.app.domain.nav

import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** 緯度経度（地図・検索・経路の提供元に依存しない形） */
data class GeoPoint(val latitude: Double, val longitude: Double) {

    /** 2 点間の距離（m, ハーサイン公式） */
    fun distanceTo(other: GeoPoint): Double {
        val lat1 = Math.toRadians(latitude)
        val lat2 = Math.toRadians(other.latitude)
        val dLat = lat2 - lat1
        val dLon = Math.toRadians(other.longitude - longitude)
        val h = sin(dLat / 2) * sin(dLat / 2) + cos(lat1) * cos(lat2) * sin(dLon / 2) * sin(dLon / 2)
        return 2 * EARTH_RADIUS_M * asin(sqrt(h))
    }

    companion object {
        const val EARTH_RADIUS_M = 6_371_000.0
    }
}
