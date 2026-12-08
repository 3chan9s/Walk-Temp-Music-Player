package com.beatwalk.app.ui.nav

import android.graphics.Bitmap
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.beatwalk.app.data.spotify.NowPlaying
import com.beatwalk.app.data.spotify.SpotifyPlayerController
import com.beatwalk.app.domain.WalkSessionEngine
import com.beatwalk.app.domain.nav.NavState
import com.beatwalk.app.domain.nav.NavigationEngine
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

data class NavUiState(
    val nav: NavState = NavState(),
    val nowPlaying: NowPlaying? = null,
    val albumArt: Bitmap? = null,
    val musicRunning: Boolean = false,
    /** 今の歩くテンポ（歩/分） */
    val cadence: Int? = null,
) {
    val isPlaying: Boolean get() = musicRunning && nowPlaying?.isPaused == false
}

/** ナビゲーション再生画面（S-05）。仕様書 §4.2.4 */
@HiltViewModel
class NavViewModel @Inject constructor(
    private val navigation: NavigationEngine,
    private val walk: WalkSessionEngine,
    private val player: SpotifyPlayerController,
) : ViewModel() {

    val state: StateFlow<NavUiState> = combine(
        navigation.state, player.nowPlaying, player.albumArt, walk.state,
    ) { nav, np, art, session ->
        NavUiState(
            nav = nav,
            nowPlaying = np,
            albumArt = art?.takeIf { np?.imageUri?.raw == it.first }?.second,
            musicRunning = session.running,
            cadence = session.cadence,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), NavUiState(nav = navigation.state.value))

    /** ミニプレイヤーの再生/一時停止。ナビは止めない */
    fun playPause() {
        if (!walk.state.value.running) {
            walk.start()
            return
        }
        val np = player.nowPlaying.value
        viewModelScope.launch {
            runCatching { if (np == null || np.isPaused) player.resume() else player.pause() }
        }
    }

    fun next() {
        if (walk.state.value.running) walk.next() else walk.start()
    }

    fun clearMessage() = navigation.clearMessage()

    /** 電車ナビ: 乗る駅に着いた */
    fun boarded() = navigation.boardedManually()

    /** 電車ナビ: 電車を降りた */
    fun alighted() = navigation.alightedManually()

    /** ナビを終了（音楽も止める） */
    fun stop() = navigation.stop()
}
