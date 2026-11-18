package com.beatwalk.app.data.local

import androidx.room.Dao
import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Relation
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

/**
 * キャリブレーション方式。仕様書 §4.3.4 の SINGLE / MULTI_AVG。
 * BeatWalk は 1 回の計測（SINGLE: GPS の道のり / ROUTE: 地図で選んだ目的地までのルート）と、
 * ナビで歩いたときの自動更新（NAV_AUTO）を使う。TEMPO_SWEEP はテンポを変えて測っていた旧バージョンのデータ用
 */
enum class CalibrationMethod { SINGLE, MULTI_AVG, TEMPO_SWEEP, ROUTE, NAV_AUTO }

/**
 * キャリブレーション結果。仕様書 §4.3.4 の保存データ構造
 * （strideLength / measuredAt / method / distanceUsed / stepCount）に、
 * テンポ → 歩幅のモデル（歩幅 = modelIntercept + modelSlope × テンポ）を追加。
 */
@Entity(tableName = "calibrations", indices = [Index("measuredAt")])
data class CalibrationEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    /** 歩幅（m）= 歩いた距離 ÷ 歩数 */
    val strideLength: Float,
    val measuredAt: Long,
    val method: CalibrationMethod,
    /** 計測に使った距離（m） */
    val distanceUsed: Float,
    /** 計測時の歩数 */
    val stepCount: Int,
    /** 計測時の歩行テンポ（歩/分） */
    val cadence: Float,
    val modelIntercept: Float,
    val modelSlope: Float,
    /** 旧バージョン（テンポを変えた計測）用。現在は modelIntercept = 歩幅、modelSlope = 0 で保存 */
    val modelIsNatural: Boolean,
)

/** 1 回ごとの計測結果 */
@Entity(
    tableName = "calibration_runs",
    foreignKeys = [
        ForeignKey(
            entity = CalibrationEntity::class,
            parentColumns = ["id"],
            childColumns = ["calibrationId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("calibrationId")],
)
data class CalibrationRunEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val calibrationId: Long,
    /** Pace の name（SLOW / NORMAL / FAST） */
    val pace: String,
    val targetBpm: Int,
    val cadence: Float,
    val stepCount: Int,
    val stride: Float,
)

data class CalibrationWithRuns(
    @Embedded val calibration: CalibrationEntity,
    @Relation(parentColumn = "id", entityColumn = "calibrationId")
    val runs: List<CalibrationRunEntity>,
)

@Dao
interface CalibrationDao {
    @Transaction
    @Query("SELECT * FROM calibrations ORDER BY measuredAt DESC LIMIT 1")
    fun observeLatest(): Flow<CalibrationWithRuns?>

    @Query("SELECT * FROM calibrations ORDER BY measuredAt DESC LIMIT 1")
    suspend fun latest(): CalibrationEntity?

    @Insert
    suspend fun insertCalibration(calibration: CalibrationEntity): Long

    @Insert
    suspend fun insertRuns(runs: List<CalibrationRunEntity>)

    @Transaction
    suspend fun insertWithRuns(calibration: CalibrationEntity, runs: List<CalibrationRunEntity>): Long {
        val id = insertCalibration(calibration)
        insertRuns(runs.map { it.copy(calibrationId = id) })
        return id
    }
}
