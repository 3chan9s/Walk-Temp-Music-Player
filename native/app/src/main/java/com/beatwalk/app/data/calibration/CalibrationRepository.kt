package com.beatwalk.app.data.calibration

import android.content.Context
import com.beatwalk.app.data.local.CalibrationDao
import com.beatwalk.app.data.local.CalibrationEntity
import com.beatwalk.app.data.local.CalibrationMethod
import com.beatwalk.app.data.local.CalibrationRunEntity
import com.beatwalk.app.data.local.CalibrationWithRuns
import com.beatwalk.app.domain.CalibrationResult
import com.beatwalk.app.domain.Pace
import com.beatwalk.app.domain.StrideModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

/**
 * キャリブレーション結果とユーザープロフィール（身長・計測テンポ）を管理する。仕様書 §4.3 / F-07
 * 歩行データは端末内にのみ保存する（仕様書 §7.2）。
 */
@Singleton
class CalibrationRepository @Inject constructor(
    @ApplicationContext context: Context,
    private val dao: CalibrationDao,
) {
    private val prefs = context.getSharedPreferences("user_profile", Context.MODE_PRIVATE)

    private val _heightCm = MutableStateFlow(prefs.getInt(KEY_HEIGHT, 0).takeIf { it > 0 })
    /** 身長（cm）。未入力は null */
    val heightCm: StateFlow<Int?> = _heightCm.asStateFlow()

    fun setHeightCm(value: Int?) {
        prefs.edit().apply { if (value == null) remove(KEY_HEIGHT) else putInt(KEY_HEIGHT, value) }.apply()
        _heightCm.value = value
    }

    /** ペースごとの計測テンポ（未設定は既定値 95 / 110 / 125） */
    fun paceBpm(pace: Pace): Int = prefs.getInt(KEY_PACE_PREFIX + pace.name, pace.defaultBpm)

    fun setPaceBpm(pace: Pace, bpm: Int) {
        prefs.edit().putInt(KEY_PACE_PREFIX + pace.name, bpm).apply()
    }

    fun observeLatest(): Flow<CalibrationWithRuns?> = dao.observeLatest()

    /** 最新のテンポ → 歩幅モデル。未計測なら null（呼び出し側で身長 × 0.45 を使う） */
    suspend fun latestModel(): StrideModel? =
        dao.latest()?.let { StrideModel(it.modelIntercept.toDouble(), it.modelSlope.toDouble()) }

    suspend fun save(result: CalibrationResult, distanceM: Double): Long {
        val representative = result.representativeRun
        val calibration = CalibrationEntity(
            strideLength = result.representativeStride.toFloat(),
            measuredAt = System.currentTimeMillis(),
            // 1 回だけなら仕様書の SINGLE、2 回以上ならテンポを変えた計測（TEMPO_SWEEP）
            method = if (result.runs.size == 1) CalibrationMethod.SINGLE else CalibrationMethod.TEMPO_SWEEP,
            distanceUsed = distanceM.toFloat(),
            stepCount = representative.stepCount,
            cadence = representative.cadence.toFloat(),
            modelIntercept = result.model.intercept.toFloat(),
            modelSlope = result.model.slope.toFloat(),
            modelIsNatural = result.modelIsNatural,
        )
        val runs = result.runs.map {
            CalibrationRunEntity(
                calibrationId = 0,
                pace = it.pace.name,
                targetBpm = it.targetBpm,
                cadence = it.cadence.toFloat(),
                stepCount = it.stepCount,
                stride = it.stride.toFloat(),
            )
        }
        return dao.insertWithRuns(calibration, runs)
    }

    private companion object {
        const val KEY_HEIGHT = "height_cm"
        const val KEY_PACE_PREFIX = "calibration_bpm_"
    }
}
