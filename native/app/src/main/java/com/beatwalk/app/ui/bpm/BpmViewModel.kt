package com.beatwalk.app.ui.bpm

import android.content.Context
import android.graphics.Bitmap
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.beatwalk.app.data.repository.MusicRepository
import com.beatwalk.app.data.spotify.NowPlaying
import com.beatwalk.app.data.spotify.RemoteState
import com.beatwalk.app.data.spotify.SpotifyPlayerController
import com.beatwalk.app.domain.WalkSessionEngine
import com.beatwalk.app.domain.WalkSessionState
import com.beatwalk.app.service.StepDetectionService
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import javax.inject.Inject

data class BpmUiState(
    val session: WalkSessionState = WalkSessionState(),
    val nowPlaying: NowPlaying? = null,
    val albumArt: Bitmap? = null,
    /** 再生中の曲の登録 BPM（= 目標 BPM） */
    val trackBpm: Float? = null,
    val remote: RemoteState = RemoteState.Disconnected,
) {
    /** 再生ボタンを「一時停止」表示にするか */
    val isPlaying: Boolean get() = session.running && !session.autoPaused && nowPlaying?.isPaused == false

    /** 表示・判定に使う現在 BPM */
    val currentBpm: Int? get() = if (session.manualMode) session.manualBpm else session.cadence

    /** 目標 BPM（曲）と現在 BPM（歩行）の差 */
    val bpmDiff: Int? get() {
        val cur = currentBpm ?: return null
        val target = trackBpm ?: return null
        return cur - Math.round(target)
    }
}

/** BPM 連動再生モードの ViewModel。仕様書 §6.2 BpmViewModel */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class BpmViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val engine: WalkSessionEngine,
    private val player: SpotifyPlayerController,
    music: MusicRepository,
) : ViewModel() {

    private val trackBpm = player.nowPlaying
        .map { it?.uri }
        .flatMapLatest { uri -> if (uri == null) flowOf(null) else music.observeTrackByUri(uri).map { it?.bpm } }

    val state: StateFlow<BpmUiState> = combine(
        engine.state, player.nowPlaying, player.albumArt, trackBpm, player.state,
    ) { session, np, art, bpm, remote ->
        BpmUiState(
            session = session,
            nowPlaying = np,
            albumArt = art?.takeIf { np?.imageUri?.raw == it.first }?.second,
            trackBpm = bpm,
            remote = remote,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), BpmUiState())

    val messages = engine.messages

    /**
     * 再生ボタン。停止中なら「音楽の再生 + 歩行テンポの計測」を同時に開始し、再生中なら両方止める。
     * ACTIVITY_RECOGNITION が許可されていればフォアグラウンドサービスで（画面オフでも継続）、
     * 未許可なら画面表示中のみエンジンを直接動かす。
     */
    fun onPlayPause(canRunForegroundService: Boolean) {
        val s = engine.state.value
        when {
            !s.running -> start(canRunForegroundService)
            s.autoPaused -> engine.resumeFromAutoPause()
            else -> stop()
        }
    }

    /** 次の曲。停止中なら再生ボタンと同じく開始する */
    fun next(canRunForegroundService: Boolean) {
        if (engine.state.value.running) engine.next() else start(canRunForegroundService)
    }

    private fun start(canRunForegroundService: Boolean) {
        if (canRunForegroundService) StepDetectionService.start(context) else engine.start()
    }

    private fun stop() {
        engine.stop()
        StepDetectionService.stop(context)
    }

    /** BPM 連動画面の表示状態。表示中は再生前から歩行テンポを計測する */
    fun setScreenVisible(visible: Boolean) = engine.setScreenVisible(visible)

    fun previous() = engine.previous()
    fun seekTo(positionMs: Long) = engine.seekTo(positionMs)
    fun setManualMode(enabled: Boolean) = engine.setManualMode(enabled)
    fun setManualBpm(bpm: Int) = engine.setManualBpm(bpm)
}
