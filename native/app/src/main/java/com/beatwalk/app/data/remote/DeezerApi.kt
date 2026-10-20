package com.beatwalk.app.data.remote

import kotlinx.serialization.Serializable
import retrofit2.http.GET
import retrofit2.http.Path
import retrofit2.http.Query

/**
 * Deezer 公開 API（API キー不要・非商用利用）。BPM と 30 秒試聴音声の取得に使う。
 * https://developers.deezer.com/api
 */
interface DeezerApi {
    /** ISRC で同一楽曲を検索（最も確実） */
    @GET("track/isrc:{isrc}")
    suspend fun trackByIsrc(@Path("isrc") isrc: String): DeezerTrackDto

    @GET("track/{id}")
    suspend fun track(@Path("id") id: Long): DeezerTrackDto

    /** ISRC がない場合の曲名・アーティスト名検索 */
    @GET("search")
    suspend fun search(@Query("q") query: String, @Query("limit") limit: Int = 5): DeezerSearchDto
}

@Serializable
data class DeezerArtistDto(val name: String = "")

@Serializable
data class DeezerErrorDto(val type: String? = null, val message: String? = null, val code: Int? = null)

@Serializable
data class DeezerTrackDto(
    val id: Long = 0,
    val title: String = "",
    val isrc: String? = null,
    /** 0 は未登録 */
    val bpm: Float = 0f,
    val preview: String? = null,
    val duration: Int = 0,
    val artist: DeezerArtistDto? = null,
    /** 見つからない場合などは HTTP 200 で error が返る */
    val error: DeezerErrorDto? = null,
)

@Serializable
data class DeezerSearchDto(val data: List<DeezerTrackDto> = emptyList())
