package com.beatwalk.app.ui.playlists

import com.beatwalk.app.data.spotify.NowPlaying
import com.beatwalk.app.data.spotify.SpotifyPlayerController
import com.beatwalk.app.domain.WalkSessionEngine
import kotlinx.coroutines.flow.StateFlow
import javax.inject.Inject

/**
 * BPM を登録するときに、その曲を Spotify で流して聴けるようにする（タップテンポ用）。
 * BPM 連動の再生中なら止めてから流す（自動選曲と取り合わないように）。
 */
class TrackPreview @Inject constructor(
    private val player: SpotifyPlayerController,
    private val walk: WalkSessionEngine,
) {
    val nowPlaying: StateFlow<NowPlaying?> get() = player.nowPlaying

    /** この曲が今流れているか */
    fun isPlaying(uri: String): Boolean = player.nowPlaying.value?.let { it.uri == uri && !it.isPaused } == true

    /** 再生 / 一時停止を切り替える。同じ曲が一時停止中なら続きから */
    suspend fun toggle(uri: String) {
        val np = player.nowPlaying.value
        when {
            np?.uri == uri && !np.isPaused -> player.pause()
            np?.uri == uri -> player.resume()
            else -> {
                walk.stop()
                player.play(uri)
            }
        }
    }
}
