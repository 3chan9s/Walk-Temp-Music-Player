package com.beatwalk.app.data.calibration

import android.content.Context
import com.beatwalk.app.data.local.CalibrationDao
import com.beatwalk.app.data.local.CalibrationEntity
import com.beatwalk.app.data.local.CalibrationMethod
import com.beatwalk.app.data.local.CalibrationRunEntity
import com.beatwalk.app.data.local.CalibrationWithRuns
import com.beatwalk.app.domain.CalibrationRun
import com.beatwalk.app.domain.StrideCalibration
import com.beatwalk.app.domain.nav.StrideLearner
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

/**
 * キャリブレーション結果とユーザープロフィール（身長）を管理する。仕様書 §4.3 / F-07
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

    fun observeLatest(): Flow<CalibrationWithRuns?> = dao.observeLatest()

    /** 最新の歩幅（m）。未計測なら null（呼び出し側で身長 × 0.45 を使う。仕様書 §4.2.2） */
    suspend fun latestStride(): Double? = dao.latest()?.strideLength?.toDouble()

    /** 1 回分の計測結果を保存する（仕様書 §4.3.4、方式 SINGLE / ROUTE） */
    suspend fun save(run: CalibrationRun, targetDistanceM: Double, method: CalibrationMethod = CalibrationMethod.SINGLE): Long {
        val stride = run.stride.toFloat()
        val calibration = CalibrationEntity(
            strideLength = stride,
            measuredAt = System.currentTimeMillis(),
            method = method,
            distanceUsed = targetDistanceM.toFloat(),
            stepCount = run.stepCount,
            cadence = run.cadence.toFloat(),
            // 歩幅はテンポによらず一定として扱う（傾き 0）
            modelIntercept = stride,
            modelSlope = 0f,
            modelIsNatural = false,
        )
        val detail = CalibrationRunEntity(
            calibrationId = 0,
            pace = PACE_SINGLE,
            targetBpm = 0,
            cadence = run.cadence.toFloat(),
            stepCount = run.stepCount,
            stride = stride,
        )
        return dao.insertWithRuns(calibration, listOf(detail))
    }

    /**
     * ナビで歩いて測った歩幅で、これまでの歩幅を少しずつ修正する（方式 NAV_AUTO）。
     * @return 更新前と更新後の歩幅（m）。外れ値などで更新しなかったら null
     */
    suspend fun learnFromNavigation(result: StrideLearner.Result): Pair<Double?, Double>? {
        val previous = latestStride()
        val blended = StrideCalibration.blendNavStride(previous, result.stride, result.distanceM) ?: return null
        val stride = blended.toFloat()
        val calibration = CalibrationEntity(
            strideLength = stride,
            measuredAt = System.currentTimeMillis(),
            method = CalibrationMethod.NAV_AUTO,
            distanceUsed = result.distanceM.toFloat(),
            stepCount = result.steps,
            cadence = result.cadence.toFloat(),
            modelIntercept = stride,
            modelSlope = 0f,
            modelIsNatural = false,
        )
        val detail = CalibrationRunEntity(
            calibrationId = 0,
            pace = PACE_NAV,
            targetBpm = 0,
            cadence = result.cadence.toFloat(),
            stepCount = result.steps,
            // 明細にはこのナビで測った値そのもの（混ぜる前）を残す
            stride = result.stride.toFloat(),
        )
        dao.insertWithRuns(calibration, listOf(detail))
        return previous to blended
    }

    private companion object {
        const val KEY_HEIGHT = "height_cm"
        /** テンポを指定しない 1 回の計測 */
        const val PACE_SINGLE = "SINGLE"
        /** ナビで歩いた区間から測った値 */
        const val PACE_NAV = "NAV"
    }
}
