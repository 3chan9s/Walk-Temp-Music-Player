package com.beatwalk.app.data.local

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

/** 歩いた記録の種類 */
enum class WalkMode { BPM, NAV, TRANSIT }

/**
 * 歩いた記録 1 回分（BPM 連動・ナビの再生開始から終了まで）
 * @param walkingMs 実際に歩いていた時間（信号待ち・乗車中を除く）
 * @param distanceM 歩数 × 歩幅で見積もった距離
 * @param avgBpm 歩いていた間の平均テンポ（歩幅を測れなければ null）
 * @param targetArrivalAt ナビで決めた到着希望時刻
 * @param arrivedAt ナビで目的地に着いた時刻（着く前に終えたら null）
 */
@Entity(tableName = "walk_sessions", indices = [Index("startedAt")])
data class WalkSessionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val startedAt: Long,
    val endedAt: Long,
    val walkingMs: Long,
    val steps: Int,
    val distanceM: Double,
    val avgBpm: Double?,
    val mode: WalkMode,
    val destination: String?,
    val targetArrivalAt: Long?,
    val arrivedAt: Long?,
    val tracksPlayed: Int,
)

data class TopTrackRow(val trackId: String, val name: String, val artist: String, val plays: Int)

@Dao
interface WalkHistoryDao {
    @Insert
    suspend fun insert(session: WalkSessionEntity): Long

    @Query("SELECT * FROM walk_sessions ORDER BY startedAt DESC")
    fun observeAll(): Flow<List<WalkSessionEntity>>

    @Query("DELETE FROM walk_sessions WHERE id = :id")
    suspend fun delete(id: Long)

    /** よく流れた曲（[since] 以降） */
    @Query(
        """
        SELECT h.trackId AS trackId, t.name AS name, t.artist AS artist, COUNT(*) AS plays
        FROM play_history h JOIN tracks t ON t.id = h.trackId
        WHERE h.playedAt >= :since
        GROUP BY h.trackId ORDER BY plays DESC, MAX(h.playedAt) DESC LIMIT :limit
        """
    )
    fun observeTopTracks(since: Long, limit: Int = 5): Flow<List<TopTrackRow>>
}
