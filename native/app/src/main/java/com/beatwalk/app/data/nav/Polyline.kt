package com.beatwalk.app.data.nav

import com.beatwalk.app.domain.nav.GeoPoint

/** Google の「Encoded Polyline」形式（精度は桁数で指定。Transitous は 6 桁）を緯度経度の列に戻す */
object Polyline {
    fun decode(encoded: String, precision: Int = 5): List<GeoPoint> {
        val factor = Math.pow(10.0, precision.toDouble())
        val out = ArrayList<GeoPoint>()
        var index = 0
        var lat = 0L
        var lon = 0L
        while (index < encoded.length) {
            val dLat = nextValue(encoded, index).also { index = it.second }.first
            if (index > encoded.length) break
            val dLon = nextValue(encoded, index).also { index = it.second }.first
            lat += dLat
            lon += dLon
            out += GeoPoint(lat / factor, lon / factor)
        }
        return out
    }

    /** 1 つの値と、次の読み取り位置 */
    private fun nextValue(s: String, start: Int): Pair<Long, Int> {
        var result = 0L
        var shift = 0
        var i = start
        while (i < s.length) {
            val b = s[i++].code - 63
            result = result or ((b and 0x1f).toLong() shl shift)
            shift += 5
            if (b < 0x20) break
        }
        val value = if (result and 1L != 0L) (result shr 1).inv() else result shr 1
        return value to i
    }
}
