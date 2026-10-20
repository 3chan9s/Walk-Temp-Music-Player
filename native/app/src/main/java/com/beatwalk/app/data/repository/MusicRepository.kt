package com.beatwalk.app.data.repository

import android.content.Context
import com.beatwalk.app.data.local.BpmSource
import com.beatwalk.app.data.local.MusicDao
import com.beatwalk.app.data.local.PlayHistoryEntity
import com.beatwalk.app.data.local.PlaylistEntity
import com.beatwalk.app.data.local.PlaylistSummary
import com.beatwalk.app.data.local.PlaylistTrackCrossRef
import com.beatwalk.app.data.local.TrackEntity
import com.beatwalk.app.data.remote.SpotifyWebApi
import com.beatwalk.app.data.remote.TrackDto
import com.beatwalk.app.domain.TrackCandidate
import com.beatwalk.app.domain.TrackSelector
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import retrofit2.HttpException
import java.time.Instant
import javax.inject.Inject
import javax.inject.Singleton

data class ImportResult(val playlists: Int, val tracks: Int, val skipped: Int)

/**
 * 楽曲・プレイリスト・BPM のデータソースを抽象化する。仕様書 §6.2 SpotifyRepository 相当（ライブラリ側）
 *
 * BPM の取得元（優先順）:
 * 1. ユーザー手動登録 / JSON インポート（ローカル BPM DB）
 * 2. Spotify Audio Features API（利用可能なアプリのみ。403 なら以後は呼ばない）
 */
@Singleton
class MusicRepository @Inject constructor(
    @ApplicationContext context: Context,
    private val api: SpotifyWebApi,
    private val dao: MusicDao,
    private val json: Json,
) {
    private val prefs = context.getSharedPreferences("music_repo", Context.MODE_PRIVATE)

    /** null = 未確認, true = 利用可能, false = 403 等で利用不可 */
    var audioFeaturesAvailable: Boolean?
        get() = if (prefs.contains(KEY_AF)) prefs.getBoolean(KEY_AF, false) else null
        private set(value) {
            prefs.edit().apply { if (value == null) remove(KEY_AF) else putBoolean(KEY_AF, value) }.apply()
        }

    fun observePlaylists(): Flow<List<PlaylistSummary>> = dao.observePlaylistSummaries()

    /** プレイリスト ID → モザイク用のアルバムアート URL（重複を除いて最大 4 枚） */
    fun observePlaylistMosaics(): Flow<Map<String, List<String>>> =
        dao.observePlaylistTrackImages().map { rows ->
            rows.groupBy({ it.playlistId }, { it.imageUrl }).mapValues { (_, urls) -> urls.distinct().take(4) }
        }
    fun observePlaylist(id: String): Flow<PlaylistEntity?> = dao.observePlaylist(id)
    fun observePlaylistTracks(id: String): Flow<List<TrackEntity>> = dao.observePlaylistTracks(id)
    fun observeTrackByUri(uri: String): Flow<TrackEntity?> = dao.observeTrackByUri(uri)

    /** 自分のプレイリスト一覧を Spotify から同期（優先/有効フラグは保持） */
    suspend fun syncPlaylists(): Int {
        val me = api.me()
        ensureLocalPlaylist(LIKED_PLAYLIST_ID, "お気に入りの曲", "Spotify")
        ensureLocalPlaylist(MANUAL_PLAYLIST_ID, "手動追加した曲", "BeatWalk")
        var offset = 0
        var count = 0
        while (true) {
            val page = api.myPlaylists(offset = offset)
            page.items.forEach { p ->
                val canRead = p.owner?.id == me.id || p.collaborative
                val image = p.images?.firstOrNull()?.url
                val updated = dao.updatePlaylistMeta(p.id, p.name, image, p.owner?.displayName, p.totalTracks, canRead)
                if (updated == 0) {
                    dao.upsertPlaylist(
                        PlaylistEntity(
                            id = p.id, name = p.name, imageUrl = image, ownerName = p.owner?.displayName,
                            remoteTotal = p.totalTracks, canReadItems = canRead,
                        )
                    )
                }
                count++
            }
            if (page.next == null || page.items.isEmpty()) break
            offset += page.items.size
        }
        return count
    }

    /** プレイリストの楽曲を取得してローカル DB に保存し、可能なら Audio Features で BPM を補完する */
    suspend fun importPlaylistTracks(playlistId: String): Int {
        val dtos = mutableListOf<TrackDto>()
        var offset = 0
        while (dtos.size < MAX_TRACKS_PER_PLAYLIST) {
            val (items, hasNext) = if (playlistId == LIKED_PLAYLIST_ID) {
                api.savedTracks(offset = offset).let { p -> p.items.mapNotNull { it.track } to (p.next != null) }
            } else {
                api.playlistItems(playlistId, offset = offset).let { p -> p.items.mapNotNull { it.resolved } to (p.next != null) }
            }
            dtos += items
            if (!hasNext || items.isEmpty()) break
            offset += items.size
        }
        val tracks = dtos.filter { it.isPlayableTrack }.distinctBy { it.id }.map { it.toEntity() }
        dao.replacePlaylistTracks(playlistId, tracks)
        dao.setSyncedAt(playlistId, System.currentTimeMillis())
        fillBpmFromAudioFeatures(tracks.map { it.id })
        return tracks.size
    }

    /** Audio Features API で BPM（tempo）を取得。仕様書 §5.3。利用不可（403）を検知したら以後スキップ */
    private suspend fun fillBpmFromAudioFeatures(trackIds: List<String>) {
        if (audioFeaturesAvailable == false) return
        for (id in trackIds) {
            val existing = dao.getTrack(id)
            if (existing?.bpm != null) continue
            try {
                val tempo = api.audioFeatures(id).tempo
                audioFeaturesAvailable = true
                if (tempo != null && tempo > 0) dao.setBpm(id, tempo, BpmSource.AUDIO_FEATURES)
            } catch (e: HttpException) {
                if (e.code() == 403 || (e.code() == 404 && audioFeaturesAvailable == null)) {
                    audioFeaturesAvailable = false
                    return
                }
            }
        }
    }

    /** 楽曲検索（Dev Mode では limit 上限 10） */
    suspend fun search(query: String): List<TrackEntity> {
        val result = api.search(query).tracks?.items.orEmpty()
        return result.filter { it.isPlayableTrack }.map { dto ->
            val entity = dto.toEntity()
            val known = dao.getTrack(entity.id)
            entity.copy(bpm = known?.bpm, bpmSource = known?.bpmSource)
        }
    }

    /** 検索結果の曲を「手動追加した曲」に BPM 付きで登録 */
    suspend fun addToManualLibrary(track: TrackEntity, bpm: Float) {
        ensureLocalPlaylist(MANUAL_PLAYLIST_ID, "手動追加した曲", "BeatWalk")
        dao.upsertTrackKeepingBpm(track)
        dao.setBpm(track.id, bpm, BpmSource.MANUAL)
        val next = dao.maxPosition(MANUAL_PLAYLIST_ID) + 1
        dao.insertPlaylistTracks(listOf(PlaylistTrackCrossRef(MANUAL_PLAYLIST_ID, track.id, next)))
    }

    suspend fun removeFromPlaylist(playlistId: String, trackId: String) = dao.removeFromPlaylist(playlistId, trackId)

    suspend fun setBpm(trackId: String, bpm: Float?) =
        dao.setBpm(trackId, bpm, if (bpm == null) null else BpmSource.MANUAL)

    suspend fun setPreferred(playlistId: String, preferred: Boolean) = dao.setPreferred(playlistId, preferred)
    suspend fun setEnabled(playlistId: String, enabled: Boolean) = dao.setEnabled(playlistId, enabled)

    suspend fun candidates(): List<TrackCandidate> =
        dao.selectionCandidates().map { TrackCandidate(it.id, it.uri, it.bpm, it.preferred) }

    suspend fun recentTrackIds(): List<String> = dao.recentTrackIds(TrackSelector.HISTORY_SIZE)

    suspend fun recordPlay(trackId: String, detectedBpm: Double) {
        dao.insertHistory(PlayHistoryEntity(trackId = trackId, detectedBpm = detectedBpm.toFloat()))
        dao.trimHistory()
    }

    /**
     * Web 版 BeatWalk の playlistBpmDatabase.json 形式をインポートする。
     * Spotify のトラック ID（22 文字の base62）でない曲は再生できないためスキップする。
     */
    suspend fun importBpmJson(text: String): ImportResult {
        val db = json.decodeFromString<BpmDbJson>(text)
        var trackCount = 0
        var skipped = 0
        fun BpmDbTrack.toEntityOrNull(): TrackEntity? =
            if (SPOTIFY_ID.matches(id) && bpm > 0) {
                TrackEntity(id = id, uri = "spotify:track:$id", name = name, artist = artist)
            } else null

        val importedIds = mutableSetOf<String>()
        suspend fun importTrack(t: BpmDbTrack): TrackEntity? {
            val entity = t.toEntityOrNull() ?: run { if (importedIds.add("skip:${t.id}")) skipped++; return null }
            dao.upsertTrackKeepingBpm(entity)
            dao.setBpm(entity.id, t.bpm, BpmSource.IMPORT)
            if (importedIds.add(entity.id)) trackCount++
            return entity
        }

        var playlistCount = 0
        db.playlists.values.forEach { p ->
            val entities = p.tracks.values.mapNotNull { importTrack(it) }
            if (entities.isEmpty()) return@forEach
            val id = "import:${p.id}"
            if (dao.getPlaylist(id) == null) {
                dao.upsertPlaylist(PlaylistEntity(id = id, name = p.name, ownerName = "インポート", remoteTotal = entities.size))
            }
            dao.clearPlaylistTracks(id)
            dao.insertPlaylistTracks(entities.mapIndexed { i, t -> PlaylistTrackCrossRef(id, t.id, i) })
            playlistCount++
        }
        // プレイリストに属さないトラックは「手動追加した曲」へ
        val loose = db.tracks.values.filter { it.id !in importedIds }.mapNotNull { importTrack(it) }
        if (loose.isNotEmpty()) {
            ensureLocalPlaylist(MANUAL_PLAYLIST_ID, "手動追加した曲", "BeatWalk")
            val start = dao.maxPosition(MANUAL_PLAYLIST_ID) + 1
            dao.insertPlaylistTracks(loose.mapIndexed { i, t -> PlaylistTrackCrossRef(MANUAL_PLAYLIST_ID, t.id, start + i) })
        }
        return ImportResult(playlistCount, trackCount, skipped)
    }

    /** BPM 登録済みの曲を Web 版と同じ JSON 形式でエクスポートする */
    suspend fun exportBpmJson(): String {
        val now = Instant.now().toString()
        val tracks = dao.tracksWithBpm().associate { t ->
            t.id to BpmDbTrack(t.id, t.name, t.artist, t.bpm ?: 0f, t.bpmSource?.name)
        }
        return json.encodeToString(BpmDbJson.serializer(), BpmDbJson(version = "1.0", updatedAt = now, tracks = tracks))
    }

    private suspend fun ensureLocalPlaylist(id: String, name: String, owner: String) {
        if (dao.getPlaylist(id) == null) {
            dao.upsertPlaylist(PlaylistEntity(id = id, name = name, ownerName = owner))
        }
    }

    private fun TrackDto.toEntity() = TrackEntity(
        id = id!!,
        uri = uri!!,
        name = name,
        artist = artists.joinToString(", ") { it.name },
        album = album?.name,
        imageUrl = album?.images?.lastOrNull { (it.width ?: 0) >= 300 }?.url ?: album?.images?.firstOrNull()?.url,
        durationMs = durationMs,
        isrc = externalIds?.isrc,
    )

    @Serializable
    private data class BpmDbTrack(
        val id: String,
        val name: String = "",
        val artist: String = "",
        val bpm: Float = 0f,
        /** BPM の取得元（MANUAL / DEEZER / ANALYZED 等）。Web 版は無視する追加項目 */
        val source: String? = null,
    )

    @Serializable
    private data class BpmDbPlaylist(
        val id: String,
        val name: String = "",
        val updatedAt: String? = null,
        val tracks: Map<String, BpmDbTrack> = emptyMap(),
    )

    @Serializable
    private data class BpmDbJson(
        val version: String = "1.0",
        val updatedAt: String? = null,
        val playlists: Map<String, BpmDbPlaylist> = emptyMap(),
        val tracks: Map<String, BpmDbTrack> = emptyMap(),
    )

    companion object {
        const val LIKED_PLAYLIST_ID = "local:liked"
        const val MANUAL_PLAYLIST_ID = "local:manual"
        private const val KEY_AF = "audio_features_available"
        private const val MAX_TRACKS_PER_PLAYLIST = 500
        private val SPOTIFY_ID = Regex("^[0-9A-Za-z]{22}$")
    }
}
