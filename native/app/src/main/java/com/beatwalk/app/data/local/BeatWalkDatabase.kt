package com.beatwalk.app.data.local

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.Transaction
import androidx.room.Upsert
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow

enum class BpmSource {
    AUDIO_FEATURES, MANUAL, IMPORT,
    /** Deezer に登録されている BPM */
    DEEZER,
    /** 試聴音声をスマホで解析して計測した BPM */
    ANALYZED,
}

@Entity(tableName = "tracks")
data class TrackEntity(
    @PrimaryKey val id: String,
    val uri: String,
    val name: String,
    val artist: String,
    val album: String? = null,
    val imageUrl: String? = null,
    val durationMs: Long? = null,
    val bpm: Float? = null,
    val bpmSource: BpmSource? = null,
    val updatedAt: Long = System.currentTimeMillis(),
    /** 国際標準レコーディングコード。Deezer で同一楽曲を特定するのに使う */
    val isrc: String? = null,
)

@Entity(tableName = "playlists")
data class PlaylistEntity(
    @PrimaryKey val id: String,
    val name: String,
    val imageUrl: String? = null,
    val ownerName: String? = null,
    /** Spotify 上の総曲数 */
    val remoteTotal: Int = 0,
    /** 所有/共同編集のため楽曲を取得できるか（2026年2月 Dev Mode 制限） */
    val canReadItems: Boolean = true,
    /** 選曲時に優先検索するか（仕様書 §4.1.2） */
    val preferred: Boolean = false,
    /** 選曲対象に含めるか */
    val enabled: Boolean = true,
    val syncedAt: Long? = null,
)

@Entity(
    tableName = "playlist_tracks",
    primaryKeys = ["playlistId", "trackId"],
    indices = [Index("trackId")],
)
data class PlaylistTrackCrossRef(
    val playlistId: String,
    val trackId: String,
    val position: Int,
)

@Entity(tableName = "play_history", indices = [Index("playedAt")])
data class PlayHistoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val trackId: String,
    val detectedBpm: Float,
    val playedAt: Long = System.currentTimeMillis(),
)

data class PlaylistSummary(
    @Embedded val playlist: PlaylistEntity,
    val trackCount: Int,
    val bpmCount: Int,
)

data class PlaylistImageRow(val playlistId: String, val imageUrl: String)

data class CandidateRow(
    val id: String,
    val uri: String,
    val bpm: Float,
    val preferred: Boolean,
)

@Dao
interface MusicDao {
    @Query(
        """
        SELECT p.*, COUNT(pt.trackId) AS trackCount,
               COALESCE(SUM(CASE WHEN t.bpm IS NOT NULL THEN 1 ELSE 0 END), 0) AS bpmCount
        FROM playlists p
        LEFT JOIN playlist_tracks pt ON pt.playlistId = p.id
        LEFT JOIN tracks t ON t.id = pt.trackId
        GROUP BY p.id
        ORDER BY p.preferred DESC, p.name COLLATE NOCASE
        """
    )
    fun observePlaylistSummaries(): Flow<List<PlaylistSummary>>

    /** プレイリストごとの楽曲アルバムアート（並び順）。グリッドのモザイク表示用 */
    @Query(
        """
        SELECT pt.playlistId AS playlistId, t.imageUrl AS imageUrl
        FROM playlist_tracks pt
        JOIN tracks t ON t.id = pt.trackId
        WHERE t.imageUrl IS NOT NULL
        ORDER BY pt.playlistId, pt.position
        """
    )
    fun observePlaylistTrackImages(): Flow<List<PlaylistImageRow>>

    @Query("SELECT * FROM playlists WHERE id = :id")
    fun observePlaylist(id: String): Flow<PlaylistEntity?>

    @Query("SELECT * FROM playlists WHERE id = :id")
    suspend fun getPlaylist(id: String): PlaylistEntity?

    @Query(
        """
        SELECT t.* FROM tracks t
        JOIN playlist_tracks pt ON pt.trackId = t.id
        WHERE pt.playlistId = :playlistId
        ORDER BY pt.position
        """
    )
    fun observePlaylistTracks(playlistId: String): Flow<List<TrackEntity>>

    @Query(
        """
        SELECT t.id AS id, t.uri AS uri, t.bpm AS bpm, MAX(p.preferred) AS preferred
        FROM tracks t
        JOIN playlist_tracks pt ON pt.trackId = t.id
        JOIN playlists p ON p.id = pt.playlistId
        WHERE t.bpm IS NOT NULL AND p.enabled = 1
        GROUP BY t.id
        """
    )
    suspend fun selectionCandidates(): List<CandidateRow>

    @Query(
        """
        SELECT t.* FROM tracks t
        JOIN playlist_tracks pt ON pt.trackId = t.id
        WHERE pt.playlistId = :playlistId AND t.bpm IS NULL
        ORDER BY pt.position
        """
    )
    suspend fun tracksWithoutBpm(playlistId: String): List<TrackEntity>

    @Query("SELECT * FROM tracks WHERE id = :id")
    suspend fun getTrack(id: String): TrackEntity?

    @Query("SELECT * FROM tracks WHERE uri = :uri LIMIT 1")
    fun observeTrackByUri(uri: String): Flow<TrackEntity?>

    @Query("UPDATE tracks SET isrc = :isrc WHERE id = :id")
    suspend fun setIsrc(id: String, isrc: String)

    @Query("SELECT * FROM tracks WHERE bpm IS NOT NULL")
    suspend fun tracksWithBpm(): List<TrackEntity>

    @Upsert
    suspend fun upsertPlaylist(playlist: PlaylistEntity)

    @Query(
        """
        UPDATE playlists SET name = :name, imageUrl = :imageUrl, ownerName = :ownerName,
            remoteTotal = :remoteTotal, canReadItems = :canReadItems
        WHERE id = :id
        """
    )
    suspend fun updatePlaylistMeta(
        id: String, name: String, imageUrl: String?, ownerName: String?, remoteTotal: Int, canReadItems: Boolean,
    ): Int

    @Query("UPDATE playlists SET preferred = :preferred WHERE id = :id")
    suspend fun setPreferred(id: String, preferred: Boolean)

    @Query("UPDATE playlists SET enabled = :enabled WHERE id = :id")
    suspend fun setEnabled(id: String, enabled: Boolean)

    @Query("UPDATE playlists SET syncedAt = :syncedAt WHERE id = :id")
    suspend fun setSyncedAt(id: String, syncedAt: Long)

    @Query("DELETE FROM playlists WHERE id = :id")
    suspend fun deletePlaylist(id: String)

    @Query("UPDATE tracks SET bpm = :bpm, bpmSource = :source, updatedAt = :now WHERE id = :id")
    suspend fun setBpm(id: String, bpm: Float?, source: BpmSource?, now: Long = System.currentTimeMillis())

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertTrackIfAbsent(track: TrackEntity): Long

    @Query(
        """
        UPDATE tracks SET uri = :uri, name = :name, artist = :artist, album = :album,
            imageUrl = :imageUrl, durationMs = :durationMs, isrc = COALESCE(:isrc, isrc)
        WHERE id = :id
        """
    )
    suspend fun updateTrackMeta(
        id: String, uri: String, name: String, artist: String, album: String?, imageUrl: String?, durationMs: Long?,
        isrc: String?,
    )

    /** 既存の BPM を保持したまま楽曲メタデータを登録/更新する */
    @Transaction
    suspend fun upsertTrackKeepingBpm(track: TrackEntity) {
        if (insertTrackIfAbsent(track) == -1L) {
            updateTrackMeta(
                track.id, track.uri, track.name, track.artist, track.album, track.imageUrl, track.durationMs, track.isrc,
            )
        }
    }

    @Query("DELETE FROM playlist_tracks WHERE playlistId = :playlistId")
    suspend fun clearPlaylistTracks(playlistId: String)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertPlaylistTracks(refs: List<PlaylistTrackCrossRef>)

    @Query("SELECT COALESCE(MAX(position), -1) FROM playlist_tracks WHERE playlistId = :playlistId")
    suspend fun maxPosition(playlistId: String): Int

    @Query("DELETE FROM playlist_tracks WHERE playlistId = :playlistId AND trackId = :trackId")
    suspend fun removeFromPlaylist(playlistId: String, trackId: String)

    @Transaction
    suspend fun replacePlaylistTracks(playlistId: String, tracks: List<TrackEntity>) {
        tracks.forEach { upsertTrackKeepingBpm(it) }
        clearPlaylistTracks(playlistId)
        insertPlaylistTracks(tracks.mapIndexed { i, t -> PlaylistTrackCrossRef(playlistId, t.id, i) })
    }

    @Insert
    suspend fun insertHistory(entry: PlayHistoryEntity)

    @Query("SELECT trackId FROM play_history ORDER BY playedAt DESC LIMIT :limit")
    suspend fun recentTrackIds(limit: Int): List<String>

    @Query("DELETE FROM play_history WHERE id NOT IN (SELECT id FROM play_history ORDER BY playedAt DESC LIMIT 500)")
    suspend fun trimHistory()
}

@Database(
    entities = [
        TrackEntity::class, PlaylistEntity::class, PlaylistTrackCrossRef::class, PlayHistoryEntity::class,
        CalibrationEntity::class, CalibrationRunEntity::class, WalkSessionEntity::class,
    ],
    version = 4,
    exportSchema = true,
)
abstract class BeatWalkDatabase : RoomDatabase() {
    abstract fun musicDao(): MusicDao
    abstract fun calibrationDao(): CalibrationDao
    abstract fun walkHistoryDao(): WalkHistoryDao

    companion object {
        /** v2: tracks.isrc を追加 */
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE tracks ADD COLUMN isrc TEXT")
            }
        }

        /** v3: キャリブレーション結果（calibrations / calibration_runs）を追加 */
        /** v4: 歩いた記録（walk_sessions）を追加 */
        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE IF NOT EXISTS `walk_sessions` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `startedAt` INTEGER NOT NULL, `endedAt` INTEGER NOT NULL, `walkingMs` INTEGER NOT NULL, `steps` INTEGER NOT NULL, `distanceM` REAL NOT NULL, `avgBpm` REAL, `mode` TEXT NOT NULL, `destination` TEXT, `targetArrivalAt` INTEGER, `arrivedAt` INTEGER, `tracksPlayed` INTEGER NOT NULL)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_walk_sessions_startedAt` ON `walk_sessions` (`startedAt`)")
            }
        }

        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `calibrations` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `strideLength` REAL NOT NULL, `measuredAt` INTEGER NOT NULL, `method` TEXT NOT NULL, `distanceUsed` REAL NOT NULL, `stepCount` INTEGER NOT NULL, `cadence` REAL NOT NULL, `modelIntercept` REAL NOT NULL, `modelSlope` REAL NOT NULL, `modelIsNatural` INTEGER NOT NULL)",
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_calibrations_measuredAt` ON `calibrations` (`measuredAt`)",
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `calibration_runs` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `calibrationId` INTEGER NOT NULL, `pace` TEXT NOT NULL, `targetBpm` INTEGER NOT NULL, `cadence` REAL NOT NULL, `stepCount` INTEGER NOT NULL, `stride` REAL NOT NULL, FOREIGN KEY(`calibrationId`) REFERENCES `calibrations`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_calibration_runs_calibrationId` ON `calibration_runs` (`calibrationId`)",
                )
            }
        }
    }
}
