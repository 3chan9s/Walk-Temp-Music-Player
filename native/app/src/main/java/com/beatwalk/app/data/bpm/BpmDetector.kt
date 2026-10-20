package com.beatwalk.app.data.bpm

import android.content.Context
import com.beatwalk.app.data.local.BpmSource
import com.beatwalk.app.data.local.MusicDao
import com.beatwalk.app.data.local.TrackEntity
import com.beatwalk.app.data.remote.DeezerApi
import com.beatwalk.app.data.remote.DeezerTrackDto
import com.beatwalk.app.data.remote.SpotifyWebApi
import com.beatwalk.app.di.PlainHttpClient
import com.beatwalk.app.domain.TempoEstimator
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.abs

sealed interface BpmDetection {
    data class Found(val bpm: Float, val source: BpmSource) : BpmDetection
    data class Failed(val reason: String) : BpmDetection
}

/**
 * 曲の BPM を自動で求めてローカル DB に保存する（一度計測した曲は二度と計測しない）。
 *
 * 1. Spotify の ISRC で Deezer の同一楽曲を特定（なければ曲名・アーティスト名で検索）
 * 2. Deezer に BPM が登録されていればそれを使う
 * 3. 未登録なら 30 秒の試聴音声をダウンロードして [TempoEstimator] で解析
 */
@Singleton
class BpmDetector @Inject constructor(
    @ApplicationContext private val context: Context,
    private val deezer: DeezerApi,
    private val spotify: SpotifyWebApi,
    private val dao: MusicDao,
    @PlainHttpClient private val http: OkHttpClient,
) {
    private val estimator = TempoEstimator()

    suspend fun tracksWithoutBpm(playlistId: String): List<TrackEntity> = dao.tracksWithoutBpm(playlistId)

    /** 計測して、成功したら DB に保存する */
    suspend fun detectAndSave(track: TrackEntity): BpmDetection {
        val result = try {
            detect(track)
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            BpmDetection.Failed("通信エラー")
        } catch (e: Exception) {
            BpmDetection.Failed(e.message ?: "エラー")
        }
        if (result is BpmDetection.Found) dao.setBpm(track.id, result.bpm, result.source)
        return result
    }

    private suspend fun detect(track: TrackEntity): BpmDetection {
        val match = findOnDeezer(track) ?: return BpmDetection.Failed("Deezer に曲が見つかりません")
        if (match.bpm > 0f) return BpmDetection.Found(match.bpm, BpmSource.DEEZER)
        val preview = match.preview?.takeIf { it.isNotBlank() } ?: return BpmDetection.Failed("試聴音声がありません")
        val estimate = analyzePreview(preview) ?: return BpmDetection.Failed("拍をはっきり検出できませんでした")
        return BpmDetection.Found(estimate, BpmSource.ANALYZED)
    }

    private suspend fun findOnDeezer(track: TrackEntity): DeezerTrackDto? {
        val isrc = track.isrc ?: runCatching { spotify.track(track.id).externalIds?.isrc }.getOrNull()
            ?.also { dao.setIsrc(track.id, it) }
        if (isrc != null) {
            val byIsrc = deezer.trackByIsrc(isrc)
            if (byIsrc.error == null && byIsrc.id != 0L) return byIsrc
        }
        // ISRC で見つからない場合は曲名とアーティスト名で検索し、再生時間が近いものを採用
        val artist = track.artist.substringBefore(",").trim()
        val queries = listOf("artist:\"$artist\" track:\"${track.name}\"", "${track.name} $artist")
        for (q in queries) {
            val hits = deezer.search(q).data
            val hit = hits.firstOrNull { durationMatches(track, it) } ?: continue
            return deezer.track(hit.id).takeIf { it.error == null }
        }
        return null
    }

    private fun durationMatches(track: TrackEntity, candidate: DeezerTrackDto): Boolean {
        val ms = track.durationMs ?: return true
        return abs(ms / 1000 - candidate.duration) <= DURATION_TOLERANCE_SEC
    }

    private suspend fun analyzePreview(url: String): Float? = withContext(Dispatchers.IO) {
        val file = File.createTempFile("bpm_preview", ".mp3", context.cacheDir)
        try {
            http.newCall(Request.Builder().url(url).build()).execute().use { response ->
                if (!response.isSuccessful) throw IOException("試聴音声のダウンロードに失敗しました (${response.code})")
                file.outputStream().use { out -> response.body!!.byteStream().copyTo(out) }
            }
            withContext(Dispatchers.Default) {
                val audio = AudioDecoder.decodeMono(file)
                estimator.estimate(audio.samples, audio.sampleRate)?.bpm
            }
        } finally {
            file.delete()
        }
    }

    private companion object {
        const val DURATION_TOLERANCE_SEC = 5
    }
}
