package com.beatwalk.app.data.calibration

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.os.Looper
import androidx.core.content.ContextCompat
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import javax.inject.Inject

/**
 * キャリブレーション用の GPS。道のり（速度 × 時間）で「選んだ距離を歩いたか」を判定し、
 * 自動でストップするために使う。仕様書 §4.3.2 ステップ1（GPS 精度 5 m 以内）
 */
class GpsAccuracyMonitor @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    private val locationManager = context.getSystemService(LocationManager::class.java)

    val hasPermission: Boolean
        get() = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED

    val isGpsEnabled: Boolean
        get() = locationManager?.isProviderEnabled(LocationManager.GPS_PROVIDER) == true

    /** GPS の測位結果をできるだけ高頻度（端末の上限、通常 1 秒ごと）で流す。権限がない・GPS が無効なら何も流さない */
    @SuppressLint("MissingPermission")
    fun locations(): Flow<Location> = callbackFlow {
        val manager = locationManager
        if (manager == null || !hasPermission || !isGpsEnabled) {
            awaitClose { }
            return@callbackFlow
        }
        val listener = object : LocationListener {
            override fun onLocationChanged(location: Location) {
                trySend(location)
            }

            @Deprecated("Deprecated in Java")
            override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit
            override fun onProviderEnabled(provider: String) = Unit
            override fun onProviderDisabled(provider: String) = Unit
        }
        manager.requestLocationUpdates(LocationManager.GPS_PROVIDER, 0L, 0f, listener, Looper.getMainLooper())
        awaitClose { manager.removeUpdates(listener) }
    }

    companion object {
        /** 仕様書が求める精度 */
        const val REQUIRED_ACCURACY_M = 5f
        /** これより古い測位はスタート地点に使わない */
        const val MAX_FIX_AGE_MS = 3_000L
    }
}
