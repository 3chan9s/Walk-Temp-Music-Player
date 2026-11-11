package com.beatwalk.app.ui.nav.map

import android.content.Context
import android.hardware.GeomagneticField
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.view.Surface
import android.view.WindowManager
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/**
 * スマホが向いている方角（真北から時計回りの度数）をコンパスで求める。
 *
 * 画面の上方向とカメラ方向（画面の裏側）を足し合わせて水平方向の向きを出すので、
 * スマホを寝かせて持っても立てて持っても安定する。磁北は現在地の偏角で真北に直す。
 */
internal class HeadingSensor(context: Context, private val onHeading: (Float) -> Unit) : SensorEventListener {
    private val sensorManager = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    private val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val sensor: Sensor? = sensorManager.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
    private val r = FloatArray(9)

    /** 平滑化した向き（単位ベクトル） */
    private var sx = 0.0
    private var sy = 0.0
    private var hasValue = false
    private var lastSent = Float.NaN

    /** 磁北→真北の補正（度）。日本ではおよそ −7〜−9° */
    private var declination = 0f
    private var declinationSet = false

    val available: Boolean get() = sensor != null

    fun start() {
        sensor?.let { sensorManager.registerListener(this, it, SensorManager.SENSOR_DELAY_UI) }
    }

    fun stop() {
        sensorManager.unregisterListener(this)
        hasValue = false
        lastSent = Float.NaN
    }

    fun setLocation(latitude: Double, longitude: Double) {
        if (declinationSet) return
        declination = GeomagneticField(latitude.toFloat(), longitude.toFloat(), 0f, System.currentTimeMillis()).declination
        declinationSet = true
    }

    override fun onSensorChanged(event: SensorEvent) {
        SensorManager.getRotationMatrixFromVector(r, event.values)
        // r の列 = 端末の X/Y/Z 軸を世界座標（東, 北, 上）で表したもの
        @Suppress("DEPRECATION")
        val rotation = windowManager.defaultDisplay.rotation
        // 画面の「上」にあたる端末の軸
        val (upE, upN) = when (rotation) {
            Surface.ROTATION_90 -> -r[0] to -r[3]
            Surface.ROTATION_180 -> -r[1] to -r[4]
            Surface.ROTATION_270 -> r[0] to r[3]
            else -> r[1] to r[4]
        }
        // カメラ方向（−Z）を足す。立てて持ったときは画面の上が真上を向くため、こちらが効く
        val e = (upE - r[2]).toDouble()
        val n = (upN - r[5]).toDouble()
        if (hypot(e, n) < 1e-3) return
        val angle = atan2(e, n)
        val cx = cos(angle)
        val cy = sin(angle)
        if (!hasValue) {
            sx = cx; sy = cy; hasValue = true
        } else {
            sx = SMOOTHING * sx + (1 - SMOOTHING) * cx
            sy = SMOOTHING * sy + (1 - SMOOTHING) * cy
        }
        val heading = ((Math.toDegrees(atan2(sy, sx)) + declination + 360.0) % 360.0).toFloat()
        // 1° 未満の変化では地図を描き直さない
        if (lastSent.isNaN() || angleDiff(heading, lastSent) >= 1f) {
            lastSent = heading
            onHeading(heading)
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    private fun angleDiff(a: Float, b: Float): Float {
        val d = abs(a - b) % 360f
        return if (d > 180f) 360f - d else d
    }

    private companion object {
        const val SMOOTHING = 0.85
    }
}
