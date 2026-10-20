package com.beatwalk.app.domain

import android.os.SystemClock
import com.beatwalk.app.data.repository.MusicRepository
import com.beatwalk.app.data.sensor.SensorRepository
import com.beatwalk.app.data.sensor.SensorUnavailableException
import com.beatwalk.app.data.spotify.NowPlaying
import com.beatwalk.app.data.spotify.SpotifyPlayerController
import com.beatwalk.app.di.ApplicationScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.roundToInt

data class WalkSessionState(
    val running: Boolean = false,
    /** 直近 2 秒以内に歩行ピークがあるか */
    val walking: Boolean = false,
    /** 現在の歩行テンポ（歩/分）。リアルタイム表示用 */
    val cadence: Int? = null,
    val steps: Int = 0,
    /** 歩行ピークごとに増える値（パルスアニメーション同期用） */
    val stepPulse: Long = 0,
    /** センサー利用不可時などの BPM 手動入力モード（仕様書 §9） */
    val manualMode: Boolean = false,
    val manualBpm: Int = 110,
    val shuffle: Boolean = false,
    /** 直近の選曲に使った BPM（±7 判定の基準） */
    val selectionBpm: Double? = null,
    val lastSelectionInRange: Boolean = true,
    /** 静止判定で自動一時停止中 */
    val autoPaused: Boolean = false,
    val sensorError: String? = null,
    val startedAtMs: Long? = null,
)

/**
 * BPM 連動再生モードの中核。仕様書 §4.1（F-01 / F-02）
 *
 * - 歩行ピーク毎に BPM 表示を更新（レイテンシ最小化）
 * - 2 秒ごとに選曲判定・静止判定を実施
 * - 初回は即時再生、以降は BPM 変化 ±7 以上か曲終盤でのみ次曲をキューイング
 * - 2 秒間ピーク未検出で一時停止、歩行再開で再開
 *
 * アプリスコープで動作し、[com.beatwalk.app.service.StepDetectionService] が
 * フォアグラウンドサービスとしてプロセスを維持する。
 */
@Singleton
class WalkSessionEngine @Inject constructor(
    private val sensors: SensorRepository,
    private val music: MusicRepository,
    private val player: SpotifyPlayerController,
    @ApplicationScope private val scope: CoroutineScope,
) {
    private val _state = MutableStateFlow(WalkSessionState())
    val state: StateFlow<WalkSessionState> = _state.asStateFlow()

    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val messages: SharedFlow<String> = _messages.asSharedFlow()

    private val estimator = CadenceEstimator()
    private val selector = TrackSelector()
    private val decisionMutex = Mutex()

    private var sensorJob: Job? = null
    private var tickJob: Job? = null
    private var playerJob: Job? = null

    /** BeatWalk が再生/キューした曲の URI */
    private var currentTrackUri: String? = null
    private val queuedUris = ArrayDeque<String>()
    private var queuedForCurrentTrack = false
    private var userPaused = false

    fun start() {
        if (_state.value.running) return
        estimator.reset()
        currentTrackUri = null
        queuedUris.clear()
        queuedForCurrentTrack = false
        userPaused = false
        _state.update {
            WalkSessionState(
                running = true,
                manualMode = it.manualMode || !sensors.isAvailable,
                manualBpm = it.manualBpm,
                shuffle = it.shuffle,
                sensorError = if (sensors.isAvailable) null else "加速度センサーが利用できません",
                startedAtMs = System.currentTimeMillis(),
            )
        }
        if (!_state.value.manualMode) startSensor()
        tickJob = scope.launch {
            while (isActive) {
                delay(EVALUATE_INTERVAL_MS)
                runCatching { evaluate() }.onFailure { if (it is CancellationException) throw it }
            }
        }
        playerJob = scope.launch {
            player.nowPlaying.filterNotNull().distinctUntilChangedBy { it.uri }.collect { onTrackChanged(it) }
        }
        // 手動モードは歩行検出を待たずに再生開始
        if (_state.value.manualMode) scope.launch { evaluate() }
    }

    fun stop() {
        if (!_state.value.running) return
        sensorJob?.cancel()
        tickJob?.cancel()
        playerJob?.cancel()
        sensorJob = null
        tickJob = null
        playerJob = null
        _state.update { it.copy(running = false, walking = false, autoPaused = false) }
        if (currentTrackUri != null) scope.launch { runCatching { player.pause() } }
    }

    private fun startSensor() {
        sensorJob?.cancel()
        sensorJob = scope.launch {
            sensors.steps()
                .catch { e ->
                    val msg = (e as? SensorUnavailableException)?.message ?: "センサーエラー: ${e.message}"
                    _state.update { it.copy(sensorError = msg, manualMode = true) }
                    _messages.tryEmit("$msg。BPM 手動入力モードに切り替えました")
                }
                .collect { stepMs ->
                    val bpm = estimator.onStep(stepMs)
                    _state.update {
                        it.copy(
                            steps = estimator.totalSteps,
                            stepPulse = it.stepPulse + 1,
                            cadence = bpm?.roundToInt() ?: it.cadence,
                            walking = true,
                        )
                    }
                }
        }
    }

    /** 2 秒ごとの選曲・静止判定 */
    private suspend fun evaluate() = decisionMutex.withLock {
        val s = _state.value
        if (!s.running) return@withLock
        val now = SystemClock.elapsedRealtime()

        val bpm: Double = if (s.manualMode) {
            s.manualBpm.toDouble()
        } else {
            val current = estimator.current(now)
            if (current == null) {
                // 静止判定: 2 秒間ピーク未検出 → 一時停止
                _state.update { it.copy(walking = false, cadence = null) }
                if (currentTrackUri != null && !s.autoPaused && !userPaused &&
                    player.nowPlaying.value?.isPaused == false
                ) {
                    safely { player.pause() }
                    _state.update { it.copy(autoPaused = true) }
                }
                return@withLock
            }
            current
        }

        if (s.autoPaused) {
            safely { player.resume() }
            _state.update { it.copy(autoPaused = false) }
        }

        val nowPlaying = player.nowPlaying.value
        when {
            currentTrackUri == null -> selectAndPlay(bpm, immediate = true)
            TrackSelector.shouldRequeue(s.selectionBpm, bpm) -> selectAndPlay(bpm, immediate = false)
            !queuedForCurrentTrack && nowPlaying != null && nowPlaying.uri == currentTrackUri &&
                !nowPlaying.isPaused && nowPlaying.remainingMs() < QUEUE_BEFORE_END_MS ->
                selectAndPlay(bpm, immediate = false)
        }
    }

    /** 選曲して即時再生（immediate）またはキュー追加 */
    private suspend fun selectAndPlay(bpm: Double, immediate: Boolean): Boolean {
        val candidates = music.candidates()
        val selection = selector.select(bpm, candidates, music.recentTrackIds(), _state.value.shuffle)
        if (selection == null) {
            _messages.tryEmit("BPM 登録済みの曲がありません。プレイリスト管理で曲と BPM を登録してください")
            // 次回 tick で同じメッセージを連発しないよう基準 BPM だけ更新
            _state.update { it.copy(selectionBpm = bpm) }
            return false
        }
        val uri = selection.track.uri
        val ok = safely { if (immediate) player.play(uri) else player.queue(uri) }
        if (!ok) return false
        music.recordPlay(selection.track.id, bpm)
        if (immediate) {
            currentTrackUri = uri
            queuedUris.clear()
            queuedForCurrentTrack = false
            userPaused = false
        } else {
            queuedUris.addLast(uri)
            queuedForCurrentTrack = true
        }
        _state.update { it.copy(selectionBpm = bpm, lastSelectionInRange = selection.inRange) }
        return true
    }

    private suspend fun onTrackChanged(np: NowPlaying) = decisionMutex.withLock {
        if (queuedUris.firstOrNull() == np.uri) queuedUris.removeFirst()
        if (currentTrackUri != null && np.uri != currentTrackUri) {
            currentTrackUri = np.uri
            queuedForCurrentTrack = queuedUris.isNotEmpty()
        }
    }

    // ---- ユーザー操作（仕様書 §4.1.3 再生コントロール） ----

    fun next() = scope.launch {
        decisionMutex.withLock {
            if (queuedUris.isNotEmpty()) {
                safely { player.skipNext() }
            } else {
                selectAndPlay(currentBpm() ?: _state.value.manualBpm.toDouble(), immediate = true)
            }
        }
    }

    fun previous() = scope.launch { safely { player.skipPrevious() } }

    fun togglePlayPause() = scope.launch {
        decisionMutex.withLock {
            val np = player.nowPlaying.value
            if (np == null || currentTrackUri == null) {
                selectAndPlay(currentBpm() ?: _state.value.manualBpm.toDouble(), immediate = true)
            } else if (np.isPaused) {
                userPaused = false
                safely { player.resume() }
            } else {
                userPaused = true
                safely { player.pause() }
            }
            _state.update { it.copy(autoPaused = false) }
        }
    }

    fun toggleShuffle() {
        val enabled = !_state.value.shuffle
        _state.update { it.copy(shuffle = enabled) }
        scope.launch { safely { player.setShuffle(enabled) } }
    }

    fun setManualMode(enabled: Boolean) {
        if (!enabled && !sensors.isAvailable) {
            _messages.tryEmit("加速度センサーが利用できないため手動モードを解除できません")
            return
        }
        _state.update { it.copy(manualMode = enabled, sensorError = if (enabled) it.sensorError else null) }
        if (_state.value.running) {
            if (enabled) {
                sensorJob?.cancel()
                scope.launch { evaluate() }
            } else {
                estimator.reset()
                startSensor()
            }
        }
    }

    fun setManualBpm(bpm: Int) {
        _state.update { it.copy(manualBpm = bpm.coerceIn(CadenceEstimator.MIN_BPM, CadenceEstimator.MAX_BPM)) }
    }

    private fun currentBpm(): Double? {
        val s = _state.value
        return if (s.manualMode) s.manualBpm.toDouble() else estimator.current(SystemClock.elapsedRealtime())
    }

    private suspend fun safely(block: suspend () -> Unit): Boolean = try {
        block()
        true
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        _messages.tryEmit(e.message ?: "再生操作に失敗しました")
        false
    }

    private companion object {
        /** 検出更新間隔（仕様書 §4.1.1） */
        const val EVALUATE_INTERVAL_MS = 2_000L
        /** 曲終盤のこの時間内に入ったら次曲をキューイング */
        const val QUEUE_BEFORE_END_MS = 15_000L
    }
}
