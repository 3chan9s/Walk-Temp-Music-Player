package com.beatwalk.app.data.sensor

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Handler
import android.os.HandlerThread
import com.beatwalk.app.domain.StepDetector
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import javax.inject.Inject
import javax.inject.Singleton

class SensorUnavailableException(message: String) : Exception(message)

/**
 * 加速度センサー（TYPE_ACCELEROMETER, 50 Hz）から歩行ステップを検出する。仕様書 §4.1.1 / §6.2 SensorRepository
 */
@Singleton
class SensorRepository @Inject constructor(
    @ApplicationContext context: Context,
) {
    private val sensorManager = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager

    val isAvailable: Boolean get() = sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER) != null

    /**
     * 検出した1歩ごとに、そのピーク時刻（SystemClock.elapsedRealtime 基準の ms）を流す。
     * センサー登録に失敗した場合は [SensorUnavailableException] で終了する。
     */
    fun steps(): Flow<Long> = callbackFlow {
        val sensor = sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
            ?: throw SensorUnavailableException("加速度センサーが見つかりません")
        val detector = StepDetector()
        val thread = HandlerThread("step-detector").apply { start() }
        val listener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent) {
                val v = event.values
                detector.onSample(event.timestamp, v[0], v[1], v[2])?.let { trySend(it) }
            }

            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
        }
        val registered = sensorManager.registerListener(listener, sensor, SAMPLING_PERIOD_US, Handler(thread.looper))
        if (!registered) {
            thread.quitSafely()
            throw SensorUnavailableException("加速度センサーの登録に失敗しました")
        }
        awaitClose {
            sensorManager.unregisterListener(listener)
            thread.quitSafely()
        }
    }

    private companion object {
        /** 50 Hz */
        const val SAMPLING_PERIOD_US = 20_000
    }
}
