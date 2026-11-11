package com.beatwalk.app.ui.calibration

import android.location.Location
import android.os.SystemClock
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.beatwalk.app.data.calibration.CalibrationRepository
import com.beatwalk.app.data.calibration.GpsAccuracyMonitor
import com.beatwalk.app.data.calibration.Metronome
import com.beatwalk.app.data.local.CalibrationWithRuns
import com.beatwalk.app.data.sensor.SensorRepository
import com.beatwalk.app.domain.CalibrationRun
import com.beatwalk.app.domain.GpsSample
import com.beatwalk.app.domain.PathAccumulator
import com.beatwalk.app.domain.StrideCalibration
import com.beatwalk.app.domain.WalkSessionEngine
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import kotlin.math.roundToInt

enum class CalibrationStep { INTRO, DISTANCE, RUN, RESULT }

enum class RunPhase {
    /** スタート待ち */
    READY,
    /** スタートの合図（3・2・1・GO） */
    COUNT_IN,
    /** 歩数と GPS の道のりを測っている */
    MEASURING,
}

data class CalibrationUiState(
    val step: CalibrationStep = CalibrationStep.INTRO,
    /** 選んだ距離（m）。GPS の道のりがこの距離に達したら自動でストップする */
    val distanceM: Double? = null,
    val phase: RunPhase = RunPhase.READY,
    /** 合図の拍（パルス表示用） */
    val beat: Int = 0,
    /** 合図の残り拍数（0 で GO） */
    val countInLeft: Int = 0,
    val liveSteps: Int = 0,
    val liveCadence: Int? = null,
    /** スタートからの道のり（m） */
    val liveDistance: Double = 0.0,
    /** 計測結果 */
    val run: CalibrationRun? = null,
    /** 計測時の GPS 精度（スタートと終了の悪い方、m） */
    val runAccuracy: Float? = null,
    val runError: String? = null,
    val saved: Boolean = false,
    val gpsAccuracy: Float? = null,
)

/**
 * キャリブレーション画面（S-06）。仕様書 §4.3
 *
 * ふだんのペースで 1 回歩き、歩幅 = 歩いた距離 ÷ 歩数 を求める。
 * 「GO」の時点から GPS で道のり（速度 × 時間、[PathAccumulator]）を積み上げ、
 * 選んだ距離に達したら自動でストップする。
 */
@HiltViewModel
class CalibrationViewModel @Inject constructor(
    private val repository: CalibrationRepository,
    private val sensors: SensorRepository,
    private val metronome: Metronome,
    private val gps: GpsAccuracyMonitor,
    private val engine: WalkSessionEngine,
) : ViewModel() {

    private val _state = MutableStateFlow(CalibrationUiState())
    val state: StateFlow<CalibrationUiState> = _state.asStateFlow()

    val heightCm: StateFlow<Int?> = repository.heightCm
    val latest: StateFlow<CalibrationWithRuns?> =
        repository.observeLatest().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val sensorAvailable: Boolean get() = sensors.isAvailable
    val hasLocationPermission: Boolean get() = gps.hasPermission
    val isGpsEnabled: Boolean get() = gps.isGpsEnabled

    private var gpsJob: Job? = null
    private var stepJob: Job? = null
    private val stepTimes = mutableListOf<Long>()

    /** 最新の測位（メイン スレッドで更新） */
    private var latestFix: Location? = null
    /** 計測中のスタート地点（「GO」の時点の測位） */
    private var startFix: Location? = null
    /** 計測中の道のり */
    private var path: PathAccumulator? = null
    private var measureStartMs = Long.MAX_VALUE

    init {
        startGps()
    }

    /** 位置情報の許可後などに GPS を（再）開始する */
    fun startGps() {
        gpsJob?.cancel()
        gpsJob = viewModelScope.launch {
            gps.locations().catch { }.collect { onLocation(it) }
        }
    }

    private fun onLocation(fix: Location) {
        latestFix = fix
        _state.update { it.copy(gpsAccuracy = if (fix.hasAccuracy()) fix.accuracy else null) }
        val s = _state.value
        val accumulator = path ?: return
        if (s.phase != RunPhase.MEASURING) return
        val distance = accumulator.add(fix.toSample())
        _state.update { it.copy(liveDistance = distance) }
        // 選んだ距離に達したら自動でストップ
        if (distance >= (s.distanceM ?: Double.MAX_VALUE)) finishRun(fix)
    }

    fun setHeight(text: String) {
        repository.setHeightCm(text.toIntOrNull()?.takeIf { it in 100..230 })
    }

    fun toDistance() = _state.update { it.copy(step = CalibrationStep.DISTANCE) }

    fun setDistance(meters: Double?) =
        _state.update { it.copy(distanceM = meters?.takeIf { m -> m in MIN_DISTANCE_M..MAX_DISTANCE_M }) }

    fun toRun() {
        if (_state.value.distanceM == null) return
        // BPM 連動の再生中なら合図の音と重ならないよう止める
        engine.stop()
        _state.update { it.copy(step = CalibrationStep.RUN, phase = RunPhase.READY, run = null, runError = null) }
    }

    /** スタート: 「3・2・1・GO」の合図の後、歩数と GPS の道のりの計測を始める */
    fun startRun() {
        if (!hasFreshFix()) {
            _state.update { it.copy(runError = "GPS の測位を待っています。屋外の開けた場所で少し待ってからスタートしてください") }
            return
        }
        stepTimes.clear()
        startFix = null
        path = null
        measureStartMs = Long.MAX_VALUE
        _state.update {
            it.copy(
                phase = RunPhase.COUNT_IN,
                countInLeft = COUNT_IN_BEATS,
                liveSteps = 0,
                liveCadence = null,
                liveDistance = 0.0,
                runError = null,
            )
        }

        // 歩行検出は合図の間から動かしておき（検出器のなじみ）、GO 以降の歩だけ数える
        stepJob?.cancel()
        stepJob = viewModelScope.launch {
            sensors.steps()
                .catch { e -> _state.update { it.copy(runError = e.message ?: "センサーエラー") } }
                .collect { t ->
                    if (t < measureStartMs || _state.value.phase != RunPhase.MEASURING) return@collect
                    stepTimes += t
                    val n = stepTimes.size
                    val cadence = if (n >= 4) {
                        (60_000.0 * (n - 1) / (stepTimes.last() - stepTimes.first())).roundToInt()
                    } else null
                    _state.update { it.copy(liveSteps = n, liveCadence = cadence) }
                }
        }
        // 1 秒ごとに 3・2・1 の合図、4 拍目が GO（音と振動）。歩くペースは指定しない
        metronome.start(viewModelScope, COUNT_IN_BPM, accentBeats = COUNT_IN_BEATS) { beat ->
            _state.update { it.copy(beat = beat, countInLeft = (COUNT_IN_BEATS - beat).coerceAtLeast(0)) }
            if (beat == COUNT_IN_BEATS) {
                viewModelScope.launch(Dispatchers.Main) {
                    beginMeasuring()
                    // GO の音を最後まで鳴らしてから止める（次の拍は 1 秒後なので鳴らない）
                    delay(GO_SOUND_MS)
                    metronome.stop()
                }
            }
        }
    }

    private fun beginMeasuring() {
        if (_state.value.phase != RunPhase.COUNT_IN) return
        val fix = latestFix
        if (fix == null || !hasFreshFix()) {
            stepJob?.cancel()
            _state.update { it.copy(phase = RunPhase.READY, runError = "GPS の測位が途切れました。もう一度スタートしてください") }
            return
        }
        startFix = fix
        path = PathAccumulator(fix.toSample())
        measureStartMs = SystemClock.elapsedRealtime()
        _state.update { it.copy(phase = RunPhase.MEASURING) }
    }

    /** 手動ストップ（予備）。その時点までの道のりで計算する */
    fun stopRun() {
        if (_state.value.phase == RunPhase.COUNT_IN) {
            cancelRun()
            return
        }
        finishRun(latestFix)
    }

    /**
     * 計測を確定して結果画面へ。歩数は測位時刻（[endFix]）までの歩だけを数え、
     * 距離は [endFix] までに積み上げた道のりを使う。
     */
    private fun finishRun(endFix: Location?) {
        if (_state.value.phase != RunPhase.MEASURING) return
        metronome.stop()
        stepJob?.cancel()
        val start = startFix
        val accumulator = path
        startFix = null
        path = null
        if (start == null || endFix == null || accumulator == null) {
            _state.update { it.copy(phase = RunPhase.READY, runError = "GPS の位置が取得できませんでした。もう一度計測してください") }
            return
        }
        val endMs = endFix.elapsedRealtimeNanos / 1_000_000
        val run = CalibrationRun.fromSteps(accumulator.distanceM, stepTimes.filter { it <= endMs })
        if (run == null) {
            _state.update {
                it.copy(
                    phase = RunPhase.READY,
                    runError = "歩数が少なすぎます（${StrideCalibration.MIN_STEPS} 歩以上必要）。「GO」の合図で歩き出してください",
                )
            }
            return
        }
        _state.update {
            it.copy(
                step = CalibrationStep.RESULT,
                phase = RunPhase.READY,
                run = run,
                runAccuracy = maxOf(start.accuracy, endFix.accuracy),
                liveDistance = run.distanceM,
                runError = null,
                saved = false,
            )
        }
    }

    /** 計測を中止してスタート前に戻る */
    fun cancelRun() {
        metronome.stop()
        stepJob?.cancel()
        startFix = null
        path = null
        _state.update { it.copy(phase = RunPhase.READY, runError = null) }
    }

    /** 結果画面からもう一度計測する */
    fun retry() {
        cancelRun()
        _state.update { it.copy(step = CalibrationStep.RUN, run = null, saved = false) }
    }

    fun save() {
        val s = _state.value
        val run = s.run ?: return
        viewModelScope.launch {
            repository.save(run, s.distanceM ?: run.distanceM)
            _state.update { it.copy(saved = true) }
        }
    }

    /** 最初からやり直す */
    fun restart() {
        cancelRun()
        _state.update { CalibrationUiState(distanceM = it.distanceM, gpsAccuracy = it.gpsAccuracy) }
    }

    /** 前回の計測から何日たったか */
    fun daysSince(measuredAt: Long): Long =
        TimeUnit.MILLISECONDS.toDays(System.currentTimeMillis() - measuredAt)

    private fun Location.toSample() = GpsSample(
        timeMs = elapsedRealtimeNanos / 1_000_000,
        latitude = latitude,
        longitude = longitude,
        speedMps = if (hasSpeed()) speed else null,
        accuracyM = if (hasAccuracy()) accuracy else null,
    )

    private fun hasFreshFix(): Boolean {
        val fix = latestFix ?: return false
        val ageMs = SystemClock.elapsedRealtime() - fix.elapsedRealtimeNanos / 1_000_000
        return ageMs <= GpsAccuracyMonitor.MAX_FIX_AGE_MS
    }

    override fun onCleared() {
        metronome.stop()
        super.onCleared()
    }

    companion object {
        /** 合図: 3・2・1 の 3 拍のあと 4 拍目で GO */
        private const val COUNT_IN_BEATS = 3
        /** 合図の間隔（1 秒ごと） */
        private const val COUNT_IN_BPM = 60
        private const val GO_SOUND_MS = 300L
        /** GPS の誤差（数 m）の影響を抑えるため、短すぎる距離は選べない */
        const val MIN_DISTANCE_M = 30.0
        const val MAX_DISTANCE_M = 300.0
    }
}
