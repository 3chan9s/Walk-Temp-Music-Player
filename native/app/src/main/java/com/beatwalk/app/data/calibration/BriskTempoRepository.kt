package com.beatwalk.app.data.calibration

import android.content.Context
import com.beatwalk.app.data.local.CalibrationDao
import com.beatwalk.app.domain.CadenceEstimator
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.roundToInt

/**
 * その人の早歩きのテンポ（BPM）。電車に間に合うかの判定に使う。
 *
 * 歩いた記録（1 分以上安定して歩けたうちで一番速いテンポ）から自動で覚える。
 * まだ記録がなければ、普段の歩きのテンポ（歩幅の計測で記録）× 1.2 を仮の値にする。
 * 歩行データは端末内にのみ保存する（仕様書 §7.2）。
 */
@Singleton
class BriskTempoRepository @Inject constructor(
    @ApplicationContext context: Context,
    private val dao: CalibrationDao,
) {
    private val prefs = context.getSharedPreferences("user_profile", Context.MODE_PRIVATE)

    /** 歩いた記録から覚えた早歩きのテンポ。まだなければ null */
    val learnedBpm: Int? get() = prefs.getInt(KEY_BRISK, 0).takeIf { it > 0 }

    /** 1 分以上安定して歩けたテンポを渡す。これまでより速ければ覚える */
    fun record(bpm: Double) {
        val value = bpm.roundToInt().coerceAtMost(CadenceEstimator.MAX_BPM)
        if (value > (learnedBpm ?: 0)) prefs.edit().putInt(KEY_BRISK, value).apply()
    }

    /** 判定に使う早歩きのテンポと、それが歩いた記録から覚えた値か */
    suspend fun briskBpm(): Pair<Int, Boolean> {
        learnedBpm?.let { return it to true }
        val normal = dao.latest()?.cadence?.toDouble()?.takeIf { it > 0 } ?: DEFAULT_NORMAL_BPM
        return (normal * ESTIMATE_RATIO).roundToInt().coerceIn(MIN_BRISK_BPM, CadenceEstimator.MAX_BPM) to false
    }

    private companion object {
        const val KEY_BRISK = "brisk_bpm"
        const val DEFAULT_NORMAL_BPM = 110.0
        const val ESTIMATE_RATIO = 1.2
        const val MIN_BRISK_BPM = 100
    }
}
