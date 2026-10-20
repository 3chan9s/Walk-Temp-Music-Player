package com.beatwalk.app.data.remote

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import retrofit2.http.GET
import retrofit2.http.Path
import retrofit2.http.Query

/**
 * Spotify Web API。仕様書 §5.3
 *
 * 再生制御（play / pause / next / queue）は Spotify Android SDK（App Remote）で行うため、
 * ここにはライブラリ取得・検索・Audio Features のみを定義する。
 *
 * 2026年2月の Development Mode 変更に対応:
 * - プレイリスト楽曲は `/playlists/{id}/items`（所有・共同編集プレイリストのみ）
 * - 検索の limit 上限は 10
 */
interface SpotifyWebApi {
    @GET("v1/me")
    suspend fun me(): UserDto

    @GET("v1/me/playlists")
    suspend fun myPlaylists(
        @Query("limit") limit: Int = 50,
        @Query("offset") offset: Int = 0,
    ): PagingDto<PlaylistDto>

    @GET("v1/playlists/{id}/items")
    suspend fun playlistItems(
        @Path("id") playlistId: String,
        @Query("limit") limit: Int = 50,
        @Query("offset") offset: Int = 0,
    ): PagingDto<PlaylistItemDto>

    @GET("v1/me/tracks")
    suspend fun savedTracks(
        @Query("limit") limit: Int = 50,
        @Query("offset") offset: Int = 0,
    ): PagingDto<SavedTrackDto>

    /** ISRC 取得用（バッチ取得 /v1/tracks は Dev Mode で廃止） */
    @GET("v1/tracks/{id}")
    suspend fun track(@Path("id") trackId: String): TrackDto

    @GET("v1/search")
    suspend fun search(
        @Query("q") query: String,
        @Query("type") type: String = "track",
        @Query("limit") limit: Int = 10,
        @Query("offset") offset: Int = 0,
    ): SearchDto

    /** 新規アプリでは 403 になる（2024年11月に提供終了）。利用可能な場合のみ使う */
    @GET("v1/audio-features/{id}")
    suspend fun audioFeatures(@Path("id") trackId: String): AudioFeaturesDto
}

@Serializable
data class UserDto(
    val id: String,
    @SerialName("display_name") val displayName: String? = null,
)

@Serializable
data class PagingDto<T>(
    val items: List<T> = emptyList(),
    val total: Int = 0,
    val next: String? = null,
)

@Serializable
data class ImageDto(val url: String, val width: Int? = null, val height: Int? = null)

@Serializable
data class OwnerDto(val id: String, @SerialName("display_name") val displayName: String? = null)

@Serializable
data class TotalDto(val total: Int = 0)

@Serializable
data class PlaylistDto(
    val id: String,
    val name: String,
    val images: List<ImageDto>? = null,
    val owner: OwnerDto? = null,
    val collaborative: Boolean = false,
    /** 2026年2月以降のフィールド名 */
    val items: TotalDto? = null,
    /** 旧フィールド名（Extended Quota / 既存アプリ） */
    val tracks: TotalDto? = null,
) {
    val totalTracks: Int get() = items?.total ?: tracks?.total ?: 0
}

@Serializable
data class PlaylistItemDto(
    val item: TrackDto? = null,
    /** 旧フィールド名 */
    val track: TrackDto? = null,
) {
    val resolved: TrackDto? get() = item ?: track
}

@Serializable
data class SavedTrackDto(val track: TrackDto? = null)

@Serializable
data class SearchDto(val tracks: PagingDto<TrackDto>? = null)

@Serializable
data class ArtistDto(val name: String)

@Serializable
data class ExternalIdsDto(val isrc: String? = null)

@Serializable
data class AlbumDto(val name: String? = null, val images: List<ImageDto>? = null)

@Serializable
data class TrackDto(
    val id: String? = null,
    val uri: String? = null,
    val name: String = "",
    val type: String? = null,
    @SerialName("duration_ms") val durationMs: Long? = null,
    @SerialName("is_local") val isLocal: Boolean = false,
    val artists: List<ArtistDto> = emptyList(),
    val album: AlbumDto? = null,
    @SerialName("external_ids") val externalIds: ExternalIdsDto? = null,
) {
    val isPlayableTrack: Boolean
        get() = !isLocal && id != null && uri?.startsWith("spotify:track:") == true && (type == null || type == "track")
}

@Serializable
data class AudioFeaturesDto(val id: String, val tempo: Float? = null)
