package com.beatwalk.app.data.calibration

import android.content.Context
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Build
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * キャリブレーション用メトロノーム。スタートの合図（3・2・1・GO）のクリック音と短い振動を出す。
 * 拍の時刻は開始時刻からの絶対時刻で決めるので、処理の遅れが積み重ならない。
 * ネットワーク不要（仕様書 §7.3: キャリブレーションはオフラインで利用可能）。
 */
class Metronome @Inject constructor(
    @ApplicationContext context: Context,
) {
    private val vibrator: Vibrator? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            context.getSystemService(VibratorManager::class.java)?.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            context.getSystemService(Vibrator::class.java)
        }
    private var tone: ToneGenerator? = null
    private var job: Job? = null

    /**
     * @param onBeat 拍ごとに呼ばれる（0 始まりの拍番号）。最初の [accentBeats] 拍は高い音（カウントイン）
     */
    fun start(scope: CoroutineScope, bpm: Int, accentBeats: Int = 0, onBeat: (Int) -> Unit) {
        stop()
        val generator = runCatching { ToneGenerator(AudioManager.STREAM_MUSIC, VOLUME) }.getOrNull()
        tone = generator
        val intervalMs = 60_000.0 / bpm
        job = scope.launch(Dispatchers.Default) {
            val startAt = SystemClock.elapsedRealtime()
            var beat = 0
            while (isActive) {
                val accent = beat < accentBeats
                generator?.startTone(if (accent) ToneGenerator.TONE_PROP_BEEP2 else ToneGenerator.TONE_PROP_BEEP, TONE_MS)
                vibrator?.vibrate(VibrationEffect.createOneShot(if (accent) 60L else VIBRATE_MS, VibrationEffect.DEFAULT_AMPLITUDE))
                onBeat(beat)
                beat++
                val next = startAt + (beat * intervalMs).toLong()
                delay((next - SystemClock.elapsedRealtime()).coerceAtLeast(0))
            }
        }
    }

    fun stop() {
        job?.cancel()
        job = null
        tone?.release()
        tone = null
    }

    private companion object {
        const val VOLUME = 90
        const val TONE_MS = 40
        const val VIBRATE_MS = 35L
    }
}
