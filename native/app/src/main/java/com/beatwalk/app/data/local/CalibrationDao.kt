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
 * キャリブレーション方式。仕様書 §4.3.4 の SINGLE / MULTI_AVG に、
 * テンポを変えて 3 回測る TEMPO_SWEEP を追加（BeatWalk ではこれを使う）
 */
enum class CalibrationMethod { SINGLE, MULTI_AVG, TEMPO_SWEEP }

/**
 * キャリブレーション結果。仕様書 §4.3.4 の保存データ構造
 * （strideLength / measuredAt / method / distanceUsed / stepCount）に、
 * テンポ → 歩幅のモデル（歩幅 = modelIntercept + modelSlope × テンポ）を追加。
 */
@Entity(tableName = "calibrations", indices = [Index("measuredAt")])
data class CalibrationEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    /** 代表の歩幅（m）。「普通」の回、なければテンポ → 歩幅の関係から求めた「普通」のテンポでの歩幅 */
    val strideLength: Float,
    val measuredAt: Long,
    val method: CalibrationMethod,
    /** 計測に使った距離（m） */
    val distanceUsed: Float,
    /** 代表の回（「普通」、なければ指定テンポが一番近い回）の歩数 */
    val stepCount: Int,
    /** 代表の回の実際のテンポ（歩/分） */
    val cadence: Float,
    val modelIntercept: Float,
    val modelSlope: Float,
    /** テンポが上がるほど歩幅が伸びる自然な関係になったか */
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
